package com.example.data.repo

import androidx.room.withTransaction
import com.example.data.db.AppDatabase
import com.example.data.model.AttendanceRecord
import com.example.data.model.AttendanceStatus
import com.example.data.model.Notification
import com.example.data.model.PayTypes
import com.example.data.model.User
import com.example.data.model.Worker
import com.example.domain.PayrollCalculator
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One deliberate change to one worker's day. A null time means "now" (or the shift time on a past day). */
sealed interface AttendanceAction {
    /** [late] marks the arrival late even inside the grace window. */
    data class CheckIn(val time: LocalTime? = null, val late: Boolean = false) : AttendanceAction
    data class CheckOut(val time: LocalTime? = null) : AttendanceAction
    /** Absent or on leave. */
    data class SetStatus(val status: String) : AttendanceAction
    /** Correct an existing or missing entry; times are ignored for absent and leave. */
    data class Edit(val status: String, val checkIn: LocalTime?, val checkOut: LocalTime?) : AttendanceAction
    /** Back to unmarked. */
    data object Remove : AttendanceAction
}

class AttendanceRepository(
    private val db: AppDatabase,
    private val now: () -> LocalDateTime = { LocalDateTime.now() },
) {

    fun recordsOn(date: LocalDate) = db.attendanceDao().byDate(date)
    fun presentCountOn(date: LocalDate) = db.attendanceDao().presentCountOn(date)
    fun recentOn(date: LocalDate, limit: Int = 10) = db.attendanceDao().recentOn(date, limit)
    fun recentForWorker(workerId: Long, limit: Int = 30) = db.attendanceDao().recentForWorker(workerId, limit)

    suspend fun recordFor(workerId: Long, date: LocalDate) = db.attendanceDao().byWorkerAndDate(workerId, date)

    sealed interface MarkResult {
        /** [undo] is null when nothing changed. */
        data class Ok(val message: String, val undo: Undo? = null) : MarkResult
        data class Denied(val message: String) : MarkResult

        val text: String get() = when (this) { is Ok -> message; is Denied -> message }
    }

    /** What a change replaced, so it can be put back. */
    class Undo internal constructor(internal val changes: List<Change>)
    internal data class Change(val before: AttendanceRecord?, val after: AttendanceRecord?)

    /**
     * Apply one explicit [action]. Checking in and checking out are separate on
     * purpose: tapping the same button twice must never close a shift, because a
     * one-minute shift is paid as a half day.
     *
     * Attendance users may check workers in and out at the current time; only an
     * admin may choose a time, record absences and leave, or change an entry.
     */
    suspend fun act(
        actor: User,
        worker: Worker,
        date: LocalDate,
        action: AttendanceAction,
        markedVia: String = "manual",
    ): MarkResult = db.withTransaction {
        val assignments = db.assignmentDao().forWorkerOnce(worker.id)
        if (!WorkerRepository.inScope(actor, assignments, date)) {
            return@withTransaction MarkResult.Denied("${worker.fullName} is not on your site.")
        }
        val closure = PayrollCalculator.closureForWorkerOnDate(db.closureDao().onDate(date), assignments, date)
        if (closure != null && !closure.allowAttendance) {
            return@withTransaction MarkResult.Denied(
                "Attendance is locked for ${worker.fullName} on this closure day (${closure.reason}).",
            )
        }

        val existing = db.attendanceDao().byWorkerAndDate(worker.id, date)
        val siteId = assignments.firstOrNull { it.activeOn(date) }?.siteId
        val base = (existing ?: AttendanceRecord(workerId = worker.id, date = date, status = "", siteId = siteId))
            .copy(markedBy = actor.id, markedVia = markedVia)

        val outcome = when (action) {
            is AttendanceAction.CheckIn -> checkIn(actor, worker, existing, base, action)
            is AttendanceAction.CheckOut -> checkOut(actor, worker, existing, base, action)
            is AttendanceAction.SetStatus -> setStatus(actor, worker, base, action.status)
            is AttendanceAction.Edit -> edit(actor, worker, base, action)
            AttendanceAction.Remove -> when {
                !actor.isAdmin -> Outcome.No(ASK_ADMIN)
                existing == null -> Outcome.No("${worker.fullName} has no entry on this day.")
                else -> Outcome.Yes(null, "${worker.fullName}: entry removed.")
            }
        }
        when (outcome) {
            is Outcome.No -> MarkResult.Denied(outcome.reason)
            is Outcome.Yes -> {
                val undo = Undo(listOf(write(worker.id, date, existing, outcome.record)))
                notifyAdmin(actor, "Attendance: ${worker.fullName}", "${outcome.message} ($date)")
                MarkResult.Ok(outcome.message, undo)
            }
        }
    }

    private sealed interface Outcome {
        /** [record] is null to delete the entry. */
        data class Yes(val record: AttendanceRecord?, val message: String) : Outcome
        data class No(val reason: String) : Outcome
    }

    private fun checkIn(
        actor: User, worker: Worker, existing: AttendanceRecord?, base: AttendanceRecord,
        action: AttendanceAction.CheckIn,
    ): Outcome {
        if (action.time != null && !actor.isAdmin) return Outcome.No(ASK_ADMIN)
        if (existing != null && !existing.isWorking && !actor.isAdmin) return Outcome.No(ASK_ADMIN)
        if (existing != null && existing.isWorking) {
            existing.checkInTime?.let { return Outcome.No("${worker.fullName} is already in since ${it.clock()}.") }
        }
        val today = base.date == now().toLocalDate()
        val at = when {
            action.time != null -> base.date.atTime(action.time)
            today -> now()
            else -> base.date.atTime(worker.startTime ?: DEFAULT_START)
        }
        futureProblem(base.date, at)?.let { return Outcome.No(it) }

        val status = if (action.late || PayrollCalculator.isLateCheckIn(worker, base.date, at)) {
            AttendanceStatus.LATE
        } else {
            AttendanceStatus.PRESENT
        }
        val record = working(worker, base, status, at, null)
        val late = if (status == AttendanceStatus.LATE && record.lateMinutes > 0) ", ${record.lateMinutes} min late" else ""
        return Outcome.Yes(record, "${worker.fullName}: in at ${at.clock()}$late.")
    }

    private fun checkOut(
        actor: User, worker: Worker, existing: AttendanceRecord?, base: AttendanceRecord,
        action: AttendanceAction.CheckOut,
    ): Outcome {
        if (action.time != null && !actor.isAdmin) return Outcome.No(ASK_ADMIN)
        val notIn = Outcome.No("${worker.fullName} is not checked in.")
        if (existing == null || !existing.isWorking) return notIn
        val cameAt = existing.checkInTime ?: return notIn
        existing.checkOutTime?.let { return Outcome.No("${worker.fullName} already left at ${it.clock()}.") }

        val at = if (action.time == null && base.date == now().toLocalDate()) {
            now()
        } else {
            leavingAt(worker, base.date, cameAt, action.time ?: worker.endTime ?: DEFAULT_END)
        }
        futureProblem(base.date, at)?.let { return Outcome.No(it) }
        if (at <= cameAt) return Outcome.No("Leaving time must be after ${cameAt.clock()}.")

        val record = working(worker, base, existing.status, cameAt, at)
        return Outcome.Yes(record, "${worker.fullName}: out at ${at.clock()}." + if (actor.isAdmin) payNote(worker, record) else "")
    }

    private fun setStatus(actor: User, worker: Worker, base: AttendanceRecord, status: String): Outcome {
        if (!actor.isAdmin) return Outcome.No("Please contact the Administrator to mark absences or leaves.")
        if (status !in listOf(AttendanceStatus.ABSENT, AttendanceStatus.LEAVE)) return Outcome.No("Invalid attendance status.")
        val label = if (status == AttendanceStatus.LEAVE) "on leave" else "absent"
        return Outcome.Yes(notWorking(base, status), "${worker.fullName}: $label.")
    }

    private fun edit(actor: User, worker: Worker, base: AttendanceRecord, action: AttendanceAction.Edit): Outcome {
        if (!actor.isAdmin) return Outcome.No(ASK_ADMIN)
        if (action.status !in AttendanceStatus.ALL) return Outcome.No("Invalid attendance status.")
        if (action.status !in WORKING) return setStatus(actor, worker, base, action.status)

        val cameAt = base.date.atTime(action.checkIn ?: return Outcome.No("Choose the arrival time."))
        val leftAt = action.checkOut?.let { leavingAt(worker, base.date, cameAt, it) }
        futureProblem(base.date, leftAt ?: cameAt)?.let { return Outcome.No(it) }
        if (leftAt != null && leftAt <= cameAt) return Outcome.No("Leaving time must be after ${cameAt.clock()}.")

        val record = working(worker, base, action.status, cameAt, leftAt)
        val left = leftAt?.let { ", out at ${it.clock()}" } ?: ""
        return Outcome.Yes(record, "${worker.fullName}: in at ${cameAt.clock()}$left." + payNote(worker, record))
    }

    private fun working(
        worker: Worker, base: AttendanceRecord, status: String, cameAt: LocalDateTime, leftAt: LocalDateTime?,
    ): AttendanceRecord {
        val r = base.copy(status = status, checkInTime = cameAt, checkOutTime = leftAt, leaveType = null)
        return r.copy(
            lateMinutes = PayrollCalculator.lateMinutesForRecord(worker, r),
            overtimeMinutes = PayrollCalculator.overtimeMinutesForRecord(worker, r),
        )
    }

    private fun notWorking(base: AttendanceRecord, status: String) = base.copy(
        status = status, checkInTime = null, checkOutTime = null,
        overtimeMinutes = 0, lateMinutes = 0, leaveType = null,
    )

    /** A leaving time earlier than arrival belongs to the next morning, but only for an overnight shift. */
    private fun leavingAt(worker: Worker, date: LocalDate, cameAt: LocalDateTime, time: LocalTime): LocalDateTime {
        val sameDay = date.atTime(time)
        val start = worker.startTime
        val end = worker.endTime
        val overnight = start != null && end != null && end <= start
        return if (sameDay <= cameAt && overnight) sameDay.plusDays(1) else sameDay
    }

    private fun futureProblem(date: LocalDate, at: LocalDateTime): String? = when {
        date > now().toLocalDate() -> "This day has not come yet."
        at > now() -> "${at.clock()} has not come yet."
        else -> null
    }

    private fun payNote(worker: Worker, record: AttendanceRecord): String {
        if (record.checkOutTime == null) return ""
        if (record.overtimeMinutes > 0) {
            val pay = PayrollCalculator.round2(PayrollCalculator.overtimePay(worker, record.overtimeMinutes))
            return " Overtime ${record.overtimeMinutes} min (₹$pay)."
        }
        if (worker.payType != PayTypes.DAILY) return ""
        return when (PayrollCalculator.dailyWageForRecord(worker, record).second) {
            PayrollCalculator.PayMode.HALF_DAY -> " Half-day pay will apply."
            PayrollCalculator.PayMode.PRO_RATA -> " Pay will be for the hours worked."
            else -> ""
        }
    }

    private suspend fun write(
        workerId: Long, date: LocalDate, before: AttendanceRecord?, after: AttendanceRecord?,
    ): Change {
        if (after != null) db.attendanceDao().upsert(after) else before?.let { db.attendanceDao().delete(it) }
        return Change(before, db.attendanceDao().byWorkerAndDate(workerId, date))
    }

    /** Put back what [undo] replaced, leaving alone any entry changed again since. */
    suspend fun undo(actor: User, undo: Undo): String = db.withTransaction {
        var restored = 0
        for (change in undo.changes) {
            val key = change.after ?: change.before ?: continue
            val current = db.attendanceDao().byWorkerAndDate(key.workerId, key.date)
            if (current != change.after) continue
            if (change.before != null) db.attendanceDao().upsert(change.before) else current?.let { db.attendanceDao().delete(it) }
            restored++
        }
        if (restored > 0) notifyAdmin(actor, "Attendance undone", "${actor.fullName} undid the last change.")
        if (restored > 0) "Undone." else "This entry was changed again, so it was not undone."
    }

    private suspend fun notifyAdmin(actor: User, title: String, body: String) {
        if (actor.isAdmin) return
        db.notificationDao().insert(Notification(title = title, body = "$body By ${actor.fullName}."))
    }

    /**
     * Mark everyone who has no entry yet as present. Existing entries — leave,
     * absence, real arrival and leaving times — are never touched.
     *
     * "All present" means they came for the shift, so arrival is the shift start
     * even when the button is pressed later; using the time of the tap would cut
     * everyone's pay for the hours before it.
     */
    suspend fun markRestPresent(actor: User, date: LocalDate): MarkResult = db.withTransaction {
        if (!actor.isAdmin) return@withTransaction MarkResult.Denied(ASK_ADMIN)
        if (date > now().toLocalDate()) return@withTransaction MarkResult.Denied("This day has not come yet.")
        val closures = db.closureDao().onDate(date)
        val marked = db.attendanceDao().betweenDates(date, date).map { it.workerId }.toSet()
        val changes = mutableListOf<Change>()
        var alreadyMarked = 0
        var locked = 0
        for (worker in db.workerDao().activeOnce()) {
            if (worker.id in marked) { alreadyMarked++; continue }
            val assignments = db.assignmentDao().forWorkerOnce(worker.id)
            val closure = PayrollCalculator.closureForWorkerOnDate(closures, assignments, date)
            if (closure != null && !closure.allowAttendance) { locked++; continue }
            val shiftStart = date.atTime(worker.startTime ?: DEFAULT_START)
            val cameAt = if (date == now().toLocalDate() && (worker.startTime == null || shiftStart > now())) now() else shiftStart
            val base = AttendanceRecord(
                workerId = worker.id, date = date, status = AttendanceStatus.PRESENT, markedBy = actor.id,
                markedVia = "bulk", siteId = assignments.firstOrNull { it.activeOn(date) }?.siteId,
            )
            changes += write(worker.id, date, null, working(worker, base, AttendanceStatus.PRESENT, cameAt, null))
        }
        val message = buildString {
            append(if (changes.isEmpty()) "Nobody left to mark." else "${changes.size} marked present.")
            if (alreadyMarked > 0) append(" $alreadyMarked already had an entry and were not changed.")
            if (locked > 0) append(" $locked skipped because of a closure day.")
        }
        MarkResult.Ok(message, if (changes.isEmpty()) null else Undo(changes))
    }

    /** Entries before [today] with an arrival but no leaving time, newest first. */
    fun withoutCheckOut(today: LocalDate) = db.attendanceDao().openBefore(today)

    /** False while an overnight shift that began yesterday is still running. */
    fun shiftIsOver(worker: Worker, record: AttendanceRecord): Boolean {
        val cameAt = record.checkInTime ?: return true
        return leavingAt(worker, record.date, cameAt, worker.endTime ?: DEFAULT_END) <= now()
    }

    /**
     * Close forgotten entries at each worker's shift end. Hourly workers are left
     * out: their whole pay depends on the leaving time, so it must be a real one.
     */
    suspend fun checkOutAtShiftEnd(
        actor: User, entries: List<Pair<Worker, AttendanceRecord>>,
    ): MarkResult = db.withTransaction {
        if (!actor.isAdmin) return@withTransaction MarkResult.Denied(ASK_ADMIN)
        val changes = mutableListOf<Change>()
        for ((worker, record) in entries) {
            if (worker.payType == PayTypes.HOURLY) continue
            val result = act(actor, worker, record.date, AttendanceAction.CheckOut(), markedVia = "bulk")
            (result as? MarkResult.Ok)?.undo?.let { changes += it.changes }
        }
        val left = entries.size - changes.size
        val message = buildString {
            append(if (changes.isEmpty()) "Nothing could be closed." else "${changes.size} marked out at shift end.")
            if (left > 0) append(" $left need a time chosen by hand.")
        }
        MarkResult.Ok(message, if (changes.isEmpty()) null else Undo(changes))
    }

    private val AttendanceRecord.isWorking: Boolean get() = status in WORKING

    private fun LocalDateTime.clock(): String = format(CLOCK)

    private companion object {
        val WORKING = listOf(AttendanceStatus.PRESENT, AttendanceStatus.LATE)
        val DEFAULT_START: LocalTime = LocalTime.of(9, 0)
        val DEFAULT_END: LocalTime = LocalTime.of(18, 0)
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
        const val ASK_ADMIN = "Please contact the Administrator to make changes."
    }

    // ── Quick Mark / QR lookup (port of Flask /api/worker_lookup) ──────────

    data class LookupResult(
        val worker: Worker,
        val record: AttendanceRecord?,
        val canCheckIn: Boolean,
        val canCheckOut: Boolean,
        val closureReason: String?,
        val closureLocked: Boolean,
    )

    sealed interface Lookup {
        data class Found(val result: LookupResult) : Lookup
        data class NotFound(val message: String) : Lookup
    }

    /**
     * Resolve a scanned QR payload ("SMARTWORKER:MA001") or typed worker code
     * to today's attendance state. Scoped attendance users get one generic
     * failure for missing/inactive/out-of-scope workers so the lookup doesn't
     * confirm which IDs exist.
     */
    suspend fun lookup(actor: User, rawCode: String, workerRepo: WorkerRepository): Lookup {
        val code = rawCode.trim().removePrefix("SMARTWORKER:").trim()
        if (code.isEmpty()) return Lookup.NotFound("Enter or scan an employee ID.")
        val worker = db.workerDao().byCode(code)
        val today = now().toLocalDate()

        if (!actor.isAdmin) {
            if (worker == null || worker.status != "active" || !workerRepo.visibleToUser(worker, actor, today)) {
                return Lookup.NotFound("No matching worker on your site. Check the ID or contact the Administrator.")
            }
        } else {
            if (worker == null) return Lookup.NotFound("No worker found for ID $code.")
            if (worker.status != "active") return Lookup.NotFound("${worker.fullName} is inactive.")
        }

        val record = db.attendanceDao().byWorkerAndDate(worker.id, today)
        val assignments = db.assignmentDao().forWorkerOnce(worker.id)
        val closure = PayrollCalculator.closureForWorkerOnDate(db.closureDao().onDate(today), assignments, today)

        return Lookup.Found(
            LookupResult(
                worker = worker,
                record = record,
                canCheckIn = record?.checkInTime == null,
                canCheckOut = record != null && record.checkInTime != null && record.checkOutTime == null &&
                    record.status in listOf(AttendanceStatus.PRESENT, AttendanceStatus.LATE),
                closureReason = closure?.reason,
                closureLocked = closure != null && !closure.allowAttendance,
            )
        )
    }
}
