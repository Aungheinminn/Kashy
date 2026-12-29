package com.aungheinmin.kashy.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aungheinmin.kashy.KashyApp
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.AmountStyle
import com.aungheinmin.kashy.data.AppLanguage
import com.aungheinmin.kashy.data.Backup
import com.aungheinmin.kashy.data.BackupCodec
import com.aungheinmin.kashy.data.BackupFormat
import com.aungheinmin.kashy.data.Currency
import com.aungheinmin.kashy.data.DELETED_RETENTION_DAYS
import com.aungheinmin.kashy.data.DigitGrouping
import com.aungheinmin.kashy.data.ExportFolder
import com.aungheinmin.kashy.data.GoogleDrive
import com.aungheinmin.kashy.data.KyatLabel
import com.aungheinmin.kashy.data.ThemeMode
import com.aungheinmin.kashy.data.Updater
import com.aungheinmin.kashy.data.driveEmail
import com.google.android.gms.common.api.ApiException
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PendingImport(val fileName: String, val backup: Backup, val format: BackupFormat)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    app: KashyApp,
    onUpdate: () -> Unit,
    themeMode: ThemeMode,
    language: AppLanguage,
    style: AmountStyle,
    onBack: () -> Unit,
    onOpenWallets: () -> Unit,
    onOpenRecentlyDeleted: () -> Unit,
) {
    val wallets by viewModel.wallets.collectAsStateWithLifecycle()
    val deletedCount by viewModel.deletedCount.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val res = context.resources
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val shortAmounts = LocalShortAmounts.current
    var exporting by rememberSaveable { mutableStateOf(false) }
    var pendingImport by remember { mutableStateOf<PendingImport?>(null) }
    val rates by viewModel.rates.collectAsStateWithLifecycle()
    val totalCurrency by viewModel.totalCurrency.collectAsStateWithLifecycle()
    var editingRate by rememberSaveable { mutableStateOf<Currency?>(null) }
    val update = app.updater?.available?.collectAsStateWithLifecycle()?.value
    var checkingUpdate by remember { mutableStateOf(false) }
    val accountState by app.account.state.collectAsStateWithLifecycle()
    val driveAccount = accountState.driveEmail
    var driveBusy by remember { mutableStateOf(false) }
    var pendingDriveAction by remember { mutableStateOf<(suspend (token: String) -> Unit)?>(null) }

    fun notify(message: String, actionLabel: String? = null, onAction: () -> Unit = {}) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
            if (snackbar.showSnackbar(message, actionLabel, duration = duration) == SnackbarResult.ActionPerformed) onAction()
        }
    }

    fun checkForUpdate(updater: Updater) {
        checkingUpdate = true
        scope.launch {
            try {
                if (!updater.check()) notify(res.getString(R.string.up_to_date))
            } catch (e: IOException) {
                notify(res.getString(R.string.update_check_failed))
            } finally {
                checkingUpdate = false
            }
        }
    }

    fun notifyDriveError(error: Throwable) {
        Log.w("Kashy", "Google Drive authorization failed", error)
        val code = (error as? ApiException)?.statusCode
        notify(res.getString(R.string.drive_connect_failed) + if (code != null) " ($code)" else "")
    }

    val driveAuthLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val action = pendingDriveAction
        pendingDriveAction = null
        if (action == null) return@rememberLauncherForActivityResult
        // Google closes its sheet right after the spinner when no OAuth client matches this package and signing
        // key, so a non-OK result is reported rather than treated as the user backing out.
        runCatching { GoogleDrive.resultFromIntent(context, result.data).accessToken }.fold(
            { token -> if (token == null) notify(res.getString(R.string.drive_connect_failed)) else scope.launch { action(token) } },
            { notifyDriveError(it) },
        )
    }

    /** Runs [action] with a Drive token for the signed-in account, first showing Google's consent screen if access isn't granted yet. */
    fun withDrive(email: String, action: suspend (token: String) -> Unit) {
        scope.launch {
            val result = runCatching { GoogleDrive.authorize(context, email) }.getOrElse {
                notifyDriveError(it)
                return@launch
            }
            val pendingIntent = result.pendingIntent
            val token = result.accessToken
            when {
                result.hasResolution() && pendingIntent != null -> {
                    pendingDriveAction = action
                    driveAuthLauncher.launch(IntentSenderRequest.Builder(pendingIntent.intentSender).build())
                }
                token != null -> action(token)
                else -> notify(res.getString(R.string.drive_connect_failed))
            }
        }
    }

    fun uploadToDrive(format: BackupFormat, email: String) = withDrive(email) { token ->
        driveBusy = true
        notify(res.getString(R.string.drive_uploading))
        val result = runCatching {
            GoogleDrive.upload(context, email, token, exportFileName(format), viewModel.encodeExport(format).text, format)
        }
        driveBusy = false
        result.fold(
            { file ->
                val link = file.link
                val message = res.getString(R.string.drive_uploaded, file.name)
                if (link == null) {
                    notify(message)
                } else {
                    notify(message, res.getString(R.string.open)) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
                    }
                }
            },
            { notify(res.getString(R.string.drive_upload_failed)) },
        )
    }

    fun exportToPhone(format: BackupFormat) {
        scope.launch {
            val result = runCatching {
                val export = viewModel.encodeExport(format)
                withContext(Dispatchers.IO) { ExportFolder.save(context, exportFileName(format), format.mimeType, export.text) }
                export.entryCount
            }
            notify(
                result.fold(
                    { res.getQuantityString(R.plurals.exported_entries, it, it) + " · " + ExportFolder.displayPath },
                    { res.getString(R.string.export_failed) },
                )
            )
        }
    }

    var formatAwaitingPermission by remember { mutableStateOf<BackupFormat?>(null) }
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val format = formatAwaitingPermission
        formatAwaitingPermission = null
        when {
            format == null -> Unit
            granted -> exportToPhone(format)
            else -> notify(res.getString(R.string.export_failed))
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val text = context.contentResolver.openInputStream(uri)!!.use { BackupCodec.readText(it) }
                    val (backup, format) = BackupCodec.decode(text, ZoneId.systemDefault())
                    PendingImport(displayName(context, uri), backup, format)
                }
            }.onSuccess { pendingImport = it }
                .onFailure { notify(res.getString(R.string.import_failed)) }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back)) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = padding.calculateTopPadding())
                .verticalScroll(rememberScrollState())
                .padding(bottom = padding.calculateBottomPadding() + 24.dp),
        ) {

            AccountSection(app) { message, action -> notify(message, action?.let { res.getString(R.string.retry) }, action ?: {}) }

            SectionHeader(stringResource(R.string.appearance))
            SettingsCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.theme), style = MaterialTheme.typography.bodyMedium)
                    val labels = mapOf(
                        ThemeMode.SYSTEM to stringResource(R.string.theme_system),
                        ThemeMode.LIGHT to stringResource(R.string.theme_light),
                        ThemeMode.DARK to stringResource(R.string.theme_dark),
                    )
                    SegmentedChoice(
                        options = ThemeMode.entries,
                        selected = themeMode,
                        label = { labels.getValue(it) },
                        onSelect = viewModel::setThemeMode,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
            }

            SectionHeader(stringResource(R.string.language))
            SettingsCard {
                AppLanguage.entries.forEachIndexed { index, option ->
                    if (index > 0) RowDivider()
                    SettingsRow(
                        title = stringResource(
                            when (option) {
                                AppLanguage.SYSTEM -> R.string.system_default
                                AppLanguage.ENGLISH -> R.string.language_english
                                AppLanguage.BURMESE -> R.string.language_burmese
                                AppLanguage.JAPANESE -> R.string.language_japanese
                            }
                        ),
                        onClick = { viewModel.setLanguage(option) },
                    ) { RadioButton(selected = option == language, onClick = null) }
                }
            }

            SectionHeader(stringResource(R.string.amounts))
            SettingsCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.preview), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    listOf(Currency.MMK to 1_250_000_00L, Currency.USD to 1_250_50L, Currency.JPY to 125_000_00L).forEach { (currency, minor) ->
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                            Text(stringResource(currency.label), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Text(
                                if (shortAmounts) formatShort(minor, currency) else formatMoney(minor, currency),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                RowDivider()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.kyat_shown_as), style = MaterialTheme.typography.bodyMedium)
                    SegmentedChoice(
                        options = KyatLabel.entries,
                        selected = style.kyat,
                        label = { it.text },
                        onSelect = { viewModel.setAmountStyle(style.copy(kyat = it)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
                RowDivider()
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.digit_grouping), style = MaterialTheme.typography.bodyMedium)
                    SegmentedChoice(
                        options = DigitGrouping.entries,
                        selected = style.grouping,
                        label = {
                            when (it) {
                                DigitGrouping.COMMA -> "1,000,000"
                                DigitGrouping.SPACE -> "1 000 000"
                                DigitGrouping.PERIOD -> "1.000.000"
                            }
                        },
                        onSelect = { viewModel.setAmountStyle(style.copy(grouping = it)) },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
                RowDivider()
                SettingsRow(
                    title = stringResource(R.string.short_amounts),
                    subtitle = stringResource(R.string.short_amounts_hint),
                    onClick = { viewModel.setShortAmounts(!shortAmounts) },
                ) { Switch(checked = shortAmounts, onCheckedChange = null) }
                RowDivider()
                SettingsRow(
                    title = stringResource(R.string.myanmar_digits),
                    subtitle = stringResource(R.string.myanmar_digits_hint),
                    onClick = { viewModel.setAmountStyle(style.copy(myanmarDigits = !style.myanmarDigits)) },
                ) { Switch(checked = style.myanmarDigits, onCheckedChange = null) }
            }

            SectionHeader(stringResource(R.string.currency))
            SettingsCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(stringResource(R.string.show_totals_in), style = MaterialTheme.typography.bodyMedium)
                    SegmentedChoice(
                        options = Currency.entries,
                        selected = totalCurrency,
                        label = { it.name },
                        onSelect = viewModel::setTotalCurrency,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
                Currency.entries.filter { it != totalCurrency }.forEach { c ->
                    val pair = rates.pair(c, totalCurrency)
                    val settable = rates.canSet(c, totalCurrency)
                    RowDivider()
                    SettingsRow(
                        title = stringResource(c.label),
                        subtitle = if (settable) stringResource(R.string.rate_unit, pair.from.name)
                        else stringResource(R.string.set_rate_first, totalCurrency.name),
                        onClick = if (settable) ({ editingRate = c }) else null,
                    ) {
                        Text(
                            pair.value?.let { formatRate(it) + " " + pair.to.name } ?: stringResource(R.string.not_set),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (pair.value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                RowDivider()
                Text(
                    stringResource(R.string.rates_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }

            SectionHeader(stringResource(R.string.data))
            SettingsCard {
                SettingsRow(
                    title = stringResource(R.string.google_drive),
                    subtitle = driveAccount?.let { stringResource(R.string.drive_uploads_to, it) } ?: stringResource(R.string.drive_signed_out),
                    enabled = driveAccount != null,
                    onClick = { exporting = true },
                ) {
                    if (driveBusy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else if (driveAccount != null) Chevron()
                }
                RowDivider()
                SettingsRow(
                    title = stringResource(R.string.export_data),
                    subtitle = stringResource(R.string.export_data_hint),
                    onClick = { exporting = true },
                ) { Chevron() }
                RowDivider()
                SettingsRow(
                    title = stringResource(R.string.import_data),
                    subtitle = stringResource(R.string.import_data_hint),
                    onClick = { importLauncher.launch(arrayOf("application/json", "text/*", "application/octet-stream")) },
                ) { Chevron() }
                RowDivider()
                SettingsRow(
                    title = stringResource(R.string.recently_deleted),
                    subtitle = if (deletedCount > 0) pluralStringResource(R.plurals.entry_count, deletedCount, deletedCount)
                    else stringResource(R.string.recently_deleted_row_hint, DELETED_RETENTION_DAYS),
                    onClick = onOpenRecentlyDeleted,
                ) { Chevron() }
            }

            SectionHeader(stringResource(R.string.general))
            SettingsCard {
                SettingsRow(
                    title = stringResource(R.string.wallets),
                    subtitle = pluralStringResource(R.plurals.wallet_count, wallets.size, wallets.size),
                    onClick = onOpenWallets,
                ) { Chevron() }
            }

            SectionHeader(stringResource(R.string.about))
            SettingsCard {
                val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
                SettingsRow(title = stringResource(R.string.version)) {
                    Text(version, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                app.updater?.let { updater ->
                    RowDivider()
                    SettingsRow(
                        title = update?.let { stringResource(R.string.update_to, it.version) } ?: stringResource(R.string.check_updates),
                        enabled = !checkingUpdate,
                        onClick = { if (update != null) onUpdate() else checkForUpdate(updater) },
                    ) { if (checkingUpdate) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Chevron() }
                }
            }
        }
    }

    if (exporting) {
        ExportSheet(
            walletCount = wallets.size,
            entryCount = wallets.sumOf { it.entryCount },
            driveAccount = driveAccount,
            onDismiss = { exporting = false },
            onExport = { format ->
                exporting = false
                if (ExportFolder.needsPermission) {
                    formatAwaitingPermission = format
                    storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else {
                    exportToPhone(format)
                }
            },
            onUploadToDrive = { format ->
                exporting = false
                driveAccount?.let { uploadToDrive(format, it) }
            },
        )
    }

    editingRate?.let { currency ->
        RateDialog(
            pair = rates.pair(currency, totalCurrency),
            onDismiss = { editingRate = null },
            onSave = { value ->
                viewModel.setRate(currency, value)
                editingRate = null
            },
        )
    }

    pendingImport?.let { pending ->
        ImportSheet(
            pending = pending,
            onDismiss = { pendingImport = null },
            onImport = { replace ->
                pendingImport = null
                scope.launch {
                    val added = runCatching { viewModel.import(pending.backup, replace) }
                    notify(
                        added.fold(
                            { res.getQuantityString(R.plurals.imported_entries, it, it) },
                            { res.getString(R.string.import_failed) },
                        )
                    )
                }
            },
        )
    }
}

private fun exportFileName(format: BackupFormat) = "kashy-${LocalDate.now()}.${format.extension}"

private fun displayName(context: Context, uri: Uri): String =
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    } ?: uri.lastPathSegment.orEmpty()
