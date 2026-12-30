package com.aungheinmin.kashy.ui

import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.res.stringResource
import com.aungheinmin.kashy.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.HorizontalDivider
import com.aungheinmin.kashy.data.AmountChange
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aungheinmin.kashy.data.Currency
import com.aungheinmin.kashy.data.Entry
import com.aungheinmin.kashy.data.EntryType
import com.aungheinmin.kashy.ui.theme.LocalCashColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EntrySheet(
    initial: Entry?,
    currency: Currency,
    onDismiss: () -> Unit,
    onSave: (type: EntryType, amount: Long, note: String, timestamp: Long) -> Unit,
    onDelete: (() -> Unit)?,
    /** Earlier amounts of [initial], oldest first. */
    changes: List<AmountChange> = emptyList(),
    /** The note [initial] came from; empty when there is none to show. */
    noteTitle: String = "",
) {
    var type by rememberSaveable { mutableStateOf(initial?.type ?: EntryType.OUT) }
    var amountText by rememberSaveable { mutableStateOf(initial?.let { minorToInput(it.amount, currency) } ?: "") }
    var note by rememberSaveable { mutableStateOf(initial?.note ?: "") }
    var timestamp by rememberSaveable { mutableLongStateOf(initial?.timestamp ?: System.currentTimeMillis()) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var showingHistory by rememberSaveable { mutableStateOf(false) }
    val amount = parseAmount(amountText, currency)
    val zone = ZoneId.systemDefault()
    val dateFormat = rememberFormatter(R.string.pattern_entry_date)
    val cashIn = stringResource(R.string.cash_in)
    val cashOut = stringResource(R.string.cash_out)
    val cash = LocalCashColors.current
    val amountField = remember { NativeTextFieldController() }
    val noteField = remember { NativeTextFieldController() }
    var amountFocused by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val hasHistory = initial != null && changes.isNotEmpty()
        Column(Modifier.imePadding()) {
            // Only the fields scroll, so a long note never pushes Save and Delete off the sheet.
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                Text(stringResource(if (initial == null) R.string.new_entry else R.string.edit_entry), style = MaterialTheme.typography.titleMedium)
                SegmentedChoice(
                    options = listOf(EntryType.IN, EntryType.OUT),
                    selected = type,
                    label = { if (it == EntryType.IN) cashIn else cashOut },
                    onSelect = {
                        type = it
                        if (amountFocused) amountField.showKeyboard()
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    selectedColors = {
                        if (it == EntryType.IN) cash.cashInBg to cash.cashIn else cash.cashOutBg to cash.cashOut
                    },
                )
                NativeTextField(
                    value = amountText,
                    onValueChange = { amountText = it },
                    label = stringResource(R.string.amount),
                    suffix = currency.name,
                    isError = amountText.isNotEmpty() && amount == null,
                    supportingText = if (amountText.isNotEmpty() && amount == null && currency.decimals == 0) {
                        stringResource(R.string.whole_numbers_only, stringResource(currency.label))
                    } else null,
                    inputType = if (currency.decimals == 0) InputType.TYPE_CLASS_NUMBER
                    else InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
                    imeAction = EditorInfo.IME_ACTION_NEXT,
                    onImeAction = noteField::focus,
                    controller = amountField,
                    onFocusChange = { amountFocused = it },
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
                if (initial != null) {
                    if (changes.isEmpty()) NoAmountHistory()
                    else AmountHistoryButton(changes.last().amount, changes.size, currency) { showingHistory = true }
                }
                NativeTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = stringResource(R.string.note),
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES,
                    controller = noteField,
                    // No preview screen shows the note any more, so the form shows all of it.
                    maxLines = Int.MAX_VALUE,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
                OutlinedTextField(
                    value = Instant.ofEpochMilli(timestamp).atZone(zone).format(dateFormat),
                    onValueChange = {},
                    readOnly = true,
                    enabled = false,
                    label = { Text(stringResource(R.string.date)) },
                    trailingIcon = { Icon(KashyIcons.CalendarMonth, contentDescription = null) },
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        disabledTextColor = MaterialTheme.colorScheme.onSurface,
                        disabledBorderColor = MaterialTheme.colorScheme.outline,
                        disabledLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clickable { pickingDate = true },
                )
                if (noteTitle.isNotEmpty()) {
                    DetailRow(stringResource(R.string.from_note)) {
                        Text(noteTitle, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(top = 12.dp))
            Column(Modifier.padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 16.dp)) {
                if (initial != null && changes.isNotEmpty()) {
                    // Offers the amount before the last edit, and once the form holds anything else, the saved amount back.
                    val backToSaved = amount != initial.amount
                    val target = if (backToSaved) initial.amount else changes.last().amount
                    OutlinedButton(
                        onClick = { amountText = minorToInput(target, currency) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(if (backToSaved) KashyIcons.Redo else KashyIcons.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.switch_back_to, formatMoney(target, currency)))
                    }
                }
                Button(
                    onClick = { amount?.let { onSave(type, it, note.trim(), timestamp) } },
                    enabled = amount != null,
                    modifier = Modifier.fillMaxWidth().padding(top = if (hasHistory) 8.dp else 0.dp),
                ) { Text(stringResource(R.string.save)) }
                if (onDelete != null) {
                    OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    if (showingHistory && initial != null && changes.isNotEmpty()) {
        AmountHistorySheet(
            entry = initial,
            changes = changes,
            currency = currency,
            formAmount = amount,
            onDismiss = { showingHistory = false },
            onPick = {
                amountText = minorToInput(it, currency)
                showingHistory = false
            },
        )
    }

    if (pickingDate) {
        val current = Instant.ofEpochMilli(timestamp).atZone(zone)
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = current.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : androidx.compose.material3.SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                    utcTimeMillis <= LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            },
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { millis ->
                        // DatePicker reports UTC midnight; keep the entry's local time of day.
                        val date = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        timestamp = date.atTime(current.toLocalTime()).atZone(zone).toInstant().toEpochMilli()
                    }
                    pickingDate = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text(stringResource(R.string.cancel)) } },
        ) { DatePicker(state = pickerState) }
    }
}


@Composable
private fun AmountHistoryButton(lastAmount: Long, edits: Int, currency: Currency, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(CircleShape)
            .background(colors.background)
            .border(BorderStroke(1.dp, colors.outlineVariant), CircleShape)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(KashyIcons.History, contentDescription = null, modifier = Modifier.size(20.dp))
        Text(stringResource(R.string.amount_was), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1)
        Text(
            formatMoney(lastAmount, currency),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            textDecoration = TextDecoration.LineThrough,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            pluralStringResource(R.plurals.amount_edit_count, edits, edits),
            maxLines = 1,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.primary,
            modifier = Modifier.clip(CircleShape).background(colors.secondaryContainer).padding(horizontal = 8.dp, vertical = 2.dp),
        )
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.amount_history), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun NoAmountHistory() {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.padding(start = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Icon(KashyIcons.History, contentDescription = null, tint = muted.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.no_amount_changes), style = MaterialTheme.typography.bodySmall, color = muted)
    }
}
