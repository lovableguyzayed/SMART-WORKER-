package com.example

import com.example.data.model.AttendanceRecord
import com.example.data.model.AttendanceStatus
import com.example.data.model.ClosureDay
import com.example.data.model.ClosureScope
import com.example.data.model.PayTypes
import com.example.data.model.Project
import com.example.data.model.ProjectAssignment
import com.example.data.model.Worker
import com.example.data.model.WorkerTransaction
import com.example.domain.PayrollCalculator
import com.example.domain.PayrollCalculator.PayInputs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Verifies the Kotlin payroll engine reproduces the Flask reference numbers.
 * Pure JVM test — no Android dependencies, runs with `./gradlew test`.
 */
class PayrollCalculatorTest {

    private val start = LocalDate.of(2024, 5, 1)
    private val end = LocalDate.of(2024, 5, 31)

    private fun rec(d: LocalDate, status: String, cin: LocalTime?, cout: LocalTime?, ot: Int = 0, late: Int = 0) =
        AttendanceRecord(
            workerId = 1, date = d, status = status,
            checkInTime = cin?.let { LocalDateTime.of(d, it) },
            checkOutTime = cout?.let { LocalDateTime.of(d, it) },
            overtimeMinutes = ot, lateMinutes = late,
        )

    private val dailyWorker = Worker(
        id = 1, workerCode = "MA001", fullName = "Ramesh", phone = "1", position = "Mason",
        department = "Masonry", employeeType = "Daily Wage", joinDate = LocalDate.of(2024, 1, 1),
        payType = PayTypes.DAILY, dailyRate = 800.0, halfDayRate = 400.0,
        startTime = LocalTime.of(9, 0), endTime = LocalTime.of(18, 0),
        overtimeEnabled = true, overtimeRate = 100.0, overtimeType = "hour",
        noWorkNoPay = true, halfDayGraceMinutes = 20,
    )

    @Test
    fun dailyWage_fullHalfProRata() {
        val records = listOf(
            rec(start.plusDays(0), "present", LocalTime.of(9, 0), LocalTime.of(18, 0)),
            rec(start.plusDays(1), "present", LocalTime.of(9, 0), LocalTime.of(13, 30)),
            rec(start.plusDays(2), "present", LocalTime.of(9, 0), LocalTime.of(15, 0)),
            rec(start.plusDays(3), "absent", null, null),
        )
        val pay = PayrollCalculator.paySummary(PayInputs(dailyWorker, records, start, end))
        assertEquals(1733.33, pay.basePay, 0.01)
        assertEquals(1, pay.halfDayDays)
        assertEquals(1, pay.proratedDays)
        assertEquals(1, pay.fullDayDays)
        assertEquals(0, pay.paidAbsentDays)
    }

    @Test
    fun noWorkNoPayDisabled_paysAbsentDays() {
        val records = listOf(
            rec(start, "present", LocalTime.of(9, 0), LocalTime.of(18, 0)),
            rec(start.plusDays(1), "absent", null, null),
        )
        val pay = PayrollCalculator.paySummary(PayInputs(dailyWorker.copy(noWorkNoPay = false), records, start, end))
        assertEquals(1600.0, pay.basePay, 0.01)
        assertEquals(1, pay.paidAbsentDays)
    }

    @Test
    fun overtimePay_hourType() {
        val records = listOf(rec(start, "present", LocalTime.of(9, 0), LocalTime.of(20, 0), ot = 120))
        val pay = PayrollCalculator.paySummary(PayInputs(dailyWorker, records, start, end))
        assertEquals(200.0, pay.overtimePay, 0.01)
    }

    private val monthlyWorker = Worker(
        id = 3, workerCode = "EL001", fullName = "Arun", phone = "3", position = "Electrician",
        department = "Electrical", employeeType = "Full Time", joinDate = LocalDate.of(2024, 1, 1),
        payType = PayTypes.MONTHLY, monthlySalary = 26000.0,
        leavePolicyEnabled = true, leaveDeductionPerDay = 1000.0, allowedLeavesPerMonth = 2,
    )

    @Test
    fun monthlyLeave_withinAccrual_noDeduction() {
        val records = (0 until 4).map { rec(start.plusDays(it.toLong()), "leave", null, null).copy(workerId = 3) }
        val pay = PayrollCalculator.paySummary(PayInputs(monthlyWorker, records, start, end, leaveDaysUsedBefore = 0))
        assertEquals(26000.0, pay.basePay, 0.01)
        assertEquals(0.0, pay.leaveDeductions, 0.01)
        assertNotNull(pay.leaveBalance)
        assertEquals(10.0, pay.leaveBalance!!.availableThisMonth, 0.01)
    }

    @Test
    fun monthlyLeave_excess_chargeable() {
        val records = (0 until 4).map { rec(start.plusDays(it.toLong()), "leave", null, null).copy(workerId = 3) }
        val pay = PayrollCalculator.paySummary(PayInputs(monthlyWorker, records, start, end, leaveDaysUsedBefore = 9))
        assertEquals(2, pay.extraLeaveDays)
        assertEquals(2000.0, pay.leaveDeductions, 0.01)
    }

    @Test
    fun hourlyWage_byWorkedMinutes() {
        val hourly = Worker(
            id = 4, workerCode = "ST001", fullName = "Rohit", phone = "4", position = "Steel Fixer",
            department = "Steel", employeeType = "Daily Wage", joinDate = LocalDate.of(2024, 1, 1),
            payType = PayTypes.HOURLY, hourlyRate = 120.0,
            startTime = LocalTime.of(9, 0), endTime = LocalTime.of(18, 0),
        )
        val records = listOf(
            rec(start, "present", LocalTime.of(9, 0), LocalTime.of(17, 0)).copy(workerId = 4),
            rec(start.plusDays(1), "present", LocalTime.of(9, 0), LocalTime.of(13, 0)).copy(workerId = 4),
        )
        val pay = PayrollCalculator.paySummary(PayInputs(hourly, records, start, end))
        assertEquals(1440.0, pay.basePay, 0.01)
    }

    @Test
    fun transactions_earningsAddDeductionsRecover_cancelledIgnored() {
        val records = listOf(rec(start, "present", LocalTime.of(9, 0), LocalTime.of(18, 0)))
        val txns = listOf(
            WorkerTransaction(workerId = 1, txnType = "bonus", amount = 500.0, date = start.plusDays(1)),
            WorkerTransaction(workerId = 1, txnType = "advance", amount = 300.0, date = start.plusDays(2)),
            WorkerTransaction(workerId = 1, txnType = "loan", amount = 100.0, date = start.plusDays(2), status = "cancelled"),
        )
        val pay = PayrollCalculator.paySummary(PayInputs(dailyWorker, records, start, end, transactions = txns))
        assertEquals(500.0, pay.transactionEarnings, 0.01)
        assertEquals(300.0, pay.transactionDeductions, 0.01)
        assertEquals(800.0 + 500.0 - 300.0, pay.estimatedPay, 0.01)
    }

    @Test
    fun projectDelayPenalty_fixed() {
        val projWorker = Worker(
            id = 5, workerCode = "CO001", fullName = "Vijay", phone = "5", position = "Carpenter",
            department = "Carpentry", employeeType = "Contract", joinDate = LocalDate.of(2024, 1, 1),
            payType = PayTypes.PROJECT, projectRate = 50000.0,
        )
        val project = Project(id = 10, name = "Tower A", deadline = LocalDate.of(2024, 5, 10), penaltyType = "fixed", penaltyValue = 500.0, completionDate = end)
        val assignment = ProjectAssignment(id = 1, workerId = 5, projectId = 10, startDate = LocalDate.of(2024, 4, 1))
        val pay = PayrollCalculator.paySummary(
            PayInputs(projWorker, emptyList(), start, end, assignments = listOf(assignment), projectsById = mapOf(10L to project))
        )
        assertEquals(50000.0, pay.basePay, 0.01)
        assertEquals(10500.0, pay.delayPenalty, 0.01)
    }

    private fun day(cin: String, cout: String, status: String = "present") =
        rec(start, status, LocalTime.parse(cin), LocalTime.parse(cout))

    private fun pay(worker: Worker, vararg records: AttendanceRecord) =
        PayrollCalculator.paySummary(PayInputs(worker, records.toList(), start, end))

    // ── No. 6 ──────────────────────────────────────────────────────────────

    @Test
    fun arrivalInsideGrace_isPaidInFull_andOneMinuteLaterIsNot() {
        assertEquals(800.0, pay(dailyWorker, day("09:05", "18:00")).estimatedPay, 0.01)
        assertEquals(800.0, pay(dailyWorker, day("09:10", "18:00")).estimatedPay, 0.01)
        assertEquals(800.0 * 529 / 540, pay(dailyWorker, day("09:11", "18:00", "late")).estimatedPay, 0.01)
    }

    @Test
    fun graceDoesNotHideLeavingEarly() {
        assertEquals(800.0 * 480 / 540, pay(dailyWorker, day("09:05", "17:00")).estimatedPay, 0.01)
    }

    @Test
    fun oneLateArrival_isCutOnce_atWhicheverCutIsBigger() {
        fun policy(rate: Double) = dailyWorker.copy(
            latePolicyEnabled = true, lateDeductionPerUnit = rate, lateDeductionType = "minute",
        )
        val late = day("09:30", "18:00", "late") // half an hour costs 44.44 of the wage
        assertEquals(800.0 - 44.44, pay(policy(1.0), late).estimatedPay, 0.01)
        assertEquals(800.0 - 60.0, pay(policy(2.0), late).estimatedPay, 0.01)
    }

    @Test
    fun latePolicy_stillCutsMonthlySalary_butNotInsideGrace() {
        val w = monthlyWorker.copy(
            startTime = LocalTime.of(9, 0), endTime = LocalTime.of(18, 0),
            latePolicyEnabled = true, lateDeductionPerUnit = 2.0, lateDeductionType = "minute",
        )
        assertEquals(26000.0, pay(w, day("09:05", "18:00")).estimatedPay, 0.01)
        assertEquals(26000.0 - 60.0, pay(w, day("09:30", "18:00", "late")).estimatedPay, 0.01)
    }

    // ── No. 7 ──────────────────────────────────────────────────────────────

    @Test
    fun monthlyWorker_losesOneWorkingDaysPay_forEachAbsentDay() {
        val absences = (0L..2L).map { rec(start.plusDays(it), "absent", null, null) }.toTypedArray()
        val p = pay(monthlyWorker, *absences)
        assertEquals(3000.0, p.absentDeductions, 0.01)
        assertEquals(23000.0, p.estimatedPay, 0.01)
    }

    @Test
    fun monthlyAbsences_neverCutMoreThanTheSalary() {
        val all = (0L..30L).map { rec(start.plusDays(it), "absent", null, null) }.toTypedArray()
        assertEquals(0.0, pay(monthlyWorker, *all).estimatedPay, 0.01)
    }

    @Test
    fun extraLeave_withNoAmountSet_costsOneWorkingDay() {
        val records = (0L..3L).map { rec(start.plusDays(it), "leave", null, null) }
        val p = PayrollCalculator.paySummary(
            PayInputs(monthlyWorker.copy(leaveDeductionPerDay = null), records, start, end, leaveDaysUsedBefore = 9),
        )
        assertEquals(2000.0, p.leaveDeductions, 0.01)
    }

    @Test
    fun monthlySalary_coversOnlyTheDaysEmployed() {
        val joined = monthlyWorker.copy(joinDate = LocalDate.of(2024, 5, 17))
        assertEquals(26000.0 * 15 / 31, pay(joined).estimatedPay, 0.01)
        assertEquals(0.0, pay(monthlyWorker.copy(joinDate = LocalDate.of(2024, 6, 1))).estimatedPay, 0.01)
        val left = PayInputs(monthlyWorker, emptyList(), start, end, lastWorkedDay = LocalDate.of(2024, 5, 10))
        assertEquals(26000.0 * 10 / 31, PayrollCalculator.paySummary(left).estimatedPay, 0.01)
    }

    @Test
    fun projectRate_isPaidOnce_inTheMonthItFinishes() {
        val w = dailyWorker.copy(payType = PayTypes.PROJECT, projectRate = 50000.0)
        val began = ProjectAssignment(id = 1, workerId = 1, projectId = 10, startDate = LocalDate.of(2024, 3, 1))
        fun paid(month: Int, project: Project, vararg own: ProjectAssignment): Double {
            val ym = java.time.YearMonth.of(2024, month)
            return PayrollCalculator.paySummary(
                PayInputs(w, emptyList(), ym.atDay(1), ym.atEndOfMonth(), assignments = own.toList(), projectsById = mapOf(10L to project)),
            ).basePay
        }
        val running = Project(id = 10, name = "Tower A")
        val done = running.copy(completionDate = LocalDate.of(2024, 5, 20), status = "completed")
        assertEquals(listOf(0.0, 0.0, 0.0), (4..6).map { paid(it, running, began) })
        assertEquals(listOf(0.0, 50000.0, 0.0), (4..6).map { paid(it, done, began) })

        val ended = began.copy(status = "completed", endDate = LocalDate.of(2024, 4, 15))
        assertEquals(listOf(50000.0, 0.0), (4..5).map { paid(it, done, ended) })
        val moved = began.copy(status = "transferred", endDate = LocalDate.of(2024, 4, 15))
        assertEquals(listOf(0.0, 50000.0), (4..5).map { paid(it, done, moved) })
    }

    @Test
    fun lateDetection_respectsGraceWindow() {
        val w = dailyWorker.copy(lateGraceMinutes = 10)
        assertFalse(PayrollCalculator.isLateCheckIn(w, start, LocalDateTime.of(start, LocalTime.of(9, 8))))
        assertTrue(PayrollCalculator.isLateCheckIn(w, start, LocalDateTime.of(start, LocalTime.of(9, 15))))
    }

    @Test
    fun closureScope_companyHitsAll_siteNeedsAssignment() {
        val company = ClosureDay(id = 1, date = start, reason = "Holi", scope = ClosureScope.COMPANY)
        assertTrue(PayrollCalculator.closureAppliesToWorker(company, emptyList()))
        val site = ClosureDay(id = 2, date = start, reason = "Shut", scope = ClosureScope.SITE, siteId = 99)
        val assignment = ProjectAssignment(id = 1, workerId = 5, projectId = 10, startDate = LocalDate.of(2024, 4, 1))
        assertFalse(PayrollCalculator.closureAppliesToWorker(site, listOf(assignment)))
    }

    // ── No. 40 ─────────────────────────────────────────────────────────────

    @Test
    fun closureExtra_isItsOwnLine_andTheLinesAddUpToGross() {
        val worker = monthlyWorker.copy(
            overtimeEnabled = true, overtimeRate = 33.33, overtimeType = "hour",
            closureExtraPayEnabled = true, closureCalculationMethod = "daily_percent", closureExtraPercentage = 33.3,
        )
        val records = (0 until 5).map {
            rec(start.plusDays(it.toLong()), "present", LocalTime.of(9, 0), LocalTime.of(18, 0))
                .copy(workerId = worker.id, overtimeMinutes = 25)
        }
        val holi = ClosureDay(id = 1, date = start, reason = "Holi", scope = ClosureScope.COMPANY, allowAttendance = true)
        val bonus = WorkerTransaction(workerId = worker.id, txnType = "bonus", amount = 100.55, date = start)

        val plain = PayrollCalculator.paySummary(PayInputs(worker, records, start, end, transactions = listOf(bonus)))
        val pay = PayrollCalculator.paySummary(
            PayInputs(worker, records, start, end, transactions = listOf(bonus), closures = listOf(holi)),
        )

        assertTrue(pay.closureExtraPay > 0)
        assertEquals(plain.basePay, pay.basePay, 0.011)
        assertEquals(pay.grossPay, pay.basePay + pay.closureExtraPay + pay.overtimePay + pay.transactionEarnings, 0.001)
        assertEquals(pay.estimatedPay, pay.grossPay - pay.totalDeductions, 0.011)
        // The extra is still paid, once.
        assertEquals(plain.estimatedPay + pay.closureExtraPay, pay.estimatedPay, 0.011)
    }
}
