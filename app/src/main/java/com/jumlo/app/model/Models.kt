package com.jumlo.app.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

enum class PillarCategory(val labelEn: String, val labelAr: String) {
    PDF("PDF", "ملفات PDF"),
    IMAGES("Images", "أدوات الصور"),
    DOWNLOADS("Downloads", "مدير التنزيلات"),
    FILES("Files", "متصفح الملفات"),
    VAULT("Vault", "الخزنة المشفرة")
}

enum class ThemeMode(val labelEn: String, val labelAr: String, val subtitleEn: String, val subtitleAr: String) {
    SYSTEM("System Default", "افتراضي النظام", "Follows Android OS setting", "يتبع إعدادات نظام أندرويد"),
    LIGHT("Light Theme", "المظهر الفاتح", "Crisp studio light & high contrast", "مظهر فاتح نقي وتباين عالٍ"),
    DARK("Dark Theme", "المظهر الداكن", "Deep indigo-slate dark theme", "ثيم داكن عميق ومريح للعين"),
    AMOLED("AMOLED Black", "أسود OLED", "True black for OLED displays", "أسود حقيقي لشاشات OLED")
}

enum class AppLanguage(val code: String, val displayName: String, val nativeSubtitle: String) {
    SYSTEM("", "Use device setting", "Follows device language"),
    ENGLISH("en-US", "English (US)", "English layout"),
    ARABIC("ar", "العربية (Arabic)", "العربية - واجهة كاملة من اليمين لليسار");

    val isRtl: Boolean
        get() = when (this) {
            ARABIC -> true
            ENGLISH -> false
            SYSTEM -> java.util.Locale.getDefault().language.equals("ar", ignoreCase = true)
        }
}

enum class FileViewMode { LIST, GRID;
    companion object {
        /** Migrate the removed gallery view without losing other preferences. */
        fun fromStored(value: String?): FileViewMode = entries.firstOrNull { it.name == value } ?: GRID
    }
}
enum class HapticIntensity { OFF, LIGHT, MEDIUM, STRONG }

enum class DockTab(val route: String, val labelEn: String, val labelAr: String) {
    HOME("home", "Home", "الرئيسية"),
    TOOLS("tools", "Tools", "الأدوات"),
    DOWNLOADS("downloads", "Downloads", "التنزيلات"),
    PRINT("print", "Print", "طباعة"),
    FILES("files", "Files", "الملفات"),
    SETTINGS("settings", "Settings", "الإعدادات")
}



enum class ResizeMode(val labelEn: String, val labelAr: String) {
    LONGEST_EDGE("Longest Edge", "الحافة الأطول"),
    WIDTH_HEIGHT("Width / Height", "العرض / الارتفاع"),
    BOUNDING_BOX("Bounding Box", "مربع الإحاطة"),
    PERCENTAGE("Percentage", "النسبة المئوية")
}

enum class FittingStrategy(val labelEn: String, val descEn: String) {
    FIT_WITHIN("Fit within", "Preserves whole picture"),
    FILL_CROP("Fill & crop", "No borders, loses edges"),
    PAD_MATTE("Pad with matte", "Solid or blur letterbox"),
    STRETCH("Stretch", "Distorts proportions")
}

@Immutable
data class UtilityTool(
    val id: String,
    val route: String,
    val pillar: PillarCategory,
    val titleEn: String,
    val titleAr: String,
    val subtitleEn: String,
    val subtitleAr: String,
    val iconName: String,
    val isExpansionConcept: Boolean = false,
    val conceptCode: String? = null
)

@Immutable
data class ManagedFileItem(
    val id: String,
    val name: String,
    val path: String,
    val folder: String,
    val extension: String,
    val mimeType: String,
    val sizeBytes: Long,
    val formattedSize: String,
    val pageCount: Int? = null,
    val dimensions: String? = null,
    val itemCount: Int? = null,
    val modifiedLabelEn: String,
    val modifiedLabelAr: String,
    val isDraft: Boolean = false,
    val isArchive: Boolean = false,
    val isSelected: Boolean = false,
    val spaceSavedPercent: Int? = null,
    val uncompressedBytes: Long? = null
)

@Immutable
data class ParsedUrlCandidate(
    val lineNumber: Int,
    val rawUrl: String,
    val fileName: String,
    val estimatedSizeLabel: String,
    val status: UrlValidationStatus,
    val statusReason: String,
    val keepDuplicate: Boolean = false
)

enum class UrlValidationStatus {
    VALID, DUPLICATE, UNSUPPORTED_PROTOCOL, MALFORMED
}

@Immutable
@Serializable
data class FileFolder(
    val id: String,
    val name: String,
    val createdAtEpochMs: Long = 0L,
    val parentId: String? = null
)

data class AppSettingsState(
    val hasCompletedOnboarding: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val respectReducedMotion: Boolean = false,
    val hapticFeedbackOnCommit: Boolean = true,
    val hapticIntensity: HapticIntensity = HapticIntensity.LIGHT,
    val soundsEnabled: Boolean = true,
    val downloadDestinationFolder: String = "Download/Jumlo",
    val maxConcurrentDownloads: Int = 2,
    val defaultVideoQuality: String = "BEST",
    val defaultAudioQuality: Int = 192,
    val fileViewMode: FileViewMode = FileViewMode.GRID,
    val colorSystem: String = "INDIGO",
    val dynamicColorEnabled: Boolean = false,
    val fontScale: String = "NORMAL",
    val wifiOnlyDefault: Boolean = false,
    val notificationsGranted: Boolean = false,
    val quickActionIds: List<String> = listOf("pdf_02", "pdf_03", "img_02", "pdf_compress"),
    val recentToolIds: List<String> = emptyList(),
    val mostUsedToolIds: List<String> = emptyList(),
    /** Complete count-based order for the flat catalogue; no usage is synthesized. */
    val rankedToolIds: List<String> = emptyList(),
    /** Local only; UUIDs of outputs pinned by the user, not cloud identities. */
    val favoriteOutputIds: Set<String> = emptySet(),
    /** The initial ViewModel placeholder is never presented as a saved preference. */
    val isLoaded: Boolean = false,
    /** User-facing document names; verified output payloads remain immutable. */
    val outputNames: Map<String,String> = emptyMap(),
    /** The extraction service the downloader may use; empty means direct links only. */
    val mediaServiceUrl: String = "",
    /** The shared secret of the downloader service, when it asks for one. */
    val mediaServiceToken: String = "",
    /** User-created virtual folders for drag-and-drop organization in Files. */
    val fileFolders: List<FileFolder> = emptyList(),
    val lockedFolderIds: Set<String> = emptySet(),
    /** Maps outputId -> folderId for outputs organized into virtual folders. */
    val outputFolderIds: Map<String, String> = emptyMap(),
    val proTrialsUsed: Int = 0,
    val proGoldThemeEnabled: Boolean = true
)
