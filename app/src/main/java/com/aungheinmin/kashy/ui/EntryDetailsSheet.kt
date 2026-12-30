package com.aungheinmin.kashy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.Currency
import com.aungheinmin.kashy.data.Entry
import com.aungheinmin.kashy.data.EntryType
import com.aungheinmin.kashy.data.WalletSummary
import com.aungheinmin.kashy.ui.theme.LocalCashColors
import java.time.Instant
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntryDetailsSheet(
    entry: Entry,
    wallet: WalletSummary?,
    currency: Currency,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val cash = LocalCashColors.current
    val isIn = entry.type == EntryType.IN
    val tone = if (isIn) cash.cashIn else cash.cashOut
    val colors = MaterialTheme.colorScheme
    val date = Instant.ofEpochMilli(entry.timestamp).atZone(ZoneId.systemDefault())
        .format(rememberFormatter(R.string.pattern_entry_date))

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        // Only this column scrolls, so a long note never pushes Edit and Delete off screen.
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.entry_details), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    stringResource(if (isIn) R.string.cash_in else R.string.cash_out),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = tone,
                    modifier = Modifier
                        .background(if (isIn) cash.cashInBg else cash.cashOutBg, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
            Text(
                formatEntry(entry.amount, entry.type, currency),
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                color = tone,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp),
            )
            Text(
                entry.note.ifBlank { stringResource(R.string.no_note) },
                style = MaterialTheme.typography.bodyLarge,
                fontStyle = if (entry.note.isBlank()) FontStyle.Italic else FontStyle.Normal,
                color = if (entry.note.isBlank()) colors.onSurfaceVariant else colors.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.background, RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            )
            DetailRow(stringResource(R.string.date)) {
                Text(date, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
            }
            HorizontalDivider(color = colors.outlineVariant)
            DetailRow(stringResource(R.string.wallet)) {
                if (wallet != null) {
                    WalletIcon(wallet.emoji, wallet.currency, size = 22.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(wallet.name, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        HorizontalDivider(color = colors.outlineVariant, modifier = Modifier.padding(top = 4.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = onDelete, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.delete), color = colors.error)
            }
            Button(onClick = onEdit, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.edit))
            }
        }
    }
}

@Composable
internal fun DetailRow(label: String, value: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) { value() }
    }
}
