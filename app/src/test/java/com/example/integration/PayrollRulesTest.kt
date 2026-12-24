package com.example.integration

import android.app.Application
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.db.AppDatabase
import com.example.data.model.AttendanceRecord
import com.example.data.model.AttendanceStatus
import com.example.data.model.PayTypes
import com.example.data.model.Roles
import com.example.data.model.User
import com.example.data.model.Worker
import com.example.data.model.WorkerTransaction
import com.example.data.repo.AttendanceRepository
import com.example.data.repo.AttendanceRepository.MarkResult
import com.example.data.repo.PayrollRepository
import com.example.data.repo.WorkerRepository
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Saved payroll and forgotten check-outs against a real database. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [34])
class PayrollRulesTest {

    private val today = LocalDate.of(2026, 3, 10)
    private var clock: LocalDateTime = today.atTime(10, 0)
    private val admin = User(id = 1, username = "a", passwordHash = "", fullName = "Malik", role = Roles.ADMIN)
    private val supervisor = User(id = 2, username = "s", passwordHash = "", fullName = "Munshi", role = Roles.ATTENDANCE)

    private lateinit var db: AppDatabase
    private lateinit var payroll: PayrollRepository
    private lateinit var attendance: AttendanceRepository
    private lateinit var suresh: Worker

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        payroll = PayrollRepository(db) { today }
        attendance = AttendanceRepository(db) { clock }
        suresh = add("Suresh", "MA001")
    }

    private fun add(name: String, code: String, change: (Worker) -> Worker = { it }): Worker {
        val w = change(
            Worker(
                workerCode = code, fullName = name, phone = "9", position = "Mason", department = "Masonry",
                employeeType = "Daily Wage", joinDate = today.minusMonths(3), payType = PayTypes.DAILY, dailyRate = 750.0,
                startTime = LocalTime.of(9, 0), endTime = LocalTime.of(18, 0),
            ),
        )
        return runBlocking { w.copy(id = db.workerDao().insert(w)) }
    }

    private fun worked(worker: Worker, date: LocalDate, left: LocalTime? = LocalTime.of(18, 0)) = runBlocking {
        db.attendanceDao().upsert(
            AttendanceRecord(
                workerId = worker.id, date = date, status = AttendanceStatus.PRESENT,
                checkInTime = date.atTime(9, 0), checkOutTime = left?.let { date.atTime(it) },
            ),
        )
    }

    private fun rows(month: Int = 2) = runBlocking { payroll.buildRows(month, 2026) }.first
    private fun row(worker: Worker = suresh, month: Int = 2) = rows(month).first { it.worker.id == worker.id }
    private fun open() = runBlocking { attendance.withoutCheckOut(today).first() }

    private fun payFebruary() = runBlocking {
        payroll.generate(2, 2026)
        payroll.togglePaid(row().recordId!!)
    }

    private fun raiseRate(to: Double) = runBlocking {
        db.workerDao().update(db.workerDao().byId(suresh.id)!!.copy(dailyRate = to))
    }

    // ── No. 8 ──────────────────────────────────────────────────────────────

    @Test
    fun paidMonth_keepsItsFigures_whenTheRateOrAdvancesChangeLater() {
        worked(suresh, LocalDate.of(2026, 2, 2))
        worked(suresh, LocalDate.of(2026, 2, 3))
        payFebruary()
        assertNull(row().pay.locked)

        raiseRate(900.0)
        runBlocking {
            db.transactionDao().upsert(
                WorkerTransaction(workerId = suresh.id, txnType = "advance", amount = 300.0, date = LocalDate.of(2026, 2, 5)),
            )
        }

        val r = row()
        assertEquals(1500.0, r.pay.estimatedPay, 0.0)
        assertEquals(1500.0, r.pay.grossPay, 0.0)
        assertEquals(0.0, r.pay.totalDeductions, 0.0)
        assertEquals(1500.0, r.pay.locked!!.recalculatedNet, 0.0) // 1800 - 300
        val (_, totals) = runBlocking { payroll.buildRows(2, 2026) }
        assertEquals(1500.0, totals.totalNet, 0.0)
        val slip = runBlocking { payroll.slip(db.workerDao().byId(suresh.id)!!, 2, 2026) }
        assertEquals(1500.0, slip.pay.estimatedPay, 0.0)
        assertEquals(0.0, slip.pay.totalDeductions, 0.0)
    }

    @Test
    fun generatingAgain_leavesPaidWorkersAlone_andUpdatesTheRest() {
        val anita = add("Anita", "MA002")
        worked(suresh, LocalDate.of(2026, 2, 2))
        worked(anita, LocalDate.of(2026, 2, 2))
        payFebruary()
        raiseRate(900.0)
        worked(anita, LocalDate.of(2026, 2, 3))

        val done = runBlocking { payroll.generate(2, 2026) }
        assertEquals(PayrollRepository.Generated(saved = 1, keptPaid = 1), done)
        val saved = runBlocking { db.payrollDao().forMonthOnce(2, 2026) }.associateBy { it.workerId }
        assertEquals(750.0, saved.getValue(suresh.id).netPay, 0.0)
        assertEquals("paid", saved.getValue(suresh.id).status)
        assertEquals(1500.0, saved.getValue(anita.id).netPay, 0.0)
    }

    @Test
    fun markingPaid_storesWhatIsOwedNow_notWhatWasGeneratedEarlier() {
        worked(suresh, LocalDate.of(2026, 2, 2))
        runBlocking { payroll.generate(2, 2026) }
        worked(suresh, LocalDate.of(2026, 2, 3))
        runBlocking { payroll.togglePaid(row().recordId!!) }
        assertEquals(1500.0, runBlocking { db.payrollDao().find(suresh.id, 2, 2026) }!!.netPay, 0.0)
    }

    @Test
    fun unlockingAPaidMonth_recalculatesIt() {
        worked(suresh, LocalDate.of(2026, 2, 2))
        payFebruary()
        raiseRate(900.0)
        runBlocking { payroll.togglePaid(row().recordId!!) }
        assertEquals("pending", row().status)
        assertEquals(900.0, row().pay.estimatedPay, 0.0)
    }

    @Test
    fun deactivatedWorker_staysInMonthsTheyAreOwedFor_andOnlyThose() {
        worked(suresh, LocalDate.of(2026, 2, 2))
        val salaried = add("Arun", "EL001") { it.copy(payType = PayTypes.MONTHLY, monthlySalary = 28000.0) }
        worked(salaried, LocalDate.of(2026, 2, 14))
        val workers = WorkerRepository(db)
        runBlocking { workers.toggleActive(suresh.id); workers.toggleActive(salaried.id) }

        assertEquals(750.0, row().pay.estimatedPay, 0.0)
        assertEquals(14000.0, row(salaried).pay.estimatedPay, 0.01)
        assertEquals(28000.0, row(salaried, month = 1).pay.estimatedPay, 0.01)
        assertTrue(rows(month = 3).isEmpty())
        val slip = runBlocking { payroll.slip(db.workerDao().byId(suresh.id)!!, 2, 2026) }
        assertEquals(750.0, slip.pay.estimatedPay, 0.0)
    }

    // ── No. 37 ─────────────────────────────────────────────────────────────

    @Test
    fun forgottenCheckOut_isListed_andFlaggedInPayroll_untilClosed() {
        val yesterday = today.minusDays(1)
        worked(suresh, yesterday, left = null)
        worked(suresh, today, left = null) // still at work
        assertEquals(listOf(yesterday), open().map { it.date })
        assertEquals(1, row(month = 3).openDays)

        val result = runBlocking { attendance.checkOutAtShiftEnd(admin, open().map { suresh to it }) }
        assertTrue(open().isEmpty())
        assertEquals(0, row(month = 3).openDays)
        assertEquals(
            yesterday.atTime(18, 0),
            runBlocking { attendance.recordFor(suresh.id, yesterday) }!!.checkOutTime,
        )

        runBlocking { attendance.undo(admin, (result as MarkResult.Ok).undo!!) }
        assertEquals(1, open().size)
    }

    @Test
    fun closingAll_leavesHourlyWorkersForARealTime_andIsAdminOnly() {
        val hourly = add("Rohit", "ST001") { it.copy(payType = PayTypes.HOURLY, hourlyRate = 100.0) }
        val yesterday = today.minusDays(1)
        worked(suresh, yesterday, left = null)
        worked(hourly, yesterday, left = null)
        val byId = listOf(suresh, hourly).associateBy { it.id }
        val entries = open().map { byId.getValue(it.workerId) to it }

        assertTrue(runBlocking { attendance.checkOutAtShiftEnd(supervisor, entries) } is MarkResult.Denied)
        assertEquals(2, open().size)

        val result = runBlocking { attendance.checkOutAtShiftEnd(admin, entries) } as MarkResult.Ok
        assertNotNull(result.undo)
        assertEquals(listOf(hourly.id), open().map { it.workerId })
    }

    @Test
    fun overnightShift_isNotReported_whileItIsStillRunning() {
        val guard = add("Guard", "SE001") { it.copy(startTime = LocalTime.of(20, 0), endTime = LocalTime.of(11, 0)) }
        val yesterday = today.minusDays(1)
        val record = AttendanceRecord(
            workerId = guard.id, date = yesterday, status = AttendanceStatus.PRESENT, checkInTime = yesterday.atTime(20, 0),
        )
        assertFalse(attendance.shiftIsOver(guard, record))
        clock = today.atTime(11, 1)
        assertTrue(attendance.shiftIsOver(guard, record))
    }
}
