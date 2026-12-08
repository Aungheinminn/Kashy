package com.aungheinmin.kashy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.aungheinmin.kashy.R

@Composable
internal fun HomeTopBar(
    state: HomeUiState,
    onSelectWallet: (Long) -> Unit,
    onOpenWallets: () -> Unit,
    onCreateWallet: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var walletMenu by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.background) {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                Row(
                    Modifier
                        .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
                        .clickable { walletMenu = true }
                        .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    state.wallet?.let { WalletIcon(it.emoji, it.currency, size = 22.dp) }
                    Spacer(Modifier.width(6.dp))
                    Text(state.wallet?.name ?: stringResource(R.string.wallet), style = MaterialTheme.typography.titleSmall)
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.switch_wallet))
                }
                DropdownMenu(
                    expanded = walletMenu,
                    onDismissRequest = { walletMenu = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    tonalElevation = 0.dp,
                ) {
                    state.wallets.forEach { w ->
                        DropdownMenuItem(
                            leadingIcon = { WalletIcon(w.emoji, w.currency, size = 28.dp) },
                            text = { Text(w.name) },
                            trailingIcon = { Text(w.currency.name, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                            onClick = {
                                onSelectWallet(w.id)
                                walletMenu = false
                            },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.new_wallet)) },
                        leadingIcon = { Icon(Icons.Filled.Add, null) },
                        onClick = {
                            walletMenu = false
                            onCreateWallet()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.all_wallets)) },
                        onClick = {
                            walletMenu = false
                            onOpenWallets()
                        },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.settings))
            }
        }
    }
}

@Composable
internal fun SelectionTopBar(count: Int, allSelected: Boolean, onClose: () -> Unit, onSelectAll: () -> Unit, onDelete: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.clear_selection)) }
            Text(
                pluralStringResource(R.plurals.selected_count, count, count),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            IconButton(onClick = onSelectAll) {
                Icon(
                    KashyIcons.SelectAll,
                    contentDescription = stringResource(R.string.select_all),
                    tint = if (allSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
            }
        }
    }
}
