package com.example.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.HowToReg
import androidx.compose.material.icons.filled.ManageAccounts
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PersonOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AttendanceRecord
import com.example.data.model.PayTypes
import com.example.data.model.Project
import com.example.data.model.ProjectAssignment
import com.example.data.model.Site
import com.example.data.model.TxnTypes
import com.example.data.model.User
import com.example.data.model.WorkTask
import com.example.data.model.Worker
import com.example.data.model.WorkerModification
import com.example.data.model.WorkerTransaction
import com.example.data.repo.AttendanceRepository
import com.example.data.repo.PayrollRepository
import com.example.ui.CardBorder
import com.example.ui.LocalAppContainer
import com.example.ui.StatusPill
import com.example.ui.SwCard
import com.example.ui.SwDateField
import com.example.ui.SwFormDropdown
import com.example.ui.SwFormField
import com.example.ui.SwTopBar
import com.example.ui.collectAsStateLifecycle
import com.example.ui.contentColorsFor
import com.example.ui.theme.BackgroundColor
import com.example.ui.theme.CardBackground
import com.example.ui.theme.Coral
import com.example.ui.theme.Danger
import com.example.ui.theme.Flame
import com.example.ui.theme.Hairline
import com.example.ui.theme.Ink
import com.example.ui.theme.Lime
import com.example.ui.theme.Navy
import com.example.ui.theme.OnDark
import com.example.ui.theme.OnDarkFaint
import com.example.ui.theme.OnDarkMuted
import com.example.ui.theme.PrimaryBlue
import com.example.ui.theme.Purple
import com.example.ui.theme.SubtleDivider
import com.example.ui.theme.Success
import com.example.ui.theme.Surface3
import com.example.ui.theme.SwType
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.Volt
import com.example.ui.theme.Warning
import com.example.ui.vm.WorkerAdminViewModel
import com.example.util.LocalImage
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import com.example.data.repo.AttendanceAction

@Composable
fun SmartWorkerWorkerDetailsScreen(
    workerId: Long,
    user: User,
    adminVm: WorkerAdminViewModel,
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onOpenReport: (Long) -> Unit,
    onOpenIdCard: (Long) -> Unit,
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val worker by remember(workerId) { container.workerRepository.worker(workerId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val recentAttendance by remember(workerId) {
        if (workerId > 0) container.attendanceRepository.recentForWorker(workerId, 10) else flowOf(emptyList())
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val recentTxns by remember(workerId) {
        if (workerId > 0) container.catalogRepository.recentTransactionsForWorker(workerId, 10) else flowOf(emptyList())
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    LaunchedEffect(workerId) { adminVm.setWorker(workerId) }

    // This month's payroll slip powers the attendance-summary and leave cards.
    val slip by produceState<PayrollRepository.PayrollRow?>(
        initialValue = null, workerId, worker, recentAttendance, recentTxns,
    ) {
        val target = worker ?: return@produceState
        if (!user.isAdmin) return@produceState
        val ym = YearMonth.now()
        value = runCatching { container.payrollRepository.slip(target, ym.monthValue, ym.year) }.getOrNull()
    }
    val assignments by adminVm.assignments.collectAsStateLifecycle()
    val modifications by adminVm.modifications.collectAsStateLifecycle()
    val sites by adminVm.sites.collectAsStateLifecycle()
    val projects by adminVm.projects.collectAsStateLifecycle()
    val tasks by adminVm.tasks.collectAsStateLifecycle()

    // assign | promote | leave | deactivate | payment | advance
    var dialog by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }

    var undo by remember { mutableStateOf<AttendanceRepository.Undo?>(null) }
    val today by container.dayClock.today.collectAsStateLifecycle()

    fun act(w: Worker, date: LocalDate, action: AttendanceAction) {
        scope.launch {
            val r = container.attendanceRepository.act(user, w, date, action)
            undo = (r as? AttendanceRepository.MarkResult.Ok)?.undo
            toast = r.text
        }
    }

    fun saveTxn(w: Worker, type: String, amount: Double, description: String) {
        scope.launch {
            val err = container.catalogRepository.saveTransaction(
                WorkerTransaction(workerId = w.id, txnType = type, amount = amount, date = LocalDate.now(), description = description),
            )
            toast = err ?: "Saved. Payroll updates automatically."
        }
    }

    WorkerDetailsContent(
        worker = worker,
        user = user,
        slip = slip,
        assignments = assignments,
        modifications = modifications,
        sites = sites,
        projects = projects,
        tasks = tasks,
        recentAttendance = recentAttendance,
        recentTxns = recentTxns,
        onBack = onBack,
        onEdit = onEdit,
        onOpenReport = onOpenReport,
        onOpenIdCard = onOpenIdCard,
        onCall = { dial(context, it.phone) },
        onMarkPresent = { dialog = "attendance" },
        onDialog = { dialog = it },
        onEndAssignment = { id -> adminVm.endAssignment(id) { msg -> toast = msg } },
    )

    worker?.let { w ->
        // ── Dialogs ─────────────────────────────────────────────────────────
        when (dialog) {
            "attendance" -> AttendanceDialog(
                worker = w,
                record = recentAttendance.firstOrNull { it.date == today },
                date = today,
                isAdmin = user.isAdmin,
                onDismiss = { dialog = null },
                onAction = { action -> act(w, today, action); dialog = null },
            )
            "payment" -> TxnQuickDialog(
                title = "Add Payment",
                hint = "An earning added to this worker's payroll.",
                types = TxnTypes.EARNINGS,
                onDismiss = { dialog = null },
                onSave = { type, amt, desc -> saveTxn(w, type, amt, desc); dialog = null },
            )
            "advance" -> TxnQuickDialog(
                title = "Add Advance",
                hint = "A deduction recovered from this worker's payroll.",
                types = TxnTypes.DEDUCTIONS,
                onDismiss = { dialog = null },
                onSave = { type, amt, desc -> saveTxn(w, type, amt, desc); dialog = null },
            )
            "assign" -> AssignDialog(
                sites = sites.map { it.id to it.name },
                projects = projects.map { it.id to it.name },
                tasks = tasks.map { it.id to it.name },
                onDismiss = { dialog = null },
                onSave = { p, s, t, d, n ->
                    adminVm.assign(p, s, t, d, n) { toast = it }
                    dialog = null
                },
            )
            "promote" -> PromoteDialog(
                current = w,
                onDismiss = { dialog = null },
                onSave = { pos, rate, desc ->
                    adminVm.promote(pos, rate, desc) { toast = it }
                    dialog = null
                },
            )
            "leave" -> LeaveAdjustDialog(
                onDismiss = { dialog = null },
                onSave = { days, reason ->
                    adminVm.adjustLeave(days, reason) { toast = it }
                    dialog = null
                },
            )
            "deactivate" -> AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(if (w.status == "active") "Deactivate ${w.fullName}?" else "Reactivate ${w.fullName}?") },
                text = {
                    Text(
                        if (w.status == "active")
                            "They will disappear from attendance and payroll. History is kept and they can be reactivated."
                        else "They will appear again in attendance and payroll runs."
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        adminVm.toggleActive { toast = it }
                        dialog = null
                    }) { Text("Confirm", color = if (w.status == "active") Danger else Success) }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
            )
        }

        toast?.let {
            AlertDialog(
                onDismissRequest = { toast = null; undo = null },
                confirmButton = { TextButton(onClick = { toast = null; undo = null }) { Text("OK") } },
                dismissButton = {
                    undo?.let { u ->
                        TextButton(onClick = {
                            undo = null
                            scope.launch { toast = container.attendanceRepository.undo(user, u) }
                        }) { Text("Undo", color = Lime) }
                    }
                },
                text = { Text(it) },
            )
        }
    }
}

/**
 * Worker Details presentation half — state in, callbacks out, so it renders
 * from fixtures instead of a live database.
 */
@Composable
internal fun WorkerDetailsContent(
    worker: Worker?,
    user: User,
    slip: PayrollRepository.PayrollRow?,
    assignments: List<ProjectAssignment>,
    modifications: List<WorkerModification>,
    sites: List<Site>,
    projects: List<Project>,
    tasks: List<WorkTask>,
    recentAttendance: List<AttendanceRecord>,
    recentTxns: List<WorkerTransaction>,
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onOpenReport: (Long) -> Unit,
    onOpenIdCard: (Long) -> Unit,
    onCall: (Worker) -> Unit,
    onMarkPresent: (Worker) -> Unit,
    onDialog: (String) -> Unit,
    onEndAssignment: (Long) -> Unit,
) {
    var showMore by remember { mutableStateOf(false) }
    val dateFmt = DateTimeFormatter.ofPattern("dd MMM yyyy")

    Scaffold(
        containerColor = Ink,
        topBar = {
            SwTopBar(
                title = "Worker Details",
                leading = {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Navy,
                        modifier = Modifier.size(24.dp).clickable(onClick = onBack),
                    )
                },
            )
        },
    ) { padding ->
        val w = worker
        if (w == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = PrimaryBlue)
            }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { ProfileHeader(w, onCall = { onCall(w) }) }

            // Quick action grid (3 × 2) — admin only, per Flask worker_profile action bar.
            if (user.isAdmin) {
                item {
                    Column {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionTile("Mark\nAttendance", Icons.Filled.HowToReg, Success, Modifier.weight(1f)) { onMarkPresent(w) }
                            ActionTile("Add\nPayment", Icons.Filled.Payments, PrimaryBlue, Modifier.weight(1f)) { onDialog("payment") }
                            ActionTile("Add\nAdvance", Icons.Filled.AccountBalanceWallet, Warning, Modifier.weight(1f)) { onDialog("advance") }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionTile("Documents\n/ ID Card", Icons.Filled.Badge, Purple, Modifier.weight(1f)) { onOpenIdCard(w.id) }
                            ActionTile("Edit\nWorker", Icons.Filled.ManageAccounts, Navy, Modifier.weight(1f)) { onEdit(w.id) }
                            ActionTile("More", Icons.Filled.MoreHoriz, TextSecondary, Modifier.weight(1f)) { showMore = !showMore }
                        }
                        if (showMore) {
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ActionTile("Assign\nProject", Icons.AutoMirrored.Filled.Assignment, Purple, Modifier.weight(1f)) { onDialog("assign") }
                                ActionTile("Promote /\nRate", Icons.AutoMirrored.Filled.TrendingUp, Success, Modifier.weight(1f)) { onDialog("promote") }
                                ActionTile("Adjust\nLeave", Icons.Filled.EventAvailable, Warning, Modifier.weight(1f)) { onDialog("leave") }
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ActionTile("Full\nReport", Icons.Filled.Description, Navy, Modifier.weight(1f)) { onOpenReport(w.id) }
                                ActionTile(
                                    if (w.status == "active") "Deactivate" else "Reactivate",
                                    Icons.Filled.PersonOff, Danger, Modifier.weight(1f),
                                ) { onDialog("deactivate") }
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            // This month's attendance + leave ledger (web app parity).
            slip?.takeIf { user.isAdmin }?.let { s ->
                item {
                    DetailsSection("Attendance Summary — ${YearMonth.now().format(DateTimeFormatter.ofPattern("MMMM yyyy"))}") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MiniStat("Present", s.attendance.presentDays, Success, Modifier.weight(1f))
                            MiniStat("Absent", s.attendance.absentDays, Danger, Modifier.weight(1f))
                            MiniStat("Late", s.attendance.lateDays, Warning, Modifier.weight(1f))
                            MiniStat("Leave", s.attendance.leaveDays, Purple, Modifier.weight(1f))
                            MiniStat("Paid", s.pay.paidDays, Volt, Modifier.weight(1f))
                        }
                    }
                }
                s.pay.leaveBalance?.let { lb ->
                    item {
                        DetailsSection("Leave Balance (since joining)") {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MiniStatText("Quota/mo", lb.monthlyQuota.toString(), Modifier.weight(1f))
                                MiniStatText("Carried", "%.1f".format(lb.balanceBefore), Modifier.weight(1f))
                                MiniStatText("Used", lb.usedThisMonth.toString(), Modifier.weight(1f))
                                MiniStatText("Remaining", "%.1f".format(lb.balanceAfter), Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            item { InfoCard("Personal Information", workerInfoRows(w)) }
            item { InfoCard("Work Information", jobRows(w, showPay = user.isAdmin)) }
            if (user.isAdmin) item { InfoCard("Payment Information", paymentRows(w)) }

            // Assignments (current + history)
            item {
                DetailsSection("Assignments") {
                    if (assignments.isEmpty()) {
                        Text("Not assigned to any site or project yet.", fontSize = 13.sp, color = TextSecondary)
                    } else {
                        assignments.forEach { a ->
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    val project = projects.firstOrNull { it.id == a.projectId }?.name
                                    val site = sites.firstOrNull { it.id == a.siteId }?.name
                                    val task = tasks.firstOrNull { it.id == a.taskId }?.name
                                    Text(
                                        listOfNotNull(project, site).joinToString(" @ ").ifBlank { "—" },
                                        fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Navy,
                                    )
                                    Text(
                                        buildString {
                                            append(a.startDate.format(dateFmt))
                                            append(" → ")
                                            append(a.endDate?.format(dateFmt) ?: "ongoing")
                                            if (task != null) append(" • $task")
                                        },
                                        fontSize = 11.sp, color = TextSecondary,
                                    )
                                }
                                StatusPill(
                                    a.status.replaceFirstChar { it.uppercase() },
                                    when (a.status) { "active" -> Success; "transferred" -> Warning; else -> TextSecondary },
                                )
                                if (user.isAdmin && a.status == "active") {
                                    Spacer(Modifier.size(6.dp))
                                    Text(
                                        "End",
                                        fontSize = 12.sp, color = Danger, fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clickable { onEndAssignment(a.id) }
                                            .padding(6.dp),
                                    )
                                }
                            }
                            HorizontalDivider(color = SubtleDivider)
                        }
                    }
                }
            }

            // Modification / promotion history (permanent audit log)
            if (user.isAdmin && modifications.isNotEmpty()) {
                item {
                    DetailsSection("Change History") {
                        modifications.take(15).forEach { m ->
                            Column(Modifier.padding(vertical = 5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(
                                        m.modType.replace('_', ' ').replaceFirstChar { it.uppercase() },
                                        when (m.modType) {
                                            "promotion" -> Success
                                            "salary_change" -> PrimaryBlue
                                            "leave_grant" -> Warning
                                            else -> TextSecondary
                                        },
                                    )
                                    Spacer(Modifier.size(8.dp))
                                    Text(
                                        m.createdAt.toLocalDate().format(dateFmt),
                                        fontSize = 11.sp, color = TextSecondary,
                                    )
                                }
                                if (m.fieldName != null) {
                                    Text(
                                        "${m.fieldName}: ${m.oldValue ?: "—"} → ${m.newValue ?: "—"}",
                                        fontSize = 12.sp, color = Navy,
                                    )
                                }
                                m.description?.takeIf { it.isNotBlank() }?.let {
                                    Text(it, fontSize = 12.sp, color = TextSecondary)
                                }
                            }
                            HorizontalDivider(color = SubtleDivider)
                        }
                    }
                }
            }

            item {
                DetailsSection("Recent Attendance") {
                    if (recentAttendance.isEmpty()) {
                        Text("No attendance records yet.", fontSize = 13.sp, color = TextSecondary)
                    } else {
                        recentAttendance.forEach { r -> AttendanceMiniRow(r, dateFmt) }
                    }
                }
            }

            if (user.isAdmin && recentTxns.isNotEmpty()) {
                item {
                    DetailsSection("Recent Transactions") {
                        recentTxns.forEach { t -> TxnMiniRow(t, dateFmt) }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

// ── Pieces ───────────────────────────────────────────────────────────────────

@Composable
private fun ActionTile(
    label: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    // 78dp left roughly one line of room after the icon well, so two-line
    // labels ("Mark\nAttendance", "Add\nPayment") ellipsised to "Mark…" and
    // two indistinguishable "Add…" tiles.
    SwCard(modifier.height(94.dp), onClick = onClick) {
        Column(
            Modifier.fillMaxSize().padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(11.dp)).background(tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, tint = tint, modifier = Modifier.size(17.dp)) }
            Spacer(Modifier.height(6.dp))
            Text(
                label, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold, color = OnDark,
                textAlign = TextAlign.Center, lineHeight = 12.sp, maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DetailsSection(title: String, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    SwCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title.uppercase(), style = SwType.Label, color = OnDarkMuted)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun TxnQuickDialog(
    title: String,
    hint: String,
    types: List<String>,
    onDismiss: () -> Unit,
    onSave: (String, Double, String) -> Unit,
) {
    var type by remember { mutableStateOf(types.first()) }
    var amount by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(hint, fontSize = 12.sp, color = TextSecondary)
                SwFormDropdown(
                    "Type",
                    TxnTypes.LABELS[type] ?: type,
                    types.map { TxnTypes.LABELS[it] ?: it },
                ) { chosen -> type = types.firstOrNull { (TxnTypes.LABELS[it] ?: it) == chosen } ?: type }
                SwFormField("Amount (₹)", amount, keyboardType = KeyboardType.Decimal) { amount = it }
                SwFormField("Description (optional)", desc) { desc = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { amount.toDoubleOrNull()?.let { onSave(type, it, desc) } }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AssignDialog(
    sites: List<Pair<Long, String>>,
    projects: List<Pair<Long, String>>,
    tasks: List<Pair<Long, String>>,
    onDismiss: () -> Unit,
    onSave: (Long?, Long?, Long?, LocalDate, String) -> Unit,
) {
    var projectId by remember { mutableStateOf<Long?>(null) }
    var siteId by remember { mutableStateOf<Long?>(null) }
    var taskId by remember { mutableStateOf<Long?>(null) }
    var start by remember { mutableStateOf<LocalDate?>(LocalDate.now()) }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Assign / Transfer") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Saving closes any current active assignment (transfer).",
                    fontSize = 12.sp, color = TextSecondary,
                )
                SwFormDropdown(
                    "Project", projects.firstOrNull { it.first == projectId }?.second ?: "None",
                    listOf("None") + projects.map { it.second },
                ) { chosen -> projectId = projects.firstOrNull { it.second == chosen }?.first }
                SwFormDropdown(
                    "Site", sites.firstOrNull { it.first == siteId }?.second ?: "None",
                    listOf("None") + sites.map { it.second },
                ) { chosen -> siteId = sites.firstOrNull { it.second == chosen }?.first }
                SwFormDropdown(
                    "Task", tasks.firstOrNull { it.first == taskId }?.second ?: "None",
                    listOf("None") + tasks.map { it.second },
                ) { chosen -> taskId = tasks.firstOrNull { it.second == chosen }?.first }
                SwDateField("Start date", start) { start = it }
                SwFormField("Notes", notes) { notes = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { start?.let { onSave(projectId, siteId, taskId, it, notes) } }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PromoteDialog(
    current: Worker,
    onDismiss: () -> Unit,
    onSave: (String?, Double?, String?) -> Unit,
) {
    var position by remember { mutableStateOf("") }
    var rate by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    val rateLabel = when (current.payType) {
        PayTypes.MONTHLY -> "New monthly salary (₹)"
        PayTypes.DAILY -> "New daily rate (₹)"
        PayTypes.HOURLY -> "New hourly rate (₹)"
        else -> "New project rate (₹)"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Promotion / Rate Change") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Current: ${current.position} — recorded permanently in change history.",
                    fontSize = 12.sp, color = TextSecondary,
                )
                SwFormField("New designation (blank = keep)", position) { position = it }
                SwFormField(
                    "$rateLabel (blank = keep)", rate,
                    keyboardType = KeyboardType.Decimal,
                ) { rate = it }
                SwFormField("Reason / notes", desc) { desc = it }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(position.ifBlank { null }, rate.toDoubleOrNull(), desc.ifBlank { null })
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun LeaveAdjustDialog(onDismiss: () -> Unit, onSave: (Double, String) -> Unit) {
    var days by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adjust Leave Balance") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Positive credits extra leave days; negative debits the balance. Applied in the payroll leave ledger.",
                    fontSize = 12.sp, color = TextSecondary,
                )
                SwFormField(
                    "Days (e.g. 2 or -1.5)", days,
                    keyboardType = KeyboardType.Decimal,
                ) { days = it }
                SwFormField("Reason", reason) { reason = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { days.toDoubleOrNull()?.let { onSave(it, reason) } }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ProfileHeader(w: Worker, onCall: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        elevation = CardDefaults.cardElevation(0.dp),
        border = CardBorder,
    ) {
        val accent = accentFor(w.workerCode.ifBlank { w.fullName })
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(accent),
                contentAlignment = Alignment.Center,
            ) {
                LocalImage(
                    path = w.profileImage,
                    contentDescription = "Photo of ${w.fullName}",
                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)),
                ) {
                    Text(
                        w.fullName.take(1).uppercase(),
                        color = contentColorsFor(accent).first,
                        fontSize = 25.sp, fontWeight = FontWeight.Bold,
                    )
                }
            }
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        w.fullName, style = SwType.Title.copy(fontSize = 17.sp), color = OnDark,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.size(8.dp))
                    StatusPill(if (w.status == "active") "Active" else "Inactive", if (w.status == "active") Lime else OnDarkFaint)
                }
                Spacer(Modifier.size(3.dp))
                Text("${w.workerCode}  ·  ${w.position}", style = SwType.Caption, color = OnDarkMuted)
                if (w.phone.isNotBlank()) {
                    Spacer(Modifier.size(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Call, "Call ${w.fullName}", tint = Flame, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.size(5.dp))
                        Text(w.phone, style = SwType.Caption, color = Flame)
                    }
                }
            }
            if (w.phone.isNotBlank()) {
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(Surface3).clickable(onClick = onCall),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.Call, "Call", tint = Flame, modifier = Modifier.size(19.dp)) }
            }
        }
    }
}

@Composable
private fun MiniStat(label: String, value: Int, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(15.dp)).background(color.copy(alpha = 0.15f)).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value.toString(), style = SwType.StatSmall.copy(fontSize = 19.sp), color = color)
        Text(label, fontSize = 10.sp, color = color, maxLines = 1)
    }
}

@Composable
private fun MiniStatText(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(15.dp)).background(Surface3).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = SwType.StatSmall.copy(fontSize = 17.sp), color = OnDark)
        Text(label, fontSize = 10.sp, color = OnDarkMuted, maxLines = 1)
    }
}

/** Pay policy detail — the web profile's "Payment Information" card. */
private fun paymentRows(w: Worker): List<Pair<String, String>> = buildList {
    add("Pay Type" to w.payType.replaceFirstChar { it.uppercase() })
    when (w.payType) {
        PayTypes.DAILY -> add("Daily Rate" to "₹${(w.dailyRate ?: 0.0).toInt()}")
        PayTypes.MONTHLY -> {
            add("Monthly Salary" to "₹${(w.monthlySalary ?: 0.0).toInt()}")
            add("Working Days / month" to w.monthlyWorkingDays.toString())
        }
        PayTypes.HOURLY -> {
            add("Hourly Rate" to "₹${(w.hourlyRate ?: 0.0).toInt()}")
            add("Standard Hours / day" to w.standardWorkingHours.toString())
        }
        else -> add("Project Rate" to (w.projectRate?.let { "₹${it.toInt()}" } ?: "—"))
    }
    add("Overtime" to if (w.overtimeEnabled) "₹${(w.overtimeRate ?: 0.0).toInt()} per ${w.overtimeType}" else "Disabled")
    add(
        "Late Policy" to
            if (w.latePolicyEnabled) "₹${(w.lateDeductionPerUnit ?: 0.0).toInt()} per ${w.lateDeductionType} · ${w.lateGraceMinutes}m grace"
            else "Disabled",
    )
    add("Leave Quota" to if (w.leavePolicyEnabled) "${w.allowedLeavesPerMonth} day(s) / month" else "Disabled")
    if (w.closureExtraPayEnabled) add("Closure Extra" to "${w.closureExtraPercentage.toInt()}%")
}

private fun workerInfoRows(w: Worker): List<Pair<String, String>> = listOf(
    "Worker ID" to w.workerCode,
    "Phone" to w.phone.ifBlank { "—" },
    "Email" to w.email.ifBlank { "—" },
    "Address" to w.address.ifBlank { "—" },
    "Department" to w.department,
    "Status" to if (w.status == "active") "Active" else "Inactive",
)

private fun jobRows(w: Worker, showPay: Boolean): List<Pair<String, String>> {
    val rate = when (w.payType) {
        PayTypes.DAILY -> "₹${w.dailyRate?.toInt() ?: 0} / day"
        PayTypes.MONTHLY -> "₹${w.monthlySalary?.toInt() ?: 0} / month"
        PayTypes.HOURLY -> "₹${w.hourlyRate?.toInt() ?: 0} / hour"
        else -> "₹${w.projectRate?.toInt() ?: 0} / project"
    }
    return buildList {
        add("Work Type" to w.employeeType)
        add("Position" to w.position)
        if (showPay) {
            add("Pay Type" to w.payType.replaceFirstChar { it.uppercase() })
            add("Pay Rate" to rate)
        }
        add("Joining Date" to w.joinDate.format(DateTimeFormatter.ofPattern("dd MMM yyyy")))
        if (showPay) add("Overtime" to if (w.overtimeEnabled) "Enabled" else "Disabled")
    }
}

@Composable
private fun InfoCard(title: String, rows: List<Pair<String, String>>) {
    SwCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(title.uppercase(), style = SwType.Label, color = OnDarkMuted)
            Spacer(Modifier.height(6.dp))
            rows.forEachIndexed { i, (label, value) ->
                Row(
                    Modifier.fillMaxWidth().height(42.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = SwType.Body.copy(fontSize = 13.sp), color = OnDarkMuted)
                    Text(
                        value, style = SwType.Title.copy(fontSize = 13.5.sp), color = OnDark,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (i < rows.lastIndex) HorizontalDivider(color = Hairline)
            }
        }
    }
}

@Composable
private fun AttendanceMiniRow(r: AttendanceRecord, fmt: DateTimeFormatter) {
    Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(r.date.format(fmt), style = SwType.Body.copy(fontSize = 13.sp), color = OnDark)
        StatusPill(r.status.replaceFirstChar { it.uppercase() }, statusAccent(r.status))
    }
}

@Composable
private fun TxnMiniRow(t: WorkerTransaction, fmt: DateTimeFormatter) {
    Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(
            "${com.example.data.model.TxnTypes.LABELS[t.txnType] ?: t.txnType}  ·  ${t.date.format(fmt)}",
            style = SwType.Body.copy(fontSize = 13.sp), color = OnDark,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            "${if (t.isEarning) "+" else "\u2212"}\u20B9${"%,.0f".format(t.amount)}",
            style = SwType.Title.copy(fontSize = 13.5.sp),
            color = if (t.isEarning) Lime else Coral,
        )
    }
}

private fun dial(context: Context, phone: String) {
    if (phone.isBlank()) return
    runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone"))) }
}
