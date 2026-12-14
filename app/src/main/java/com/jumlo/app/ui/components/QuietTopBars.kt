package com.jumlo.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jumlo.app.R
import com.jumlo.app.model.PillarCategory
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.automirrored.rounded.ArrowBack
import com.jumlo.app.ui.icons.rounded.MoreVert
import com.jumlo.app.ui.icons.rounded.Settings
import com.jumlo.app.ui.theme.QuietTheme
import com.jumlo.app.ui.theme.ToolIconColors

@Composable
@Suppress("UNUSED_PARAMETER")
fun QuietRootTopBar(
    title: String,
    titleContent: (@Composable () -> Unit)? = null,
    badgeText: String? = null,
    onSearchClick: (() -> Unit)? = null,
    onSettingsClick: () -> Unit,
    onAccountClick: (() -> Unit)? = null,
    onVaultClick: (() -> Unit)? = null,
    showSettings: Boolean = true,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars
    Surface(
        color = colors.surface,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(top = 6.dp, bottom = 6.dp)
                    .padding(horizontal = QuietTheme.spacing.canvasGutterCompact),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (titleContent != null) {
                    Box(Modifier.weight(1f).semantics { heading() }) { titleContent() }
                } else {
                    Text(
                        title,
                        style = QuietTheme.typography.screenTitle.copy(fontWeight = FontWeight.Bold),
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).semantics { heading() }
                    )
                }
                badgeText?.let { QuietBadge(it, colors.primaryContainer, colors.onPrimaryContainer) }
                trailingContent?.invoke(this)
                if (showSettings) QuietTonalIconButton(
                    icon = Icons.Rounded.Settings,
                    contentDescription = stringResource(R.string.settings_title),
                    onClick = onSettingsClick,
                    size = 48.dp,
                    containerColor = colors.surfaceContainer
                )
            }
            HorizontalDivider(thickness = 1.dp, color = pillars.cardBorder)
        }
    }
}

@Composable
fun QuietWorkspaceTopBar(
    title: String,
    subtitle: String? = null,
    badgeText: String? = null,
    pillar: PillarCategory = PillarCategory.PDF,
    onBack: () -> Unit,
    onMoreClick: (() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    toolId: String? = null
) {
    val colors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars
    val backCd = stringResource(R.string.scan_back)
    val moreCd = stringResource(R.string.action_customize)
    val (badgeBg, badgeFg) = when (pillar) {
        PillarCategory.PDF -> pillars.pdfContainer to pillars.pdfOnContainer
        PillarCategory.IMAGES -> pillars.imagesContainer to pillars.imagesOnContainer
        PillarCategory.DOWNLOADS -> pillars.downloadsContainer to pillars.downloadsOnContainer
        PillarCategory.FILES -> pillars.filesContainer to pillars.filesOnContainer
        PillarCategory.VAULT -> pillars.vaultContainer to pillars.vaultPrimary
    }

    Surface(
        color = colors.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                    .padding(vertical = 8.dp)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    QuietTonalIconButton(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = backCd,
                        onClick = onBack,
                        size = 48.dp,
                        containerColor = colors.surfaceContainer
                    )
                    toolId?.let { id ->
                        val iconBg = remember(id) { ToolIconColors.iconColorFor(id) }
                        val iconTint = remember(iconBg) { ToolIconColors.glyphOn(iconBg) }
                        Box(
                            Modifier
                                .padding(start = 10.dp)
                                .size(40.dp)
                                .clip(QuietTheme.shapes.thumbnail)
                                .background(iconBg),
                            contentAlignment = Alignment.Center
                        ) {
                            ToolIcon(id, iconTint, Modifier.size(22.dp).toolSharedElement(id))
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = title,
                                style = QuietTheme.typography.sectionTitle.copy(textDirection = TextDirection.Content),
                                color = colors.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false).semantics { heading() }
                            )
                            if (badgeText != null) {
                                QuietBadge(text = badgeText, containerColor = badgeBg, contentColor = badgeFg)
                            }
                        }
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                style = QuietTheme.typography.metadata,
                                color = colors.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    trailingContent?.invoke(this)
                    if (onMoreClick != null) {
                        QuietTonalIconButton(
                            icon = Icons.Rounded.MoreVert,
                            contentDescription = moreCd,
                            onClick = onMoreClick,
                            size = 48.dp,
                            containerColor = colors.surfaceContainer
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 1.dp, color = pillars.cardBorder)
        }
    }
}

/** Unified top-of-list header shared across root tabs (Tools, Files, Settings). */
@Composable
fun QuietRootScreenHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable RowScope.() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = QuietTheme.typography.metadata,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailingContent != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                content = trailingContent
            )
        }
    }
}
