package com.aungheinmin.kashy

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aungheinmin.kashy.data.AppLanguage
import com.aungheinmin.kashy.data.Settings
import com.aungheinmin.kashy.ui.CreateWalletScreen
import com.aungheinmin.kashy.ui.HomeScreen
import com.aungheinmin.kashy.ui.HomeViewModel
import com.aungheinmin.kashy.ui.RecentlyDeletedScreen
import com.aungheinmin.kashy.ui.RecentlyDeletedViewModel
import com.aungheinmin.kashy.ui.SettingsScreen
import com.aungheinmin.kashy.ui.SettingsViewModel
import com.aungheinmin.kashy.ui.UpdateDialog
import com.aungheinmin.kashy.ui.amountStyle
import com.aungheinmin.kashy.ui.LocalShortAmounts
import com.aungheinmin.kashy.ui.WalletsScreen
import com.aungheinmin.kashy.ui.theme.KashyTheme
import java.util.Locale

private enum class Screen { HOME, SETTINGS, WALLETS, CREATE_WALLET, RECENTLY_DELETED }

class MainActivity : ComponentActivity() {
    private lateinit var startLanguage: AppLanguage

    override fun attachBaseContext(newBase: Context) {
        startLanguage = Settings.language(newBase)
        val tag = startLanguage.tag
        if (tag == null) {
            Locale.setDefault(newBase.resources.configuration.locales[0])
            super.attachBaseContext(newBase)
            return
        }
        val locale = Locale.forLanguageTag(tag)
        Locale.setDefault(locale)
        val config = Configuration(newBase.resources.configuration).apply { setLocale(locale) }
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onStart() {
        super.onStart()
        val app = application as KashyApp
        if (app.recreating) app.recreating = false else app.onOpened()
    }

    override fun onStop() {
        super.onStop()
        val app = application as KashyApp
        app.recreating = isChangingConfigurations
        if (!isChangingConfigurations) app.sync.syncInBackground()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as KashyApp
        val settings = app.settings
        amountStyle = settings.amountStyle.value
        setContent {
            val themeMode by settings.themeMode.collectAsStateWithLifecycle()
            val shortAmounts by settings.shortAmounts.collectAsStateWithLifecycle()
            val language by settings.language.collectAsStateWithLifecycle()
            val style by settings.amountStyle.collectAsStateWithLifecycle()
            val canSync by app.canSync.collectAsStateWithLifecycle(false)
            SideEffect { amountStyle = style }
            LaunchedEffect(language) { if (language != startLanguage) recreate() }
            KashyTheme(mode = themeMode) {
                CompositionLocalProvider(LocalShortAmounts provides shortAmounts) {
                    val homeViewModel: HomeViewModel = viewModel(factory = HomeViewModel.Factory)
                    val update = app.updater?.available?.collectAsStateWithLifecycle()?.value
                    var askingUpdate by rememberSaveable { mutableStateOf(false) }
                    var stack by rememberSaveable { mutableStateOf(listOf(Screen.HOME)) }
                    val push = { s: Screen -> stack = stack + s }
                    val pop = { stack = stack.dropLast(1) }
                    BackHandler(enabled = stack.size > 1, onBack = pop)

                    when (stack.last()) {
                        Screen.HOME -> HomeScreen(
                            viewModel = homeViewModel,
                            sync = app.sync.takeIf { canSync },
                            updateVersion = update?.version,
                            onUpdate = { askingUpdate = true },
                            onOpenWallets = { push(Screen.WALLETS) },
                            onCreateWallet = { push(Screen.CREATE_WALLET) },
                            onOpenSettings = { push(Screen.SETTINGS) },
                        )
                        Screen.SETTINGS -> SettingsScreen(
                            viewModel = viewModel(factory = SettingsViewModel.Factory),
                            app = app,
                            onUpdate = { askingUpdate = true },
                            themeMode = themeMode,
                            language = language,
                            style = style,
                            onBack = pop,
                            onOpenWallets = { push(Screen.WALLETS) },
                            onOpenRecentlyDeleted = { push(Screen.RECENTLY_DELETED) },
                        )
                        Screen.RECENTLY_DELETED -> RecentlyDeletedScreen(
                            viewModel = viewModel(factory = RecentlyDeletedViewModel.Factory),
                            onBack = pop,
                        )
                        Screen.WALLETS -> WalletsScreen(
                            viewModel = homeViewModel,
                            onBack = pop,
                            onCreateWallet = { push(Screen.CREATE_WALLET) },
                            onOpenRates = { stack = listOf(Screen.HOME, Screen.SETTINGS) },
                        )
                        Screen.CREATE_WALLET -> CreateWalletScreen(
                            onClose = pop,
                            onCreate = { name, emoji, currency ->
                                homeViewModel.createWallet(name, emoji, currency)
                                stack = listOf(Screen.HOME)
                            },
                        )
                    }
                    app.updater?.let { UpdateDialog(it, askingUpdate, onClose = { askingUpdate = false }) }
                }
            }
        }
    }
}
