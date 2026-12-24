package com.example.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.BackupManager
import com.example.ui.SectionHeader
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
import com.example.ui.theme.Surface1
import com.example.ui.theme.SwType
import com.example.ui.vm.DataViewModel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val WHEN = DateTimeFormatter.ofPattern("dd MMM yyyy, h:mm a", Locale.ENGLISH)

@Composable
fun BackupScreen(vm: DataViewModel, onBack: () -> Unit) {
    val lastSaved by vm.lastSaved.collectAsStateLifecycle()
    val copies by vm.safetyCopies.collectAsStateLifecycle()
    val demo by vm.demoWorkers.collectAsStateLifecycle()
    val workerCount by vm.workerCount.collectAsStateLifecycle()
    val busy by vm.busy.collectAsStateLifecycle()

    LaunchedEffect(Unit) { vm.refresh() }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        it?.let(vm::save)
    }
    val pick = rememberBackupPicker(vm::choose)
    var confirmDemo by remember { mutableStateOf(false) }

    BackupContent(
        lastSaved = lastSaved,
        copies = copies,
        demoNames = demo.map { it.fullName },
        canAddDemo = workerCount == 0,
        busy = busy,
        onSave = { create.launch("SmartWorker-backup-${LocalDate.now()}.zip") },
        onRestore = pick,
        onCopy = vm::choose,
        onAddDemo = vm::addDemo,
        onRemoveDemo = { confirmDemo = true },
        onBack = onBack,
    )

    if (confirmDemo) {
        AlertDialog(
            onDismissRequest = { confirmDemo = false },
            title = { Text("${demo.size} demo worker hatayein?") },
            text = {
                Text(
                    demo.joinToString { it.fullName } + ".\n\nInki haziri, advance aur payroll bhi hatega. " +
                        "Aapke apne dale hue worker nahi hatenge. Pehle ek copy apne aap ban jayegi.",
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDemo = false; vm.removeDemo() }) { Text("Demo hatao", color = Coral) }
            },
            dismissButton = { TextButton(onClick = { confirmDemo = false }) { Text("Cancel") } },
        )
    }
}

/** The questions and results of a backup or restore; also used before anyone has signed in. */
@Composable
internal fun BackupDialogs(vm: DataViewModel) {
    val ready by vm.ready.collectAsStateLifecycle()
    val message by vm.message.collectAsStateLifecycle()

    ready?.let { r ->
        AlertDialog(
            onDismissRequest = vm::cancelRestore,
            title = { Text("Ye data wapas layein?") },
            text = {
                Text(
                    "${r.info.company}\n${r.info.createdAt.format(WHEN)}\n" +
                        "${r.info.workers} worker, ${r.info.attendance} haziri\n\n" +
                        "App ka abhi wala data hatkar ye aa jayega. Abhi wale data ki ek copy apne aap ban jayegi. " +
                        "Uske baad usi backup wale password se login karna hoga.",
                )
            },
            confirmButton = { TextButton(onClick = vm::restore) { Text("Haan, wapas lao") } },
            dismissButton = { TextButton(onClick = vm::cancelRestore) { Text("Cancel") } },
        )
    }
    message?.let {
        AlertDialog(
            onDismissRequest = vm::clearMessage,
            text = { Text(it) },
            confirmButton = { TextButton(onClick = vm::clearMessage) { Text("OK") } },
        )
    }
}

/** Presentation half — renders from plain state so it can be screenshotted. */
@Composable
internal fun BackupContent(
    lastSaved: LocalDateTime?,
    copies: List<BackupManager.SafetyCopy>,
    demoNames: List<String>,
    canAddDemo: Boolean,
    busy: Boolean,
    onSave: () -> Unit,
    onRestore: () -> Unit,
    onCopy: (BackupManager.SafetyCopy) -> Unit,
    onAddDemo: () -> Unit,
    onRemoveDemo: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        containerColor = Ink,
        topBar = {
            SwTopBar(
                title = "Backup",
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
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    "Aapka data sirf isi phone mein hai. Phone kho gaya ya app hata diya, to sirf backup file se wapas aayega.",
                    style = SwType.Body, color = OnDarkMuted,
                )
            }
            item {
                Text(
                    lastSaved?.let { "Aakhri backup: ${it.format(WHEN)}" } ?: "Abhi tak koi backup nahi bana.",
                    style = SwType.Title, color = if (lastSaved == null) Coral else OnDark,
                )
            }
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Flame) }
            item {
                Choice(
                    "Backup banao", "Google Drive ya phone mein ek file. Isme salary bhi hai, kisi ko mat bhejna.",
                    container = Lime, enabled = !busy, onClick = onSave,
                )
            }
            item {
                Choice("Backup wapas lao", "Pehle bani hui file chuno", enabled = !busy, onClick = onRestore)
            }

            if (copies.isNotEmpty()) {
                item { Spacer(Modifier.height(8.dp)); SectionHeader("Apne aap bani copies") }
                item {
                    Text(
                        "Kuch bhi hatane se pehle app ye copy khud banata hai. Ye bhi isi phone mein hain.",
                        style = SwType.Body, color = OnDarkMuted,
                    )
                }
                items(copies, key = { it.file.name }) { copy ->
                    Choice(
                        copy.info.createdAt.format(WHEN),
                        "${copy.info.workers} worker, ${copy.info.attendance} haziri",
                        enabled = !busy,
                    ) { onCopy(copy) }
                }
            }

            if (demoNames.isNotEmpty() || canAddDemo) {
                item { Spacer(Modifier.height(8.dp)); SectionHeader("Demo data") }
                item {
                    if (demoNames.isNotEmpty()) {
                        Choice(
                            "Demo data hatao", "${demoNames.size} demo worker hain, ye asli nahi",
                            titleColor = Coral, enabled = !busy, onClick = onRemoveDemo,
                        )
                    } else {
                        Choice("Demo data dalo", "8 banawati worker, app seekhne ke liye", enabled = !busy, onClick = onAddDemo)
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(
    title: String,
    sub: String,
    container: Color = Surface1,
    titleColor: Color? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bright = container != Surface1
    SwCard(Modifier.fillMaxWidth(), container = container, onClick = if (enabled) onClick else null) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title, style = SwType.Title, color = titleColor ?: if (bright) OnBright else OnDark)
            Spacer(Modifier.height(2.dp))
            Text(sub, style = SwType.Caption, color = if (bright) OnBright else OnDarkMuted)
        }
    }
}
