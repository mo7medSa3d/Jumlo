package com.jumlo.app.ui.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jumlo.app.R
import com.jumlo.app.core.office.OfficeBlock
import com.jumlo.app.core.office.OfficeCell
import com.jumlo.app.core.office.OfficeParagraph
import com.jumlo.app.data.office.DocumentViewerFormats
import com.jumlo.app.data.office.DocumentViewerKind
import com.jumlo.app.data.office.DocumentViewerLoader
import com.jumlo.app.data.office.LoadedDocument
import com.jumlo.app.data.office.LoadedSheet
import com.jumlo.app.data.office.LoadedSlide
import com.jumlo.app.data.office.OutlineHeading
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.automirrored.rounded.ArrowBack
import com.jumlo.app.ui.icons.automirrored.rounded.ChevronLeft
import com.jumlo.app.ui.icons.automirrored.rounded.ChevronRight
import com.jumlo.app.ui.icons.automirrored.rounded.ViewList
import com.jumlo.app.ui.icons.rounded.BrokenImage
import com.jumlo.app.ui.icons.rounded.Check
import com.jumlo.app.ui.icons.rounded.Close
import com.jumlo.app.ui.icons.rounded.FolderOpen
import com.jumlo.app.ui.icons.rounded.FormatSize
import com.jumlo.app.ui.icons.rounded.Info
import com.jumlo.app.ui.icons.rounded.MoreVert
import com.jumlo.app.ui.icons.rounded.PictureAsPdf
import com.jumlo.app.ui.icons.rounded.PlayArrow
import com.jumlo.app.ui.icons.rounded.Search
import com.jumlo.app.ui.icons.rounded.Share
import com.jumlo.app.ui.icons.rounded.Warning
import com.jumlo.app.ui.theme.JumloMotion
import com.jumlo.app.ui.theme.LocalReducedMotion
import com.jumlo.app.ui.theme.QuietTheme
import com.jumlo.app.ui.theme.pressFeedback
import com.jumlo.app.ui.workspace.DisposeOwnedPreviewBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val WHITESPACE_REGEX = Regex("\\s+")

private fun officeBlockContentType(block: OfficeBlock): String = when (block) {
    is OfficeBlock.ParagraphBlock -> "paragraph"
    is OfficeBlock.TableBlock -> "table"
    is OfficeBlock.ImageBlock -> "image"
    is OfficeBlock.ShapeBlock -> "shape"
    OfficeBlock.PageBreak -> "page-break"
    is OfficeBlock.Section -> "section"
}

private fun slideRgbColor(rgb: Int): Color = Color(
    red = ((rgb ushr 16) and 0xFF) / 255f,
    green = ((rgb ushr 8) and 0xFF) / 255f,
    blue = (rgb and 0xFF) / 255f,
    alpha = 1f
)

private fun isDarkSlideBg(rgb: Int?): Boolean {
    rgb ?: return false
    val r = ((rgb ushr 16) and 0xFF) / 255f
    val g = ((rgb ushr 8) and 0xFF) / 255f
    val b = (rgb and 0xFF) / 255f
    return (0.299f * r + 0.587f * g + 0.114f * b) < 0.45f
}

private enum class ReadingTheme { AUTO, PAPER, SEPIA, DARK }

private data class ReaderPalette(
    val backdrop: Color,
    val pageSurface: Color,
    val text: Color,
    val muted: Color,
    val border: Color,
    val headerTint: Color,
    val zebraTint: Color,
    val highlight: Color,
    val highlightText: Color
)

@Composable
private fun rememberReaderPalette(theme: ReadingTheme): ReaderPalette {
    val scheme: ColorScheme = MaterialTheme.colorScheme
    val cardSurface = QuietTheme.pillars.cardSurface
    val cardBorder = QuietTheme.pillars.cardBorder
    val systemDark = isSystemInDarkTheme()
    return remember(theme, scheme, cardSurface, cardBorder, systemDark) {
        when (theme) {
            ReadingTheme.AUTO -> ReaderPalette(
                backdrop = scheme.background,
                pageSurface = cardSurface,
                text = scheme.onSurface,
                muted = scheme.onSurfaceVariant,
                border = cardBorder,
                headerTint = scheme.primaryContainer.copy(alpha = 0.55f),
                zebraTint = scheme.surfaceContainer.copy(alpha = 0.45f),
                highlight = com.jumlo.app.ui.theme.LightDocumentSurfaceTokens.highlightFill,
                highlightText = com.jumlo.app.ui.theme.LightDocumentSurfaceTokens.highlightInk
            )
            ReadingTheme.PAPER -> with(com.jumlo.app.ui.theme.LightDocumentSurfaceTokens) {
                ReaderPalette(
                    backdrop = canvasBackground,
                    pageSurface = paperSurface,
                    text = paperInk,
                    muted = paperInkMuted,
                    border = paperBorder,
                    headerTint = paperTableHeader,
                    zebraTint = paperTableStripe,
                    highlight = highlightFill,
                    highlightText = highlightInk
                )
            }
            ReadingTheme.SEPIA -> with(com.jumlo.app.ui.theme.LightDocumentSurfaceTokens) {
                ReaderPalette(
                    backdrop = sepiaBackdrop,
                    pageSurface = sepiaPaper,
                    text = sepiaInk,
                    muted = sepiaInkMuted,
                    border = sepiaBorder,
                    headerTint = sepiaHeader,
                    zebraTint = sepiaStripe,
                    highlight = sepiaHighlight,
                    highlightText = sepiaHighlightInk
                )
            }
            ReadingTheme.DARK -> with(com.jumlo.app.ui.theme.LightDocumentSurfaceTokens) {
                ReaderPalette(
                    backdrop = darkReaderBackdrop,
                    pageSurface = darkReaderPaper,
                    text = darkReaderInk,
                    muted = darkReaderInkMuted,
                    border = darkReaderBorder,
                    headerTint = darkReaderHeader,
                    zebraTint = darkReaderStripe,
                    highlight = darkReaderHighlight,
                    highlightText = darkReaderHighlightInk
                )
            }
        }
    }
}

private val SlidePaperPalette = with(com.jumlo.app.ui.theme.LightDocumentSurfaceTokens) {
    ReaderPalette(
        backdrop = canvasBackground,
        pageSurface = paperSurface,
        text = paperInk,
        muted = paperInkMuted,
        border = paperBorder,
        headerTint = paperTableHeader,
        zebraTint = paperTableStripe,
        highlight = highlightFill,
        highlightText = highlightInk
    )
}

@Composable
fun OfficeDocumentViewerScreen(
    uri: String,
    title: String,
    mimeType: String?,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onConvertToPdf: (() -> Unit)? = null,
    onOpenExternal: () -> Unit,
    modifier: Modifier = Modifier,
    onBackInterceptChange: ((Boolean) -> Unit)? = null
) {
    key(uri) {
        OfficeDocumentViewerContent(
            uri = uri,
            title = title,
            mimeType = mimeType,
            onBack = onBack,
            onShare = onShare,
            onConvertToPdf = onConvertToPdf,
            onOpenExternal = onOpenExternal,
            modifier = modifier,
            onBackInterceptChange = onBackInterceptChange
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OfficeDocumentViewerContent(
    uri: String,
    title: String,
    mimeType: String?,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onConvertToPdf: (() -> Unit)?,
    onOpenExternal: () -> Unit,
    modifier: Modifier,
    onBackInterceptChange: ((Boolean) -> Unit)?
) {
    val context = LocalContext.current
    var loaded by remember(uri) { mutableStateOf<LoadedDocument?>(null) }
    var loadFailed by remember(uri) { mutableStateOf(false) }
    var reloadNonce by remember(uri) { mutableIntStateOf(0) }

    var searchOpen by rememberSaveable(uri) { mutableStateOf(false) }
    var searchQuery by rememberSaveable(uri) { mutableStateOf("") }
    var activeMatchIndex by rememberSaveable(uri) { mutableIntStateOf(0) }

    var presenting by rememberSaveable(uri) { mutableStateOf(false) }
    var outlineOpen by rememberSaveable(uri) { mutableStateOf(false) }
    var appearanceOpen by rememberSaveable(uri) { mutableStateOf(false) }
    var fontScale by rememberSaveable(uri) { mutableFloatStateOf(1.0f) }
    var themeName by rememberSaveable(uri) { mutableStateOf(ReadingTheme.AUTO.name) }
    val readingTheme = ReadingTheme.entries.firstOrNull { it.name == themeName } ?: ReadingTheme.AUTO
    val readerPalette = rememberReaderPalette(readingTheme)

    LaunchedEffect(uri, title, mimeType, reloadNonce) {
        loadFailed = false
        loaded = null
        try {
            loaded = DocumentViewerLoader.load(context, uri, title, mimeType)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            loadFailed = true
        }
    }

    LaunchedEffect(searchQuery) {
        activeMatchIndex = 0
    }

    val detectedKind = remember(mimeType, title) { DocumentViewerFormats.detect(mimeType, title) }
    val badgeLabel = when (val doc = loaded) {
        is LoadedDocument.Word -> stringResource(R.string.viewer_office_badge_word)
        is LoadedDocument.Presentation -> stringResource(R.string.viewer_office_badge_presentation)
        is LoadedDocument.Spreadsheet -> stringResource(R.string.viewer_office_badge_spreadsheet)
        is LoadedDocument.PlainText -> stringResource(R.string.viewer_office_badge_text)
        null -> when (detectedKind) {
            DocumentViewerKind.WORD -> stringResource(R.string.viewer_office_badge_word)
            DocumentViewerKind.PRESENTATION -> stringResource(R.string.viewer_office_badge_presentation)
            DocumentViewerKind.SPREADSHEET -> stringResource(R.string.viewer_office_badge_spreadsheet)
            DocumentViewerKind.TEXT -> stringResource(R.string.viewer_office_badge_text)
            else -> stringResource(R.string.viewer_office_badge_text)
        }
    }

    val unsupportedList = when (val doc = loaded) {
        is LoadedDocument.Presentation -> doc.unsupported
        is LoadedDocument.Word -> doc.unsupported
        is LoadedDocument.Spreadsheet -> doc.unsupported
        is LoadedDocument.PlainText, null -> emptyList()
    }

    val doc = loaded
    val officeOwnsBack = (doc is LoadedDocument.Presentation && presenting) || searchOpen
    DisposableEffect(officeOwnsBack) {
        onBackInterceptChange?.invoke(officeOwnsBack)
        onDispose { onBackInterceptChange?.invoke(false) }
    }
    BackHandler(enabled = searchOpen && !(doc is LoadedDocument.Presentation && presenting)) {
        searchOpen = false
        searchQuery = ""
    }
    if (doc is LoadedDocument.Presentation && presenting) {
        BackHandler(enabled = true) { presenting = false }
        FullscreenPresentationStage(
            doc = doc,
            searchQuery = if (searchOpen) searchQuery else "",
            onExit = { presenting = false },
            modifier = modifier
        )
        return
    }

    val showAppearanceAction = doc is LoadedDocument.Word || doc is LoadedDocument.PlainText
    val showOutlineAction = doc is LoadedDocument.Word && doc.headings.isNotEmpty()
    val showPresentAction = doc is LoadedDocument.Presentation && doc.slides.isNotEmpty()
    val appIsDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val effectiveBackdrop = when (doc) {
        is LoadedDocument.Word, is LoadedDocument.PlainText -> readerPalette.backdrop
        is LoadedDocument.Presentation -> if (appIsDark) com.jumlo.app.ui.theme.QuietTheme.documents.darkReaderBackdrop else SlidePaperPalette.backdrop
        else -> MaterialTheme.colorScheme.background
    }

    var searchMatchCount by remember(uri, searchQuery, doc) { mutableIntStateOf(0) }
    var outlineRequestBlockIndex by remember(uri) { mutableStateOf<Int?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(effectiveBackdrop)
    ) {
        ViewerTopBar(
            title = title,
            badge = badgeLabel,
            showSearch = doc != null,
            searchActive = searchOpen,
            showPresent = showPresentAction,
            showOutline = showOutlineAction,
            showAppearance = showAppearanceAction,
            onBack = onBack,
            onToggleSearch = {
                searchOpen = !searchOpen
                if (!searchOpen) searchQuery = ""
            },
            onPresent = { presenting = true },
            onOutline = { outlineOpen = true },
            onAppearance = { appearanceOpen = true },
            onShare = onShare,
            onConvertToPdf = onConvertToPdf,
            onOpenExternal = onOpenExternal
        )

        val reducedMotion = LocalReducedMotion.current
        AnimatedVisibility(visible = searchOpen && doc != null, enter = JumloMotion.topChromeEnter(reducedMotion), exit = JumloMotion.topChromeExit(reducedMotion)) {
            ViewerSearchBar(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                matchIndex = activeMatchIndex,
                matchCount = searchMatchCount,
                onPrev = {
                    if (searchMatchCount > 0) {
                        activeMatchIndex = (activeMatchIndex - 1 + searchMatchCount) % searchMatchCount
                    }
                },
                onNext = {
                    if (searchMatchCount > 0) {
                        activeMatchIndex = (activeMatchIndex + 1) % searchMatchCount
                    }
                },
                onClose = {
                    searchOpen = false
                    searchQuery = ""
                }
            )
        }

        if (unsupportedList.isNotEmpty()) {
            PartialSupportNotice()
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when {
                loadFailed -> ViewerErrorState(
                    onOpenExternal = onOpenExternal,
                    onRetry = { reloadNonce++ }
                )
                doc == null -> ViewerLoadingState()
                doc is LoadedDocument.Presentation -> PresentationViewerBody(
                    doc = doc,
                    searchQuery = if (searchOpen) searchQuery else "",
                    activeMatchIndex = activeMatchIndex,
                    onMatchCountChange = { searchMatchCount = it }
                )
                doc is LoadedDocument.Word -> WordViewerBody(
                    doc = doc,
                    palette = readerPalette,
                    fontScale = fontScale,
                    searchQuery = if (searchOpen) searchQuery else "",
                    activeMatchIndex = activeMatchIndex,
                    jumpToBlockIndex = outlineRequestBlockIndex,
                    onJumpConsumed = { outlineRequestBlockIndex = null },
                    onMatchCountChange = { searchMatchCount = it }
                )
                doc is LoadedDocument.Spreadsheet -> SpreadsheetViewerBody(
                    doc = doc,
                    palette = readerPalette,
                    searchQuery = if (searchOpen) searchQuery else "",
                    activeMatchIndex = activeMatchIndex,
                    onMatchCountChange = { searchMatchCount = it }
                )
                doc is LoadedDocument.PlainText -> PlainTextViewerBody(
                    doc = doc,
                    palette = readerPalette,
                    fontScale = fontScale,
                    searchQuery = if (searchOpen) searchQuery else "",
                    activeMatchIndex = activeMatchIndex,
                    onMatchCountChange = { searchMatchCount = it }
                )
            }
        }
    }

    if (outlineOpen && doc is LoadedDocument.Word && doc.headings.isNotEmpty()) {
        OutlineBottomSheet(
            headings = doc.headings,
            onSelect = { heading ->
                outlineRequestBlockIndex = heading.blockIndex
                outlineOpen = false
            },
            onDismiss = { outlineOpen = false }
        )
    }

    if (appearanceOpen && (doc is LoadedDocument.Word || doc is LoadedDocument.PlainText)) {
        val wordCount = remember(doc) {
            when (doc) {
                is LoadedDocument.Word -> doc.wordCount
                is LoadedDocument.PlainText -> doc.lines.sumOf { line ->
                    line.trim().split(WHITESPACE_REGEX).count { it.isNotEmpty() }
                }
                else -> 0
            }
        }
        AppearanceBottomSheet(
            fontScale = fontScale,
            onFontScaleChange = { fontScale = it },
            selectedTheme = readingTheme,
            onThemeSelect = { themeName = it.name },
            wordCount = wordCount,
            onDismiss = { appearanceOpen = false }
        )
    }
}

@Composable
private fun ViewerTopBar(
    title: String,
    badge: String,
    showSearch: Boolean,
    searchActive: Boolean,
    showPresent: Boolean,
    showOutline: Boolean,
    showAppearance: Boolean,
    onBack: () -> Unit,
    onToggleSearch: () -> Unit,
    onPresent: () -> Unit,
    onOutline: () -> Unit,
    onAppearance: () -> Unit,
    onShare: () -> Unit,
    onConvertToPdf: (() -> Unit)?,
    onOpenExternal: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val barBg = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)

    Surface(
        color = barBg,
        tonalElevation = 0.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.reader_back)
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 4.dp)
                ) {
                    Text(
                        text = title,
                        style = QuietTheme.typography.bodyMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            textDirection = TextDirection.Content
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() }
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Surface(
                        shape = QuietTheme.shapes.pill,
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                    ) {
                        Text(
                            text = badge,
                            style = QuietTheme.typography.badge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }

                if (showPresent) {
                    IconButton(onClick = onPresent) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = stringResource(R.string.viewer_office_present),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (showOutline) {
                    IconButton(onClick = onOutline) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ViewList,
                            contentDescription = stringResource(R.string.viewer_office_outline)
                        )
                    }
                }
                if (showAppearance) {
                    IconButton(onClick = onAppearance) {
                        Icon(
                            imageVector = Icons.Rounded.FormatSize,
                            contentDescription = stringResource(R.string.viewer_office_appearance)
                        )
                    }
                }
                if (showSearch) {
                    IconButton(onClick = onToggleSearch) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.reader_menu_search),
                            tint = if (searchActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.reader_menu)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.reader_menu_share)) },
                            leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onShare()
                            }
                        )
                        if (onConvertToPdf != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.viewer_office_convert_pdf)) },
                                leadingIcon = { Icon(Icons.Rounded.PictureAsPdf, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onConvertToPdf()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.viewer_office_open_external)) },
                            leadingIcon = { Icon(Icons.Rounded.FolderOpen, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onOpenExternal()
                            }
                        )
                    }
                }
            }
            HorizontalDivider(color = QuietTheme.pillars.cardBorder, thickness = 0.75.dp)
        }
    }
}

@Composable
private fun ViewerSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    matchIndex: Int,
    matchCount: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 1.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.viewer_office_search_hint),
                            style = QuietTheme.typography.metadata
                        )
                    },
                    singleLine = true,
                    shape = QuietTheme.shapes.inputField,
                    textStyle = QuietTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content),
                    modifier = Modifier.weight(1f)
                )
                if (query.isNotBlank()) {
                    Text(
                        text = if (matchCount > 0) {
                            stringResource(R.string.viewer_office_search_matches, matchIndex + 1, matchCount)
                        } else {
                            stringResource(R.string.viewer_office_search_none)
                        },
                        style = QuietTheme.typography.metadata,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 2.dp)
                    )
                }
                IconButton(onClick = onPrev, enabled = matchCount > 0) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ChevronLeft,
                        contentDescription = stringResource(R.string.action_previous)
                    )
                }
                IconButton(onClick = onNext, enabled = matchCount > 0) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ChevronRight,
                        contentDescription = stringResource(R.string.action_next)
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.reader_close)
                    )
                }
            }
            HorizontalDivider(color = QuietTheme.pillars.cardBorder, thickness = 0.75.dp)
        }
    }
}

@Composable
private fun PartialSupportNotice() {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = stringResource(R.string.viewer_office_partial_notice),
                style = QuietTheme.typography.metadata,
                color = MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun ViewerLoadingState() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            CircularProgressIndicator(strokeWidth = 3.dp)
            Text(
                text = stringResource(R.string.viewer_office_loading),
                style = QuietTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ViewerErrorState(
    onOpenExternal: () -> Unit,
    onRetry: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(40.dp)
            )
            Text(
                text = stringResource(R.string.viewer_office_error_open),
                style = QuietTheme.typography.sectionTitle,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onOpenExternal,
                shape = QuietTheme.shapes.button
            ) {
                Text(stringResource(R.string.viewer_office_open_external))
            }
            OutlinedButton(
                onClick = onRetry,
                shape = QuietTheme.shapes.button
            ) {
                Text(stringResource(R.string.reader_retry))
            }
        }
    }
}

@Composable
private fun ViewerEmptyState(message: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = message,
            style = QuietTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}


@Composable
private fun PresentationViewerBody(
    doc: LoadedDocument.Presentation,
    searchQuery: String,
    activeMatchIndex: Int,
    onMatchCountChange: (Int) -> Unit
) {
    if (doc.slides.isEmpty()) {
        LaunchedEffect(Unit) { onMatchCountChange(0) }
        ViewerEmptyState(stringResource(R.string.viewer_office_empty_slides))
        return
    }

    val pagerState = rememberPagerState(pageCount = { doc.slides.size })
    val filmstripState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val slideAspect = doc.aspectRatio.coerceIn(0.6f, 2.4f)

    val matchingSlides = remember(doc.slides, searchQuery) {
        if (searchQuery.isBlank()) emptyList()
        else doc.slides.indices.filter { idx -> slideMatchesQuery(doc.slides[idx], searchQuery) }
    }

    LaunchedEffect(matchingSlides) {
        onMatchCountChange(matchingSlides.size)
    }

    LaunchedEffect(matchingSlides, activeMatchIndex) {
        if (matchingSlides.isNotEmpty()) {
            val target = matchingSlides[activeMatchIndex.coerceIn(0, matchingSlides.lastIndex)]
            if (pagerState.currentPage != target) {
                pagerState.animateScrollToPage(target)
            }
        }
    }

    LaunchedEffect(pagerState.currentPage) {
        filmstripState.animateScrollToItem(pagerState.currentPage.coerceAtLeast(0))
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            HorizontalPager(
                state = pagerState,
                pageSpacing = 16.dp,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    KeynoteSlideCard(
                        slide = doc.slides[page],
                        aspectRatio = slideAspect,
                        searchQuery = searchQuery,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = {
                    val prev = (pagerState.currentPage - 1).coerceAtLeast(0)
                    scope.launch { pagerState.animateScrollToPage(prev) }
                },
                enabled = pagerState.currentPage > 0
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ChevronLeft,
                    contentDescription = stringResource(R.string.viewer_office_prev_slide)
                )
            }

            Surface(
                shape = QuietTheme.shapes.pill,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                border = BorderStroke(0.75.dp, QuietTheme.pillars.cardBorder)
            ) {
                Text(
                    text = stringResource(
                        R.string.viewer_office_slide_counter,
                        pagerState.currentPage + 1,
                        doc.slides.size
                    ),
                    style = QuietTheme.typography.metadataStrong,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }

            IconButton(
                onClick = {
                    val next = (pagerState.currentPage + 1).coerceAtMost(doc.slides.lastIndex)
                    scope.launch { pagerState.animateScrollToPage(next) }
                },
                enabled = pagerState.currentPage < doc.slides.lastIndex
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ChevronRight,
                    contentDescription = stringResource(R.string.viewer_office_next_slide)
                )
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            LazyRow(
                state = filmstripState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(doc.slides, key = { index, _ -> "slide-$index" }, contentType = { _, _ -> "slide-thumb" }) { index, slide ->
                    val selected = index == pagerState.currentPage
                    val hasSearchHit = index in matchingSlides
                    val snippet = remember(slide) { slideTitleSnippet(slide) }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = slide.backgroundRgb?.let(::slideRgbColor) ?: SlidePaperPalette.pageSurface,
                        border = BorderStroke(
                            width = if (selected) 2.dp else 1.dp,
                            color = when {
                                selected -> MaterialTheme.colorScheme.primary
                                hasSearchHit -> SlidePaperPalette.highlight
                                else -> QuietTheme.pillars.cardBorder
                            }
                        ),
                        shadowElevation = if (selected) 4.dp else 1.dp,
                        modifier = Modifier
                            .width(114.dp)
                            .height(68.dp)
                            .pressFeedback().clickable { scope.launch { pagerState.animateScrollToPage(index) } }
                    ) {
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val hasPositioned = slide.backgroundRgb != null || slide.blocks.any {
                                it is OfficeBlock.ShapeBlock ||
                                    (it is OfficeBlock.ParagraphBlock && it.bounds != null) ||
                                    (it is OfficeBlock.TableBlock && it.bounds != null) ||
                                    (it is OfficeBlock.ImageBlock && it.bounds != null)
                            }
                            if (hasPositioned) {
                                val thumbW = maxWidth
                                val thumbH = maxHeight
                                val thumbInk = if (isDarkSlideBg(slide.backgroundRgb)) Color.White else SlidePaperPalette.text
                                slide.blocks.forEach { block ->
                                    when (block) {
                                        is OfficeBlock.ShapeBlock -> block.fillRgb?.let { rgb ->
                                            Box(
                                                Modifier
                                                    .offset(x = thumbW * block.bounds.xFrac, y = thumbH * block.bounds.yFrac)
                                                    .size(width = thumbW * block.bounds.widthFrac, height = thumbH * block.bounds.heightFrac)
                                                    .background(slideRgbColor(rgb))
                                            )
                                        }
                                        is OfficeBlock.ImageBlock -> block.bounds?.let { b ->
                                            val thumbBmp = remember(block.bytes) { decodeSafeBitmap(block.bytes, 160) }
                                            if (thumbBmp != null && !thumbBmp.isRecycled) {
                                                Image(
                                                    bitmap = remember(thumbBmp) { thumbBmp.asImageBitmap() },
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier
                                                        .offset(x = thumbW * b.xFrac, y = thumbH * b.yFrac)
                                                        .size(width = thumbW * b.widthFrac, height = thumbH * b.heightFrac)
                                                )
                                            }
                                        }
                                        is OfficeBlock.TableBlock -> block.bounds?.let { b ->
                                            Box(
                                                Modifier
                                                    .offset(x = thumbW * b.xFrac, y = thumbH * b.yFrac)
                                                    .size(width = thumbW * b.widthFrac, height = thumbH * b.heightFrac)
                                                    .border(0.75.dp, thumbInk.copy(alpha = 0.45f))
                                            )
                                        }
                                        is OfficeBlock.ParagraphBlock -> block.bounds?.let { b ->
                                            val color = block.paragraph.runs.firstOrNull()?.colorRgb?.let(::slideRgbColor) ?: thumbInk
                                            Text(
                                                text = block.paragraph.text,
                                                style = QuietTheme.typography.badge.copy(
                                                    fontSize = 6.sp,
                                                    lineHeight = 7.sp,
                                                    textDirection = TextDirection.Content
                                                ),
                                                color = color,
                                                maxLines = 2,
                                                overflow = TextOverflow.Clip,
                                                modifier = Modifier
                                                    .offset(x = thumbW * b.xFrac, y = thumbH * b.yFrac)
                                                    .widthIn(max = (thumbW * b.widthFrac).coerceAtLeast(16.dp))
                                            )
                                        }
                                        OfficeBlock.PageBreak, is OfficeBlock.Section -> Unit
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = QuietTheme.documents.mediaHudPill,
                                    modifier = Modifier.align(Alignment.BottomStart).padding(3.dp)
                                ) {
                                    Text(
                                        text = "${index + 1}",
                                        style = QuietTheme.typography.badge,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                    )
                                }
                            } else {
                                Column(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(7.dp),
                                    verticalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "${index + 1}",
                                            style = QuietTheme.typography.badge,
                                            color = if (selected) MaterialTheme.colorScheme.primary else SlidePaperPalette.muted
                                        )
                                        if (hasSearchHit) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary)
                                            )
                                        }
                                    }
                                    Text(
                                        text = snippet,
                                        style = QuietTheme.typography.badge.copy(
                                            fontWeight = FontWeight.Medium,
                                            textDirection = TextDirection.Content
                                        ),
                                        color = SlidePaperPalette.text,
                                        maxLines = 2,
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

@Composable
private fun FullscreenPresentationStage(
    doc: LoadedDocument.Presentation,
    searchQuery: String,
    onExit: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pagerState = rememberPagerState(pageCount = { doc.slides.size.coerceAtLeast(1) })
    val scope = rememberCoroutineScope()
    val slideAspect = doc.aspectRatio.coerceIn(0.6f, 2.4f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(com.jumlo.app.ui.theme.QuietTheme.documents.mediaScrimBackdrop)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        if (doc.slides.isNotEmpty()) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    KeynoteSlideCard(
                        slide = doc.slides[page],
                        aspectRatio = slideAspect,
                        searchQuery = searchQuery,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Edge tap zones: CenterStart retreats and CenterEnd advances, mirroring automatically in RTL.
            val prevLabel = stringResource(R.string.reader_back)
            val nextLabel = stringResource(R.string.action_next)
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxHeight(0.75f)
                    .fillMaxWidth(0.20f)
                    .semantics { contentDescription = prevLabel }
                    .clickable(enabled = pagerState.currentPage > 0) {
                        val prev = (pagerState.currentPage - 1).coerceAtLeast(0)
                        scope.launch { pagerState.animateScrollToPage(prev) }
                    }
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight(0.75f)
                    .fillMaxWidth(0.20f)
                    .semantics { contentDescription = nextLabel }
                    .clickable(enabled = pagerState.currentPage < doc.slides.lastIndex) {
                        val next = (pagerState.currentPage + 1).coerceAtMost(doc.slides.lastIndex)
                        scope.launch { pagerState.animateScrollToPage(next) }
                    }
            )
        }

        Surface(
            shape = QuietTheme.shapes.pill,
            color = com.jumlo.app.ui.theme.QuietTheme.documents.mediaHudPill,
            border = BorderStroke(0.75.dp, com.jumlo.app.ui.theme.QuietTheme.documents.mediaHudBorder),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 18.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 6.dp)
            ) {
                Text(
                    text = stringResource(
                        R.string.viewer_office_slide_counter,
                        (pagerState.currentPage + 1).coerceAtMost(doc.slides.size.coerceAtLeast(1)),
                        doc.slides.size
                    ),
                    style = QuietTheme.typography.metadataStrong,
                    color = Color.White
                )
                Surface(
                    shape = QuietTheme.shapes.pill,
                    color = com.jumlo.app.ui.theme.QuietTheme.documents.mediaHudBorder,
                    modifier = Modifier.clickable(onClick = onExit)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.viewer_office_exit_present),
                            style = QuietTheme.typography.badge,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KeynoteSlideCard(
    slide: LoadedSlide,
    aspectRatio: Float,
    searchQuery: String,
    modifier: Modifier = Modifier
) {
    val bgColor = slide.backgroundRgb?.let(::slideRgbColor) ?: SlidePaperPalette.pageSurface
    val darkBg = isDarkSlideBg(slide.backgroundRgb)
    val slidePalette = remember(bgColor, darkBg) {
        if (!darkBg) SlidePaperPalette else SlidePaperPalette.copy(
            pageSurface = bgColor,
            text = Color.White,
            muted = Color.White.copy(alpha = 0.72f),
            border = Color.White.copy(alpha = 0.24f),
            headerTint = Color.White.copy(alpha = 0.14f),
            zebraTint = Color.White.copy(alpha = 0.06f)
        )
    }
    val hasPositionedLayout = slide.backgroundRgb != null || slide.blocks.any {
        it is OfficeBlock.ShapeBlock ||
            (it is OfficeBlock.ParagraphBlock && it.bounds != null) ||
            (it is OfficeBlock.TableBlock && it.bounds != null) ||
            (it is OfficeBlock.ImageBlock && it.bounds != null)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        shadowElevation = 8.dp,
        border = BorderStroke(0.75.dp, SlidePaperPalette.border),
        modifier = modifier.aspectRatio(aspectRatio)
    ) {
        if (hasPositionedLayout) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val canvasW = maxWidth
                val canvasH = maxHeight
                val ptScale = (canvasW.value / 720f).coerceIn(0.45f, 1.35f)
                // Shapes first
                slide.blocks.filterIsInstance<OfficeBlock.ShapeBlock>().forEach { shape ->
                    val b = shape.bounds
                    val shapeCorner = if (shape.cornerRadiusFrac > 0f) RoundedCornerShape(8.dp) else RoundedCornerShape(2.dp)
                    Box(
                        modifier = Modifier
                            .offset(x = canvasW * b.xFrac, y = canvasH * b.yFrac)
                            .size(width = canvasW * b.widthFrac, height = canvasH * b.heightFrac)
                            .clip(shapeCorner)
                            .let { m -> shape.fillRgb?.let { m.background(slideRgbColor(it)) } ?: m }
                            .let { m -> shape.strokeRgb?.let { m.border(shape.strokeWidthPt.dp, slideRgbColor(it), shapeCorner) } ?: m }
                    )
                }
                // Positioned & unpositioned images (single render path - never duplicated!)
                slide.blocks.filterIsInstance<OfficeBlock.ImageBlock>().forEach { img ->
                    val b = img.bounds
                    val imgMod = if (b != null) {
                        Modifier
                            .offset(x = canvasW * b.xFrac, y = canvasH * b.yFrac)
                            .size(width = canvasW * b.widthFrac, height = canvasH * b.heightFrac)
                    } else {
                        Modifier.fillMaxSize()
                    }
                    Box(modifier = imgMod) {
                        OfficeImageView(bytes = img.bytes, borderColor = Color.Transparent)
                    }
                }
                // Tables
                slide.blocks.filterIsInstance<OfficeBlock.TableBlock>().forEach { tbl ->
                    val b = tbl.bounds
                    val tblMod = if (b != null) {
                        Modifier
                            .offset(x = canvasW * b.xFrac, y = canvasH * b.yFrac)
                            .width((canvasW * b.widthFrac).coerceAtLeast(120.dp))
                    } else {
                        Modifier.fillMaxWidth().padding(16.dp)
                    }
                    Box(modifier = tblMod) {
                        OfficeTableView(
                            rows = tbl.rows,
                            headerRow = tbl.headerRow,
                            palette = slidePalette,
                            fontScale = ptScale,
                            searchQuery = searchQuery
                        )
                    }
                }
                // Text boxes
                slide.blocks.filterIsInstance<OfficeBlock.ParagraphBlock>().forEach { pb ->
                    val b = pb.bounds
                    val textMod = if (b != null) {
                        Modifier
                            .offset(x = canvasW * b.xFrac, y = canvasH * b.yFrac)
                            .widthIn(min = 24.dp, max = (canvasW * b.widthFrac).coerceAtLeast(48.dp))
                    } else {
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)
                    }
                    Box(modifier = textMod) {
                        OfficeParagraphView(
                            paragraph = pb.paragraph,
                            palette = slidePalette,
                            fontScale = ptScale,
                            searchQuery = searchQuery
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                slide.blocks.forEach { block ->
                    OfficeBlockView(
                        block = block,
                        palette = slidePalette,
                        fontScale = 0.92f,
                        searchQuery = searchQuery,
                        pageBreakNumber = null
                    )
                }
            }
        }
    }
}


@Composable
private fun WordViewerBody(
    doc: LoadedDocument.Word,
    palette: ReaderPalette,
    fontScale: Float,
    searchQuery: String,
    activeMatchIndex: Int,
    jumpToBlockIndex: Int?,
    onJumpConsumed: () -> Unit,
    onMatchCountChange: (Int) -> Unit
) {
    if (doc.blocks.isEmpty()) {
        LaunchedEffect(Unit) { onMatchCountChange(0) }
        ViewerEmptyState(stringResource(R.string.viewer_office_empty_doc))
        return
    }

    val listState = rememberLazyListState()

    val pageNumbers = remember(doc.blocks) {
        var page = 1
        buildMap {
            doc.blocks.forEachIndexed { index, block ->
                if (block is OfficeBlock.PageBreak) {
                    page += 1
                    put(index, page)
                }
            }
        }
    }

    val matchingBlocks = remember(doc.blocks, searchQuery) {
        if (searchQuery.isBlank()) emptyList()
        else doc.blocks.indices.filter { idx -> blockMatchesQuery(doc.blocks[idx], searchQuery) }
    }

    LaunchedEffect(matchingBlocks) {
        onMatchCountChange(matchingBlocks.size)
    }

    LaunchedEffect(matchingBlocks, activeMatchIndex) {
        if (matchingBlocks.isNotEmpty()) {
            val target = matchingBlocks[activeMatchIndex.coerceIn(0, matchingBlocks.lastIndex)]
            listState.animateScrollToItem(target)
        }
    }

    LaunchedEffect(jumpToBlockIndex) {
        if (jumpToBlockIndex != null) {
            listState.animateScrollToItem(jumpToBlockIndex.coerceIn(0, doc.blocks.lastIndex))
            onJumpConsumed()
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        itemsIndexed(doc.blocks, key = { index, _ -> "word-block-$index" }, contentType = { _, block -> officeBlockContentType(block) }) { index, block ->
            val isFirst = index == 0
            val isLast = index == doc.blocks.lastIndex
            val cardShape = RoundedCornerShape(
                topStart = if (isFirst) 18.dp else 0.dp,
                topEnd = if (isFirst) 18.dp else 0.dp,
                bottomStart = if (isLast) 18.dp else 0.dp,
                bottomEnd = if (isLast) 18.dp else 0.dp
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .background(palette.pageSurface)
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        top = if (isFirst) 22.dp else 6.dp,
                        bottom = if (isLast) 26.dp else 6.dp
                    )
            ) {
                OfficeBlockView(
                    block = block,
                    palette = palette,
                    fontScale = fontScale,
                    searchQuery = searchQuery,
                    pageBreakNumber = pageNumbers[index]
                )
            }
        }
    }
}


@Composable
private fun SpreadsheetViewerBody(
    doc: LoadedDocument.Spreadsheet,
    palette: ReaderPalette,
    searchQuery: String,
    activeMatchIndex: Int,
    onMatchCountChange: (Int) -> Unit
) {
    if (doc.sheets.isEmpty()) {
        LaunchedEffect(Unit) { onMatchCountChange(0) }
        ViewerEmptyState(stringResource(R.string.viewer_office_empty_doc))
        return
    }

    var selectedSheetIndex by rememberSaveable(doc.displayName) { mutableIntStateOf(0) }
    val safeIndex = selectedSheetIndex.coerceIn(0, doc.sheets.lastIndex)
    val activeSheet: LoadedSheet = doc.sheets[safeIndex]
    val listState = rememberLazyListState()

    val matchingBlocks = remember(activeSheet.blocks, searchQuery) {
        if (searchQuery.isBlank()) emptyList()
        else activeSheet.blocks.indices.filter { idx -> blockMatchesQuery(activeSheet.blocks[idx], searchQuery) }
    }

    LaunchedEffect(matchingBlocks) {
        onMatchCountChange(matchingBlocks.size)
    }

    LaunchedEffect(matchingBlocks, activeMatchIndex) {
        if (matchingBlocks.isNotEmpty()) {
            val target = matchingBlocks[activeMatchIndex.coerceIn(0, matchingBlocks.lastIndex)]
            listState.animateScrollToItem(target)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        if (doc.sheets.size > 1) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(doc.sheets, key = { index, _ -> "sheet-tab-$index" }, contentType = { _, _ -> "sheet-tab" }) { index, sheet ->
                    val selected = index == safeIndex
                    Surface(
                        shape = QuietTheme.shapes.pill,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else QuietTheme.pillars.cardBorder
                        ),
                        modifier = Modifier.pressFeedback().clickable { selectedSheetIndex = index }
                    ) {
                        Text(
                            text = sheet.title,
                            style = QuietTheme.typography.metadataStrong.copy(textDirection = TextDirection.Content),
                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        if (activeSheet.blocks.isEmpty()) {
            ViewerEmptyState(stringResource(R.string.viewer_office_empty_doc))
        } else {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(activeSheet.blocks, key = { index, _ -> "sheet-$safeIndex-block-$index" }, contentType = { _, block -> officeBlockContentType(block) }) { _, block ->
                    OfficeBlockView(
                        block = block,
                        palette = palette,
                        fontScale = 0.95f,
                        searchQuery = searchQuery,
                        pageBreakNumber = null
                    )
                }
            }
        }
    }
}


@Composable
private fun PlainTextViewerBody(
    doc: LoadedDocument.PlainText,
    palette: ReaderPalette,
    fontScale: Float,
    searchQuery: String,
    activeMatchIndex: Int,
    onMatchCountChange: (Int) -> Unit
) {
    val csvRows = doc.csvRows
    if (csvRows != null) {
        if (csvRows.isEmpty()) {
            LaunchedEffect(Unit) { onMatchCountChange(0) }
            ViewerEmptyState(stringResource(R.string.viewer_office_empty_doc))
            return
        }
        val tableRows = remember(csvRows) {
            csvRows.mapIndexed { rowIndex, cols ->
                cols.map { cell -> OfficeCell(text = cell, bold = rowIndex == 0) }
            }
        }
        val matchingIndices = remember(csvRows, searchQuery) {
            if (searchQuery.isBlank()) emptyList()
            else csvRows.mapIndexedNotNull { index, row ->
                if (row.any { it.contains(searchQuery, ignoreCase = true) }) index else null
            }
        }
        LaunchedEffect(matchingIndices) { onMatchCountChange(matchingIndices.size) }
        val csvListState = rememberLazyListState()
        LaunchedEffect(matchingIndices, activeMatchIndex) {
            val target = matchingIndices.getOrNull(activeMatchIndex)
            if (target != null && target in csvRows.indices) {
                csvListState.animateScrollToItem(target)
            }
        }
        val hScroll = rememberScrollState()
        val cellStyle = TextStyle(
            fontFamily = MaterialTheme.typography.bodyMedium.fontFamily,
            fontSize = (13.5f * fontScale).sp,
            lineHeight = (19f * fontScale).sp,
            color = palette.text,
            textDirection = TextDirection.Content
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(hScroll)
                .navigationBarsPadding()
        ) {
            LazyColumn(
                state = csvListState,
                contentPadding = PaddingValues(14.dp),
                modifier = Modifier.fillMaxHeight()
            ) {
                itemsIndexed(tableRows, key = { idx, _ -> idx }) { rowIndex, row ->
                    val isHeader = rowIndex == 0
                    val rowBg = when {
                        isHeader -> palette.headerTint
                        rowIndex % 2 == 1 -> palette.zebraTint
                        else -> palette.pageSurface
                    }
                    Row(modifier = Modifier.background(rowBg)) {
                    row.forEach { cell ->
                        val minColWidth = (112 * cell.colSpan.coerceIn(1, 4)).dp
                        Box(
                            modifier = Modifier
                                .widthIn(min = minColWidth, max = 280.dp)
                                .border(0.5.dp, palette.border)
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = highlightQuery(cell.text, searchQuery, palette),
                                style = if (isHeader || cell.bold) {
                                    cellStyle.copy(fontWeight = FontWeight.SemiBold)
                                } else {
                                    cellStyle
                                }
                            )
                        }
                    }
                }
            }
        }
        }
        return
    }

    if (doc.lines.isEmpty()) {
        LaunchedEffect(Unit) { onMatchCountChange(0) }
        ViewerEmptyState(stringResource(R.string.viewer_office_empty_doc))
        return
    }

    val listState = rememberLazyListState()
    val matchingLines = remember(doc.lines, searchQuery) {
        if (searchQuery.isBlank()) emptyList()
        else doc.lines.indices.filter { doc.lines[it].contains(searchQuery, ignoreCase = true) }
    }

    LaunchedEffect(matchingLines) {
        onMatchCountChange(matchingLines.size)
    }

    LaunchedEffect(matchingLines, activeMatchIndex) {
        if (matchingLines.isNotEmpty()) {
            val target = matchingLines[activeMatchIndex.coerceIn(0, matchingLines.lastIndex)]
            listState.animateScrollToItem(target)
        }
    }

    val isCodeLike = doc.extension.equals("json", ignoreCase = true) ||
        doc.extension.equals("log", ignoreCase = true)
    val textStyle = TextStyle(
        fontFamily = if (isCodeLike) FontFamily.Monospace else MaterialTheme.typography.bodyLarge.fontFamily,
        fontSize = ((if (isCodeLike) 13.5f else 15.5f) * fontScale).sp,
        lineHeight = ((if (isCodeLike) 20f else 24f) * fontScale).sp,
        color = palette.text,
        textDirection = TextDirection.Content
    )

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp),
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        itemsIndexed(doc.lines, key = { index, _ -> "line-$index" }, contentType = { _, _ -> "text-line" }) { index, line ->
            val isFirst = index == 0
            val isLast = index == doc.lines.lastIndex
            val shape = RoundedCornerShape(
                topStart = if (isFirst) 18.dp else 0.dp,
                topEnd = if (isFirst) 18.dp else 0.dp,
                bottomStart = if (isLast) 18.dp else 0.dp,
                bottomEnd = if (isLast) 18.dp else 0.dp
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(palette.pageSurface)
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        top = if (isFirst) 20.dp else 2.dp,
                        bottom = if (isLast) 24.dp else 2.dp
                    )
            ) {
                Text(
                    text = highlightQuery(line, searchQuery, palette),
                    style = textStyle
                )
            }
        }
    }
}


@Composable
private fun OfficeBlockView(
    block: OfficeBlock,
    palette: ReaderPalette,
    fontScale: Float,
    searchQuery: String,
    pageBreakNumber: Int?
) {
    when (block) {
        is OfficeBlock.ParagraphBlock -> OfficeParagraphView(
            paragraph = block.paragraph,
            palette = palette,
            fontScale = fontScale,
            searchQuery = searchQuery
        )
        is OfficeBlock.TableBlock -> OfficeTableView(
            rows = block.rows,
            headerRow = block.headerRow,
            palette = palette,
            fontScale = fontScale,
            searchQuery = searchQuery
        )
        is OfficeBlock.ImageBlock -> OfficeImageView(
            bytes = block.bytes,
            borderColor = palette.border
        )
        is OfficeBlock.ShapeBlock -> Unit
        OfficeBlock.PageBreak -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp)
            ) {
                HorizontalDivider(modifier = Modifier.weight(1f), color = palette.border)
                if (pageBreakNumber != null) {
                    Text(
                        text = stringResource(R.string.viewer_office_page_break, pageBreakNumber),
                        style = QuietTheme.typography.badge,
                        color = palette.muted
                    )
                }
                HorizontalDivider(modifier = Modifier.weight(1f), color = palette.border)
            }
        }
        is OfficeBlock.Section -> {
            Text(
                text = highlightQuery(block.title, searchQuery, palette),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = (18f * fontScale).sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.text,
                    textDirection = TextDirection.Content
                ),
                modifier = Modifier
                    .padding(top = 8.dp, bottom = 4.dp)
                    .semantics { heading() }
            )
        }
    }
}

@Composable
private fun OfficeParagraphView(
    paragraph: OfficeParagraph,
    palette: ReaderPalette,
    fontScale: Float,
    searchQuery: String
) {
    if (paragraph.isBlank) {
        Spacer(modifier = Modifier.height(6.dp))
        return
    }

    val runPt = paragraph.runs.firstOrNull { it.fontSizePt > 0f }?.fontSizePt ?: 0f
    val (baseSp, lineHeightMult, weight, topPad) = when {
        runPt >= 10f -> Quad(runPt.coerceIn(10f, 34f), 1.28f, FontWeight.Normal, 0.dp)
        paragraph.level == 1 -> Quad(26f, 1.28f, FontWeight.Bold, 6.dp)
        paragraph.level == 2 -> Quad(21f, 1.32f, FontWeight.Bold, 10.dp)
        paragraph.level == 3 -> Quad(18f, 1.36f, FontWeight.SemiBold, 8.dp)
        paragraph.level == 4 -> Quad(16f, 1.40f, FontWeight.SemiBold, 6.dp)
        else -> Quad(15.5f, 1.55f, FontWeight.Normal, 0.dp)
    }

    val alignment = when (paragraph.align.lowercase()) {
        "center" -> TextAlign.Center
        "right" -> TextAlign.Right
        "left" -> TextAlign.Left
        "justify" -> TextAlign.Justify
        else -> if (paragraph.rtl) TextAlign.Right else TextAlign.Start
    }

    val style = TextStyle(
        fontFamily = MaterialTheme.typography.bodyLarge.fontFamily,
        fontSize = (baseSp * fontScale).sp,
        lineHeight = (baseSp * lineHeightMult * fontScale).sp,
        fontWeight = weight,
        color = palette.text,
        textAlign = alignment,
        textDirection = TextDirection.Content
    )

    val annotated = remember(paragraph, searchQuery, palette) {
        buildParagraphAnnotatedString(paragraph, searchQuery, palette)
    }

    val headingModifier = if (paragraph.level in 1..4) Modifier.semantics { heading() } else Modifier
    val indentDp = (paragraph.listIndent.coerceIn(0, 6) * 16).dp

    val marker = paragraph.listMarker
    if (marker != null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = indentDp, top = topPad),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = marker.trim(),
                style = style.copy(fontWeight = FontWeight.SemiBold, color = palette.muted)
            )
            Text(
                text = annotated,
                style = style,
                modifier = Modifier.weight(1f).then(headingModifier)
            )
        }
    } else {
        Text(
            text = annotated,
            style = style,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topPad)
                .then(headingModifier)
        )
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
private fun OfficeTableView(
    rows: List<List<OfficeCell>>,
    headerRow: Boolean,
    palette: ReaderPalette,
    fontScale: Float,
    searchQuery: String
) {
    if (rows.isEmpty()) return
    val cellStyle = TextStyle(
        fontFamily = MaterialTheme.typography.bodyMedium.fontFamily,
        fontSize = (13.5f * fontScale).sp,
        lineHeight = (19f * fontScale).sp,
        color = palette.text,
        textDirection = TextDirection.Content
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, palette.border, RoundedCornerShape(10.dp))
    ) {
        Column {
            rows.forEachIndexed { rowIndex, row ->
                val isHeader = headerRow && rowIndex == 0
                val rowBg = when {
                    isHeader -> palette.headerTint
                    rowIndex % 2 == 1 -> palette.zebraTint
                    else -> palette.pageSurface
                }
                Row(
                    modifier = Modifier.background(rowBg)
                ) {
                    row.forEach { cell ->
                        val minColWidth = (112 * cell.colSpan.coerceIn(1, 4)).dp
                        Box(
                            modifier = Modifier
                                .widthIn(min = minColWidth, max = 280.dp)
                                .border(0.5.dp, palette.border)
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = highlightQuery(cell.text, searchQuery, palette),
                                style = if (isHeader || cell.bold) {
                                    cellStyle.copy(fontWeight = FontWeight.SemiBold)
                                } else {
                                    cellStyle
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OfficeImageView(
    bytes: ByteArray,
    borderColor: Color
) {
    var bitmap by remember(bytes) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(bytes) { mutableStateOf(false) }
    DisposeOwnedPreviewBitmap(bitmap)

    LaunchedEffect(bytes) {
        failed = false
        bitmap = withContext(Dispatchers.Default) {
            decodeSafeBitmap(bytes, maxEdgePx = 1400)
        }
        if (bitmap == null) failed = true
    }

    val decoded = bitmap
    if (decoded != null && !decoded.isRecycled) {
        val imageBitmap = remember(decoded) { decoded.asImageBitmap() }
        Image(
            bitmap = imageBitmap,
            contentDescription = null,
            contentScale = ContentScale.FillWidth,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .border(0.75.dp, borderColor, RoundedCornerShape(10.dp))
        )
    } else if (failed) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(80.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(0.75.dp, borderColor, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.BrokenImage,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OutlineBottomSheet(
    headings: List<OutlineHeading>,
    onSelect: (OutlineHeading) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = QuietTheme.shapes.modalSheetTop
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text(
                text = stringResource(R.string.viewer_office_outline),
                style = QuietTheme.typography.sectionTitle,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(bottom = 12.dp)
            )
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                itemsIndexed(headings, key = { index, heading -> "heading-${heading.blockIndex}-$index" }, contentType = { _, _ -> "outline-heading" }) { _, heading ->
                    val indent = ((heading.level - 1).coerceIn(0, 3) * 14).dp
                    Surface(
                        shape = QuietTheme.shapes.thumbnail,
                        color = Color.Transparent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(heading) }
                    ) {
                        Text(
                            text = heading.text,
                            style = QuietTheme.typography.bodyMedium.copy(
                                fontWeight = if (heading.level <= 2) FontWeight.SemiBold else FontWeight.Normal,
                                textDirection = TextDirection.Content
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = indent + 8.dp, end = 8.dp, top = 10.dp, bottom = 10.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppearanceBottomSheet(
    fontScale: Float,
    onFontScaleChange: (Float) -> Unit,
    selectedTheme: ReadingTheme,
    onThemeSelect: (ReadingTheme) -> Unit,
    wordCount: Int,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = QuietTheme.shapes.modalSheetTop
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.viewer_office_appearance),
                    style = QuietTheme.typography.sectionTitle,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (wordCount > 0) {
                    Surface(
                        shape = QuietTheme.shapes.pill,
                        color = MaterialTheme.colorScheme.secondaryContainer
                    ) {
                        Text(
                            text = stringResource(R.string.viewer_office_word_count, wordCount),
                            style = QuietTheme.typography.badge,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.viewer_office_font_size),
                        style = QuietTheme.typography.metadataStrong,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${(fontScale * 100).toInt()}%",
                        style = QuietTheme.typography.metadata,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Slider(
                    value = fontScale,
                    onValueChange = onFontScaleChange,
                    valueRange = 0.85f..1.40f
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val options = listOf(
                    Triple(ReadingTheme.AUTO, R.string.viewer_office_theme_auto, MaterialTheme.colorScheme.surfaceContainerHigh),
                    Triple(ReadingTheme.PAPER, R.string.viewer_office_theme_paper, com.jumlo.app.ui.theme.LightDocumentSurfaceTokens.paperSurface),
                    Triple(ReadingTheme.SEPIA, R.string.viewer_office_theme_sepia, com.jumlo.app.ui.theme.LightDocumentSurfaceTokens.sepiaPaper),
                    Triple(ReadingTheme.DARK, R.string.viewer_office_theme_dark, com.jumlo.app.ui.theme.LightDocumentSurfaceTokens.darkReaderPaper)
                )
                options.forEach { (theme, labelRes, swatch) ->
                    val selected = theme == selectedTheme
                    Surface(
                        shape = QuietTheme.shapes.thumbnail,
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.primary else QuietTheme.pillars.cardBorder
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onThemeSelect(theme) }
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(swatch)
                                    .border(1.dp, QuietTheme.pillars.cardBorder, CircleShape)
                            ) {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = if (theme == ReadingTheme.DARK) Color.White else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                            Text(
                                text = stringResource(labelRes),
                                style = QuietTheme.typography.badge,
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}


private fun buildParagraphAnnotatedString(
    paragraph: OfficeParagraph,
    searchQuery: String,
    palette: ReaderPalette
): AnnotatedString {
    val needle = searchQuery.trim()
    return buildAnnotatedString {
        paragraph.runs.forEach { run ->
            val runStyle = SpanStyle(
                fontWeight = if (run.bold) FontWeight.Bold else null,
                fontStyle = if (run.italic) FontStyle.Italic else null,
                color = run.colorRgb?.let(::slideRgbColor) ?: Color.Unspecified
            )
            withStyle(runStyle) {
                appendHighlighted(run.text, needle, palette)
            }
        }
    }
}

private fun highlightQuery(
    text: String,
    searchQuery: String,
    palette: ReaderPalette
): AnnotatedString {
    val needle = searchQuery.trim()
    if (needle.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        appendHighlighted(text, needle, palette)
    }
}

private fun AnnotatedString.Builder.appendHighlighted(
    text: String,
    needle: String,
    palette: ReaderPalette
) {
    if (needle.isEmpty() || text.isEmpty()) {
        append(text)
        return
    }
    var cursor = 0
    while (cursor < text.length) {
        val hit = text.indexOf(needle, startIndex = cursor, ignoreCase = true)
        if (hit < 0) {
            append(text.substring(cursor))
            break
        }
        if (hit > cursor) append(text.substring(cursor, hit))
        withStyle(SpanStyle(background = palette.highlight, color = palette.highlightText)) {
            append(text.substring(hit, hit + needle.length))
        }
        cursor = hit + needle.length
    }
}

private fun slideMatchesQuery(slide: LoadedSlide, query: String): Boolean {
    if (query.isBlank()) return false
    if (slide.title?.contains(query, ignoreCase = true) == true) return true
    return slide.blocks.any { blockMatchesQuery(it, query) }
}

private fun blockMatchesQuery(block: OfficeBlock, query: String): Boolean {
    if (query.isBlank()) return false
    return when (block) {
        is OfficeBlock.ParagraphBlock -> block.paragraph.text.contains(query, ignoreCase = true)
        is OfficeBlock.TableBlock -> block.rows.any { row ->
            row.any { cell -> cell.text.contains(query, ignoreCase = true) }
        }
        is OfficeBlock.Section -> block.title.contains(query, ignoreCase = true)
        is OfficeBlock.ImageBlock, is OfficeBlock.ShapeBlock, OfficeBlock.PageBreak -> false
    }
}

private fun slideTitleSnippet(slide: LoadedSlide): String {
    val explicit = slide.title?.trim().orEmpty()
    if (explicit.isNotEmpty()) return explicit
    val firstParagraph = slide.blocks
        .filterIsInstance<OfficeBlock.ParagraphBlock>()
        .firstOrNull { !it.paragraph.isBlank }
        ?.paragraph
        ?.text
        ?.trim()
        .orEmpty()
    return firstParagraph.ifEmpty { "#${slide.index + 1}" }
}

private fun decodeSafeBitmap(bytes: ByteArray, maxEdgePx: Int): Bitmap? {
    if (bytes.isEmpty()) return null
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val rawMax = maxOf(bounds.outWidth, bounds.outHeight)
        if (rawMax <= 0) return null
        var sample = 1
        while (rawMax / sample > maxEdgePx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: Exception) {
        null
    }
}
