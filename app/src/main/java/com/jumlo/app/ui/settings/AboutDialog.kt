package com.jumlo.app.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jumlo.app.BuildConfig
import com.jumlo.app.R
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.automirrored.rounded.ChevronRight
import com.jumlo.app.ui.icons.rounded.AutoAwesome
import com.jumlo.app.ui.icons.rounded.Close
import com.jumlo.app.ui.icons.rounded.Lock
import com.jumlo.app.ui.icons.rounded.Star
import com.jumlo.app.ui.theme.LocalColorSystem
import com.jumlo.app.ui.theme.QuietTheme

/** Clean Play-Store style About dialog with version, Play Store rating, privacy, and quick guide. */
@Composable
internal fun JumloAboutDialog(
    onReplayGuide: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = QuietTheme.shapes.heroCard,
            color = colors.surfaceContainerLow,
            border = BorderStroke(1.dp, pillars.cardBorder),
            shadowElevation = 20.dp,
            modifier = Modifier
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
        ) {
            Box(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(QuietTheme.shapes.iconTile)
                                .background(LocalColorSystem.current.splashLogoStart),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painter = painterResource(R.drawable.ic_launcher_foreground),
                                contentDescription = stringResource(R.string.app_name),
                                modifier = Modifier.size(72.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            color = colors.onSurface,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.semantics { heading() }
                        )
                        Surface(
                            shape = QuietTheme.shapes.pill,
                            color = colors.surfaceContainerHigh
                        ) {
                            Text(
                                text = stringResource(R.string.about_version_label, formatDisplayVersion(BuildConfig.VERSION_NAME)),
                                style = QuietTheme.typography.metadataStrong.copy(textDirection = TextDirection.Content),
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp)
                            )
                        }
                    }

                    Surface(
                        shape = QuietTheme.shapes.card,
                        color = pillars.cardSurface,
                        border = BorderStroke(1.dp, pillars.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(colors.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Lock, null, tint = colors.primary, modifier = Modifier.size(17.dp))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = stringResource(R.string.about_promise_title),
                                    style = QuietTheme.typography.metadataStrong,
                                    color = colors.onSurface
                                )
                                Text(
                                    text = stringResource(R.string.about_promise_body),
                                    style = QuietTheme.typography.metadata,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Surface(
                        shape = QuietTheme.shapes.card,
                        color = pillars.cardSurface,
                        border = BorderStroke(1.dp, pillars.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            AboutActionRow(
                                icon = Icons.Rounded.Star,
                                title = stringResource(R.string.about_rate_play),
                                subtitle = stringResource(R.string.about_rate_play_sub),
                                onClick = {
                                    val pkg = context.packageName
                                    val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
                                    val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg"))
                                    runCatching { context.startActivity(market) }.onFailure { runCatching { context.startActivity(web) } }
                                }
                            )
                            HorizontalDivider(color = pillars.cardBorder.copy(alpha = 0.6f))
                            AboutActionRow(
                                icon = Icons.Rounded.Lock,
                                title = stringResource(R.string.account_privacy),
                                subtitle = null,
                                onClick = onOpenPrivacy
                            )
                            HorizontalDivider(color = pillars.cardBorder.copy(alpha = 0.6f))
                            AboutActionRow(
                                icon = Icons.Rounded.AutoAwesome,
                                title = stringResource(R.string.quick_start_replay),
                                subtitle = null,
                                onClick = { onDismiss(); onReplayGuide() }
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.about_footer),
                        style = QuietTheme.typography.metadata,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceContainerHigh,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Close,
                                stringResource(R.string.action_close),
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(colors.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = colors.primary, modifier = Modifier.size(17.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = QuietTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = colors.onSurface)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = QuietTheme.typography.metadata.copy(textDirection = TextDirection.Content),
                    color = colors.onSurfaceVariant
                )
            }
        }
        Icon(Icons.AutoMirrored.Rounded.ChevronRight, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}

/** Strips internal build flavor suffixes (e.g. "-compact", "-debug") for user-facing display. */
internal fun formatDisplayVersion(rawVersion: String): String =
    rawVersion.trim().substringBefore("-").ifBlank { rawVersion.trim() }
