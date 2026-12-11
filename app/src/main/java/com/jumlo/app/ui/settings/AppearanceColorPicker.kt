package com.jumlo.app.ui.settings

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jumlo.app.R
import com.jumlo.app.model.AppLanguage
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.rounded.Check
import com.jumlo.app.ui.theme.ColorSystem
import com.jumlo.app.ui.theme.ColorSystems
import com.jumlo.app.ui.theme.QuietTheme

/**
 * Appearance > Color system: four curated Deep Indigo Studio variants
 * (Deep Indigo default, Refined Teal, Executive Graphite, Royal Amber)
 * plus optional Dynamic Color on Android 12+ (default OFF).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceColorPicker(
    current: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    language: AppLanguage = AppLanguage.ENGLISH,
    dynamicColorEnabled: Boolean = false,
    onToggleDynamicColor: ((Boolean) -> Unit)? = null
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = QuietTheme.shapes.modalSheetTop,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.pref_app_color),
                    style = QuietTheme.typography.sectionTitle,
                    modifier = Modifier.semantics { heading() }
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && onToggleDynamicColor != null) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = QuietTheme.shapes.innerPanel,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = dynamicColorEnabled,
                                role = Role.Switch,
                                onValueChange = onToggleDynamicColor
                            )
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                stringResource(R.string.pref_dynamic_color),
                                style = QuietTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                stringResource(R.string.pref_dynamic_color_desc),
                                style = QuietTheme.typography.metadata,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = dynamicColorEnabled, onCheckedChange = null)
                    }
                }
            }
            ColorSystems.ALL.forEach { system ->
                SystemCard(
                    system = system,
                    language = language,
                    dark = isDark,
                    selected = !dynamicColorEnabled && system.key == ColorSystems.systemFor(current).key,
                    onClick = {
                        if (dynamicColorEnabled) onToggleDynamicColor?.invoke(false)
                        onSelect(system.key)
                    }
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}

@Composable
private fun SystemCard(
    system: ColorSystem,
    language: AppLanguage,
    dark: Boolean,
    selected: Boolean,
    onClick: () -> Unit
) {
    val scheme = system.scheme(dark)
    val surfaceColor = if (dark) scheme.surfaceContainer else scheme.background
    val ink = scheme.onSurface
    val softInk = scheme.onSurfaceVariant
    val primary = scheme.primary
    val onPrimary = scheme.onPrimary
    val borderColor = if (selected) primary else scheme.outlineVariant
    Surface(
        onClick = onClick,
        modifier = Modifier.semantics { this.selected = selected; role = Role.RadioButton },
        color = surfaceColor,
        shape = QuietTheme.shapes.innerPanel,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
        shadowElevation = 0.dp
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(86.dp).height(28.dp)) {
                    system.ramp.forEachIndexed { i, color ->
                        Box(
                            Modifier
                                .align(Alignment.CenterStart)
                                .offset(x = (18 * i).dp)
                                .size(28.dp)
                                .background(color, CircleShape)
                                .border(2.dp, surfaceColor, CircleShape)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                if (selected) {
                    Surface(
                        shape = CircleShape,
                        color = primary,
                        modifier = Modifier.size(26.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = null,
                                tint = onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            Box(
                Modifier.fillMaxWidth().height(8.dp).background(
                    Brush.horizontalGradient(system.ramp), QuietTheme.shapes.bar
                )
            )
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    if (language.isRtl) system.nameAr else system.nameEn,
                    style = QuietTheme.typography.body.copy(fontWeight = FontWeight.SemiBold),
                    color = ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    if (language.isRtl) system.taglineAr else system.taglineEn,
                    style = QuietTheme.typography.metadata,
                    color = softInk,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
