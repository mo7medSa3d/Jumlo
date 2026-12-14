package com.jumlo.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color

// Jumlo Premium Indigo Studio Color Systems:
// Four curated color systems anchored by Deep Indigo (#3449D8 / #8BA0FF)
// and Refined Teal (#0B7D6E / #38D4BE) on cool neutral slate surfaces
// (#F5F7FB light / #0B1220 dark), plus Royal Gold when Pro Gold look is active.
//
// Every text/container pair is WCAG 2.2 AA verified (>= 4.5:1) by scripts/check_wcag_aa.py.
// Document ink and paper tokens live in DocumentSurfaceTokens so real paper
// and photo content are never color-cast by the UI chrome.

/** Every Material role a scheme needs, light or dark. */
@Immutable
data class SystemScheme(
    val background: Color,
    val surface: Color,
    val surfaceDim: Color,
    val surfaceBright: Color,
    val surfaceLowest: Color,
    val surfaceLow: Color,
    val surfaceContainer: Color,
    val surfaceHigh: Color,
    val surfaceHighest: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val outlineVariant: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color
)

/**
 * Semantic tokens for document canvases, scanner camera HUDs, and neutral paper
 * previews — kept independent of the user's UI color system so real documents
 * and photos are never color-cast.
 */
@Immutable
data class DocumentSurfaceTokens(
    val canvasBackground: Color,
    val paperSurface: Color,
    val paperBorder: Color,
    val paperInk: Color,
    val paperInkMuted: Color,
    val paperHeading: Color,
    val paperCodeBackground: Color,
    val paperTableHeader: Color,
    val paperTableStripe: Color,
    val cameraBackdrop: Color,
    val cameraHudSurface: Color,
    val cameraHudSurfaceElevated: Color,
    val cameraHudBorder: Color,
    val cameraLockSuccess: Color,
    val cameraLockSuccessContainer: Color,
    val cameraLockWarning: Color,
    val cropperBackdrop: Color,
    val cropperLoupeSurface: Color,
    val inkBlack: Color,
    val inkBlue: Color,
    val inkRed: Color,
    val inkPine: Color,
    val highlighterYellow: Color,
    val highlighterMint: Color,
    val highlighterCoral: Color,
    val checkerLight: Color,
    val checkerAlt: Color,
    val highlightFill: Color,
    val highlightInk: Color,
    val sepiaBackdrop: Color,
    val sepiaPaper: Color,
    val sepiaInk: Color,
    val sepiaInkMuted: Color,
    val sepiaBorder: Color,
    val sepiaHeader: Color,
    val sepiaStripe: Color,
    val sepiaHighlight: Color,
    val sepiaHighlightInk: Color,
    val darkReaderBackdrop: Color,
    val darkReaderPaper: Color,
    val darkReaderInk: Color,
    val darkReaderInkMuted: Color,
    val darkReaderBorder: Color,
    val darkReaderHeader: Color,
    val darkReaderStripe: Color,
    val darkReaderHighlight: Color,
    val darkReaderHighlightInk: Color,
    val mediaScrimBackdrop: Color,
    val mediaHudPill: Color,
    val mediaHudBorder: Color,
    val eraserTint: Color
)

val LightDocumentSurfaceTokens = DocumentSurfaceTokens(
    canvasBackground = Color(0xFFEAEFF6),
    paperSurface = Color(0xFFFFFFFF),
    paperBorder = Color(0xFFD5DCE8),
    paperInk = Color(0xFF182235),
    paperInkMuted = Color(0xFF58657D),
    paperHeading = Color(0xFF14215C),
    paperCodeBackground = Color(0xFFF1F4F9),
    paperTableHeader = Color(0xFFE5EAF3),
    paperTableStripe = Color(0xFFF7F9FC),
    cameraBackdrop = Color(0xFF0B1220),
    cameraHudSurface = Color(0xFF151F30),
    cameraHudSurfaceElevated = Color(0xFF202E46),
    cameraHudBorder = Color(0xFF334463),
    cameraLockSuccess = Color(0xFF138A62),
    cameraLockSuccessContainer = Color(0xFF0A3D2C),
    cameraLockWarning = Color(0xFFF4B951),
    cropperBackdrop = Color(0xFF0B1220),
    cropperLoupeSurface = Color(0xFF151F30),
    inkBlack = Color(0xFF182235),
    inkBlue = Color(0xFF3449D8),
    inkRed = Color(0xFFC93636),
    inkPine = Color(0xFF0B7D6E),
    highlighterYellow = Color(0xFFFDE047),
    highlighterMint = Color(0xFF38D4BE),
    highlighterCoral = Color(0xFFFCA5A5),
    checkerLight = Color(0xFFFFFFFF),
    checkerAlt = Color(0xFFE3E8F0),
    highlightFill = Color(0xFFFFE082),
    highlightInk = Color(0xFF1A1400),
    sepiaBackdrop = Color(0xFFECE2CE),
    sepiaPaper = Color(0xFFF8F1E3),
    sepiaInk = Color(0xFF3A2E22),
    sepiaInkMuted = Color(0xFF776652),
    sepiaBorder = Color(0xFFDCCEB5),
    sepiaHeader = Color(0xFFEADEC8),
    sepiaStripe = Color(0xFFF2E8D5),
    sepiaHighlight = Color(0xFFFFD54F),
    sepiaHighlightInk = Color(0xFF231800),
    darkReaderBackdrop = Color(0xFF0B1220),
    darkReaderPaper = Color(0xFF151F30),
    darkReaderInk = Color(0xFFF4F6FC),
    darkReaderInkMuted = Color(0xFFA5B1C5),
    darkReaderBorder = Color(0xFF26344B),
    darkReaderHeader = Color(0xFF1B283E),
    darkReaderStripe = Color(0xFF182336),
    darkReaderHighlight = Color(0xFFFFCA28),
    darkReaderHighlightInk = Color(0xFF171200),
    mediaScrimBackdrop = Color(0xFF0B1220),
    mediaHudPill = Color(0xCC151F30),
    mediaHudBorder = Color(0x33FFFFFF),
    eraserTint = Color(0xFFEF5350)
)

val DarkDocumentSurfaceTokens = LightDocumentSurfaceTokens.copy(
    canvasBackground = Color(0xFF101826),
    paperBorder = Color(0xFF2B3B54),
    checkerLight = Color(0xFF263348),
    checkerAlt = Color(0xFF1A2436)
)

val LocalDocumentSurfaceTokens = compositionLocalOf { LightDocumentSurfaceTokens }

/**
 * One color system: a 4-stop ramp, light and dark schemes,
 * six tool family accents per mode (PDF, Images, Downloads, Files, Vault, Utilities),
 * and clean splash tokens.
 */
@Immutable
data class ColorSystem(
    val key: String,
    val nameEn: String,
    val nameAr: String,
    val taglineEn: String,
    val taglineAr: String,
    val ramp: List<Color>,
    val light: SystemScheme,
    val dark: SystemScheme,
    val lightTools: List<Color>,
    val darkTools: List<Color>,
    val splashStart: Color,
    val splashMid: Color,
    val splashEnd: Color,
    val splashGlow1: Color,
    val splashGlow2: Color,
    val splashOrbit: Color,
    val splashLogoStart: Color,
    val splashLogoEnd: Color,
    val splashTag: Color
) {
    fun scheme(dark: Boolean): SystemScheme = if (dark) this.dark else light
    fun tools(dark: Boolean): List<Color> = if (dark) darkTools else lightTools
}

private val LightError = Color(0xFFC93636)
private val LightOnError = Color(0xFFFFFFFF)
private val LightErrorContainer = Color(0xFFFDE8E8)
private val LightOnErrorContainer = Color(0xFF7A1818)
private val DarkError = Color(0xFFFF7A7A)
private val DarkOnError = Color(0xFF3B0808)
private val DarkErrorContainer = Color(0xFF5E1717)
private val DarkOnErrorContainer = Color(0xFFFFDADA)

object ColorSystems {
    /** Signature default — Deep Indigo (#3449D8) & Refined Teal (#0B7D6E) on crisp cool-slate (#F5F7FB / #0B1220). */
    val INDIGO = ColorSystem(
        key = "INDIGO", nameEn = "Deep Indigo", nameAr = "نيلي عميق",
        taglineEn = "Precision indigo & slate studio", taglineAr = "نيلي عميق وتفاصيل واضحة",
        ramp = listOf(Color(0xFFF5F7FB), Color(0xFF8BA0FF), Color(0xFF3449D8), Color(0xFF0B1220)),
        light = SystemScheme(
            background = Color(0xFFF5F7FB), surface = Color(0xFFFFFFFF),
            surfaceDim = Color(0xFFE5E9F2), surfaceBright = Color(0xFFFFFFFF),
            surfaceLowest = Color(0xFFFFFFFF), surfaceLow = Color(0xFFFAFBFD),
            surfaceContainer = Color(0xFFEDF1F7), surfaceHigh = Color(0xFFE3E8F0),
            surfaceHighest = Color(0xFFD7DFEC),
            onSurface = Color(0xFF182235), onSurfaceVariant = Color(0xFF58657D),
            outline = Color(0xFF6C7A93), outlineVariant = Color(0xFFE3E8F0),
            primary = Color(0xFF3449D8), onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFE5E9FC), onPrimaryContainer = Color(0xFF1C2A8A),
            secondary = Color(0xFF0B7D6E), onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFD9F4EE), onSecondaryContainer = Color(0xFF074A41),
            tertiary = Color(0xFF2D3E5E), onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFE5EBF5), onTertiaryContainer = Color(0xFF182235),
            error = LightError, onError = LightOnError,
            errorContainer = LightErrorContainer, onErrorContainer = LightOnErrorContainer
        ),
        dark = SystemScheme(
            background = Color(0xFF0B1220), surface = Color(0xFF151F30),
            surfaceDim = Color(0xFF070C16), surfaceBright = Color(0xFF25344E),
            surfaceLowest = Color(0xFF070C16), surfaceLow = Color(0xFF101928),
            surfaceContainer = Color(0xFF1A263A), surfaceHigh = Color(0xFF22314A),
            surfaceHighest = Color(0xFF2B3D5B),
            onSurface = Color(0xFFF4F6FC), onSurfaceVariant = Color(0xFFA5B1C5),
            outline = Color(0xFF7B8AA4), outlineVariant = Color(0xFF26344B),
            primary = Color(0xFF8BA0FF), onPrimary = Color(0xFF0C164A),
            primaryContainer = Color(0xFF202F7A), onPrimaryContainer = Color(0xFFE1E6FF),
            secondary = Color(0xFF38D4BE), onSecondary = Color(0xFF052E28),
            secondaryContainer = Color(0xFF0C453E), onSecondaryContainer = Color(0xFFCCF7F0),
            tertiary = Color(0xFFB8C7E0), onTertiary = Color(0xFF121E33),
            tertiaryContainer = Color(0xFF24324A), onTertiaryContainer = Color(0xFFE6EEF9),
            error = DarkError, onError = DarkOnError,
            errorContainer = DarkErrorContainer, onErrorContainer = DarkOnErrorContainer
        ),
        lightTools = listOf(
            Color(0xFF3449D8), Color(0xFF0B7D6E), Color(0xFF1C5F9E),
            Color(0xFF2D3E5E), Color(0xFF945F10), Color(0xFF4757B8)
        ),
        darkTools = listOf(
            Color(0xFF8BA0FF), Color(0xFF38D4BE), Color(0xFF6BB6FF),
            Color(0xFFB8C7E0), Color(0xFFF4B951), Color(0xFF9EB0FF)
        ),
        splashStart = Color(0xFF0B1220), splashMid = Color(0xFF111C35), splashEnd = Color(0xFF080D18),
        splashGlow1 = Color(0xFF8BA0FF), splashGlow2 = Color(0xFF38D4BE), splashOrbit = Color(0xFFE5E9FC),
        splashLogoStart = Color(0xFF21319E), splashLogoEnd = Color(0xFF131D66), splashTag = Color(0xFFC9D4FF)
    )

    /** Curated studio variant — Refined Teal (#0B7D6E / #38D4BE) paired with Deep Indigo accents. */
    val TEAL = ColorSystem(
        key = "TEAL", nameEn = "Refined Teal", nameAr = "زمردي هادئ",
        taglineEn = "Calm teal & crisp slate", taglineAr = "أزرق مخضر هادئ وعصري",
        ramp = listOf(Color(0xFFF4F8F8), Color(0xFF38D4BE), Color(0xFF0B7D6E), Color(0xFF0A1417)),
        light = SystemScheme(
            background = Color(0xFFF4F8F8), surface = Color(0xFFFFFFFF),
            surfaceDim = Color(0xFFE2ECEC), surfaceBright = Color(0xFFFFFFFF),
            surfaceLowest = Color(0xFFFFFFFF), surfaceLow = Color(0xFFF9FCFC),
            surfaceContainer = Color(0xFFE8F0F0), surfaceHigh = Color(0xFFDEE8E9),
            surfaceHighest = Color(0xFFD2E0E2),
            onSurface = Color(0xFF132326), onSurfaceVariant = Color(0xFF4D6266),
            outline = Color(0xFF637A7E), outlineVariant = Color(0xFFDAE5E6),
            primary = Color(0xFF0B7D6E), onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFD9F4EE), onPrimaryContainer = Color(0xFF06473F),
            secondary = Color(0xFF3449D8), onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFE5E9FC), onSecondaryContainer = Color(0xFF1C2A8A),
            tertiary = Color(0xFF2A3F4D), onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFE2ECF2), onTertiaryContainer = Color(0xFF14242E),
            error = LightError, onError = LightOnError,
            errorContainer = LightErrorContainer, onErrorContainer = LightOnErrorContainer
        ),
        dark = SystemScheme(
            background = Color(0xFF0A1417), surface = Color(0xFF122025),
            surfaceDim = Color(0xFF060D0F), surfaceBright = Color(0xFF233A42),
            surfaceLowest = Color(0xFF060D0F), surfaceLow = Color(0xFF0E1A1E),
            surfaceContainer = Color(0xFF182A30), surfaceHigh = Color(0xFF1F353C),
            surfaceHighest = Color(0xFF274149),
            onSurface = Color(0xFFF1F7F8), onSurfaceVariant = Color(0xFFA0B4B8),
            outline = Color(0xFF758C91), outlineVariant = Color(0xFF22363D),
            primary = Color(0xFF38D4BE), onPrimary = Color(0xFF052E28),
            primaryContainer = Color(0xFF0C453E), onPrimaryContainer = Color(0xFFCCF7F0),
            secondary = Color(0xFF8BA0FF), onSecondary = Color(0xFF0C164A),
            secondaryContainer = Color(0xFF202F7A), onSecondaryContainer = Color(0xFFE1E6FF),
            tertiary = Color(0xFFB4CDD8), onTertiary = Color(0xFF102129),
            tertiaryContainer = Color(0xFF223640), onTertiaryContainer = Color(0xFFE1F0F5),
            error = DarkError, onError = DarkOnError,
            errorContainer = DarkErrorContainer, onErrorContainer = DarkOnErrorContainer
        ),
        lightTools = listOf(
            Color(0xFF3449D8), Color(0xFF0B7D6E), Color(0xFF17667A),
            Color(0xFF2A3F4D), Color(0xFF945F10), Color(0xFF0F6B5E)
        ),
        darkTools = listOf(
            Color(0xFF8BA0FF), Color(0xFF38D4BE), Color(0xFF6CC9E0),
            Color(0xFFB4CDD8), Color(0xFFF4B951), Color(0xFF5EEAD4)
        ),
        splashStart = Color(0xFF0A1417), splashMid = Color(0xFF0E2126), splashEnd = Color(0xFF060E10),
        splashGlow1 = Color(0xFF38D4BE), splashGlow2 = Color(0xFF8BA0FF), splashOrbit = Color(0xFFD9F4EE),
        splashLogoStart = Color(0xFF0B7D6E), splashLogoEnd = Color(0xFF06473F), splashTag = Color(0xFFBDF2E9)
    )

    /** Curated studio variant — Executive Graphite (#222E44 / #CFD9EA) for distraction-free focus. */
    val GRAPHITE = ColorSystem(
        key = "GRAPHITE", nameEn = "Executive Graphite", nameAr = "جرافيت تنفيذي",
        taglineEn = "Neutral graphite & crisp slate", taglineAr = "رمادي جرافيتي هادئ ودقيق",
        ramp = listOf(Color(0xFFF5F6F9), Color(0xFF9CA9BF), Color(0xFF222E44), Color(0xFF0C1018)),
        light = SystemScheme(
            background = Color(0xFFF5F6F9), surface = Color(0xFFFFFFFF),
            surfaceDim = Color(0xFFE6E8EE), surfaceBright = Color(0xFFFFFFFF),
            surfaceLowest = Color(0xFFFFFFFF), surfaceLow = Color(0xFFFAFBFD),
            surfaceContainer = Color(0xFFECEEF3), surfaceHigh = Color(0xFFE2E5EC),
            surfaceHighest = Color(0xFFD6DBE4),
            onSurface = Color(0xFF161D29), onSurfaceVariant = Color(0xFF525D70),
            outline = Color(0xFF6A758A), outlineVariant = Color(0xFFDFE3EC),
            primary = Color(0xFF222E44), onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFE2E7F0), onPrimaryContainer = Color(0xFF141C2B),
            secondary = Color(0xFF3449D8), onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFE5E9FC), onSecondaryContainer = Color(0xFF1C2A8A),
            tertiary = Color(0xFF0B7D6E), onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFD9F4EE), onTertiaryContainer = Color(0xFF074A41),
            error = LightError, onError = LightOnError,
            errorContainer = LightErrorContainer, onErrorContainer = LightOnErrorContainer
        ),
        dark = SystemScheme(
            background = Color(0xFF0C1018), surface = Color(0xFF141B26),
            surfaceDim = Color(0xFF080A10), surfaceBright = Color(0xFF283345),
            surfaceLowest = Color(0xFF080A10), surfaceLow = Color(0xFF101620),
            surfaceContainer = Color(0xFF1B2331), surfaceHigh = Color(0xFF232D3E),
            surfaceHighest = Color(0xFF2C384D),
            onSurface = Color(0xFFF2F5FA), onSurfaceVariant = Color(0xFFA4AEBF),
            outline = Color(0xFF7C879B), outlineVariant = Color(0xFF273142),
            primary = Color(0xFFCFD9EA), onPrimary = Color(0xFF111824),
            primaryContainer = Color(0xFF2A364B), onPrimaryContainer = Color(0xFFEEF2F9),
            secondary = Color(0xFF8BA0FF), onSecondary = Color(0xFF0C164A),
            secondaryContainer = Color(0xFF202F7A), onSecondaryContainer = Color(0xFFE1E6FF),
            tertiary = Color(0xFF38D4BE), onTertiary = Color(0xFF052E28),
            tertiaryContainer = Color(0xFF0C453E), onTertiaryContainer = Color(0xFFCCF7F0),
            error = DarkError, onError = DarkOnError,
            errorContainer = DarkErrorContainer, onErrorContainer = DarkOnErrorContainer
        ),
        lightTools = listOf(
            Color(0xFF3449D8), Color(0xFF0B7D6E), Color(0xFF1C5F9E),
            Color(0xFF222E44), Color(0xFF945F10), Color(0xFF3B4963)
        ),
        darkTools = listOf(
            Color(0xFF8BA0FF), Color(0xFF38D4BE), Color(0xFF6BB6FF),
            Color(0xFFCFD9EA), Color(0xFFF4B951), Color(0xFF9FB0CC)
        ),
        splashStart = Color(0xFF0C1018), splashMid = Color(0xFF141B26), splashEnd = Color(0xFF070A0F),
        splashGlow1 = Color(0xFFCFD9EA), splashGlow2 = Color(0xFF8BA0FF), splashOrbit = Color(0xFFE2E7F0),
        splashLogoStart = Color(0xFF222E44), splashLogoEnd = Color(0xFF141C2B), splashTag = Color(0xFFC8D2E3)
    )

    /** Curated studio variant — Royal Amber (#8E580B / #F4B951) with Deep Slate balance. */
    val AMBER = ColorSystem(
        key = "AMBER", nameEn = "Royal Amber", nameAr = "كهرمان ملكي",
        taglineEn = "Refined amber & deep slate", taglineAr = "كهرمان أنيق وتباين دافئ",
        ramp = listOf(Color(0xFFF9F7F3), Color(0xFFF4B951), Color(0xFF8E580B), Color(0xFF110E09)),
        light = SystemScheme(
            background = Color(0xFFF9F7F3), surface = Color(0xFFFFFFFF),
            surfaceDim = Color(0xFFEAE5DC), surfaceBright = Color(0xFFFFFFFF),
            surfaceLowest = Color(0xFFFFFFFF), surfaceLow = Color(0xFFFCFAF6),
            surfaceContainer = Color(0xFFEFEBE2), surfaceHigh = Color(0xFFE6E0D3),
            surfaceHighest = Color(0xFFDDD5C5),
            onSurface = Color(0xFF1D1912), onSurfaceVariant = Color(0xFF5C5242),
            outline = Color(0xFF786C58), outlineVariant = Color(0xFFE3DCCF),
            primary = Color(0xFF8E580B), onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFFCEBC7), onPrimaryContainer = Color(0xFF4A2B02),
            secondary = Color(0xFF1E2B42), onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFE4E9F2), onSecondaryContainer = Color(0xFF141D2E),
            tertiary = Color(0xFF0B7D6E), onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFD9F4EE), onTertiaryContainer = Color(0xFF074A41),
            error = LightError, onError = LightOnError,
            errorContainer = LightErrorContainer, onErrorContainer = LightOnErrorContainer
        ),
        dark = SystemScheme(
            background = Color(0xFF110E09), surface = Color(0xFF1A150D),
            surfaceDim = Color(0xFF0B0905), surfaceBright = Color(0xFF332919),
            surfaceLowest = Color(0xFF0B0905), surfaceLow = Color(0xFF15110A),
            surfaceContainer = Color(0xFF231C12), surfaceHigh = Color(0xFF2C2317),
            surfaceHighest = Color(0xFF362B1D),
            onSurface = Color(0xFFFAF5EB), onSurfaceVariant = Color(0xFFC2B59F),
            outline = Color(0xFF91826A), outlineVariant = Color(0xFF382E1E),
            primary = Color(0xFFF4B951), onPrimary = Color(0xFF241500),
            primaryContainer = Color(0xFF543203), onPrimaryContainer = Color(0xFFFCEBC7),
            secondary = Color(0xFFCBD5E8), onSecondary = Color(0xFF121A29),
            secondaryContainer = Color(0xFF273247), onSecondaryContainer = Color(0xFFEAEFF8),
            tertiary = Color(0xFF38D4BE), onTertiary = Color(0xFF052E28),
            tertiaryContainer = Color(0xFF0C453E), onTertiaryContainer = Color(0xFFCCF7F0),
            error = DarkError, onError = DarkOnError,
            errorContainer = DarkErrorContainer, onErrorContainer = DarkOnErrorContainer
        ),
        lightTools = listOf(
            Color(0xFF3449D8), Color(0xFF0B7D6E), Color(0xFF1C5F9E),
            Color(0xFF2D3E5E), Color(0xFF8E580B), Color(0xFF6B4208)
        ),
        darkTools = listOf(
            Color(0xFF8BA0FF), Color(0xFF38D4BE), Color(0xFF6BB6FF),
            Color(0xFFCBD5E8), Color(0xFFF4B951), Color(0xFFFCD34D)
        ),
        splashStart = Color(0xFF141009), splashMid = Color(0xFF21190C), splashEnd = Color(0xFF0B0905),
        splashGlow1 = Color(0xFFF4B951), splashGlow2 = Color(0xFF38D4BE), splashOrbit = Color(0xFFFCEBC7),
        splashLogoStart = Color(0xFF8E580B), splashLogoEnd = Color(0xFF4A2B02), splashTag = Color(0xFFF7DFA9)
    )

    /** Internal prestige system activated when Jumlo Pro + Royal Gold look is active (kept centralized out of Theme.kt). */
    val PRO_GOLD = ColorSystem(
        key = "PRO_GOLD", nameEn = "Jumlo Royal Gold", nameAr = "الذهبي الملكي",
        taglineEn = "Jumlo Pro signature finish", taglineAr = "مظهر جملو برو الذهبي",
        ramp = listOf(Color(0xFFFAF7F0), Color(0xFFF5B951), Color(0xFF8C5308), Color(0xFF0C0A06)),
        light = SystemScheme(
            background = Color(0xFFFAF7F0), surface = Color(0xFFFFFFFF),
            surfaceDim = Color(0xFFEFE8D8), surfaceBright = Color(0xFFFFFFFF),
            surfaceLowest = Color(0xFFFFFFFF), surfaceLow = Color(0xFFFDFAF4),
            surfaceContainer = Color(0xFFF3ECD9), surfaceHigh = Color(0xFFEBE2CB),
            surfaceHighest = Color(0xFFE2D7BC),
            onSurface = Color(0xFF1F1608), onSurfaceVariant = Color(0xFF5C4B32),
            outline = Color(0xFF846B3D), outlineVariant = Color(0xFFE7D8B1),
            primary = Color(0xFF8C5308), onPrimary = Color(0xFFFFFFFF),
            primaryContainer = Color(0xFFFCEBC7), onPrimaryContainer = Color(0xFF3B2300),
            secondary = Color(0xFF1F1608), onSecondary = Color(0xFFFDE68A),
            secondaryContainer = Color(0xFFF8EED5), onSecondaryContainer = Color(0xFF382404),
            tertiary = Color(0xFF0B7D6E), onTertiary = Color(0xFFFFFFFF),
            tertiaryContainer = Color(0xFFD9F4EE), onTertiaryContainer = Color(0xFF074A41),
            error = LightError, onError = LightOnError,
            errorContainer = LightErrorContainer, onErrorContainer = LightOnErrorContainer
        ),
        dark = SystemScheme(
            background = Color(0xFF0C0A06), surface = Color(0xFF120F0A),
            surfaceDim = Color(0xFF000000), surfaceBright = Color(0xFF2C2416),
            surfaceLowest = Color(0xFF000000), surfaceLow = Color(0xFF14110B),
            surfaceContainer = Color(0xFF1B170F), surfaceHigh = Color(0xFF231E14),
            surfaceHighest = Color(0xFF2C2416),
            onSurface = Color(0xFFFFFAF0), onSurfaceVariant = Color(0xFFCBBBA0),
            outline = Color(0xFF8F7647), outlineVariant = Color(0xFF3D3014),
            primary = Color(0xFFF5B951), onPrimary = Color(0xFF1A1200),
            primaryContainer = Color(0xFF382807), onPrimaryContainer = Color(0xFFFFE7A3),
            secondary = Color(0xFFFDE68A), onSecondary = Color(0xFF1F1502),
            secondaryContainer = Color(0xFF2B210B), onSecondaryContainer = Color(0xFFFDE68A),
            tertiary = Color(0xFF38D4BE), onTertiary = Color(0xFF052E28),
            tertiaryContainer = Color(0xFF0C453E), onTertiaryContainer = Color(0xFFCCF7F0),
            error = DarkError, onError = DarkOnError,
            errorContainer = DarkErrorContainer, onErrorContainer = DarkOnErrorContainer
        ),
        lightTools = listOf(
            Color(0xFF3449D8), Color(0xFF0B7D6E), Color(0xFF1C5F9E),
            Color(0xFF3A2C14), Color(0xFF8C5308), Color(0xFF704206)
        ),
        darkTools = listOf(
            Color(0xFF8BA0FF), Color(0xFF38D4BE), Color(0xFF6BB6FF),
            Color(0xFFD6C7AA), Color(0xFFF5B951), Color(0xFFFDE68A)
        ),
        splashStart = Color(0xFF120F0A), splashMid = Color(0xFF211A0E), splashEnd = Color(0xFF090704),
        splashGlow1 = Color(0xFFF5B951), splashGlow2 = Color(0xFF38D4BE), splashOrbit = Color(0xFFFCEBC7),
        splashLogoStart = Color(0xFF8C5308), splashLogoEnd = Color(0xFF4A2B02), splashTag = Color(0xFFFDE68A)
    )

    /** Picker order leads with Refined Teal (Pine Atelier default). */
    val ALL: List<ColorSystem> = listOf(TEAL, INDIGO, GRAPHITE, AMBER)

    /** Refined Teal / Pine Atelier is the flagship visual identity. */
    val DEFAULT: ColorSystem = TEAL

    /** Maps current and all legacy keys seamlessly so upgrading users never lose a theme choice. */
    fun systemFor(key: String?): ColorSystem = when (key) {
        "TEAL", "PINE", "EMERALD", "LUIGI" -> TEAL
        "INDIGO", "COBALT", "SUNSET" -> INDIGO
        "GRAPHITE", "INK", "SAPPHIRE", "AURORA" -> GRAPHITE
        "AMBER", "OCHRE", "VERMILION", "AMETHYST", "VIOLA" -> AMBER
        else -> DEFAULT
    }
}

/** The active color system JumloTheme provides to the whole tree. */
val LocalColorSystem = compositionLocalOf { ColorSystems.DEFAULT }

/**
 * Pillar (tool family) colors for a system. Slots: PDF, Images, Downloads,
 * Files, Vault. Semantic status, disabled, and overlay tokens live here too.
 */
fun pillarColors(system: ColorSystem, dark: Boolean): PillarColors {
    val s = system.scheme(dark)
    val tools = system.tools(dark)
    val familyColors =
        if (!dark) listOf(
            tools[0], Color(0xFFE5E9FC), Color(0xFF1C2A8A), Color(0xFF3449D8),
            tools[1], Color(0xFFD9F4EE), Color(0xFF074A41), Color(0xFF0B7D6E),
            tools[2], Color(0xFFDCEBF8), Color(0xFF11395E), Color(0xFF1C5F9E),
            tools[3], Color(0xFFE7ECF3), Color(0xFF182235), Color(0xFF2D3E5E),
            tools[4], Color(0xFFFCEBC7), Color(0xFF4A2B02), Color(0xFF8E580B)
        ) else listOf(
            tools[0], Color(0xFF202F7A), Color(0xFFE1E6FF), Color(0xFF8BA0FF),
            tools[1], Color(0xFF0C453E), Color(0xFFCCF7F0), Color(0xFF38D4BE),
            tools[2], Color(0xFF103454), Color(0xFFCDE7FF), Color(0xFF6BB6FF),
            tools[3], Color(0xFF1E293B), Color(0xFFE2E8F0), Color(0xFFB8C7E0),
            tools[4], Color(0xFF543203), Color(0xFFFCEBC7), Color(0xFFF4B951)
        )
    val (pdfP, pdfC, pdfOn, pdfSub) = familyColors.subList(0, 4)
    val (imgP, imgC, imgOn, imgSub) = familyColors.subList(4, 8)
    val (dlP, dlC, dlOn, dlSub) = familyColors.subList(8, 12)
    val (filP, filC, filOn, filSub) = familyColors.subList(12, 16)
    val (vltP, vltC, _, _) = familyColors.subList(16, 20)

    val (successPrimary, successContainer, warningPrimary, warningContainer) = if (!dark)
        listOf(Color(0xFF0E7C57), Color(0xFFD8F3E8), Color(0xFF945F10), Color(0xFFFCEBC7))
    else
        listOf(Color(0xFF34D399), Color(0xFF093A2B), Color(0xFFF4B951), Color(0xFF4A2B04))

    return PillarColors(
        pdfPrimary = pdfP, pdfContainer = pdfC, pdfOnContainer = pdfOn, pdfSubtitle = pdfSub,
        imagesPrimary = imgP, imagesContainer = imgC, imagesOnContainer = imgOn, imagesSubtitle = imgSub,
        downloadsPrimary = dlP, downloadsContainer = dlC, downloadsOnContainer = dlOn, downloadsSubtitle = dlSub,
        filesPrimary = filP, filesContainer = filC, filesOnContainer = filOn, filesSubtitle = filSub,
        vaultPrimary = vltP, vaultContainer = vltC,
        successPrimary = successPrimary, successContainer = successContainer,
        warningPrimary = warningPrimary, warningContainer = warningContainer,
        cardSurface = s.surfaceLow, cardBorder = s.outlineVariant,
        primaryActionBackground = s.primary, primaryActionText = s.onPrimary,
        dockSurface = if (dark) s.surfaceHigh else s.surfaceLowest, dockBorder = s.outlineVariant,
        activePillContainer = s.primaryContainer, activePillContent = s.onPrimaryContainer,
        disabledContainer = s.surfaceContainer,
        onDisabled = s.onSurfaceVariant.copy(alpha = 0.52f),
        overlayScrim = Color(0xFF060B14).copy(alpha = if (dark) 0.72f else 0.48f)
    )
}
