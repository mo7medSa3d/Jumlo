package com.jumlo.app.ui.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.automirrored.rounded.ChevronRight
import com.jumlo.app.ui.icons.rounded.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jumlo.app.R
import com.jumlo.app.model.AppLanguage
import com.jumlo.app.model.ThemeMode
import com.jumlo.app.ui.AppViewModel
import com.jumlo.app.ui.components.QuietRootScreenHeader
import com.jumlo.app.ui.components.formatBytes
import com.jumlo.app.ui.theme.ColorSystems
import com.jumlo.app.ui.theme.QuietTheme
import com.jumlo.app.ui.theme.settingsIconStyleFor

private val SIMPLE_THEMES = listOf(ThemeMode.SYSTEM, ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.AMOLED)

private fun areNotificationsGranted(context: Context): Boolean {
    val managerEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
    val postPermissionGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
    return managerEnabled && postPermissionGranted
}

/** Preferences that change an everyday action. Platform and scheduler policy stay out of this page. */
@Composable
fun SettingsScreen(
    viewModel: AppViewModel,
    onRequestNotifications: () -> Unit,
    onExportLogs: () -> Unit,
    onChooseDownloadFolder: () -> Unit,
    onOpenSavedFolder: () -> Unit,
    onShowGuide: () -> Unit = {},
    onOpenStorage: (() -> Unit)? = null,
    onOpenPro: (() -> Unit)? = null,
    listState: LazyListState = rememberLazyListState(),
    resetToRootEpoch: Int = 0
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val storage by viewModel.storage.collectAsStateWithLifecycle()
    val outputs by viewModel.outputs.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val proEntitlement by viewModel.proEntitlement.collectAsStateWithLifecycle()
    val notificationEpoch by viewModel.notificationPermissionEpoch.collectAsStateWithLifecycle()
    var localProSheetOpen by rememberSaveable { mutableStateOf(false) }
    val openProSheet = { if (onOpenPro != null) onOpenPro() else localProSheetOpen = true }
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var notificationsOn by remember { mutableStateOf(areNotificationsGranted(context)) }
    LaunchedEffect(notificationEpoch) {
        notificationsOn = areNotificationsGranted(context)
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsOn = areNotificationsGranted(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val hostActivity = remember(context) {
        generateSequence<android.content.Context>(context) { c -> (c as? android.content.ContextWrapper)?.baseContext?.takeUnless { it === c } }
            .filterIsInstance<android.app.Activity>().firstOrNull()
    }
    // Row icons use fixed per-row colors, never the user accent.
    val dark = isDarkTheme(settings.themeMode)
    val totalStorageBytes = remember(storage) {
        storage.outputs + storage.partials + storage.temporary + storage.trash
    }
    var panel by rememberSaveable { mutableStateOf<String?>(null) }
    val reduceMotion = com.jumlo.app.ui.theme.LocalReducedMotion.current
    LaunchedEffect(resetToRootEpoch) {
        if (resetToRootEpoch > 0) {
            panel = null
            if (reduceMotion) listState.scrollToItem(0) else listState.animateScrollToItem(0)
        }
    }
    LaunchedEffect(Unit) { viewModel.refreshStorage() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 680.dp
        val horizontalPad = when {
            wide -> 24.dp
            maxWidth < 360.dp -> 12.dp
            else -> 16.dp
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .widthIn(max = 840.dp)
                .fillMaxSize()
                .align(Alignment.TopCenter)
                .testTag("settings.screen"),
            contentPadding = PaddingValues(start = horizontalPad, end = horizontalPad, top = 12.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), bottom = QuietTheme.spacing.listBottomBuffer + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item("settings-header", contentType = "header") {
                QuietRootScreenHeader(title = stringResource(R.string.settings_title))
            }
            item("pro-banner", contentType = "pro") {
                val pillars = QuietTheme.pillars
                Surface(
                    onClick = openProSheet,
                    shape = QuietTheme.shapes.heroCard,
                    color = pillars.proContainer,
                    border = BorderStroke(1.dp, pillars.proBorder.copy(alpha = 0.50f)),
                    shadowElevation = 0.dp,
                    modifier = Modifier.fillMaxWidth().testTag("settings.pro")
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            shape = QuietTheme.shapes.iconTile,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = if (dark) 0.45f else 0.72f),
                            border = BorderStroke(1.dp, pillars.proBorder.copy(alpha = 0.35f)),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Image(
                                    painter = painterResource(R.drawable.ic_pro_crown_glyph),
                                    contentDescription = null,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    stringResource(if (proEntitlement.isPro) R.string.pro_active_badge else R.string.pro_title),
                                    style = QuietTheme.typography.sectionTitle.copy(fontWeight = FontWeight.Bold),
                                    color = pillars.proOnContainer,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (proEntitlement.isPro) {
                                    Surface(
                                        shape = QuietTheme.shapes.pill,
                                        color = pillars.proPrimary
                                    ) {
                                        Text(
                                            text = stringResource(R.string.pro_active_pill),
                                            style = QuietTheme.typography.badge.copy(fontWeight = FontWeight.Bold),
                                            color = pillars.proOnPrimary,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            Text(
                                stringResource(if (proEntitlement.isPro) R.string.pro_tools_included_title else R.string.pro_upgrade_subtitle),
                                style = QuietTheme.typography.metadata,
                                color = pillars.proOnContainer.copy(alpha = 0.85f)
                            )
                        }
                        Icon(
                            Icons.AutoMirrored.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = pillars.proOnContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            item("general-heading", contentType = "heading") { PreferenceHeading(stringResource(R.string.settings_section_general)) }
            item("general-group", contentType = "group") {
                PreferenceGroup {
                    if (proEntitlement.isPro) {
                        PreferenceToggleRow(
                            title = stringResource(R.string.pref_pro_gold_theme),
                            checked = settings.proGoldThemeEnabled,
                            onCheckedChange = viewModel::setProGoldThemeEnabled,
                            modifier = Modifier.testTag("settings.proGold"),
                            icon = Icons.Rounded.AutoAwesome,
                            iconStyle = settingsIconStyleFor("text-size", dark),
                            grouped = true
                        )
                    } else {
                        PreferenceRow(
                            title = stringResource(R.string.pref_pro_gold_theme),
                            summary = stringResource(R.string.pro_badge_short),
                            icon = Icons.Rounded.AutoAwesome,
                            onClick = openProSheet,
                            modifier = Modifier.testTag("settings.proGold"),
                            iconStyle = settingsIconStyleFor("text-size", dark),
                            grouped = true
                        )
                    }
                    PreferenceGroupDivider()
                    PreferenceRow(
                        stringResource(R.string.pref_theme),
                        themeLabel(settings.themeMode),
                        Icons.Rounded.DarkMode,
                        { panel = "theme" },
                        Modifier.testTag("settings.theme"),
                        iconStyle = settingsIconStyleFor("theme", dark),
                        grouped = true
                    )
                    PreferenceGroupDivider()
                    PreferenceRow(
                        stringResource(R.string.pref_app_color),
                        if (settings.dynamicColorEnabled) stringResource(R.string.pref_dynamic_color) else colorSystemLabel(settings.colorSystem, settings.language),
                        Icons.Rounded.Palette,
                        { panel = "color" },
                        Modifier.testTag("settings.color"),
                        iconStyle = settingsIconStyleFor("app-color", dark),
                        grouped = true
                    )
                    PreferenceGroupDivider()
                    PreferenceRow(
                        stringResource(R.string.pref_language),
                        languageLabel(settings.language),
                        Icons.Rounded.Language,
                        { panel = "language" },
                        Modifier.testTag("settings.language"),
                        iconStyle = settingsIconStyleFor("language", dark),
                        grouped = true
                    )
                    PreferenceGroupDivider()
                    PreferenceRow(
                        stringResource(R.string.pref_notifications),
                        stringResource(if (notificationsOn) R.string.pref_enabled else R.string.pref_disabled),
                        Icons.Rounded.Notifications,
                        onRequestNotifications,
                        Modifier.testTag("settings.notifications"),
                        iconStyle = settingsIconStyleFor("notifications", dark),
                        grouped = true
                    )
                }
            }
            item("experience-heading", contentType = "heading") { PreferenceHeading(stringResource(R.string.pref_experience_section)) }
            item("experience-group", contentType = "group") {
                PreferenceGroup {
                    PreferenceToggleRow(
                        title = stringResource(R.string.pref_haptics_title),
                        checked = settings.hapticFeedbackOnCommit,
                        onCheckedChange = viewModel::setHapticFeedback,
                        modifier = Modifier.testTag("settings.haptics"),
                        icon = Icons.Rounded.Bolt,
                        iconStyle = settingsIconStyleFor("haptics", dark),
                        grouped = true
                    )
                    PreferenceGroupDivider()
                    PreferenceToggleRow(
                        title = stringResource(R.string.pref_sounds_title),
                        checked = settings.soundsEnabled,
                        onCheckedChange = viewModel::setSoundsEnabled,
                        modifier = Modifier.testTag("settings.sounds"),
                        icon = Icons.Rounded.Audiotrack,
                        iconStyle = settingsIconStyleFor("sounds", dark),
                        grouped = true
                    )
                    PreferenceGroupDivider()
                    PreferenceToggleRow(
                        title = stringResource(R.string.pref_reduce_motion_title),
                        checked = settings.respectReducedMotion,
                        onCheckedChange = viewModel::setRespectReducedMotion,
                        modifier = Modifier.testTag("settings.reduceMotion"),
                        icon = Icons.Rounded.Pause,
                        iconStyle = settingsIconStyleFor("default", dark),
                        grouped = true
                    )
                }
            }
            item("storage-heading", contentType = "heading") { PreferenceHeading(stringResource(R.string.account_storage)) }
            item("storage-group", contentType = "group") {
                PreferenceGroup {
                    PreferenceRow(
                        stringResource(R.string.modern_storage_usage),
                        formatBytes(totalStorageBytes),
                        Icons.Rounded.Storage,
                        { viewModel.refreshStorage(); onOpenStorage?.invoke() ?: run { panel = "storage" } },
                        Modifier.testTag("settings.storage"),
                        iconStyle = settingsIconStyleFor("storage", dark),
                        grouped = true
                    )
                    PreferenceGroupDivider()
                    PreferenceRow(
                        stringResource(R.string.modern_clear_cache),
                        formatBytes(storage.temporary),
                        Icons.Rounded.CleaningServices,
                        { panel = "cache" },
                        Modifier.testTag("settings.cache"),
                        enabled = !busy,
                        iconStyle = settingsIconStyleFor("cache", dark),
                        grouped = true
                    )
                }
            }
            item("about-spacer", contentType = "spacer") { Spacer(Modifier.height(10.dp)) }
            item("about", contentType = "row") {
                PreferenceRow(
                    stringResource(R.string.modern_about),
                    stringResource(R.string.settings_about_summary),
                    Icons.Rounded.Info,
                    { panel = "about" },
                    Modifier.testTag("settings.about"),
                    iconStyle = settingsIconStyleFor("about", dark)
                )
            }
        }
    }
    when (panel) {
        "color" -> AppearanceColorPicker(
            current = settings.colorSystem,
            onDismiss = { panel = null },
            onSelect = {
                viewModel.setProGoldThemeEnabled(false)
                viewModel.setColorSystem(it)
                panel = null
            },
            language = settings.language,
            dynamicColorEnabled = settings.dynamicColorEnabled,
            onToggleDynamicColor = { enabled ->
                if (enabled) viewModel.setProGoldThemeEnabled(false)
                viewModel.setDynamicColorEnabled(enabled)
            }
        )
        "theme" -> {
            val currentIdx = SIMPLE_THEMES.indexOf(settings.themeMode).coerceAtLeast(0)
            ChoiceDialog(
                stringResource(R.string.pref_theme),
                SIMPLE_THEMES.map { themeLabel(it) },
                currentIdx,
                { viewModel.setThemeMode(SIMPLE_THEMES[it]); panel = null },
                { panel = null }
            )
        }
        "language" -> ChoiceDialog(stringResource(R.string.pref_language), AppLanguage.entries.map { languageLabel(it) },
            settings.language.ordinal, { viewModel.setLanguage(AppLanguage.entries[it]); panel = null }, { panel = null })
        "storage" -> {
            val visibleOutputs = remember(outputs, settings.outputFolderIds, settings.lockedFolderIds, settings.fileFolders) {
                val byId = settings.fileFolders.associateBy { it.id }
                outputs.filterNot { com.jumlo.app.ui.files.isOutputLockedByVault(it.id, settings, byId) }
            }
            StorageOverviewDialog(storage, { panel = null },
                onClean = { panel = null; viewModel.cleanTemporary() }, outputFiles = visibleOutputs)
        }
        "about" -> JumloAboutDialog(
            onReplayGuide = { panel = null; onShowGuide() },
            onOpenPrivacy = { panel = "privacy" },
            onDismiss = { panel = null }
        )
        "privacy" -> PrivacyDialog { panel = null }
        "cache" -> AlertDialog(onDismissRequest = { panel = null },
            title = { Text(stringResource(R.string.modern_clear_cache), modifier = Modifier.semantics { heading() }) },
            text = { Text(stringResource(R.string.pref_clear_temporary_body)) },
            confirmButton = { TextButton(enabled = !busy, onClick = { panel = null; viewModel.cleanTemporary() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.pref_clear)) } },
            dismissButton = { TextButton(onClick = { panel = null }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_cancel)) } })
    }
    if (onOpenPro == null) {
        LaunchedEffect(Unit) { viewModel.connectBilling() }
        LaunchedEffect(localProSheetOpen) { if (localProSheetOpen) viewModel.connectBilling() }
        if (localProSheetOpen) {
            com.jumlo.app.ui.pro.JumloProSheet(
                entitlement = proEntitlement,
                trialsRemaining = com.jumlo.app.data.billing.ProFeaturePolicy.remainingFreeTrials(settings.proTrialsUsed),
                onPurchase = { productId -> hostActivity?.let { viewModel.launchProPurchase(it, productId) } },
                onRestore = { viewModel.restoreProPurchases() },
                onRetryConnect = { viewModel.connectBilling() },
                onDismiss = { viewModel.clearBillingStatus(); localProSheetOpen = false }
            )
        }
    }
}


@Composable private fun themeLabel(mode: ThemeMode): String = stringResource(when (mode) {
    ThemeMode.SYSTEM -> R.string.pref_theme_system
    ThemeMode.LIGHT -> R.string.pref_theme_light
    ThemeMode.DARK -> R.string.pref_theme_dark
    ThemeMode.AMOLED -> R.string.pref_theme_amoled
})

/** Color system display labels follow the selected in-app language, not device locale. */
internal fun colorSystemLabel(system: String, language: AppLanguage): String {
    val found = ColorSystems.systemFor(system)
    return if (language.isRtl) found.nameAr else found.nameEn
}

@Composable private fun languageLabel(language: AppLanguage): String = stringResource(when (language) {
    AppLanguage.SYSTEM -> R.string.account_language_system
    AppLanguage.ARABIC -> R.string.account_language_ar
    AppLanguage.ENGLISH -> R.string.account_language_en
})

@Composable private fun ChoiceDialog(title: String, labels: List<String>, selected: Int,
    onSelected: (Int) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title, modifier = Modifier.semantics { heading() }) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
            labels.forEachIndexed { index, label ->
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .selectable(index == selected, role = Role.RadioButton, onClick = { onSelected(index) })
                    .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(index == selected, onClick = null)
                    Text(label, Modifier.padding(start = 12.dp))
                }
            }
        }
    }, confirmButton = {}, dismissButton = { TextButton(onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_cancel)) } })
}
