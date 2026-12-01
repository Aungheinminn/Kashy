package com.aungheinmin.kashy.ui

import androidx.compose.ui.res.stringResource
import com.aungheinmin.kashy.R
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.TextStyle as ComposeTextStyle
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import java.time.Month
import java.time.YearMonth
import java.time.format.TextStyle

@Composable
fun MonthPickerDialog(
    selected: Period,
    latest: YearMonth,
    onSelect: (Period) -> Unit,
    onDismiss: () -> Unit,
) {
    val selectedMonth = (selected as? Period.Month)?.month
    var year by remember {
        mutableIntStateOf(
            when (selected) {
                Period.All -> latest.year
                is Period.Year -> selected.year
                is Period.Month -> selected.month.year
            }
        )
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.width(296.dp)) {
            Column(Modifier.padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { year-- }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.previous_year))
                    }
                    PeriodChip(
                        text = "$year",
                        selected = selected == Period.Year(year),
                        style = MaterialTheme.typography.titleMedium,
                        fill = false,
                        onClick = { onSelect(Period.Year(year)) },
                    )
                    IconButton(onClick = { year++ }, enabled = year < latest.year) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.next_year))
                    }
                    Spacer(Modifier.weight(1f))
                    PeriodChip(
                        text = stringResource(R.string.all_time),
                        selected = selected == Period.All,
                        style = MaterialTheme.typography.labelLarge,
                        fill = true,
                        onClick = { onSelect(Period.All) },
                    )
                }
                Month.entries.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { month ->
                            val ym = YearMonth.of(year, month)
                            val current = ym == selectedMonth
                            val enabled = ym <= latest
                            Box(
                                Modifier
                                    .weight(1f)
                                    .background(if (current) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(10.dp))
                                    .clickable(enabled = enabled) { onSelect(Period.Month(ym)) }
                                    .alpha(if (enabled) 1f else 0.35f)
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    month.getDisplayName(TextStyle.SHORT, LocalConfiguration.current.locales[0]),
                                    color = if (current) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A pill that is solid primary when [selected]; otherwise a light fill when [fill] is set, or just text. */
@Composable
private fun PeriodChip(text: String, selected: Boolean, style: ComposeTextStyle, fill: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .padding(horizontal = 2.dp)
            .heightIn(min = 32.dp)
            .clip(CircleShape)
            .background(
                when {
                    selected -> colors.primary
                    fill -> colors.onSurface.copy(alpha = 0.09f)
                    else -> Color.Transparent
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = style,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) colors.onPrimary else colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
