package com.example.integration

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.AppRoot
import com.example.data.AppContainer
import com.example.data.DayClock
import com.example.data.db.AppDatabase
import com.example.data.model.PayTypes
import com.example.data.model.Worker
import com.example.data.model.WorkerTransaction
import com.example.ui.LocalAppContainer
import com.example.ui.theme.SmartWorkerTheme
import com.example.ui.vm.AppViewModel
import com.example.ui.vm.AttendanceViewModel
import com.example.ui.vm.VmFactory
import com.example.ui.vm.WorkerFormViewModel
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isDialog
import com.example.data.model.AttendanceRecord
import com.example.data.model.AttendanceStatus
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.example.data.model.Roles
import com.example.data.model.User
import com.example.data.repo.AuthRepository

/**
 * Drives the real screens, ViewModels and Room database through the mistakes
 * that used to damage or misreport data.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)
class DataSafetyTest {

    @get:Rule
    val compose = createComposeRule()

    private var today: LocalDate = LocalDate.now()
    private lateinit var c: AppContainer

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries().build()
        c = AppContainer(app, db, DayClock { today })
    }

    private fun worker(name: String, code: String) = Worker(
        workerCode = code, fullName = name, phone = "9000000000", position = "Mason",
        department = "Masonry", employeeType = "Daily Wage", joinDate = today.minusMonths(2),
        payType = PayTypes.DAILY, dailyRate = 500.0,
    )

    private fun until(what: String, condition: () -> Boolean) {
        repeat(250) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        fail("Timed out waiting for: $what")
    }

    private fun workers(): List<Worker> = runBlocking { c.db.workerDao().activeOnce() }

    // ── No. 3 ──────────────────────────────────────────────────────────────

    @Test
    fun addAfterEdit_savesANewWorker_andLeavesTheOldOneAlone() {
        val oldId = runBlocking { c.db.workerDao().insert(worker("Suresh", "MA001")) }
        val vm = WorkerFormViewModel(c)

        vm.open(oldId)
        until("edit form to load") { vm.form.value.fullName == "Suresh" }

        vm.open(null)
        assertNull(vm.form.value.editingId)
        assertEquals("", vm.form.value.fullName)

        vm.update {
            it.copy(fullName = "Imran", phone = "9111111111", position = "Helper", department = "Masonry", dailyRate = "400")
        }
        vm.save {}
        vm.save {} // impatient second tap
        until("new worker") { workers().size >= 2 }
        until("form to reset") { vm.form.value.fullName.isEmpty() }

        assertEquals(listOf("Imran", "Suresh"), workers().map { it.fullName })
        assertEquals(500.0, workers().first { it.id == oldId }.dailyRate!!, 0.0)
    }

    @Test
    fun leavingAnUnsavedNewWorker_keepsWhatWasTyped() {
        val vm = WorkerFormViewModel(c)
        vm.open(null)
        vm.update { it.copy(fullName = "Half typed") }
        vm.open(null)
        assertEquals("Half typed", vm.form.value.fullName)
    }

    // ── No. 14 ─────────────────────────────────────────────────────────────

    @Test
    fun attendanceMovesToTheNewDay_whenTheAppWasLeftOpenOvernight() {
        val vm = AttendanceViewModel(c)
        assertEquals(today, vm.date.value)
        vm.setDate(today.minusDays(3))

        today = today.plusDays(1)
        c.dayClock.refresh()
        until("new day") { vm.date.value == today }
    }

    // ── Through the real app ───────────────────────────────────────────────

    /** An owner who is signed in, and the eight demo workers. */
    private fun addDemo() = runBlocking {
        c.authRepository.createOwner("Malik & Sons", "Malik", "malik", "pakka99")
        assertNull(c.demoData.add())
    }

    private fun startAppAsAdmin() {
        if (workers().isEmpty()) addDemo()
        val appVm = AppViewModel(c)
        val factory = VmFactory(c)
        compose.setContent {
            SmartWorkerTheme {
                CompositionLocalProvider(LocalAppContainer provides c) {
                    AppRoot(appVm, factory)
                }
            }
        }
    }

    private fun waitForText(text: String) = compose.waitUntil(15_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

    private fun waitGone(text: String) = compose.waitUntil(15_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
    }

    private fun tapIcon(description: String) {
        compose.waitUntil(15_000) {
            compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithContentDescription(description).performClick()
    }

    @Test
    fun homeAddWorker_afterEditingSomeone_opensAnEmptyForm() {
        startAppAsAdmin()
        tapIcon("Workers")
        waitForText("Arun Kumar")
        compose.onNodeWithText("Arun Kumar").performClick()
        waitForText("Edit\nWorker")
        compose.onNodeWithText("Edit\nWorker").performClick()
        waitForText("Edit Worker")
        waitForText("Arun Kumar") // the form really did load them

        waitGone("Worker Details")
        tapIcon("Back")
        waitForText("Worker Details")
        waitGone("Edit Worker")
        tapIcon("Back")
        waitGone("Worker Details")
        tapIcon("Home")

        waitForText("Quick actions")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Add worker"))
        compose.onNodeWithText("Add worker").performClick()
        waitForText("Basic Details")
        waitGone("Quick actions")

        compose.onAllNodesWithText("Edit Worker").assertCountEquals(0)
        compose.onAllNodesWithText("Arun Kumar").assertCountEquals(0)
    }

    // ── No. 4 and 5, through the real app ──────────────────────────────────

    @Test
    fun aaya_thenUndo_thenAaya_offersGayaNext() {
        addDemo()
        val id = runBlocking { c.db.workerDao().insert(worker("Zahid Khan", "MA900")) }
        startAppAsAdmin()
        fun entry() = runBlocking { c.attendanceRepository.recordFor(id, LocalDate.now()) }
        fun openZahid() {
            compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Zahid Khan"))
            compose.onNodeWithText("Zahid Khan").performClick()
        }

        waitForText("Quick actions")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Mark or review"))
        compose.onNodeWithText("Mark or review").performClick()
        waitForText("Search worker")
        waitGone("Quick actions")

        openZahid()
        waitForText("Aaya")
        compose.onNodeWithText("Aaya").performClick()
        waitForText("Undo")
        assertNotNull(entry())
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(15_000) { entry() == null }

        openZahid()
        waitForText("Aaya")
        compose.onNodeWithText("Aaya").performClick()
        compose.waitUntil(15_000) { entry() != null }
        waitGone("Aaya")

        openZahid()
        waitForText("Gaya")
        compose.onAllNodesWithText("Aaya").assertCountEquals(0)
        assertNull(entry()!!.checkOutTime)
    }

    @Test
    fun theekKaro_changesTheEntry_andHatao_removesIt() {
        addDemo()
        val id = runBlocking { c.db.workerDao().insert(worker("Zahid Khan", "MA900")) }
        val cameAt = LocalDate.now().atTime(0, 1)
        runBlocking {
            c.db.attendanceDao().upsert(
                AttendanceRecord(workerId = id, date = LocalDate.now(), status = AttendanceStatus.PRESENT, checkInTime = cameAt),
            )
        }
        startAppAsAdmin()
        fun entry() = runBlocking { c.attendanceRepository.recordFor(id, LocalDate.now()) }
        fun inDialog(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(isDialog()))
        fun openFix() {
            compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Zahid Khan"))
            compose.onNodeWithText("Zahid Khan").performClick()
            waitForText("Theek karo ya hatao (fix / remove)")
            compose.onNodeWithText("Theek karo ya hatao (fix / remove)").performClick()
            waitForText("Entry hatao (remove)")
        }

        waitForText("Quick actions")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Mark or review"))
        compose.onNodeWithText("Mark or review").performClick()
        waitForText("Search worker")
        waitGone("Quick actions")

        // Through the clock: opening it and pressing OK keeps the same time.
        openFix()
        compose.onNodeWithText("Aaya (in)").performClick()
        waitForText("OK")
        compose.onNodeWithText("OK").performClick()
        waitGone("OK")
        inDialog("Save").performClick()
        waitForText("Undo")
        assertEquals(cameAt, entry()!!.checkInTime)

        openFix()
        inDialog("Absent").performClick()
        inDialog("Save").performClick()
        compose.waitUntil(15_000) { entry()!!.status == AttendanceStatus.ABSENT }
        assertNull(entry()!!.checkInTime)

        openFix()
        compose.onNodeWithText("Entry hatao (remove)").performClick()
        compose.waitUntil(15_000) { entry() == null }
    }

    // ── No. 37 and 8, through the real app ─────────────────────────────────

    @Test
    fun forgottenCheckOut_isOnTheHomeScreen_andCanBeClosedFromThere() {
        startAppAsAdmin()
        val day = LocalDate.now().minusDays(2)
        runBlocking {
            // The demo data may leave days open too; this test needs exactly one.
            c.db.attendanceDao().openBefore(LocalDate.now()).first().forEach { c.db.attendanceDao().delete(it) }
            val id = c.db.workerDao().insert(
                worker("Zahid Khan", "MA900").copy(startTime = LocalTime.of(9, 0), endTime = LocalTime.of(18, 0)),
            )
            c.db.attendanceDao().upsert(
                AttendanceRecord(workerId = id, date = day, status = AttendanceStatus.PRESENT, checkInTime = day.atTime(9, 0)),
            )
        }
        waitForText("Gaya baaki: 1")
        compose.onNodeWithText("Gaya baaki: 1").performClick()
        waitForText("Zahid Khan")
        compose.onNodeWithText("Sab shift ke time par gaye").performClick()
        waitForText("Confirm")
        compose.onNodeWithText("Confirm").performClick()
        waitForText("Sab poora hai")

        compose.onNodeWithText("Undo").performClick()
        waitForText("Zahid Khan")
        tapIcon("Back")
        waitForText("Gaya baaki: 1")
    }

    @Test
    fun paidMonth_isNotUnlockedByASingleTap() {
        startAppAsAdmin()
        val now = java.time.YearMonth.now()
        fun paidCount() = runBlocking { c.db.payrollDao().forMonthOnce(now.monthValue, now.year) }.count { it.status == "paid" }
        runBlocking {
            c.payrollRepository.generate(now.monthValue, now.year)
            c.db.payrollDao().forMonthOnce(now.monthValue, now.year).forEach {
                if (it.status != "paid") c.payrollRepository.togglePaid(it.id)
            }
        }
        val all = paidCount()
        tapIcon("Payroll")
        waitForText("Salary")
        compose.onNodeWithText("Salary").performClick()
        val name = runBlocking { c.db.workerDao().activeOnce() }.first().fullName
        compose.waitUntil(15_000) {
            runCatching {
                compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(name))
            }.isSuccess
        }
        // The pill on that worker's own row; the last one on screen may sit under the navigation bar.
        val rowY = compose.onNodeWithText(name).fetchSemanticsNode().boundsInRoot.center.y
        val pills = compose.onAllNodesWithText("Paid")
        val nearest = pills.fetchSemanticsNodes().map { kotlin.math.abs(it.boundsInRoot.center.y - rowY) }
            .withIndex().minByOrNull { it.value }!!.index
        pills[nearest].performClick()
        waitForText("Mark as not paid?")
        assertEquals(all, paidCount())
        compose.onNodeWithText("Unlock").performClick()
        compose.waitUntil(15_000) { paidCount() == all - 1 }
    }

    // ── No. 17 ─────────────────────────────────────────────────────────────

    @Test
    fun halfFilledShift_isRefusedInsteadOfSavedWithoutAShift() {
        val vm = WorkerFormViewModel(c)
        vm.open(null)
        vm.update {
            it.copy(fullName = "Imran", phone = "9", position = "Helper", department = "Masonry", dailyRate = "400", startTime = "")
        }
        vm.save {}
        assertNotNull(vm.error.value)
        assertEquals(0, workers().size)
    }

    // ── No. 9 ──────────────────────────────────────────────────────────────

    private fun netPayable(): String {
        val now = java.time.YearMonth.now()
        val net = runBlocking { c.payrollRepository.buildRows(now.monthValue, now.year) }.second.totalNet
        return "₹" + String.format(Locale.forLanguageTag("en-IN"), "%,.0f", net)
    }

    @Test
    fun payrollIsUpToDate_afterAnAdvanceWasAddedOnAnotherScreen() {
        startAppAsAdmin()
        val before = netPayable()
        tapIcon("Payroll")
        waitForText(before)

        tapIcon("Home")
        waitGone("NET PAYABLE")
        runBlocking {
            c.catalogRepository.saveTransaction(
                WorkerTransaction(workerId = 1, txnType = "advance", amount = 777.0, date = LocalDate.now()),
            )
        }
        val after = netPayable()
        assertNotEquals(before, after)

        tapIcon("Payroll")
        waitForText(after)
    }

    // ── No. 1, 2 and 10, through the real app ──────────────────────────────

    private fun showApp() {
        val appVm = AppViewModel(c)
        val factory = VmFactory(c)
        compose.setContent {
            SmartWorkerTheme {
                CompositionLocalProvider(LocalAppContainer provides c) { AppRoot(appVm, factory) }
            }
        }
    }

    private fun type(label: String, text: String) =
        compose.onNode(hasText(label) and hasSetTextAction()).performScrollTo().performTextInput(text)

    @Test
    fun firstOpening_asksForAnAccount_thenShowsTheCodeOnce() {
        showApp()
        waitForText("Shuru karte hain")
        type("Company ka naam", "Malik & Sons")
        type("Aapka naam", "Malik")
        type("Username", "malik")
        type("Password", "pakka99")
        type("Password dobara", "alag999")
        compose.onNodeWithText("Account banao").performScrollTo().performClick()
        waitForText("Dono password ek jaise nahi hain.")
        compose.onNode(hasText("Password dobara") and hasSetTextAction()).performTextReplacement("pakka99")
        compose.onNodeWithText("Account banao").performScrollTo().performClick()

        waitForText("Likh liya")
        compose.onNodeWithText("Likh liya").performClick()
        waitForText("Quick actions")
        waitGone("Likh liya")
        assertEquals(0, workers().size)
    }

    @Test
    fun anOldInstall_mustReplaceThePublicPassword_andKeepsItsData() {
        runBlocking {
            c.db.workerDao().insert(worker("Zahid Khan", "MA900"))
            c.db.userDao().upsert(
                User(
                    username = "admin", fullName = "Ramesh Kumar", role = Roles.ADMIN,
                    passwordHash = AuthRepository.hashPassword("admin123"),
                ),
            )
            c.authRepository.login("admin", "admin123")
        }
        showApp()
        waitForText("Apna password rakho")
        compose.onAllNodesWithText("Quick actions").assertCountEquals(0)
        type("Naya password", "pakka99")
        type("Password dobara", "pakka99")
        compose.onNodeWithText("Password badlo").performScrollTo().performClick()
        waitForText("Likh liya")
        compose.onNodeWithText("Likh liya").performClick()
        waitForText("Quick actions")
        assertEquals(listOf("Zahid Khan"), workers().map { it.fullName })
    }

    @Test
    fun attendanceUser_seesNoMoneyAnywhere() {
        addDemo()
        runBlocking {
            val site = c.db.siteDao().allOnce().first { it.name == "Green Valley Tower" }.id
            assertNull(c.authRepository.saveAttendanceUser(null, "munshi", "Munshi", null, "haziri99", listOf(site), emptyList()))
            c.db.workerDao().insert(worker("Zahid Khan", "MA900")) // on no site
            c.authRepository.login("munshi", "haziri99")
        }
        fun noMoney() = compose.onAllNodes(hasText("₹", substring = true)).assertCountEquals(0)
        showApp()
        waitForText("Quick actions")
        compose.onAllNodesWithContentDescription("Payroll").assertCountEquals(0)
        noMoney()

        tapIcon("Workers")
        waitForText("Arun Kumar")
        waitGone("Quick actions")
        noMoney()
        compose.onAllNodesWithText("Zahid Khan").assertCountEquals(0)

        compose.onNodeWithText("Arun Kumar").performClick()
        waitForText("Worker Details")
        compose.waitUntil(15_000) { compose.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().size == 1 }
        noMoney()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("WORK INFORMATION"))
        noMoney()
        compose.onAllNodesWithText("Pay Rate").assertCountEquals(0)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("ASSIGNMENTS"))
        noMoney()
        compose.onAllNodesWithText("Pay Rate").assertCountEquals(0)
        compose.onAllNodesWithText("PAYMENT INFORMATION").assertCountEquals(0)
    }
}
