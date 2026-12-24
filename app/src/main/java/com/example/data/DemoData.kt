package com.example.data

import androidx.room.withTransaction
import com.example.data.db.AppDatabase
import com.example.data.model.AttendanceRecord
import com.example.data.model.AttendanceStatus
import com.example.data.model.CompanySetting
import com.example.data.model.PayTypes
import com.example.data.model.Project
import com.example.data.model.ProjectAssignment
import com.example.data.model.Site
import com.example.data.model.Worker
import com.example.data.model.WorkerTransaction
import com.example.data.repo.AuthRepository
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Invented workers for trying the app out. Only ever added on request; versions
 * before 2.3 put them into every new install, so [remove] also cleans those up.
 */
class DemoData(private val db: AppDatabase) {

    private data class Seed(val name: String, val phone: String, val dept: String, val role: String, val pay: String, val rate: Double)

    private val seeds = listOf(
        Seed("Ramesh Kumar", "9876500001", "Masonry", "Mason", PayTypes.DAILY, 750.0),
        Seed("Suresh Yadav", "9876500002", "Helper", "Helper", PayTypes.DAILY, 500.0),
        Seed("Arun Kumar", "9876500003", "Electrical", "Electrician", PayTypes.MONTHLY, 22000.0),
        Seed("Vijay Singh", "9876500004", "Carpentry", "Carpenter", PayTypes.DAILY, 800.0),
        Seed("Deepak Verma", "9876500005", "Plumbing", "Plumber", PayTypes.DAILY, 700.0),
        Seed("Mohammad Ali", "9876500006", "Masonry", "Mason", PayTypes.DAILY, 750.0),
        Seed("Rohit Sharma", "9876500007", "Steel Fixing", "Steel Fixer", PayTypes.HOURLY, 120.0),
        Seed("Sanjay Patel", "9876500008", "Painting", "Painter", PayTypes.DAILY, 650.0),
    )

    /** Name and phone must both still match: a demo entry edited into a real worker is real. */
    private fun isDemo(w: Worker) = seeds.any { it.name == w.fullName && it.phone == w.phone }

    val workers: Flow<List<Worker>> = db.workerDao().all().map { all -> all.filter(::isDemo) }

    /** Returns a problem, or null once added. Refused as soon as there is any worker. */
    suspend fun add(): String? = db.withTransaction {
        if (db.workerDao().count() > 0) return@withTransaction "Demo sirf khali app mein dal sakta hai."
        insert()
        null
    }

    /**
     * Delete the demo workers with everything recorded for them, then the demo
     * site, project, account and company details, unless something real uses them.
     */
    suspend fun remove(): Int = db.withTransaction {
        val demo = db.workerDao().allOnce().filter(::isDemo)
        val sql = db.openHelper.writableDatabase
        for (w in demo) {
            for (table in PER_WORKER_TABLES) sql.execSQL("DELETE FROM `$table` WHERE workerId = ?", arrayOf<Any>(w.id))
            db.workerDao().delete(w)
        }

        db.userDao().allOnce()
            .filter { it.username == "supervisor" && AuthRepository.verifyPassword("super123", it.passwordHash) }
            .forEach { db.userDao().delete(it) }
        val users = db.userDao().allOnce()

        for (p in db.projectDao().allOnce().filter { it.name == PROJECT && it.description == PROJECT_NOTE }) {
            if (db.projectDao().referenceCount(p.id) == 0 && users.none { p.id in it.projectIdList }) db.projectDao().delete(p)
        }
        for (s in db.siteDao().allOnce().filter { (it.name to it.address) in SITES }) {
            val used = db.siteDao().referenceCount(s.id) > 0 || users.any { s.id in it.siteIdList } ||
                db.projectDao().allOnce().any { it.siteId == s.id } || db.attendanceDao().countAtSite(s.id) > 0
            if (!used) db.siteDao().delete(s)
        }

        db.companyDao().once()?.let { c ->
            fun real(value: String, demoValue: String, empty: String = "") = if (value == demoValue) empty else value
            db.companyDao().upsert(
                c.copy(
                    name = real(c.name, "Smart Worker Constructions", CompanySetting().name),
                    address = real(c.address, "Green Valley Tower, Lucknow, Uttar Pradesh"),
                    phone = real(c.phone, "+91 98765 43210"),
                    email = real(c.email, "hr@smartworker.in"),
                    website = real(c.website, "www.smartworker.in"),
                    gstNumber = real(c.gstNumber, "09ABCDE1234F1Z5"),
                ),
            )
        }
        demo.size
    }

    private suspend fun insert() {
        val siteId = db.siteDao().upsert(Site(name = SITES[0].first, address = SITES[0].second))
        db.siteDao().upsert(Site(name = SITES[1].first, address = SITES[1].second))
        val projectId = db.projectDao().upsert(
            Project(
                name = PROJECT, description = PROJECT_NOTE, siteId = siteId,
                startDate = LocalDate.now().minusMonths(3), deadline = LocalDate.now().plusMonths(2), status = "active",
            )
        )

        val today = LocalDate.now()
        seeds.forEachIndexed { index, s ->
            val prefix = s.dept.take(2).uppercase()
            val code = "%s%03d".format(prefix, index + 1)
            val worker = Worker(
                workerCode = code,
                fullName = s.name,
                phone = s.phone,
                position = s.role,
                department = s.dept,
                employeeType = if (s.pay == PayTypes.MONTHLY) "Full Time" else "Daily Wage",
                joinDate = today.minusMonths(6),
                payType = s.pay,
                dailyRate = if (s.pay == PayTypes.DAILY) s.rate else null,
                monthlySalary = if (s.pay == PayTypes.MONTHLY) s.rate else null,
                hourlyRate = if (s.pay == PayTypes.HOURLY) s.rate else null,
                startTime = LocalTime.of(9, 0),
                endTime = LocalTime.of(18, 0),
                overtimeEnabled = true,
                overtimeRate = if (s.pay == PayTypes.HOURLY) s.rate * 1.5 else 100.0,
                overtimeType = "hour",
                leavePolicyEnabled = s.pay == PayTypes.MONTHLY,
                leaveDeductionPerDay = if (s.pay == PayTypes.MONTHLY) s.rate / 26.0 else null,
            )
            val workerId = db.workerDao().insert(worker)
            db.assignmentDao().upsert(
                ProjectAssignment(workerId = workerId, projectId = projectId, siteId = siteId, startDate = today.minusMonths(3))
            )

            // A fortnight of attendance so dashboards/payroll have real data.
            for (offset in 0..13) {
                val d = today.minusDays(offset.toLong())
                if (d.dayOfWeek.value == 7) continue // Sundays off
                val status = when {
                    offset % 9 == 4 -> AttendanceStatus.ABSENT
                    offset % 7 == 3 -> AttendanceStatus.LATE
                    else -> AttendanceStatus.PRESENT
                }
                val checkIn = if (status == AttendanceStatus.LATE) d.atTime(9, 35) else d.atTime(9, 0)
                val checkOut = if (status != AttendanceStatus.ABSENT) d.atTime(18, if (offset % 5 == 0) 45 else 0) else null
                val worked = if (checkOut != null) java.time.Duration.between(checkIn, checkOut).toMinutes().toInt() else 0
                db.attendanceDao().upsert(
                    AttendanceRecord(
                        workerId = workerId,
                        date = d,
                        status = status,
                        checkInTime = if (status != AttendanceStatus.ABSENT) checkIn else null,
                        checkOutTime = checkOut,
                        overtimeMinutes = maxOf(worked - 9 * 60, 0),
                        lateMinutes = if (status == AttendanceStatus.LATE) 35 else 0,
                        markedBy = 1,
                        siteId = siteId,
                    )
                )
            }

            if (index == 0) {
                db.transactionDao().upsert(
                    WorkerTransaction(workerId = workerId, txnType = "advance", amount = 2000.0, date = today.minusDays(5), description = "Festival advance")
                )
            }
        }
    }

    private companion object {
        val SITES = listOf(
            "Green Valley Tower" to "Sector 12, Lucknow",
            "Sunrise Residency" to "Gomti Nagar, Lucknow",
        )
        const val PROJECT = "Tower A – Structure"
        const val PROJECT_NOTE = "Main tower structural work"
        val PER_WORKER_TABLES = listOf(
            "attendance_records", "worker_transactions", "payroll_records",
            "project_assignments", "worker_modifications", "leave_adjustments",
        )
    }
}
