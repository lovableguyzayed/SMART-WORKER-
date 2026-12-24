package com.example.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.PayTypes
import com.example.data.model.User
import com.example.data.repo.AttendanceRepository
import com.example.ui.EmptyState
import com.example.ui.SwCard
import com.example.ui.SwTopBar
import com.example.ui.collectAsStateLifecycle
import com.example.ui.theme.Coral
import com.example.ui.theme.Flame
import com.example.ui.theme.Ink
import com.example.ui.theme.Lime
import com.example.ui.theme.OnBright
import com.example.ui.theme.OnDark
import com.example.ui.theme.OnDarkMuted
import com.example.ui.theme.Sun
import com.example.ui.theme.Surface2
import com.example.ui.theme.Surface3
import com.example.ui.theme.SwType
import com.example.ui.vm.MissingCheckout
import com.example.ui.vm.MissingCheckoutViewModel
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/** Past days where nobody pressed "Gaya". Until fixed, that day's pay is a guess. */
@Composable
fun MissingCheckoutScreen(vm: MissingCheckoutViewModel, user: User, onBack: () -> Unit) {
    val entries by vm.entries.collectAsStateLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var open by remember { mutableStateOf<MissingCheckout?>(null) }
    var confirmAll by remember { mutableStateOf(false) }

    fun show(result: AttendanceRepository.MarkResult) {
        val undo = (result as? AttendanceRepository.MarkResult.Ok)?.undo
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val tapped = snackbar.showSnackbar(
                result.text,
                actionLabel = if (undo != null) "Undo" else null,
                duration = SnackbarDuration.Long,
            )
            if (undo != null && tapped == SnackbarResult.ActionPerformed) {
                vm.undo(user, undo) { message -> scope.launch { snackbar.showSnackbar(message) } }
            }
        }
    }

    MissingCheckoutContent(
        entries = entries,
        isAdmin = user.isAdmin,
        snackbar = snackbar,
        onOpen = { open = it },
        onCloseAll = { confirmAll = true },
        onBack = onBack,
    )

    open?.let { entry ->
        AttendanceDialog(
            worker = entry.worker,
            record = entry.record,
            date = entry.record.date,
            isAdmin = user.isAdmin,
            onDismiss = { open = null },
            onAction = { action ->
                vm.act(user, entry, action, ::show)
                open = null
            },
        )
    }

    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            containerColor = Surface2,
            titleContentColor = OnDark,
            textContentColor = OnDarkMuted,
            title = { Text("Sab shift ke time par gaye?") },
            text = {
                Text(
                    "Every entry below gets its worker's shift end as the leaving time, and that day's pay is " +
                        "calculated from it. Hourly workers are left for you to fill in. You can undo this.",
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.closeAll(user, ::show); confirmAll = false }) { Text("Confirm", color = Lime) }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel", color = OnDarkMuted) } },
        )
    }
}

/** Presentation half — renders from plain state so it can be screenshotted. */
@Composable
internal fun MissingCheckoutContent(
    entries: List<MissingCheckout>?,
    isAdmin: Boolean,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    onOpen: (MissingCheckout) -> Unit,
    onCloseAll: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        containerColor = Ink,
        snackbarHost = {
            SnackbarHost(snackbar) { data ->
                Snackbar(data, containerColor = Surface3, contentColor = OnDark, actionColor = Lime)
            }
        },
        topBar = {
            SwTopBar(
                title = "Gaya baaki",
                leading = {
                    Box(
                        Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onBack),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = OnDark, modifier = Modifier.size(24.dp))
                    }
                },
            )
        },
    ) { padding ->
        if (entries == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Flame)
            }
            return@Scaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (entries.isEmpty()) {
                item {
                    EmptyState(Icons.Filled.DoneAll, "Sab poora hai", "Every past day has a leaving time.")
                }
                return@LazyColumn
            }
            item {
                Text(
                    "Came on these days, but no leaving time was recorded. " +
                        (if (isAdmin) "Daily workers are being paid a full day, hourly workers nothing. " else "") +
                        "Tap a name to set the time.",
                    style = SwType.Body, color = OnDarkMuted,
                )
            }
            if (isAdmin && entries.any { it.worker.payType != PayTypes.HOURLY }) {
                item {
                    SwCard(Modifier.fillMaxWidth(), container = Sun, onClick = onCloseAll) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("Sab shift ke time par gaye", style = SwType.Title, color = OnBright)
                            Text("Mark all out at shift end", style = SwType.Caption, color = OnBright)
                        }
                    }
                }
            }
            items(entries, key = { it.record.id }) { entry -> EntryRow(entry, showPay = isAdmin) { onOpen(entry) } }
        }
    }
}

@Composable
private fun EntryRow(entry: MissingCheckout, showPay: Boolean, onClick: () -> Unit) {
    val hourly = entry.worker.payType == PayTypes.HOURLY
    SwCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.fillMaxWidth().padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(5.dp).height(66.dp).background(if (hourly) Coral else Sun))
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f).padding(vertical = 13.dp)) {
                Text(
                    entry.worker.fullName, style = SwType.Title.copy(fontSize = 15.sp), color = OnDark,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${entry.record.date.format(DateTimeFormatter.ofPattern("EEE, dd MMM"))}  ·  ${dayLine(entry.record)}",
                    style = SwType.Caption, color = OnDarkMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (showPay) Text(
                if (hourly) "Pay ₹0" else "Full day",
                style = SwType.Caption, color = if (hourly) Coral else Sun,
            )
        }
    }
}
