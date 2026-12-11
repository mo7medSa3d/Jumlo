package com.jumlo.app.ui.tools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.rounded.Star
import com.jumlo.app.ui.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jumlo.app.R
import com.jumlo.app.core.ToolCatalogue
import com.jumlo.app.data.billing.ProFeaturePolicy
import com.jumlo.app.data.jobs.CapabilityRegistry
import com.jumlo.app.model.AppLanguage
import com.jumlo.app.model.UtilityTool
import com.jumlo.app.ui.AppViewModel
import com.jumlo.app.ui.home.HomeActionPolicy
import com.jumlo.app.ui.components.*
import com.jumlo.app.ui.theme.LocalReducedMotion
import com.jumlo.app.ui.theme.QuietTheme
import com.jumlo.app.ui.theme.ToolIconColors
import com.jumlo.app.ui.theme.pressFeedback
import com.jumlo.app.ui.util.AppHaptics
import com.jumlo.app.ui.util.rememberAppHaptics

/** Every available tool has one tile; the catalogue is grouped into sections and
 *  the persisted usage ranking orders the tiles within each section. */
@Composable
fun ToolsScreen(
    vm: AppViewModel,
    onTool: (UtilityTool) -> Unit,
    gridState: LazyGridState = rememberLazyGridState(),
    resetToRootEpoch: Int = 0
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val proEntitlement by vm.proEntitlement.collectAsStateWithLifecycle()
    var search by rememberSaveable { mutableStateOf("") }
    val eligible = remember { CapabilityRegistry.tools.filter {
        CapabilityRegistry.visible(it.id) && CapabilityRegistry.enabled(it.id) && ToolCatalogue.isListed(it.id)
    } }
    ToolsCatalogue(
        tools = eligible,
        language = settings.language,
        rankedToolIds = settings.rankedToolIds,
        pinnedToolIds = settings.quickActionIds,
        recentToolIds = settings.recentToolIds,
        search = search,
        onSearch = { search = it },
        onTool = onTool,
        onPin = { tool -> vm.setQuickActionIds(HomeActionPolicy.togglePin(settings.quickActionIds, tool.id)) },
        gridState = gridState,
        resetToRootEpoch = resetToRootEpoch,
        isProActive = proEntitlement.isPro
    )
}

internal const val MAX_RECENT_TOOLS = 8

/** One catalogue group: a header and the ordered tool IDs it contains. */
private data class ToolSection(val key: String, val titleEn: String, val titleAr: String, val ids: Set<String>) {
    private val orderMap: Map<String, Int> = ids.withIndex().associate { it.value to it.index }
    operator fun contains(id: String): Boolean = id in orderMap
    fun orderOf(id: String): Int = orderMap[id] ?: Int.MAX_VALUE
}

/**
 * Play-Store task-first grouping using canonical section keys:
 * Scan & Convert leads, followed by PDF Studio, Image Studio, and Files & Download.
 */
private val toolSections = listOf(
    ToolSection("scan", "Scan & Convert", "المسح والتحويل", setOf("scan_doc", "scan_id_card", "pdf_ocr", "pdf_to_docx", "pdf_to_pptx", "office_to_pdf", "pdf_02", "pdf_07", "pdf_long_image")),
    ToolSection("edit", "PDF Studio", "تعديل وحماية PDF", setOf("pdf_compress", "pdf_03", "pdf_05", "pdf_04", "pdf_06", "pdf_signature", "pdf_protect", "pdf_crop", "pdf_stamp", "pdf_privacy_redact", "pdf_nup", "pdf_01")),
    ToolSection("optimize", "Image Studio", "استوديو الصور", setOf("img_bg_remove", "img_04", "img_02", "img_01", "img_watermark", "img_join")),
    ToolSection("files", "Files & Download", "الملفات والتنزيل", setOf("dl_media", "file_07", "file_08", "file_batch_rename"))
)

private fun sectionTitle(section: ToolSection, language: AppLanguage): String =
    if (language.isRtl) section.titleAr else section.titleEn

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        color = MaterialTheme.colorScheme.onSurface,
        style = QuietTheme.typography.sectionTitle.copy(fontWeight = FontWeight.SemiBold),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 16.dp, bottom = 2.dp)
            .semantics { heading() }
    )
}

/** Stateless UI boundary lets interaction tests exercise the real catalogue without a database. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ToolsCatalogue(
    tools: List<UtilityTool>,
    language: AppLanguage,
    rankedToolIds: List<String>,
    pinnedToolIds: List<String>,
    recentToolIds: List<String>,
    search: String,
    onSearch: (String) -> Unit,
    onTool: (UtilityTool) -> Unit,
    onPin: (UtilityTool) -> Unit = {},
    gridState: LazyGridState = rememberLazyGridState(),
    resetToRootEpoch: Int = 0,
    isProActive: Boolean = false
) {
    val byId = remember(tools) { tools.associateBy { it.id } }
    val canonicalRanked = remember(rankedToolIds) { rankedToolIds.map(ToolCatalogue::canonicalId).distinct() }
    val canonicalPinned = remember(pinnedToolIds) { pinnedToolIds.map(ToolCatalogue::canonicalId).distinct() }
    val canonicalRecent = remember(recentToolIds) { recentToolIds.map(ToolCatalogue::canonicalId).distinct() }
    val filtered = remember(tools, canonicalRanked, search) {
        val ranks = canonicalRanked.withIndex().associate { it.value to it.index }
        val query = search.trim()
        tools.withIndex().filter { (_, tool) ->
            if (query.isEmpty()) {
                ToolCatalogue.isListed(tool.id)
            } else {
                ToolCatalogue.isSearchable(tool.id) &&
                    ToolCatalogue.matchesSearch(
                        query,
                        tool.id, tool.titleEn, tool.titleAr, tool.subtitleEn, tool.subtitleAr,
                        shortToolLabel(tool, AppLanguage.ENGLISH),
                        shortToolLabel(tool, AppLanguage.ARABIC),
                        ToolCatalogue.searchAliases(tool.id)
                    )
            }
        }.sortedWith(compareBy<IndexedValue<UtilityTool>> { ranks[it.value.id] ?: Int.MAX_VALUE }
            .thenBy { it.index }).map { it.value }
    }
    val pinned = remember(tools, canonicalPinned) {
        canonicalPinned.mapNotNull { byId[it] }.filter { CapabilityRegistry.enabled(it.id) && ToolCatalogue.isListed(it.id) }
    }
    val recent = remember(tools, canonicalRecent, pinned) {
        val pinnedIds = pinned.map { it.id }.toSet()
        canonicalRecent.mapNotNull { byId[it] }.filter { it.id !in pinnedIds && ToolCatalogue.isListed(it.id) }.take(MAX_RECENT_TOOLS)
    }
    val featuredIds = remember(pinned, recent) { (pinned.map { it.id } + recent.map { it.id }).toSet() }
    var selectedSectionKey by rememberSaveable { mutableStateOf<String?>(null) }
    var actionSheetTool by remember { mutableStateOf<UtilityTool?>(null) }
    val pinnedSet = remember(canonicalPinned) { canonicalPinned.toSet() }
    val haptics = rememberAppHaptics()
    val colors = MaterialTheme.colorScheme
    val availableSections = remember(filtered) {
        toolSections.filter { section -> filtered.any { it.id in section } }
    }
    val effectiveSectionKey = remember(selectedSectionKey, availableSections) {
        if (selectedSectionKey == "pro") "pro"
        else selectedSectionKey?.takeIf { key -> availableSections.any { it.key == key } }
    }
    val (sectionedTools, ungroupedTools) = remember(filtered, featuredIds, effectiveSectionKey, canonicalRanked) {
        // Persisted usage ranking wins inside a section; catalogue order only
        // breaks ties between equally ranked tools.
        val ranks = canonicalRanked.withIndex().associate { it.value to it.index }
        fun byRankThenSectionOrder(section: ToolSection): Comparator<UtilityTool> =
            compareBy<UtilityTool> { ranks[it.id] ?: Int.MAX_VALUE }.thenBy { section.orderOf(it.id) }
        if (effectiveSectionKey == "pro") {
            val proTools = filtered.filter { ProFeaturePolicy.isProTool(it.id) }
            val sections = toolSections.mapNotNull { section ->
                val matching = proTools.filter { it.id in section }.sortedWith(byRankThenSectionOrder(section))
                if (matching.isEmpty()) null else section to matching
            }
            val ungrouped = proTools.filter { tool -> toolSections.none { section -> tool.id in section } }
            sections to ungrouped
        } else {
            val remaining = if (effectiveSectionKey == null) filtered.filter { it.id !in featuredIds } else filtered
            val sections = toolSections.mapNotNull { section ->
                if (effectiveSectionKey != null && section.key != effectiveSectionKey) return@mapNotNull null
                val matching = remaining.filter { it.id in section }.sortedWith(byRankThenSectionOrder(section))
                if (matching.isEmpty()) null else section to matching
            }
            val ungrouped = if (effectiveSectionKey == null) {
                remaining.filter { tool -> toolSections.none { section -> tool.id in section } }
            } else emptyList()
            sections to ungrouped
        }
    }
    val largeText = LocalDensity.current.fontScale >= 1.6f
    val reduceMotion = LocalReducedMotion.current
    LaunchedEffect(resetToRootEpoch) {
        if (resetToRootEpoch > 0) {
            onSearch("")
            selectedSectionKey = null
            if (reduceMotion) gridState.scrollToItem(0) else gridState.animateScrollToItem(0)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("tools.screen")) {
        val isWideLandscape = maxWidth >= 680.dp
        val columns = when {
            maxWidth >= 1200.dp -> if (largeText) 5 else 7
            maxWidth >= 960.dp -> if (largeText) 4 else 6
            maxWidth >= 680.dp -> if (largeText) 4 else 5
            maxWidth >= 600.dp -> if (largeText) 3 else 4
            maxWidth < 400.dp -> if (largeText) 2 else 3
            largeText -> 3
            else -> 4
        }
        val gridHorizontalPad = when {
            isWideLandscape -> 24.dp
            maxWidth < 360.dp -> 12.dp
            else -> 16.dp
        }
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize().testTag("tools.grid"),
            contentPadding = PaddingValues(
                start = gridHorizontalPad,
                end = gridHorizontalPad,
                top = 12.dp + WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                bottom = QuietTheme.spacing.listBottomBuffer + 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            ),
            horizontalArrangement = Arrangement.spacedBy(if (isWideLandscape) 10.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (isWideLandscape) 14.dp else 12.dp)
        ) {

            item("tools-header", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.ux_tools_page_title),
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = colors.onSurface,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = stringResource(R.string.ux_tools_page_subtitle),
                        style = QuietTheme.typography.metadata,
                        color = colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            item("tools-search", span = { GridItemSpan(maxLineSpan) }, contentType = "search") {
                QuietSearchBar(
                    query = search,
                    placeholder = stringResource(R.string.neon_tools_search),
                    onQueryChange = onSearch,
                    onClear = { onSearch("") },
                    modifier = Modifier.fillMaxWidth().testTag("tools.search")
                )
            }
            if (search.isBlank() && availableSections.isNotEmpty()) {
                item("category-chips", span = { GridItemSpan(maxLineSpan) }, contentType = "category-chips") {
                    val pillars = QuietTheme.pillars
                    val chipColors = FilterChipDefaults.filterChipColors(
                        containerColor = pillars.cardSurface,
                        labelColor = colors.onSurfaceVariant,
                        selectedContainerColor = colors.primaryContainer,
                        selectedLabelColor = colors.onPrimaryContainer
                    )
                    val activeChipBorder = remember(colors.primary) { BorderStroke(1.dp, colors.primary.copy(alpha = 0.25f)) }
                    val inactiveChipBorder = remember(pillars.cardBorder) { BorderStroke(1.dp, pillars.cardBorder) }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item("cat-all", contentType = "category-chip") {
                            val active = effectiveSectionKey == null
                            FilterChip(
                                selected = active,
                                onClick = { haptics.selectionToggle(); selectedSectionKey = null },
                                shape = QuietTheme.shapes.pill,
                                colors = chipColors,
                                border = if (active) activeChipBorder else inactiveChipBorder,
                                label = { Text(stringResource(R.string.ui_all), style = QuietTheme.typography.metadataStrong) }
                            )
                        }
                        item("cat-pro", contentType = "category-chip") {
                            val active = effectiveSectionKey == "pro"
                            val proChipColors = FilterChipDefaults.filterChipColors(
                                containerColor = pillars.cardSurface,
                                labelColor = pillars.proOnContainer,
                                selectedContainerColor = pillars.proContainer,
                                selectedLabelColor = pillars.proOnContainer
                            )
                            FilterChip(
                                selected = active,
                                onClick = { haptics.selectionToggle(); selectedSectionKey = if (active) null else "pro" },
                                shape = QuietTheme.shapes.pill,
                                colors = proChipColors,
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.Star,
                                        contentDescription = null,
                                        tint = pillars.proPrimary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (active) pillars.proBorder else pillars.proBorder.copy(alpha = 0.3f)
                                ),
                                label = { Text(stringResource(R.string.pro_filter_chip), style = QuietTheme.typography.metadataStrong) }
                            )
                        }
                        rowItems(availableSections, key = { "cat:${it.key}" }, contentType = { "category-chip" }) { section ->
                            val active = effectiveSectionKey == section.key
                            FilterChip(
                                selected = active,
                                onClick = { haptics.selectionToggle(); selectedSectionKey = if (active) null else section.key },
                                shape = QuietTheme.shapes.pill,
                                colors = chipColors,
                                border = if (active) activeChipBorder else inactiveChipBorder,
                                label = { Text(sectionTitle(section, language), style = QuietTheme.typography.metadataStrong) }
                            )
                        }
                    }
                }
            }
            if (search.isNotBlank()) {
                item("search-count", span = { GridItemSpan(maxLineSpan) }, contentType = "search-count") {
                    Text(
                        stringResource(R.string.tools_search_results_count, filtered.size),
                        style = QuietTheme.typography.metadataStrong,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp).semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                if (filtered.isEmpty()) item("empty", span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                    QuietStateCard(stringResource(R.string.tools_no_matching),
                        stringResource(R.string.tools_no_matching_sub),
                        stringResource(R.string.tools_reset_filters), { onSearch(""); selectedSectionKey = null },
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        icon = Icons.Rounded.Search)
                }
                items(filtered, key = { it.id }, contentType = { "tool" }) { tool ->
                    ToolTile(tool, language, { onTool(tool) }, Modifier, haptics, onPin = { actionSheetTool = tool }, isPinned = tool.id in pinnedSet, showProBadge = !isProActive && ProFeaturePolicy.isProTool(tool.id))
                }
            } else {
                val activeSection = effectiveSectionKey
                if (activeSection == null && pinned.isNotEmpty()) {
                    item("pinned", span = { GridItemSpan(maxLineSpan) }, contentType = "section-header") {
                        SectionHeader(stringResource(R.string.tools_section_pinned))
                    }
                    items(pinned, key = { "pinned:" + it.id }, contentType = { "tool" }) { tool ->
                        ToolTile(tool, language, { onTool(tool) }, Modifier, haptics, onPin = { actionSheetTool = tool }, isPinned = true, showPinnedBadge = false, showProBadge = !isProActive && ProFeaturePolicy.isProTool(tool.id))
                    }
                }
                if (activeSection == null && recent.isNotEmpty()) {
                    item("recent", span = { GridItemSpan(maxLineSpan) }, contentType = "section-header") {
                        SectionHeader(stringResource(R.string.tools_section_recent))
                    }
                    items(recent, key = { "recent:" + it.id }, contentType = { "tool" }) { tool ->
                        ToolTile(tool, language, { onTool(tool) }, Modifier, haptics, onPin = { actionSheetTool = tool }, isPinned = tool.id in pinnedSet, showProBadge = !isProActive && ProFeaturePolicy.isProTool(tool.id))
                    }
                }
                for ((section, sectionTools) in sectionedTools) {
                    item("section:" + section.key, span = { GridItemSpan(maxLineSpan) }, contentType = "section-header") {
                        SectionHeader(sectionTitle(section, language))
                    }
                    items(sectionTools, key = { it.id }, contentType = { "tool" }) { tool ->
                        ToolTile(tool, language, { onTool(tool) }, Modifier, haptics, onPin = { actionSheetTool = tool }, isPinned = tool.id in pinnedSet, showProBadge = !isProActive && ProFeaturePolicy.isProTool(tool.id))
                    }
                }
                if (ungroupedTools.isNotEmpty()) {
                    item("section:all", span = { GridItemSpan(maxLineSpan) }, contentType = "section-header") {
                        SectionHeader(stringResource(R.string.tools_section_all))
                    }
                    items(ungroupedTools, key = { it.id }, contentType = { "tool" }) { tool ->
                        ToolTile(tool, language, { onTool(tool) }, Modifier, haptics, onPin = { actionSheetTool = tool }, isPinned = tool.id in pinnedSet, showProBadge = !isProActive && ProFeaturePolicy.isProTool(tool.id))
                    }
                }

            }
        }
    }
    actionSheetTool?.let { target ->
        val pinnedNow = target.id in pinnedSet
        Dialog(onDismissRequest = { actionSheetTool = null }) {
            Surface(
                shape = QuietTheme.shapes.heroCard,
                color = colors.surface,
                border = BorderStroke(1.dp, QuietTheme.pillars.cardBorder),
                shadowElevation = 16.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
            Column(
                Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    shortToolLabel(target, language),
                    style = QuietTheme.typography.sectionTitle,
                    color = colors.onSurface,
                    modifier = Modifier.semantics { heading() }
                )
                Button(
                    onClick = {
                        haptics.selectionToggle()
                        onPin(target)
                        actionSheetTool = null
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = QuietTheme.shapes.button
                ) {
                    Icon(Icons.Rounded.Star, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(if (pinnedNow) R.string.tools_unpin_action else R.string.tools_pin_action),
                        style = QuietTheme.typography.button
                    )
                }
                FilledTonalButton(
                    onClick = {
                        haptics.actionClick()
                        actionSheetTool = null
                        onTool(target)
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = QuietTheme.shapes.button
                ) {
                    Text(
                        stringResource(R.string.tools_open_action),
                        style = QuietTheme.typography.metadataStrong
                    )
                }
            }
            }
        }
    }
}

/** Fixed-icon tile: the icon color is the tool's own vivid color (see
 * ToolIconColors), never the theme accent — in a warm system every tile
 * used to read as the same orange. Text stays neutral in every theme. */
@Composable
internal fun ToolTile(
    tool: UtilityTool,
    language: AppLanguage,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    appHaptics: AppHaptics? = null,
    onPin: (() -> Unit)? = null,
    isPinned: Boolean = false,
    showPinnedBadge: Boolean = true,
    showProBadge: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars
    val isDark = colors.background.luminance() < 0.5f
    val accent = remember(tool.id) { ToolIconColors.iconColorFor(tool.id) }
    val iconForeground = remember(accent) { ToolIconColors.glyphOn(accent) }
    val haptics = appHaptics ?: rememberAppHaptics()
    val click: () -> Unit = { haptics.actionClick(); onClick() }
    val pinLabel = stringResource(if (isPinned) R.string.tools_unpin_action else R.string.tools_pin_action)
    val baseModifier = modifier
        .fillMaxWidth()
        .clip(QuietTheme.shapes.innerPanel)
        .pressFeedback()
        .semantics {
            if (isPinned) stateDescription = pinLabel
        }
        .testTag("tool.${tool.id}")
    val interactiveModifier = if (onPin == null) baseModifier.clickable(onClick = click)
        else baseModifier.combinedClickable(onClick = click, onLongClick = { haptics.longPress(); onPin() }, onLongClickLabel = pinLabel)
    Column(
        modifier = interactiveModifier.padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    ToolIcon(
                        tool.id, iconForeground,
                        Modifier.requiredSize(26.dp).toolSharedElement(tool.id).testTag("tool.icon.${tool.id}")
                    )
                }
            }
            if (isPinned && showPinnedBadge && !showProBadge) {
                Surface(
                    shape = CircleShape,
                    color = colors.primaryContainer,
                    border = BorderStroke(1.5.dp, colors.background),
                    shadowElevation = if (isDark) 0.dp else 1.dp,
                    modifier = Modifier.align(Alignment.TopStart).size(19.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = pinLabel,
                            tint = colors.primary,
                            modifier = Modifier.size(10.dp)
                        )
                    }
                }
            }
            if (showProBadge) {
                Surface(
                    shape = CircleShape,
                    color = pillars.proContainer,
                    border = BorderStroke(1.5.dp, colors.background),
                    shadowElevation = if (isDark) 0.dp else 1.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(21.dp)
                        .testTag("tool.pro.${tool.id}")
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
            shortToolLabel(tool, language),
            color = colors.onSurface,
            style = QuietTheme.typography.metadataStrong,
            textAlign = TextAlign.Center,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** Concise task labels; full catalogue titles still support search and workspace headings. */
internal fun shortToolLabel(tool: UtilityTool, language: AppLanguage): String {
    val labels = when (tool.id) {
        "pdf_01" -> "PDF Reader" to "قارئ PDF"
        "pdf_02" -> "Images to PDF" to "صور إلى PDF"
        "pdf_03" -> "Merge PDF" to "دمج PDF"
        "pdf_04" -> "Organize Pages" to "ترتيب الصفحات"
        "pdf_05" -> "Split PDF" to "تقسيم PDF"
        "pdf_06" -> "Extract Pages" to "استخراج صفحات"
        "pdf_07" -> "PDF to Images" to "PDF إلى صور"
        "pdf_long_image" -> "Long Image" to "صورة طويلة"
        "pdf_to_docx" -> "PDF to Word" to "\u200F\u2066PDF\u2069 إلى \u2066Word\u2069"
        "pdf_to_pptx" -> "PDF to Slides" to "\u200F\u2066PDF\u2069 إلى \u2066PowerPoint\u2069"
        "office_to_pdf" -> "Office to PDF" to "أوفيس إلى PDF"
        "pdf_ocr" -> "Extract Text" to "استخراج النص"
        "pdf_compress" -> "Compress PDF" to "ضغط PDF"
        "pdf_protect" -> "Protect PDF" to "حماية PDF"
        "pdf_nup" -> "2/4 per Sheet" to "2/4 في صفحة"
        "pdf_privacy_redact" -> "Redact PDF" to "طمس بيانات"
        "pdf_stamp" -> "PDF Watermark" to "علامة مائية"
        "pdf_signature" -> "Sign PDF" to "توقيع PDF"
        "pdf_crop" -> "Crop PDF" to "قص PDF"
        "scan_doc" -> "Smart Scan" to "مسح ذكي"
        "scan_id_card" -> "ID Card Scan" to "مسح البطاقة"
        "img_01" -> "Convert Images" to "تحويل الصور"
        "img_02" -> "Resize Images" to "تغيير الحجم"
        "img_04" -> "Compress Images" to "ضغط الصور"
        "img_bg_remove" -> "Remove BG" to "إزالة الخلفية"
        "img_watermark" -> "Image Mark" to "علامة للصور"
        "img_join" -> "Photo Collage" to "تجميع الصور"
        "dl_media" -> "Download" to "تنزيل"
        "file_07" -> "Create ZIP" to "إنشاء ZIP"
        "file_08" -> "Extract ZIP" to "فك ZIP"
        "file_batch_rename" -> "Batch Rename" to "إعادة تسمية"
        else -> tool.titleEn to tool.titleAr
    }
    return if (language.isRtl) labels.second else labels.first
}
