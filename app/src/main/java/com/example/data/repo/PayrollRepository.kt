package com.example.data.repo

import androidx.room.withTransaction
import com.example.data.db.AppDatabase
import com.example.data.model.AttendanceRecord
import com.example.data.model.AttendanceStatus
import com.example.data.model.ClosureDay
import com.example.data.model.PayrollRecord
import com.example.data.model.Project
import com.example.data.model.ProjectAssignment
import com.example.data.model.Worker
import com.example.data.model.WorkerTransaction
import com.example.domain.PayrollCalculator
import java.time.LocalDate
import java.time.YearMonth

class PayrollRepository(
    private val db: AppDatabase,
    private val today: () -> LocalDate = { LocalDate.now() },
) {

    data class PayrollRow(
        val worker: Worker,
        val attendance: PayrollCalculator.AttendanceSummary,
        val pay: PayrollCalculator.PaySummary,
        val status: String, // unsaved, pending, paid
        val recordId: Long?,
        /** Past days with an arrival but no leaving time; their pay is a guess. */
        val openDays: Int = 0,
    )

    data class PayrollTotals(
        val totalGross: Double,
        val totalDeductions: Double,
        val totalNet: Double,
        val paidCount: Int,
        val pendingCount: Int,
        val workerCount: Int,
    )

    /** Everything one month's calculation reads, loaded once for all workers. */
    private class MonthData(
        val month: Int,
        val year: Int,
        val projectsById: Map<Long, Project>,
        val assignments: Map<Long, List<ProjectAssignment>>,
        val closures: List<ClosureDay>,
        val attendance: Map<Long, List<AttendanceRecord>>,
        val transactions: Map<Long, List<WorkerTransaction>>,
        val saved: Map<Long, PayrollRecord>,
    ) {
        val start: LocalDate = YearMonth.of(year, month).atDay(1)
        val end: LocalDate = YearMonth.of(year, month).atEndOfMonth()
    }

    private suspend fun load(month: Int, year: Int): MonthData {
        val ym = YearMonth.of(year, month)
        val start = ym.atDay(1)
        val end = ym.atEndOfMonth()
        return MonthData(
            month = month,
            year = year,
            projectsById = db.projectDao().allOnce().associateBy { it.id },
            assignments = db.assignmentDao().allOnce().groupBy { it.workerId },
            closures = db.closureDao().betweenDates(start, end),
            attendance = db.attendanceDao().betweenDates(start, end).sortedBy { it.date }.groupBy { it.workerId },
            transactions = db.transactionDao().activeBetween(start, end).groupBy { it.workerId },
            saved = db.payrollDao().forMonthOnce(month, year).associateBy { it.workerId },
        )
    }

    /**
     * One worker's month. A paid month shows the figures it was paid at; a
     * later rate, attendance or advance change is reported beside them, never
     * written over them.
     */
    private suspend fun rowFor(worker: Worker, data: MonthData): PayrollRow {
        val records = data.attendance[worker.id].orEmpty()
        val live = PayrollCalculator.paySummary(
            PayrollCalculator.PayInputs(
                worker = worker,
                records = records,
                periodStart = data.start,
                periodEnd = data.end,
                transactions = data.transactions[worker.id].orEmpty(),
                assignments = data.assignments[worker.id].orEmpty(),
                projectsById = data.projectsById,
                closures = data.closures,
                leaveAdjustments = db.leaveAdjustmentDao().forWorkerOnce(worker.id),
                leaveDaysUsedBefore = db.attendanceDao().leaveDaysBefore(worker.id, data.start),
                lastWorkedDay = if (worker.status == "active") null
                else db.attendanceDao().lastEmployedRecord(worker.id)?.date ?: worker.updatedAt.toLocalDate(),
            )
        )
        val saved = data.saved[worker.id]
        val pay = if (saved?.status == "paid") {
            live.asPaid(saved.grossPay, saved.deductions, saved.netPay, saved.presentDays)
        } else {
            live
        }
        return PayrollRow(
            worker = worker,
            attendance = PayrollCalculator.attendanceSummary(records),
            pay = pay,
            status = saved?.status ?: "unsaved",
            recordId = saved?.id,
            openDays = records.count {
                it.date < today() && it.checkInTime != null && it.checkOutTime == null &&
                    it.status in listOf(AttendanceStatus.PRESENT, AttendanceStatus.LATE)
            },
        )
    }

    /** Build one payroll row per worker for the given month, computing the full
     *  pay summary from attendance, transactions, closures & projects.
     *
     *  A deactivated worker stays listed for any month they earned something or
     *  have attendance, transactions or saved payroll in: leaving does not
     *  cancel what is owed.
     *
     *  @param siteId when non-null, only workers posted to that site during the
     *  period are included — either through a direct site assignment or through
     *  a project that belongs to the site.
     */
    suspend fun buildRows(month: Int, year: Int, siteId: Long? = null): Pair<List<PayrollRow>, PayrollTotals> {
        val data = load(month, year)
        val rows = db.workerDao().allOnce().filter { w ->
            siteId == null || data.assignments[w.id].orEmpty().any { a ->
                overlaps(a.startDate, a.endDate, data.start, data.end) &&
                    (a.siteId == siteId || a.projectId?.let { data.projectsById[it]?.siteId } == siteId)
            }
        }.map { rowFor(it, data) }.filter { row ->
            val id = row.worker.id
            row.worker.status == "active" || row.pay.grossPay > 0 ||
                id in data.attendance || id in data.transactions || id in data.saved
        }

        val paidCount = rows.count { it.status == "paid" }
        val totals = PayrollTotals(
            totalGross = PayrollCalculator.round2(rows.sumOf { it.pay.grossPay }),
            totalDeductions = PayrollCalculator.round2(rows.sumOf { it.pay.totalDeductions }),
            totalNet = PayrollCalculator.round2(rows.sumOf { it.pay.estimatedPay }),
            paidCount = paidCount,
            pendingCount = rows.size - paidCount,
            workerCount = rows.size,
        )
        return rows to totals
    }

    /** True when an assignment's [start, end] window touches the payroll period. */
    private fun overlaps(
        from: LocalDate,
        to: LocalDate?,
        periodStart: LocalDate,
        periodEnd: LocalDate,
    ): Boolean = from <= periodEnd && (to == null || to >= periodStart)

    data class Generated(val saved: Int, val keptPaid: Int)

    /** Persist the computed payroll for the month. Paid workers are left exactly
     *  as they were paid. Honours the same site filter as [buildRows]. */
    suspend fun generate(month: Int, year: Int, siteId: Long? = null): Generated = db.withTransaction {
        val (paid, open) = buildRows(month, year, siteId).first.partition { it.status == "paid" }
        for (row in open) save(row, month, year, "pending")
        Generated(saved = open.size, keptPaid = paid.size)
    }

    private suspend fun save(row: PayrollRow, month: Int, year: Int, status: String) {
        val existing = db.payrollDao().find(row.worker.id, month, year)
        val record = (existing ?: PayrollRecord(
            workerId = row.worker.id, month = month, year = year,
            totalDays = 0, presentDays = 0, grossPay = 0.0, netPay = 0.0,
        )).copy(
            totalDays = row.attendance.totalMarkedDays,
            presentDays = row.pay.paidDays,
            overtimeHours = PayrollCalculator.round2(row.pay.overtimeMinutes / 60.0),
            grossPay = row.pay.grossPay,
            deductions = row.pay.totalDeductions,
            netPay = row.pay.estimatedPay,
            status = status,
        )
        db.payrollDao().upsert(record)
    }

    /** Marking paid stores the amount as it stands now, which is what was on screen. */
    suspend fun togglePaid(recordId: Long) = db.withTransaction {
        val record = db.payrollDao().byId(recordId) ?: return@withTransaction
        if (record.status == "paid") {
            db.payrollDao().upsert(record.copy(status = "pending"))
            return@withTransaction
        }
        val worker = db.workerDao().byId(record.workerId) ?: return@withTransaction
        val row = rowFor(worker, load(record.month, record.year))
        save(row, record.month, record.year, "paid")
    }

    suspend fun slip(worker: Worker, month: Int, year: Int): PayrollRow = rowFor(worker, load(month, year))

    suspend fun historyForWorker(workerId: Long, limit: Int = 12): List<PayrollRecord> =
        db.payrollDao().historyForWorker(workerId, limit)
}
