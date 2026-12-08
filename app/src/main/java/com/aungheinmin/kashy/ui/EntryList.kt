package com.aungheinmin.kashy.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.Currency
import com.aungheinmin.kashy.data.Entry
import com.aungheinmin.kashy.data.EntryType
import com.aungheinmin.kashy.ui.theme.LocalCashColors
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

private const val SHOW_MONTH_TOTAL = false

@Composable
internal fun MonthHeader(month: YearMonth, net: Long, currency: Currency) {
    val cash = LocalCashColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            month.format(rememberFormatter(R.string.pattern_month_long)),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        if (SHOW_MONTH_TOTAL) {
            AmountText(
                full = formatSigned(net, currency),
                short = formatShortSigned(net, currency),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (net >= 0) cash.cashIn else cash.cashOut,
            )
        }
    }
}

private const val SHOW_DAY_TOTAL = false

internal const val SHOW_ENTRY_DETAILS = false

@Composable
internal fun DayGroup(
    day: LocalDate,
    entries: List<Entry>,
    currency: Currency,
    selecting: Boolean,
    selectedIds: Set<Long>,
    onClick: (Entry) -> Unit,
    onLongClick: (Entry) -> Unit,
) {
    val cash = LocalCashColors.current
    val net = entries.sumOf { if (it.type == EntryType.IN) it.amount else -it.amount }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .cardSurface(RoundedCornerShape(16.dp)),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
            Text("${day.dayOfMonth}", fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 26.sp)
            Spacer(Modifier.width(8.dp))
            Text(
                YearMonth.from(day).format(rememberFormatter(R.string.pattern_month_long)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (SHOW_DAY_TOTAL) {
                Spacer(Modifier.weight(1f))
                AmountText(
                    full = formatSigned(net, currency),
                    short = formatShortSigned(net, currency),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (net >= 0) cash.cashIn else cash.cashOut,
                )
            }
        }
        entries.forEach { entry ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            EntryRow(
                entry = entry,
                currency = currency,
                selecting = selecting,
                selected = entry.id in selectedIds,
                onClick = { onClick(entry) },
                onLongClick = { onLongClick(entry) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    entry: Entry,
    currency: Currency,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val cash = LocalCashColors.current
    val isIn = entry.type == EntryType.IN
    val time = Instant.ofEpochMilli(entry.timestamp).atZone(ZoneId.systemDefault()).format(rememberFormatter(R.string.pattern_time))
    val typeLabel = stringResource(if (isIn) R.string.cash_in else R.string.cash_out)
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.padding(end = 10.dp))
        }
        EntryIcon(entry.type)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                entry.note.ifBlank { typeLabel },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                time,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            formatEntry(entry.amount, entry.type, currency),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (isIn) cash.cashIn else cash.cashOut,
        )
    }
}
