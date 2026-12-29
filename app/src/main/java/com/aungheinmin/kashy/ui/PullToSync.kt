package com.aungheinmin.kashy.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aungheinmin.kashy.data.SyncController
import com.aungheinmin.kashy.data.SyncStatus

/** Pulling [content] down syncs. Only a sync asked for that way shows, or reports that it failed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PullToSync(sync: SyncController?, topPadding: Dp, onFailed: () -> Unit, content: @Composable () -> Unit) {
    if (sync == null) {
        Box { content() }
        return
    }
    val status by sync.status.collectAsStateWithLifecycle()
    var pulled by remember { mutableStateOf(false) }
    LaunchedEffect(status) {
        if (status == SyncStatus.SYNCING) return@LaunchedEffect
        if (pulled && status == SyncStatus.FAILED) onFailed()
        pulled = false
    }
    val state = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = pulled,
        onRefresh = {
            sync.sync()
            pulled = sync.status.value == SyncStatus.SYNCING
        },
        state = state,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = state,
                isRefreshing = pulled,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = topPadding),
            )
        },
    ) { content() }
}
