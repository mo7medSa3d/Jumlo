package com.jumlo.app.ui.scan

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.view.MotionEvent
import android.view.Surface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import com.jumlo.app.core.ImageWorkPolicy
import com.jumlo.app.data.scan.DocumentFilterEngine
import com.jumlo.app.data.scan.ScanFilter
import com.jumlo.app.ui.icons.automirrored.rounded.RotateRight
import com.jumlo.app.ui.icons.rounded.AutoAwesome
import com.jumlo.app.ui.icons.rounded.Crop
import com.jumlo.app.ui.icons.rounded.GridView
import java.io.FileOutputStream
import java.util.concurrent.Executors
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.jumlo.app.R
import com.jumlo.app.core.ResourceBudgetPolicy
import com.jumlo.app.data.pdf.SmartScanResultStore
import com.jumlo.app.data.processing.BitmapTransforms
import com.jumlo.app.ui.components.QuietStateCard
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.automirrored.rounded.ArrowBack
import com.jumlo.app.ui.icons.automirrored.rounded.NavigateBefore
import com.jumlo.app.ui.icons.automirrored.rounded.NavigateNext
import com.jumlo.app.ui.icons.rounded.Bolt
import com.jumlo.app.ui.icons.rounded.Check
import com.jumlo.app.ui.icons.rounded.Close
import com.jumlo.app.ui.icons.rounded.Delete
import com.jumlo.app.ui.icons.rounded.Image
import com.jumlo.app.ui.icons.rounded.PictureAsPdf
import com.jumlo.app.ui.theme.QuietTheme
import com.jumlo.app.ui.theme.pressFeedback
import com.jumlo.app.ui.util.rememberAppHaptics
import com.jumlo.app.ui.workspace.DisposeOwnedPreviewBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Full-screen iOS-inspired OLED document scanner camera & page reviewer.
 * Lifecycle-bound camera is created only after the primary Play-services scanner is unavailable.
 */
@Composable
internal fun CameraXScanFallback(
    onScannedPdf: (File) -> Unit,
    onScannedJpegs: (List<File>) -> Unit = {},
    jpegOutput: Boolean = false,
    onBack: () -> Unit,
    externalBusy: Boolean
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptics = rememberAppHaptics()
    val sessionId = rememberSaveable { UUID.randomUUID().toString() }
    val sessionDirectory = remember(sessionId) { File(context.cacheDir, "camera-scan-$sessionId") }
    var pagePaths by rememberSaveable(sessionId) { mutableStateOf(listOf<String>()) }
    var reviewIndex by rememberSaveable(sessionId) { mutableStateOf<Int?>(null) }
    var flashMode by rememberSaveable(sessionId) { mutableStateOf(ImageCapture.FLASH_MODE_AUTO) }
    var initialized by remember { mutableStateOf(false) }
    var permitted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var cameraReady by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf(false) }
    var active by remember { mutableStateOf(true) }
    val latestResult by rememberUpdatedState(onScannedPdf)
    val latestJpegs by rememberUpdatedState(onScannedJpegs)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> permitted = granted }
    val previewView = remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    val highResSelector = remember {
        ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()
    }
    val capture = remember(highResSelector) {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(highResSelector)
            .setJpegQuality(96)
            .setFlashMode(ImageCapture.FLASH_MODE_AUTO)
            .build()
    }
    var reviewEditEpoch by remember { mutableIntStateOf(0) }
    var cropTargetBitmap by remember { mutableStateOf<Pair<String, Bitmap>?>(null) }
    var pageFilters by rememberSaveable(sessionId) { mutableStateOf(mapOf<String, ScanFilter>()) }
    var liveQuad by remember { mutableStateOf<NormalizedQuad?>(null) }
    var liveAspect by remember { mutableFloatStateOf(3f / 4f) }
    var showGrid by rememberSaveable(sessionId) { mutableStateOf(false) }
    var focusTap by remember { mutableStateOf<Pair<Offset, Long>?>(null) }
    val scanDecodeBudget = remember {
        minOf(ImageWorkPolicy.dynamicBudget() / 2L, 64L * 1024 * 1024).coerceAtLeast(24L * 1024 * 1024)
    }
    val mainExecutor = remember { ContextCompat.getMainExecutor(context) }

    LaunchedEffect(focusTap) {
        if (focusTap != null) {
            kotlinx.coroutines.delay(950L)
            focusTap = null
        }
    }

    LaunchedEffect(boundCamera, previewView) {
        val cam = boundCamera
        if (cam != null) {
            previewView.setOnTouchListener { v, event ->
                if (event.action == MotionEvent.ACTION_UP) {
                    focusTap = Offset(event.x, event.y) to android.os.SystemClock.elapsedRealtime()
                    val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                    val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                        .setAutoCancelDuration(3, java.util.concurrent.TimeUnit.SECONDS)
                        .build()
                    runCatching { cam.cameraControl.startFocusAndMetering(action) }
                    v.performClick()
                }
                true
            }
        } else {
            previewView.setOnTouchListener(null)
        }
    }

    LaunchedEffect(flashMode, boundCamera) {
        capture.flashMode = flashMode
    }
    LaunchedEffect(pagePaths.size, reviewIndex) {
        val idx = reviewIndex
        if (idx != null && (pagePaths.isEmpty() || idx !in pagePaths.indices)) {
            reviewIndex = if (pagePaths.isEmpty()) null else pagePaths.lastIndex
        }
    }
    LaunchedEffect(sessionId) {
        try {
            withContext(Dispatchers.IO) { check(sessionDirectory.mkdirs() || sessionDirectory.isDirectory) }
            initialized = true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            error = true
        }
    }
    val hostActivity = remember(context) {
        generateSequence<Context>(context) { current -> (current as? ContextWrapper)?.baseContext?.takeUnless { it === current } }
            .filterIsInstance<Activity>().firstOrNull()
    }
    DisposableEffect(sessionDirectory) {
        active = true
        onDispose {
            active = false
            // Preserve the session across rotation; remove captured pages when leaving the scanner.
            if (hostActivity?.isChangingConfigurations != true) {
                Thread { runCatching { sessionDirectory.deleteRecursively() } }.start()
            }
        }
    }
    DisposableEffect(permitted, lifecycleOwner) {
        var provider: ProcessCameraProvider? = null
        var preview: Preview? = null
        var analysis: ImageAnalysis? = null
        var boundAnalysis: ImageAnalysis? = null
        val analysisExecutor = Executors.newSingleThreadExecutor()
        var lastAnalysisMs = 0L
        var smoothedQuad: NormalizedQuad? = null
        var missedFrames = 0
        var disposed = false
        cameraReady = false
        liveQuad = null
        if (permitted) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                if (!disposed) {
                    try {
                        val cameraProvider = future.get()
                        provider = cameraProvider
                        val selector = if (cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA))
                            CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                        val cameraPreview = Preview.Builder()
                            .setResolutionSelector(highResSelector)
                            .build()
                            .also { it.setSurfaceProvider(previewView.surfaceProvider) }
                        preview = cameraPreview
                        capture.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
                        val imageAnalysis = ImageAnalysis.Builder()
                            .setResolutionSelector(highResSelector)
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()
                            .also { analyzer ->
                                analyzer.setAnalyzer(analysisExecutor) { proxy ->
                                    try {
                                        val now = android.os.SystemClock.elapsedRealtime()
                                        if (!disposed && now - lastAnalysisMs >= 160L) {
                                            lastAnalysisMs = now
                                            val result = detectLiveQuadFromYPlane(proxy)
                                            val raw = result.first
                                            val stabilized = if (raw != null) {
                                                missedFrames = 0
                                                val next = smoothQuad(smoothedQuad, raw)
                                                smoothedQuad = next
                                                next
                                            } else {
                                                missedFrames++
                                                if (missedFrames <= 2) smoothedQuad else {
                                                    smoothedQuad = null
                                                    null
                                                }
                                            }
                                            mainExecutor.execute {
                                                if (!disposed) {
                                                    liveQuad = stabilized
                                                    liveAspect = result.second
                                                }
                                            }
                                        }
                                    } finally {
                                        proxy.close()
                                    }
                                }
                            }
                        analysis = imageAnalysis
                        val groupWithAnalysis = UseCaseGroup.Builder()
                            .addUseCase(cameraPreview)
                            .addUseCase(capture)
                            .addUseCase(imageAnalysis)
                            .apply { previewView.viewPort?.let { setViewPort(it) } }
                            .build()
                        boundCamera = try {
                            boundAnalysis = imageAnalysis
                            cameraProvider.bindToLifecycle(lifecycleOwner, selector, groupWithAnalysis)
                        } catch (_: IllegalArgumentException) {
                            // Low-tier Camera2 hardware supporting <= 2 surface streams binds Preview + ImageCapture cleanly.
                            boundAnalysis = null
                            val coreGroup = UseCaseGroup.Builder()
                                .addUseCase(cameraPreview)
                                .addUseCase(capture)
                                .apply { previewView.viewPort?.let { setViewPort(it) } }
                                .build()
                            cameraProvider.bindToLifecycle(lifecycleOwner, selector, coreGroup)
                        }
                        cameraReady = true
                    } catch (_: Exception) {
                        error = true
                        cameraReady = false
                    }
                }
            }, mainExecutor)
        }
        onDispose {
            disposed = true
            runCatching { analysis?.clearAnalyzer() }
            runCatching { analysisExecutor.shutdown() }
            runCatching { boundCamera?.cameraControl?.enableTorch(false) }
            boundCamera = null
            liveQuad = null
            preview?.let { p ->
                runCatching {
                    if (boundAnalysis != null) provider?.unbind(p, capture, boundAnalysis) else provider?.unbind(p, capture)
                }
            }
            cameraReady = false
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(100)) { uris ->
        if (uris.isNotEmpty() && !busy && !externalBusy) {
            busy = true; error = false
            scope.launch {
                val owned = mutableListOf<File>()
                try {
                    val files = withContext(Dispatchers.IO) {
                        check(pagePaths.size + uris.size <= 100)
                        uris.map { uri ->
                            currentCoroutineContext().ensureActive()
                            val target = File(sessionDirectory, "page-${UUID.randomUUID()}.jpg").also { owned += it }
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                target.outputStream().use { output ->
                                    val buffer = ByteArray(64 * 1024)
                                    var total = 0L
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val read = input.read(buffer); if (read < 0) break
                                        total += read; check(total <= 100L * 1024 * 1024)
                                        check(context.cacheDir.usableSpace >= ResourceBudgetPolicy.minFreeBytes)
                                        output.write(buffer, 0, read)
                                    }
                                    output.fd.sync()
                                }
                            } ?: kotlin.error("SCAN_IMAGE_UNREADABLE")
                            BitmapTransforms.inspect(target)
                            target.path
                        }
                    }
                    pagePaths = pagePaths + files
                    owned.clear()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    error = true
                } finally {
                    withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { owned.forEach(File::delete) }
                    busy = false
                }
            }
        }
    }

    fun launchGallery() {
        try {
            gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: ActivityNotFoundException) {
            error = true
        }
    }

    fun saveAsPdf() {
        if (pagePaths.isEmpty() || busy || externalBusy) return
        val pages = pagePaths.map(::File)
        busy = true; error = false
        scope.launch {
            var owned: File? = null
            try {
                owned = SmartScanResultStore.createPdfFromImages(context,pages)
                if (active) { latestResult(requireNotNull(owned)); owned = null }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                error = true
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { owned?.delete() }
                busy = false
            }
        }
    }

    fun saveAsJpegs() {
        if (pagePaths.isEmpty() || busy || externalBusy) return
        val pages = pagePaths.map(::File)
        busy = true; error = false
        scope.launch {
            var owned: List<File>? = null
            try {
                owned = SmartScanResultStore.copyImagesToCache(context, pages)
                if (active) { latestJpegs(requireNotNull(owned)); owned = null }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                error = true
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { owned?.forEach { it.delete() } }
                busy = false
            }
        }
    }

    fun captureNow() {
        if (!cameraReady || !initialized || busy || externalBusy || pagePaths.size >= 100) return
        haptics.actionClick()
        busy = true; error = false
        capture.targetRotation = previewView.display?.rotation ?: Surface.ROTATION_0
        val file = File(sessionDirectory, "page-${UUID.randomUUID()}.jpg")
        try {
            capture.takePicture(
                ImageCapture.OutputFileOptions.Builder(file).build(),
                mainExecutor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                        if (active) { haptics.captureSuccess(); pagePaths = pagePaths + file.path; busy = false }
                        else kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { runCatching { file.delete() } }
                    }
                    override fun onError(exception: ImageCaptureException) {
                        if (active) { haptics.error(); busy = false; error = true }
                        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { runCatching { file.delete() } }
                    }
                }
            )
        } catch (_: Exception) {
            busy = false; error = true
            scope.launch(Dispatchers.IO) { file.delete() }
        }
    }

    val currentReview = reviewIndex?.takeIf { it in pagePaths.indices }
    androidx.activity.compose.BackHandler(enabled = currentReview != null) { reviewIndex = null }
    LaunchedEffect(currentReview) { if (currentReview == null) cropTargetBitmap = null }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .testTag("scan.cameraFallback")
    ) {
        if (currentReview != null) {
            val path = pagePaths[currentReview]
            val bitmap by produceState<Bitmap?>(null, path, reviewEditEpoch) {
                value = withContext(Dispatchers.IO) {
                    try { BitmapTransforms.decodeSampled(File(path), scanDecodeBudget, maxEdge = 2400).bitmap }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { null }
                    catch (_: OutOfMemoryError) { null }
                }
            }
            DisposeOwnedPreviewBitmap(bitmap)
            DisposeOwnedPreviewBitmap(cropTargetBitmap?.second)
            val currentFilter = pageFilters[path] ?: ScanFilter.ORIGINAL

            cropTargetBitmap?.takeUnless { it.second.isRecycled }?.let { (targetPath, targetBmp) ->
                InteractiveDocumentCropDialog(
                    initialBitmap = targetBmp,
                    autoDetectInitial = true,
                    onApply = { warped ->
                        cropTargetBitmap = null
                        busy = true
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching {
                                    fun writeAtomic(target: File, bmp: Bitmap) {
                                        val tmp = File(target.parentFile, "${target.name}.tmp")
                                        try {
                                            FileOutputStream(tmp).use { out ->
                                                check(bmp.compress(Bitmap.CompressFormat.JPEG, 96, out))
                                                out.fd.sync()
                                            }
                                            if (!tmp.renameTo(target)) {
                                                tmp.copyTo(target, overwrite = true)
                                                tmp.delete()
                                            }
                                        } catch (t: Throwable) {
                                            tmp.delete()
                                            throw t
                                        }
                                    }
                                    val pageFile = File(targetPath)
                                    val origFile = File("$targetPath.orig")
                                    val targetFilter = pageFilters[targetPath] ?: ScanFilter.ORIGINAL
                                    if (targetFilter == ScanFilter.ORIGINAL) {
                                        writeAtomic(pageFile, warped)
                                        origFile.delete()
                                    } else {
                                        // Update uncropped orig source too so subsequent filter toggles preserve the crop.
                                        writeAtomic(origFile, warped)
                                        val enhanced = DocumentFilterEngine.apply(warped, targetFilter)
                                        try {
                                            writeAtomic(pageFile, enhanced)
                                        } finally {
                                            if (enhanced !== warped && !enhanced.isRecycled) enhanced.recycle()
                                        }
                                    }
                                }.isSuccess
                            }
                            if (!warped.isRecycled) warped.recycle()
                            busy = false
                            if (!ok) error = true
                            reviewEditEpoch++
                        }
                    },
                    onDismiss = { cropTargetBitmap = null }
                )
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        onClick = { haptics.actionClick(); reviewIndex = null },
                        shape = CircleShape,
                        color = com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudSurface,
                        border = BorderStroke(1.dp, com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudBorder),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_close), tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                    Text(
                        text = "\u2066${currentReview + 1} / ${pagePaths.size}\u2069",
                        style = QuietTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        modifier = Modifier.semantics { heading() }
                    )
                    Surface(
                        onClick = {
                            haptics.actionClick()
                            pagePaths = pagePaths.filterNot { it == path }
                            pageFilters = pageFilters - path
                            scope.launch(Dispatchers.IO) {
                                File(path).delete()
                                File("$path.orig").delete()
                            }
                            reviewIndex = null
                        },
                        shape = QuietTheme.shapes.pill,
                        color = com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudSurface,
                        border = BorderStroke(1.dp, com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudBorder),
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 16.dp)) {
                            Text(stringResource(R.string.scan_retake_page), style = QuietTheme.typography.metadataStrong, color = Color.White)
                        }
                    }
                }

                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    bitmap?.takeUnless { it.isRecycled }?.let { decoded ->
                        val imageBitmap = remember(decoded) { decoded.asImageBitmap() }
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = stringResource(R.string.jumlo_page_label, currentReview + 1),
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(QuietTheme.shapes.thumbnail),
                            contentScale = ContentScale.Fit
                        )
                    }
                }

                fun applyReviewFilter(nextFilter: ScanFilter) {
                    if (busy || externalBusy || currentFilter == nextFilter) return
                    haptics.selectionToggle()
                    busy = true
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching {
                                val pageFile = File(path)
                                val origFile = File("$path.orig")
                                if (!origFile.isFile) pageFile.copyTo(origFile, overwrite = true)
                                if (nextFilter == ScanFilter.ORIGINAL) {
                                    origFile.copyTo(pageFile, overwrite = true)
                                } else {
                                    BitmapTransforms.decodeSampled(origFile, scanDecodeBudget, maxEdge = 2800).use { rawDecoded ->
                                        val enhanced = DocumentFilterEngine.apply(rawDecoded.bitmap, nextFilter)
                                        try {
                                            val tmp = File(pageFile.parentFile, "${pageFile.name}.tmp")
                                            try {
                                                FileOutputStream(tmp).use { out ->
                                                    check(enhanced.compress(Bitmap.CompressFormat.JPEG, 96, out))
                                                    out.fd.sync()
                                                }
                                                if (!tmp.renameTo(pageFile)) {
                                                    tmp.copyTo(pageFile, overwrite = true)
                                                    tmp.delete()
                                                }
                                            } catch (t: Throwable) {
                                                tmp.delete()
                                                throw t
                                            }
                                        } finally {
                                            if (enhanced !== rawDecoded.bitmap && !enhanced.isRecycled) enhanced.recycle()
                                        }
                                    }
                                }
                            }.isSuccess
                        }
                        busy = false
                        if (ok) {
                            pageFilters = pageFilters + (path to nextFilter)
                        } else {
                            error = true
                        }
                        reviewEditEpoch++
                    }
                }

                val filterChips = remember {
                    listOf(
                        ScanFilter.ORIGINAL to R.string.scan_filter_original,
                        ScanFilter.CLEAN_DOCUMENT to R.string.scan_filter_clean,
                        ScanFilter.CRISP_BW to R.string.scan_filter_bw,
                        ScanFilter.MAGIC_COLOR to R.string.scan_filter_magic
                    )
                }
                LazyRow(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                ) {
                    items(filterChips, key = { it.first.name }) { (f, labelRes) ->
                        val active = currentFilter == f
                        Surface(
                            onClick = { applyReviewFilter(f) },
                            enabled = bitmap?.isRecycled == false && !busy && !externalBusy,
                            shape = QuietTheme.shapes.pill,
                            color = if (active) MaterialTheme.colorScheme.primary else com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudSurface,
                            border = BorderStroke(1.dp, if (active) MaterialTheme.colorScheme.primary else com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudBorder)
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = QuietTheme.typography.metadataStrong,
                                color = if (active) MaterialTheme.colorScheme.onPrimary else Color.White,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = QuietTheme.shapes.dockPill,
                        color = com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudSurface,
                        border = BorderStroke(1.dp, com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudBorder)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                enabled = currentReview > 0 && !busy && !externalBusy,
                                onClick = {
                                    haptics.selectionToggle()
                                    pagePaths = pagePaths.toMutableList().apply { add(currentReview - 1, removeAt(currentReview)) }
                                    reviewIndex = currentReview - 1
                                },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.NavigateBefore, stringResource(R.string.jumlo_move_earlier), tint = Color.White)
                            }
                            IconButton(
                                enabled = currentReview < pagePaths.lastIndex && !busy && !externalBusy,
                                onClick = {
                                    haptics.selectionToggle()
                                    pagePaths = pagePaths.toMutableList().apply { add(currentReview + 1, removeAt(currentReview)) }
                                    reviewIndex = currentReview + 1
                                },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.NavigateNext, stringResource(R.string.jumlo_move_later), tint = Color.White)
                            }
                            IconButton(
                                enabled = bitmap?.isRecycled == false && !busy && !externalBusy,
                                onClick = {
                                    haptics.actionClick()
                                    busy = true
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            runCatching {
                                                val pageFile = File(path)
                                                val origFile = File("$path.orig")
                                                val srcToRotate = origFile.takeIf { it.isFile } ?: pageFile
                                                val rotated = BitmapTransforms.decodeSampled(srcToRotate, scanDecodeBudget, maxEdge = 3200).use { d ->
                                                    val m = android.graphics.Matrix().apply { postRotate(90f) }
                                                    Bitmap.createBitmap(d.bitmap, 0, 0, d.bitmap.width, d.bitmap.height, m, true)
                                                }
                                                fun writeAtomic(target: File, bmp: Bitmap) {
                                                    val tmp = File(target.parentFile, "${target.name}.tmp")
                                                    try {
                                                        FileOutputStream(tmp).use { out ->
                                                            check(bmp.compress(Bitmap.CompressFormat.JPEG, 96, out))
                                                            out.fd.sync()
                                                        }
                                                        if (!tmp.renameTo(target)) {
                                                            tmp.copyTo(target, overwrite = true)
                                                            tmp.delete()
                                                        }
                                                    } catch (t: Throwable) {
                                                        tmp.delete()
                                                        throw t
                                                    }
                                                }
                                                try {
                                                    if (currentFilter == ScanFilter.ORIGINAL) {
                                                        writeAtomic(pageFile, rotated)
                                                        origFile.delete()
                                                    } else {
                                                        writeAtomic(origFile, rotated)
                                                        val enhanced = DocumentFilterEngine.apply(rotated, currentFilter)
                                                        try {
                                                            writeAtomic(pageFile, enhanced)
                                                        } finally {
                                                            if (enhanced !== rotated && !enhanced.isRecycled) enhanced.recycle()
                                                        }
                                                    }
                                                } finally {
                                                    if (!rotated.isRecycled) rotated.recycle()
                                                }
                                            }.isSuccess
                                        }
                                        busy = false
                                        if (!ok) error = true
                                        reviewEditEpoch++
                                    }
                                },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.RotateRight, stringResource(R.string.visual_rotate), tint = Color.White)
                            }
                            IconButton(
                                enabled = bitmap?.isRecycled == false && !busy && !externalBusy,
                                onClick = {
                                    haptics.actionClick()
                                    busy = true
                                    scope.launch {
                                        val highRes = withContext(Dispatchers.IO) {
                                            val sourceFile = File("$path.orig").takeIf { it.isFile } ?: File(path)
                                            runCatching { BitmapTransforms.decodeSampled(sourceFile, scanDecodeBudget, maxEdge = 3200).bitmap }
                                                .getOrNull()
                                        }
                                        busy = false
                                        if (highRes != null) cropTargetBitmap = path to highRes else error = true
                                    }
                                },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(Icons.Rounded.Crop, stringResource(R.string.scan_crop_action), tint = Color.White)
                            }
                            IconButton(
                                enabled = !busy && !externalBusy,
                                onClick = {
                                    haptics.actionClick()
                                    if (jpegOutput) saveAsJpegs() else saveAsPdf()
                                },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(
                                    if (jpegOutput) Icons.Rounded.Image else Icons.Rounded.PictureAsPdf,
                                    stringResource(if (jpegOutput) R.string.scan_save_jpg else R.string.ui_create_pdf),
                                    tint = Color.White
                                )
                            }
                            IconButton(
                                enabled = !busy && !externalBusy,
                                onClick = {
                                    haptics.secondaryAction()
                                    pagePaths = pagePaths.filterNot { it == path }
                                    pageFilters = pageFilters - path
                                    scope.launch(Dispatchers.IO) {
                                        File(path).delete()
                                        File("$path.orig").delete()
                                    }
                                },
                                modifier = Modifier.size(44.dp)
                            ) {
                                Icon(Icons.Rounded.Delete, stringResource(R.string.action_delete), tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        } else {
            if (permitted) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.matchParentSize(),
                    update = { capture.targetRotation = it.display?.rotation ?: Surface.ROTATION_0 }
                )
            }
            val guideColor = Color.White.copy(alpha = 0.35f)
            val detectedLive = liveQuad
            val tapFocusPos = focusTap?.first
            com.jumlo.app.ui.components.RegistrationMarksOverlay(
                modifier = Modifier.matchParentSize(),
                color = Color.White.copy(alpha = 0.55f)
            )
            Canvas(Modifier.matchParentSize()) {
                val frameInset = 16.dp.toPx()
                inset(left = frameInset, right = frameInset, top = 64.dp.toPx(), bottom = 96.dp.toPx()) {
                    if (showGrid) {
                        val thirdsColor = Color.White.copy(alpha = 0.24f)
                        val strokeW = 1.dp.toPx()
                        drawLine(thirdsColor, Offset(size.width / 3f, 0f), Offset(size.width / 3f, size.height), strokeW)
                        drawLine(thirdsColor, Offset(size.width * 2f / 3f, 0f), Offset(size.width * 2f / 3f, size.height), strokeW)
                        drawLine(thirdsColor, Offset(0f, size.height / 3f), Offset(size.width, size.height / 3f), strokeW)
                        drawLine(thirdsColor, Offset(0f, size.height * 2f / 3f), Offset(size.width, size.height * 2f / 3f), strokeW)
                    }
                    drawRoundRect(
                        color = guideColor,
                        cornerRadius = CornerRadius(16.dp.toPx()),
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                }
                if (detectedLive != null) {
                    // Match PreviewView ScaleType.FILL_CENTER projection from analysis frame aspect to screen bounds.
                    val viewAspect = size.width / size.height.coerceAtLeast(1f)
                    val frameAspect = liveAspect.coerceIn(0.25f, 4f)
                    val renderW: Float
                    val renderH: Float
                    if (viewAspect > frameAspect) {
                        renderW = size.width
                        renderH = size.width / frameAspect
                    } else {
                        renderH = size.height
                        renderW = size.height * frameAspect
                    }
                    val offsetX = (size.width - renderW) * 0.5f
                    val offsetY = (size.height - renderH) * 0.5f
                    val pts = listOf(detectedLive.tl, detectedLive.tr, detectedLive.br, detectedLive.bl)
                        .map { Offset(offsetX + it.x * renderW, offsetY + it.y * renderH) }
                    val path = Path().apply {
                        moveTo(pts[0].x, pts[0].y)
                        lineTo(pts[1].x, pts[1].y)
                        lineTo(pts[2].x, pts[2].y)
                        lineTo(pts[3].x, pts[3].y)
                        close()
                    }
                    val lockGreen = com.jumlo.app.ui.theme.LightDocumentSurfaceTokens.cameraLockSuccess
                    drawPath(path = path, color = lockGreen.copy(alpha = 0.14f))
                    drawPath(
                        path = path,
                        color = lockGreen,
                        style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    pts.forEach { pt ->
                        drawCircle(Color.White, radius = 6.dp.toPx(), center = pt)
                        drawCircle(lockGreen, radius = 4.dp.toPx(), center = pt)
                    }
                }
                if (tapFocusPos != null) {
                    drawCircle(
                        color = com.jumlo.app.ui.theme.LightDocumentSurfaceTokens.cameraLockWarning,
                        radius = 28.dp.toPx(),
                        center = tapFocusPos,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(
                        color = com.jumlo.app.ui.theme.LightDocumentSurfaceTokens.cameraLockWarning.copy(alpha = 0.16f),
                        radius = 28.dp.toPx(),
                        center = tapFocusPos
                    )
                }
            }

            if (detectedLive != null) {
                Surface(
                    shape = QuietTheme.shapes.pill,
                    color = com.jumlo.app.ui.theme.LightDocumentSurfaceTokens.cameraLockSuccessContainer.copy(alpha = 0.84f),
                    border = BorderStroke(1.dp, com.jumlo.app.ui.theme.LightDocumentSurfaceTokens.cameraLockSuccess.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 18.dp)
                ) {
                    Text(
                        text = stringResource(R.string.scan_doc_locked),
                        style = QuietTheme.typography.badge,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }

            Row(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = { haptics.actionClick(); onBack() },
                    enabled = !busy && !externalBusy,
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.action_close), tint = Color.White, modifier = Modifier.size(22.dp))
                    }
                }
                if (pagePaths.isNotEmpty()) {
                    Surface(
                        onClick = { haptics.actionClick(); if (jpegOutput) saveAsJpegs() else saveAsPdf() },
                        enabled = !busy && !externalBusy,
                        shape = CircleShape,
                        color = Color.White,
                        modifier = Modifier.size(46.dp).pressFeedback()
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Check, stringResource(if (jpegOutput) R.string.scan_save_jpg else R.string.ui_create_pdf), tint = Color.Black, modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }

            if (!permitted) {
                Box(Modifier.align(Alignment.Center).padding(horizontal = 24.dp)) {
                    QuietStateCard(
                        stringResource(R.string.studio_camera_permission),
                        stringResource(R.string.studio_camera_permission_body),
                        stringResource(R.string.studio_camera_enable),
                        { permission.launch(Manifest.permission.CAMERA) }
                    )
                }
            } else if (error) {
                Box(Modifier.align(Alignment.Center).padding(horizontal = 24.dp)) {
                    QuietStateCard(
                        stringResource(R.string.studio_scan_error),
                        stringResource(R.string.studio_scan_error_body),
                        stringResource(R.string.import_photo_gallery),
                        ::launchGallery,
                        isError = true,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
            }

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (busy || externalBusy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f)) {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                onClick = {
                                    haptics.selectionToggle()
                                    flashMode = when (flashMode) {
                                        ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                                        ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF
                                        else -> ImageCapture.FLASH_MODE_AUTO
                                    }
                                },
                                shape = QuietTheme.shapes.pill,
                                color = if (flashMode == ImageCapture.FLASH_MODE_ON) Color.White else com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudSurfaceElevated,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val flashLabel = stringResource(
                                        when (flashMode) {
                                            ImageCapture.FLASH_MODE_ON -> R.string.scan_flash_on
                                            ImageCapture.FLASH_MODE_OFF -> R.string.scan_flash_off
                                            else -> R.string.scan_flash_auto
                                        }
                                    )
                                    Icon(
                                        Icons.Rounded.Bolt,
                                        contentDescription = flashLabel,
                                        tint = if (flashMode == ImageCapture.FLASH_MODE_ON) Color.Black else Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = flashLabel,
                                        style = QuietTheme.typography.badge,
                                        color = if (flashMode == ImageCapture.FLASH_MODE_ON) Color.Black else Color.White
                                    )
                                }
                            }
                            Surface(
                                onClick = { haptics.selectionToggle(); showGrid = !showGrid },
                                shape = CircleShape,
                                color = if (showGrid) MaterialTheme.colorScheme.primary else com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudSurfaceElevated,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.GridView,
                                        contentDescription = stringResource(R.string.scan_grid_toggle),
                                        tint = if (showGrid) MaterialTheme.colorScheme.onPrimary else Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Surface(
                                onClick = { haptics.actionClick(); launchGallery() },
                                enabled = initialized && !busy && !externalBusy && pagePaths.size < 100,
                                shape = CircleShape,
                                color = com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudSurfaceElevated,
                                modifier = Modifier.size(48.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Rounded.Image,
                                        contentDescription = stringResource(R.string.import_photo_gallery),
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                    val captureLabel = stringResource(R.string.studio_capture_page)
                    Surface(
                        onClick = ::captureNow,
                        enabled = cameraReady && initialized && !busy && !externalBusy && pagePaths.size < 100,
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = BorderStroke(3.dp, Color.White),
                        modifier = Modifier.size(72.dp).pressFeedback().semantics { contentDescription = captureLabel }
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(5.dp)
                                .clip(CircleShape)
                                .background(Color.White)
                        )
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                                val lastPath = pagePaths.lastOrNull()
                                if (lastPath != null) {
                                    val thumb by produceState<Bitmap?>(null, lastPath, reviewEditEpoch) {
                                        value = withContext(Dispatchers.IO) {
                                            try { BitmapTransforms.decodeSampled(File(lastPath), 4L * 1024 * 1024, maxEdge = 160).bitmap }
                                            catch (cancel: CancellationException) { throw cancel }
                                            catch (_: Exception) { null }
                                            catch (_: OutOfMemoryError) { null }
                                        }
                                    }
                                    DisposeOwnedPreviewBitmap(thumb)
                                    Box(
                                        Modifier
                                            .size(50.dp)
                                            .clickable { haptics.actionClick(); reviewIndex = pagePaths.lastIndex }
                                    ) {
                                        Surface(
                                            shape = QuietTheme.shapes.badge,
                                            color = com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudSurface,
                                            border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.75f)),
                                            modifier = Modifier.fillMaxSize()
                                        ) {
                                            thumb?.takeUnless { it.isRecycled }?.let { decoded ->
                                                val imageBitmap = remember(decoded) { decoded.asImageBitmap() }
                                                Image(imageBitmap, stringResource(R.string.studio_scan_page_count, pagePaths.size), Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                            }
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.align(Alignment.TopEnd)
                                        ) {
                                            Text(
                                                text = pagePaths.size.toString(),
                                                style = QuietTheme.typography.badge,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                            if (jpegOutput && pagePaths.isNotEmpty()) {
                                Surface(
                                    onClick = { haptics.actionClick(); saveAsJpegs() },
                                    enabled = !busy && !externalBusy,
                                    shape = QuietTheme.shapes.pill,
                                    color = com.jumlo.app.ui.theme.QuietTheme.documents.cameraHudSurfaceElevated,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                                        Text("JPG", style = QuietTheme.typography.badge, color = Color.White)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun detectLiveQuadFromYPlane(proxy: ImageProxy): Pair<NormalizedQuad?, Float> {
    val plane = proxy.planes.firstOrNull() ?: return null to (3f / 4f)
    val srcW = proxy.width
    val srcH = proxy.height
    if (srcW < 64 || srcH < 64) return null to (3f / 4f)
    val rotation = ((proxy.imageInfo.rotationDegrees % 360) + 360) % 360
    val rotated = rotation == 90 || rotation == 270
    val rotW = if (rotated) srcH else srcW
    val rotH = if (rotated) srcW else srcH
    val aspect = rotW.toFloat() / rotH.coerceAtLeast(1)
    val targetLong = 160
    val scale = targetLong.toFloat() / maxOf(rotW, rotH)
    val outW = (rotW * scale).toInt().coerceAtLeast(48)
    val outH = (rotH * scale).toInt().coerceAtLeast(48)

    val buf = plane.buffer
    val rowStride = plane.rowStride
    val pixStride = plane.pixelStride
    val limit = buf.limit()
    val luma = IntArray(outW * outH)

    for (oy in 0 until outH) {
        val ry = oy * rotH / outH
        val rowOut = oy * outW
        for (ox in 0 until outW) {
            val rx = ox * rotW / outW
            val (sx, sy) = when (rotation) {
                90 -> ry to (srcH - 1 - rx)
                180 -> (srcW - 1 - rx) to (srcH - 1 - ry)
                270 -> (srcW - 1 - ry) to rx
                else -> rx to ry
            }
            val pos = sy * rowStride + sx * pixStride
            luma[rowOut + ox] = if (pos in 0 until limit) buf.get(pos).toInt() and 0xFF else 0
        }
    }
    val quad = DocumentQuadGeometry.detectQuadFromLuma(luma, outW, outH)
    return (if (!quad.isFullFrame() && DocumentQuadGeometry.isValid(quad)) quad else null) to aspect
}

private fun smoothQuad(prev: NormalizedQuad?, raw: NormalizedQuad): NormalizedQuad {
    if (prev == null) return raw
    val alpha = 0.38f
    fun lerp(a: QuadPoint, b: QuadPoint) = QuadPoint(a.x + (b.x - a.x) * alpha, a.y + (b.y - a.y) * alpha)
    val blended = NormalizedQuad(lerp(prev.tl, raw.tl), lerp(prev.tr, raw.tr), lerp(prev.br, raw.br), lerp(prev.bl, raw.bl))
    return if (DocumentQuadGeometry.isValid(blended)) blended else raw
}
