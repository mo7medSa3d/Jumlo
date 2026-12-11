package com.jumlo.app.ui.navigation

import com.jumlo.app.model.AppLanguage
import com.jumlo.app.model.UtilityTool
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

internal val ROOT_ROUTES = setOf("home", "tools", "files", "settings")
internal val DROP_TARGET_ROUTES = setOf("files", "workspace")
internal val MEDIA_WORKSPACE_TOOLS = setOf("dl_media", "dl_02")

internal fun title(tool: UtilityTool, language: AppLanguage) =
    if (language.isRtl) tool.titleAr else tool.titleEn

internal fun subtitle(tool: UtilityTool, language: AppLanguage) =
    if (language.isRtl) tool.subtitleAr else tool.subtitleEn

/** Serializable route arguments survive recreation; readable names are documented in ROUTES.md. */
@Serializable @SerialName("home") object HomeRoute
@Serializable @SerialName("tools") object ToolsRoute
@Serializable @SerialName("downloads") object DownloadsRoute
@Serializable @SerialName("tools/print") object PrintRoute
@Serializable @SerialName("files") object FilesRoute
@Serializable @SerialName("settings") object SettingsRoute
@Serializable @SerialName("settings/details") object SettingsDetailRoute
@Serializable @SerialName("settings/storage") object StorageRoute
@Serializable @SerialName("tools/scan") data class ScanRoute(val transitionOrigin: String = "tools", val initialMode: String? = null)
@Serializable @SerialName("tools/run") data class ToolRoute(val toolId: String, val transitionOrigin: String = "tools")
@Serializable @SerialName("files/viewer") data class ViewerRoute(val uri: String, val title: String, val returnTab: String? = null, val mimeType: String? = null)
@Serializable @SerialName("downloads/job") data class JobRoute(val jobId: String, val returnTab: String? = null)
@Serializable @SerialName("workspace") object WorkspaceRoute // Compatibility deep link.
@Serializable @SerialName("downloads/activity") object ActivityRoute
