package com.aungheinmin.kashy.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.SyncController
import com.aungheinmin.kashy.data.Entry
import com.aungheinmin.kashy.data.combinedTotal
import com.aungheinmin.kashy.ui.theme.LocalCashColors
import java.time.YearMonth
import kotlinx.coroutines.launch

private sealed interface Overlay {
    data class ViewEntry(val entry: Entry) : Overlay
    data class EditEntry(val entry: Entry) : Overlay
    data object MonthPicker : Overlay
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    /** Null while this phone doesn't sync, which also turns off pulling the list down. */
    sync: SyncController?,
    /** The newer version there is to update to, if any. */
    updateVersion: String?,
    onUpdate: () -> Unit,
    onOpenWallets: () -> Unit,
    onCreateWallet: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val rates by viewModel.rates.collectAsStateWithLifecycle()
    val totalCurrency by viewModel.totalCurrency.collectAsStateWithLifecycle()
    val amountsHidden by viewModel.amountsHidden.collectAsStateWithLifecycle()
    val res = LocalContext.current.resources
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    var addingEntry by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf(emptySet<Long>()) }
    val selecting = selectedIds.isNotEmpty()
    val haptics = LocalHapticFeedback.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun notify(message: String, undo: (() -> Unit)? = null) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = undo?.let { res.getString(R.string.undo) }, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) undo?.invoke()
        }
    }

    // Entries that leave the list (another month, wallet or filter) can't stay selected out of sight.
    LaunchedEffect(state.entries) {
        val visible = state.entries.mapTo(HashSet()) { it.id }
        if (!visible.containsAll(selectedIds)) selectedIds = selectedIds intersect visible
    }
    BackHandler(enabled = selecting) { selectedIds = emptySet() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (selecting) {
                SelectionTopBar(
                    count = selectedIds.size,
                    allSelected = selectedIds.size == state.entries.size,
                    onClose = { selectedIds = emptySet() },
                    onSelectAll = {
                        selectedIds = if (selectedIds.size == state.entries.size) emptySet() else state.entries.mapTo(HashSet()) { it.id }
                    },
                    onDelete = {
                        val doomed = state.entries.filter { it.id in selectedIds }
                        selectedIds = emptySet()
                        viewModel.deleteEntries(doomed)
                        notify(
                            res.getQuantityString(R.plurals.entries_deleted, doomed.size, doomed.size),
                            undo = { viewModel.restoreEntries(doomed) },
                        )
                    },
                )
            } else {
                HomeTopBar(
                    state = state,
                    onSelectWallet = viewModel::selectWallet,
                    onOpenWallets = onOpenWallets,
                    onCreateWallet = onCreateWallet,
                    onOpenSettings = onOpenSettings,
                )
            }
        },
        floatingActionButton = {
            if (!selecting) {
                FloatingActionButton(
                    onClick = { addingEntry = true },
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) { Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.add_entry)) }
            }
        },
    ) { padding ->
        SyncRefreshBox(sync, Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + FAB_SPACE),
            ) {
                if (updateVersion != null) {
                    item(key = "update") {
                        SettingsCard { SettingsRow(stringResource(R.string.update_to, updateVersion), onClick = onUpdate) { Chevron() } }
                    }
                }
                item {
                    BalanceHeader(
                        state = state,
                        combined = if (state.wallets.size > 1) combinedTotal(state.wallets.map { it.currency to it.balance }, rates, totalCurrency) else null,
                        hidden = amountsHidden,
                        onHiddenChange = viewModel::setAmountsHidden,
                        onOpenWallets = onOpenWallets,
                    )
                }
                item {
                    PeriodToolbar(
                        period = state.period,
                        onStep = { step -> state.period.shifted(step)?.let(viewModel::setPeriod) },
                        onOpenMonths = { overlay = Overlay.MonthPicker },
                        onShowAll = { viewModel.setPeriod(Period.All) },
                    )
                }
                item {
                    val labels = mapOf(
                        TypeFilter.ALL to stringResource(R.string.all),
                        TypeFilter.IN to stringResource(R.string.cash_in),
                        TypeFilter.OUT to stringResource(R.string.cash_out),
                    )
                    SegmentedChoice(
                        options = TypeFilter.entries,
                        selected = state.typeFilter,
                        label = { labels.getValue(it) },
                        onSelect = viewModel::setTypeFilter,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        selectedColors = {
                            val cash = LocalCashColors.current
                            when (it) {
                                TypeFilter.ALL -> MaterialTheme.colorScheme.surfaceContainerLowest to MaterialTheme.colorScheme.onSurface
                                TypeFilter.IN -> cash.cashInBg to cash.cashIn
                                TypeFilter.OUT -> cash.cashOutBg to cash.cashOut
                            }
                        },
                    )
                }
                if (state.entries.isEmpty()) {
                    item {
                        Text(
                            stringResource(
                                when {
                                    state.isFiltered -> R.string.empty_filtered
                                    state.period is Period.All -> R.string.empty_all
                                    state.period is Period.Year -> R.string.empty_year
                                    else -> R.string.empty_month
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(32.dp),
                        )
                    }
                }
                state.months.forEach { (month, monthDays, net) ->
                    if (state.period !is Period.Month) {
                        stickyHeader(key = "month-$month", contentType = "month") {
                            MonthHeader(month, net, state.currency)
                        }
                    }
                    items(monthDays, key = { "day-${it.day.toEpochDay()}" }, contentType = { "day" }) { (_, entries) ->
                        DayGroup(
                            entries = entries,
                            currency = state.currency,
                            selecting = selecting,
                            selectedIds = selectedIds,
                            onClick = { entry ->
                                if (!selecting) {
                                    overlay = if (SHOW_ENTRY_DETAILS) Overlay.ViewEntry(entry) else Overlay.EditEntry(entry)
                                } else if (entry.id in selectedIds) {
                                    selectedIds = selectedIds - entry.id
                                } else {
                                    selectedIds = selectedIds + entry.id
                                }
                            },
                            onLongClick = { entry ->
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                selectedIds = selectedIds + entry.id
                            },
                        )
                    }
                }
            }
        }
    }

    when (val current = overlay) {
        null -> Unit
        Overlay.MonthPicker -> MonthPickerDialog(
            selected = state.period,
            latest = YearMonth.now(),
            onSelect = {
                viewModel.setPeriod(it)
                overlay = null
            },
            onDismiss = { overlay = null },
        )
        is Overlay.ViewEntry -> {
            val entry = current.entry
            EntryDetailsSheet(
                entry = entry,
                wallet = state.wallet,
                currency = state.currency,
                onDismiss = { overlay = null },
                onEdit = { overlay = Overlay.EditEntry(entry) },
                onDelete = {
                    viewModel.delete(entry)
                    overlay = null
                    notify(res.getString(R.string.entry_deleted), undo = { viewModel.restore(entry) })
                },
            )
        }
        is Overlay.EditEntry -> {
            val existing = current.entry
            val changes by remember(existing.id) { viewModel.amountChanges(existing.id) }.collectAsStateWithLifecycle(emptyList())
            EntrySheet(
                initial = existing,
                currency = state.currency,
                onDismiss = { overlay = null },
                onSave = { type, amount, note, timestamp ->
                    viewModel.save(existing, type, amount, note, timestamp)
                    overlay = null
                    notify(res.getString(R.string.entry_updated))
                },
                onDelete = {
                    viewModel.delete(existing)
                    overlay = null
                    notify(res.getString(R.string.entry_deleted), undo = { viewModel.restore(existing) })
                },
                changes = changes,
                // From the list, so a note locked while this is open loses its name here too.
                noteTitle = (state.entries.firstOrNull { it.id == existing.id } ?: existing).noteTitle,
            )
        }
    }

    if (addingEntry) {
        EntrySheet(
            initial = null,
            currency = state.currency,
            onDismiss = { addingEntry = false },
            onSave = { type, amount, note, timestamp ->
                viewModel.save(null, type, amount, note, timestamp)
                addingEntry = false
                notify(res.getString(R.string.entry_added))
            },
            onDelete = null,
        )
    }
}

/** Room under the list so the floating add button never covers the last entry. */
private val FAB_SPACE = 88.dp
