package com.example.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.TxnTypes
import com.example.data.model.WorkerTransaction
import com.example.ui.CardBorder
import com.example.ui.EmptyState
import com.example.ui.StatusPill
import com.example.ui.SwCard
import com.example.ui.collectAsStateLifecycle
import com.example.ui.contentColorsFor
import com.example.ui.theme.BackgroundColor
import com.example.ui.theme.CardBackground
import com.example.ui.theme.Coral
import com.example.ui.theme.Danger
import com.example.ui.theme.DividerColor
import com.example.ui.theme.Flame
import com.example.ui.theme.Ink
import com.example.ui.theme.Lime
import com.example.ui.theme.Navy
import com.example.ui.theme.OnDark
import com.example.ui.theme.OnDarkFaint
import com.example.ui.theme.OnDarkMuted
import com.example.ui.theme.PrimaryBlue
import com.example.ui.theme.Success
import com.example.ui.theme.SwType
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.White
import com.example.ui.vm.TransactionsViewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import com.example.data.model.Worker
import com.example.ui.SwDateField
import com.example.ui.SwFormField
import com.example.ui.theme.Surface3
import java.time.YearMonth
import kotlinx.coroutines.launch
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(vm: TransactionsViewModel, onBack: () -> Unit) {
    val txns by vm.currentTransactions.collectAsStateLifecycle()
    val period by vm.period.collectAsStateLifecycle()
    val workers by vm.workers.collectAsStateLifecycle()
    val totals by vm.totals.collectAsStateLifecycle()
    val today by vm.today.collectAsStateLifecycle()
    var showAdd by remember { mutableStateOf(false) }
    var toggling by remember { mutableStateOf<WorkerTransaction?>(null) }
    val names = remember(workers) { workers.associate { it.id to it.fullName } }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val fmt = DateTimeFormatter.ofPattern("MMMM yyyy")
    val dateFmt = DateTimeFormatter.ofPattern("dd MMM")

    if (showAdd) {
        NewEntryScreen(
            workers = workers.filter { it.status == "active" },
            // On an older month the day is not known, so it has to be chosen.
            initialDate = today.takeIf { YearMonth.from(it) == period },
            today = today,
            isPaid = vm::isPaid,
            onBack = { showAdd = false },
            onSave = { txn ->
                showAdd = false
                val saved = "${names[txn.workerId]}: ${TxnTypes.LABELS[txn.txnType]} ₹${"%,.0f".format(txn.amount)}, " +
                    txn.date.format(FULL_DATE)
                vm.save(txn) { result -> scope.launch { snackbar.showSnackbar("$result $saved") } }
            },
        )
        return
    }

    Scaffold(
        containerColor = Ink,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            com.example.ui.SwTopBar(
                title = "Transactions",
                leading = {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack, "Back",
                        tint = Navy,
                        modifier = Modifier.size(24.dp).clickable(onClick = onBack),
                    )
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAdd = true }, containerColor = Flame, contentColor = White) {
                Icon(Icons.Filled.Add, "Add transaction")
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).clickable { vm.shiftMonth(-1) }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.ChevronLeft, "Previous", tint = Navy)
                }
                Text(period.format(fmt), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Navy, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Box(Modifier.size(32.dp).clickable { vm.shiftMonth(1) }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.ChevronRight, "Next", tint = Navy)
                }
            }
            // Totals — extra payments vs advances/deductions (web parity)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TotalTile("Extra Payments", totals.first, Success, Modifier.weight(1f))
                TotalTile("Advances / Deductions", totals.second, Danger, Modifier.weight(1f))
            }
            Text(
                "All transactions automatically update ${period.format(fmt)} payroll — extra payments are added, advances and deductions are recovered from net pay.",
                fontSize = 11.5.sp,
                color = TextSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            if (txns.isEmpty()) {
                EmptyState(
                    Icons.Filled.AccountBalanceWallet,
                    "No transactions",
                    "Record advances, loans, bonuses and deductions for ${period.format(fmt)}.",
                )
            } else {
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(txns, key = { it.id }) { txn ->
                        TxnRow(txn, names[txn.workerId] ?: "Worker #${txn.workerId}", dateFmt, onToggle = { toggling = txn })
                    }
                    item { Spacer(Modifier.height(64.dp)) }
                }
            }
        }
    }

    toggling?.let { txn ->
        ToggleTransactionDialog(
            txn = txn,
            name = names[txn.workerId] ?: "Worker #${txn.workerId}",
            isPaid = vm::isPaid,
            onDismiss = { toggling = null },
            onConfirm = { toggling = null; vm.toggle(txn.id) },
        )
    }
}

private val FULL_DATE = DateTimeFormatter.ofPattern("dd MMM yyyy")

/** Whether [workerId]'s month around [date] is already paid; false until known. */
@Composable
private fun paidMonth(workerId: Long?, date: LocalDate?, isPaid: suspend (Long, LocalDate) -> Boolean): Boolean {
    val paid by produceState(false, workerId, date) {
        value = false
        if (workerId != null && date != null) value = isPaid(workerId, date)
    }
    return paid
}

/** Cancelling changes someone's pay, so one stray tap must not do it. */
@Composable
internal fun ToggleTransactionDialog(
    txn: WorkerTransaction,
    name: String,
    isPaid: suspend (Long, LocalDate) -> Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val active = txn.status == "active"
    val paid = paidMonth(txn.workerId, txn.date, isPaid)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (active) "Entry cancel karein?" else "Entry wapas chalu karein?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "$name\n${TxnTypes.LABELS[txn.txnType] ?: txn.txnType} ₹${"%,.0f".format(txn.amount)}, ${txn.date.format(FULL_DATE)}",
                    color = OnDark, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    when {
                        paid -> "Is mahine ki salary paid ho chuki hai, isliye di hui salary nahi badlegi."
                        active -> "Ye rakam salary ke hisaab se hat jayegi."
                        else -> "Ye rakam salary ke hisaab mein phir jud jayegi."
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(if (active) "Haan, cancel karo" else "Haan, chalu karo", color = if (active) Coral else Flame)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Rehne do") } },
    )
}

@Composable
private fun TxnRow(txn: WorkerTransaction, name: String, dateFmt: DateTimeFormatter, onToggle: () -> Unit) {
    val earning = txn.isEarning
    val accent = if (earning) Lime else Coral
    val cancelled = txn.status != "active"
    SwCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(end = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.width(5.dp).height(62.dp)
                    .background(if (cancelled) OnDarkFaint else accent),
            )
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
                Text(
                    name, style = SwType.Title.copy(fontSize = 14.5.sp),
                    color = if (cancelled) OnDarkMuted else OnDark,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${TxnTypes.LABELS[txn.txnType] ?: txn.txnType}  ·  ${txn.date.format(dateFmt)}",
                    style = SwType.Caption, color = OnDarkMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    "${if (earning) "+" else "\u2212"}\u20B9${"%,.0f".format(txn.amount)}",
                    style = SwType.Title.copy(fontSize = 15.sp),
                    color = if (cancelled) OnDarkFaint else accent,
                )
                Spacer(Modifier.height(5.dp))
                Box(Modifier.clickable(onClick = onToggle)) {
                    StatusPill(
                        if (cancelled) "Cancelled" else "Active",
                        if (cancelled) OnDarkFaint else Lime,
                    )
                }
            }
        }
    }
}

/** A page, not a dialog: the search list and the keyboard need the room. */
@Composable
internal fun NewEntryScreen(
    workers: List<Worker>,
    initialDate: LocalDate?,
    today: LocalDate,
    isPaid: suspend (Long, LocalDate) -> Boolean,
    onBack: () -> Unit,
    onSave: (WorkerTransaction) -> Unit,
) {
    BackHandler(onBack = onBack)
    var worker by remember { mutableStateOf<Worker?>(null) }
    var type by remember { mutableStateOf("advance") }
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(initialDate) }
    val rupees = amount.toDoubleOrNull() ?: 0.0
    val paid = paidMonth(worker?.id, date, isPaid)
    val ready = worker != null && rupees > 0 && date != null

    Scaffold(
        containerColor = Ink,
        topBar = {
            com.example.ui.SwTopBar(
                title = "Nayi entry",
                leading = {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Navy,
                        modifier = Modifier.size(24.dp).clickable(onClick = onBack),
                    )
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            WorkerPicker(workers, worker) { worker = it }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ChipsFlow(
                    (TxnTypes.DEDUCTIONS + TxnTypes.EARNINGS).map { TxnTypes.LABELS[it] ?: it },
                    TxnTypes.DEDUCTIONS + TxnTypes.EARNINGS, type,
                ) { type = it }
                Text(
                    if (TxnTypes.isEarning(type)) "Salary mein judega" else "Salary se katega",
                    fontSize = 13.sp, color = if (TxnTypes.isEarning(type)) Lime else Coral,
                )
            }
            SwFormField("Rakam (₹)", amount, keyboardType = KeyboardType.Decimal) { v ->
                if (v.all { it.isDigit() || it == '.' }) amount = v
            }
            SwDateField("Tareekh", date, latest = today) { date = it }
            if (date == null) Text("Tareekh chuno.", fontSize = 13.sp, color = Coral)
            if (paid) {
                Text(
                    "Is mahine ki salary paid ho chuki hai. Ye rakam us salary mein nahi judegi. " +
                        "Doosre mahine mein chahiye to tareekh badlo.",
                    fontSize = 14.sp, color = Coral,
                )
            }
            Button(
                enabled = ready,
                onClick = {
                    onSave(WorkerTransaction(workerId = worker!!.id, txnType = type, amount = rupees, date = date!!))
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Flame, contentColor = White,
                    disabledContainerColor = Surface3, disabledContentColor = OnDarkFaint,
                ),
            ) { Text(if (paid) "Phir bhi save karo" else "Save", fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }
        }
    }
}

/** Search by name, ID or phone. Nobody is chosen until someone is tapped. */
@Composable
private fun WorkerPicker(workers: List<Worker>, selected: Worker?, onSelect: (Worker?) -> Unit) {
    if (selected != null) {
        SwCard(Modifier.fillMaxWidth(), container = Surface3) {
            Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                WorkerLine(selected, Modifier.weight(1f))
                TextButton(onClick = { onSelect(null) }) { Text("Badlo") }
            }
        }
        return
    }
    var search by remember { mutableStateOf("") }
    val q = search.trim()
    val found = workers.filter {
        it.fullName.contains(q, ignoreCase = true) || it.workerCode.contains(q, ignoreCase = true) || it.phone.contains(q)
    }.sortedBy { it.fullName.lowercase() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SwFormField("Kis worker ka? Naam ya ID likho", search) { search = it }
        if (found.isEmpty()) {
            Text("Koi worker nahi mila.", fontSize = 13.sp, color = OnDarkMuted, modifier = Modifier.padding(8.dp))
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
            items(found, key = { it.id }) { w ->
                WorkerLine(w, Modifier.fillMaxWidth().clickable { onSelect(w) }.padding(horizontal = 14.dp))
            }
        }
    }
}

/** The ID and work tell two people with the same name apart. */
@Composable
private fun WorkerLine(w: Worker, modifier: Modifier) {
    Column(modifier.heightIn(min = 52.dp).padding(vertical = 6.dp), verticalArrangement = Arrangement.Center) {
        Text(w.fullName, style = SwType.Title.copy(fontSize = 14.5.sp), color = OnDark, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            "${w.workerCode}  ·  ${w.position}", style = SwType.Caption, color = OnDarkMuted,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun <T> ChipsFlow(labels: List<String>, values: List<T>, selected: T?, onSelect: (T) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEachIndexed { i, label ->
            val value = values[i]
            val isSel = value == selected
            Box(
                Modifier
                    .padding(vertical = 2.dp)
                    .background(if (isSel) PrimaryBlue else CardBackground, RoundedCornerShape(999.dp))
                    .border(1.dp, if (isSel) PrimaryBlue else DividerColor, RoundedCornerShape(999.dp))
                    .clickable { onSelect(value) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(label, fontSize = 12.sp, color = if (isSel) White else Navy, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** Month total tile — mirrors the web transactions summary cards. */
@Composable
private fun TotalTile(
    label: String,
    amount: Double,
    tint: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    SwCard(modifier, container = tint) {
        Column(Modifier.fillMaxWidth().padding(15.dp)) {
            Text(label.uppercase(), style = SwType.Label, color = contentColorsFor(tint).second)
            Spacer(Modifier.height(5.dp))
            Text(
                "\u20B9${"%,.0f".format(amount)}",
                style = SwType.StatSmall, color = contentColorsFor(tint).first,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
