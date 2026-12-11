package com.jumlo.app

import androidx.compose.animation.core.Spring
import com.jumlo.app.core.OutputFileChoice
import com.jumlo.app.core.OutputWorkflowPolicy
import com.jumlo.app.ui.files.fileGridColumns
import com.jumlo.app.ui.theme.JumloMotion
import com.jumlo.app.ui.tools.MAX_RECENT_TOOLS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class UiLayoutAndMotionTest {

    @Test
    fun fileGridColumns_scalesCleanlyAcrossScreenWidths() {
        assertEquals(2, fileGridColumns(paneWidthDp = 300f, fontScale = 1.0f))
        assertEquals(3, fileGridColumns(paneWidthDp = 360f, fontScale = 1.0f))
        assertEquals(3, fileGridColumns(paneWidthDp = 412f, fontScale = 1.0f))
        assertEquals(4, fileGridColumns(paneWidthDp = 640f, fontScale = 1.0f))
        assertEquals(5, fileGridColumns(paneWidthDp = 880f, fontScale = 1.0f))
    }

    @Test
    fun fileGridColumns_respectsLargeFontAccessibility() {
        assertEquals(1, fileGridColumns(paneWidthDp = 360f, fontScale = 1.6f))
        assertEquals(2, fileGridColumns(paneWidthDp = 440f, fontScale = 1.6f))
        assertEquals(3, fileGridColumns(paneWidthDp = 720f, fontScale = 1.6f))
    }

    @Test
    fun recentToolsCap_allowsMoreThanFourRecentItems() {
        assertTrue(MAX_RECENT_TOOLS >= 8)
    }

    @Test
    fun jumloMotion_usesCriticallyDampedZeroBounceSprings() {
        assertTrue(JumloMotion.pressDamping >= Spring.DampingRatioNoBouncy)
        assertTrue(JumloMotion.fluidDamping >= Spring.DampingRatioNoBouncy)
        assertTrue(JumloMotion.navDamping >= Spring.DampingRatioNoBouncy)
        assertTrue(JumloMotion.navSlideDamping >= Spring.DampingRatioNoBouncy)
        assertTrue(JumloMotion.bouncyDamping >= Spring.DampingRatioNoBouncy)
    }

    @Test
    fun everyAdaptiveToolForEveryFileTypePassesWorkflowValidation() {
        val samples = listOf(
            OutputFileChoice(UUID.randomUUID().toString(), "report.pdf", "application/pdf", 1024L),
            OutputFileChoice(UUID.randomUUID().toString(), "fallback.pdf", "application/octet-stream", 1024L),
            OutputFileChoice(UUID.randomUUID().toString(), "photo.jpg", "image/jpeg", 2048L),
            OutputFileChoice(UUID.randomUUID().toString(), "fallback.png", "application/octet-stream", 2048L),
            OutputFileChoice(UUID.randomUUID().toString(), "slides.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", 4096L),
            OutputFileChoice(UUID.randomUUID().toString(), "notes.txt", "application/octet-stream", 512L),
            OutputFileChoice(UUID.randomUUID().toString(), "bundle.zip", "application/zip", 8192L),
            OutputFileChoice(UUID.randomUUID().toString(), "clip.mp4", "video/mp4", 16384L),
            OutputFileChoice(UUID.randomUUID().toString(), "voice.mp3", "audio/mpeg", 4096L)
        )
        for (choice in samples) {
            val tools = OutputWorkflowPolicy.adaptiveToolIds(choice.mime, choice.name)
            assertTrue("Expected tools for ${choice.name}", tools.isNotEmpty())
            for (toolId in tools) {
                val validated = OutputWorkflowPolicy.validate(listOf(choice), toolId)
                assertEquals(listOf(choice), validated)
            }
        }
    }

    @Test
    fun incompatibleFileTypeActionsAreRejected() {
        val video = OutputFileChoice(UUID.randomUUID().toString(), "clip.mp4", "video/mp4", 16384L)
        val pdf = OutputFileChoice(UUID.randomUUID().toString(), "doc.pdf", "application/pdf", 1024L)
        val img = OutputFileChoice(UUID.randomUUID().toString(), "img.png", "image/png", 2048L)

        assertFalse("pdf_compress" in OutputWorkflowPolicy.adaptiveToolIds(video.mime, video.name))
        assertThrows(IllegalArgumentException::class.java) {
            OutputWorkflowPolicy.validate(listOf(video), "pdf_compress")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OutputWorkflowPolicy.validate(listOf(pdf), "img_bg_remove")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OutputWorkflowPolicy.validate(listOf(img), "office_to_pdf")
        }
        assertThrows(IllegalArgumentException::class.java) {
            OutputWorkflowPolicy.validate(listOf(pdf), "file_08")
        }
    }
}
