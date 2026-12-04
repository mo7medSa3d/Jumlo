package com.jumlo.app.ui.pro

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.window.DialogProperties
import com.jumlo.app.R
import com.jumlo.app.data.billing.BillingUiStatus
import com.jumlo.app.data.billing.JumloBillingManager
import com.jumlo.app.data.billing.ProEntitlement
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.rounded.AutoAwesome
import com.jumlo.app.ui.icons.rounded.CheckCircle
import com.jumlo.app.ui.icons.rounded.Close
import com.jumlo.app.ui.icons.rounded.DocumentScanner
import com.jumlo.app.ui.icons.rounded.Lock
import com.jumlo.app.ui.icons.rounded.RadioButtonUnchecked
import com.jumlo.app.ui.icons.rounded.Star
import com.jumlo.app.ui.settings.PrivacyDialog
import com.jumlo.app.ui.theme.QuietTheme
import com.jumlo.app.ui.theme.pressFeedback

/** Flagship Play-Store Pro paywall inheriting Light/Dark palette tokens with Royal Gold prestige & always-clickable X close button. */
@Composable
fun JumloProSheet(
    entitlement: ProEntitlement,
    onPurchase: (String) -> Unit,
    onRestore: () -> Unit,
    onRetryConnect: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var selectedId by rememberSaveable { mutableStateOf(JumloBillingManager.SKU_LIFETIME) }
    var showPrivacy by rememberSaveable { mutableStateOf(false) }
    var showTerms by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars
    val isDark = colors.background.luminance() < 0.5f

    val goldPrimary = pillars.proPrimary
    val goldBorder = pillars.proBorder
    val goldContainer = pillars.proContainer
    val goldOnContainer = pillars.proOnContainer
    val sheetBg = if (isDark) colors.surfaceContainerLow else colors.surfaceContainerLowest
    val topGlow = Brush.verticalGradient(
        listOf(
            goldBorder.copy(alpha = if (isDark) 0.22f else 0.14f),
            Color.Transparent
        )
    )
    val buttonGradient = Brush.horizontalGradient(
        if (isDark) listOf(Color(0xFFFDE68A), Color(0xFFF5B731), Color(0xFFD97706))
        else listOf(Color(0xFFD97706), Color(0xFFB45309))
    )
    val buttonTextColor = if (isDark) Color(0xFF1A1100) else Color.White

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            val isWide = maxWidth >= 560.dp
            Surface(
                shape = QuietTheme.shapes.heroCard,
                color = sheetBg,
                border = BorderStroke(1.25.dp, goldBorder.copy(alpha = if (isDark) 0.45f else 0.35f)),
                shadowElevation = 24.dp,
                modifier = Modifier
                    .widthIn(max = if (isWide) 760.dp else 430.dp)
                    .fillMaxWidth()
                    .testTag("pro.sheet")
            ) {
                Box(Modifier.fillMaxWidth()) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(150.dp)
                            .background(topGlow)
                    )

                    @Composable
                    fun HeroAndBenefits(modifier: Modifier, centered: Boolean) {
                        Column(
                            modifier = modifier,
                            horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = QuietTheme.shapes.iconTile,
                                    color = goldContainer,
                                    border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.45f)),
                                    modifier = Modifier.size(if (centered) 56.dp else 52.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Image(
                                            painter = painterResource(R.drawable.ic_pro_crown_glyph),
                                            contentDescription = null,
                                            modifier = Modifier.size(if (centered) 32.dp else 28.dp)
                                        )
                                    }
                                }
                                if (!centered) {
                                    Column(
                                        Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.pro_hero_headline),
                                            style = QuietTheme.typography.screenTitle.copy(fontWeight = FontWeight.Bold),
                                            color = colors.onSurface,
                                            modifier = Modifier.semantics { heading() }
                                        )
                                        Text(
                                            text = stringResource(R.string.pro_hero_subheadline),
                                            style = QuietTheme.typography.metadata,
                                            color = colors.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            if (centered) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.pro_hero_headline),
                                        style = QuietTheme.typography.screenTitle.copy(fontWeight = FontWeight.Bold),
                                        color = colors.onSurface,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.semantics { heading() }
                                    )
                                    Text(
                                        text = stringResource(R.string.pro_hero_subheadline),
                                        style = QuietTheme.typography.metadata,
                                        color = colors.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 6.dp)
                                    )
                                }
                            }

                            Surface(
                                shape = QuietTheme.shapes.card,
                                color = goldContainer.copy(alpha = if (isDark) 0.55f else 0.45f),
                                border = BorderStroke(1.dp, goldBorder.copy(alpha = 0.25f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(buttonGradient),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Rounded.Star, null, tint = buttonTextColor, modifier = Modifier.size(16.dp))
                                        }
                                        Text(
                                            text = stringResource(R.string.pro_benefit_gold_theme),
                                            style = QuietTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = colors.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    ProBenefitRow(Icons.Rounded.DocumentScanner, stringResource(R.string.pro_benefit_offline), goldContainer, goldOnContainer)
                                    ProBenefitRow(Icons.Rounded.AutoAwesome, stringResource(R.string.pro_benefit_privacy), goldContainer, goldOnContainer)
                                    ProBenefitRow(Icons.Rounded.CheckCircle, stringResource(R.string.pro_benefit_ocr), goldContainer, goldOnContainer)
                                    ProBenefitRow(Icons.Rounded.Lock, stringResource(R.string.pro_benefit_vault), goldContainer, goldOnContainer)
                                }
                            }
                        }
                    }

                    @Composable
                    fun PlansAndActions(modifier: Modifier) {
                        Column(
                            modifier = modifier,
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            if (entitlement.isPro) {
                                Surface(
                                    shape = QuietTheme.shapes.card,
                                    color = goldContainer,
                                    border = BorderStroke(1.5.dp, goldBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        Modifier.padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Image(
                                            painter = painterResource(R.drawable.ic_pro_crown_glyph),
                                            contentDescription = null,
                                            modifier = Modifier.size(32.dp)
                                        )
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                stringResource(R.string.pro_active_badge),
                                                style = QuietTheme.typography.sectionTitle,
                                                color = goldOnContainer
                                            )
                                            Text(
                                                stringResource(R.string.pro_tools_included_title),
                                                style = QuietTheme.typography.metadata,
                                                color = goldOnContainer.copy(alpha = 0.85f)
                                            )
                                        }
                                    }
                                }
                            } else {
                                Column(
                                    Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    PlanCard(
                                        title = stringResource(R.string.pro_lifetime),
                                        subtitle = stringResource(R.string.pro_lifetime_subtitle),
                                        price = entitlement.lifetimePrice ?: "$14.99",
                                        badge = stringResource(R.string.pro_best_value),
                                        selected = selectedId == JumloBillingManager.SKU_LIFETIME,
                                        onClick = { selectedId = JumloBillingManager.SKU_LIFETIME },
                                        modifier = Modifier.fillMaxWidth().testTag("pro.plan.lifetime")
                                    )
                                    PlanCard(
                                        title = stringResource(R.string.pro_annual),
                                        subtitle = stringResource(R.string.pro_annual_subtitle),
                                        price = entitlement.annualPrice ?: "$4.99 / yr",
                                        badge = null,
                                        selected = selectedId == JumloBillingManager.SKU_ANNUAL,
                                        onClick = { selectedId = JumloBillingManager.SKU_ANNUAL },
                                        modifier = Modifier.fillMaxWidth().testTag("pro.plan.annual")
                                    )
                                }

                                Surface(
                                    onClick = { onPurchase(selectedId) },
                                    shape = QuietTheme.shapes.pill,
                                    shadowElevation = 4.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp)
                                        .clip(QuietTheme.shapes.pill)
                                        .pressFeedback()
                                        .testTag("pro.purchase")
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(buttonGradient),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Rounded.Star, null, tint = buttonTextColor, modifier = Modifier.size(19.dp))
                                            Text(
                                                text = stringResource(
                                                    if (selectedId == JumloBillingManager.SKU_LIFETIME) R.string.pro_unlock_lifetime
                                                    else R.string.pro_unlock_annual
                                                ),
                                                style = QuietTheme.typography.button.copy(fontWeight = FontWeight.Bold),
                                                color = buttonTextColor
                                            )
                                        }
                                    }
                                }
                            }

                            BillingStatusBanner(
                                status = entitlement.status,
                                isDark = isDark,
                                onRetry = onRetryConnect
                            )

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                TextButton(
                                    onClick = onRestore,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 44.dp)
                                        .testTag("pro.restore")
                                ) {
                                    Text(
                                        text = stringResource(R.string.pro_restore),
                                        style = QuietTheme.typography.metadataStrong,
                                        color = goldPrimary,
                                        maxLines = 1
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = stringResource(R.string.pro_legal_privacy),
                                        style = QuietTheme.typography.metadata,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .clip(QuietTheme.shapes.pill)
                                            .clickable { showPrivacy = true }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                    Text(
                                        text = "·",
                                        style = QuietTheme.typography.metadata,
                                        color = colors.onSurfaceVariant.copy(alpha = 0.55f)
                                    )
                                    Text(
                                        text = stringResource(R.string.pro_legal_terms),
                                        style = QuietTheme.typography.metadata,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .clip(QuietTheme.shapes.pill)
                                            .clickable { showTerms = true }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (isWide) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(22.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HeroAndBenefits(Modifier.weight(1f), centered = false)
                            PlansAndActions(Modifier.weight(1.05f).padding(top = 24.dp))
                        }
                    } else {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            HeroAndBenefits(Modifier.fillMaxWidth(), centered = true)
                            PlansAndActions(Modifier.fillMaxWidth())
                        }
                    }

                    // Rendered LAST in Box so it always sits on top of scrollable layers with a full 48dp hit target.
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss)
                            .testTag("pro.close"),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = colors.surfaceContainerHigh,
                            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.6f)),
                            modifier = Modifier.size(36.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.Close,
                                    stringResource(R.string.action_close),
                                    tint = colors.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPrivacy) {
        PrivacyDialog(onDismiss = { showPrivacy = false })
    }
    if (showTerms) {
        AlertDialog(
            onDismissRequest = { showTerms = false },
            title = {
                Text(
                    stringResource(R.string.pro_legal_terms),
                    modifier = Modifier.semantics { heading() }
                )
            },
            text = {
                Text(
                    stringResource(R.string.pro_terms_body),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = { showTerms = false }) {
                    Text(stringResource(R.string.account_done))
                }
            }
        )
    }
}

@Composable
private fun BillingStatusBanner(
    status: BillingUiStatus,
    isDark: Boolean,
    onRetry: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars
    val messageRes = when (status) {
        BillingUiStatus.CONNECTING -> R.string.pro_billing_connecting
        BillingUiStatus.PENDING -> R.string.pro_billing_pending
        BillingUiStatus.CANCELED -> R.string.pro_billing_canceled
        BillingUiStatus.UNAVAILABLE -> R.string.msg_billing_unavailable
        BillingUiStatus.RESTORE_NONE -> R.string.pro_restore_none
        BillingUiStatus.RESTORE_OK -> R.string.pro_restore_ok
        else -> null
    } ?: return

    val isWarning = status == BillingUiStatus.UNAVAILABLE || status == BillingUiStatus.RESTORE_NONE
    val bgColor = when {
        status == BillingUiStatus.RESTORE_OK -> pillars.successContainer
        isWarning -> pillars.proContainer.copy(alpha = if (isDark) 0.7f else 0.9f)
        else -> colors.surfaceContainerHigh
    }
    val fgColor = when {
        status == BillingUiStatus.RESTORE_OK -> pillars.successPrimary
        isWarning -> pillars.proOnContainer
        else -> colors.onSurfaceVariant
    }

    Surface(
        shape = QuietTheme.shapes.inputField,
        color = bgColor,
        border = BorderStroke(1.dp, fgColor.copy(alpha = 0.28f)),
        modifier = Modifier.fillMaxWidth().testTag("pro.status.banner")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (status == BillingUiStatus.CONNECTING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = fgColor
                )
            }
            Text(
                text = stringResource(messageRes),
                style = QuietTheme.typography.metadata,
                color = fgColor,
                modifier = Modifier.weight(1f)
            )
            if (status == BillingUiStatus.UNAVAILABLE) {
                TextButton(
                    onClick = onRetry,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.heightIn(min = 32.dp)
                ) {
                    Text(
                        stringResource(R.string.pro_billing_retry),
                        style = QuietTheme.typography.metadataStrong,
                        color = fgColor
                    )
                }
            }
        }
    }
}

@Composable
private fun ProBenefitRow(icon: ImageVector, label: String, container: Color, tint: Color) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(container),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
        }
        Text(
            text = label,
            style = QuietTheme.typography.bodyMedium,
            color = colors.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PlanCard(
    title: String,
    subtitle: String,
    price: String,
    badge: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val colors = MaterialTheme.colorScheme
    val pillars = QuietTheme.pillars
    val selectedBg = pillars.proContainer.copy(alpha = 0.6f)
    val baseBg = pillars.cardSurface
    Surface(
        onClick = onClick,
        shape = QuietTheme.shapes.card,
        color = if (selected) selectedBg else baseBg,
        border = if (selected) BorderStroke(2.dp, pillars.proBorder) else BorderStroke(1.dp, pillars.cardBorder),
        modifier = modifier.pressFeedback()
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) pillars.proPrimary else colors.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.size(21.dp)
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        style = QuietTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (badge != null) {
                        Surface(shape = QuietTheme.shapes.pill, color = pillars.proPrimary) {
                            Text(
                                text = badge,
                                style = QuietTheme.typography.badge.copy(fontWeight = FontWeight.Bold),
                                color = pillars.proOnPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Text(
                    text = subtitle,
                    style = QuietTheme.typography.metadata,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = price,
                style = QuietTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum",
                    textDirection = TextDirection.Ltr
                ),
                color = if (selected) pillars.proOnContainer else colors.onSurface,
                maxLines = 1
            )
        }
    }
}
