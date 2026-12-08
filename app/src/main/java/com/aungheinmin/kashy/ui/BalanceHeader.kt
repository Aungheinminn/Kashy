package com.aungheinmin.kashy.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.CombinedTotal
import com.aungheinmin.kashy.ui.theme.LocalCashColors

@Composable
internal fun BalanceHeader(state: HomeUiState, combined: CombinedTotal?, onOpenWallets: () -> Unit) {
    val cash = LocalCashColors.current
    val net = state.totalIn - state.totalOut
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val period = state.period
        // All time with every type is the wallet balance itself; everything else names its period and type.
        val label = if (period == Period.All && !state.isFiltered) {
            stringResource(R.string.balance)
        } else {
            stringResource(
                R.string.period_type,
                when (period) {
                    Period.All -> stringResource(R.string.all_time)
                    is Period.Year -> period.year.toString()
                    is Period.Month -> period.month.format(rememberFormatter(R.string.pattern_month_long))
                },
                stringResource(
                    when (state.typeFilter) {
                        TypeFilter.ALL -> R.string.all
                        TypeFilter.IN -> R.string.cash_in
                        TypeFilter.OUT -> R.string.cash_out
                    }
                ),
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        AmountText(
            full = formatMoney(net, state.currency),
            short = formatShort(net, state.currency, SHORT_FROM_MILLION),
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            color = if (net < 0) cash.cashOut else MaterialTheme.colorScheme.onSurface,
        )
        // With no period or type filter the net above already is the wallet balance.
        state.wallet?.takeIf { period != Period.All || state.isFiltered }?.let {
            AmountText(
                full = stringResource(R.string.wallet_balance, formatMoney(it.balance, it.currency)),
                short = stringResource(R.string.wallet_balance, formatShort(it.balance, it.currency, SHORT_FROM_MILLION)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        combined?.let { AllWalletsLine(it, onOpenWallets) }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TotalCard(
            stringResource(R.string.cash_in),
            plusIfAny(state.totalIn) + formatMoney(state.totalIn, state.currency),
            plusIfAny(state.totalIn) + formatShort(state.totalIn, state.currency, SHORT_FROM_MILLION),
            cash.cashIn, Modifier.weight(1f),
        )
        TotalCard(
            stringResource(R.string.cash_out),
            minusIfAny(state.totalOut) + formatMoney(state.totalOut, state.currency),
            minusIfAny(state.totalOut) + formatShort(state.totalOut, state.currency, SHORT_FROM_MILLION),
            cash.cashOut, Modifier.weight(1f),
        )
    }
}

@Composable
private fun AllWalletsLine(total: CombinedTotal, onClick: () -> Unit) {
    val amount = (if (total.approximate) "≈ " else "") +
        if (LocalShortAmounts.current) formatShort(total.minor, total.currency) else formatMoney(total.minor, total.currency)
    val missing = if (total.missing.isEmpty()) "" else " · " + pluralStringResource(R.plurals.not_included, total.missing.size, total.missing.size)
    Row(
        Modifier
            .padding(top = 2.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.all_wallets_total, amount) + missing,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun TotalCard(label: String, full: String, short: String, color: Color, modifier: Modifier) {
    Column(modifier.cardSurface(RoundedCornerShape(16.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(color, CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AmountText(full, short, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = color)
    }
}

private fun plusIfAny(amount: Long) = if (amount == 0L) "" else "+"

private fun minusIfAny(amount: Long) = if (amount == 0L) "" else "−"
