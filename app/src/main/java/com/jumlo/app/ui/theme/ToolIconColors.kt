package com.jumlo.app.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.abs

/**
 * Curated Deep Indigo & Refined Teal semantic colors per tool family:
 * - PDF Conversion & OCR: Deep Indigo, Royal Cobalt, Crisp Slate-Blue
 * - PDF Edit, Organize & Security: Indigo, Plum-Indigo, Restraint Crimson
 * - Scan & Image Studio: Refined Teal (#0B7D6E), Spruce Jade, Ocean Teal
 * - Files & Archives: Executive Graphite, Archival Slate
 * - Downloads: Deep Marine Blue
 *
 * Every tile color is verified WCAG AA (>= 4.5:1) against white glyphs
 * by scripts/check_wcag_aa.py.
 */
object ToolIconColors {
    private val SEMANTIC_COLORS: Map<String, Color> = linkedMapOf(
        // PDF conversion & scan
        "pdf_to_docx" to Color(0xFF2842B8),        // Word deep cobalt
        "pdf_to_pptx" to Color(0xFFB44C1E),        // Slides terracotta
        "office_to_pdf" to Color(0xFF3449D8),      // Brand Deep Indigo
        "pdf_ocr" to Color(0xFF4F3CC9),            // OCR indigo-violet
        "pdf_02" to Color(0xFF2B46C4),             // Images to PDF cobalt
        "pdf_07" to Color(0xFF945F10),             // Metadata amber
        "pdf_long_image" to Color(0xFF1C5F9E),     // Long Image ocean slate
        "scan_doc" to Color(0xFF0B7D6E),           // Smart Scan Refined Teal
        "scan" to Color(0xFF0B7D6E),

        // PDF edit, organize & security
        "pdf_01" to Color(0xFF3449D8),             // PDF Reader Deep Indigo
        "pdf_03" to Color(0xFF3D4DB7),             // Merge PDF studio indigo
        "pdf_04" to Color(0xFF2D3E5E),             // Organize Pages slate
        "pdf_05" to Color(0xFFB33838),             // Split PDF muted crimson
        "pdf_06" to Color(0xFF1F5480),             // Extract Pages steel blue
        "pdf_compress" to Color(0xFF0E7C57),       // Compress emerald
        "pdf_crop" to Color(0xFF37499E),           // Crop deep indigo
        "pdf_stamp" to Color(0xFF8E580B),          // Watermark amber-bronze
        "pdf_signature" to Color(0xFF5138B8),      // Sign PDF regal violet-indigo
        "pdf_protect" to Color(0xFF6B2D5C),        // Lock PDF deep plum
        "pdf_nup" to Color(0xFF155E75),            // 2/4 per page cyan-slate
        "pdf_privacy_redact" to Color(0xFF182235), // Redact deep ink

        // Images & image studio (refined teals & botanical greens)
        "img_01" to Color(0xFF0B7D6E),             // Convert Images Refined Teal
        "img_02" to Color(0xFF0F6B7A),             // Resize deep teal-blue
        "img_03" to Color(0xFF0E7C57),             // Crop & Rotate emerald
        "img_04" to Color(0xFF166957),             // Compress & Edit jade
        "img_bg_remove" to Color(0xFF0B6E7D),      // Remove BG studio teal
        "img_watermark" to Color(0xFF2842B8),      // Watermark cobalt
        "img_join" to Color(0xFF145B7A),           // Collage marine teal
        "img_studio" to Color(0xFF0B7D6E),
        "img_unified" to Color(0xFF0B7D6E),
        "img_editor" to Color(0xFF0B7D6E),
        "img_tools" to Color(0xFF0B7D6E),

        // Files & archives (graphite & slate)
        "file_02" to Color(0xFF222E44),            // Files graphite
        "file_07" to Color(0xFF2D3E5E),            // Create ZIP slate
        "file_08" to Color(0xFF1F4E5F),            // Extract ZIP teal-slate
        "file_encrypted_zip" to Color(0xFF3B3561), // Encrypted ZIP deep slate-violet
        "file_batch_rename" to Color(0xFF23384D),  // Batch Rename steel slate
        "file_zip" to Color(0xFF2D3E5E),
        "zip_studio" to Color(0xFF2D3E5E),
        "zip_unified" to Color(0xFF2D3E5E),
        "file_archive" to Color(0xFF2D3E5E),

        // Downloads (deep ocean cobalt)
        "dl_media" to Color(0xFF1C5F9E),           // Download marine blue
        "dl_02" to Color(0xFF174F85),              // Direct Link deep marine
        "dl_03" to Color(0xFF144270),              // Batch Links cobalt
        "dl_settings" to Color(0xFF234B6E),

        // Home quick actions
        "id_card" to Color(0xFF0B7D6E),            // ID Card Refined Teal
        "scan_id_card" to Color(0xFF0B7D6E),
        "convert" to Color(0xFF3449D8),            // Convert Deep Indigo
        "all_tools" to Color(0xFF182235),          // All Tools deep ink
        "explore_tools" to Color(0xFF182235)
    )

    private fun pillarCenter(toolId: String): Float = when {
        toolId == "scan_doc" || toolId == "scan" || toolId == "id_card" || toolId == "scan_id_card" -> 172f
        toolId.startsWith("pdf_") || toolId == "office_to_pdf" || toolId == "convert" -> 232f
        toolId.startsWith("img_") -> 170f
        toolId.startsWith("dl_") -> 210f
        toolId.startsWith("file_") || toolId.startsWith("zip_") -> 218f
        toolId.startsWith("xf_") -> 36f
        else -> 225f
    }

    /** The curated studio tile color for a tool or Home quick action. */
    fun iconColorFor(toolId: String): Color {
        SEMANTIC_COLORS[toolId]?.let { return it }
        val step = (toolId.hashCode() and Int.MAX_VALUE) % 36
        val hue = (pillarCenter(toolId) + ((step * 37) % 40) - 20 + 360) % 360
        return hsl(hue, 0.56f, 0.34f)
    }

    /** Black or white, whichever reads better on the tile (WCAG contrast). */
    fun glyphOn(icon: Color): Color =
        if (M3ColorFactory.contrast(icon, Color.White) >= M3ColorFactory.contrast(icon, Color.Black)) Color.White else Color.Black

    private fun hsl(hueDeg: Float, saturation: Float, lightness: Float): Color {
        val h = (hueDeg % 360) / 360f
        val c = (1 - abs(2 * lightness - 1)) * saturation
        val x = c * (1 - abs((h * 6) % 2 - 1))
        val m = lightness - c / 2
        val (r, g, b) = when ((h * 6).toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Color(red = r + m, green = g + m, blue = b + m, alpha = 1f)
    }
}
