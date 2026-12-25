package com.example.ui.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.AppContainer
import com.example.data.model.AttendanceRecord
import com.example.data.model.AttendanceStatus
import com.example.data.model.CompanySetting
import com.example.data.model.Notification
import com.example.data.model.Site
import com.example.data.model.User
import com.example.data.model.Worker
import com.example.data.model.WorkerTransaction
import com.example.data.repo.AttendanceAction
import com.example.data.repo.AttendanceRepository
import com.example.data.repo.PayrollRepository
import com.example.domain.PayrollCalculator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.Flow
import android.net.Uri
import com.example.data.BackupManager
import com.example.data.repo.AuthRepository
import kotlinx.coroutines.CancellationException

// ─────────────────────────────────────────────────────────────────────────────
//  Shared factory — hands each ViewModel the AppContainer.
// ─────────────────────────────────────────────────────────────────────────────
class VmFactory(private val c: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
        modelClass.isAssignableFrom(AppViewModel::class.java) -> AppViewModel(c)
        modelClass.isAssignableFrom(DashboardViewModel::class.java) -> DashboardViewModel(c)
        modelClass.isAssignableFrom(WorkersViewModel::class.java) -> WorkersViewModel(c)
        modelClass.isAssignableFrom(AttendanceViewModel::class.java) -> AttendanceViewModel(c)
        modelClass.isAssignableFrom(MissingCheckoutViewModel::class.java) -> MissingCheckoutViewModel(c)
        modelClass.isAssignableFrom(DataViewModel::class.java) -> DataViewModel(c)
        modelClass.isAssignableFrom(PayrollViewModel::class.java) -> PayrollViewModel(c)
        modelClass.isAssignableFrom(TransactionsViewModel::class.java) -> TransactionsViewModel(c)
        modelClass.isAssignableFrom(NotificationsViewModel::class.java) -> NotificationsViewModel(c)
        modelClass.isAssignableFrom(MoreViewModel::class.java) -> MoreViewModel(c)
        modelClass.isAssignableFrom(QuickMarkViewModel::class.java) -> QuickMarkViewModel(c)
        modelClass.isAssignableFrom(PayslipViewModel::class.java) -> PayslipViewModel(c)
        modelClass.isAssignableFrom(WorkerFormViewModel::class.java) -> WorkerFormViewModel(c)
        modelClass.isAssignableFrom(WorkerAdminViewModel::class.java) -> WorkerAdminViewModel(c)
        modelClass.isAssignableFrom(SettingsViewModel::class.java) -> SettingsViewModel(c)
        modelClass.isAssignableFrom(AssignmentsViewModel::class.java) -> AssignmentsViewModel(c)
        else -> throw IllegalArgumentException("Unknown ViewModel ${modelClass.name}")
    } as T
}

// ─────────────────────────────────────────────────────────────────────────────
//  App-level: authentication + one-time UI events (snackbars).
// ─────────────────────────────────────────────────────────────────────────────
class AppViewModel(private val c: AppContainer) : ViewModel() {
    val currentUser: StateFlow<User?> = c.authRepository.currentUser
    val company: StateFlow<CompanySetting?> =
        c.catalogRepository.company.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val unreadNotifications: StateFlow<Int> =
        c.catalogRepository.unreadCount.stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    private val _snackbar = MutableStateFlow<String?>(null)
    val snackbar: StateFlow<String?> = _snackbar.asStateFlow()
    fun showMessage(message: String) { _snackbar.value = message }
    fun clearMessage() { _snackbar.value = null }

    private val _loginError = MutableStateFlow<String?>(null)
    val loginError: StateFlow<String?> = _loginError.asStateFlow()

    fun login(username: String, password: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            when (val r = c.authRepository.login(username, password)) {
                is com.example.data.repo.AuthRepository.LoginResult.Success -> {
                    _loginError.value = null
                    onSuccess()
                }
                is com.example.data.repo.AuthRepository.LoginResult.Error -> _loginError.value = r.message
            }
        }
    }

    fun clearLoginError() { _loginError.value = null }

    /** Null until the database has answered. */
    val hasAccount: StateFlow<Boolean?> = c.authRepository.userCount.map { it > 0 }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _recoveryCode = MutableStateFlow<String?>(null)
    /** Shown until the owner confirms it is written down. */
    val recoveryCode: StateFlow<String?> = _recoveryCode.asStateFlow()
    fun recoveryCodeNoted() { _recoveryCode.value = null }

    private fun setPassword(onResult: (String?) -> Unit, change: suspend () -> AuthRepository.PasswordResult) {
        viewModelScope.launch {
            when (val r = change()) {
                is AuthRepository.PasswordResult.Ok -> { _recoveryCode.value = r.recoveryCode; onResult(null) }
                is AuthRepository.PasswordResult.Error -> onResult(r.message)
            }
        }
    }

    /** [onResult] gets the problem, or null when it worked. */
    fun createOwner(company: String, name: String, username: String, password: String, onResult: (String?) -> Unit) =
        setPassword(onResult) { c.authRepository.createOwner(company, name, username, password) }

    fun changePassword(current: String?, new: String, name: String? = null, onResult: (String?) -> Unit) =
        setPassword(onResult) { c.authRepository.changeOwnPassword(current, new, name) }

    fun resetPassword(code: String, new: String, onResult: (String?) -> Unit) =
        setPassword(onResult) { c.authRepository.resetWithRecoveryCode(code, new) }

    fun logout() = c.authRepository.logout()

    /** Manual cloud sync trigger (More screen). Result lands in the snackbar. */
    fun syncNow() {
        viewModelScope.launch {
            showMessage("Syncing…")
            val result = c.syncManager.syncNow()
            showMessage(
                when (result) {
                    is com.example.data.sync.SyncManager.SyncResult.Success -> "Cloud sync complete — ${result.rows} row(s) replicated."
                    is com.example.data.sync.SyncManager.SyncResult.Skipped -> result.reason
                    is com.example.data.sync.SyncManager.SyncResult.Failed -> result.message
                }
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Dashboard
// ─────────────────────────────────────────────────────────────────────────────
class DashboardViewModel(private val c: AppContainer) : ViewModel() {
    data class DashboardState(
        val totalWorkers: Int = 0,
        val present: Int = 0,
        val absent: Int = 0,
        val late: Int = 0,
        val leave: Int = 0,
        val recent: List<Pair<AttendanceRecord, Worker>> = emptyList(),
    ) {
        val marked get() = present + absent + late + leave
        val attendancePct get() = if (totalWorkers > 0) (present + late) * 100.0 / totalWorkers else 0.0
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val state: StateFlow<DashboardState> = combine(
        c.workerRepository.scoped(c.workerRepository.activeWorkers, c.authRepository.currentUser, c.dayClock.today),
        c.dayClock.today.flatMapLatest { c.attendanceRepository.recordsOn(it) },
        c.authRepository.currentUser,
    ) { workers, all, user ->
        val byId = workers.associateBy { it.id }
        val records = if (user?.isAdmin == true) all else all.filter { it.workerId in byId }
        val summary = PayrollCalculator.attendanceSummary(records)
        DashboardState(
            totalWorkers = workers.size,
            present = summary.presentDays,
            absent = summary.absentDays,
            late = summary.lateDays,
            leave = summary.leaveDays,
            recent = records.mapNotNull { r -> byId[r.workerId]?.let { r to it } }.take(8),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardState())

    val missingCheckouts: StateFlow<Int> = missingCheckoutsFlow(c).map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    /** Upcoming closure days (Flask dashboard parity). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val upcomingClosures: StateFlow<List<com.example.data.model.ClosureDay>> =
        c.dayClock.today.flatMapLatest { c.catalogRepository.upcomingClosures(it) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
}

// ─────────────────────────────────────────────────────────────────────────────
//  Past days with no leaving time
// ─────────────────────────────────────────────────────────────────────────────
data class MissingCheckout(val worker: Worker, val record: AttendanceRecord)

/** What the signed-in user may see and fix. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private fun missingCheckoutsFlow(c: AppContainer): Flow<List<MissingCheckout>> = combine(
    c.dayClock.today.flatMapLatest { c.attendanceRepository.withoutCheckOut(it) },
    c.workerRepository.allWorkers,
    c.authRepository.currentUser,
) { records, workers, user ->
    if (user == null) return@combine emptyList()
    val byId = workers.associateBy { it.id }
    records.mapNotNull { r -> byId[r.workerId]?.let { MissingCheckout(it, r) } }.filter {
        c.attendanceRepository.shiftIsOver(it.worker, it.record) &&
            c.workerRepository.visibleToUser(it.worker, user, it.record.date)
    }
}

class MissingCheckoutViewModel(private val c: AppContainer) : ViewModel() {
    /** Null until loaded, so "all done" is never shown by mistake. */
    val entries: StateFlow<List<MissingCheckout>?> = missingCheckoutsFlow(c)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun act(
        actor: User, entry: MissingCheckout, action: AttendanceAction,
        onResult: (AttendanceRepository.MarkResult) -> Unit,
    ) {
        viewModelScope.launch {
            onResult(c.attendanceRepository.act(actor, entry.worker, entry.record.date, action))
        }
    }

    fun closeAll(actor: User, onResult: (AttendanceRepository.MarkResult) -> Unit) {
        val open = entries.value.orEmpty().map { it.worker to it.record }
        viewModelScope.launch { onResult(c.attendanceRepository.checkOutAtShiftEnd(actor, open)) }
    }

    fun undo(actor: User, undo: AttendanceRepository.Undo, onDone: (String) -> Unit) {
        viewModelScope.launch { onDone(c.attendanceRepository.undo(actor, undo)) }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Workers
// ─────────────────────────────────────────────────────────────────────────────
class WorkersViewModel(private val c: AppContainer) : ViewModel() {
    private val _search = MutableStateFlow("")
    val search: StateFlow<String> = _search.asStateFlow()
    private val _tab = MutableStateFlow(0) // 0 All, 1 Active, 2 Inactive, 3 On Leave
    val tab: StateFlow<Int> = _tab.asStateFlow()

    fun setSearch(q: String) { _search.value = q }
    fun setTab(i: Int) { _tab.value = i }

    private val visible =
        c.workerRepository.scoped(c.workerRepository.allWorkers, c.authRepository.currentUser, c.dayClock.today)

    val workers: StateFlow<List<Worker>> = combine(
        visible, _search, _tab,
    ) { all, q, tab ->
        all.filter { w ->
            val matches = q.isBlank() ||
                w.fullName.contains(q, true) || w.workerCode.contains(q, true) || w.phone.contains(q)
            val tabOk = when (tab) {
                1 -> w.status == "active"
                2 -> w.status == "inactive"
                else -> true
            }
            matches && tabOk
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    data class Counts(val all: Int, val active: Int, val inactive: Int)
    val counts: StateFlow<Counts> = visible.let { flow ->
        combine(flow, _search) { all, _ ->
            Counts(all.size, all.count { it.status == "active" }, all.count { it.status == "inactive" })
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Counts(0, 0, 0))

    fun toggleActive(workerId: Long, onDone: (String?) -> Unit) {
        viewModelScope.launch { onDone(c.workerRepository.toggleActive(workerId)) }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Attendance
// ─────────────────────────────────────────────────────────────────────────────
class AttendanceViewModel(private val c: AppContainer) : ViewModel() {
    private val _date = MutableStateFlow(c.dayClock.today.value)
    val date: StateFlow<LocalDate> = _date.asStateFlow()

    init {
        // A new day always starts on today, whatever was selected yesterday.
        viewModelScope.launch { c.dayClock.today.drop(1).collect { _date.value = it } }
    }

    private val _search = MutableStateFlow("")
    val search: StateFlow<String> = _search.asStateFlow()

    fun setDate(d: LocalDate) { _date.value = d }
    fun shiftDate(days: Long) { _date.value = _date.value.plusDays(days) }
    fun today() { _date.value = c.dayClock.today.value }
    fun setSearch(q: String) { _search.value = q }

    data class Row(val worker: Worker, val record: AttendanceRecord?)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val recordsForDate = _date.flatMapLatest { d -> c.attendanceRepository.recordsOn(d) }

    val rows: StateFlow<List<Row>> = combine(
        c.workerRepository.scoped(c.workerRepository.activeWorkers, c.authRepository.currentUser, _date),
        recordsForDate,
        _search,
    ) { workers, records, q ->
        val recByWorker = records.associateBy { it.workerId }
        workers.filter { q.isBlank() || it.fullName.contains(q, true) || it.workerCode.contains(q, true) }
            .map { Row(it, recByWorker[it.id]) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    data class Totals(val present: Int, val absent: Int, val late: Int, val leave: Int, val expected: Int)
    val totals: StateFlow<Totals> = rows.let { flow ->
        combine(flow, _date) { rs, _ ->
            Totals(
                present = rs.count { it.record?.status == AttendanceStatus.PRESENT },
                absent = rs.count { it.record?.status == AttendanceStatus.ABSENT },
                late = rs.count { it.record?.status == AttendanceStatus.LATE },
                leave = rs.count { it.record?.status == AttendanceStatus.LEAVE },
                expected = rs.size,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Totals(0, 0, 0, 0, 0))

    /** [date] comes from the open dialog, so a day change behind it can't move the entry. */
    fun act(
        actor: User, worker: Worker, date: LocalDate, action: AttendanceAction,
        onResult: (AttendanceRepository.MarkResult) -> Unit,
    ) {
        viewModelScope.launch { onResult(c.attendanceRepository.act(actor, worker, date, action)) }
    }

    fun markRestPresent(actor: User, date: LocalDate, onResult: (AttendanceRepository.MarkResult) -> Unit) {
        viewModelScope.launch { onResult(c.attendanceRepository.markRestPresent(actor, date)) }
    }

    fun undo(actor: User, undo: AttendanceRepository.Undo, onDone: (String) -> Unit) {
        viewModelScope.launch { onDone(c.attendanceRepository.undo(actor, undo)) }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Payroll
// ─────────────────────────────────────────────────────────────────────────────
class PayrollViewModel(private val c: AppContainer) : ViewModel() {
    private val _period = MutableStateFlow(YearMonth.now())
    val period: StateFlow<YearMonth> = _period.asStateFlow()

    /** null = every site (company-wide payroll). */
    private val _siteId = MutableStateFlow<Long?>(null)
    val siteId: StateFlow<Long?> = _siteId.asStateFlow()

    val sites: StateFlow<List<Site>> = c.catalogRepository.sites
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _rows = MutableStateFlow<List<PayrollRepository.PayrollRow>>(emptyList())
    val rows: StateFlow<List<PayrollRepository.PayrollRow>> = _rows.asStateFlow()
    private val _totals = MutableStateFlow(PayrollRepository.PayrollTotals(0.0, 0.0, 0.0, 0, 0, 0))
    val totals: StateFlow<PayrollRepository.PayrollTotals> = _totals.asStateFlow()
    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private var refreshJob: Job? = null

    fun setPeriod(ym: YearMonth) { _period.value = ym; refresh() }
    fun shiftMonth(months: Long) { _period.value = _period.value.plusMonths(months); refresh() }

    /** Scope every figure on the screen to one site; null restores company-wide. */
    fun setSite(id: Long?) {
        if (_siteId.value == id) return
        _siteId.value = id
        refresh()
    }

    /**
     * Recalculate from the database. The screen calls this every time it opens,
     * because attendance, advances and rates change on other screens. A newer
     * request cancels the older one so a slow month can't overwrite the month
     * now selected.
     */
    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _loading.value = true
            val (rows, totals) = c.payrollRepository.buildRows(
                _period.value.monthValue, _period.value.year, _siteId.value,
            )
            _rows.value = rows
            _totals.value = totals
            _loading.value = false
        }
    }

    fun generate(onDone: (String) -> Unit) {
        viewModelScope.launch {
            val done = c.payrollRepository.generate(
                _period.value.monthValue, _period.value.year, _siteId.value,
            )
            refresh()
            val scope = _siteId.value?.let { id -> sites.value.firstOrNull { it.id == id }?.name }
            val kept = if (done.keptPaid > 0) " ${done.keptPaid} already paid, left unchanged." else ""
            onDone("Payroll generated for ${done.saved} worker(s)" + (scope?.let { " at $it." } ?: ".") + kept)
        }
    }

    fun togglePaid(recordId: Long) {
        viewModelScope.launch {
            c.payrollRepository.togglePaid(recordId)
            refresh()
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Transactions
// ─────────────────────────────────────────────────────────────────────────────
class TransactionsViewModel(private val c: AppContainer) : ViewModel() {
    private val _period = MutableStateFlow(YearMonth.now())
    val period: StateFlow<YearMonth> = _period.asStateFlow()

    init {
        // New entries are dated today; left on last month they would seem to
        // vanish after saving and get entered twice.
        viewModelScope.launch {
            c.dayClock.today.map { YearMonth.from(it) }.distinctUntilChanged().drop(1)
                .collect { _period.value = it }
        }
    }

    fun shiftMonth(months: Long) { _period.value = _period.value.plusMonths(months) }

    val today: StateFlow<LocalDate> = c.dayClock.today

    /** Everyone, so an entry of someone who has left still shows their name. */
    val workers: StateFlow<List<Worker>> =
        c.workerRepository.allWorkers.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** A paid month is locked: an entry dated in it changes nobody's pay. */
    suspend fun isPaid(workerId: Long, date: LocalDate): Boolean =
        c.db.payrollDao().find(workerId, date.monthValue, date.year)?.status == "paid"

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val currentTransactions: StateFlow<List<WorkerTransaction>> = _period.flatMapLatest { ym ->
        c.catalogRepository.transactionsBetween(ym.atDay(1), ym.atEndOfMonth())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val totals: StateFlow<Pair<Double, Double>> = currentTransactions.let { flow ->
        combine(flow, _period) { txns, _ ->
            val earn = txns.filter { it.status == "active" && it.isEarning }.sumOf { it.amount }
            val ded = txns.filter { it.status == "active" && !it.isEarning }.sumOf { it.amount }
            earn to ded
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.0 to 0.0)

    fun save(txn: WorkerTransaction, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val err = c.catalogRepository.saveTransaction(txn)
            // Show the month it went into, or it would seem to vanish.
            if (err == null) _period.value = YearMonth.from(txn.date)
            onResult(err ?: "Likh liya.")
        }
    }

    fun toggle(id: Long) { viewModelScope.launch { c.catalogRepository.toggleTransaction(id) } }
    fun delete(id: Long) { viewModelScope.launch { c.catalogRepository.deleteTransaction(id) } }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Notifications
// ─────────────────────────────────────────────────────────────────────────────
class NotificationsViewModel(private val c: AppContainer) : ViewModel() {
    val notifications: StateFlow<List<Notification>> =
        c.catalogRepository.notifications.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun markAllRead() { viewModelScope.launch { c.catalogRepository.markNotificationsRead() } }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Backup, restore and demo data
// ─────────────────────────────────────────────────────────────────────────────
class DataViewModel(private val c: AppContainer) : ViewModel() {
    val lastSaved = c.backupManager.lastSaved
    val safetyCopies = c.backupManager.safetyCopies
    val demoWorkers: StateFlow<List<Worker>> =
        c.demoData.workers.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** Null until loaded. */
    val workerCount: StateFlow<Int?> = c.workerRepository.allWorkers.map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()
    fun clearMessage() { _message.value = null }

    private val _ready = MutableStateFlow<BackupManager.Ready?>(null)
    /** A checked file waiting for a yes. */
    val ready: StateFlow<BackupManager.Ready?> = _ready.asStateFlow()
    fun cancelRestore() { _ready.value = null }

    fun refresh() { viewModelScope.launch { c.backupManager.refreshSafetyCopies() } }

    /** One at a time: a second tap while the first is running does nothing. */
    private fun run(failed: String, work: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = (e as? BackupManager.BackupException)?.message ?: failed
            } finally {
                _busy.value = false
            }
        }
    }

    fun save(uri: Uri) = run("Backup nahi bana. Phone mein jagah dekho aur phir se karo.") {
        val info = c.backupManager.saveTo(uri)
        _message.value = "Backup ban gaya: ${info.workers} worker, ${info.attendance} haziri. Ye file sambhal kar rakho."
    }

    fun choose(uri: Uri) = run("File nahi khuli.") { _ready.value = c.backupManager.open(uri) }

    fun choose(copy: BackupManager.SafetyCopy) { _ready.value = BackupManager.Ready(copy.file, copy.info) }

    fun restore() {
        val ready = _ready.value ?: return
        _ready.value = null
        run("Backup wapas nahi aa paya. Aapka purana data waisa hi hai.") {
            c.backupManager.restore(ready.file)
            _message.value = "Data wapas aa gaya. Ab us backup wale username aur password se login karo."
        }
    }

    fun addDemo() = run("Demo nahi dal paya.") {
        _message.value = c.demoData.add() ?: "8 demo worker aa gaye. Ye asli nahi hain. Yahin se hata sakte ho."
    }

    fun removeDemo() = run("Demo data nahi hata. Kuch nahi badla.") {
        c.backupManager.keepSafetyCopy()
        _message.value = "${c.demoData.remove()} demo worker hata diye."
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  More / profile
// ─────────────────────────────────────────────────────────────────────────────
class MoreViewModel(c: AppContainer) : ViewModel() {
    val company: StateFlow<CompanySetting?> =
        c.catalogRepository.company.stateIn(viewModelScope, SharingStarted.Eagerly, null)
}

// ─────────────────────────────────────────────────────────────────────────────
//  Quick Mark (QR / worker-ID attendance)
// ─────────────────────────────────────────────────────────────────────────────
class QuickMarkViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow<AttendanceRepository.Lookup?>(null)
    val state: StateFlow<AttendanceRepository.Lookup?> = _state.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun clearMessage() { _message.value = null; _undo.value = null }
    fun reset() { _state.value = null; clearMessage() }

    init {
        // A worker looked up yesterday must not be checked in or out today.
        viewModelScope.launch { c.dayClock.today.drop(1).collect { reset() } }
    }

    fun lookup(actor: User, code: String) {
        viewModelScope.launch {
            _busy.value = true
            _state.value = c.attendanceRepository.lookup(actor, code, c.workerRepository)
            _busy.value = false
        }
    }

    private val _undo = MutableStateFlow<AttendanceRepository.Undo?>(null)
    val undo: StateFlow<AttendanceRepository.Undo?> = _undo.asStateFlow()

    fun act(actor: User, worker: Worker, action: AttendanceAction) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            val result = c.attendanceRepository.act(
                actor, worker, c.dayClock.today.value, action, markedVia = "worker_id",
            )
            _undo.value = (result as? AttendanceRepository.MarkResult.Ok)?.undo
            _message.value = result.text
            // Refresh the lookup so the buttons reflect the new state.
            _state.value = c.attendanceRepository.lookup(actor, worker.workerCode, c.workerRepository)
            _busy.value = false
        }
    }

    fun undoLast(actor: User, worker: Worker) {
        val undo = _undo.value ?: return
        _undo.value = null
        viewModelScope.launch {
            _message.value = c.attendanceRepository.undo(actor, undo)
            _state.value = c.attendanceRepository.lookup(actor, worker.workerCode, c.workerRepository)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  Payslip (per-worker monthly breakdown)
// ─────────────────────────────────────────────────────────────────────────────
class PayslipViewModel(private val c: AppContainer) : ViewModel() {
    data class SlipState(
        val row: PayrollRepository.PayrollRow? = null,
        val company: CompanySetting? = null,
        /** The period's attendance records — drives the payslip calendar. */
        val records: List<AttendanceRecord> = emptyList(),
        val loading: Boolean = true,
    )

    private val _state = MutableStateFlow(SlipState())
    val state: StateFlow<SlipState> = _state.asStateFlow()

    fun load(workerId: Long, period: YearMonth) {
        viewModelScope.launch {
            _state.value = SlipState(loading = true)
            val worker = c.workerRepository.workerOnce(workerId)
            if (worker == null) {
                _state.value = SlipState(loading = false)
                return@launch
            }
            val row = c.payrollRepository.slip(worker, period.monthValue, period.year)
            val company = c.db.companyDao().settings().firstOrNull()
            val records = c.db.attendanceDao()
                .forWorkerBetween(workerId, period.atDay(1), period.atEndOfMonth())
            _state.value = SlipState(row = row, company = company, records = records, loading = false)
        }
    }
}
