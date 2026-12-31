package com.aungheinmin.kashy.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class AppLanguage(val tag: String?) { SYSTEM(null), ENGLISH("en"), BURMESE("my"), JAPANESE("ja") }

enum class KyatLabel(val text: String) { MMK("MMK"), KS("Ks"), KYAT("ကျပ်") }

enum class DigitGrouping { COMMA, SPACE, PERIOD }

data class AmountStyle(
    val kyat: KyatLabel = KyatLabel.MMK,
    val grouping: DigitGrouping = DigitGrouping.COMMA,
    val myanmarDigits: Boolean = false,
)

class Settings(context: Context) : SyncedSettings {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _themeMode = MutableStateFlow(
        runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME, null)!!) }.getOrDefault(ThemeMode.SYSTEM)
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _walletId = MutableStateFlow(prefs.getLong(KEY_WALLET, 1L))
    val walletId: StateFlow<Long> = _walletId.asStateFlow()

    private val _shortAmounts = MutableStateFlow(prefs.getBoolean(KEY_SHORT, true))
    val shortAmounts: StateFlow<Boolean> = _shortAmounts.asStateFlow()

    private val _amountStyle = MutableStateFlow(
        AmountStyle(
            kyat = enumPref(KEY_KYAT, KyatLabel.MMK),
            grouping = enumPref(KEY_GROUPING, DigitGrouping.COMMA),
            myanmarDigits = prefs.getBoolean(KEY_MYANMAR_DIGITS, false),
        )
    )
    val amountStyle: StateFlow<AmountStyle> = _amountStyle.asStateFlow()

    private val _totalCurrency = MutableStateFlow(enumPref(KEY_TOTAL_CURRENCY, Currency.MMK))
    val totalCurrency: StateFlow<Currency> = _totalCurrency.asStateFlow()

    private val _rates = MutableStateFlow(
        ExchangeRates(
            Currency.entries.filter { it != Currency.MMK }.mapNotNull { c ->
                prefs.getString(rateKey(c), null)?.toBigDecimalOrNull()?.let { c to it }
            }.toMap()
        )
    )
    val rates: StateFlow<ExchangeRates> = _rates.asStateFlow()

    private val _syncOn = MutableStateFlow(prefs.getBoolean(KEY_SYNC_ON, true))

    /** Whether this phone syncs once the account may. Stays on the phone. */
    val syncOn: StateFlow<Boolean> = _syncOn.asStateFlow()

    fun setSyncOn(on: Boolean) {
        prefs.edit().putBoolean(KEY_SYNC_ON, on).apply()
        _syncOn.value = on
    }

    private val _amountsHidden = MutableStateFlow(prefs.getBoolean(KEY_AMOUNTS_HIDDEN, false))

    /** Whether the home screen's totals are covered. Stays on the phone. */
    val amountsHidden: StateFlow<Boolean> = _amountsHidden.asStateFlow()

    fun setAmountsHidden(hidden: Boolean) {
        prefs.edit().putBoolean(KEY_AMOUNTS_HIDDEN, hidden).apply()
        _amountsHidden.value = hidden
    }

    private val _autoBackup = MutableStateFlow(enumPref(KEY_AUTO_BACKUP, AutoBackupInterval.DAILY))

    /** How often this phone backs up to Drive by itself while signed in. Stays on the phone. */
    val autoBackup: StateFlow<AutoBackupInterval> = _autoBackup.asStateFlow()

    fun setAutoBackup(interval: AutoBackupInterval) {
        prefs.edit().putString(KEY_AUTO_BACKUP, interval.name).apply()
        _autoBackup.value = interval
    }

    // Settings chosen before there was sync count as changed once, so the first sync sends them.
    private val _syncedChangedAt = MutableStateFlow(
        prefs.getLong(KEY_SYNCED_CHANGED_AT, if (SYNCED_PREFS.any { prefs.contains(it) }) 1L else 0L)
    )
    override val syncedChangedAt: StateFlow<Long> = _syncedChangedAt.asStateFlow()

    override fun syncedVersion(): Long = _syncedChangedAt.value

    private fun setSyncedVersion(version: Long) {
        prefs.edit().putLong(KEY_SYNCED_CHANGED_AT, version).apply()
        _syncedChangedAt.value = version
    }

    private fun touch() = setSyncedVersion(maxOf(System.currentTimeMillis(), _syncedChangedAt.value + 1))

    /** Settings from a newer version of the app, kept so this one doesn't erase them for the other devices. */
    private fun unknownSynced(): Map<String, Any> {
        val o = JSONObject(prefs.getString(KEY_SYNCED_UNKNOWN, null) ?: return emptyMap())
        return o.keys().asSequence().associateWith { o.get(it) }
    }

    override fun syncedValues(): Map<String, Any> {
        val style = amountStyle.value
        return unknownSynced() + mapOf(
            "theme" to themeMode.value.name,
            "language" to language.value.name,
            "shortAmounts" to shortAmounts.value,
            "kyatLabel" to style.kyat.name,
            "digitGrouping" to style.grouping.name,
            "myanmarDigits" to style.myanmarDigits,
            "totalCurrency" to totalCurrency.value.name,
        ) + Currency.entries.filter { it != Currency.MMK }.associate { syncedRate(it) to rates.value.kyatPer[it]?.toPlainString().orEmpty() }
    }

    override fun applySynced(values: Map<String, Any>, changedAt: Long) {
        val known = syncedValues().keys - unknownSynced().keys
        prefs.edit().putString(KEY_SYNCED_UNKNOWN, JSONObject(values - known).toString()).apply()
        enumValue<ThemeMode>(values["theme"])?.let(::setThemeMode)
        enumValue<AppLanguage>(values["language"])?.let(::setLanguage)
        (values["shortAmounts"] as? Boolean)?.let(::setShortAmounts)
        val style = amountStyle.value
        setAmountStyle(
            AmountStyle(
                kyat = enumValue<KyatLabel>(values["kyatLabel"]) ?: style.kyat,
                grouping = enumValue<DigitGrouping>(values["digitGrouping"]) ?: style.grouping,
                myanmarDigits = values["myanmarDigits"] as? Boolean ?: style.myanmarDigits,
            )
        )
        enumValue<Currency>(values["totalCurrency"])?.let(::setTotalCurrency)
        val kyatPer = Currency.entries.filter { it != Currency.MMK }.mapNotNull { c ->
            val rate = if (syncedRate(c) in values) (values[syncedRate(c)] as? String)?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } else rates.value.kyatPer[c]
            rate?.let { c to it }
        }.toMap()
        setRates(ExchangeRates(kyatPer))
        setSyncedVersion(changedAt)
    }

    private fun syncedRate(currency: Currency) = "rate${currency.name}"

    private inline fun <reified T : Enum<T>> enumValue(value: Any?): T? = enumValues<T>().firstOrNull { it.name == value }

    private val _language = MutableStateFlow(readLanguage(prefs))
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    fun setLanguage(language: AppLanguage) {
        prefs.edit().putString(KEY_LANGUAGE, language.name).commit()
        _language.value = language
        touch()
    }

    fun setShortAmounts(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHORT, enabled).apply()
        _shortAmounts.value = enabled
        touch()
    }

    fun setAmountStyle(style: AmountStyle) {
        prefs.edit()
            .putString(KEY_KYAT, style.kyat.name)
            .putString(KEY_GROUPING, style.grouping.name)
            .putBoolean(KEY_MYANMAR_DIGITS, style.myanmarDigits)
            .apply()
        _amountStyle.value = style
        touch()
    }

    fun setTotalCurrency(currency: Currency) {
        prefs.edit().putString(KEY_TOTAL_CURRENCY, currency.name).apply()
        _totalCurrency.value = currency
        touch()
    }

    fun setRates(rates: ExchangeRates) {
        val edit = prefs.edit()
        Currency.entries.filter { it != Currency.MMK }.forEach { c ->
            val rate = rates.kyatPer[c]
            if (rate == null) edit.remove(rateKey(c)) else edit.putString(rateKey(c), rate.toPlainString())
        }
        edit.apply()
        _rates.value = rates
        touch()
    }

    private fun rateKey(currency: Currency) = "rate_${currency.name}"

    private inline fun <reified T : Enum<T>> enumPref(key: String, default: T): T =
        runCatching { enumValueOf<T>(prefs.getString(key, null)!!) }.getOrDefault(default)

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
        _themeMode.value = mode
        touch()
    }

    fun setWalletId(id: Long) {
        prefs.edit().putLong(KEY_WALLET, id).apply()
        _walletId.value = id
    }

    companion object {
        private const val PREFS = "settings"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_WALLET = "wallet_id"
        private const val KEY_SHORT = "short_amounts"
        private const val KEY_KYAT = "kyat_label"
        private const val KEY_GROUPING = "digit_grouping"
        private const val KEY_MYANMAR_DIGITS = "myanmar_digits"
        private const val KEY_TOTAL_CURRENCY = "total_currency"
        private const val KEY_AUTO_BACKUP = "auto_backup"
        private const val KEY_SYNC_ON = "sync_on"
        private const val KEY_AMOUNTS_HIDDEN = "amounts_hidden"
        private const val KEY_SYNCED_CHANGED_AT = "synced_changed_at"
        private const val KEY_SYNCED_UNKNOWN = "synced_unknown"
        private val SYNCED_PREFS = listOf(
            KEY_THEME, KEY_LANGUAGE, KEY_SHORT, KEY_KYAT, KEY_GROUPING, KEY_MYANMAR_DIGITS, KEY_TOTAL_CURRENCY, "rate_USD", "rate_JPY",
        )

        private fun readLanguage(prefs: android.content.SharedPreferences) =
            runCatching { AppLanguage.valueOf(prefs.getString(KEY_LANGUAGE, null)!!) }.getOrDefault(AppLanguage.SYSTEM)

        /** Read before the Activity has its resources, to pick the locale it starts with. */
        fun language(context: Context): AppLanguage =
            readLanguage(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))
    }
}
