package com.jumlo.app.ui.files

import com.jumlo.app.model.AppSettingsState
import com.jumlo.app.model.FileFolder
import java.time.Instant
import java.time.ZoneId

/** Calendar-day grouping uses local days, not a 24-hour duration (DST-safe). */
enum class FileDateGroup { TODAY, YESTERDAY, EARLIER }

fun fileDateGroup(epochMillis: Long, nowEpochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): FileDateGroup {
    val day = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowEpochMillis).atZone(zone).toLocalDate()
    return when (day) {
        today -> FileDateGroup.TODAY
        today.minusDays(1) -> FileDateGroup.YESTERDAY
        else -> FileDateGroup.EARLIER
    }
}

internal fun isFolderChainLocked(
    folderId: String?,
    lockedFolderIds: Set<String>,
    foldersById: Map<String, FileFolder>,
    unlockedFolderIds: Set<String> = emptySet()
): Boolean {
    var cursor = folderId
    val visited = HashSet<String>()
    while (cursor != null && visited.add(cursor)) {
        if (cursor in lockedFolderIds && cursor !in unlockedFolderIds) return true
        cursor = foldersById[cursor]?.parentId
    }
    return false
}

internal fun isOutputLockedByVault(
    outputId: String,
    settings: AppSettingsState,
    foldersById: Map<String, FileFolder> = settings.fileFolders.associateBy { it.id },
    unlockedFolderIds: Set<String> = emptySet()
): Boolean = isFolderChainLocked(
    folderId = settings.outputFolderIds[outputId],
    lockedFolderIds = settings.lockedFolderIds,
    foldersById = foldersById,
    unlockedFolderIds = unlockedFolderIds
)
