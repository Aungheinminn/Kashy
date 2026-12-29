package com.aungheinmin.kashy.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.text.format.DateFormat
import com.aungheinmin.kashy.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aungheinmin.kashy.data.SyncAgo
import com.aungheinmin.kashy.data.SyncController
import com.aungheinmin.kashy.data.SyncInfo
import com.aungheinmin.kashy.data.SyncStatus
import com.aungheinmin.kashy.data.syncAgo
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * A list with the sync line above it and pull-to-refresh around it. With [sync] null (signed out, or sync not on) it
 * is just the list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SyncRefreshBox(sync: SyncController?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    if (sync == null) {
        Box(modifier) { content() }
        return
    }
    val status by sync.status.collectAsStateWithLifecycle()
    Column(modifier) {
        SyncLine(status, onRetry = { sync.retry() })
        // Never shown as refreshing: the sync line above is the one indicator, so the pull spinner just goes away.
        PullToRefreshBox(isRefreshing = false, onRefresh = { sync.sync() }, modifier = Modifier.fillMaxWidth().weight(1f)) {
            content()
        }
    }
}

/** The line under Sync between devices in Settings, or null before the first sync when nothing is waiting either. */
@Composable
fun syncLine(info: SyncInfo): String? {
    if (info.hasChanges) return stringResource(R.string.sync_changes_waiting)
    val at = info.lastSyncAt ?: return null
    return stringResource(R.string.sync_last, timeAgo(at))
}

/** "just now", "5 min ago", then the day and time. */
@Composable
internal fun timeAgo(at: Long): String {
    val context = LocalContext.current
    // Recomposed now and then so "just now" moves on while Settings stays open.
    val now by produceState(System.currentTimeMillis(), at) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    val time = { millis: Long -> DateFormat.getTimeFormat(context).format(Date(millis)) }
    return when (val a = syncAgo(at, now, ZoneId.systemDefault())) {
        SyncAgo.JustNow -> stringResource(R.string.sync_just_now)
        is SyncAgo.Minutes -> pluralStringResource(R.plurals.sync_minutes_ago, a.minutes, a.minutes)
        is SyncAgo.Today -> stringResource(R.string.sync_today_at, time(a.at))
        is SyncAgo.Yesterday -> stringResource(R.string.sync_yesterday_at, time(a.at))
        is SyncAgo.Earlier -> {
            val locale = Locale.getDefault()
            val pattern = DateFormat.getBestDateTimePattern(locale, if (a.sameYear) "MMMd" else "yMMMd")
            stringResource(R.string.sync_date_at, SimpleDateFormat(pattern, locale).format(Date(a.at)), time(a.at))
        }
    }
}

@Composable
private fun SyncLine(status: SyncStatus, onRetry: () -> Unit) {
    // Kept while the line slides away, so it doesn't go blank first.
    var shown by remember { mutableStateOf(status) }
    if (status != SyncStatus.IDLE) shown = status
    AnimatedVisibility(visible = status != SyncStatus.IDLE) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val style = MaterialTheme.typography.bodySmall
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            when (shown) {
                SyncStatus.SYNCING -> {
                    CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = color)
                    Text(stringResource(R.string.syncing), style = style, color = color, modifier = Modifier.padding(start = 8.dp))
                }
                SyncStatus.SYNCED -> Text(stringResource(R.string.synced_line), style = style, color = color)
                SyncStatus.FAILED -> {
                    Text(stringResource(R.string.sync_failed), style = style, color = color)
                    TextButton(onClick = onRetry) { Text(stringResource(R.string.retry), style = style) }
                }
                SyncStatus.IDLE -> {}
            }
        }
    }
}
