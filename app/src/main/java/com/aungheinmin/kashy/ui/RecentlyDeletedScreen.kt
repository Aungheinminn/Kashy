package com.aungheinmin.kashy.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aungheinmin.kashy.KashyApp
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.DELETED_RETENTION_DAYS
import com.aungheinmin.kashy.data.Entry
import com.aungheinmin.kashy.data.EntryDao
import com.aungheinmin.kashy.data.EntryType
import com.aungheinmin.kashy.data.WalletDao
import com.aungheinmin.kashy.data.WalletSummary
import com.aungheinmin.kashy.data.daysUntilPurge
import com.aungheinmin.kashy.data.deletedCutoff
import com.aungheinmin.kashy.ui.theme.LocalCashColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

data class DeletedEntry(val entry: Entry, val wallet: WalletSummary)

class RecentlyDeletedViewModel(private val entryDao: EntryDao, walletDao: WalletDao) : ViewModel() {
    init {
        viewModelScope.launch { entryDao.purgeDeletedBefore(deletedCutoff()) }
    }

    val entries: StateFlow<List<DeletedEntry>> =
        combine(entryDao.observeDeleted(), walletDao.observeSummaries()) { entries, wallets ->
            val byId = wallets.associateBy { it.id }
            entries.mapNotNull { e -> byId[e.walletId]?.let { DeletedEntry(e, it) } }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun restore(entry: Entry) {
        viewModelScope.launch { entryDao.restore(listOf(entry.id)) }
    }

    fun deleteForever(entry: Entry) {
        viewModelScope.launch { entryDao.deleteForever(listOf(entry.id)) }
    }

    fun emptyAll() {
        viewModelScope.launch { entryDao.emptyDeleted() }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as KashyApp
                RecentlyDeletedViewModel(app.database.entryDao(), app.database.walletDao())
            }
        }
    }
}

private sealed interface Confirm {
    data class One(val entry: Entry) : Confirm
    data object All : Confirm
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecentlyDeletedScreen(viewModel: RecentlyDeletedViewModel, onBack: () -> Unit) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val res = LocalContext.current.resources
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    fun notify(message: String, undo: (() -> Unit)? = null) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = undo?.let { res.getString(R.string.undo) }, duration = SnackbarDuration.Short)
            if (result == SnackbarResult.ActionPerformed) undo?.invoke()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.recently_deleted)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back)) }
                },
                actions = {
                    if (entries.isNotEmpty()) {
                        TextButton(onClick = { confirm = Confirm.All }) {
                            Text(stringResource(R.string.empty_recently_deleted), color = MaterialTheme.colorScheme.error)
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.recently_deleted_empty, DELETED_RETENTION_DAYS),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    stringResource(R.string.recently_deleted_hint, DELETED_RETENTION_DAYS),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 8.dp),
                )
            }
            items(entries, key = { it.entry.id }) { item ->
                DeletedEntryRow(
                    item = item,
                    onRestore = {
                        viewModel.restore(item.entry)
                        notify(res.getString(R.string.entry_restored))
                    },
                    onDeleteForever = { confirm = Confirm.One(item.entry) },
                )
            }
        }
    }

    confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = {
                Text(
                    when (c) {
                        is Confirm.One -> stringResource(R.string.delete_forever_title)
                        Confirm.All -> pluralStringResource(R.plurals.empty_recently_deleted_title, entries.size, entries.size)
                    }
                )
            },
            text = { Text(stringResource(R.string.cant_undo)) },
            confirmButton = {
                TextButton(onClick = {
                    when (c) {
                        is Confirm.One -> viewModel.deleteForever(c.entry)
                        Confirm.All -> viewModel.emptyAll()
                    }
                    confirm = null
                }) { Text(stringResource(R.string.delete_forever), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun DeletedEntryRow(item: DeletedEntry, onRestore: () -> Unit, onDeleteForever: () -> Unit) {
    val (entry, wallet) = item
    val cash = LocalCashColors.current
    val isIn = entry.type == EntryType.IN
    var menuOpen by rememberSaveable(entry.id) { mutableStateOf(false) }
    val date = Instant.ofEpochMilli(entry.timestamp).atZone(ZoneId.systemDefault()).format(rememberFormatter(R.string.pattern_entry_date))
    val daysLeft = daysUntilPurge(entry.deletedAt ?: System.currentTimeMillis())

    Box(Modifier.padding(horizontal = 12.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .cardSurface(RoundedCornerShape(16.dp))
                .clickable { menuOpen = true }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EntryIcon(entry.type)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entry.note.ifBlank { stringResource(if (isIn) R.string.cash_in else R.string.cash_out) },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(wallet.emoji, wallet.name).filter { it.isNotEmpty() }.joinToString(" ") + " · " + date,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    pluralStringResource(R.plurals.days_left, daysLeft, daysLeft),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (daysLeft <= 3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                formatEntry(entry.amount, entry.type, wallet.currency),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (isIn) cash.cashIn else cash.cashOut,
            )
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.restore)) },
                leadingIcon = { Icon(KashyIcons.Undo, contentDescription = null) },
                onClick = {
                    menuOpen = false
                    onRestore()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete_forever), color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                onClick = {
                    menuOpen = false
                    onDeleteForever()
                },
            )
        }
    }
}
