package com.jumlo.app.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jumlo.app.R
import com.jumlo.app.core.ToolCatalogue
import com.jumlo.app.data.billing.ProFeaturePolicy
import com.jumlo.app.data.jobs.CapabilityRegistry
import com.jumlo.app.model.*
import com.jumlo.app.ui.AppViewModel
import com.jumlo.app.ui.DataLoadStatus
import com.jumlo.app.ui.components.*
import com.jumlo.app.ui.files.fileDateLabel
import com.jumlo.app.ui.files.isOutputLockedByVault
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.rounded.Close
import com.jumlo.app.ui.icons.rounded.DocumentScanner
import com.jumlo.app.ui.theme.LocalReducedMotion
import com.jumlo.app.ui.theme.QuietTheme
import com.jumlo.app.ui.theme.ToolIconColors
import com.jumlo.app.ui.theme.pressFeedback
import com.jumlo.app.ui.tools.shortToolLabel

private data class HomeQuickActionSpec(
    val labelRes: Int,
    val tag: String,
    val accentId: String,
    val onClick: () -> Unit
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    vm: AppViewModel,
    onTool: (UtilityTool) -> Unit,
    onTools: () -> Unit,
    onJob: (String) -> Unit,
    onOutput: (OutputRecord) -> Unit,
    onDraft: () -> Unit,
    onFiles: () -> Unit,
    onScan: () -> Unit,
    onDownloads: () -> Unit,
    onScanIdCard: () -> Unit = onScan,
    listState: LazyListState = rememberLazyListState(),
    resetToRootEpoch: Int = 0,
    onOpenPro: (() -> Unit)? = null
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val outputs by vm.outputs.collectAsStateWithLifecycle()
    val outputLoad by vm.outputLoad.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val sources by vm.imported.collectAsStateWithLifecycle()
    val form by vm.form.collectAsStateWithLifecycle()
    val proEntitlement by vm.proEntitlement.collectAsStateWithLifecycle()
    val pillars = QuietTheme.pillars
    val colors = MaterialTheme.colorScheme
    val reduceMotion = LocalReducedMotion.current
    var showConvert by rememberSaveable { mutableStateOf(false) }
    var homeSearch by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(resetToRootEpoch) {
        if (resetToRootEpoch > 0) {
            homeSearch = ""
            if (reduceMotion) listState.scrollToItem(0) else listState.animateScrollToItem(0)
        }
    }
    val searchResults = remember(homeSearch) {
        val q = homeSearch.trim()
        if (q.isEmpty()) emptyList()
        else CapabilityRegistry.tools.filter { t ->
            CapabilityRegistry.visible(t.id) && CapabilityRegistry.enabled(t.id) && ToolCatalogue.isSearchable(t.id) &&
                ToolCatalogue.matchesSearch(
                    q,
                    t.titleEn, t.titleAr, t.subtitleEn, t.subtitleAr,
                    shortToolLabel(t, AppLanguage.ENGLISH), shortToolLabel(t, AppLanguage.ARABIC),
                    ToolCatalogue.searchAliases(t.id)
                )
        }.take(8)
    }
    val active = remember(jobs) { jobs.filter { it.isActive() }.take(2) }
    val visibleRecent = remember(outputs, settings.outputFolderIds, settings.lockedFolderIds, settings.fileFolders) {
        val byId = settings.fileFolders.associateBy { it.id }
        outputs.filterNot { out -> isOutputLockedByVault(out.id, settings, byId) }.take(6)
    }
    val sourceNamesById = remember(sources) { sources.associate { it.id to it.displayName } }
    fun open(id: String) {
        val targetId = ToolCatalogue.canonicalId(id)
        CapabilityRegistry.tools.firstOrNull { it.id == targetId }?.let(onTool)
    }
    val actions = remember(onScan, onScanIdCard, onTool, onTools) {
        listOfNotNull(
            HomeQuickActionSpec(R.string.modern_scan, "scan", "scan_doc", onScan),
            HomeQuickActionSpec(R.string.tool_scan_id_card_title, "id_card", "scan_id_card", onScanIdCard),
            HomeQuickActionSpec(R.string.modern_convert, "convert", "convert", { showConvert = true }),
            HomeQuickActionSpec(R.string.modern_compress, "compress", "pdf_compress", { open("pdf_compress") }),
            HomeQuickActionSpec(R.string.modern_pdf_word, "pdf_word", "pdf_to_docx", { open("pdf_to_docx") }),
            HomeQuickActionSpec(R.string.home_quick_ocr, "ocr", "pdf_ocr", { open("pdf_ocr") }),
            HomeQuickActionSpec(R.string.home_quick_sign, "sign_pdf", "pdf_signature", { open("pdf_signature") }),
            HomeQuickActionSpec(R.string.home_explore_tools, "all_tools", "explore_tools", onTools)
        )
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("home.screen")) {
        val isWide = maxWidth >= 680.dp
        val recentColumns = when {
            maxWidth >= 1040.dp -> 4
            maxWidth >= 680.dp -> 3
            else -> 1
        }
        val horizontalPad = when {
            isWide -> 24.dp
            maxWidth < 360.dp -> 12.dp
            else -> 16.dp
        }
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
        val isLargeFont = fontScale >= 1.5f
        val stackFeaturedCards = maxWidth < 340.dp || fontScale >= 1.8f
        val actionColumns = when {
            maxWidth >= 680.dp -> 8
            maxWidth >= 600.dp -> 6
            isLargeFont -> 2
            maxWidth < 350.dp -> 3
            else -> 4
        }
        val actionRows = remember(actions, actionColumns) { actions.chunked(actionColumns) }
        val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = horizontalPad, end = horizontalPad, top = 12.dp + statusTop, bottom = QuietTheme.spacing.listBottomBuffer + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item("hero", contentType = "hero") {
                @Composable
                fun HeroGreetingColumn(colModifier: Modifier) {
                    Row(
                        modifier = colModifier.testTag("home.hero.card"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            JumloWordmark()
                            Text(
                                text = stringResource(R.string.home_hero_title),
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                                color = colors.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() }
                            )
                            Text(
                                text = stringResource(R.string.home_hero_subtitle),
                                style = QuietTheme.typography.metadata,
                                color = colors.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (onOpenPro != null) {
                            Surface(
                                onClick = onOpenPro,
                                shape = CircleShape,
                                color = if (proEntitlement.isPro) pillars.proPrimary else pillars.proContainer,
                                border = BorderStroke(1.dp, pillars.proBorder.copy(alpha = 0.55f)),
                                shadowElevation = 1.dp,
                                modifier = Modifier
                                    .size(48.dp)
                                    .pressFeedback()
                                    .testTag("home.pro")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Image(
                                        painter = painterResource(R.drawable.ic_pro_crown_glyph),
                                        contentDescription = stringResource(R.string.pro_title),
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                @Composable
                fun HeroSearchBar(barModifier: Modifier) {
                    QuietSearchBar(
                        query = homeSearch,
                        placeholder = stringResource(R.string.neon_tools_search),
                        onQueryChange = { homeSearch = it },
                        onClear = { homeSearch = "" },
                        modifier = barModifier.testTag("home.search")
                    )
                }
                @Composable
                fun FeaturedStudioCards(deckModifier: Modifier) {
                    val bgAccent = remember { ToolIconColors.iconColorFor("img_bg_remove") }
                    @Composable
                    fun ScanFeaturedCard(cardModifier: Modifier) {
                        Surface(
                            onClick = onScan,
                            shape = QuietTheme.shapes.heroCard,
                            color = colors.primaryContainer,
                            contentColor = colors.onPrimaryContainer,
                            border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.30f)),
                            shadowElevation = 0.dp,
                            modifier = cardModifier
                                .heightIn(min = 88.dp)
                                .pressFeedback()
                                .testTag("home.featured.scan")
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    Modifier
                                        .size(38.dp)
                                        .clip(QuietTheme.shapes.iconTile)
                                        .background(colors.primary),
                                    contentAlignment = Alignment.Center
                                ) {
                                    ToolIcon("scan_doc", colors.onPrimary, Modifier.size(20.dp))
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        stringResource(R.string.modern_scan),
                                        style = QuietTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        color = colors.onPrimaryContainer,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        stringResource(R.string.home_featured_scan_sub),
                                        style = QuietTheme.typography.metadata,
                                        color = colors.onPrimaryContainer.copy(alpha = 0.85f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    @Composable
                    fun BgFeaturedCard(cardModifier: Modifier) {
                        Surface(
                            onClick = { open("img_bg_remove") },
                            shape = QuietTheme.shapes.heroCard,
                            color = pillars.cardSurface,
                            border = BorderStroke(1.dp, pillars.cardBorder),
                            shadowElevation = 0.dp,
                            modifier = cardModifier
                                .heightIn(min = 88.dp)
                                .pressFeedback()
                                .testTag("home.featured.bg")
                        ) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Surface(
                                        shape = QuietTheme.shapes.iconTile,
                                        color = bgAccent,
                                        shadowElevation = 0.dp,
                                        modifier = Modifier.size(38.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            ToolIcon("img_bg_remove", ToolIconColors.glyphOn(bgAccent), Modifier.size(20.dp))
                                        }
                                    }
                                    if (!proEntitlement.isPro) {
                                        Surface(
                                            shape = CircleShape,
                                            color = pillars.proContainer,
                                            border = BorderStroke(0.75.dp, pillars.proBorder.copy(alpha = 0.45f)),
                                            modifier = Modifier.size(22.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Image(
                                                    painter = painterResource(R.drawable.ic_pro_crown_glyph),
                                                    contentDescription = stringResource(R.string.pro_badge_short),
                                                    modifier = Modifier.size(12.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        stringResource(R.string.workspace_action_remove_bg),
                                        style = QuietTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        color = colors.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        stringResource(R.string.home_featured_bg_sub),
                                        style = QuietTheme.typography.metadata,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    if (stackFeaturedCards) {
                        Column(deckModifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            ScanFeaturedCard(Modifier.fillMaxWidth())
                            BgFeaturedCard(Modifier.fillMaxWidth())
                        }
                    } else {
                        Row(deckModifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ScanFeaturedCard(Modifier.weight(1f).fillMaxHeight())
                            BgFeaturedCard(Modifier.weight(1f).fillMaxHeight())
                        }
                    }
                }
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (isWide) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            HeroGreetingColumn(Modifier.weight(1f))
                            HeroSearchBar(Modifier.weight(1f))
                        }
                        FeaturedStudioCards(Modifier.fillMaxWidth())
                    } else {
                        HeroGreetingColumn(Modifier.fillMaxWidth())
                        HeroSearchBar(Modifier.fillMaxWidth())
                        FeaturedStudioCards(Modifier.fillMaxWidth())
                    }
                    if (homeSearch.isNotBlank()) {
                        if (searchResults.isEmpty()) {
                            QuietStateCard(
                                title = stringResource(R.string.tools_no_matching),
                                subtitle = stringResource(R.string.tools_no_matching_sub),
                                actionLabel = stringResource(R.string.tools_reset_filters),
                                onAction = { homeSearch = "" }
                            )
                        } else {
                            Surface(
                                shape = QuietTheme.shapes.card,
                                color = pillars.cardSurface,
                                border = BorderStroke(1.dp, pillars.cardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    searchResults.forEach { matched ->
                                        val accent = remember(matched.id) { ToolIconColors.iconColorFor(matched.id) }
                                        val glyph = remember(accent) { ToolIconColors.glyphOn(accent) }
                                        val sub = if (settings.language.isRtl) matched.subtitleAr else matched.subtitleEn
                                        Row(
                                            Modifier.fillMaxWidth().clip(QuietTheme.shapes.inputField).pressFeedback().clickable { homeSearch = ""; onTool(matched) }.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Box(
                                                Modifier.size(36.dp).clip(QuietTheme.shapes.thumbnail).background(accent),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                ToolIcon(matched.id, glyph, Modifier.size(18.dp))
                                            }
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                                Text(
                                                    shortToolLabel(matched, settings.language),
                                                    style = QuietTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                                    color = colors.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (sub.isNotBlank()) {
                                                    Text(
                                                        sub,
                                                        style = QuietTheme.typography.metadata,
                                                        color = colors.onSurfaceVariant,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (isWide) {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            actionRows.forEach { row ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    row.forEach { spec ->
                                        HomeQuickAction(
                                            label = stringResource(spec.labelRes),
                                            accentToolId = spec.accentId,
                                            showProBadge = !proEntitlement.isPro && ProFeaturePolicy.isProTool(spec.accentId),
                                            onClick = spec.onClick,
                                            modifier = Modifier.weight(1f).testTag("home.action.${spec.tag}")
                                        )
                                    }
                                    repeat(actionColumns - row.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            actions.forEach { spec ->
                                HomeQuickAction(
                                    label = stringResource(spec.labelRes),
                                    accentToolId = spec.accentId,
                                    showProBadge = !proEntitlement.isPro && ProFeaturePolicy.isProTool(spec.accentId),
                                    onClick = spec.onClick,
                                    modifier = Modifier.width(78.dp).testTag("home.action.${spec.tag}")
                                )
                            }
                        }
                    }
                }
            }
            if (form.sourceIds.isNotEmpty()) item("draft", contentType = "draft") {
                Surface(
                    onClick = onDraft,
                    shape = QuietTheme.shapes.card,
                    color = pillars.cardSurface,
                    border = BorderStroke(1.dp, pillars.cardBorder),
                    shadowElevation = 0.dp
                ) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(42.dp)
                                .clip(QuietTheme.shapes.thumbnail)
                                .background(colors.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(painterResource(R.drawable.ic_prism_document), null, Modifier.size(22.dp), tint = colors.onPrimaryContainer)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(stringResource(R.string.ui_workspace_draft), style = QuietTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                            Text(stringResource(R.string.ui_input_count, form.sourceIds.size), style = QuietTheme.typography.metadata, color = colors.onSurfaceVariant)
                        }
                        Text(stringResource(R.string.ui_resume), color = colors.primary, style = QuietTheme.typography.metadataStrong)
                    }
                }
            }
            if (active.isNotEmpty()) {
                item("active-heading", contentType = "section-heading") {
                    NeonSectionHeader(
                        stringResource(R.string.ui_active_tasks),
                        action = stringResource(R.string.neon_show_all),
                        onAction = onDownloads
                    )
                }
                items(active, key = { "job-${it.request.id}" }, contentType = { "active-job" }) { job ->
                    TransferRow(
                        job, settings.language, { onJob(job.request.id) },
                        { vm.pause(job.request.id) }, { vm.cancel(job.request.id) }, { vm.retry(job) },
                        sourceName = job.request.sourceIds.singleOrNull()?.let { sourceNamesById[it] }
                    )
                }
            }
            item("recent-heading", contentType = "section-heading") {
                NeonSectionHeader(
                    stringResource(R.string.neon_recent),
                    action = stringResource(R.string.neon_show_all),
                    onAction = onFiles
                )
            }
            item("recent-files", contentType = "recent-files") {
                when {
                    outputLoad != DataLoadStatus.READY -> DocumentLoadState(outputLoad, vm::reloadSavedData)
                    visibleRecent.isEmpty() -> FoldCutEmptyState(
                        title = stringResource(R.string.modern_recent_empty),
                        subtitle = stringResource(R.string.modern_recent_empty_body),
                        actionLabel = stringResource(R.string.modern_scan),
                        onAction = onScan
                    )
                    else -> {
                        @Composable
                        fun RecentOutputCard(output: com.jumlo.app.model.OutputRecord, cardModifier: Modifier) {
                                Surface(
                                    onClick = { onOutput(output) },
                                    modifier = cardModifier.pressFeedback(),
                                    shape = QuietTheme.shapes.card,
                                    color = pillars.cardSurface,
                                    border = BorderStroke(1.dp, pillars.cardBorder),
                                    shadowElevation = 0.dp
                                ) {
                                Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    NeonOutputPreview(output, Modifier.fillMaxWidth().height(104.dp))
                                    Text(
                                        output.displayName,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = QuietTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, textDirection = TextDirection.Content)
                                    )
                                    Text(
                                        formatOutputSizeSummary(output),
                                        style = QuietTheme.typography.metadata,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        fileDateLabel(output.createdAtEpochMs),
                                        style = QuietTheme.typography.metadata,
                                        color = colors.onSurfaceVariant.copy(alpha = 0.8f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (isWide) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                visibleRecent.chunked(recentColumns).forEach { rowOutputs ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        rowOutputs.forEach { output ->
                                            RecentOutputCard(output, Modifier.weight(1f).heightIn(min = 196.dp))
                                        }
                                        repeat(recentColumns - rowOutputs.size) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        } else {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(visibleRecent, key = { it.id }, contentType = { "recent-output" }) { output ->
                                    RecentOutputCard(output, Modifier.width(156.dp).heightIn(min = 196.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showConvert) Dialog(onDismissRequest = { showConvert = false }) {
        Surface(
            shape = QuietTheme.shapes.heroCard,
            color = colors.surface,
            border = BorderStroke(1.dp, pillars.cardBorder),
            shadowElevation = 16.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.modern_convert),
                        style = QuietTheme.typography.sectionTitle,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f).semantics { heading() }
                    )
                    IconButton(onClick = { showConvert = false }, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.action_close),
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                val convertOptions = remember {
                    ConvertSheetOptions.mapNotNull { (id, label) ->
                        val canonical = ToolCatalogue.canonicalId(id)
                        if (!CapabilityRegistry.visible(canonical) || !CapabilityRegistry.enabled(canonical) || !ToolCatalogue.isListed(canonical)) null
                        else Triple(canonical, label, CapabilityRegistry.tools.firstOrNull { it.id == canonical })
                    }
                }
                convertOptions.forEach { (id, label, tool) ->
                    val accent = remember(id) { ToolIconColors.iconColorFor(id) }
                    val glyph = remember(accent) { ToolIconColors.glyphOn(accent) }
                    Surface(
                        onClick = { showConvert = false; open(id) },
                        shape = QuietTheme.shapes.inputField,
                        color = pillars.cardSurface,
                        border = BorderStroke(1.dp, pillars.cardBorder),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                Modifier.size(40.dp).clip(QuietTheme.shapes.thumbnail).background(accent),
                                contentAlignment = Alignment.Center
                            ) {
                                ToolIcon(id, glyph, Modifier.size(20.dp))
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        stringResource(label),
                                        style = QuietTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (!proEntitlement.isPro && ProFeaturePolicy.isProTool(id)) {
                                        Surface(
                                            shape = CircleShape,
                                            color = pillars.proContainer,
                                            border = BorderStroke(0.75.dp, pillars.proBorder.copy(alpha = 0.45f)),
                                            modifier = Modifier.size(18.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Image(
                                                    painter = painterResource(R.drawable.ic_pro_crown_glyph),
                                                    contentDescription = stringResource(R.string.pro_badge_short),
                                                    modifier = Modifier.size(11.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                tool?.let {
                                    Text(
                                        if (settings.language.isRtl) it.subtitleAr else it.subtitleEn,
                                        style = QuietTheme.typography.metadata,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                        }
                    }
                }
            }
        }
    }
}

private val ConvertSheetOptions = listOf(
    "pdf_02" to R.string.modern_images_pdf,
    "pdf_to_docx" to R.string.modern_pdf_word,
    "pdf_to_pptx" to R.string.modern_pdf_powerpoint,
    "office_to_pdf" to R.string.modern_office_to_pdf,
    "pdf_07" to R.string.modern_pdf_images,
    "img_01" to R.string.modern_convert_images
)

@Composable
private fun HomeQuickAction(
    label: String,
    accentToolId: String,
    showProBadge: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val colors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars
    val isDark = colors.background.luminance() < 0.5f
    val accent = remember(accentToolId) { ToolIconColors.iconColorFor(accentToolId) }
    val iconForeground = remember(accent) { ToolIconColors.glyphOn(accent) }
    Column(
        modifier = modifier
            .clip(QuietTheme.shapes.innerPanel)
            .pressFeedback()
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(62.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = QuietTheme.shapes.iconTile,
                color = accent,
                border = if (isDark) BorderStroke(0.75.dp, colors.outlineVariant) else null,
                shadowElevation = if (isDark) 0.dp else 2.dp,
                modifier = Modifier.requiredSize(56.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    ToolIcon(accentToolId, iconForeground, Modifier.requiredSize(26.dp))
                }
            }
            if (showProBadge) {
                Surface(
                    shape = CircleShape,
                    color = pillars.proContainer,
                    border = BorderStroke(1.5.dp, colors.background),
                    shadowElevation = if (isDark) 0.dp else 1.dp,
                    modifier = Modifier.align(Alignment.TopEnd).size(21.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Image(
                            painter = painterResource(R.drawable.ic_pro_crown_glyph),
                            contentDescription = stringResource(R.string.pro_badge_short),
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            }
        }
        Text(
            label,
            style = QuietTheme.typography.metadataStrong,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
