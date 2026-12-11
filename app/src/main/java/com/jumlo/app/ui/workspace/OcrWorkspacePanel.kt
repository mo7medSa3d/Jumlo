package com.jumlo.app.ui.workspace

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jumlo.app.R
import com.jumlo.app.core.DocumentContentAnalyzer
import com.jumlo.app.data.jobs.stableError
import com.jumlo.app.data.ocr.ArabicTesseractOcrEngine
import com.jumlo.app.data.ocr.OcrScript
import com.jumlo.app.ui.AppViewModel
import com.jumlo.app.ui.PreviewFrame
import com.jumlo.app.ui.components.QuietPrimaryButton
import com.jumlo.app.ui.components.userMessageResource
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.rounded.CheckCircle
import com.jumlo.app.ui.icons.rounded.ContentPaste
import com.jumlo.app.ui.icons.rounded.Description
import com.jumlo.app.ui.icons.rounded.Link
import com.jumlo.app.ui.icons.rounded.Share
import com.jumlo.app.ui.util.rememberAppHaptics
import kotlinx.coroutines.delay
import com.jumlo.app.ui.theme.QuietTheme
import kotlinx.coroutines.CancellationException

/** Clean per-page OCR preview with automatic multi-language detection (Arabic, English & more) and copy/export actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OcrWorkspacePanel(
    vm: AppViewModel,
    sourceId: String,
    onExport: () -> Unit,
    exportEnabled: Boolean,
    proAllowed: Boolean = true,
    onOpenPro: (() -> Unit)? = null,
    onTrialConsumed: () -> Unit = {}
) {
    var page by rememberSaveable(sourceId) { mutableIntStateOf(1) }
    var attempts by rememberSaveable(sourceId) { mutableIntStateOf(0) }
    var trialChargedForSource by rememberSaveable(sourceId) { mutableStateOf(false) }
    var copiedRecently by remember(sourceId, page) { mutableStateOf(false) }
    val downloadProgress by ArabicTesseractOcrEngine.downloadProgress.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val haptics = rememberAppHaptics()
    val colors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars
    val frame by produceState<Result<PreviewFrame>?>(null, sourceId, page) {
        value = null
        value = try { Result.success(vm.preview(sourceId, page)) } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { Result.failure(error) }
    }
    DisposeOwnedPreviewBitmap(frame?.getOrNull()?.bitmap)
    val recognized by produceState<Result<String>?>(null, sourceId, page, attempts) {
        value = null
        if (attempts > 0) value = try { Result.success(vm.recognizePage(sourceId, page, OcrScript.AUTO)) } catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { Result.failure(error) }
    }
    LaunchedEffect(recognized) {
        if (recognized?.isSuccess == true && !trialChargedForSource) {
            trialChargedForSource = true
            onTrialConsumed()
        }
    }
    LaunchedEffect(copiedRecently) {
        if (copiedRecently) {
            delay(1800L)
            copiedRecently = false
        }
    }
    fun startRecognize() {
        if (!proAllowed && !trialChargedForSource) {
            onOpenPro?.invoke()
            return
        }
        attempts++
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            @Composable fun Page(modifier: Modifier) {
                Surface(modifier, shape = QuietTheme.shapes.card, color = colors.surfaceContainerLow) {
                    Box(Modifier.height(300.dp), contentAlignment = Alignment.Center) {
                        frame?.getOrNull()?.takeUnless { it.bitmap.isRecycled }?.let { current ->
                            val imageBitmap = remember(current.bitmap) { current.bitmap.asImageBitmap() }
                            Image(imageBitmap, stringResource(R.string.jumlo_page_label, page), Modifier.fillMaxSize().testTag("ocr.page"), contentScale = ContentScale.Fit)
                        } ?: if (frame?.isFailure == true) {
                            Text(stringResource(R.string.msg_preview_unavailable), style = QuietTheme.typography.metadata, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        } else {
                            CircularProgressIndicator(strokeWidth = 2.5.dp)
                        }
                    }
                }
            }
            @Composable fun TextPanel(modifier: Modifier) {
                val extractedText = recognized?.getOrNull().orEmpty()
                val isRtlUi = LocalLayoutDirection.current == LayoutDirection.Rtl
                val docAnalysis = remember(extractedText, isRtlUi) {
                    if (extractedText.isBlank()) null else DocumentContentAnalyzer.analyze(extractedText, isRtl = isRtlUi)
                }
                Surface(modifier, shape = QuietTheme.shapes.card, color = pillars.cardSurface) {
                    Column(Modifier.heightIn(min = 180.dp, max = 320.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.studio_ocr_text), style = QuietTheme.typography.sectionTitle, color = colors.onSurface, modifier = Modifier.semantics { heading() })
                            if (docAnalysis != null) {
                                val categoryName = if (isRtlUi) docAnalysis.category.labelAr else docAnalysis.category.labelEn
                                Text(
                                    stringResource(R.string.ocr_detected_doc_badge, categoryName, docAnalysis.suggestedBaseName),
                                    style = QuietTheme.typography.metadataStrong,
                                    color = colors.primary
                                )
                            } else {
                                Text(
                                    stringResource(R.string.ocr_auto_detect_status),
                                    style = QuietTheme.typography.metadata,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.testTag("ocr.auto-status")
                                )
                            }
                        }
                        Box(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())) {
                            when {
                                attempts == 0 -> QuietPrimaryButton(
                                    stringResource(R.string.studio_ocr_recognize),
                                    onClick = ::startRecognize,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                recognized == null -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val progress = downloadProgress
                                    if (progress != null && progress >= 0f) {
                                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                        Text(
                                            stringResource(R.string.ocr_downloading_arabic_model_pct, (progress * 100).toInt()),
                                            style = QuietTheme.typography.metadata,
                                            color = colors.onSurfaceVariant
                                        )
                                    } else {
                                        LinearProgressIndicator(Modifier.fillMaxWidth())
                                        Text(
                                            stringResource(if (progress != null) R.string.ocr_downloading_arabic_model else R.string.studio_ocr_wait),
                                            style = QuietTheme.typography.metadata,
                                            color = colors.onSurfaceVariant
                                        )
                                    }
                                }
                                recognized?.isFailure == true -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val errorCode = recognized?.exceptionOrNull()?.let(::stableError) ?: "OCR_FAILED"
                                    val errorMessage = if (errorCode == "OCR_ARABIC_MODEL_MISSING") {
                                        stringResource(R.string.ocr_arabic_model_missing_actionable)
                                    } else {
                                        stringResource(userMessageResource(errorCode))
                                    }
                                    Text(
                                        errorMessage,
                                        style = QuietTheme.typography.bodyMedium,
                                        color = colors.error,
                                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                                    )
                                    FilledTonalButton(onClick = ::startRecognize, shape = QuietTheme.shapes.pill) {
                                        Text(stringResource(R.string.interactive_preview_retry))
                                    }
                                }
                                extractedText.isBlank() -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        stringResource(R.string.studio_ocr_empty),
                                        style = QuietTheme.typography.bodyMedium,
                                        color = colors.onSurfaceVariant,
                                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                                    )
                                    FilledTonalButton(onClick = ::startRecognize, shape = QuietTheme.shapes.pill) {
                                        Text(stringResource(R.string.interactive_preview_retry))
                                    }
                                }
                                else -> SelectionContainer {
                                    Text(
                                        extractedText,
                                        Modifier.testTag("ocr.text").fillMaxWidth(),
                                        style = QuietTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                                        color = colors.onSurface
                                    )
                                }
                            }
                        }
                        if (extractedText.isNotBlank()) {
                            val detectedUrl = remember(extractedText) {
                                OCR_URL_REGEX.find(extractedText)?.value?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
                            }
                            val detectedEmail = remember(extractedText) {
                                OCR_EMAIL_REGEX.find(extractedText)?.value
                            }
                            val detectedPhone = remember(extractedText) {
                                OCR_PHONE_REGEX.find(extractedText)?.value?.trim()?.takeIf { ch -> ch.count(Char::isDigit) in 7..16 }
                            }
                            if (detectedUrl != null || detectedEmail != null || detectedPhone != null) {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    detectedPhone?.let { phone ->
                                        item("ocr-phone") {
                                            AssistChip(
                                                onClick = {
                                                    runCatching {
                                                        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                                                    }
                                                },
                                                shape = QuietTheme.shapes.pill,
                                                leadingIcon = { Icon(Icons.Rounded.Link, null, Modifier.size(16.dp)) },
                                                label = { Text(stringResource(R.string.ocr_action_call, phone), style = QuietTheme.typography.metadataStrong) }
                                            )
                                        }
                                    }
                                    detectedEmail?.let { email ->
                                        item("ocr-email") {
                                            AssistChip(
                                                onClick = {
                                                    runCatching {
                                                        context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$email")))
                                                    }
                                                },
                                                shape = QuietTheme.shapes.pill,
                                                leadingIcon = { Icon(Icons.Rounded.Description, null, Modifier.size(16.dp)) },
                                                label = { Text(stringResource(R.string.ocr_action_email), style = QuietTheme.typography.metadataStrong) }
                                            )
                                        }
                                    }
                                    detectedUrl?.let { link ->
                                        item("ocr-link") {
                                            AssistChip(
                                                onClick = {
                                                    runCatching {
                                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
                                                    }
                                                },
                                                shape = QuietTheme.shapes.pill,
                                                leadingIcon = { Icon(Icons.Rounded.Link, null, Modifier.size(16.dp)) },
                                                label = { Text(stringResource(R.string.ocr_action_open_link), style = QuietTheme.typography.metadataStrong) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (extractedText.isNotBlank()) {
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        runCatching {
                                            val send = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, extractedText)
                                            }
                                            context.startActivity(Intent.createChooser(send, context.getString(R.string.ocr_share_text)))
                                        }
                                    },
                                    shape = QuietTheme.shapes.pill,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("ocr.share")
                                ) {
                                    Icon(Icons.Rounded.Share, null, Modifier.size(15.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(stringResource(R.string.action_share), style = QuietTheme.typography.metadataStrong)
                                }
                                FilledTonalButton(
                                    onClick = {
                                        try {
                                            clipboard.setText(AnnotatedString(extractedText))
                                            haptics.actionClick()
                                            copiedRecently = true
                                        } catch (_: RuntimeException) {
                                            vm.notifyMessage("CLIPBOARD_UNAVAILABLE")
                                        }
                                    },
                                    shape = QuietTheme.shapes.pill,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("ocr.copy")
                                ) {
                                    Icon(
                                        if (copiedRecently) Icons.Rounded.CheckCircle else Icons.Rounded.ContentPaste,
                                        null,
                                        Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        stringResource(if (copiedRecently) R.string.about_info_copied else R.string.studio_ocr_copy),
                                        style = QuietTheme.typography.metadataStrong
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (maxWidth >= 660.dp) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { Page(Modifier.weight(1f)); TextPanel(Modifier.weight(1f)) }
            else Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { Page(Modifier.fillMaxWidth()); TextPanel(Modifier.fillMaxWidth()) }
        }
        frame?.getOrNull()?.let { DocumentPageControls(page, it.count) { page = it } }
    }
}

/** Explain the installed model's exact script limit without guessing the language from an empty scan. */
@Composable
internal fun OcrLanguageNotice() {
    Text(
        text = stringResource(R.string.ocr_scanned_arabic_limit),
        modifier = Modifier.fillMaxWidth().testTag("ocr.script-limitation"),
        style = QuietTheme.typography.metadataStrong,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

private val OCR_URL_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
private val OCR_EMAIL_REGEX = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
private val OCR_PHONE_REGEX = Regex("""(?<!\d)(?:\+?\d[\d\s\-()]{6,16}\d)(?!\d)""")
