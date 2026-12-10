package com.jumlo.app.ui.workspace

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.semantics.Role
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.automirrored.rounded.NavigateBefore
import com.jumlo.app.ui.icons.automirrored.rounded.NavigateNext
import com.jumlo.app.ui.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jumlo.app.R
import com.jumlo.app.data.engine.PureDomainAlgorithms
import com.jumlo.app.data.jobs.CapabilityRegistry
import com.jumlo.app.data.jobs.stableError
import com.jumlo.app.data.processing.BatchRenameSettings
import com.jumlo.app.model.*
import com.jumlo.app.ui.AppViewModel
import com.jumlo.app.ui.PreviewFrame
import com.jumlo.app.ui.components.*
import com.jumlo.app.ui.theme.QuietTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

private data class RenamePreviewInput(val names:List<String>,val settings:BatchRenameSettings)
private data class RenamePreviewState(val input:RenamePreviewInput,val result:Result<List<String>>)

private val VISUAL_PAGE_SELECTION_TOOLS = setOf("pdf_04","pdf_05","pdf_06","pdf_07","pdf_long_image","pdf_crop","pdf_stamp","pdf_ocr","pdf_to_docx","pdf_to_pptx")
private val PDF_OVERLAY_TOOLS = setOf("pdf_signature","pdf_stamp")
private val MULTI_SOURCE_MINIMUM_TOOLS = setOf("pdf_03","pdf_signature","img_join")
private val ZIP_MIME_TYPES = setOf("application/zip","application/x-zip-compressed")
private val PRESET_SUPPORTED_TOOLS = setOf("pdf_compress","pdf_02","pdf_07","pdf_stamp","img_01","img_02","img_04","img_bg_remove","img_watermark")
private val DEDICATED_PREVIEW_TOOLS = setOf("img_01","img_03","img_02","img_04","img_join","img_watermark","pdf_crop","pdf_signature","pdf_stamp","pdf_02","pdf_ocr")
private val SINGLE_PDF_EDITOR_TOOLS = setOf("pdf_04", "pdf_05", "pdf_06")
private val GEOMETRY_EDITOR_TOOLS = setOf("img_03","img_04","pdf_crop","pdf_privacy_redact")
private val TRANSFORMED_IMAGE_TOOLS = setOf("img_02","img_join")
private val VISUAL_IMAGE_SETTINGS_TOOLS = setOf("pdf_compress","pdf_07","pdf_long_image","pdf_02")
private val PRIMARY_FIELDS_TOOLS = setOf("file_07","file_08","file_encrypted_zip","file_batch_rename","pdf_protect","pdf_nup","pdf_privacy_redact")
private val RENAME_TOKEN_CHIPS = listOf("{name}","{n}","{date}")

/** Retains the original public call shape, including positional and trailing-lambda callers. */
@Composable fun WorkspaceScreen(
    vm:AppViewModel,form:WorkspaceDraft,imported:List<SourceRef>,busy:Boolean,urls:String,reduceMotion:Boolean,
    onImport:()->Unit,onPhotos:()->Unit,onExecute:()->Unit
) = WorkspaceScreen(vm,form,imported,busy,urls,reduceMotion,onImport,onPhotos,
    onPrintPages=null,onBack={},onExecute=onExecute)

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun WorkspaceScreen(
    vm:AppViewModel,form:WorkspaceDraft,imported:List<SourceRef>,busy:Boolean,urls:String,reduceMotion:Boolean,
    onImport:()->Unit,onPhotos:()->Unit,
    onPrintPages:((String,List<Pair<Int,Int>>)->Unit)?,onBack:()->Unit = {},onOpenPro:(()->Unit)? = null,onExecute:()->Unit
) {
    val tool=form.toolId
    val processingPresets by vm.processingPresets.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val allOutputs by vm.outputs.collectAsStateWithLifecycle()
    val proEntitlement by vm.proEntitlement.collectAsStateWithLifecycle()
    val inputSpec = remember(tool, form.watermarkUseImage, form.flag1) { ToolInputPolicy.resolve(tool, form) }
    val recentCompatible = remember(allOutputs, inputSpec, settings.outputFolderIds, settings.lockedFolderIds, settings.fileFolders) {
        val foldersById = settings.fileFolders.associateBy { it.id }
        allOutputs.filter { out ->
            if (com.jumlo.app.ui.files.isOutputLockedByVault(out.id, settings, foldersById)) return@filter false
            val m = out.mimeType
            inputSpec.mimeTypes.any { allowed ->
                allowed == "*/*" || allowed.equals(m, ignoreCase = true) ||
                    (allowed.endsWith("/*") && m.startsWith(allowed.removeSuffix("*"), ignoreCase = true))
            }
        }.take(6)
    }
    val isProTool = com.jumlo.app.data.billing.ProFeaturePolicy.isProTool(tool)
    val proQuotaLeft = com.jumlo.app.data.billing.ProFeaturePolicy.remainingFreeTrials(settings.proTrialsUsed)
    val proAllowed = com.jumlo.app.data.billing.ProFeaturePolicy.canRunTool(tool, proEntitlement.isPro, settings.proTrialsUsed)
    val download=tool.startsWith("dl_")
    val viewer=tool=="pdf_01"
    var previewId by rememberSaveable(tool, form.sourceIds) {mutableStateOf<String?>(null)}
    var renamePreviewOpen by rememberSaveable(tool, form.sourceIds) {mutableStateOf(false)}

    // Auto-detect encryption status on pdf_protect so the user sees only Protect OR Unlock cleanly.
    LaunchedEffect(tool, form.sourceIds) {
        if (tool == "pdf_protect" && form.sourceIds.size == 1) {
            val encrypted = vm.isPdfEncrypted(form.sourceIds.single())
            vm.updateForm { it.copy(flag1 = encrypted) }
        }
    }
    // Populate smart defaults on tool entry so no manual typing is required on the main workspace.
    val defaultWatermark = stringResource(R.string.watermark_preset_confidential)
    LaunchedEffect(tool) {
        when(tool) {
            "pdf_stamp" -> if(form.text1.isBlank() && !form.flag1) vm.updateForm { it.copy(text1=defaultWatermark) }
            "img_watermark" -> if(form.text1.isBlank() && !form.flag1) vm.updateForm { it.copy(text1="Jumlo") }
            "file_batch_rename" -> vm.updateForm { it.copy(text1=it.text1.ifBlank { "{name}_{n}" }, num1=it.num1.ifBlank { "1" },
                renameDate=it.renameDate.ifBlank { java.time.LocalDate.now().toString() }) }
        }
    }

    val queue=remember(form.sourceIds,imported) {val indexed=imported.associateBy {it.id};form.sourceIds.mapNotNull(indexed::get)}
    if(viewer) {
        ViewerWorkspace(vm,queue,onImport,onBack=onBack)
        return
    }
    var selectedSourceId by rememberSaveable(tool, form.sourceIds) { mutableStateOf<String?>(null) }
    val preview=remember(queue,selectedSourceId) {
        queue.firstOrNull {it.id==selectedSourceId && (it.mimeType?.startsWith("image/")==true || it.mimeType=="application/pdf")}
            ?: queue.firstOrNull {it.mimeType?.startsWith("image/")==true || it.mimeType=="application/pdf"}
    }
    val visualPageSelection=tool in VISUAL_PAGE_SELECTION_TOOLS
    val editorSource=remember(tool,queue,preview) {
        if(tool in PDF_OVERLAY_TOOLS) queue.firstOrNull { it.mimeType=="application/pdf" } else preview
    }
    val overlayImage=remember(tool,queue) {
        if(tool in PDF_OVERLAY_TOOLS) queue.firstOrNull { it.mimeType?.startsWith("image/")==true } else null
    }
    val minimum=if(tool in MULTI_SOURCE_MINIMUM_TOOLS ||
        (tool=="img_watermark" && form.flag1) || (tool=="pdf_stamp" && form.watermarkUseImage)) 2 else 1
    val inputMismatch=remember(tool,queue,form.watermarkUseImage) { queue.any {source->
        val mime=source.mimeType
        when {
            tool=="pdf_signature" ->
                queue.count { it.mimeType=="application/pdf" }!=1 ||
                    queue.any { it.mimeType!="application/pdf" && it.mimeType?.startsWith("image/")!=true } ||
                    queue.count { it.mimeType?.startsWith("image/")==true } > 1
            tool=="pdf_stamp" && form.watermarkUseImage ->
                queue.size!=2 || queue.count { it.mimeType=="application/pdf" }!=1 ||
                    queue.count { it.mimeType?.startsWith("image/")==true }!=1
            mime==null || mime=="application/octet-stream" -> false
            tool=="pdf_ocr" -> mime!="application/pdf" && !mime.startsWith("image/")
            tool=="pdf_02" || tool.startsWith("img_") -> !mime.startsWith("image/")
            tool.startsWith("pdf_") -> mime!="application/pdf"
            tool=="office_to_pdf" -> mime !in ToolInputPolicy.OFFICE_MIMES
            tool=="file_08" -> mime !in ZIP_MIME_TYPES
            else -> false
        }
    }}
    val pagePickerSource=remember(queue,visualPageSelection,tool,form.watermarkUseImage) {
        queue.filter {it.mimeType=="application/pdf"}.singleOrNull()?.takeIf {
            visualPageSelection && (queue.size==1 || tool=="pdf_stamp" && form.watermarkUseImage)
        }
    }
    val settingsError=remember(form,urls) {
        if(viewer) null else runCatching {
            form.executionSettings(if(download) "validation-only" else null)
            if(download && urls.isNotBlank()) {
                val lines=urls.lineSequence().map {it.trim()}.filter {it.isNotEmpty()}.toList()
                require(lines.size<=100 && (tool=="dl_03" || lines.size==1)) {"INVALID_DOWNLOAD_LIST"}
                lines.forEach { line ->
                    if(com.jumlo.app.core.DownloadLinkPolicy.requiresMediaExtractor(line)) {
                        throw com.jumlo.app.data.jobs.OperationFailure("MEDIA_SELECTION_REQUIRED")
                    }
                    com.jumlo.app.core.HttpPolicy.url(
                        com.jumlo.app.core.DownloadLinkPolicy.resolveDirectUrl(line),
                        form.cleartextConsent
                    )
                }
            }
        }.exceptionOrNull()?.let(::stableError)
    }
    val countValid=when(tool) {
        "pdf_07","pdf_long_image","file_08","pdf_04","pdf_05","pdf_06","pdf_crop",
        "pdf_compress","pdf_protect","pdf_nup","pdf_privacy_redact","pdf_ocr","pdf_to_docx","pdf_to_pptx","office_to_pdf" -> queue.size==1
        "pdf_signature" -> queue.size==2
        "pdf_stamp" -> queue.size==if(form.watermarkUseImage) 2 else 1
        "file_encrypted_zip" -> !form.flag1 || queue.size==1
        else -> true
    }
    val renameInput=remember(form,queue) {
        if(tool=="file_batch_rename") runCatching {
            RenamePreviewInput(queue.map {it.displayName},Json.decodeFromString<BatchRenameSettings>(form.executionSettings()))
        }.getOrNull() else null
    }
    val computedRename by produceState<RenamePreviewState?>(initialValue=null,key1=renameInput) {
        value=null
        renameInput?.let {input ->
            value=withContext(Dispatchers.Default) {
                RenamePreviewState(input,runCatching {PureDomainAlgorithms.batchRenamePreview(input.names,input.settings.pattern,input.settings.startAt,input.settings.date)})
            }
        }
    }
    // Never enable a new pattern using the previous pattern's successful preview.
    val renamePreview=computedRename?.takeIf {it.input==renameInput}?.result
    val proposedNames=renamePreview?.getOrNull()
    val ready=CapabilityRegistry.enabled(tool) && !busy && !inputMismatch && settingsError==null && countValid &&
        (tool!="file_encrypted_zip" || form.secret1.isNotEmpty()) &&
        (tool!="pdf_protect" || form.secret1.isNotEmpty() || (!form.flag1 && form.secret2.isNotEmpty())) &&
        (tool!="pdf_05" || !form.flag2 || form.flag1 || form.pages.isNotBlank()) &&
        (tool!="file_batch_rename" || proposedNames!=null) &&
        (tool!="pdf_signature" || form.signaturePlacements.isNotEmpty()) &&
        (if(download) urls.isNotBlank() else queue.size>=minimum)
    Column(Modifier.fillMaxSize().imePadding()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val wide = maxWidth >= 680.dp
            LazyColumn(
                Modifier.fillMaxSize().testTag("workspace.scroll"),
                contentPadding = PaddingValues(horizontal = if (wide) 24.dp else 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
            if(!CapabilityRegistry.enabled(tool)) item(key="tool-unavailable",contentType="notice") {Text(stringResource(R.string.ui_tool_unavailable),color=MaterialTheme.colorScheme.error,modifier=Modifier.semantics { liveRegion = LiveRegionMode.Polite })}
            if(!download) {
                val emptyTitleRes = when(inputSpec.kind) {
                    ToolInputKind.PDF_SINGLE -> R.string.ui_choose_pdf_single
                    ToolInputKind.PDF_MULTI -> R.string.ui_choose_pdf_multi
                    ToolInputKind.IMAGES -> R.string.ui_choose_images
                    ToolInputKind.PDF_OR_IMAGE -> R.string.ui_choose_pdf_or_image
                    ToolInputKind.OFFICE -> R.string.ui_choose_office
                    ToolInputKind.ZIP_SINGLE -> R.string.ui_choose_zip
                    ToolInputKind.ANY_FILES -> R.string.ui_choose_inputs
                }
                val emptyBodyRes = when(inputSpec.kind) {
                    ToolInputKind.PDF_SINGLE -> R.string.ui_choose_pdf_single_body
                    ToolInputKind.PDF_MULTI -> R.string.ui_choose_pdf_multi_body
                    ToolInputKind.IMAGES -> R.string.ui_choose_images_body
                    ToolInputKind.PDF_OR_IMAGE -> R.string.ui_choose_pdf_or_image_body
                    ToolInputKind.OFFICE -> R.string.ui_choose_office_body
                    ToolInputKind.ZIP_SINGLE -> R.string.ui_choose_zip_body
                    ToolInputKind.ANY_FILES -> R.string.ui_choose_inputs_body
                }
                val filesBtnRes = when(inputSpec.kind) {
                    ToolInputKind.PDF_SINGLE -> R.string.import_pdf_single
                    ToolInputKind.PDF_MULTI -> R.string.import_pdf_multi
                    ToolInputKind.IMAGES -> R.string.import_images_from_files
                    ToolInputKind.PDF_OR_IMAGE -> R.string.import_pdf_or_file
                    ToolInputKind.OFFICE -> R.string.import_office_file
                    ToolInputKind.ZIP_SINGLE -> R.string.import_zip_file
                    ToolInputKind.ANY_FILES -> R.string.import_device_files
                }
                if(queue.isEmpty()) {
                    item(key="empty-inputs",contentType="state-card") {
                        QuietStateCard(
                            stringResource(emptyTitleRes),
                            stringResource(emptyBodyRes),
                            stringResource(if (inputSpec.kind == ToolInputKind.IMAGES) R.string.import_photo_gallery else filesBtnRes),
                            if (inputSpec.kind == ToolInputKind.IMAGES) onPhotos else onImport
                        )
                    }
                    if(inputSpec.showPhotoGallery) {
                        item(key="inputs-photos",contentType="action-button") {
                            QuietTonalButton(
                                stringResource(if (inputSpec.kind == ToolInputKind.IMAGES) filesBtnRes else R.string.import_photo_gallery),
                                if (inputSpec.kind == ToolInputKind.IMAGES) onImport else onPhotos,
                                Modifier.fillMaxWidth()
                            )
                        }
                    }
                    if (recentCompatible.isNotEmpty()) {
                        item(key = "recent-compatible-strip", contentType = "recent-pick") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.workspace_recent_pick_title),
                                    style = QuietTheme.typography.metadataStrong,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.semantics { heading() }
                                )
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    items(recentCompatible, key = { "recent-pick:${it.id}" }, contentType = { "recent-pick-card" }) { rec ->
                                        Surface(
                                            onClick = { if (!busy) vm.attachRecentOutput(rec) },
                                            enabled = !busy,
                                            shape = QuietTheme.shapes.card,
                                            color = QuietTheme.pillars.cardSurface,
                                            border = androidx.compose.foundation.BorderStroke(1.dp, QuietTheme.pillars.cardBorder),
                                            modifier = Modifier.width(196.dp).testTag("workspace.recent.${rec.id}")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                NeonOutputPreview(rec, Modifier.size(44.dp))
                                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        text = rec.displayName,
                                                        style = QuietTheme.typography.metadataStrong,
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                        maxLines = 1,
                                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = formatBytes(rec.sizeBytes),
                                                        style = QuietTheme.typography.metadata,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    item(key="inputs",contentType="action-row") {
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            if(inputSpec.kind == ToolInputKind.IMAGES) {
                                QuietTonalButton(stringResource(R.string.import_photo_gallery),onPhotos,Modifier.weight(1f))
                                QuietTonalButton(stringResource(filesBtnRes),onImport,Modifier.weight(1f))
                            } else {
                                QuietTonalButton(stringResource(filesBtnRes),onImport,Modifier.weight(1f))
                                if(inputSpec.showPhotoGallery)
                                    QuietTonalButton(stringResource(R.string.import_photo_gallery),onPhotos,Modifier.weight(1f))
                            }
                        }
                    }
                }
                val supportsPresets = processingPresets.isNotEmpty() || tool in PRESET_SUPPORTED_TOOLS
                if(!viewer && queue.isNotEmpty() && supportsPresets) item(key="processing-presets",contentType="presets") {
                    ProcessingPresetsPanel(form,processingPresets,
                        onSave=vm::saveProcessingPreset,
                        onApply=vm::applyProcessingPreset,
                        onDelete=vm::deleteProcessingPreset)
                }
                if(queue.size>1) item(key="visual-source-order",contentType="source-order") {
                    SourceOrderStrip(vm,queue,preview?.id,
                        if(tool=="img_watermark" && form.flag1) queue.getOrNull(1)?.id else null,
                        onSelect={selectedSourceId=it},onMove=vm::moveSource,renamed=proposedNames)
                }
                if(preview!=null && tool !in DEDICATED_PREVIEW_TOOLS && !(tool in SINGLE_PDF_EDITOR_TOOLS && queue.size==1))
                    item(key="preview-${preview.id}",contentType="preview") {
                        InputPreview(vm,preview.id,reduceMotion,isFullViewer=viewer,
                            raster=if(tool=="pdf_07") form else null)
                    }
                if(pagePickerSource!=null)
                    item(key="pdf-visual-editor-${pagePickerSource.id}",contentType="pdf-editor") { PdfPageEditor(vm,pagePickerSource.id,form,vm::updateForm,
                        onPrint={pages->onPrintPages?.invoke(pagePickerSource.id,pages)},printEnabled=onPrintPages!=null) }
                if(editorSource!=null && tool in GEOMETRY_EDITOR_TOOLS) {
                    item(key="visual-geometry-editor",contentType="geometry-editor") {
                        VisualDocumentEditor(vm,editorSource.id,form,vm::updateForm)
                    }
                }
                if(tool=="pdf_signature" && editorSource?.mimeType=="application/pdf") item(key="signature-placement-editor",contentType="signature-editor") {
                    SignaturePlacementEditor(vm,editorSource.id,overlayImage?.id,form,vm::updateForm,onImportImage=onPhotos)
                }
                if(tool=="pdf_stamp" && editorSource?.mimeType=="application/pdf") {
                    item(key="visual-watermark-editor",contentType="watermark-editor") {
                        VisualWatermarkEditor(vm,editorSource.id,form,vm::updateForm,overlayImage?.id,onPhotos)
                    }
                }

                if(tool=="img_watermark" && queue.isNotEmpty() && !inputMismatch) item(key="image-watermark-editor",contentType="watermark-editor") {
                    val logoId = queue.getOrNull(1)?.id?.takeIf { form.flag1 }
                    val baseId = preview?.id?.takeUnless { it == logoId } ?: queue.first().id
                    VisualWatermarkEditor(vm, baseId, form, vm::updateForm, logoId, onPhotos)
                }
                if(tool in TRANSFORMED_IMAGE_TOOLS && preview!=null && !inputMismatch) item(key="transformed-image-preview",contentType="image-preview") {
                    val ids=remember(tool,queue,preview.id) { if(tool=="img_join") queue.map {it.id} else listOf(preview.id) }
                    ImageResultPreview(vm,ids,form)
                }
                // Background auto-encoding disabled for img_04 so the user controls compression directly without background CPU drain.
                if(tool == "img_01" && preview!=null && !inputMismatch) item(key="encoded-image-preview",contentType="encoded-preview") {
                    EncodedImagePreviewPanel(vm,preview.id,form)
                }
                if(queue.isNotEmpty() && (tool.startsWith("img_") || tool in VISUAL_IMAGE_SETTINGS_TOOLS)) {
                    item(key="visual-intuitive-controls",contentType="settings") {
                        VisualImageSettings(form,vm::updateForm)
                    }
                }
                if(tool=="pdf_02" && preview!=null) item(key="paper-preview",contentType="paper-preview") {
                    ImagePdfPreview(vm,preview.id,form,vm::updateForm)
                }
                // Background PDF compression pre-calculation disabled to avoid CPU drain; user controls strength directly (1-100).
                if(tool=="pdf_ocr" && queue.size==1 && !inputMismatch) item(key="ocr-result-panel",contentType="ocr-panel") {
                    OcrWorkspacePanel(
                        vm = vm,
                        sourceId = queue.single().id,
                        onExport = onExecute,
                        exportEnabled = ready,
                        selectedScript = form.text1.ifBlank { "AUTO" },
                        onSelectScript = { s -> vm.updateForm { it.copy(text1 = s) } },
                        proAllowed = proAllowed,
                        onOpenPro = onOpenPro,
                        onTrialConsumed = { if (!proEntitlement.isPro) vm.recordProTrialUse() }
                    )
                }
                if(tool=="office_to_pdf" && queue.isNotEmpty() && !inputMismatch) item(key="office-scope-note",contentType="notice") {
                    Text(stringResource(R.string.rebuild_office_note), style=QuietTheme.typography.metadata, color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if(queue.isNotEmpty() && tool in PRIMARY_FIELDS_TOOLS) item(key="primary-tool-settings",contentType="settings") {
                    WorkspaceFields(form,vm::updateForm)
                }
                if(queue.isNotEmpty()) item(key="input-count",contentType="metadata") {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.ui_input_count,queue.size),style=QuietTheme.typography.metadataStrong,modifier=Modifier.semantics { heading() })
                        TextButton(onClick={ vm.clearQueue() }, enabled=!busy, modifier=Modifier.heightIn(min=48.dp)) {
                            Text(stringResource(R.string.ui_clear_all), style=QuietTheme.typography.metadataStrong)
                        }
                    }
                }
                if(queue.isNotEmpty() && !countValid && !(tool=="pdf_signature" && queue.size==1 && queue.first().mimeType=="application/pdf")) item(key="source-count-help",contentType="notice") {
                    Text(stringResource(R.string.watermark_correct_source_count),
                        style=QuietTheme.typography.metadata,color=MaterialTheme.colorScheme.error,modifier=Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                itemsIndexed(queue,key={_,it->it.id},contentType={_,_->"input"}) {index,source->
                    val detail=proposedNames?.getOrNull(index)?.let {stringResource(R.string.ui_rename_preview_name,it)} ?: formatBytes(source.sizeBytes)
                    com.jumlo.app.ui.components.FileMenuRow(source.displayName,detail,if(source.mimeType?.startsWith("image/")==true || source.mimeType=="application/pdf") ({previewId=source.id}) else null) {close->
                        if(source.mimeType?.startsWith("image/")==true || source.mimeType=="application/pdf") DropdownMenuItem(text={Text(stringResource(R.string.action_preview))},onClick={close();previewId=source.id})
                        if(index>0) DropdownMenuItem(text={Text(stringResource(R.string.action_move_up))},onClick={close();vm.moveSource(index,-1)})
                        if(index<queue.lastIndex) DropdownMenuItem(text={Text(stringResource(R.string.action_move_down))},onClick={close();vm.moveSource(index,1)})
                        DropdownMenuItem(text={Text(stringResource(R.string.action_remove))},onClick={close();vm.removeSource(source.id)})
                    }
                }
            } else item(key="url",contentType="url-input") {
                val clipboard=LocalClipboardManager.current
                TextField(urls,vm::setUrls,label={Text(stringResource(if(tool=="dl_03") R.string.workspace_direct_urls_batch else R.string.workspace_direct_url_single))},modifier=Modifier.fillMaxWidth(),shape=QuietTheme.shapes.card,colors=borderlessFieldColors(),minLines=if(tool=="dl_03") 4 else 2,textStyle=MaterialTheme.typography.bodyLarge.copy(textDirection=TextDirection.Ltr),trailingIcon={IconButton(onClick={
                    try {
                        val pasted=clipboard.getText()?.text?.takeIf {it.isNotBlank()}
                        if(pasted==null) vm.notifyMessage("CLIPBOARD_EMPTY") else vm.setUrls(pasted)
                    }
                    catch(_:RuntimeException) { vm.notifyMessage("CLIPBOARD_UNAVAILABLE") }
                }) {Icon(Icons.Rounded.ContentPaste,stringResource(R.string.action_paste))}})
                Text(stringResource(R.string.workspace_direct_url_hint),style=QuietTheme.typography.metadata)
                // Live per-line validation: the batch tool parses the list before anything is sent.
                val batchStatus=remember(urls,tool) {
                    if(tool=="dl_03" && urls.isNotBlank()) runCatching { com.jumlo.app.data.engine.PureDomainAlgorithms.parseBatchUrls(urls) }.getOrNull() else null
                }
                batchStatus?.let { candidates ->
                    val (valid, duplicates, invalid) = remember(candidates) {
                        var v = 0; var d = 0; var inv = 0
                        for (c in candidates) when (c.status) {
                            com.jumlo.app.model.UrlValidationStatus.VALID -> v++
                            com.jumlo.app.model.UrlValidationStatus.DUPLICATE -> d++
                            com.jumlo.app.model.UrlValidationStatus.UNSUPPORTED_PROTOCOL,
                            com.jumlo.app.model.UrlValidationStatus.MALFORMED -> inv++
                        }
                        Triple(v, d, inv)
                    }
                    Text(stringResource(R.string.workspace_batch_valid_links,valid,candidates.size),style=QuietTheme.typography.metadataStrong)
                    if(duplicates>0) Text(stringResource(R.string.workspace_batch_duplicates,duplicates),style=QuietTheme.typography.metadata,color=MaterialTheme.colorScheme.tertiary,modifier=Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if(invalid>0) Text(stringResource(R.string.workspace_batch_invalid_links,invalid),style=QuietTheme.typography.metadata,color=MaterialTheme.colorScheme.error,modifier=Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
                Text(stringResource(R.string.rebuild_download_privacy),style=QuietTheme.typography.metadata)
            }
            if(!viewer) {
                val hasMessages = tool=="file_batch_rename" || inputMismatch || settingsError!=null || (tool=="pdf_03" && queue.size==1)
                if(hasMessages) item(key="essential-settings",contentType="messages") {
                    Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        if(tool=="file_batch_rename") {
                            if(renameInput!=null && renamePreview==null) Text(stringResource(R.string.ui_rename_checking),style=QuietTheme.typography.metadata)
                            renamePreview?.exceptionOrNull()?.let {Text(stringResource(userMessageResource(stableError(it))),color=MaterialTheme.colorScheme.error,modifier=Modifier.semantics { liveRegion = LiveRegionMode.Polite })}
                            if(!proposedNames.isNullOrEmpty()) TextButton(onClick={renamePreviewOpen=true},modifier=Modifier.heightIn(min=48.dp)) {Text(stringResource(R.string.ui_rename_preview_open,proposedNames.size))}
                        }
                        if(inputMismatch) Text(stringResource(R.string.msg_file_type),color=MaterialTheme.colorScheme.error,style=QuietTheme.typography.metadata,modifier=Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        settingsError?.let {Text(stringResource(userMessageResource(it)),color=MaterialTheme.colorScheme.error,style=QuietTheme.typography.metadata,modifier=Modifier.semantics { liveRegion = LiveRegionMode.Polite })}
                        if(tool=="pdf_03" && queue.size==1) Text(stringResource(R.string.ui_merge_minimum),color=MaterialTheme.colorScheme.error,style=QuietTheme.typography.metadata,modifier=Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    }
                }
            }
        }
        }
        if(!viewer) {
            Surface(color=MaterialTheme.colorScheme.surface, modifier=Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth()) {
                    HorizontalDivider(thickness=1.dp, color=QuietTheme.pillars.cardBorder.copy(alpha=0.7f))
                    Column(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=12.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val blockingHintRes = if (!ready && !busy && queue.isNotEmpty() && !inputMismatch && settingsError == null) {
                            when {
                                !countValid && tool == "pdf_signature" -> R.string.workspace_hint_signature_required
                                !countValid && minimum >= 2 -> R.string.workspace_hint_need_two_sources
                                (tool == "pdf_protect" || tool == "file_encrypted_zip") && form.secret1.isEmpty() -> R.string.workspace_hint_password_required
                                tool == "pdf_05" && form.flag2 && form.pages.isBlank() -> R.string.workspace_hint_split_pages_required
                                else -> null
                            }
                        } else null
                        blockingHintRes?.let { hintRes ->
                            Text(
                                text = stringResource(hintRes),
                                style = QuietTheme.typography.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
                            )
                        }
                        if (com.jumlo.app.data.billing.ProFeaturePolicy.ENFORCE_PRO_PAYWALL && isProTool && !proEntitlement.isPro && onOpenPro != null) {
                            val pillars = QuietTheme.pillars
                            Surface(
                                onClick = onOpenPro,
                                shape = QuietTheme.shapes.pill,
                                color = pillars.proContainer.copy(alpha = 0.65f),
                                border = androidx.compose.foundation.BorderStroke(0.75.dp, pillars.proBorder.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth().testTag("workspace.pro.banner")
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    androidx.compose.foundation.Image(
                                        painter = androidx.compose.ui.res.painterResource(R.drawable.ic_pro_crown_glyph),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = if (proQuotaLeft > 0) stringResource(R.string.pro_trial_remaining, proQuotaLeft)
                                        else stringResource(R.string.pro_trial_exhausted),
                                        style = QuietTheme.typography.metadata,
                                        color = pillars.proOnContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = stringResource(R.string.pro_upgrade_cta_short),
                                        style = QuietTheme.typography.metadataStrong.copy(fontWeight = FontWeight.Bold),
                                        color = pillars.proPrimary
                                    )
                                }
                            }
                        }
                        if(busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom=2.dp))
                        QuietPrimaryButton(text=when(tool) {
                            "pdf_to_docx"->stringResource(R.string.rebuild_word_action)
                            "pdf_to_pptx"->stringResource(R.string.rebuild_slides_action)
                            "office_to_pdf"->stringResource(R.string.workspace_action_office_to_pdf)
                            "pdf_ocr"->stringResource(R.string.rebuild_ocr_action)
                            "pdf_02"->stringResource(R.string.ui_create_pdf)
                            "pdf_03"->stringResource(R.string.ui_merge_files,queue.size)
                            "pdf_04"->stringResource(R.string.workspace_action_save_order)
                            "pdf_05"->stringResource(if(form.text4=="EXTRACT_SINGLE") R.string.workspace_action_extract_pages else R.string.workspace_action_split_pdf)
                            "pdf_06"->stringResource(R.string.workspace_action_extract_pages)
                            "pdf_07","pdf_long_image"->stringResource(R.string.workspace_action_export_images)
                            "pdf_compress"->stringResource(R.string.workspace_action_compress_pdf)
                            "pdf_signature"->stringResource(R.string.workspace_action_sign_pdf)
                            "pdf_stamp","img_watermark"->stringResource(R.string.workspace_action_apply_watermark)
                            "pdf_protect"->stringResource(if(form.flag1) R.string.workspace_action_unlock_pdf else R.string.workspace_action_protect_pdf)
                            "pdf_crop"->stringResource(R.string.workspace_action_crop_pdf)
                            "pdf_nup"->stringResource(R.string.workspace_action_create_nup)
                            "pdf_privacy_redact"->stringResource(R.string.workspace_action_redact_pdf)
                            "img_01"->stringResource(R.string.workspace_action_convert_images)
                            "img_02"->stringResource(R.string.workspace_action_resize_images)
                            "img_03"->stringResource(R.string.workspace_action_crop_images)
                            "img_04"->stringResource(R.string.workspace_action_compress_images)
                            "img_bg_remove"->stringResource(R.string.workspace_action_remove_bg)
                            "img_join"->stringResource(R.string.workspace_action_create_collage)
                            "file_07"->stringResource(R.string.workspace_action_create_zip)
                            "file_08"->stringResource(R.string.workspace_action_extract_zip)
                            "file_encrypted_zip"->stringResource(if(form.flag1) R.string.workspace_action_extract_zip else R.string.workspace_action_create_zip)
                            "file_batch_rename"->stringResource(R.string.workspace_action_rename_files)
                            else->stringResource(if(download) R.string.workspace_queue_download else R.string.workspace_process_files)
                        },onClick={ if (proAllowed) onExecute() else onOpenPro?.invoke() ?: onExecute() },modifier=Modifier.fillMaxWidth(),enabled=ready)
                    }
                }
            }
        }
    }
    previewId?.let {id->AlertDialog(onDismissRequest={previewId=null},title={Text(stringResource(R.string.dialog_preview_title),modifier=Modifier.semantics { heading() })},text={InputPreview(vm,id,reduceMotion,isFullViewer=true)},confirmButton={TextButton(onClick={previewId=null},modifier=Modifier.heightIn(min=48.dp)) {Text(stringResource(R.string.action_close))}})}
    if(renamePreviewOpen && proposedNames!=null && proposedNames.size==queue.size) AlertDialog(
        onDismissRequest={renamePreviewOpen=false},
        title={Text(stringResource(R.string.ui_rename_preview_title),modifier=Modifier.semantics { heading() })},
        text={
            LazyColumn(Modifier.heightIn(max=420.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                itemsIndexed(proposedNames,key={index,_->queue[index].id},contentType={_,_->"rename-preview"}) {index,name ->
                    Column {
                        Text(queue[index].displayName,style=QuietTheme.typography.bodyMedium.copy(textDirection=TextDirection.Content))
                        Text(stringResource(R.string.ui_rename_preview_name,name),style=QuietTheme.typography.metadata.copy(textDirection=TextDirection.Content),color=MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton={TextButton(onClick={renamePreviewOpen=false},modifier=Modifier.heightIn(min=48.dp)) {Text(stringResource(R.string.action_close))}}
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun InputPreview(
    vm:AppViewModel,sourceId:String,reduceMotion:Boolean=false,
    isFullViewer:Boolean=false,raster:WorkspaceDraft?=null
) {
    var pageCount by rememberSaveable(sourceId) { mutableIntStateOf(1) }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { pageCount.coerceAtLeast(1) })
    val scope = rememberCoroutineScope()
    var scale by remember(sourceId, pagerState.currentPage) { mutableFloatStateOf(1f) }
    var offset by remember(sourceId, pagerState.currentPage) { mutableStateOf(Offset.Zero) }
    var currentDims by remember(sourceId) { mutableStateOf<Pair<Int,Int>?>(null) }

    Surface(
        shape = QuietTheme.shapes.card,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isFullViewer) 440.dp else 300.dp)
                    .clip(QuietTheme.shapes.card)
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    .clipToBounds()
            ) {
                HorizontalPager(
                    state = pagerState,
                    userScrollEnabled = scale <= 1.02f,
                    modifier = Modifier.fillMaxSize()
                ) { pageIndex ->
                    val pageNumber = pageIndex + 1
                    var frame by remember(sourceId, pageNumber) { mutableStateOf<PreviewFrame?>(null) }
                    var failure by remember(sourceId, pageNumber) { mutableStateOf<String?>(null) }
                    var loading by remember(sourceId, pageNumber) { mutableStateOf(true) }
                    var retry by remember(sourceId, pageNumber) { mutableIntStateOf(0) }

                    LaunchedEffect(sourceId, pageNumber, retry) {
                        loading = true; failure = null; frame = null
                        try {
                            val loaded = vm.preview(sourceId, pageNumber)
                            frame = loaded
                            if (loaded.count > 0 && loaded.count != pageCount) {
                                pageCount = loaded.count
                            }
                            if (pageIndex == pagerState.currentPage) {
                                currentDims = loaded.width to loaded.height
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            failure = stableError(error)
                        } finally {
                            loading = false
                        }
                    }
                    LaunchedEffect(frame,pagerState.currentPage) {
                        if(pageIndex==pagerState.currentPage) currentDims=frame?.let {it.width to it.height}
                    }
                    // RenderThread can retain a displayed bitmap after composition disposal.
                    // Release through normal ownership instead of recycling a live frame.

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(sourceId, pageNumber,pagerState.currentPage) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        if (scale > 1.05f) {
                                            scale = 1f
                                            offset = Offset.Zero
                                        } else {
                                            scale = 2.5f
                                        }
                                    }
                                )
                            }
                            .pointerInput(sourceId, pageNumber,pagerState.currentPage) {
                                awaitEachGesture {
                                    var zooming = false
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val pressed = event.changes.count { it.pressed }
                                        if (pressed == 0) break
                                        if (pressed >= 2 || scale > 1.01f || zooming) {
                                            if (pressed >= 2) zooming = true
                                            val zoom = event.calculateZoom()
                                            val pan = event.calculatePan()
                                            val newScale = (scale * zoom).coerceIn(1f, 4f)
                                            scale = newScale
                                            if (newScale > 1.01f) {
                                                val maxPanX = (size.width * (newScale - 1f)) / 2f
                                                val maxPanY = (size.height * (newScale - 1f)) / 2f
                                                offset = Offset(
                                                    x = (offset.x + pan.x).coerceIn(-maxPanX, maxPanX),
                                                    y = (offset.y + pan.y).coerceIn(-maxPanY, maxPanY)
                                                )
                                            } else {
                                                offset = Offset.Zero
                                            }
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (loading) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                                QuietShimmerSkeleton(reduceMotion = reduceMotion)
                            }
                        }
                        failure?.let {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = stringResource(userMessageResource(it)),
                                    color = MaterialTheme.colorScheme.error,
                                    style = QuietTheme.typography.bodyMedium,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                                )
                                TextButton(onClick = { retry++ }, modifier = Modifier.heightIn(min = 48.dp)) {
                                    Text(stringResource(R.string.interactive_preview_retry))
                                }
                            }
                        }
                        frame?.takeUnless { it.bitmap.isRecycled }?.let { current ->
                            val rasterFilter=remember(raster?.grayscale) {
                                if(raster?.grayscale==true) ColorFilter.colorMatrix(ColorMatrix().apply {setToSaturation(0f)})
                                else null
                            }
                            val currentBitmap = remember(current.bitmap) { current.bitmap.asImageBitmap() }
                            Image(
                                bitmap = currentBitmap,
                                contentDescription = stringResource(R.string.dialog_preview_title),
                                modifier = Modifier
                                    .fillMaxSize().testTag("preview.bitmap")
                                    .graphicsLayer {
                                        scaleX = if (pageIndex == pagerState.currentPage) scale else 1f
                                        scaleY = if (pageIndex == pagerState.currentPage) scale else 1f
                                        translationX = if (pageIndex == pagerState.currentPage) offset.x else 0f
                                        translationY = if (pageIndex == pagerState.currentPage) offset.y else 0f
                                    },
                                contentScale = ContentScale.Fit,
                                colorFilter = rasterFilter
                            )
                        }
                    }
                }

                if (scale > 1.05f) {
                    Surface(
                        onClick = { scale = 1f; offset = Offset.Zero },
                        shape = QuietTheme.shapes.pill,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                        modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Rounded.ZoomOutMap, null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(
                                text = "${(scale * 100).toInt()}% · ${stringResource(R.string.ui_preview_reset_zoom)}",
                                style = QuietTheme.typography.badge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietBadge(
                        text = stringResource(R.string.ui_page_indicator, pagerState.currentPage + 1, pageCount),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    currentDims?.let { (w, h) ->
                        val dimensions=if(raster!=null) {
                            val scale=draftNumber(raster.dpi,144).coerceIn(36,600)/72f
                            "${kotlin.math.round(w*scale).toInt()} × ${kotlin.math.round(h*scale).toInt()} px"
                        } else "${w} × ${h}"
                        Text(dimensions,style=QuietTheme.typography.metadata,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (pageCount > 1) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(
                            enabled = pagerState.currentPage > 0,
                            onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.NavigateBefore, stringResource(R.string.action_previous))
                        }
                        IconButton(
                            enabled = pagerState.currentPage < pageCount - 1,
                            onClick = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) } },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.NavigateNext, stringResource(R.string.action_next))
                        }
                    }
                }
            }
            Text(
                text = stringResource(R.string.ui_preview_zoom_hint),
                style = QuietTheme.typography.metadata,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Operation-defining content controls; accessible in Advanced settings and direct tests. */
@Composable fun ContentToolSettings(form:WorkspaceDraft,edit:((WorkspaceDraft)->WorkspaceDraft)->Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        when(form.toolId) {
            "img_watermark" -> {
                Toggle(stringResource(R.string.field_use_second_logo),form.flag1) {v->edit {it.copy(flag1=v)}}
                if(form.flag1) Text(stringResource(R.string.ui_watermark_logo_required),style=QuietTheme.typography.metadata)
                else {
                    PresetChipsRow(listOf("Jumlo",stringResource(R.string.watermark_preset_confidential),stringResource(R.string.watermark_preset_draft)),form.text1,{v->edit {it.copy(text1=v)}})
                    Field(stringResource(R.string.field_watermark_text),form.text1,{v->edit {it.copy(text1=v)}})
                }
            }
            "pdf_stamp" -> {
                PresetChipsRow(listOf(stringResource(R.string.watermark_preset_confidential),stringResource(R.string.watermark_preset_draft),stringResource(R.string.watermark_preset_sample)),form.text1,{v->edit {it.copy(text1=v)}})
                Field(stringResource(R.string.field_watermark_text),form.text1,{v->edit {it.copy(text1=v)}})
                Toggle(stringResource(R.string.field_add_page_numbers),form.flag1) {v->edit {it.copy(flag1=v)}}
            }
        }
    }
}

@Composable private fun Field(label:String,value:String,onValue:(String)->Unit,numeric:Boolean=false,secret:Boolean=false,ltrValue:Boolean=false) {
    var revealed by rememberSaveable(label) { mutableStateOf(false) }
    TextField(value,{onValue(it.take(512))},label={Text(label)},modifier=Modifier.fillMaxWidth(),shape=QuietTheme.shapes.card,colors=borderlessFieldColors(),singleLine=true,
        textStyle=if(ltrValue) LocalTextStyle.current.copy(textDirection=TextDirection.Ltr) else LocalTextStyle.current,
        keyboardOptions=KeyboardOptions(keyboardType=when{numeric->KeyboardType.Decimal;secret->KeyboardType.Password;else->KeyboardType.Text}),
        trailingIcon=if(secret) ({ IconButton(onClick={revealed=!revealed},modifier=Modifier.size(48.dp)) {
            Icon(Icons.Rounded.Visibility,stringResource(if(revealed) R.string.studio_password_hide else R.string.studio_password_show))
        } }) else null,
        visualTransformation=if(secret && !revealed) PasswordVisualTransformation() else VisualTransformation.None)
    if(secret && value.isNotEmpty()) {
        val strength = passwordStrength(value)
        val strengthLabel = stringResource(when(strength) { 2 -> R.string.studio_password_strong; 1 -> R.string.studio_password_fair; else -> R.string.studio_password_weak })
        LinearProgressIndicator(progress={ (strength + 1) / 3f }, modifier=Modifier.fillMaxWidth(),
            color=if(strength==0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.studio_password_strength,strengthLabel),style=QuietTheme.typography.metadata)
    }
}

/** A local usability hint only; password length is never logged or transmitted. */
internal fun passwordStrength(value:String):Int = when {
    value.length >= 14 && value.any(Char::isLetter) && value.any { !it.isLetter() } -> 2
    value.length >= 10 -> 1
    else -> 0
}

@Composable private fun Options(label:String,options:List<String>,selected:String,onSelect:(String)->Unit) {
    Text(label,style=QuietTheme.typography.metadataStrong,modifier=Modifier.semantics { heading() })
    LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) { items(options,key={it},contentType={"option-chip"}) { choice -> FilterChip(selected==choice,{onSelect(choice)},shape=QuietTheme.shapes.pill,border=null,label={Text(choice,style=QuietTheme.typography.metadataStrong)}) } }
}
@Composable private fun LabeledOptions(label:String,options:List<Pair<String,String>>,selected:String,onSelect:(String)->Unit) {
    Text(label,style=QuietTheme.typography.metadataStrong,modifier=Modifier.semantics { heading() })
    LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        items(options,key={it.first},contentType={"option-chip"}) { (value, display) ->
            FilterChip(selected==value,{onSelect(value)},shape=QuietTheme.shapes.pill,border=null,label={Text(display,style=QuietTheme.typography.metadataStrong)})
        }
    }
}
@Composable private fun Toggle(label:String,checked:Boolean,onChange:(Boolean)->Unit) { Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(value=checked,role=Role.Switch,onValueChange=onChange),verticalAlignment=Alignment.CenterVertically) {Text(label,Modifier.weight(1f));Switch(checked,null)} }

@Composable private fun WorkspaceFields(f:WorkspaceDraft,edit:((WorkspaceDraft)->WorkspaceDraft)->Unit) {
    QuietCard {
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if(f.toolId.startsWith("img_")) {
                Options(stringResource(R.string.field_output_format),listOf("JPEG","PNG","WEBP"),f.format) { value->edit {it.copy(format=value)} }
                if(f.format!="PNG") InteractiveIntSlider(stringResource(R.string.field_quality),draftNumber(f.quality,85),1,100,85) {v->edit {it.copy(quality=v.toString())}}
                PresetChipsRow(listOf("converted_","IMG_","Photo_"),f.prefix,{value->edit {it.copy(prefix=value)}})
                Field(stringResource(R.string.field_output_prefix),f.prefix,{value->edit {it.copy(prefix=value)}})
                Text(stringResource(R.string.field_image_policy_note),style=QuietTheme.typography.metadata)
            }
            when(f.toolId) {
                "img_02" -> {
                    if(f.percentage.isBlank() && f.longestEdge.isBlank()) {
                        InteractiveIntSlider(stringResource(R.string.field_target_width),draftNumber(f.width,1600),1,8192,1600) {v->edit {it.copy(width=v.toString())}}
                        InteractiveIntSlider(stringResource(R.string.field_target_height),draftNumber(f.height,1600),1,8192,1600) {v->edit {it.copy(height=v.toString())}}
                    }
                    InteractiveIntSlider(stringResource(R.string.field_percentage_opt),draftNumber(f.percentage,100),1,400,100) {v->edit {it.copy(percentage=v.toString(),longestEdge="")}}
                    InteractiveIntSlider(stringResource(R.string.field_longest_edge_opt),draftNumber(f.longestEdge,1920),64,8192,1920) {v->edit {it.copy(longestEdge=v.toString(),percentage="")}}
                    LabeledOptions(
                        label=stringResource(R.string.field_fit_strategy),
                        options=listOf(
                            "FIT" to stringResource(R.string.ui_fit_contain),
                            "FILL" to stringResource(R.string.ui_fit_cover),
                            "PAD" to stringResource(R.string.ui_fit_pad),
                            "STRETCH" to stringResource(R.string.ui_fit_stretch)
                        ),
                        selected=f.fit
                    ) {v->edit {it.copy(fit=v)}}
                    Toggle(stringResource(R.string.field_allow_upscaling),f.allowUpscaling) {v->edit {it.copy(allowUpscaling=v)}}
                }
                "img_03","img_04" -> {
                    Text(stringResource(R.string.field_crop_hint),style=QuietTheme.typography.metadata)
                    Options(stringResource(R.string.field_clockwise_rotation),listOf("0","90","180","270"),(f.turns*90).toString()) {v->edit {it.copy(turns=v.toInt()/90)}}
                    Toggle(stringResource(R.string.field_flip_horizontal),f.flipX) {v->edit {it.copy(flipX=v)}};Toggle(stringResource(R.string.field_flip_vertical),f.flipY) {v->edit {it.copy(flipY=v)}}
                }
                "pdf_02" -> {
                    LabeledOptions(
                        label=stringResource(R.string.jumlo_paper_mode),
                        options=listOf(
                            "AUTO" to stringResource(R.string.ui_orient_auto),
                            "A4" to "A4", "LETTER" to "Letter",
                            "CUSTOM" to stringResource(R.string.jumlo_custom_paper)
                        ),selected=f.paperMode
                    ) { mode -> edit {it.copy(paperMode=mode)} }
                    if(f.paperMode == "CUSTOM") {
                        InteractiveIntSlider(stringResource(R.string.field_paper_width),draftNumber(f.paperWidth,595),72,1440,595) {v->edit {it.copy(paperWidth=v.toString())}}
                        InteractiveIntSlider(stringResource(R.string.field_paper_height),draftNumber(f.paperHeight,842),72,1440,842) {v->edit {it.copy(paperHeight=v.toString())}}
                    }
                    InteractiveIntSlider(stringResource(R.string.field_margin_mm),draftNumber(f.margin,10),0,100,10) {v->edit {it.copy(margin=v.toString())}}
                    LabeledOptions(
                        label=stringResource(R.string.field_orientation),
                        options=listOf(
                            "AUTO" to stringResource(R.string.ui_orient_auto),
                            "PORTRAIT" to stringResource(R.string.ui_orient_portrait),
                            "LANDSCAPE" to stringResource(R.string.ui_orient_landscape)
                        ),
                        selected=f.orientation
                    ) {v->edit {it.copy(orientation=v)}}
                    Toggle(stringResource(R.string.field_fill_page),f.fill) {v->edit {it.copy(fill=v)}}
                    Toggle(stringResource(R.string.field_keep_original_quality), f.flag1) { v ->
                        edit { it.copy(flag1 = v, quality = if (v) "100" else "85") }
                    }
                }
                "pdf_07","pdf_long_image" -> {
                    PageSelectionSummary(f.pages,R.string.ui_pages_selection_title,true)
                    if (f.toolId == "pdf_07") {
                        Toggle(stringResource(R.string.field_keep_original_quality), f.flag1) { v ->
                            edit {
                                if (v) it.copy(flag1 = true, format = "PNG", quality = "100", dpi = "300")
                                else it.copy(flag1 = false)
                            }
                        }
                    }
                    val defaultDpi = if(f.toolId=="pdf_long_image") 300 else 200
                    val defaultQ = if(f.toolId=="pdf_long_image") 100 else 85
                    InteractiveIntSlider(stringResource(R.string.field_dpi),draftNumber(f.dpi,defaultDpi),36,600,defaultDpi) {v->edit {it.copy(dpi=v.toString())}}
                    Options(stringResource(R.string.field_output_format),listOf("PNG","JPEG"),f.format) {v->edit {it.copy(format=v)}}
                    if(f.format=="JPEG") InteractiveIntSlider(stringResource(R.string.field_quality),draftNumber(f.quality,defaultQ),1,100,defaultQ) {v->edit {it.copy(quality=v.toString())}}
                    if(f.toolId=="pdf_long_image") Toggle(stringResource(R.string.s10_keep_original_image_quality),f.flag1) {v->edit {it.copy(flag1=v)}}
                    Toggle(stringResource(R.string.field_grayscale),f.grayscale) {v->edit {it.copy(grayscale=v)}}
                    Text(stringResource(R.string.field_raster_note),style=QuietTheme.typography.metadata)
                }
                "file_07" -> {
                    PresetChoices(stringResource(R.string.field_zip_level),listOf(
                        "0" to R.string.interactive_zip_store,"1" to R.string.interactive_zip_fast,
                        "6" to R.string.interactive_zip_balanced,"9" to R.string.interactive_zip_maximum),f.zipLevel) {v->edit {it.copy(zipLevel=v)}}
                    InteractiveIntSlider(stringResource(R.string.field_zip_level),draftNumber(f.zipLevel,6),0,9,6) {v->edit {it.copy(zipLevel=v.toString())}}
                    Field(stringResource(R.string.s10_zip_optional_password),f.secret1,{v->edit {it.copy(secret1=v)}},secret=true)
                    Text(stringResource(R.string.interactive_zip_note),style=QuietTheme.typography.metadata)
                }
                "file_08" -> {
                    Field(stringResource(R.string.s10_zip_optional_password),f.secret1,{v->edit {it.copy(secret1=v)}},secret=true)
                    Text(stringResource(R.string.field_zip_extract_note),style=QuietTheme.typography.metadata)
                }
                "pdf_03" -> { Text(stringResource(R.string.field_merge_note),style=QuietTheme.typography.metadata) }
                "pdf_05" -> {
                    val extractSingle = f.text4 == "EXTRACT_SINGLE"
                    LabeledOptions(
                        label=stringResource(R.string.p2_pdf_split_mode_label),
                        options=listOf(
                            "SPLIT" to stringResource(R.string.p2_pdf_split_mode_split),
                            "EXTRACT_SINGLE" to stringResource(R.string.p2_pdf_split_mode_extract)
                        ),
                        selected=if(extractSingle) "EXTRACT_SINGLE" else "SPLIT"
                    ) {v->
                        if(v=="EXTRACT_SINGLE") edit {it.copy(text4="EXTRACT_SINGLE",flag1=false,flag2=false)}
                        else edit {it.copy(text4="")}
                    }
                    if(extractSingle) {
                        PageSelectionSummary(f.pages,R.string.ui_pages_selection_title,true)
                    } else {
                        Toggle(stringResource(R.string.field_split_every_n),f.flag1) {v->edit {it.copy(flag1=v,text4="")}}
                        if(f.flag1) InteractiveIntSlider(stringResource(R.string.field_pages_per_part),draftNumber(f.num1,1),1,1000,1) {v->edit {it.copy(num1=v.toString())}}
                        else PageSelectionSummary(f.pages,if(f.flag2) R.string.jumlo_split_markers else R.string.ui_pages_selection_title,!f.flag2)
                    }
                }
                "pdf_06" -> { PageSelectionSummary(f.pages,R.string.ui_pages_selection_title,true) }
                "pdf_04" -> { Text(stringResource(R.string.ui_pages_edit_visual),style=QuietTheme.typography.metadata); Options(stringResource(R.string.field_rotate_degrees),listOf("0","90","180","270"),f.num1) {v->edit {it.copy(num1=v,pageEdits=emptyList())}} }
                "pdf_crop" -> { PageSelectionSummary(f.pages,R.string.ui_pages_selection_title,true); Text(stringResource(R.string.field_crop_hint),style=QuietTheme.typography.metadata) }
                "pdf_nup" -> {
                    Options(stringResource(R.string.field_nup_count), listOf("2", "4"), f.num1.ifBlank { "2" }) { v -> edit { it.copy(num1 = v) } }
                    InteractiveIntSlider(stringResource(R.string.field_nup_col_gap), draftNumber(f.num2, 10), 0, 36, 10) { v -> edit { it.copy(num2 = v.toString()) } }
                    if (f.num1 == "4") {
                        InteractiveIntSlider(stringResource(R.string.field_nup_row_gap), draftNumber(f.num3, 10), 0, 36, 10) { v -> edit { it.copy(num3 = v.toString()) } }
                    }
                    Toggle(stringResource(R.string.field_grayscale), f.grayscale) { v -> edit { it.copy(grayscale = v) } }
                }
                "pdf_privacy_redact" -> {
                    PageSelectionSummary(f.pages, R.string.ui_pages_selection_title, true)
                    Toggle(stringResource(R.string.field_redact_white), f.flag1) { v -> edit { it.copy(flag1 = v) } }
                }
                "pdf_compress" -> {
                    val quality = f.quality.toIntOrNull() ?: 52
                    val strength = (((95 - quality.coerceIn(8, 95)) * 99.0 / 87.0).toInt() + 1).coerceIn(1, 100)
                    val sliderLabel = stringResource(R.string.field_compress_slider, strength)
                    InteractiveIntSlider(sliderLabel, strength, 1, 100, 50) { v ->
                        val targetDpi = (300 - ((v - 1) * 264.0 / 99.0)).toInt().coerceIn(36, 300)
                        val targetQuality = (95 - ((v - 1) * 87.0 / 99.0)).toInt().coerceIn(8, 95)
                        edit { it.copy(num1 = targetDpi.toString(), quality = targetQuality.toString(), num2 = "") }
                    }
                    Text(stringResource(R.string.field_compress_note), style = QuietTheme.typography.metadata)
                }
                "pdf_stamp" -> {
                    ContentToolSettings(f,edit)
                    PageSelectionSummary(f.pages,R.string.ui_pages_selection_title,true)
                }
                "pdf_signature" -> Text(stringResource(R.string.field_signature_note),style=QuietTheme.typography.metadata)
                "pdf_protect" -> {
                    if (f.flag1) {
                        QuietBadge(stringResource(R.string.pdf_protect_detected_locked), MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                        Field(stringResource(R.string.field_current_password),f.secret1,{v->edit {it.copy(secret1=v)}},secret=true)
                    } else {
                        Field(stringResource(R.string.field_user_password),f.secret1,{v->edit {it.copy(secret1=v)}},secret=true)
                        GeneratePasswordButton {v->edit {it.copy(secret1=v)}}
                        Text(stringResource(R.string.studio_permissions),style=QuietTheme.typography.sectionTitle,modifier=Modifier.semantics { heading() })
                        Toggle(stringResource(R.string.studio_allow_print),f.allowPrinting) {v->edit {it.copy(allowPrinting=v)}}
                        Toggle(stringResource(R.string.studio_allow_copy),f.allowCopy) {v->edit {it.copy(allowCopy=v)}}
                        Toggle(stringResource(R.string.studio_allow_modify),f.allowModify) {v->edit {it.copy(allowModify=v)}}
                        Toggle(stringResource(R.string.studio_allow_annotations),f.allowAnnotations) {v->edit {it.copy(allowAnnotations=v)}}
                        Toggle(stringResource(R.string.studio_allow_forms),f.allowForms) {v->edit {it.copy(allowForms=v)}}
                    }
                }
                "pdf_to_docx","pdf_to_pptx","pdf_ocr" -> PageSelectionSummary(f.pages,R.string.ui_pages_selection_title,true)
                "img_watermark" -> {
                    ContentToolSettings(f,edit)
                    InteractiveIntSlider(stringResource(R.string.field_opacity_percent),draftNumber(f.num1,40),1,100,40) {v->edit {it.copy(num1=v.toString())}}
                }
                "img_join" -> {
                    LabeledOptions(
                        label=stringResource(R.string.field_layout),
                        options=listOf(
                            "GRID2" to stringResource(R.string.ui_layout_grid2),
                            "HSTRIP" to stringResource(R.string.ui_layout_hstrip),
                            "VSTRIP" to stringResource(R.string.ui_layout_vstrip)
                        ),
                        selected=f.text1.ifBlank{"GRID2"}
                    ) {v->edit {it.copy(text1=v)}}
                    InteractiveIntSlider(stringResource(R.string.field_gap_px),draftNumber(f.num1,8),0,500,8) {v->edit {it.copy(num1=v.toString())}}
                }
                "file_batch_rename" -> {
                    Field(stringResource(R.string.field_rename_pattern),f.text1,{v->edit {it.copy(text1=v)}},ltrValue=true)
                    PresetChipsRow(listOf("{name}_{n}","{date}_{name}","{name}"),f.text1,{v->edit {it.copy(text1=v)}})
                    Text(stringResource(R.string.studio_rename_patterns),style=QuietTheme.typography.metadataStrong,modifier=Modifier.semantics { heading() })
                    LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        items(RENAME_TOKEN_CHIPS,key={it},contentType={"token-chip"}) { token ->
                            FilterChip(selected=false,shape=QuietTheme.shapes.pill,border=null,onClick={edit {it.copy(text1=(it.text1+token).take(512))}},label={Text(token)})
                        }
                    }
                    InteractiveCounter(stringResource(R.string.field_start_number),draftNumber(f.num1,1),0,1000000) {v->edit {it.copy(num1=v.toString())}}
                    Text(stringResource(R.string.field_rename_note),style=QuietTheme.typography.metadata)
                    Text(stringResource(R.string.ui_rename_copy_note),style=QuietTheme.typography.metadata)
                }
                "file_encrypted_zip" -> { Toggle(stringResource(R.string.tool_extract_zip),f.flag1) {v->edit {it.copy(flag1=v)}}; Field(stringResource(R.string.field_zip_password),f.secret1,{v->edit {it.copy(secret1=v)}},secret=true); if(!f.flag1) GeneratePasswordButton {v->edit {it.copy(secret1=v)}}; Text(stringResource(R.string.field_encrypted_zip_note),style=QuietTheme.typography.metadata) }
                "dl_02","dl_03" -> {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        shape = QuietTheme.shapes.card
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.nav_downloads),
                                    style = QuietTheme.typography.metadataStrong.copy(fontWeight = FontWeight.Bold)
                                )
                                Text(
                                    text = if(f.outputName.isNotBlank() && f.outputName != "download.bin") f.outputName else stringResource(R.string.workspace_direct_url_hint),
                                    style = QuietTheme.typography.metadata.copy(textDirection = TextDirection.Content),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
            if (f.toolId !in setOf("file_08", "file_batch_rename")) {
                HorizontalDivider(color = QuietTheme.pillars.cardBorder.copy(alpha = 0.6f))
                Field(stringResource(R.string.ui_custom_output_name), f.outputName, { value -> edit { it.copy(outputName = value) } })
                Text(stringResource(R.string.ui_output_name_auto), style = QuietTheme.typography.metadata)
            }
        }
    }
}
