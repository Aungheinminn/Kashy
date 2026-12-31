package com.aungheinmin.kashy.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.math.BigDecimal

@RunWith(RobolectricTestRunner::class)
// SDK 35+ needs JDK 21 under Robolectric; CI runs JDK 17.
@Config(sdk = [34])
class SettingsSyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Before
    fun clean() {
        prefs.edit().clear().commit()
    }

    @Test
    fun valuesTravelToAnotherPhoneWithTheirVersion() {
        val a = Settings(context)
        assertEquals(0L, a.syncedVersion())
        a.setThemeMode(ThemeMode.DARK)
        a.setAmountStyle(AmountStyle(KyatLabel.KS, DigitGrouping.SPACE, myanmarDigits = true))
        a.setRates(ExchangeRates(mapOf(Currency.USD to BigDecimal("4400.5"))))
        val values = a.syncedValues() + ("fromTheFuture" to "kept")
        assertTrue(a.syncedVersion() > 0)

        prefs.edit().clear().commit()
        Settings(context).applySynced(values, 123)
        val b = Settings(context)
        assertEquals(ThemeMode.DARK, b.themeMode.value)
        assertEquals(AmountStyle(KyatLabel.KS, DigitGrouping.SPACE, myanmarDigits = true), b.amountStyle.value)
        assertEquals(mapOf(Currency.USD to BigDecimal("4400.5")), b.rates.value.kyatPer)
        assertEquals(123L, b.syncedVersion())
        assertEquals(values, b.syncedValues())
    }

    @Test
    fun hidingAmountsIsRememberedButStaysOnThePhone() {
        val before = Settings(context)
        val values = before.syncedValues()
        before.setAmountsHidden(true)
        val after = Settings(context)
        assertTrue(after.amountsHidden.value)
        assertEquals(values, after.syncedValues())
        assertEquals(0L, after.syncedVersion())
    }

    @Test
    fun settingsFromBeforeSyncCountAsChanged() {
        prefs.edit().putString("theme_mode", "DARK").commit()
        assertTrue(Settings(context).syncedVersion() > 0)
    }
}
