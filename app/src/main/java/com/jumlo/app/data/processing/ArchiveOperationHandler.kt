package com.jumlo.app.data.processing

import android.content.Context
import android.webkit.MimeTypeMap
import com.jumlo.app.core.*
import com.jumlo.app.data.files.EncryptedZip
import com.jumlo.app.data.files.EncryptedZipEntrySource
import com.jumlo.app.data.jobs.*
import com.jumlo.app.data.source.EphemeralSecretStore
import com.jumlo.app.model.*
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

/** All input bytes come from the immutable intake store; no display-name fallback. */
class ArchiveOperationHandler @Inject constructor(
    @ApplicationContext private val app:Context,
    private val secrets: EphemeralSecretStore
):OperationHandler {
    constructor(app: Context) : this(app, EphemeralSecretStore())
    private val lenientJson = Json { ignoreUnknownKeys = true }

    override suspend fun execute(request:JobRequest,context:ExecutionContext):List<ItemOutcome> = withContext(Dispatchers.IO) {
        require(request.sourceIds.isNotEmpty()) { "NO_SOURCES" }
        when(request.toolId) {
            "file_07" -> create(request,context)
            "file_08" -> extract(request,context)
            else -> throw OperationFailure("CAPABILITY_UNAVAILABLE")
        }
    }
    private fun limits(ctx:ExecutionContext,base:File,maxEntries:Int=ctx.budget.maxArchiveEntries):ArchiveLimits {
        val free = base.usableSpace - ctx.budget.minFreeBytes
        if (free <= 0L) throw OperationFailure("DISK_BUDGET_EXCEEDED")
        return ArchiveLimits(minOf(ctx.budget.maxExpandedArchiveBytes, free), maxEntries, 32)
    }
    private suspend fun create(job:JobRequest,ctx:ExecutionContext):List<ItemOutcome> {
        ctx.outputs.find(job.id,"archive")?.let { return listOf(ItemOutcome("archive",ItemStatus.CREATED,it.id)) }
        val settings=lenientJson.decodeFromString<ArchiveSettings>(job.settingsJson)
        val secretChars: CharArray? = if (settings.secretHandle.isNotBlank()) {
            secrets.copy(settings.secretHandle) ?: throw OperationFailure("SECRET_EXPIRED")
        } else {
            runCatching {
                lenientJson.parseToJsonElement(job.settingsJson).jsonObject["password"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()?.takeIf { it.isNotBlank() }?.toCharArray()
        }
        val display = if(settings.displayName.endsWith(".zip",true)) settings.displayName else "${settings.displayName}.zip"
        val ticket=ctx.outputs.reserve(job.id,"archive",SafeNames.basename(display),"application/zip")
        // An interrupted process may leave this job's private .part file. It is
        // not a completed archive and must not prevent a safe restart.
        if(ticket.stageFile.exists()) require(ticket.stageFile.delete()) { "OUTPUT_STAGE_CLEANUP_FAILED" }
        val archiveLimits = limits(ctx,app.filesDir)
        if (secretChars != null && secretChars.isNotEmpty()) {
            val password = secretChars
            val tempSourcesDir = File(ticket.stageFile.parentFile, "zip-inputs-${UUID.randomUUID()}").apply { mkdirs() }
            var stagedBytes = 0L
            try {
                val entrySources = job.sourceIds.mapIndexed { idx, id ->
                    ctx.checkCancellation()
                    val ref = ctx.sources.get(id)
                    val tempFile = File(tempSourcesDir, "src-$idx.bin")
                    ctx.sources.openRead(id).use { input ->
                        FileOutputStream(tempFile).use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                ctx.checkCancellation()
                                val count = input.read(buffer)
                                if (count < 0) break
                                require(count.toLong() <= archiveLimits.maxBytes - stagedBytes) { "ARCHIVE_BYTE_BUDGET_EXCEEDED" }
                                if (count > 0) {
                                    require(tempSourcesDir.usableSpace >= ctx.budget.minFreeBytes + count) { "DISK_BUDGET_EXCEEDED" }
                                    out.write(buffer, 0, count)
                                    stagedBytes += count
                                }
                            }
                            out.fd.sync()
                        }
                    }
                    ctx.report(JobProgress(JobStage.RUNNING, (idx + 1).toLong(), job.sourceIds.size.toLong()))
                    EncryptedZipEntrySource(ref.displayName, tempFile)
                }
                EncryptedZip.create(ticket.stageFile, entrySources, password, archiveLimits, settings.compressionLevel) {
                    ctx.checkCancellation()
                    if (app.filesDir.usableSpace < ctx.budget.minFreeBytes) throw OperationFailure("DISK_BUDGET_EXCEEDED")
                }
                ctx.report(JobProgress(JobStage.FINALIZING, job.sourceIds.size.toLong(), job.sourceIds.size.toLong()))
                val record = ctx.outputs.publish(ticket) {
                    OutputMetadata(entryCount = job.sourceIds.size, originalSizeBytes = stagedBytes.takeIf { it > 0L }, isCompressionResult = true)
                }
                return listOf(ItemOutcome("archive", ItemStatus.CREATED, record.id))
            } catch (t: Throwable) {
                ticket.stageFile.delete()
                throw t
            } finally {
                password.fill('\u0000')
                tempSourcesDir.deleteRecursively()
            }
        }
        val used=mutableSetOf<String>()
        var totalSourceBytes=0L
        val inputs=job.sourceIds.mapIndexed { index,id ->
            val source=ctx.sources.get(id)
            totalSourceBytes += (source.sizeBytes ?: 0L)
            val desired=SafeNames.fromDisplayName(source.displayName,"file-${index+1}")
            val unique=SafeNames.unique(used,desired).also { used+=it.lowercase(Locale.ROOT) }
            // ZipOutputStream is blocking. Only opening the owned stream bridges Room's suspend API.
            ArchiveInput(unique) { ctx.checkCancellation(); runBlocking { ctx.sources.openRead(id) } }
        }
        val record=try {
            var completed=0L
            val summary = ArchiveCore.create(ticket.stageFile,inputs.map { input -> ArchiveInput(input.name) {
                ctx.checkCancellation()
                runBlocking { ctx.report(JobProgress(JobStage.RUNNING,completed++,inputs.size.toLong())) }
                input.open()
            } },settings.compressionLevel,archiveLimits) {
                ctx.checkCancellation()
                if(app.filesDir.usableSpace<ctx.budget.minFreeBytes) throw OperationFailure("DISK_BUDGET_EXCEEDED")
            }
            val originalBytes = summary.expandedBytes.takeIf { it > 0L } ?: totalSourceBytes.takeIf { it > 0L }
            ctx.report(JobProgress(JobStage.FINALIZING,inputs.size.toLong(),inputs.size.toLong()))
            ctx.outputs.publish(ticket) { ctx.outputs.inspect(it,ticket.mimeType,originalSizeBytes=originalBytes) }
        } catch(t:Throwable) { ticket.stageFile.delete(); throw t }
        return listOf(ItemOutcome("archive",ItemStatus.CREATED,record.id))
    }
    private suspend fun extract(job:JobRequest,ctx:ExecutionContext):List<ItemOutcome> {
        require(job.sourceIds.size==1) { "ONE_ZIP_REQUIRED" }
        val settings=runCatching { lenientJson.decodeFromString<ArchiveSettings>(job.settingsJson) }.getOrDefault(ArchiveSettings())
        val secretChars: CharArray? = if (settings.secretHandle.isNotBlank()) {
            secrets.copy(settings.secretHandle) ?: throw OperationFailure("SECRET_EXPIRED")
        } else null
        val sourceRef=runCatching { ctx.sources.get(job.sourceIds.single()) }.getOrNull()
        val archiveFolder=sourceRef?.displayName?.let { AutoOutputName.cleanBaseName(it,"Extracted") }
        val directory=File(app.cacheDir,"extract/${job.id}/${UUID.randomUUID()}")
        val outcomes=mutableListOf<ItemOutcome>()
        try {
            ctx.sources.withSeekable(job.sourceIds.single(),job.id) { source ->
                val archiveLimits = limits(ctx,app.cacheDir,minOf(ctx.budget.maxOutputFiles,ctx.budget.maxArchiveEntries))
                val entries=if (secretChars != null && secretChars.isNotEmpty()) {
                    EncryptedZip.extract(source, directory, secretChars, archiveLimits) {
                        ctx.checkCancellation()
                        if(app.cacheDir.usableSpace<ctx.budget.minFreeBytes) throw OperationFailure("DISK_BUDGET_EXCEEDED")
                    }
                } else {
                    ArchiveCore.extract(source,directory,archiveLimits) {
                        ctx.checkCancellation()
                        if(app.cacheDir.usableSpace<ctx.budget.minFreeBytes) throw OperationFailure("DISK_BUDGET_EXCEEDED")
                    }
                }
                require(entries.isNotEmpty()) { "ARCHIVE_HAS_NO_FILES" }
                ResourceBudgetPolicy.requireOutputCount(entries.size, ctx.budget.maxOutputFiles)
                val usedDisplayNames = mutableSetOf<String>()
                for ((index, file) in entries.withIndex()) {
                    ctx.checkCancellation()
                    val rel=file.relativeTo(directory).invariantSeparatorsPath
                    val key=if(rel.length<=500) "entry:$rel" else "entry-sha256:"+Hashing.sha256(rel.byteInputStream())
                    val existing=ctx.outputs.find(job.id,key)
                    if(existing!=null) outcomes+=ItemOutcome(key,ItemStatus.CREATED,existing.id)
                    else try {
                        val mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT)) ?: "application/octet-stream"
                        val uniqueName = SafeNames.unique(usedDisplayNames, SafeNames.basename(file.name))
                        usedDisplayNames += uniqueName.lowercase(Locale.ROOT)
                        val ticket=ctx.outputs.reserve(job.id,key,uniqueName,mime)
                        val record=try {
                            file.inputStream().use { input -> FileOutputStream(ticket.stageFile).use { output ->
                                val buffer=ByteArray(64*1024)
                                while(true) { ctx.checkCancellation(); val n=input.read(buffer); if(n<0) break
                                    require(app.filesDir.usableSpace>=ctx.budget.minFreeBytes+n) { "DISK_BUDGET_EXCEEDED" }
                                    if(n>0) output.write(buffer,0,n)
                                }; output.fd.sync()
                            } }
                            // Arbitrary archive members are bytes, not a claim of decodable media.
                            ctx.outputs.publish(ticket) { require(it.length()==file.length()) { "OUTPUT_VERIFY_FAILED" }; OutputMetadata(subfolder=archiveFolder) }
                        } catch(t:Throwable) { ticket.stageFile.delete(); throw t }
                        outcomes+=ItemOutcome(key,ItemStatus.CREATED,record.id)
                    } catch(cancel:CancellationException) { throw cancel }
                    catch(error:Exception) { outcomes+=ItemOutcome(key,ItemStatus.FAILED,errorCode=stableError(error)) }
                    ctx.report(JobProgress(JobStage.RUNNING,(index+1).toLong(),entries.size.toLong()))
                }
            }
        } finally {
            secretChars?.fill('\u0000')
            directory.deleteRecursively()
        }
        return outcomes
    }
}
