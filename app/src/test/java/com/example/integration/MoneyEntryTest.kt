package com.example.integration

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.AppContainer
import com.example.data.DayClock
import com.example.data.db.AppDatabase
import com.example.data.model.PayTypes
import com.example.data.model.Worker
import com.example.data.model.WorkerTransaction
import com.example.screens.TransactionsScreen
import com.example.ui.LocalAppContainer
import com.example.ui.theme.SmartWorkerTheme
import com.example.ui.vm.TransactionsViewModel
import com.example.ui.vm.WorkerFormViewModel
import com.example.util.CsvExporter
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Advances go to the right person and month, and no policy is silently worth nothing. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)
class MoneyEntryTest {

    @get:Rule
    val compose = createComposeRule()

    private val today: LocalDate = LocalDate.now()
    private lateinit var c: AppContainer

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        c = AppContainer(
            app, Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build(),
            DayClock { today },
        )
    }

    private fun add(name: String, code: String): Long = runBlocking {
        c.db.workerDao().insert(
            Worker(
                workerCode = code, fullName = name, phone = "9000000000", position = "Mason", department = "Masonry",
                employeeType = "Daily Wage", joinDate = today.minusMonths(3), payType = PayTypes.DAILY, dailyRate = 500.0,
            ),
        )
    }

    private fun entries() = runBlocking {
        c.db.transactionDao().activeBetween(LocalDate.of(2000, 1, 1), LocalDate.of(2100, 1, 1))
    }

    private fun open(): TransactionsViewModel {
        val vm = TransactionsViewModel(c)
        compose.setContent {
            SmartWorkerTheme {
                CompositionLocalProvider(LocalAppContainer provides c) { TransactionsScreen(vm, onBack = {}) }
            }
        }
        return vm
    }

    private fun waitFor(text: String) = compose.waitUntil(15_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun type(label: String, text: String) =
        compose.onNode(hasText(label) and hasSetTextAction()).performScrollTo().performTextInput(text)

    private fun startEntry() {
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Add transaction").performClick()
        waitFor("Nayi entry")
    }

    // ── No. 38 and 18 ──────────────────────────────────────────────────────

    @Test
    fun nobodyIsChosenByThemselves_andTheSearchFindsTheRightPerson() {
        add("Arun Kumar", "EL001")
        val second = add("Suresh Yadav", "MA007")
        open()
        startEntry()
        waitFor("Arun Kumar")
        type("Rakam (₹)", "750")
        compose.onNodeWithText("Save").assertIsNotEnabled()

        type("Kis worker ka? Naam ya ID likho", "ma007")
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Arun Kumar").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("Suresh Yadav").performClick()
        waitFor("Badlo")
        compose.onNodeWithText("Save").assertIsEnabled()
        compose.onNodeWithText("Save").performScrollTo().performClick()
        waitFor("Likh liya.")

        compose.waitUntil(15_000) { entries().size == 1 }
        val saved = entries().single()
        assertEquals(second, saved.workerId)
        assertEquals(750.0, saved.amount, 0.0)
        assertEquals(today, saved.date)
        assertEquals("advance", saved.txnType)
    }

    @Test
    fun onAnOlderMonth_theDateMustBeChosen() {
        add("Suresh Yadav", "MA007")
        val vm = open()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Previous").performClick()
        compose.waitUntil(15_000) { vm.period.value == YearMonth.from(today).minusMonths(1) }
        startEntry()
        waitFor("Suresh Yadav")
        compose.onNodeWithText("Suresh Yadav").performClick()
        waitFor("Badlo")
        type("Rakam (₹)", "750")
        compose.onNodeWithText("Tareekh chuno.").assertExists()
        compose.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test
    fun aPaidMonth_isPointedOut() {
        val id = add("Suresh Yadav", "MA007")
        runBlocking {
            c.payrollRepository.generate(today.monthValue, today.year)
            c.payrollRepository.togglePaid(c.db.payrollDao().find(id, today.monthValue, today.year)!!.id)
        }
        open()
        startEntry()
        waitFor("Suresh Yadav")
        compose.onNodeWithText("Suresh Yadav").performClick()
        waitFor("paid ho chuki hai")
        compose.onNodeWithText("Phir bhi save karo").assertExists()
    }

    @Test
    fun cancellingAnEntry_asksFirst() {
        val id = add("Suresh Yadav", "MA007")
        runBlocking {
            c.catalogRepository.saveTransaction(WorkerTransaction(workerId = id, txnType = "advance", amount = 900.0, date = today))
        }
        open()
        waitFor("Suresh Yadav")
        compose.onNodeWithText("Active").performClick()
        waitFor("Entry cancel karein?")
        assertEquals(1, entries().size)
        compose.onNodeWithText("Rehne do").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Entry cancel karein?").fetchSemanticsNodes().isEmpty() }
        assertEquals(1, entries().size)

        compose.onNodeWithText("Active").performClick()
        waitFor("Haan, cancel karo")
        compose.onNodeWithText("Haan, cancel karo").performClick()
        waitFor("Cancelled")
        assertEquals(0, entries().size)
        compose.onAllNodesWithText("Entry cancel karein?").assertCountEquals(0)
    }

    // ── No. 39 ─────────────────────────────────────────────────────────────

    private fun until(what: String, condition: () -> Boolean) {
        repeat(250) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        fail("Timed out waiting for: $what")
    }

    @Test
    fun aPolicyThatIsOnWithoutAnAmount_isNotSaved() {
        val vm = WorkerFormViewModel(c)
        fun problem(change: (WorkerFormViewModel.FormState) -> WorkerFormViewModel.FormState): String? {
            vm.clearError()
            vm.open(null)
            vm.update {
                change(
                    WorkerFormViewModel.FormState(
                        fullName = "Imran", phone = "9", position = "Helper", department = "Masonry",
                        dailyRate = "400", monthlySalary = "12000", hourlyRate = "60",
                    ),
                )
            }
            vm.save {}
            return vm.error.value
        }
        assertNotNull(problem { it.copy(overtimeEnabled = true) })
        assertNotNull(problem { it.copy(overtimeEnabled = true, overtimeRate = "0") })
        assertNotNull(problem { it.copy(latePolicyEnabled = true) })
        assertNotNull(problem { it.copy(latePolicyEnabled = true, lateDeduction = "50", startTime = "", endTime = "") })
        assertNotNull(problem { it.copy(payType = PayTypes.MONTHLY, closureExtraPayEnabled = true) })
        assertEquals(0, runBlocking { c.db.workerDao().count() })

        // Filled in, or hidden because this pay type does not use it.
        assertNull(problem { it.copy(overtimeEnabled = true, overtimeRate = "60", latePolicyEnabled = true, lateDeduction = "50") })
        until("first worker") { runBlocking { c.db.workerDao().count() } == 1 }
        until("empty form") { vm.form.value.fullName.isEmpty() }
        assertNull(problem { it.copy(payType = PayTypes.HOURLY, overtimeEnabled = true, latePolicyEnabled = true) })
        until("second worker") { runBlocking { c.db.workerDao().count() } == 2 }
    }

    // ── No. 40 ─────────────────────────────────────────────────────────────

    @Test
    fun payrollCsv_hasAValueForEveryHeading() {
        add("Suresh Yadav", "MA007")
        val rows = runBlocking { c.payrollRepository.buildRows(today.monthValue, today.year) }.first
        val lines = CsvExporter.payrollCsv(rows, YearMonth.from(today)).lines()
        assertTrue("Closure Extra" in lines[0])
        assertEquals(lines[0].split(",").size, lines[1].split(",").size)
    }
}
