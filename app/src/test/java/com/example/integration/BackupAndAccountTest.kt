package com.example.integration

import android.app.Application
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.AppContainer
import com.example.data.BackupManager.BackupException
import com.example.data.db.AppDatabase
import com.example.data.model.AttendanceRecord
import com.example.data.model.AttendanceStatus
import com.example.data.model.PayTypes
import com.example.data.model.ProjectAssignment
import com.example.data.model.Roles
import com.example.data.model.Site
import com.example.data.model.User
import com.example.data.model.Worker
import com.example.data.model.WorkerTransaction
import com.example.data.repo.AttendanceAction
import com.example.data.repo.AttendanceRepository.MarkResult
import com.example.data.repo.AuthRepository
import com.example.data.repo.AuthRepository.LoginResult
import com.example.data.repo.AuthRepository.PasswordResult
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Backup, restore, demo data, passwords and what an attendance user may reach. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, sdk = [34])
class BackupAndAccountTest {

    private val today = LocalDate.now()
    private lateinit var c: AppContainer

    @Before
    fun setUp() { c = phone() }

    private fun phone(): AppContainer {
        val app = RuntimeEnvironment.getApplication()
        return AppContainer(
            app, Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build(),
        )
    }

    private fun owner(on: AppContainer = c): String = runBlocking {
        val r = on.authRepository.createOwner("Malik & Sons", "Malik", "malik", "pakka99")
        (r as PasswordResult.Ok).recoveryCode!!
    }

    private fun add(name: String, code: String, photo: String? = null, phone: String = "9000000000"): Worker {
        val w = Worker(
            workerCode = code, fullName = name, phone = phone, position = "Mason", department = "Masonry",
            employeeType = "Daily Wage", joinDate = today.minusMonths(2), payType = PayTypes.DAILY, dailyRate = 512.5,
            profileImage = photo,
        )
        return runBlocking { w.copy(id = c.db.workerDao().insert(w)) }
    }

    private fun came(w: Worker, date: LocalDate = today.minusDays(1)) = runBlocking {
        c.db.attendanceDao().upsert(
            AttendanceRecord(workerId = w.id, date = date, status = AttendanceStatus.PRESENT, checkInTime = date.atTime(9, 0)),
        )
    }

    private fun dump(on: AppContainer): Map<String, List<Any?>> = runBlocking {
        val db = on.db
        mapOf(
            "users" to db.userDao().allOnce(),
            "workers" to db.workerDao().allOnce().map { it.copy(profileImage = null) },
            "attendance" to db.attendanceDao().betweenDates(LocalDate.of(2000, 1, 1), LocalDate.of(2100, 1, 1)).sortedBy { it.id },
            "transactions" to db.transactionDao().activeBetween(LocalDate.of(2000, 1, 1), LocalDate.of(2100, 1, 1)).sortedBy { it.id },
            "payroll" to db.payrollDao().forMonthOnce(today.monthValue, today.year).sortedBy { it.id },
            "assignments" to db.assignmentDao().allOnce().sortedBy { it.id },
            "sites" to db.siteDao().allOnce().sortedBy { it.id },
            "projects" to db.projectDao().allOnce().sortedBy { it.id },
            "departments" to db.departmentDao().all().first(),
            "company" to listOf(db.companyDao().once()),
        )
    }

    private fun backup(): File = File(RuntimeEnvironment.getApplication().cacheDir, "test-${System.nanoTime()}.zip").also {
        runBlocking { c.backupManager.saveTo(Uri.fromFile(it)) }
    }

    private fun refused(work: suspend () -> Unit): String = try {
        runBlocking { work() }
        fail("Should have been refused")
        ""
    } catch (e: BackupException) {
        e.message!!
    }

    // ── No. 11 ─────────────────────────────────────────────────────────────

    @Test
    fun backup_bringsEverythingBack_onAnotherPhone() {
        val code = owner()
        runBlocking { c.demoData.add() }
        val photo = File(RuntimeEnvironment.getApplication().filesDir, "face.jpg").apply { writeText("picture") }
        val imran = add("Imran \"Bhai\" शेख", "ZZ001", photo.absolutePath)
        came(imran)
        runBlocking {
            c.db.transactionDao().upsert(
                WorkerTransaction(workerId = imran.id, txnType = "advance", amount = 1234.56, date = today, description = "घर"),
            )
            c.payrollRepository.generate(today.monthValue, today.year)
        }
        val before = dump(c)
        val file = backup()
        assertNotNull(c.backupManager.lastSaved.value)
        photo.delete()

        c = phone()
        c.authRepository.recoveryHash = null
        val ready = runBlocking { c.backupManager.open(Uri.fromFile(file)) }
        assertEquals(9, ready.info.workers)
        assertEquals("Malik & Sons", ready.info.company)
        runBlocking { c.backupManager.restore(ready.file) }

        assertEquals(before, dump(c))
        val restored = runBlocking { c.db.workerDao().byCode("ZZ001") }!!
        assertEquals("picture", File(restored.profileImage!!).readText())
        assertNull(c.authRepository.currentUser.value)
        assertTrue(runBlocking { c.authRepository.login("malik", "pakka99") } is LoginResult.Success)
        assertTrue(runBlocking { c.authRepository.resetWithRecoveryCode(code, "naya-pass") } is PasswordResult.Ok)
    }

    @Test
    fun restoring_keepsACopyOfWhatWasThere_soAMistakeCanBeUndone() {
        owner()
        add("Purana", "MA001")
        val old = backup()
        add("Naya", "MA002")
        val current = dump(c)

        runBlocking { c.backupManager.restore(old) }
        assertEquals(1, runBlocking { c.db.workerDao().count() })

        val copy = c.backupManager.safetyCopies.value.first()
        assertEquals(2, copy.info.workers)
        runBlocking { c.backupManager.restore(copy.file) }
        assertEquals(current, dump(c))
    }

    @Test
    fun brokenOrForeignFiles_areRefused_andNothingChanges() {
        owner()
        add("Suresh", "MA001")
        val good = backup()
        val before = dump(c)
        val dir = good.parentFile!!

        val cut = File(dir, "cut.zip").apply { writeBytes(good.readBytes().copyOf((good.length() * 2 / 3).toInt())) }
        val text = File(dir, "text.zip").apply { writeText("hello") }
        val flipped = File(dir, "flipped.zip").apply {
            writeBytes(good.readBytes().also { b -> for (i in 60..90) b[i] = (b[i] + 1).toByte() })
        }
        for (bad in listOf(cut, text, flipped)) {
            refused { c.backupManager.open(Uri.fromFile(bad)) }
            refused { c.backupManager.restore(bad) }
        }
        assertEquals(before, dump(c))
    }

    @Test
    fun aRestoreThatFailsHalfway_leavesTheDataAlone() {
        owner()
        came(add("Suresh", "MA001"))
        val before = dump(c)
        fun zip(name: String, schema: Int, data: String) = File(RuntimeEnvironment.getApplication().cacheDir, name).apply {
            ZipOutputStream(outputStream()).use { z ->
                z.putNextEntry(ZipEntry("info.json"))
                z.write(
                    """{"format":1,"schema":$schema,"createdAt":"2026-01-01T10:00:00","company":"X","workers":0,"attendance":0}"""
                        .toByteArray(),
                )
                z.putNextEntry(ZipEntry("data.json"))
                z.write(data.toByteArray())
            }
        }
        refused { c.backupManager.restore(zip("noowner.zip", 1, """{"users":[]}""")) }
        refused { c.backupManager.restore(zip("nulls.zip", 1, """{"sites":[{"id":1,"name":null}]}""")) }
        refused { c.backupManager.restore(zip("table.zip", 1, """{"passwords":[]}""")) }
        assertTrue(refused { c.backupManager.restore(zip("newer.zip", 99, "{}")) }.contains("update"))
        assertEquals(before, dump(c))
        assertNotNull(c.authRepository.currentUser.value)
    }

    // ── No. 1 ──────────────────────────────────────────────────────────────

    @Test
    fun aNewAppIsEmpty() {
        owner()
        assertEquals(0, runBlocking { c.db.workerDao().count() })
        assertEquals(0, runBlocking { c.db.siteDao().allOnce() }.size)
        assertEquals("", runBlocking { c.db.companyDao().once() }!!.gstNumber)
    }

    @Test
    fun removingDemo_deletesOnlyTheDemo() {
        owner()
        runBlocking { assertNull(c.demoData.add()) }
        val real = add("Imran", "ZZ001")
        came(real)
        // Same name as a demo worker, but their own phone number.
        val namesake = add("Ramesh Kumar", "ZZ002", phone = "9999999999")
        // A demo entry turned into a real person.
        runBlocking {
            val arun = c.db.workerDao().byCode("EL003")!!
            c.db.workerDao().update(arun.copy(fullName = "Arun Mistri", phone = "8888888888"))
        }
        val company = runBlocking { c.db.companyDao().once() }

        assertEquals(7, runBlocking { c.demoData.remove() })

        assertEquals(
            listOf("Arun Mistri", "Imran", "Ramesh Kumar"),
            runBlocking { c.db.workerDao().allOnce() }.map { it.fullName },
        )
        val kept = setOf(real.id, namesake.id, runBlocking { c.db.workerDao().byCode("EL003") }!!.id)
        val left = runBlocking { c.db.attendanceDao().betweenDates(today.minusDays(30), today) }
        assertTrue(left.isNotEmpty() && left.all { it.workerId in kept })
        assertTrue(left.any { it.workerId == real.id })
        // Arun still works at the demo site, so it stays.
        assertEquals(listOf("Green Valley Tower"), runBlocking { c.db.siteDao().allOnce() }.map { it.name })
        assertEquals(company, runBlocking { c.db.companyDao().once() })
        assertNotNull(runBlocking { c.demoData.add() }) // refused: real workers are here
    }

    // ── No. 2 ──────────────────────────────────────────────────────────────

    @Test
    fun owner_needsAPasswordOfTheirOwn() {
        fun create(password: String) = runBlocking { c.authRepository.createOwner("X", "Malik", "malik", password) }
        assertTrue(create("12345") is PasswordResult.Error)
        assertTrue(create("admin123") is PasswordResult.Error)
        assertEquals(0, runBlocking { c.db.userDao().count() })
        assertTrue(create("pakka99") is PasswordResult.Ok)
        assertTrue(create("dusra99") is PasswordResult.Error)
    }

    @Test
    fun changingThePassword_needsTheOldOne() {
        owner()
        val auth = c.authRepository
        assertTrue(runBlocking { auth.changeOwnPassword("galat", "naya-pass") } is PasswordResult.Error)
        assertTrue(runBlocking { auth.changeOwnPassword(null, "naya-pass") } is PasswordResult.Error)
        assertTrue(runBlocking { auth.changeOwnPassword("pakka99", "naya-pass") } is PasswordResult.Ok)
        assertTrue(runBlocking { auth.login("malik", "pakka99") } is LoginResult.Error)
        assertTrue(runBlocking { auth.login("malik", "naya-pass") } is LoginResult.Success)
    }

    @Test
    fun recoveryCode_worksOnce_howeverItIsTyped() {
        val code = owner()
        val auth = c.authRepository
        auth.logout()
        assertTrue(runBlocking { auth.resetWithRecoveryCode("AAAAA-AAAAA", "naya-pass") } is PasswordResult.Error)
        val typed = " " + code.lowercase().replace("-", " ")
        val next = (runBlocking { auth.resetWithRecoveryCode(typed, "naya-pass") } as PasswordResult.Ok).recoveryCode!!
        assertEquals("malik", auth.currentUser.value!!.username)
        assertTrue(runBlocking { auth.resetWithRecoveryCode(code, "aur-naya") } is PasswordResult.Error)
        assertTrue(runBlocking { auth.resetWithRecoveryCode(next, "aur-naya") } is PasswordResult.Ok)
    }

    // ── No. 10 ─────────────────────────────────────────────────────────────

    @Test
    fun attendanceUser_seesAndMarksOnlyTheirOwnSite() {
        val a = add("Suresh", "MA001")
        val b = add("Imran", "MA002")
        add("Kahin nahi", "MA003")
        val munshi = runBlocking {
            val siteA = c.db.siteDao().upsert(Site(name = "A"))
            val siteB = c.db.siteDao().upsert(Site(name = "B"))
            c.db.assignmentDao().upsert(ProjectAssignment(workerId = a.id, siteId = siteA, startDate = today.minusDays(9)))
            c.db.assignmentDao().upsert(ProjectAssignment(workerId = b.id, siteId = siteB, startDate = today.minusDays(9)))
            User(id = 5, username = "m", passwordHash = "", fullName = "Munshi", role = Roles.ATTENDANCE, assignedSiteIds = "$siteA")
        }
        fun seen(user: User) = runBlocking {
            c.workerRepository.scoped(c.workerRepository.allWorkers, flowOf(user), flowOf(today)).first().map { it.fullName }
        }
        assertEquals(listOf("Suresh"), seen(munshi))
        assertEquals(3, seen(munshi.copy(role = Roles.ADMIN)).size)

        fun mark(w: Worker) = runBlocking { c.attendanceRepository.act(munshi, w, today, AttendanceAction.CheckIn()) }
        assertTrue(mark(b) is MarkResult.Denied)
        assertNull(runBlocking { c.attendanceRepository.recordFor(b.id, today) })
        assertTrue(mark(a) is MarkResult.Ok)
    }

    @Test
    fun publicPasswords_areRecognised() {
        fun user(password: String) = User(username = "u", fullName = "U", passwordHash = AuthRepository.hashPassword(password))
        assertTrue(AuthRepository.usesPublicPassword(user("admin123")))
        assertFalse(AuthRepository.usesPublicPassword(user("pakka99")))
    }
}
