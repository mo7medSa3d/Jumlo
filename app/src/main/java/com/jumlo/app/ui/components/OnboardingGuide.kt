package com.jumlo.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.jumlo.app.R
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.automirrored.rounded.ChevronRight
import com.jumlo.app.ui.icons.rounded.AutoAwesome
import com.jumlo.app.ui.icons.rounded.DocumentScanner
import com.jumlo.app.ui.icons.rounded.FolderOpen
import com.jumlo.app.ui.icons.rounded.GridView
import com.jumlo.app.ui.icons.rounded.Lock
import com.jumlo.app.ui.theme.LocalColorSystem
import com.jumlo.app.ui.theme.QuietTheme
import com.jumlo.app.ui.theme.ToolIconColors

private data class OnboardingSpotlight(
    val key: String,
    val labelRes: Int,
    val bodyRes: Int,
    val icon: ImageVector
)

/** Interactive Play-Store value showcase + local-first quick start with zero account friction. */
@Composable
fun OnboardingGuide(
    onImport: () -> Unit,
    onScan: () -> Unit,
    onExplore: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars
    val spotlights = remember {
        listOf(
            OnboardingSpotlight("scan", R.string.onboarding_pill_scan, R.string.onboarding_showcase_scan, Icons.Rounded.DocumentScanner),
            OnboardingSpotlight("ai", R.string.onboarding_pill_ai, R.string.onboarding_showcase_ai, Icons.Rounded.AutoAwesome),
            OnboardingSpotlight("vault", R.string.onboarding_pill_vault, R.string.onboarding_showcase_vault, Icons.Rounded.Lock)
        )
    }
    var selectedSpotlight by rememberSaveable { mutableIntStateOf(0) }
    val active = spotlights[selectedSpotlight.coerceIn(0, spotlights.lastIndex)]

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = QuietTheme.shapes.heroCard,
            color = colors.surface,
            border = BorderStroke(1.dp, pillars.cardBorder),
            shadowElevation = 16.dp,
            modifier = Modifier.fillMaxWidth().testTag("onboarding.guide")
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(QuietTheme.shapes.iconTile)
                            .background(LocalColorSystem.current.splashLogoStart),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_launcher_foreground),
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier.size(48.dp)
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            stringResource(R.string.quick_start_title),
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            color = colors.onSurface,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            stringResource(R.string.quick_start_subtitle),
                            style = QuietTheme.typography.metadata,
                            color = colors.onSurfaceVariant
                        )
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(spotlights.size, key = { spotlights[it].key }) { idx ->
                        val item = spotlights[idx]
                        FilterChip(
                            selected = selectedSpotlight == idx,
                            onClick = { selectedSpotlight = idx },
                            shape = QuietTheme.shapes.pill,
                            border = null,
                            modifier = Modifier.heightIn(min = 44.dp),
                            leadingIcon = { Icon(item.icon, null, modifier = Modifier.size(16.dp)) },
                            label = {
                                Text(
                                    stringResource(item.labelRes),
                                    style = QuietTheme.typography.metadataStrong
                                )
                            }
                        )
                    }
                }

                Surface(
                    shape = QuietTheme.shapes.card,
                    color = colors.surfaceContainerLow,
                    border = BorderStroke(1.dp, pillars.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            stringResource(active.bodyRes),
                            style = QuietTheme.typography.bodyMedium,
                            color = colors.onSurface
                        )
                        Surface(
                            shape = QuietTheme.shapes.pill,
                            color = pillars.proContainer.copy(alpha = 0.72f)
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(shape = CircleShape, color = pillars.proContainer, modifier = Modifier.size(16.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Image(
                                            painter = painterResource(R.drawable.ic_pro_crown_glyph),
                                            contentDescription = null,
                                            modifier = Modifier.size(11.dp)
                                        )
                                    }
                                }
                                Text(
                                    stringResource(R.string.onboarding_trial_badge),
                                    style = QuietTheme.typography.metadataStrong,
                                    color = pillars.proOnContainer
                                )
                            }
                        }
                    }
                }

                OnboardingAction(
                    R.string.quick_start_import,
                    R.string.quick_start_import_desc,
                    accentToolId = "file_07",
                    icon = Icons.Rounded.FolderOpen,
                    onClick = onImport,
                    tag = "onboarding.import"
                )
                OnboardingAction(
                    R.string.quick_start_scan,
                    R.string.quick_start_scan_desc,
                    accentToolId = "scan_doc",
                    icon = Icons.Rounded.DocumentScanner,
                    onClick = onScan,
                    tag = "onboarding.scan"
                )
                OnboardingAction(
                    R.string.quick_start_explore,
                    R.string.quick_start_explore_desc,
                    accentToolId = "explore_tools",
                    icon = Icons.Rounded.GridView,
                    onClick = onExplore,
                    tag = "onboarding.explore"
                )

                Text(
                    stringResource(R.string.quick_start_privacy),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall
                )
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)
                        .testTag("onboarding.dismiss")
                ) { Text(stringResource(R.string.quick_start_skip)) }
            }
        }
    }
}

@Composable
private fun OnboardingAction(
    title: Int,
    description: Int,
    accentToolId: String,
    icon: ImageVector,
    onClick: () -> Unit,
    tag: String
) {
    val colors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars
    val tileColor = remember(accentToolId) { ToolIconColors.iconColorFor(accentToolId) }
    val glyphTint = remember(tileColor) { ToolIconColors.glyphOn(tileColor) }
    Surface(
        onClick = onClick,
        shape = QuietTheme.shapes.card,
        color = pillars.cardSurface,
        border = BorderStroke(1.dp, pillars.cardBorder),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(tag)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = QuietTheme.shapes.iconTile,
                color = tileColor,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(icon, null, tint = glyphTint, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                Text(
                    stringResource(title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface
                )
                Text(
                    stringResource(description),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
            Icon(
                Icons.AutoMirrored.Rounded.ChevronRight,
                null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
