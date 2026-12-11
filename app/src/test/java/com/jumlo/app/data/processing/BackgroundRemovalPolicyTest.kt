package com.jumlo.app.data.processing

import android.graphics.Color
import com.jumlo.app.core.OutputFileChoice
import com.jumlo.app.core.OutputWorkflowPolicy
import com.jumlo.app.model.WorkspaceDraft
import com.jumlo.app.ui.workspace.ToolInputKind
import com.jumlo.app.ui.workspace.ToolInputPolicy
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackgroundRemovalPolicyTest {
    @Test fun draftDefaultsPreserveTransparencyAndCoerceJpegWhenTransparent() {
        val defaultDraft = WorkspaceDraft.forTool("img_bg_remove", listOf("img-1"))
        assertEquals("PNG", defaultDraft.format)
        assertEquals("nobg_", defaultDraft.prefix)
        assertEquals("TRANSPARENT", defaultDraft.text1)

        val transparentJpegAttempt = defaultDraft.copy(format = "JPEG", text1 = "TRANSPARENT")
        val decoded = Json.decodeFromString<ImageBgRemoveSettings>(transparentJpegAttempt.executionSettings())
        assertEquals("TRANSPARENT", decoded.backgroundMode)
        assertEquals("PNG", decoded.output.format)

        // Simplified Remove Background always enforces transparent PNG at original dimensions.
        val legacyAttempt = defaultDraft.copy(format = "JPEG", text1 = "BLUE", flag1 = true)
        val enforced = Json.decodeFromString<ImageBgRemoveSettings>(legacyAttempt.executionSettings())
        assertEquals("TRANSPARENT", enforced.backgroundMode)
        assertEquals(false, enforced.trimTransparent)
        assertEquals("PNG", enforced.output.format)
    }

    @Test fun inputAndWorkflowPoliciesAcceptImageInputs() {
        val draft = WorkspaceDraft.forTool("img_bg_remove", emptyList())
        assertEquals(ToolInputKind.IMAGES, ToolInputPolicy.resolve("img_bg_remove", draft).kind)
        val choice = OutputFileChoice(UUID.randomUUID().toString(), "pic.png", "image/png", 1024L)
        assertEquals(listOf(choice), OutputWorkflowPolicy.validate(listOf(choice), "img_bg_remove"))
    }

    @Test fun confidenceMaskThresholdingDecontaminatesEdgesAndTrimsBounds() {
        // 5x5 image: central 3x3 pure red foreground, edge pixel at (0, 2) with 0.45 confidence over white background
        val w = 5
        val h = 5
        val bgWhite = Color.argb(255, 255, 255, 255)
        val fgRed = Color.argb(255, 200, 20, 20)
        val pixels = IntArray(w * h) { bgWhite }
        val conf = FloatArray(w * h) { 0.02f }

        for (y in 1..3) {
            for (x in 1..3) {
                pixels[y * w + x] = fgRed
                conf[y * w + x] = 0.96f
            }
        }
        pixels[2 * w + 0] = bgWhite
        conf[2 * w + 0] = 0.45f

        val stats = SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(pixels, conf, w, h)
        // 0.45 confidence is a soft edge under the tuned thresholds (alpha < 96); only the 3x3 core is solid.
        assertEquals(9, stats.foregroundPixels)
        assertTrue("Expected edge decontamination on border pixel", stats.edgeDecontaminatedPixels > 0)

        assertEquals(0, (pixels[0] ushr 24) and 0xFF)
        val edgePixel = pixels[2 * w + 0]
        val r = (edgePixel ushr 16) and 0xFF
        val g = (edgePixel ushr 8) and 0xFF
        assertTrue("Decontaminated border pixel should pull toward foreground red", r > g)

        val trim = SubjectSegmentationEngine.computeTrimBounds(pixels, w, h, paddingPx = 0)
        assertNotNull(trim)
        assertEquals(0, trim!!.left)
        assertEquals(1, trim.top)
        assertEquals(3, trim.right)
        assertEquals(3, trim.bottom)

        val allBgConf = FloatArray(w * h) { 0.05f }
        val allBgPixels = IntArray(w * h) { bgWhite }
        assertEquals(0, SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(allBgPixels, allBgConf, w, h).foregroundPixels)
        assertNull(SubjectSegmentationEngine.computeTrimBounds(allBgPixels, w, h))
        assertNull(SubjectSegmentationEngine.backdropColorForMode("TRANSPARENT"))
        assertNull(SubjectSegmentationEngine.backdropColorForMode("STICKER"))
        assertEquals(Color.WHITE, SubjectSegmentationEngine.backdropColorForMode("WHITE"))
        assertEquals(Color.WHITE, SubjectSegmentationEngine.backdropColorForMode("STUDIO_SHADOW"))
    }

    @Test fun studioShadowAndStickerModesProduceOpaqueShadowAndWhiteContour() {
        val w = 32
        val h = 32
        val cutout = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).apply {
            setHasAlpha(true)
            for (y in 8..20) {
                for (x in 8..20) {
                    setPixel(x, y, Color.RED)
                }
            }
        }
        val lockedDraft = WorkspaceDraft.forTool("img_bg_remove", listOf("img-1")).copy(format = "JPEG", text1 = "STICKER")
        val lockedDecoded = Json.decodeFromString<ImageBgRemoveSettings>(lockedDraft.executionSettings())
        assertEquals("TRANSPARENT", lockedDecoded.backgroundMode)
        assertEquals("PNG", lockedDecoded.output.format)

        val shadowFinished = SubjectSegmentationEngine.applyStudioFinish(cutout, SubjectSegmentationEngine.MODE_STUDIO_SHADOW)
        val stickerFinished = SubjectSegmentationEngine.applyStudioFinish(cutout, SubjectSegmentationEngine.MODE_STICKER)
        try {
            assertEquals(Color.WHITE, shadowFinished.getPixel(0, 0))
            assertEquals(Color.RED, shadowFinished.getPixel(14, 14))
            assertEquals(0, (stickerFinished.getPixel(0, 0) ushr 24) and 0xFF)
            assertEquals(Color.RED, stickerFinished.getPixel(14, 14))
            val hasWhiteContour = (4..9).any { x ->
                val px = stickerFinished.getPixel(x, 14)
                val a = (px ushr 24) and 0xFF
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                a >= 200 && r >= 245 && g >= 245 && b >= 245
            }
            assertTrue("Expected opaque white die-cut sticker border outside red subject", hasWhiteContour)
        } finally {
            shadowFinished.recycle()
            stickerFinished.recycle()
            cutout.recycle()
        }
    }

    @Test fun isolatedMicroNoiseIslandsArePrunedWhileMainSubjectRemainsIntact() {
        val w = 10
        val h = 10
        val pixels = IntArray(w * h) { Color.WHITE }
        val conf = FloatArray(w * h) { 0.0f }
        // Main subject block (4x4 = 16 px)
        for (y in 2..5) {
            for (x in 2..5) {
                pixels[y * w + x] = Color.BLUE
                conf[y * w + x] = 0.98f
            }
        }
        // Stray isolated 1px & 2px noise specks at far corner
        pixels[0] = Color.DKGRAY
        conf[0] = 0.90f
        pixels[9 * w + 9] = Color.DKGRAY
        pixels[9 * w + 8] = Color.DKGRAY
        conf[9 * w + 9] = 0.90f
        conf[9 * w + 8] = 0.90f

        val stats = SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(pixels, conf, w, h)
        assertEquals(16, stats.foregroundPixels)
        assertEquals("Isolated corner speck should be pruned", 0, (pixels[0] ushr 24) and 0xFF)
        assertEquals("Isolated 2px dust speck should be pruned", 0, (pixels[9 * w + 9] ushr 24) and 0xFF)
    }

    @Test fun strictPrecisionFiltersLowConfidenceEdgeWhileSoftHairKeepsIt() {
        val w = 5
        val h = 5
        val bgWhite = Color.argb(255, 255, 255, 255)
        val fgRed = Color.argb(255, 200, 20, 20)
        val basePixels = IntArray(w * h) { bgWhite }
        val baseConf = FloatArray(w * h) { 0.02f }
        for (y in 1..3) for (x in 1..3) {
            basePixels[y * w + x] = fgRed
            baseConf[y * w + x] = 0.96f
        }
        baseConf[2 * w + 0] = 0.30f // soft fringe pixel

        val strictPixels = basePixels.copyOf()
        SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(
            strictPixels, baseConf, w, h, SubjectSegmentationEngine.PRECISION_STRICT
        )
        assertEquals("STRICT mode should zero out 0.30 confidence fringe", 0, (strictPixels[2 * w + 0] ushr 24) and 0xFF)

        val hairPixels = basePixels.copyOf()
        SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(
            hairPixels, baseConf, w, h, SubjectSegmentationEngine.PRECISION_SOFT_HAIR
        )
        assertTrue("SOFT_HAIR mode should keep 0.30 confidence hair edge", ((hairPixels[2 * w + 0] ushr 24) and 0xFF) > 0)
    }

    @Test fun precisionModesDivergeClearlyAndHysteresisStripsBridgeAttachedClutter() {
        val w = 32
        val h = 32
        val bgWhite = Color.argb(255, 250, 250, 252)
        val fgHair = Color.argb(255, 45, 30, 24)
        val pixels = IntArray(w * h) { bgWhite }
        val conf = FloatArray(w * h) { 0.01f }

        // Main subject block (12x12 = 144 px)
        for (y in 8..19) {
            for (x in 8..19) {
                pixels[y * w + x] = fgHair
                conf[y * w + x] = 0.96f
            }
        }
        // Soft foreground hair wisp row (alpha ~ 0.30..0.42, matching foreground color) just outside core
        for (x in 10..17) {
            pixels[7 * w + x] = Color.argb(255, 95, 75, 68)
            conf[7 * w + x] = 0.34f
        }
        // Fringe halo pixel with background color bleed on bottom boundary
        conf[20 * w + 12] = 0.42f // RGB stays bgWhite

        // Stray corner clutter island bridged weakly at very low confidence
        for (y in 0..1) for (x in 0..1) {
            pixels[y * w + x] = Color.DKGRAY
            conf[y * w + x] = 0.44f
        }

        val strictPx = pixels.copyOf()
        val balPx = pixels.copyOf()
        val hairPx = pixels.copyOf()

        SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(strictPx, conf, w, h, SubjectSegmentationEngine.PRECISION_STRICT)
        SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(balPx, conf, w, h, SubjectSegmentationEngine.PRECISION_BALANCED)
        SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(hairPx, conf, w, h, SubjectSegmentationEngine.PRECISION_SOFT_HAIR)

        fun visibleCount(arr: IntArray): Int = arr.count { ((it ushr 24) and 0xFF) > 0 }
        val strictVisible = visibleCount(strictPx)
        val balVisible = visibleCount(balPx)
        val hairVisible = visibleCount(hairPx)

        assertTrue("STRICT ($strictVisible) must cut tighter than BALANCED ($balVisible)", strictVisible < balVisible)
        assertTrue("SOFT_HAIR ($hairVisible) must retain finer edge wisps than STRICT ($strictVisible)", hairVisible > strictVisible)
        assertEquals("Detached clutter corner must be pruned in STRICT", 0, (strictPx[0] ushr 24) and 0xFF)
    }

    @Test fun strictErodesHighConfidenceHaloRingWhileBalancedPreservesCore() {
        val w = 48
        val h = 48
        val bgWhite = Color.argb(255, 250, 250, 250)
        val fgDark = Color.argb(255, 32, 34, 40)
        val pixels = IntArray(w * h) { bgWhite }
        val conf = FloatArray(w * h) { 0.01f }

        // Subject core 14..33 (20x20), surrounded by a high-confidence 0.97f white halo ring at border 12..35
        for (y in 12..35) {
            for (x in 12..35) {
                val isHalo = y < 14 || y > 33 || x < 14 || x > 33
                pixels[y * w + x] = if (isHalo) bgWhite else fgDark
                conf[y * w + x] = 0.97f
            }
        }

        val strictPx = pixels.copyOf()
        val balPx = pixels.copyOf()
        SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(strictPx, conf, w, h, SubjectSegmentationEngine.PRECISION_STRICT)
        SubjectSegmentationEngine.applyConfidenceMaskAndDecontaminate(balPx, conf, w, h, SubjectSegmentationEngine.PRECISION_BALANCED)

        val strictOpaque = strictPx.count { ((it ushr 24) and 0xFF) >= 128 }
        val balOpaque = balPx.count { ((it ushr 24) and 0xFF) >= 128 }
        assertTrue("STRICT ($strictOpaque) must shave high-confidence halo tighter than BALANCED ($balOpaque)", strictOpaque < balOpaque)
        assertTrue("Center core must stay opaque in STRICT", ((strictPx[24 * w + 24] ushr 24) and 0xFF) == 255)
    }
}