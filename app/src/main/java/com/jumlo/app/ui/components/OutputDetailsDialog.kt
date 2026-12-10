package com.jumlo.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.jumlo.app.R
import com.jumlo.app.core.StoragePaths
import com.jumlo.app.model.OutputRecord
import com.jumlo.app.ui.theme.QuietTheme

/**
 * Shared output file details dialog used by Files and Activity screens.
 */
@Composable
fun OutputDetailsDialog(
    output: OutputRecord,
    onDismiss: () -> Unit
) {
    val category = StoragePaths.category(output.mimeType)
    val localizedCategory = stringResource(
        when (category) {
            "Video" -> R.string.redesign_filter_video
            "Audio" -> R.string.redesign_filter_audio
            "Images" -> R.string.redesign_filter_images
            "PDF" -> R.string.redesign_pdf_type
            else -> R.string.redesign_filter_documents
        }
    )
    val ext = output.displayName.substringAfterLast('.', "").uppercase()
        .takeIf { it.isNotEmpty() && it.length <= 6 }
    val formatLabel = if (ext != null && !ext.equals(localizedCategory, ignoreCase = true) && !ext.equals(category, ignoreCase = true)) {
        "$localizedCategory · $ext"
    } else {
        ext ?: localizedCategory
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = QuietTheme.shapes.heroCard,
        title = {
            Text(
                text = output.displayName,
                style = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
                modifier = Modifier.semantics { heading() }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = formatLabel,
                    style = QuietTheme.typography.metadataStrong,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = formatOutputSizeSummary(output),
                    style = QuietTheme.typography.bodyMedium
                )
                output.metadata.pageCount?.let { count ->
                    Text(
                        text = stringResource(R.string.output_pages_count, count),
                        style = QuietTheme.typography.metadata,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val appLabel = stringResource(R.string.app_name)
                val savedDescription = if (output.publicUri.isNullOrBlank()) {
                    stringResource(R.string.output_saved_privately)
                } else {
                    val folder = buildString {
                        append(appLabel).append(" / ").append(localizedCategory)
                        output.metadata.subfolder?.takeIf { it.isNotBlank() }?.let { append(" / ").append(it) }
                    }
                    stringResource(R.string.output_saved_location, folder)
                }
                Text(
                    text = savedDescription,
                    style = QuietTheme.typography.metadata.copy(textDirection = TextDirection.Content),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.account_done))
            }
        }
    )
}
