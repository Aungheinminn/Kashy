package com.aungheinmin.kashy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aungheinmin.kashy.R
import java.time.YearMonth

/** The same kind of period [step] months or years away, or null for [Period.All]. */
internal fun Period.shifted(step: Int): Period? = when (this) {
    Period.All -> null
    is Period.Year -> Period.Year(year + step)
    is Period.Month -> Period.Month(month.plusMonths(step.toLong()))
}

@Composable
internal fun PeriodToolbar(
    period: Period,
    onStep: (Int) -> Unit,
    onOpenMonths: () -> Unit,
    onShowAll: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val all = period == Period.All
    val content = if (all) colors.onSurface else colors.onPrimary
    val year = period is Period.Year
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            if (all) Modifier.cardSurface(shape) else Modifier.clip(shape).background(colors.primary),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!all) {
                IconButton(onClick = { onStep(-1) }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = stringResource(if (year) R.string.previous_year else R.string.previous_month),
                        tint = content,
                    )
                }
            }
            Row(
                Modifier
                    .clickable(onClick = onOpenMonths)
                    .widthIn(min = if (year) 64.dp else 92.dp)
                    // Without the arrows the label sits against the pill's edge, which crowds longer Burmese text.
                    .padding(vertical = 8.dp, horizontal = if (all) 14.dp else 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(KashyIcons.CalendarMonth, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    when (period) {
                        Period.All -> stringResource(R.string.all_time)
                        is Period.Year -> period.year.toString()
                        is Period.Month -> period.month.format(rememberFormatter(R.string.pattern_month_short))
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = content,
                )
            }
            if (!all) {
                val canGoForward = when (period) {
                    is Period.Year -> period.year < YearMonth.now().year
                    is Period.Month -> period.month < YearMonth.now()
                    Period.All -> false
                }
                IconButton(
                    onClick = { onStep(1) },
                    enabled = canGoForward,
                    colors = IconButtonDefaults.iconButtonColors(contentColor = content, disabledContentColor = content.copy(alpha = 0.38f)),
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = stringResource(if (year) R.string.next_year else R.string.next_month),
                    )
                }
                IconButton(onClick = onShowAll, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.show_all_months), tint = content, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}
