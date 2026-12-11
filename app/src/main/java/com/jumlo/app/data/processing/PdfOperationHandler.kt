package com.jumlo.app.data.processing

import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.jumlo.app.core.*
import com.jumlo.app.data.jobs.*
import com.jumlo.app.data.pdf.*
import com.jumlo.app.model.*
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FilterInputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

@Singleton class PdfOperationHandler @Inject constructor(private val secrets:com.jumlo.app.data.source.EphemeralSecretStore):OperationHandler {
    private val lenientJson = Json { ignoreUnknownKeys = true }
    override suspend fun execute(request:JobRequest,context:ExecutionContext):List<ItemOutcome> = withContext(Dispatchers.IO) {
        when(request.toolId) {
            "pdf_02" -> imagesToPdf(request,context)
            "pdf_07" -> pagesToImages(request,context)
            "pdf_03" -> structural(request,context,"merge")
            "pdf_05" -> structural(request,context,"split")
            "pdf_04" -> structural(request,context,"organize")
            "pdf_06" -> structural(request,context,"extract")
            "pdf_crop" -> structural(request,context,"crop")
            "pdf_compress" -> structural(request,context,"compress")
            "pdf_stamp" -> structural(request,context,"stamp")
            "pdf_signature" -> structural(request,context,"signature")
            "pdf_protect" -> structural(request,context,"protect")
            "pdf_nup" -> nupPrint(request,context)
            "pdf_privacy_redact" -> redactPdf(request,context)
            "pdf_long_image" -> pdfToLongImage(request,context)
            else -> throw OperationFailure("CAPABILITY_UNAVAILABLE")
        }
    }

    /** A placed image must be upright: re-encode with the EXIF orientation applied. */
    private fun uprightImage(file: File, context: ExecutionContext): File {
        val info = BitmapTransforms.inspect(file)
        val effectiveBudget = ImageWorkPolicy.effectiveBudget(context.budget.maxBitmapBytes)
        val embedBudget = (effectiveBudget / 2L).coerceAtLeast(4L * 1024 * 1024)
        val orientation = info.orientation
        if (orientation == 1 && info.decodePeakBytes <= embedBudget && info.mimeType in setOf("image/jpeg", "image/png")) return file
        val temp = File.createTempFile("upright-", ".png", file.parentFile)
        try {
            val decoded = if (info.decodePeakBytes <= embedBudget && maxOf(info.normalizedWidth, info.normalizedHeight) <= ImageWorkPolicy.MAX_EDGE_PX) {
                BitmapTransforms.decode(file, effectiveBudget)
            } else {
                BitmapTransforms.decodeSampled(file, embedBudget, ImageWorkPolicy.MAX_EDGE_PX)
            }
            decoded.use { d ->
                // PNG preserves drawn-signature alpha while applying EXIF mirroring/rotation.
                BitmapTransforms.encode(d.bitmap, temp, ImageConversionSettings(format = "PNG"), effectiveBudget, context.checkCancellation)
            }
            return temp
        } catch (t: Throwable) { temp.delete(); throw t }
    }

    private fun pages(spec:String,count:Int):List<Int> = if(spec.trim().equals("all",ignoreCase=true)||spec.isBlank()) (1..count).toList() else PageSelection.parse(spec,count)

    private fun openUnencrypted(file: File): com.tom_roush.pdfbox.pdmodel.PDDocument {
        val doc = try {
            PdfBoxBackend.open(file, null)
        } catch (_: InvalidPasswordException) {
            throw OperationFailure("PDF_ENCRYPTED")
        } catch (failure: java.io.FileNotFoundException) {
            throw failure
        } catch (_: java.io.IOException) {
            throw OperationFailure("PDF_INVALID")
        }
        if (doc.isEncrypted) {
            doc.close()
            throw OperationFailure("PDF_ENCRYPTED")
        }
        if (doc.numberOfPages <= 0) {
            doc.close()
            throw OperationFailure("EMPTY_PDF")
        }
        return doc
    }

    private suspend fun structural(request:JobRequest,context:ExecutionContext,kind:String):List<ItemOutcome> {
        val json: (String) -> JSONObject = { JSONObject(it.ifBlank { "{}" }) }
        val s = json(request.settingsJson)
        val firstSourceName = request.sourceIds.firstOrNull()?.let { id -> runCatching { context.sources.get(id).displayName }.getOrNull() }
        fun name(fallback:String):String {
            val raw = s.optString("displayName","").trim()
            val chosen = if(raw.isNotEmpty() && raw != "Document.pdf" && raw != "download.bin") raw
                else firstSourceName?.let { AutoOutputName.fromSource(request.toolId, it) } ?: fallback
            return SafeNames.basename(if(chosen.endsWith(".pdf",true)) chosen else "$chosen.pdf")
        }
        suspend fun publishOne(key:String,display:String,originalBytes:Long?=null,verify:((File)->Unit)?=null,stage:suspend (File)->Unit):List<ItemOutcome> {
            context.outputs.find(request.id,key)?.let { return listOf(ItemOutcome(key,ItemStatus.CREATED,it.id)) }
            val ticket=context.outputs.reserve(request.id,key,display,"application/pdf")
            val record=try {
                stage(ticket.stageFile)
                // A password protected PDF cannot be opened by the renderer, so it is verified with the backend.
                context.outputs.publish(ticket){ file ->
                    if(verify!=null) { verify(file); OutputMetadata(originalSizeBytes=originalBytes) }
                    else context.outputs.inspect(file,"application/pdf",originalSizeBytes=originalBytes)
                }
            } catch(t:Throwable) { ticket.stageFile.delete(); throw t }
            return listOf(ItemOutcome(key,ItemStatus.CREATED,record.id))
        }
        return when(kind){
            "merge" -> {
                require(request.sourceIds.isNotEmpty()){"ONE_PDF_REQUIRED"}
                publishOne("merged",name("Merged.pdf")){ out ->
                    seekAll(context,request,request.sourceIds){ files ->
                        val totalSteps = (files.size + 1).toLong()
                        files.forEachIndexed { idx, f ->
                            context.checkCancellation()
                            openUnencrypted(f).close()
                            context.report(JobProgress(JobStage.RUNNING,(idx+1).toLong(),totalSteps))
                        }
                        PdfBoxBackend.merge(files.map{ PdfInput(it) },out)
                        context.report(JobProgress(JobStage.RUNNING,totalSteps,totalSteps))
                    }
                }
            }
            "split" -> {
                require(request.sourceIds.size==1){"ONE_PDF_REQUIRED"}
                if (s.optString("mode","RANGES") == "EXTRACT_SINGLE") return structural(request, context, "extract")
                val outcomes=mutableListOf<ItemOutcome>()
                context.sources.withSeekable(request.sourceIds.single(),request.id){ src ->
                    val count=openUnencrypted(src).use{ it.numberOfPages }
                    run {
                        val groups:List<Pair<Int,Int>> = when(s.optString("mode","RANGES")) {
                            "EVERY" -> {
                                val every=s.optInt("every",1).coerceAtLeast(1)
                                (0 until count step every).map { it to minOf(every,count-it) }
                            }
                            "BOUNDARIES" -> PdfSplitPlan.splitAfter(count,s.optString("pages",""))
                            // A custom range stays one file: "1-3" is a single three-page part.
                            // "all" keeps the plain meaning: one file per page.
                            "RANGES" -> {
                                val spec=s.optString("pages","all")
                                if(spec.isBlank() || spec.trim().equals("all",true)) (1..count).map { (it-1) to 1 }
                                else PageSelection.groups(spec,count).map { group -> (group.first()-1) to group.size }
                            }
                            else -> throw OperationFailure("INVALID_SPLIT_MODE")
                        }
                        if (LargeResultStrategy.forPageOutputs(groups.size, context.budget.maxOutputFiles) == LargeResultStrategy.ARCHIVE) {
                            // Large fan-outs are streamed into ONE ZIP rather than writing
                            // thousands of separate Room/MediaStore outputs or failing at 512.
                            val key="split-archive"
                            val existing=context.outputs.find(request.id,key)
                            if (existing != null) outcomes+=ItemOutcome(key,ItemStatus.CREATED,existing.id)
                            else {
                                val base=AutoOutputName.cleanBaseName(firstSourceName ?: "PDF", "PDF")
                                val display=SafeNames.fromDisplayName("$base - pages.zip", "Split pages.zip")
                                val ticket=context.outputs.reserve(request.id,key,display,"application/zip")
                                val rec=try {
                                    if(ticket.stageFile.exists()) require(ticket.stageFile.delete()) { "OUTPUT_STAGE_CLEANUP_FAILED" }
                                    val entries=groups.mapIndexed { gi,group -> ArchiveInput(
                                        "Part ${(gi+1).toString().padStart(6,'0')}.pdf"
                                    ) {
                                        context.checkCancellation()
                                        val temp=File.createTempFile("split-page-",".pdf",ticket.stageFile.parentFile)
                                        try {
                                            PdfBoxBackend.split(src,listOf(PageGroup(group.first,group.second)),listOf(temp),context.checkCancellation)
                                            // CRC alone only proves ZIP integrity: validate the PDF
                                            // structure and the expected page count BEFORE packing.
                                            PdfBoxBackend.open(temp,null).use { part ->
                                                require(part.numberOfPages == group.second) { "PDF_VERIFY_FAILED" }
                                            }
                                            object:FilterInputStream(FileInputStream(temp)) {
                                                override fun close() {
                                                    try { super.close() } finally {
                                                        temp.delete()
                                                        runBlocking { context.report(JobProgress(JobStage.RUNNING,(gi+1).toLong(),groups.size.toLong())) }
                                                    }
                                                }
                                            }
                                        } catch(t:Throwable) { temp.delete(); throw t }
                                    } }
                                    ArchiveCore.create(ticket.stageFile,entries,6,ArchiveLimits(Long.MAX_VALUE,groups.size,1)) {
                                        context.checkCancellation()
                                        if(requireNotNull(ticket.stageFile.parentFile) { "OUTPUT_CREATE_FAILED" }.usableSpace<context.budget.minFreeBytes)
                                            throw OperationFailure("DISK_BUDGET_EXCEEDED")
                                    }
                                    context.outputs.publish(ticket) { context.outputs.inspect(it,"application/zip") }
                                } catch(t:Throwable) { ticket.stageFile.delete(); throw t }
                                outcomes+=ItemOutcome(key,ItemStatus.CREATED,rec.id)
                            }
                        } else {
                            groups.forEachIndexed{ gi,g ->
                                context.checkCancellation()
                                val key="part:${gi+1}"
                                val existing=context.outputs.find(request.id,key)
                                if(existing!=null) outcomes+=ItemOutcome(key,ItemStatus.CREATED,existing.id)
                                else {
                                    val partDisplayName = AutoOutputName.splitPartName(s.optString("displayName",""), firstSourceName, gi + 1)
                                    val ticket=context.outputs.reserve(request.id,key,partDisplayName,"application/pdf")
                                    val rec=try {
                                        PdfBoxBackend.split(src,listOf(PageGroup(g.first,g.second)),listOf(ticket.stageFile),context.checkCancellation)
                                        // Validate the published part, not just that a file exists.
                                        PdfBoxBackend.open(ticket.stageFile,null).use { part ->
                                            require(part.numberOfPages == g.second) { "PDF_VERIFY_FAILED" }
                                        }
                                        context.outputs.publish(ticket){ context.outputs.inspect(it,"application/pdf") }
                                    } catch(t:Throwable) { ticket.stageFile.delete(); throw t }
                                    outcomes+=ItemOutcome(key,ItemStatus.CREATED,rec.id)
                                }
                                context.report(JobProgress(JobStage.RUNNING,(gi+1).toLong(),groups.size.toLong()))
                            }
                        }
                    }
                }
                outcomes
            }
            "extract","organize" -> {
                require(request.sourceIds.size==1){"ONE_PDF_REQUIRED"}
                publishOne(kind,name(if(kind=="extract")"Extracted.pdf" else "Organized.pdf")){ out ->
                    context.sources.withSeekable(request.sourceIds.single(),request.id){ src ->
                        val count = openUnencrypted(src).use { it.numberOfPages }
                        context.report(JobProgress(JobStage.RUNNING,1L,2L))
                        context.checkCancellation()
                        if(kind=="extract"){
                            val selected=pages(s.optString("pages","all"),count)
                            PdfBoxBackend.extract(src,selected.map{ it-1 },out,context.checkCancellation)
                        } else {
                            val settings=lenientJson.decodeFromString<PdfOrganizeSettings>(request.settingsJson)
                            val ops=if(settings.pageEdits.isNotEmpty()) {
                                require(settings.pageEdits.map { it.instanceId }.distinct().size==settings.pageEdits.size && settings.pageEdits.all { it.instanceId.isNotBlank() }) { "INVALID_PAGE_INSTANCE" }
                                settings.pageEdits.map { edit ->
                                    require(edit.sourcePage in 1..count) { "INVALID_PAGE_INDEX" }
                                    require(edit.rotationDegrees == 0 || edit.rotationDegrees == 90 || edit.rotationDegrees == 180 || edit.rotationDegrees == 270) { "INVALID_ROTATION" }
                                    OrganizeOp(edit.sourcePage-1,edit.rotationDegrees)
                                }
                            } else {
                                // Legacy serialized order/rotatePages retain their exact semantics.
                                val order=PdfPageOrder.parse(s.optString("order",""),count)
                                val rotateSpec=s.optString("rotatePages","")
                                val rotateSet=if(rotateSpec.isBlank()) emptySet() else pages(rotateSpec,count).toSet()
                                val degrees=s.optInt("rotateDegrees",90)
                                // PDF rotations are quarter turns only; a free angle would write an invalid page.
                                require(degrees % 90 == 0) { "INVALID_ROTATION" }
                                order.map { OrganizeOp(it-1,if(it in rotateSet) degrees else 0) }
                            }
                            PdfBoxBackend.organize(src,ops,out,context.checkCancellation)
                        }
                        context.report(JobProgress(JobStage.RUNNING,2L,2L))
                    }
                }
            }
            "crop" -> singleDoc(request,context,s,name("Cropped.pdf")){ doc,out ->
                val selected=pages(s.optString("pages","all"),doc.numberOfPages)
                val settings=lenientJson.decodeFromString<PdfCropSettings>(request.settingsJson)
                require(settings.overrides.size<=10000 && settings.overrides.map {it.page}.distinct().size==settings.overrides.size) { "INVALID_CROP" }
                settings.overrides.forEach {crop ->
                    require(crop.page in 1..doc.numberOfPages) { "INVALID_PAGE_INDEX" }
                    Box(crop.left,crop.top,crop.right,crop.bottom).normalized()
                }
                val overrides=settings.overrides.associateBy {it.page}
                selected.forEachIndexed{ idx,p ->
                    context.checkCancellation()
                    val crop=overrides[p]
                    PdfBoxBackend.setCrop(doc,p-1,crop?.left ?: settings.left,crop?.top ?: settings.top,crop?.right ?: settings.right,crop?.bottom ?: settings.bottom)
                    runBlocking { context.report(JobProgress(JobStage.RUNNING,(idx+1).toLong(),selected.size.toLong())) }
                }
                doc.save(out)
            }
            "compress" -> {
                require(request.sourceIds.size==1){"ONE_PDF_REQUIRED"}
                val key="document"
                context.outputs.find(request.id,key)?.let{ return listOf(ItemOutcome(key,ItemStatus.CREATED,it.id)) }
                val ticket=context.outputs.reserve(request.id,key,name("Compressed.pdf"),"application/pdf")
                try {
                    val settings = lenientJson.decodeFromString<PdfCompressSettings>(request.settingsJson.ifBlank { "{}" })
                    var originalSize=0L
                    var runResult: com.jumlo.app.data.pdf.PdfCompressionRunner.Result? = null
                    context.sources.withSeekable(request.sourceIds.single(),request.id){ src ->
                        originalSize=src.length()
                        val sha = runCatching { src.inputStream().use { Hashing.sha256(it) } }.getOrNull()
                        val sessionPw = com.jumlo.app.data.pdf.SessionPdfPasswordCache.getAny(request.sourceIds.single(), sha)
                        val reductionPct = PdfCompressionPolicy.clampReductionPercent(settings.targetReductionPercent)
                        val reqDpi = settings.maxDpi.coerceIn(36, 600)
                        val reqQuality = settings.jpegQuality.coerceIn(8, 100)
                        runResult = compressPdfGuaranteedSmaller(
                            source = src,
                            out = ticket.stageFile,
                            requestedDpi = reqDpi,
                            requestedQuality = reqQuality,
                            targetBytes = settings.targetBytes,
                            targetReductionPercent = if (settings.targetBytes > 0L) null else reductionPct,
                            allowRasterizeFallback = settings.allowRasterizeFallback,
                            password = sessionPw,
                            context = context
                        )
                    }
                    val res = requireNotNull(runResult)
                    val targetBudget = if (settings.targetBytes > 0L) settings.targetBytes
                        else PdfCompressionPolicy.targetBytesForReduction(originalSize, PdfCompressionPolicy.clampReductionPercent(settings.targetReductionPercent))
                    val verdict = PdfCompressionResultPolicy.classifyDetailed(
                        originalBytes = originalSize,
                        outputBytes = ticket.stageFile.length(),
                        skippedImages = res.skippedImages,
                        targetBytes = targetBudget,
                        usedRasterFallback = res.usedRasterFallback,
                        maxNonRasterBytes = res.maxNonRasterBytes
                    )
                    val record=context.outputs.publish(ticket){
                        context.outputs.inspect(
                            it,
                            "application/pdf",
                            originalSizeBytes = originalSize,
                            isCompressionResult = true,
                            compressionSummary = res.actionSummary.takeIf { s -> s.isNotBlank() }
                        )
                    }
                    val outcomeCode = when {
                        !verdict.smaller -> "PDF_NOT_COMPRESSIBLE"
                        !verdict.reachedTarget && !settings.allowRasterizeFallback -> "PDF_PARTIAL_TARGET:${verdict.achievedPercent}"
                        else -> verdict.notice
                    }
                    listOf(ItemOutcome(key,if(verdict.smaller) ItemStatus.CREATED else ItemStatus.UNCHANGED,record.id,outcomeCode))
                } catch(t:Throwable) { ticket.stageFile.delete(); throw t }
            }
            "stamp" -> {
                val text=s.optString("text","")
                val useImage=s.optBoolean("useImage",false)
                val addNumbers = s.optBoolean("pageNumbers",false) || (!useImage && text.isBlank())
                val style = PdfWatermarkStyle(
                    centerX = s.optDouble("centerX",0.5),
                    centerY = s.optDouble("centerY",0.5),
                    fontSizePt = s.optInt("fontSizePt",42),
                    opacityPercent = s.optInt("opacityPercent",28),
                    rotationDegrees = s.optInt("rotationDegrees",-35),
                    tiled = s.optBoolean("tiled",false),
                    colorHex = s.optString("colorHex","#64748B"),
                    fontFamily = s.optString("fontFamily","sans"),
                    imageScale = s.optDouble("imageScale",1.0)
                )
                if(useImage) {
                    require(request.sourceIds.size==2) { "PDF_AND_IMAGE_REQUIRED" }
                    val ordered=PdfOverlaySourcePolicy.ordered(request.sourceIds.map {it to context.sources.get(it).mimeType})
                    publishOne("document",name("Stamped.pdf")) {out ->
                        seekAll(context,request,ordered) {files ->
                            openUnencrypted(files[0]).use {doc ->
                                val selected=pages(s.optString("pages","all"),doc.numberOfPages).map {it-1}
                                context.checkCancellation()
                                BitmapTransforms.decodeSampled(files[1],(ImageWorkPolicy.effectiveBudget(context.budget.maxBitmapBytes)/4).coerceAtLeast(4L*1024*1024),1600).use {decoded ->
                                    val logo=com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc,decoded.bitmap)
                                    PdfBoxBackend.stampWatermarkLogo(doc,selected,logo,style,context.checkCancellation)
                                }
                                if(addNumbers) PdfBoxBackend.stampWatermarkAndNumbers(doc,selected,"",true,style,context.checkCancellation)
                                context.checkCancellation();doc.save(out)
                            }
                        }
                    }
                } else singleDoc(request,context,s,name("Stamped.pdf")){ doc,out ->
                    val selected=pages(s.optString("pages","all"),doc.numberOfPages).map{it-1}
                    PdfBoxBackend.stampWatermarkAndNumbers(doc,selected,text,addNumbers,style,context.checkCancellation)
                    runBlocking {context.report(JobProgress(JobStage.RUNNING,selected.size.toLong(),selected.size.toLong()))}
                    doc.save(out)
                }
            }
            "signature" -> {
                require(request.sourceIds.size==2){"PDF_AND_SIGNATURE_IMAGE_REQUIRED"}
                val ordered = PdfOverlaySourcePolicy.ordered(
                    request.sourceIds.map { it to context.sources.get(it).mimeType }
                )
                publishOne("signed",name("Signed.pdf")){ out ->
                    seekAll(context,request,ordered){ files ->
                        openUnencrypted(files[0]).use{ doc ->
                            val settings=lenientJson.decodeFromString<PdfSignatureSettings>(request.settingsJson)
                            val placements=settings.placements.ifEmpty {listOf(PdfSignaturePlacement(page=settings.page,left=settings.left,top=settings.top,right=settings.right,bottom=settings.bottom,rotationDegrees=settings.rotationDegrees))}
                                .map {PdfImageOverlay(it.page-1,it.left,it.top,it.right,it.bottom,it.rotationDegrees)}
                            require(placements.isNotEmpty() && placements.size<=1000) { "INVALID_SIGNATURE_PLACEMENT" }
                            placements.forEach {
                                require(it.pageIndex in 0 until doc.numberOfPages && it.rotationDegrees.isFinite() && it.rotationDegrees in -180f..180f) { "INVALID_SIGNATURE_PLACEMENT" }
                                com.jumlo.app.core.Box(it.left,it.top,it.right,it.bottom).normalized()
                            }
                            context.checkCancellation()
                            BitmapTransforms.decodeSampled(
                                files[1],
                                (ImageWorkPolicy.effectiveBudget(context.budget.maxBitmapBytes) / 4).coerceAtLeast(4L * 1024 * 1024),
                                2048
                            ).use { decoded ->
                                val sigImg = com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(doc, decoded.bitmap)
                                placements.forEach { p ->
                                    context.checkCancellation()
                                    PdfBoxBackend.stampImageObject(doc, p.pageIndex, sigImg, p.left, p.top, p.right, p.bottom, p.rotationDegrees)
                                }
                            }
                            doc.save(out)
                        }
                    }
                }
            }
            "protect" -> {
                require(request.sourceIds.size==1){"ONE_PDF_REQUIRED"}
                val handle=s.optString("secretHandle","")
                val rawChars=secrets.copy(handle) ?: throw OperationFailure("SECRET_EXPIRED")
                try {
                    val raw=String(rawChars)
                    val parts=raw.split("\n",limit=2)
                    val user=parts.getOrElse(0){""}
                    val owner=parts.getOrElse(1){""}
                    val remove=s.optBoolean("removeProtection",false)
                    publishOne("document",name(if(remove) "Unlocked.pdf" else "Protected.pdf"),verify={ file ->
                        val checkPassword=if(remove) null else (user.ifEmpty { owner }).toCharArray()
                        try { PdfBoxBackend.open(file,checkPassword).use { require(it.numberOfPages>0) { "EMPTY_PDF" } } }
                        finally { checkPassword?.fill('\u0000') }
                    }){ out ->
                        context.sources.withSeekable(request.sourceIds.single(),request.id){ src ->
                            val openPw=(user.ifEmpty { owner }).toCharArray()
                            try {
                                val opened=try { PdfBoxBackend.open(src,if(remove) openPw else null) }
                                catch(_: InvalidPasswordException) { throw OperationFailure(if (remove) "PDF_PASSWORD_INCORRECT" else "PDF_ENCRYPTED") }
                                catch(failure: java.io.FileNotFoundException) { throw failure }
                                catch(_: java.io.IOException) { throw OperationFailure("PDF_INVALID") }
                                opened.use{ doc ->
                                    context.checkCancellation()
                                    if(doc.numberOfPages<=0) throw OperationFailure("EMPTY_PDF")
                                    if(remove) PdfBoxBackend.removeProtection(doc,out)
                                    else {
                                        val effectiveOwner = if (owner.isNotEmpty()) owner else if (user.isNotEmpty()) java.util.UUID.randomUUID().toString() else ""
                                        require(effectiveOwner.isNotEmpty()){"OWNER_PASSWORD_REQUIRED"}
                                        val userArr=user.toCharArray(); val ownerArr=effectiveOwner.toCharArray()
                                        try { PdfBoxBackend.protect(doc,userArr,ownerArr,out, PdfProtectionPermissions(
                                            allowPrinting = s.optBoolean("allowPrinting", true),
                                            allowCopy = s.optBoolean("allowCopy", true),
                                            allowModify = s.optBoolean("allowModify", false),
                                            allowAnnotations = s.optBoolean("allowAnnotations", true),
                                            allowForms = s.optBoolean("allowForms", true))) }
                                        finally { userArr.fill('\u0000'); ownerArr.fill('\u0000') }
                                    }
                                }
                            } finally { openPw.fill('\u0000') }
                        }
                    }.also { outcomes ->
                        val createdId = outcomes.firstOrNull()?.outputId
                        val sessionPw = user.ifEmpty { owner }
                        if (!remove && createdId != null && sessionPw.isNotEmpty()) {
                            com.jumlo.app.data.pdf.SessionPdfPasswordCache.remember(createdId, sessionPw)
                        }
                    }
                } finally { rawChars.fill('\u0000') }
            }
            else -> throw OperationFailure("CAPABILITY_UNAVAILABLE")
        }
    }

    /**
     * Never turn text/vector pages into lossy screenshots just to claim a size reduction.
     * A candidate is eligible only when the PDF parser reopens it, page count is preserved,
     * and its measured size is strictly below the original. Page image recompression is lossy;
     * original input is never modified. The more aggressive pass is reserved for smaller-file presets.
     */
    /**
     * Compress [source] into [out], never publishing a file that is larger or that
     * lost a page. Returns how many images could not be re-encoded.
     */
    private suspend fun compressPdfGuaranteedSmaller(
        source: File,
        out: File,
        requestedDpi: Int,
        requestedQuality: Int,
        targetBytes: Long,
        targetReductionPercent: Int?,
        allowRasterizeFallback: Boolean,
        password: String?,
        context: ExecutionContext
    ): com.jumlo.app.data.pdf.PdfCompressionRunner.Result = com.jumlo.app.data.pdf.PdfCompressionRunner.compress(
        source = source,
        destination = out,
        dpi = requestedDpi,
        quality = requestedQuality,
        codec = AndroidImageCodec(context.budget.maxBitmapBytes),
        maxWorkingBytes = context.budget.maxBitmapBytes,
        targetBytes = targetBytes,
        minFreeBytes = context.budget.minFreeBytes,
        onProgress = { completed, total -> runBlocking { context.report(JobProgress(JobStage.RUNNING, completed, total)) } },
        checkCancel = context.checkCancellation,
        password = password,
        targetReductionPercent = targetReductionPercent,
        allowRasterizeFallback = allowRasterizeFallback,
        pageRasterizer = if (allowRasterizeFallback) context.outputs.pdfPageRasterizer() else null
    )

    private suspend fun seekAll(context:ExecutionContext,request:JobRequest,ids:List<String>,block:suspend (List<File>)->Unit){ suspend fun rec(i:Int,acc:MutableList<File>){ if(i>=ids.size){ block(acc.toList()); return }; context.sources.withSeekable(ids[i],request.id){ f -> acc.add(f); rec(i+1,acc); acc.removeAt(acc.lastIndex) } }; rec(0,mutableListOf()) }
    private suspend fun singleDoc(request:JobRequest,context:ExecutionContext,s:JSONObject,display:String,block:(com.tom_roush.pdfbox.pdmodel.PDDocument,File)->Unit):List<ItemOutcome>{
        require(request.sourceIds.size==1){"ONE_PDF_REQUIRED"}
        val key="document"
        context.outputs.find(request.id,key)?.let{ return listOf(ItemOutcome(key,ItemStatus.CREATED,it.id)) }
        val ticket=context.outputs.reserve(request.id,key,display,"application/pdf")
        val record=try {
            var originalSize:Long?=null
            context.sources.withSeekable(request.sourceIds.single(),request.id){ src ->
                originalSize=src.length()
                openUnencrypted(src).use{ block(it,ticket.stageFile) }
            }
            context.outputs.publish(ticket){ context.outputs.inspect(it,"application/pdf",originalSizeBytes=originalSize) }
        } catch(t:Throwable) { ticket.stageFile.delete(); throw t }
        return listOf(ItemOutcome(key,ItemStatus.CREATED,record.id))
    }

    private suspend fun imagesToPdf(request:JobRequest,context:ExecutionContext):List<ItemOutcome> {
        val settings=lenientJson.decodeFromString<ImagesToPdfSettings>(request.settingsJson)
        require(request.sourceIds.isNotEmpty() && settings.marginMm in 0..200 && settings.quality in 1..100 &&
            settings.pageMode in setOf("AUTO", "A4", "LETTER", "CUSTOM")) { "INVALID_PDF_SETTINGS" }
        context.outputs.find(request.id,"document")?.let { return listOf(ItemOutcome("document",ItemStatus.CREATED,it.id)) }
        val firstSourceName = runCatching { context.sources.get(request.sourceIds.first()).displayName }.getOrNull()
        val chosenName = settings.displayName.trim().takeUnless { it.isEmpty() || it == "Images.pdf" || it == "download.bin" }
            ?: firstSourceName?.let { AutoOutputName.fromSource("pdf_02", it) } ?: "Images.pdf"
        val ticket=context.outputs.reserve(request.id,"document",SafeNames.basename(chosenName.let { if(it.endsWith(".pdf",true)) it else "$it.pdf" }),"application/pdf")
        try {
        var totalInputBytes=0L
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { outDoc ->
            for ((index, id) in request.sourceIds.withIndex()) {
                context.checkCancellation()
                require(requireNotNull(ticket.stageFile.parentFile) { "OUTPUT_CREATE_FAILED" }.usableSpace >= context.budget.minFreeBytes) { "DISK_BUDGET_EXCEEDED" }
                context.sources.withSeekable(id,request.id) { file ->
                    totalInputBytes+=file.length()
                    val effectiveBudget = ImageWorkPolicy.effectiveBudget(context.budget.maxBitmapBytes)
                    val info = BitmapTransforms.inspect(file)
                    var attemptBudget = (effectiveBudget / 2L).coerceAtLeast(4L * 1024 * 1024)
                    var attemptMaxEdge = ImageWorkPolicy.MAX_EDGE_PX
                    var lastOom: OutOfMemoryError? = null
                    var pageAdded = false
                    for (attempt in 0 until 4) {
                        context.checkCancellation()
                        var pdPage: PDPage? = null
                        var pageInDoc = false
                        try {
                            val decoded = if (attempt == 0 && info.decodePeakBytes <= attemptBudget && maxOf(info.normalizedWidth, info.normalizedHeight) <= attemptMaxEdge) {
                                BitmapTransforms.decode(file, attemptBudget)
                            } else {
                                BitmapTransforms.decodeSampled(file, attemptBudget, attemptMaxEdge)
                            }
                            decoded.use { d ->
                                val bitmap = d.bitmap
                                val geometry = PdfPageGeometry.resolve(bitmap.width, bitmap.height,
                                    settings.pageMode, settings.paperWidthPt, settings.paperHeightPt, settings.orientation)
                                val w = geometry.widthPt
                                val h = geometry.heightPt
                                val placement = ImagePdfLayout.resolve(bitmap.width, bitmap.height, geometry, settings.marginMm, settings.pageMode == "AUTO", settings.fill)
                                val pageMargin = placement.marginPt
                                val page = PDPage(PDRectangle(w, h))
                                pdPage = page
                                if (settings.fill) {
                                    // Lossless keeps every source pixel; the 2048px ceiling is a lossy-only default.
                                    val renderScale = if (settings.lossless)
                                        maxOf(bitmap.width.toFloat() / placement.widthPt, bitmap.height.toFloat() / placement.heightPt).coerceAtLeast(1f)
                                    else minOf(2048f / maxOf(w, h), 2.5f).coerceAtLeast(1f)
                                    val reqCanvasW = (w * renderScale).roundToInt().coerceAtLeast(64)
                                    val reqCanvasH = (h * renderScale).roundToInt().coerceAtLeast(64)
                                    val available = (effectiveBudget - bitmap.allocationByteCount.toLong()).coerceAtLeast(4L * 1024 * 1024)
                                    val (canvasW, canvasH) = ImageWorkPolicy.boundedDimensions(reqCanvasW, reqCanvasH, available, maxEdge = attemptMaxEdge)
                                    val effScaleX = canvasW.toFloat() / w
                                    val effScaleY = canvasH.toFloat() / h
                                    val pageBmp = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
                                    try {
                                        val canvas = Canvas(pageBmp)
                                        canvas.drawColor(Color.WHITE)
                                        pageBmp.setHasAlpha(false)
                                        val mPxX = pageMargin * effScaleX; val mPxY = pageMargin * effScaleY
                                        val left = placement.leftPt * effScaleX; val top = placement.topPt * effScaleY
                                        val dw = placement.widthPt * effScaleX; val dh = placement.heightPt * effScaleY
                                        canvas.save()
                                        canvas.clipRect(mPxX, mPxY, canvasW - mPxX, canvasH - mPxY)
                                        canvas.drawBitmap(bitmap, null, RectF(left, top, left + dw, top + dh), Paint(Paint.FILTER_BITMAP_FLAG))
                                        canvas.restore()
                                        val pdImage = if (settings.lossless)
                                            com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(outDoc, pageBmp)
                                        else JPEGFactory.createFromImage(outDoc, pageBmp, settings.quality / 100f)
                                        outDoc.addPage(page); pageInDoc = true
                                        PDPageContentStream(outDoc, page).use { cs ->
                                            cs.drawImage(pdImage, 0f, 0f, w.toFloat(), h.toFloat())
                                        }
                                    } finally { if (!pageBmp.isRecycled) pageBmp.recycle() }
                                } else {
                                    val dw = placement.widthPt; val dh = placement.heightPt
                                    val x = placement.leftPt; val y = h - placement.topPt - dh
                                    val pdImage = if (settings.lossless)
                                        com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory.createFromImage(outDoc, bitmap)
                                    else JPEGFactory.createFromImage(outDoc, bitmap, settings.quality / 100f)
                                    outDoc.addPage(page); pageInDoc = true
                                    PDPageContentStream(outDoc, page).use { cs ->
                                        cs.drawImage(pdImage, x, y, dw, dh)
                                    }
                                }
                            }
                            pageAdded = true
                            break
                        } catch (oom: OutOfMemoryError) {
                            if (pageInDoc) pdPage?.let { outDoc.removePage(it) }
                            lastOom = oom
                            attemptBudget = (attemptBudget * 3L / 5L).coerceAtLeast(4L * 1024 * 1024)
                            attemptMaxEdge = (attemptMaxEdge * 3 / 4).coerceAtLeast(512)
                            System.gc()
                        }
                    }
                    if (!pageAdded) throw lastOom ?: OutOfMemoryError("Image to PDF page exceeded available memory")
                }
                context.report(JobProgress(JobStage.RUNNING,(index+1).toLong(),request.sourceIds.size.toLong()))
            }
            context.checkCancellation()
            require(requireNotNull(ticket.stageFile.parentFile) { "OUTPUT_CREATE_FAILED" }.usableSpace >= context.budget.minFreeBytes) { "DISK_BUDGET_EXCEEDED" }
            context.report(JobProgress(JobStage.FINALIZING,request.sourceIds.size.toLong(),request.sourceIds.size.toLong()))
            outDoc.save(ticket.stageFile)
        }
        val record=context.outputs.publish(ticket) { file -> context.outputs.inspect(file,"application/pdf",originalSizeBytes=totalInputBytes).also { require(it.pageCount==request.sourceIds.size) { "PDF_VERIFY_FAILED" } } }
        return listOf(ItemOutcome("document",ItemStatus.CREATED,record.id))
        } catch(t:Throwable) { ticket.stageFile.delete(); if (t is OutOfMemoryError) throw OperationFailure("LOW_MEMORY"); throw t }
    }

    private suspend fun pagesToImages(request:JobRequest,context:ExecutionContext):List<ItemOutcome> {
        require(request.sourceIds.size==1) { "ONE_PDF_REQUIRED" }
        val settings=lenientJson.decodeFromString<PdfImagesSettings>(request.settingsJson)
        require(settings.dpi in 36..600 && settings.format in setOf("JPEG","PNG") && settings.quality in 1..100) { "INVALID_RASTER_SETTINGS" }
        val sourceRef = runCatching { context.sources.get(request.sourceIds.single()) }.getOrNull()
        val originalPdfFolder = AutoOutputName.cleanBaseName(sourceRef?.displayName ?: settings.displayName.ifBlank { "PDF" }, "PDF")
        val customBase = settings.displayName.substringBeforeLast('.', settings.displayName).trim()
            .takeUnless { it.isEmpty() || it.equals("download", ignoreCase = true) || it.equals("Images", ignoreCase = true) || it.equals("Long", ignoreCase = true) || it.equals("Document", ignoreCase = true) }
        val effectiveBaseName = customBase?.let { AutoOutputName.cleanBaseName(it, originalPdfFolder) } ?: originalPdfFolder
        val ext = BitmapTransforms.extension(settings.format)
        return context.sources.withSeekable(request.sourceIds.single(),request.id) { source ->
            openUnencrypted(source).close()
            ParcelFileDescriptor.open(source,ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                val renderer = PdfRendererFactory.open(fd, context.outputs.scratchCacheDir.apply { mkdirs() }, context.checkCancellation)
                renderer.use { renderer ->
                    val pages=PageSelection.parse(if(settings.pages.isBlank() || settings.pages.trim().equals("all",true)) "1-${renderer.pageCount}" else settings.pages,renderer.pageCount)
                    val outputMime=BitmapTransforms.mime(settings.format)

                    val effectiveBudget = ImageWorkPolicy.effectiveBudget(context.budget.maxBitmapBytes)
                    val formatMaxEdge = ImageWorkPolicy.maxEdgeForFormat(settings.format)
                    // One bitmap at a time: no full-document rasterization in resident memory.
                    fun renderPage(number:Int, target:File) {
                        context.checkCancellation()
                        renderer.openPage(number-1).use { page ->
                            val reqW=(page.width.toDouble()*settings.dpi/72.0).roundToInt().coerceAtLeast(1)
                            val reqH=(page.height.toDouble()*settings.dpi/72.0).roundToInt().coerceAtLeast(1)
                            var attemptScale = 1.0
                            var lastOom: OutOfMemoryError? = null
                            for (attempt in 0 until 4) {
                                context.checkCancellation()
                                val scaledW = (reqW * attemptScale).roundToInt().coerceAtLeast(1)
                                val scaledH = (reqH * attemptScale).roundToInt().coerceAtLeast(1)
                                val rowReserve = if (settings.grayscale) scaledW.toLong() * 4L else 0L
                                val available = (effectiveBudget - rowReserve).coerceAtLeast(4L * 1024 * 1024)
                                val (width, height) = ImageWorkPolicy.boundedDimensions(scaledW, scaledH, available, maxEdge = formatMaxEdge)
                                var bitmap: Bitmap? = null
                                try {
                                    val created = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                                    bitmap = created
                                    created.eraseColor(Color.WHITE)
                                    page.render(created, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                    // The rendered page already has an opaque white
                                    // background. JPEG encoding can use this bitmap
                                    // directly instead of allocating a second matte.
                                    created.setHasAlpha(false)
                                    if (settings.grayscale) {
                                        val rowPixels = IntArray(width)
                                        for (y in 0 until height) {
                                            if (y and 63 == 0) context.checkCancellation()
                                            created.getPixels(rowPixels, 0, width, 0, y, width, 1)
                                            for (x in 0 until width) {
                                                val c = rowPixels[x]
                                                val luma = (((c shr 16 and 0xff) * 77) + ((c shr 8 and 0xff) * 150) + ((c and 0xff) * 29)) shr 8
                                                rowPixels[x] = (c and -0x1000000) or (luma shl 16) or (luma shl 8) or luma
                                            }
                                            created.setPixels(rowPixels, 0, width, 0, y, width, 1)
                                        }
                                    }
                                    context.checkCancellation()
                                    BitmapTransforms.encode(created, target, ImageConversionSettings(format = settings.format, quality = settings.quality), effectiveBudget, context.checkCancellation)
                                    return
                                } catch (oom: OutOfMemoryError) {
                                    lastOom = oom
                                    target.delete()
                                    attemptScale *= 0.75
                                    System.gc()
                                } finally {
                                    bitmap?.let { if (!it.isRecycled) it.recycle() }
                                }
                            }
                            throw lastOom ?: OutOfMemoryError("PDF page render exceeded available memory")
                        }
                    }

                    if (LargeResultStrategy.forPageOutputs(pages.size, context.budget.maxOutputFiles) == LargeResultStrategy.ARCHIVE) {
                        val key="images-archive"
                        val existing=context.outputs.find(request.id,key)
                        if(existing!=null) listOf(ItemOutcome(key,ItemStatus.CREATED,existing.id))
                        else {
                            val display=SafeNames.fromDisplayName("$effectiveBaseName - images.zip", "PDF images.zip")
                            val ticket=context.outputs.reserve(request.id,key,display,"application/zip")
                            val rec=try {
                                if(ticket.stageFile.exists()) require(ticket.stageFile.delete()) { "OUTPUT_STAGE_CLEANUP_FAILED" }
                                val inputs=pages.mapIndexed { index,number ->
                                    ArchiveInput(AutoOutputName.pageImageName(effectiveBaseName,number,ext)) {
                                        context.checkCancellation()
                                        val temp=File.createTempFile("render-page-",".$ext",ticket.stageFile.parentFile)
                                        try {
                                            renderPage(number,temp)
                                            val options=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                                            BitmapFactory.decodeFile(temp.path,options)
                                            require(options.outWidth>0 && options.outHeight>0) { "IMAGE_VERIFY_FAILED" }
                                            object:FilterInputStream(FileInputStream(temp)) {
                                                override fun close() {
                                                    try { super.close() } finally {
                                                        temp.delete()
                                                        runBlocking { context.report(JobProgress(JobStage.RUNNING,(index+1).toLong(),pages.size.toLong())) }
                                                    }
                                                }
                                            }
                                        } catch(t:Throwable) { temp.delete(); throw t }
                                    }
                                }
                                ArchiveCore.create(ticket.stageFile,inputs,6,ArchiveLimits(Long.MAX_VALUE,inputs.size,1)) {
                                    context.checkCancellation()
                                    if(requireNotNull(ticket.stageFile.parentFile) { "OUTPUT_CREATE_FAILED" }.usableSpace<context.budget.minFreeBytes)
                                        throw OperationFailure("DISK_BUDGET_EXCEEDED")
                                }
                                context.outputs.publish(ticket) { context.outputs.inspect(it,"application/zip",subfolder=originalPdfFolder) }
                            } catch(t:Throwable) { ticket.stageFile.delete(); if (t is OutOfMemoryError) throw OperationFailure("LOW_MEMORY"); throw t }
                            listOf(ItemOutcome(key,ItemStatus.CREATED,rec.id))
                        }
                    } else {
                        val outcomes=mutableListOf<ItemOutcome>()
                        pages.forEachIndexed { index,number ->
                            context.checkCancellation()
                            val key="page:$number"
                            val existing=context.outputs.find(request.id,key)
                            if(existing!=null) outcomes+=ItemOutcome(key,ItemStatus.CREATED,existing.id)
                            else try {
                                val pageFileName=AutoOutputName.pageImageName(effectiveBaseName,number,ext)
                                val ticket=context.outputs.reserve(request.id,key,pageFileName,outputMime)
                                val record=try {
                                    renderPage(number,ticket.stageFile)
                                    context.outputs.publish(ticket) { context.outputs.inspect(it,ticket.mimeType,subfolder=originalPdfFolder) }
                                } catch(t:Throwable) { ticket.stageFile.delete(); throw t }
                                outcomes+=ItemOutcome(key,ItemStatus.CREATED,record.id)
                            } catch(cancel:CancellationException) { throw cancel }
                            catch(e:Exception) { outcomes+=ItemOutcome(key,ItemStatus.FAILED,errorCode=stableError(e)) }
                            catch(_:OutOfMemoryError) { outcomes+=ItemOutcome(key,ItemStatus.FAILED,errorCode="LOW_MEMORY") }
                            context.report(JobProgress(JobStage.RUNNING,(index+1).toLong(),pages.size.toLong()))
                        }
                        outcomes
                    }
                }
            }
        }
    }

    private suspend fun nupPrint(request:JobRequest,context:ExecutionContext):List<ItemOutcome> {
        require(request.sourceIds.size==1) { "ONE_PDF_REQUIRED" }
        val key="document"
        context.outputs.find(request.id,key)?.let { return listOf(ItemOutcome(key,ItemStatus.CREATED,it.id)) }
        val s=lenientJson.decodeFromString<PdfNupSettings>(request.settingsJson)
        val source=context.sources.get(request.sourceIds.single())
        val base=com.jumlo.app.core.AutoOutputName.cleanBaseName(source.displayName,"Document")
        val rawName=s.displayName.trim().takeUnless { it.isBlank() || it=="PrintLayout.pdf" || it=="Document.pdf" } ?: "$base - ${s.pagesPerSheet}in1.pdf"
        val outName=SafeNames.basename(if (rawName.endsWith(".pdf", true)) rawName else "$rawName.pdf")
        val ticket=context.outputs.reserve(request.id,key,outName,"application/pdf")
        var origBytes=0L
        try {
            context.sources.withSeekable(source.id,request.id) { input ->
                origBytes=input.length()
                openUnencrypted(input).close()
                com.jumlo.app.data.pdf.PdfNupComposer.compose(input,ticket.stageFile,s.pagesPerSheet,s.grayscale,context.budget.maxBitmapBytes,context.checkCancellation,s.gapPt.toFloat(),s.colGapPt.toFloat(),s.rowGapPt.toFloat())
            }
            val rec=context.outputs.publish(ticket) { context.outputs.inspect(it,"application/pdf",originalSizeBytes=origBytes) }
            return listOf(ItemOutcome(key,ItemStatus.CREATED,rec.id))
        } catch(t:Throwable) { ticket.stageFile.delete(); if (t is OutOfMemoryError) throw OperationFailure("LOW_MEMORY"); throw t }
    }

    private suspend fun redactPdf(request:JobRequest,context:ExecutionContext):List<ItemOutcome> {
        require(request.sourceIds.size==1) { "ONE_PDF_REQUIRED" }
        val key="document"
        context.outputs.find(request.id,key)?.let { return listOf(ItemOutcome(key,ItemStatus.CREATED,it.id)) }
        val s=lenientJson.decodeFromString<PdfRedactSettings>(request.settingsJson)
        val source=context.sources.get(request.sourceIds.single())
        val base=com.jumlo.app.core.AutoOutputName.cleanBaseName(source.displayName,"Document")
        val rawName=s.displayName.trim().takeUnless { it.isBlank() || it=="Redacted.pdf" || it=="Document.pdf" } ?: "$base - Redacted.pdf"
        val outName=SafeNames.basename(if (rawName.endsWith(".pdf", true)) rawName else "$rawName.pdf")
        val ticket=context.outputs.reserve(request.id,key,outName,"application/pdf")
        var origBytes=0L
        try {
            context.sources.withSeekable(source.id,request.id) { input ->
                origBytes=input.length()
                val total = openUnencrypted(input).use { it.numberOfPages }
                val regions = s.overrides.ifEmpty {
                    pages(s.pages, total).map { p -> PdfCropOverride(p, s.left, s.top, s.right, s.bottom) }
                }
                com.jumlo.app.data.pdf.PdfRedactionEngine.burnRedactions(input,ticket.stageFile,regions,s.fillBlack,context.budget.maxBitmapBytes,context.checkCancellation)
            }
            val rec=context.outputs.publish(ticket) { context.outputs.inspect(it,"application/pdf",originalSizeBytes=origBytes) }
            return listOf(ItemOutcome(key,ItemStatus.CREATED,rec.id))
        } catch(t:Throwable) { ticket.stageFile.delete(); if (t is OutOfMemoryError) throw OperationFailure("LOW_MEMORY"); throw t }
    }

    private suspend fun pdfToLongImage(request:JobRequest,context:ExecutionContext):List<ItemOutcome> {
        require(request.sourceIds.size==1) { "ONE_PDF_REQUIRED" }
        val s=lenientJson.decodeFromString<PdfImagesSettings>(request.settingsJson)
        context.outputs.find(request.id,"image")?.let { return listOf(ItemOutcome("image",ItemStatus.CREATED,it.id)) }
        val source=context.sources.get(request.sourceIds.single())
        val base=com.jumlo.app.core.AutoOutputName.cleanBaseName(source.displayName,"Document")
        val asJpeg=s.format.equals("JPEG",true)
        val ext=if(asJpeg) "jpg" else "png"
        val mime=if(asJpeg) "image/jpeg" else "image/png"
        val customBase = s.displayName.substringBeforeLast('.', s.displayName).trim()
            .takeUnless { it.isEmpty() || it.equals("download", true) || it.equals("Long", true) || it.equals("Document", true) }
        val effectiveBase = if (customBase != null) com.jumlo.app.core.AutoOutputName.cleanBaseName(customBase, base) else "$base - Long"
        val outName=SafeNames.basename("$effectiveBase.$ext")
        val ticket=context.outputs.reserve(request.id,"image",outName,mime)
        var origBytes=0L
        try {
            val pageCount=context.sources.withSeekable(source.id,request.id) { input ->
                origBytes=input.length()
                openUnencrypted(input).close()
                com.jumlo.app.data.pdf.PdfLongImageComposer.compose(
                    inputPdf = input,
                    outputFile = ticket.stageFile,
                    pagesSpec = s.pages,
                    asJpeg = asJpeg,
                    quality = s.quality,
                    dpi = s.dpi,
                    grayscale = s.grayscale,
                    maxBitmapBytes = context.budget.maxBitmapBytes,
                    checkCancel = context.checkCancellation,
                    keepOriginalImageQuality = s.keepOriginalImageQuality
                )
            }
            val rec=context.outputs.publish(ticket) { context.outputs.inspect(it,mime,originalSizeBytes=origBytes) }
            context.report(JobProgress(JobStage.RUNNING, pageCount.toLong(), pageCount.toLong()))
            return listOf(ItemOutcome("image",ItemStatus.CREATED,rec.id))
        } catch(t:Throwable) {
            ticket.stageFile.delete()
            if (t is OutOfMemoryError) throw OperationFailure("LOW_MEMORY")
            throw t
        }
    }
}
