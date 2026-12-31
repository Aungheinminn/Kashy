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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.CombinedTotal
import com.aungheinmin.kashy.ui.theme.LocalCashColors
import kotlin.math.abs
import kotlin.math.roundToInt

private val BALANCE_SIZE = 34.sp

// In ems of Roboto. The line itself can't be centered on: its height comes from the Burmese font, not from the digits.
/** How far above the baseline the middle of a digit is. */
private const val DIGIT_MIDDLE = 0.355f

/** How much higher than that the middle of an asterisk is. */
private const val ASTERISK_RISE = 0.14f

@Composable
internal fun BalanceHeader(
    state: HomeUiState,
    combined: CombinedTotal?,
    hidden: Boolean,
    onHiddenChange: (Boolean) -> Unit,
    onOpenWallets: () -> Unit,
) {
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
        // The color alone says it is negative, which a screen reader can't tell.
        val signed = formatMoney(net, state.currency)
        Row {
            AmountText(
                full = if (hidden) HIDDEN_AMOUNT else formatMoney(abs(net), state.currency),
                short = if (hidden) HIDDEN_AMOUNT else formatShort(abs(net), state.currency, SHORT_FROM_MILLION),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .alignByBaseline()
                    .graphicsLayer { translationY = if (hidden) BALANCE_SIZE.toPx() * ASTERISK_RISE else 0f }
                    .then(if (net < 0 && !hidden) Modifier.semantics { contentDescription = signed } else Modifier),
                fontSize = BALANCE_SIZE,
                fontWeight = FontWeight.Bold,
                color = when {
                    hidden || net == 0L -> MaterialTheme.colorScheme.onSurface
                    net > 0 -> cash.cashIn
                    else -> cash.cashOut
                },
            )
            val digitMiddle = with(LocalDensity.current) { (BALANCE_SIZE.toPx() * DIGIT_MIDDLE).roundToInt() }
            HideAmountsButton(hidden, onHiddenChange, Modifier.alignBy { it.measuredHeight / 2 + digitMiddle })
        }
        // With no period or type filter the net above already is the wallet balance.
        state.wallet?.takeIf { period != Period.All || state.isFiltered }?.let {
            AmountText(
                full = stringResource(R.string.wallet_balance, if (hidden) HIDDEN_AMOUNT else formatMoney(it.balance, it.currency)),
                short = stringResource(R.string.wallet_balance, if (hidden) HIDDEN_AMOUNT else formatShort(it.balance, it.currency, SHORT_FROM_MILLION)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        combined?.let { AllWalletsLine(it, hidden, onOpenWallets) }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TotalCard(
            stringResource(R.string.cash_in),
            if (hidden) HIDDEN_AMOUNT else plusIfAny(state.totalIn) + formatMoney(state.totalIn, state.currency),
            if (hidden) HIDDEN_AMOUNT else plusIfAny(state.totalIn) + formatShort(state.totalIn, state.currency, SHORT_FROM_MILLION),
            cash.cashIn, Modifier.weight(1f),
        )
        TotalCard(
            stringResource(R.string.cash_out),
            if (hidden) HIDDEN_AMOUNT else minusIfAny(state.totalOut) + formatMoney(state.totalOut, state.currency),
            if (hidden) HIDDEN_AMOUNT else minusIfAny(state.totalOut) + formatShort(state.totalOut, state.currency, SHORT_FROM_MILLION),
            cash.cashOut, Modifier.weight(1f),
        )
    }
}

@Composable
private fun HideAmountsButton(hidden: Boolean, onHiddenChange: (Boolean) -> Unit, modifier: Modifier) {
    Icon(
        if (hidden) KashyIcons.VisibilityOff else KashyIcons.Visibility,
        contentDescription = stringResource(if (hidden) R.string.show_amounts else R.string.hide_amounts),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .clip(CircleShape)
            .clickable(role = Role.Button) { onHiddenChange(!hidden) }
            .padding(8.dp)
            .size(22.dp),
    )
}

@Composable
private fun AllWalletsLine(total: CombinedTotal, hidden: Boolean, onClick: () -> Unit) {
    val amount = when {
        hidden -> HIDDEN_AMOUNT
        LocalShortAmounts.current -> approx(total) + formatShort(total.minor, total.currency)
        else -> approx(total) + formatMoney(total.minor, total.currency)
    }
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

private fun approx(total: CombinedTotal) = if (total.approximate) "≈ " else ""

private fun plusIfAny(amount: Long) = if (amount == 0L) "" else "+"

private fun minusIfAny(amount: Long) = if (amount == 0L) "" else "−"
