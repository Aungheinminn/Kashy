package com.aungheinmin.kashy.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.AmountChange
import com.aungheinmin.kashy.data.AmountVersion
import com.aungheinmin.kashy.data.Currency
import com.aungheinmin.kashy.data.Entry
import com.aungheinmin.kashy.data.EntryType
import com.aungheinmin.kashy.data.amountVersions
import com.aungheinmin.kashy.ui.theme.LocalCashColors
import java.time.Instant
import java.time.ZoneId

private sealed interface HistoryItem {
    data class Heading(val text: Int, val first: Boolean) : HistoryItem
    data class Version(val index: Int, val version: AmountVersion, val last: Boolean) : HistoryItem
}

/**
 * Every amount [entry] has had, under Current, Earlier and Original headings on one timeline. Picking an older
 * amount and confirming hands it to [onPick]; nothing is saved here, so the edit form stays in charge of that.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AmountHistorySheet(
    entry: Entry,
    changes: List<AmountChange>,
    currency: Currency,
    formAmount: Long?,
    onDismiss: () -> Unit,
    onPick: (Long) -> Unit,
) {
    val versions = remember(entry, changes) { amountVersions(entry, changes) }
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val rows = remember(versions) {
        val last = versions.lastIndex
        buildList {
            add(HistoryItem.Heading(R.string.history_current, first = true))
            add(HistoryItem.Version(0, versions[0], last = last == 0))
            if (last >= 2) {
                add(HistoryItem.Heading(R.string.history_earlier, first = false))
                for (i in 1 until last) add(HistoryItem.Version(i, versions[i], last = false))
            }
            if (last >= 1) {
                add(HistoryItem.Heading(R.string.history_original, first = false))
                add(HistoryItem.Version(last, versions[last], last = true))
            }
        }
    }
    val dateFormat = rememberFormatter(R.string.pattern_entry_date)
    val zone = ZoneId.systemDefault()
    val colors = MaterialTheme.colorScheme

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.padding(start = 8.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDismiss) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.amount_history), style = MaterialTheme.typography.titleMedium)
                Text(
                    listOf(
                        entry.note.ifBlank { stringResource(if (entry.type == EntryType.IN) R.string.cash_in else R.string.cash_out) },
                        pluralStringResource(R.plurals.amount_edit_count, changes.size, changes.size),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        LazyColumn(
            Modifier.weight(1f, fill = false).padding(horizontal = 20.dp).padding(top = 8.dp),
        ) {
            items(rows, key = { if (it is HistoryItem.Version) "v${it.index}" else "h${(it as HistoryItem.Heading).text}" }) { item ->
                when (item) {
                    is HistoryItem.Heading -> HistoryHeading(stringResource(item.text), lineAbove = !item.first)
                    is HistoryItem.Version -> {
                        val previous = versions.getOrNull(item.index + 1)
                        val isCurrent = item.index == 0
                        val inForm = !isCurrent && item.version.amount == formAmount && item.version.amount != entry.amount
                        val pickable = !isCurrent && !inForm && item.version.amount != entry.amount
                        VersionRow(
                            version = item.version,
                            change = previous?.let { item.version.amount - it.amount } ?: 0L,
                            date = Instant.ofEpochMilli(item.version.setAt).atZone(zone).format(dateFormat),
                            currency = currency,
                            type = entry.type,
                            isCurrent = isCurrent,
                            inForm = inForm,
                            selected = selected == item.index,
                            lineBelow = !item.last,
                            onClick = if (pickable) ({ selected = if (selected == item.index) null else item.index }) else null,
                        )
                    }
                }
            }
        }
        val pick = selected?.let { versions.getOrNull(it)?.amount }
        Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
            if (pick == null) {
                OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.choose_amount))
                }
            } else {
                Button(onClick = { onPick(pick) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(KashyIcons.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.switch_back_to, formatMoney(pick, currency)))
                }
            }
        }
    }
}

private val RAIL = 14.dp
private val RAIL_GAP = 10.dp

@Composable
private fun TimelineLine(modifier: Modifier = Modifier, visible: Boolean = true) {
    Box(
        modifier
            .width(2.dp)
            .background(if (visible) MaterialTheme.colorScheme.outline.copy(alpha = 0.35f) else Color.Transparent),
    )
}

@Composable
private fun HistoryHeading(text: String, lineAbove: Boolean) {
    Row(Modifier.height(IntrinsicSize.Min)) {
        Box(Modifier.width(RAIL).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
            TimelineLine(Modifier.fillMaxHeight(), visible = lineAbove)
        }
        Spacer(Modifier.width(RAIL_GAP))
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp, bottom = 6.dp),
        )
    }
}

@Composable
private fun VersionRow(
    version: AmountVersion,
    change: Long,
    date: String,
    currency: Currency,
    type: EntryType,
    isCurrent: Boolean,
    inForm: Boolean,
    selected: Boolean,
    lineBelow: Boolean,
    onClick: (() -> Unit)?,
) {
    val cash = LocalCashColors.current
    val colors = MaterialTheme.colorScheme
    val tone = if (type == EntryType.IN) cash.cashIn else cash.cashOut
    val toneBg = if (type == EntryType.IN) cash.cashInBg else cash.cashOutBg
    val shape = RoundedCornerShape(14.dp)
    val dotColor = when {
        isCurrent -> tone
        selected -> colors.primary
        else -> null
    }

    Row(Modifier.height(IntrinsicSize.Min)) {
        Column(Modifier.width(RAIL).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(20.dp))
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(dotColor ?: colors.surfaceContainerLow)
                    .then(if (dotColor == null) Modifier.border(BorderStroke(2.dp, colors.outline), CircleShape) else Modifier),
            )
            TimelineLine(Modifier.weight(1f).padding(top = 4.dp), visible = lineBelow)
        }
        Spacer(Modifier.width(RAIL_GAP))
        Row(
            Modifier
                .weight(1f)
                .padding(bottom = 6.dp)
                .clip(shape)
                .background(if (isCurrent) toneBg else colors.surfaceContainer)
                .border(BorderStroke(2.dp, if (selected) colors.primary else Color.Transparent), shape)
                .then(
                    if (onClick != null) Modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
                    else Modifier
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    formatMoney(version.amount, currency),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        isCurrent -> tone
                        selected -> colors.primary
                        else -> colors.onSurface
                    },
                )
                val inFormLabel = stringResource(R.string.history_in_form)
                Text(
                    buildAnnotatedString {
                        if (inForm) {
                            withStyle(SpanStyle(color = colors.primary, fontWeight = FontWeight.SemiBold)) { append(inFormLabel) }
                            append(" · ")
                        }
                        append(date)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (change != 0L) {
                // Up and down differ in lightness as well as hue, so they stay apart for color-blind readers.
                val up = change > 0
                val changeColor = when {
                    cash.isDark && up -> Color(0xFFF2B8A0)
                    cash.isDark -> Color(0xFF9CC9F2)
                    up -> Color(0xFFB4501E)
                    else -> Color(0xFF1F5F99)
                }
                Text(
                    (if (up) "↑ " else "↓ ") + formatNumber(change, currency),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = changeColor,
                )
            }
        }
    }
}
