package com.jumlo.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jumlo.app.R
import com.jumlo.app.ui.theme.QuietTheme

/**
 * The Jumlo Modern Paper Atelier wordmark: follows the active app language
 * ("Jumlo" in EN, "جملو" in AR) paired with the signature 45-degree Fold-Cut
 * corner emblem in primary + vermilion stamp accent.
 */
@Composable
fun JumloWordmark(modifier: Modifier = Modifier) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val primary = MaterialTheme.colorScheme.primary
    val stamp = MaterialTheme.colorScheme.tertiary
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Canvas(modifier = Modifier.size(20.dp)) {
            val w = size.width
            val h = size.height
            val cut = w * 0.36f
            val sheet = Path().apply {
                moveTo(0f, 0f)
                lineTo(w - cut, 0f)
                lineTo(w, cut)
                lineTo(w, h)
                lineTo(0f, h)
                close()
            }
            drawPath(sheet, color = primary)
            val fold = Path().apply {
                moveTo(w - cut, 0f)
                lineTo(w - cut, cut)
                lineTo(w, cut)
                close()
            }
            drawPath(fold, color = stamp)
        }
        Text(
            stringResource(R.string.app_name),
            style = QuietTheme.typography.sectionTitle.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 21.sp,
                letterSpacing = if (isRtl) 0.sp else (-0.5).sp
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
    }
}
