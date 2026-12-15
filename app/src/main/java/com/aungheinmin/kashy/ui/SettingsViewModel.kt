package com.aungheinmin.kashy.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.aungheinmin.kashy.KashyApp
import com.aungheinmin.kashy.data.AmountStyle
import com.aungheinmin.kashy.data.AppLanguage
import com.aungheinmin.kashy.data.Backup
import com.aungheinmin.kashy.data.BackupCodec
import com.aungheinmin.kashy.data.BackupFormat
import com.aungheinmin.kashy.data.BackupRepository
import com.aungheinmin.kashy.data.Currency
import com.aungheinmin.kashy.data.EntryDao
import com.aungheinmin.kashy.data.ExchangeRates
import com.aungheinmin.kashy.data.Settings
import com.aungheinmin.kashy.data.ThemeMode
import com.aungheinmin.kashy.data.WalletDao
import com.aungheinmin.kashy.data.WalletSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.ZoneId

/** An export ready to write: the encoded file and how many entries it holds. */
class EncodedExport(val text: String, val entryCount: Int)

class SettingsViewModel(
    walletDao: WalletDao,
    entryDao: EntryDao,
    private val settings: Settings,
    private val backups: BackupRepository,
) : ViewModel() {
    val wallets: StateFlow<List<WalletSummary>> =
        walletDao.observeSummaries().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val deletedCount: StateFlow<Int> =
        entryDao.observeDeletedCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val rates: StateFlow<ExchangeRates> = settings.rates
    val totalCurrency: StateFlow<Currency> = settings.totalCurrency
    val driveAccount: StateFlow<String?> = settings.driveAccount

    fun setThemeMode(mode: ThemeMode) = settings.setThemeMode(mode)

    fun setLanguage(language: AppLanguage) = settings.setLanguage(language)

    fun setShortAmounts(enabled: Boolean) = settings.setShortAmounts(enabled)

    fun setAmountStyle(style: AmountStyle) = settings.setAmountStyle(style)

    fun setTotalCurrency(currency: Currency) = settings.setTotalCurrency(currency)

    fun setDriveAccount(email: String?) = settings.setDriveAccount(email)

    /** Sets the rate shown on [currency]'s row; returns false when the other rate it depends on is missing. */
    fun setRate(currency: Currency, value: BigDecimal): Boolean {
        val updated = settings.rates.value.withPair(currency, settings.totalCurrency.value, value) ?: return false
        settings.setRates(updated)
        return true
    }

    suspend fun encodeExport(format: BackupFormat): EncodedExport {
        val backup = backups.export()
        return withContext(Dispatchers.Default) {
            EncodedExport(BackupCodec.encode(backup, format, ZoneId.systemDefault()), backup.entries.size)
        }
    }

    suspend fun import(backup: Backup, replace: Boolean): Int = backups.import(backup, replace)

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as KashyApp
                SettingsViewModel(app.database.walletDao(), app.database.entryDao(), app.settings, app.backups)
            }
        }
    }
}
