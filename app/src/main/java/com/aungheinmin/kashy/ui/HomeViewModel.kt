package com.aungheinmin.kashy.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.withTransaction
import com.aungheinmin.kashy.KashyApp
import com.aungheinmin.kashy.data.AmountChange
import com.aungheinmin.kashy.data.Currency
import com.aungheinmin.kashy.data.Entry
import com.aungheinmin.kashy.data.EntryType
import com.aungheinmin.kashy.data.ExchangeRates
import com.aungheinmin.kashy.data.KashyDatabase
import com.aungheinmin.kashy.data.Settings
import com.aungheinmin.kashy.data.Wallet
import com.aungheinmin.kashy.data.WalletSummary
import com.aungheinmin.kashy.data.deletedCutoff
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId

enum class TypeFilter { ALL, IN, OUT }

sealed interface Period {
    data object All : Period
    data class Year(val year: Int) : Period
    data class Month(val month: YearMonth) : Period
}

data class DayEntries(val day: LocalDate, val entries: List<Entry>)

data class MonthEntries(val month: YearMonth, val days: List<DayEntries>, val net: Long)

data class HomeUiState(
    val wallets: List<WalletSummary> = emptyList(),
    val wallet: WalletSummary? = null,
    val period: Period = Period.All,
    val typeFilter: TypeFilter = TypeFilter.ALL,
    val entries: List<Entry> = emptyList(),
) {
    val currency: Currency get() = wallet?.currency ?: Currency.MMK
    val isFiltered: Boolean get() = typeFilter != TypeFilter.ALL
    val totalIn: Long = entries.sumOf { if (it.type == EntryType.IN) it.amount else 0L }
    val totalOut: Long = entries.sumOf { if (it.type == EntryType.OUT) it.amount else 0L }

    /** [entries] grouped for the list, newest first, worked out once per change rather than on every frame. */
    val months: List<MonthEntries> = groupByMonth(entries, ZoneId.systemDefault())
}

internal fun groupByMonth(entries: List<Entry>, zone: ZoneId): List<MonthEntries> =
    entries
        .groupBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }
        .map { (day, dayEntries) -> DayEntries(day, dayEntries) }
        .groupBy { YearMonth.from(it.day) }
        .map { (month, days) ->
            MonthEntries(month, days, days.sumOf { d -> d.entries.sumOf { if (it.type == EntryType.IN) it.amount else -it.amount } })
        }

private data class Filters(val period: Period, val type: TypeFilter)

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val database: KashyDatabase,
    private val settings: Settings,
) : ViewModel() {
    private val entryDao = database.entryDao()
    private val walletDao = database.walletDao()

    init {
        viewModelScope.launch { entryDao.purgeDeletedBefore(deletedCutoff()) }
    }

    private val filters = MutableStateFlow(Filters(Period.All, TypeFilter.ALL))

    private val periodEntries = combine(settings.walletId, filters) { id, f -> id to f.period }
        .flatMapLatest { (id, period) ->
            val zone = ZoneId.systemDefault()
            val (from, until) = when (period) {
                Period.All -> null to null
                is Period.Year -> LocalDate.of(period.year, 1, 1) to LocalDate.of(period.year + 1, 1, 1)
                is Period.Month -> period.month.atDay(1) to period.month.plusMonths(1).atDay(1)
            }
            entryDao.observeRange(
                walletId = id,
                from = from?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE,
                until = until?.atStartOfDay(zone)?.toInstant()?.toEpochMilli() ?: Long.MAX_VALUE,
            )
        }

    val uiState: StateFlow<HomeUiState> =
        combine(walletDao.observeSummaries(), settings.walletId, filters, periodEntries) { wallets, id, f, entries ->
            HomeUiState(
                wallets = wallets,
                wallet = wallets.firstOrNull { it.id == id } ?: wallets.firstOrNull(),
                period = f.period,
                typeFilter = f.type,
                entries = entries.filter { e -> f.type == TypeFilter.ALL || e.type.name == f.type.name },
            )
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    val rates: StateFlow<ExchangeRates> = settings.rates

    val totalCurrency: StateFlow<Currency> = settings.totalCurrency

    fun setPeriod(period: Period) {
        val future = when (period) {
            Period.All -> false
            is Period.Year -> period.year > Year.now().value
            is Period.Month -> period.month > YearMonth.now()
        }
        if (!future) filters.value = filters.value.copy(period = period)
    }

    fun setTypeFilter(type: TypeFilter) {
        filters.value = filters.value.copy(type = type)
    }

    fun selectWallet(id: Long) = settings.setWalletId(id)

    fun createWallet(name: String, emoji: String, currency: Currency) {
        viewModelScope.launch {
            val id = walletDao.insert(Wallet(name = name, emoji = emoji, currency = currency))
            settings.setWalletId(id)
        }
    }

    fun updateWallet(id: Long, name: String, emoji: String) {
        viewModelScope.launch { walletDao.updateDetails(id, name, emoji) }
    }

    /** Deletes the wallet and, through the foreign key, its entries. The last wallet is kept so there is always one to add entries to. */
    fun deleteWallet(id: Long) {
        viewModelScope.launch {
            val remaining = database.withTransaction {
                if (walletDao.getAll().size <= 1) return@withTransaction null
                walletDao.delete(id)
                walletDao.getAll()
            } ?: return@launch
            if (remaining.none { it.id == settings.walletId.value }) settings.setWalletId(remaining.first().id)
        }
    }

    fun save(existing: Entry?, type: EntryType, amount: Long, note: String, timestamp: Long) {
        viewModelScope.launch {
            if (existing == null) {
                entryDao.upsert(Entry(type = type, amount = amount, note = note, timestamp = timestamp, walletId = currentWalletId()))
                return@launch
            }
            database.withTransaction {
                val now = System.currentTimeMillis()
                // The stored row, not the one the sheet opened with, so two quick saves can't record the same old amount twice.
                val stored = entryDao.get(existing.id)
                // A sync can remove the entry or its wallet while the sheet is open.
                val wallet = walletDao.get(existing.walletId) ?: return@withTransaction
                if (stored != null && stored.amount != amount) {
                    entryDao.insertAmountChange(AmountChange(entryId = existing.id, amount = stored.amount, changedAt = now))
                }
                val version = maxOf(now, (stored ?: existing).changedAt + 1)
                entryDao.upsert(existing.copy(type = type, amount = amount, note = note, timestamp = timestamp, walletId = wallet.id, changedAt = version))
            }
        }
    }

    /** Earlier amounts of one entry, oldest first. */
    fun amountChanges(entryId: Long): Flow<List<AmountChange>> = entryDao.observeAmountChanges(entryId)

    /** Read from the database rather than [uiState], which is still empty right after a cold start. */
    private suspend fun currentWalletId(): Long {
        val ids = walletDao.getAll().map { it.id }
        val selected = settings.walletId.value
        return if (selected in ids) selected else ids.first()
    }

    fun delete(entry: Entry) = deleteEntries(listOf(entry))

    fun restore(entry: Entry) = restoreEntries(listOf(entry))

    /** Moves [entries] to Recently deleted. Their amount history stays with them, so restoring brings it back too. */
    fun deleteEntries(entries: List<Entry>) {
        val now = System.currentTimeMillis()
        viewModelScope.launch {
            database.withTransaction { entries.idChunks().forEach { entryDao.markDeleted(it, now) } }
        }
    }

    fun restoreEntries(entries: List<Entry>) {
        viewModelScope.launch {
            database.withTransaction { entries.idChunks().forEach { entryDao.restore(it) } }
        }
    }

    /** Older SQLite allows 999 bound values per statement, and selecting every entry can pass that. */
    private fun List<Entry>.idChunks() = map { it.id }.chunked(500)

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as KashyApp
                HomeViewModel(app.database, app.settings)
            }
        }
    }
}
