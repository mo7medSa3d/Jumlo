package com.jumlo.app.ui.files

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.jumlo.app.R
import com.jumlo.app.data.files.DocumentEntry
import com.jumlo.app.data.files.DocumentListing
import com.jumlo.app.data.files.previewDocumentRename
import com.jumlo.app.ui.components.FileMenuRow
import com.jumlo.app.ui.components.TechnicalText
import com.jumlo.app.ui.components.formatBytes
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.rounded.Folder
import com.jumlo.app.ui.icons.rounded.InsertDriveFile
import com.jumlo.app.ui.theme.QuietTheme
import com.jumlo.app.ui.theme.pressFeedback

@Composable
internal fun RowScope.NeonBatchAction(
    icon: ImageVector,
    label: String,
    onAction: () -> Unit,
    destructive: Boolean = false
) {
    Column(
        Modifier
            .widthIn(min = 68.dp)
            .heightIn(min = 48.dp)
            .clip(QuietTheme.shapes.inputField)
            .pressFeedback()
            .clickable(onClick = onAction)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            icon,
            null,
            Modifier.size(22.dp),
            tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        )
        Text(
            label,
            style = QuietTheme.typography.metadata,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal val FileSelectionSaver = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })

internal val FileSortOptions = listOf(
    "date" to R.string.redesign_sort_date,
    "size" to R.string.redesign_sort_size,
    "name" to R.string.redesign_sort_name,
    "type" to R.string.redesign_sort_type
)

internal val FileGroupOptions = listOf(
    "none" to R.string.modern_group_none,
    "date" to R.string.redesign_sort_date,
    "type" to R.string.redesign_sort_type
)

internal fun Set<String>.symmetric(id: String): Set<String> = if (id in this) this - id else this + id

internal fun findFragmentActivity(context: Context): FragmentActivity? =
    generateSequence<Context>(context) { c ->
        (c as? ContextWrapper)?.baseContext?.takeUnless { it === c }
    }.filterIsInstance<FragmentActivity>().firstOrNull()

@Composable
internal fun ProviderFileRow(
    entry: DocumentEntry,
    destinationWritable: Boolean,
    onBrowse: () -> Unit,
    onOpen: () -> Unit,
    onImport: () -> Unit,
    onCopy: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val showMutations = !entry.isDirectory && (entry.canRename || entry.canDelete)
    FileMenuRow(
        entry.name,
        if (entry.isDirectory) stringResource(R.string.files_folder_label) else formatBytes(entry.sizeBytes),
        if (entry.readable) ({ if (entry.isDirectory) onBrowse() else onOpen() }) else null,
        if (entry.isDirectory) Icons.Rounded.Folder else Icons.Rounded.InsertDriveFile,
        showOverflow = entry.readable || showMutations
    ) { close ->
        if (entry.isDirectory && entry.readable) {
            DropdownMenuItem(text = { Text(stringResource(R.string.files_browse_inside)) }, onClick = { close(); onBrowse() })
        }
        if (!entry.isDirectory && entry.readable) {
            DropdownMenuItem(text = { Text(stringResource(R.string.action_open)) }, onClick = { close(); onOpen() })
            DropdownMenuItem(text = { Text(stringResource(R.string.files_import_action)) }, onClick = { close(); onImport() })
            if (destinationWritable) {
                DropdownMenuItem(text = { Text(stringResource(R.string.action_copy)) }, onClick = { close(); onCopy() })
            }
        }
        if (!entry.isDirectory) {
            if (entry.canRename) {
                DropdownMenuItem(text = { Text(stringResource(R.string.action_rename)) }, onClick = { close(); onRename() })
            }
            if (entry.canDelete) {
                DropdownMenuItem(text = { Text(stringResource(R.string.files_delete_original)) }, onClick = { close(); onDelete() })
            }
        }
    }
}

@Composable
internal fun ProviderRenameDialog(
    sourceUri: String,
    enteredName: String,
    listing: DocumentListing?,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val preview = remember(listing, sourceUri, enteredName) { previewDocumentRename(listing, sourceUri, enteredName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_rename_title), modifier = Modifier.semantics { heading() }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(
                    enteredName,
                    onNameChange,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.files_rename_new_name)) },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
                    isError = preview.errorCode != null
                )
                preview.name?.let { name ->
                    Text(stringResource(R.string.files_rename_proposed), style = QuietTheme.typography.metadataStrong)
                    TechnicalText(name)
                }
                val message = when (preview.errorCode) {
                    "INVALID_FILENAME" -> R.string.files_rename_invalid_name
                    "DESTINATION_EXISTS" -> R.string.files_rename_exists
                    "ACCESS_LOST" -> R.string.msg_access_lost
                    "PROVIDER_RENAME_UNAVAILABLE" -> R.string.msg_provider_unavailable
                    else -> if (!preview.canConfirm) R.string.files_rename_unchanged else null
                }
                message?.let {
                    Text(
                        stringResource(it),
                        style = QuietTheme.typography.metadata,
                        color = if (preview.errorCode != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = preview.canConfirm,
                onClick = { if (preview.canConfirm) preview.name?.let(onConfirm) }
            ) { Text(stringResource(R.string.action_rename)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}
