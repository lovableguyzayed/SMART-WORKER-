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
import com.example.data.repo.AttendanceAction.CheckIn
import com.example.data.repo.AttendanceAction.CheckOut
import com.example.data.repo.AttendanceAction.Edit
import com.example.data.repo.AttendanceAction.Remove
import com.example.data.repo.AttendanceAction.SetStatus
import com.example.data.repo.AttendanceAction
import com.example.data.repo.AttendanceRepository
import com.example.data.repo.AttendanceRepository.MarkResult
import com.example.domain.PayrollCalculator
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Attendance rules against a real database, with the clock fixed. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [34])
class AttendanceRulesTest {

    private val today = LocalDate.of(2026, 3, 10)
    private val yesterday = today.minusDays(1)
    private var clock: LocalDateTime = today.atTime(9, 5)

    private val admin = User(id = 1, username = "a", passwordHash = "", fullName = "Malik", role = Roles.ADMIN)
    private val supervisor = User(id = 2, username = "s", passwordHash = "", fullName = "Munshi", role = Roles.ATTENDANCE)

    private lateinit var db: AppDatabase
    private lateinit var repo: AttendanceRepository
    private lateinit var suresh: Worker

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        repo = AttendanceRepository(db) { clock }
        suresh = add("Suresh", "MA001")
    }

    private fun add(name: String, code: String, start: LocalTime = LocalTime.of(9, 0), end: LocalTime = LocalTime.of(18, 0)): Worker {
        val w = Worker(
            workerCode = code, fullName = name, phone = "9", position = "Mason", department = "Masonry",
            employeeType = "Daily Wage", joinDate = today.minusMonths(3), payType = PayTypes.DAILY, dailyRate = 750.0,
            startTime = start, endTime = end,
        )
        return runBlocking { w.copy(id = db.workerDao().insert(w)) }
    }

    private fun act(action: AttendanceAction, date: LocalDate = today, who: User = admin, worker: Worker = suresh) =
        runBlocking { repo.act(who, worker, date, action) }

    private fun entry(date: LocalDate = today, worker: Worker = suresh): AttendanceRecord? =
        runBlocking { repo.recordFor(worker.id, date) }

    private fun wage(date: LocalDate = today, worker: Worker = suresh) =
        PayrollCalculator.dailyWageForRecord(worker, entry(date, worker)).first

    private fun undo(result: MarkResult) = runBlocking { repo.undo(admin, (result as MarkResult.Ok).undo!!) }

    // ── No. 4: the same tap must never close a shift ───────────────────────

    @Test
    fun checkingInTwice_isRefused_andTheShiftStaysOpen() {
        act(CheckIn())
        clock = clock.plusMinutes(1)
        assertTrue(act(CheckIn()) is MarkResult.Denied)
        assertNull(entry()!!.checkOutTime)
        assertEquals(750.0, wage(), 0.0)
    }

    @Test
    fun checkOut_closesTheShift_onlyOnce() {
        act(CheckIn(LocalTime.of(9, 0)))
        clock = today.atTime(18, 0)
        assertTrue(act(CheckOut()) is MarkResult.Ok)
        assertEquals(750.0, wage(), 0.0)
        clock = today.atTime(20, 0)
        assertTrue(act(CheckOut()) is MarkResult.Denied)
        assertEquals(today.atTime(18, 0), entry()!!.checkOutTime)
    }

    @Test
    fun checkOut_withoutCheckIn_isRefused() {
        assertTrue(act(CheckOut()) is MarkResult.Denied)
        assertNull(entry())
    }

    // ── No. 5: past days, correcting times, undo ───────────────────────────

    @Test
    fun forgottenCheckOut_closedTheNextDay_paysTheFullDay() {
        clock = yesterday.atTime(9, 0)
        act(CheckIn(), yesterday)
        clock = today.atTime(8, 0)
        act(CheckOut(), yesterday)
        assertEquals(yesterday.atTime(18, 0), entry(yesterday)!!.checkOutTime)
        assertEquals(750.0, wage(yesterday), 0.0) // was 375
    }

    @Test
    fun missedDay_filledInLater_isOnTime() {
        act(CheckIn(), yesterday)
        val e = entry(yesterday)!!
        assertEquals(AttendanceStatus.PRESENT, e.status) // was late by 180 minutes
        assertEquals(0, e.lateMinutes)
        assertEquals(yesterday.atTime(9, 0), e.checkInTime)
    }

    @Test
    fun adminCanCorrectBothTimes() {
        act(CheckIn(), yesterday)
        act(Edit(AttendanceStatus.PRESENT, LocalTime.of(9, 0), LocalTime.of(13, 30)), yesterday)
        assertEquals(375.0, wage(yesterday), 0.0)
        act(Edit(AttendanceStatus.PRESENT, LocalTime.of(9, 0), LocalTime.of(18, 0)), yesterday)
        assertEquals(750.0, wage(yesterday), 0.0)
    }

    @Test
    fun leavingBeforeArriving_isRefused_andNothingChanges() {
        act(CheckIn(), yesterday)
        val before = entry(yesterday)
        assertTrue(act(Edit(AttendanceStatus.PRESENT, LocalTime.of(12, 0), LocalTime.of(10, 0)), yesterday) is MarkResult.Denied)
        assertEquals(before, entry(yesterday))
    }

    @Test
    fun undo_putsBackExactlyWhatWasThere() {
        val firstMark = act(CheckIn())
        undo(firstMark)
        assertNull(entry())

        act(CheckIn())
        val open = entry()
        clock = clock.plusMinutes(2)
        undo(act(CheckOut()))
        assertEquals(open, entry())
        undo(act(SetStatus(AttendanceStatus.ABSENT)))
        assertEquals(open, entry())
        undo(act(Remove))
        assertEquals(open, entry())
    }

    @Test
    fun undo_neverOverwritesANewerChange() {
        val old = act(CheckIn())
        act(SetStatus(AttendanceStatus.LEAVE))
        undo(old)
        assertEquals(AttendanceStatus.LEAVE, entry()!!.status)
    }

    @Test
    fun timeThatHasNotComeYet_isRefused() {
        assertTrue(act(CheckIn(LocalTime.of(23, 0))) is MarkResult.Denied)
        assertTrue(act(CheckIn(), today.plusDays(1)) is MarkResult.Denied)
        assertTrue(act(SetStatus(AttendanceStatus.LEAVE), today.plusDays(1)) is MarkResult.Ok)
    }

    @Test
    fun overnightShift_endsTheNextMorning() {
        val guard = add("Guard", "SE001", LocalTime.of(20, 0), LocalTime.of(5, 0))
        act(CheckIn(), yesterday, worker = guard)
        act(CheckOut(), yesterday, worker = guard)
        assertEquals(today.atTime(5, 0), entry(yesterday, guard)!!.checkOutTime)
        assertEquals(750.0, wage(yesterday, guard), 0.0)
    }

    @Test
    fun supervisor_canCheckInAndOut_butNotChooseTimesOrChangeEntries() {
        assertTrue(act(CheckIn(LocalTime.of(8, 0)), who = supervisor) is MarkResult.Denied)
        assertTrue(act(SetStatus(AttendanceStatus.ABSENT), who = supervisor) is MarkResult.Denied)
        assertTrue(act(CheckIn(), who = supervisor) is MarkResult.Ok)
        assertTrue(act(Remove, who = supervisor) is MarkResult.Denied)
        assertTrue(act(Edit(AttendanceStatus.PRESENT, LocalTime.of(8, 0), null), who = supervisor) is MarkResult.Denied)
        clock = today.atTime(18, 0)
        assertTrue(act(CheckOut(), who = supervisor) is MarkResult.Ok)
    }

    // ── No. 16: "All present" only fills the gaps ──────────────────────────

    @Test
    fun allPresent_leavesExistingEntriesAlone_andUndoRemovesOnlyItsOwn() {
        val onLeave = add("Leave", "MA002")
        val leftEarly = add("Early", "MA003")
        val unmarked = add("Unmarked", "MA004")
        act(SetStatus(AttendanceStatus.LEAVE), worker = onLeave)
        act(CheckIn(LocalTime.of(9, 0)), worker = leftEarly)
        clock = today.atTime(11, 0)
        act(CheckOut(), worker = leftEarly)
        act(SetStatus(AttendanceStatus.ABSENT))
        val before = listOf(entry(), entry(worker = onLeave), entry(worker = leftEarly))

        val result = runBlocking { repo.markRestPresent(admin, today) }

        assertEquals(before, listOf(entry(), entry(worker = onLeave), entry(worker = leftEarly)))
        // Pressed at 11:00, but they came for the shift.
        assertEquals(today.atTime(9, 0), entry(worker = unmarked)!!.checkInTime)

        undo(result)
        assertNull(entry(worker = unmarked))
        assertEquals(before, listOf(entry(), entry(worker = onLeave), entry(worker = leftEarly)))
    }
}
