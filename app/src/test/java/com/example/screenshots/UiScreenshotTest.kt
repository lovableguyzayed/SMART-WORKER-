package com.example.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.db.PayrollBatch
import com.example.data.model.AttendanceRecord
import com.example.data.model.AttendanceStatus
import com.example.data.model.ClosureDay
import com.example.data.model.CompanySetting
import com.example.data.model.Notification
import com.example.data.model.PayTypes
import com.example.data.model.Project
import com.example.data.model.ProjectAssignment
import com.example.data.model.Site
import com.example.data.model.User
import com.example.data.model.WorkTask
import com.example.data.model.Worker
import com.example.data.model.WorkerTransaction
import com.example.data.repo.PayrollRepository
import com.example.domain.PayrollCalculator
import com.example.screens.AttendanceContent
import com.example.screens.CompanySettingsContent
import com.example.screens.DashboardContent
import com.example.screens.LoginContent
import com.example.screens.ManageContent
import com.example.screens.NotificationsContent
import com.example.screens.PayrollContent
import com.example.screens.PayrollUiState
import com.example.screens.WorkerDetailsContent
import com.example.screens.WorkersContent
import com.example.ui.MeterRow
import com.example.ui.PillChip
import com.example.ui.SectionHeader
import com.example.ui.StatTile
import com.example.ui.StatusPill
import com.example.ui.SwTopBar
import com.example.ui.theme.Coral
import com.example.ui.theme.Cream
import com.example.ui.theme.Flame
import com.example.ui.theme.Ink
import com.example.ui.theme.Lime
import com.example.ui.theme.SmartWorkerTheme
import com.example.ui.theme.Sun
import com.example.ui.theme.Surface1
import com.example.ui.theme.Volt
import com.example.ui.vm.AttendanceViewModel
import com.example.ui.vm.DashboardViewModel
import com.example.ui.vm.WorkersViewModel
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.isDialog
import com.example.screens.AttendanceDialog
import com.example.screens.FixEntryDialog
import com.example.screens.MissingCheckoutContent
import com.example.screens.WorkerPayRow
import com.example.ui.vm.MissingCheckout
import com.example.ui.SwTimePickerDialog
import java.time.LocalTime
import com.example.data.BackupManager
import com.example.screens.BackupContent
import com.example.screens.NewPasswordScreen
import com.example.screens.SetupScreen
import java.io.File
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.screens.AddTransactionDialog

/**
 * Renders the real composables to PNG so the redesign can be reviewed without a
 * device. Fed from fixtures rather than the database, so every run is identical.
 *
 * Record with:  ./gradlew testDebugUnitTest -Proborazzi.test.record=true
 * Output:       app/build/outputs/roborazzi/
 */
// Two Robolectric details matter here:
//  • 4.16 ships no SDK 36 runtime, and an unset `sdk` defaults to the app's
//    targetSdk, which throws before any test runs — so pin to 34.
//  • The real SmartWorkerApp schedules a WorkManager job in onCreate(), which
//    blows up without a WorkManager test harness. These composables take plain
//    state and need nothing from the container, so run on a bare Application.
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    application = Application::class,
    sdk = [34],
    qualifiers = RobolectricDeviceQualifiers.Pixel7,
)
class UiScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private val admin = User(
        id = 1,
        username = "admin",
        passwordHash = "",
        fullName = "Ramesh Kumar",
        role = "admin",
    )

    private fun worker(id: Long, name: String, code: String) = Worker(
        id = id,
        workerCode = code,
        fullName = name,
        phone = "98765${43200 + id}",
        position = "Mason",
        department = "Masonry",
        employeeType = "Daily Wage",
        joinDate = LocalDate.of(2025, 4, 12),
        payType = PayTypes.DAILY,
        dailyRate = 780.0,
    )

    private fun record(workerId: Long, status: String, hour: Int, late: Int = 0) = AttendanceRecord(
        id = workerId,
        workerId = workerId,
        date = LocalDate.of(2026, 11, 4),
        checkInTime = LocalDateTime.of(2026, 11, 4, hour, if (late > 0) late else 2),
        status = status,
        lateMinutes = late,
    )

    private val dashboardState = DashboardViewModel.DashboardState(
        totalWorkers = 48,
        present = 31,
        absent = 6,
        late = 4,
        leave = 2,
        recent = listOf(
            record(1, AttendanceStatus.PRESENT, 8) to worker(1, "Suresh Patil", "MA001"),
            record(2, AttendanceStatus.LATE, 9, late = 24) to worker(2, "Anita Deshmukh", "MA002"),
            record(3, AttendanceStatus.PRESENT, 8) to worker(3, "Imran Shaikh", "CA014"),
            record(4, AttendanceStatus.ABSENT, 0) to worker(4, "Vikram Rathod", "EL007"),
            record(5, AttendanceStatus.LEAVE, 0) to worker(5, "Priya Nair", "MA009"),
        ),
    )

    private val closures = listOf(
        ClosureDay(
            id = 1,
            date = LocalDate.of(2026, 11, 14),
            reason = "Diwali — site shutdown",
            type = "holiday",
            allowAttendance = false,
        ),
        ClosureDay(
            id = 2,
            date = LocalDate.of(2026, 11, 27),
            reason = "Monsoon maintenance",
            type = "maintenance",
            allowAttendance = true,
        ),
    )

    private fun shot(name: String, content: @Composable () -> Unit) {
        compose.setContent { SmartWorkerTheme { content() } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test
    fun dashboard() = shot("01-dashboard") {
        DashboardContent(
            missingCheckouts = 3,
            state = dashboardState,
            upcomingClosures = closures,
            companyName = "Shreeji Constructions",
            companyLogo = null,
            unread = 3,
            user = admin,
            onOpenNotifications = {},
            onQuickAction = {},
        )
    }

    @Test
    fun dashboardAllClear() = shot("02-dashboard-all-clear") {
        DashboardContent(
            state = dashboardState.copy(present = 46, absent = 0, late = 2, leave = 0),
            upcomingClosures = emptyList(),
            companyName = "Shreeji Constructions",
            companyLogo = null,
            unread = 0,
            user = admin,
            onOpenNotifications = {},
            onQuickAction = {},
        )
    }

    @Test
    fun workers() = shot("03-workers") {
        WorkersContent(
            workers = listOf(
                worker(1, "Suresh Patil", "MA001"),
                worker(2, "Anita Deshmukh", "MA002"),
                worker(3, "Imran Shaikh", "CA014"),
                worker(4, "Vikram Rathod", "EL007").copy(status = "inactive"),
                worker(5, "Priya Nair", "MA009"),
                worker(6, "Joseph D'Souza", "PL003"),
            ),
            search = "",
            tab = 0,
            counts = WorkersViewModel.Counts(all = 48, active = 44, inactive = 4),
            isAdmin = true,
            onSearch = {},
            onTab = {},
            onOpenWorker = {},
            onAddWorker = {},
        )
    }

    @Test
    fun attendance() = shot("04-attendance") {
        AttendanceContent(
            date = LocalDate.of(2026, 11, 4),
            rows = listOf(
                AttendanceViewModel.Row(worker(1, "Suresh Patil", "MA001"), record(1, AttendanceStatus.PRESENT, 8)),
                AttendanceViewModel.Row(worker(2, "Anita Deshmukh", "MA002"), record(2, AttendanceStatus.LATE, 9, late = 24)),
                AttendanceViewModel.Row(worker(3, "Imran Shaikh", "CA014"), record(3, AttendanceStatus.PRESENT, 8)),
                AttendanceViewModel.Row(worker(4, "Vikram Rathod", "EL007"), record(4, AttendanceStatus.ABSENT, 0)),
                AttendanceViewModel.Row(worker(5, "Priya Nair", "MA009"), null),
            ),
            totals = AttendanceViewModel.Totals(present = 31, absent = 6, late = 4, leave = 2, expected = 48),
            search = "",
            companyName = "Shreeji Constructions",
            isAdmin = true,
            onSetDate = {},
            onSearch = {},
            onQuickMark = {},
            onBulkPresent = {},
            onMarkWorker = {},
            onCall = {},
            onExport = {},
        )
    }

    private fun payRow(id: Long, name: String, code: String, net: Double, status: String) =
        PayrollRepository.PayrollRow(
            worker = worker(id, name, code),
            attendance = PayrollCalculator.AttendanceSummary(24, 2, 1, 1),
            pay = PayrollCalculator.paySummary(
                PayrollCalculator.PayInputs(
                    worker = worker(id, name, code),
                    records = emptyList(),
                    periodStart = LocalDate.of(2026, 11, 1),
                    periodEnd = LocalDate.of(2026, 11, 30),
                ),
            ).copy(estimatedPay = net, paidDays = 24),
            status = status,
            recordId = id,
        )

    @Test
    fun payroll() = shot("05-payroll") {
        PayrollContent(
            state = PayrollUiState(
                period = YearMonth.of(2026, 11),
                rows = listOf(
                    payRow(1, "Suresh Patil", "MA001", 18720.0, "paid"),
                    payRow(2, "Anita Deshmukh", "MA002", 17940.0, "pending"),
                    payRow(3, "Imran Shaikh", "CA014", 21060.0, "paid"),
                    payRow(4, "Vikram Rathod", "EL007", 15600.0, "pending"),
                ),
                totals = PayrollRepository.PayrollTotals(
                    totalGross = 486000.0,
                    totalDeductions = 42500.0,
                    totalNet = 443500.0,
                    paidCount = 29,
                    pendingCount = 19,
                    workerCount = 48,
                ),
                batches = listOf(
                    PayrollBatch(2026, 10, 48, 451200.0, 48),
                    PayrollBatch(2026, 9, 46, 429800.0, 46),
                ),
                advances = listOf(
                    WorkerTransaction(1, 1, "advance", 3000.0, LocalDate.of(2026, 11, 2), "Festival advance"),
                    WorkerTransaction(2, 3, "cash_advance", 1500.0, LocalDate.of(2026, 11, 3), ""),
                ),
                deductions = emptyList(),
                workersById = mapOf(1L to worker(1, "Suresh Patil", "MA001")),
                sites = emptyList(),
                siteId = null,
                companyName = "Shreeji Constructions",
                companyLogo = null,
                loading = false,
            ),
            isAdmin = true,
            onSetPeriod = {},
            onSetSite = {},
            onOpenPayslip = { _, _ -> },
            onTogglePaid = {},
            onGenerate = {},
            onExport = {},
        )
    }

    @Test
    fun login() = shot("06-login") {
        LoginContent(error = null, onClearError = {}, onSubmit = { _, _ -> })
    }

    @Test
    fun notifications() = shot("07-notifications") {
        NotificationsContent(
            // createdAt is passed explicitly: its default is now(), which would
            // make the rendered timestamps differ on every run.
            notifications = listOf(
                Notification(1, "Attendance marked", "Suresh Patil checked in at 08:02 AM", "attendance", false, LocalDateTime.of(2026, 11, 4, 8, 2)),
                Notification(2, "Attendance marked", "Anita Deshmukh checked in 24 min late", "attendance", false, LocalDateTime.of(2026, 11, 4, 9, 24)),
                Notification(3, "Backup complete", "48 workers synced to cloud", "sync", true, LocalDateTime.of(2026, 11, 4, 7, 15)),
                Notification(4, "Payroll generated", "November 2026 · 48 workers", "system", true, LocalDateTime.of(2026, 11, 3, 18, 40)),
            ),
            onBack = {},
            onMarkAllRead = {},
        )
    }

    @Test
    fun workerDetails() = shot("08-worker-details") {
        val w = worker(1, "Suresh Patil", "MA001")
        WorkerDetailsContent(
            worker = w,
            user = admin,
            slip = payRow(1, "Suresh Patil", "MA001", 18720.0, "paid"),
            assignments = listOf(
                ProjectAssignment(
                    id = 1, workerId = 1, projectId = 1, siteId = 1, taskId = 1,
                    startDate = LocalDate.of(2026, 8, 1), status = "active",
                ),
            ),
            modifications = emptyList(),
            sites = listOf(Site(id = 1, name = "Andheri Tower B")),
            projects = listOf(Project(id = 1, name = "Phase 2 Structure")),
            tasks = listOf(WorkTask(id = 1, name = "Brickwork", category = "Masonry")),
            recentAttendance = listOf(
                record(1, AttendanceStatus.PRESENT, 8),
                record(2, AttendanceStatus.LATE, 9, late = 24),
                record(3, AttendanceStatus.PRESENT, 8),
                record(4, AttendanceStatus.ABSENT, 0),
            ),
            recentTxns = listOf(
                WorkerTransaction(1, 1, "advance", 3000.0, LocalDate.of(2026, 11, 2), "Festival advance"),
                WorkerTransaction(2, 1, "bonus", 1200.0, LocalDate.of(2026, 11, 1), "Overtime bonus"),
            ),
            onBack = {},
            onEdit = {},
            onOpenReport = {},
            onOpenIdCard = {},
            onCall = {},
            onMarkPresent = {},
            onDialog = {},
            onEndAssignment = {},
        )
    }

    @Test
    fun companySettings() = shot("09-company-settings") {
        CompanySettingsContent(
            company = CompanySetting(
                name = "Shreeji Constructions",
                address = "Plot 14, MIDC Industrial Area, Andheri East, Mumbai 400093",
                phone = "022 2834 1200",
                email = "accounts@shreeji.co.in",
                website = "shreeji.co.in",
                gstNumber = "27AABCS1429B1ZX",
                registrationNumber = "U45200MH2011PTC214503",
            ),
            message = null,
            embedded = false,
            onBack = {},
            onSave = {},
            onDismissMessage = {},
        )
    }

    @Test
    fun settingsSites() = shot("10-settings-sites") {
        ManageContent(
            sites = listOf(
                Site(1, "Andheri Tower B", "MIDC, Andheri East", "Ramesh Kumar", "9876543100"),
                Site(2, "Powai Residency", "Hiranandani Gardens, Powai", "Sunita Rao", "9876543101"),
                Site(3, "Thane Warehouse", "Wagle Estate, Thane West", "Imran Shaikh", "9876543102"),
                Site(4, "Vashi Site A", "Sector 17, Vashi", "", "", status = "archived"),
            ),
            projects = emptyList(),
            tasks = emptyList(),
            departments = emptyList(),
            message = null,
            onBack = {},
            onSaveSite = {}, onArchiveSite = {}, onDeleteSite = {},
            onSaveProject = {}, onArchiveProject = {}, onDeleteProject = {},
            onSaveTask = {}, onDeleteTask = {},
            onSaveDepartment = {}, onDeleteDepartment = {},
            onDismissMessage = {},
            companyTab = {},
            usersTab = {},
        )
    }

    @Test
    fun settingsProjects() = shot("11-settings-projects") {
        ManageContent(
            sites = emptyList(),
            projects = listOf(
                Project(1, "Phase 2 Structure", siteId = 1, deadline = LocalDate.of(2027, 3, 31), penaltyType = "fixed", penaltyValue = 2500.0),
                Project(2, "Interior Fit-out", siteId = 2, deadline = LocalDate.of(2027, 1, 15), penaltyType = "percent", penaltyValue = 5.0),
                Project(3, "Site Clearance", siteId = 3, status = "completed"),
            ),
            tasks = emptyList(),
            departments = emptyList(),
            message = null,
            onBack = {},
            onSaveSite = {}, onArchiveSite = {}, onDeleteSite = {},
            onSaveProject = {}, onArchiveProject = {}, onDeleteProject = {},
            onSaveTask = {}, onDeleteTask = {},
            onSaveDepartment = {}, onDeleteDepartment = {},
            onDismissMessage = {},
            companyTab = {},
            usersTab = {},
            initialTab = 1,
        )
    }

    // ── Attendance dialogs ── a dialog is its own window, so capture that node.

    private val dialogDate = LocalDate.of(2026, 11, 4)
    private val shiftWorker = worker(1, "Suresh Patil", "MA001")
        .copy(startTime = LocalTime.of(9, 0), endTime = LocalTime.of(18, 0))

    private fun dialogShot(name: String, record: AttendanceRecord?) {
        compose.setContent {
            SmartWorkerTheme { AttendanceDialog(shiftWorker, record, dialogDate, isAdmin = true, onDismiss = {}, onAction = {}) }
        }
        compose.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test
    fun haziriUnmarked() = dialogShot("12-haziri-unmarked", null)

    @Test
    fun haziriInside() = dialogShot("13-haziri-inside", record(1, AttendanceStatus.LATE, 9, late = 24))

    @Test
    fun haziriFix() {
        compose.setContent {
            SmartWorkerTheme {
                FixEntryDialog(
                    shiftWorker, record(1, AttendanceStatus.LATE, 9, late = 24), dialogDate,
                    onDismiss = {}, onAction = {},
                )
            }
        }
        compose.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/14-haziri-fix.png")
    }

    @Test
    fun timePicker() {
        compose.setContent {
            SmartWorkerTheme { SwTimePickerDialog(LocalTime.of(9, 0), onDismiss = {}, onPick = {}, onClear = {}) }
        }
        compose.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/15-time-picker.png")
    }

    @Test
    fun missingCheckout() = shot("17-gaya-baaki") {
        fun open(id: Long, name: String, code: String, day: Int, payType: String = "daily") = MissingCheckout(
            worker(id, name, code).copy(payType = payType),
            AttendanceRecord(
                id = id, workerId = id, date = LocalDate.of(2026, 11, day), status = AttendanceStatus.PRESENT,
                checkInTime = LocalDateTime.of(2026, 11, day, 9, 2),
            ),
        )
        MissingCheckoutContent(
            entries = listOf(
                open(1, "Suresh Patil", "MA001", 9),
                open(2, "Anita Deshmukh", "MA002", 9),
                open(3, "Imran Shaikh", "CA014", 7, payType = "hourly"),
            ),
            isAdmin = true, onOpen = {}, onCloseAll = {}, onBack = {},
        )
    }

    @Test
    fun payrollSalaryRows() = shot("18-payroll-rows") {
        val paidLower = payRow(1, "Suresh Patil", "MA001", 18720.0, "paid").let {
            it.copy(pay = it.pay.copy(locked = PayrollCalculator.PaidFigures(20000.0, 1280.0, 19450.0)))
        }
        Column(
            Modifier.fillMaxSize().background(Ink).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            listOf(
                paidLower,
                payRow(2, "Anita Deshmukh", "MA002", 17940.0, "pending").copy(openDays = 2),
                payRow(3, "Imran Shaikh", "CA014", 6200.0, "pending").let { it.copy(worker = it.worker.copy(status = "inactive")) },
            ).forEach { WorkerPayRow(row = it, isAdmin = true, onOpen = {}, onTogglePaid = {}) }
        }
    }

    private val advanceWorkers =
        listOf(worker(1, "Suresh Patil", "MA001"), worker(2, "Suresh Yadav", "HE004"), worker(3, "Anita Deshmukh", "MA002"))

    private fun advanceShot(name: String, paid: Boolean, steps: () -> Unit) {
        compose.setContent {
            SmartWorkerTheme {
                AddTransactionDialog(
                    advanceWorkers, dialogDate, dialogDate, isPaid = { _, _ -> paid }, onDismiss = {}, onSave = {},
                )
            }
        }
        steps()
        compose.waitForIdle()
        compose.onNode(isDialog()).captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test
    fun advanceSearch() = advanceShot("22-advance-khoj", paid = false) {
        compose.onNode(hasText("Kis worker ka? Naam ya ID likho") and hasSetTextAction()).performTextInput("suresh")
    }

    @Test
    fun advanceChosen() = advanceShot("23-advance-paid-mahina", paid = true) {
        compose.onNodeWithText("Suresh Yadav").performClick()
        compose.onNode(hasText("Rakam (₹)") and hasSetTextAction()).performTextInput("2000")
    }

    @Test
    fun setup() = shot("19-setup") {
        SetupScreen(onCreate = { _, _, _, _, _ -> }, onRestore = {})
    }

    @Test
    fun newPassword() = shot("20-naya-password") {
        NewPasswordScreen(name = "Ramesh Kumar", onSave = { _, _, _ -> }, onLogout = {})
    }

    @Test
    fun backup() = shot("21-backup") {
        fun copy(day: Int, workers: Int) = BackupManager.SafetyCopy(
            File("$day.zip"),
            BackupManager.Info(LocalDate.of(2026, 9, day).atTime(18, 20), "Malik & Sons", workers, workers * 22),
        )
        BackupContent(
            lastSaved = LocalDate.of(2026, 9, 12).atTime(19, 5),
            copies = listOf(copy(12, 14), copy(3, 11)),
            demoNames = listOf("Arun Kumar", "Vijay Singh"),
            canAddDemo = false, busy = false,
            onSave = {}, onRestore = {}, onCopy = {}, onAddDemo = {}, onRemoveDemo = {}, onBack = {},
        )
    }

    @Test
    fun designSystem() = shot("16-design-system") {
        Column(
            Modifier.fillMaxSize().background(Ink).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SwTopBar(title = "Design system", unreadCount = 5, onSearch = {}, onNotifications = {})
            SectionHeader("Stat tiles", action = "See all")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("31", "Present", Modifier.weight(1f).height(108.dp), container = Lime)
                StatTile("6", "Absent", Modifier.weight(1f).height(108.dp), container = Coral)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("4", "Late", Modifier.weight(1f).height(108.dp), container = Sun)
                StatTile("48", "Roster", Modifier.weight(1f).height(108.dp), container = Volt)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("₹4.2L", "Payroll", Modifier.weight(1f).height(108.dp), container = Cream)
                StatTile("92%", "Rate", Modifier.weight(1f).height(108.dp), container = Surface1)
            }
            SectionHeader("Meters")
            MeterRow("Attendance", 91, Lime)
            MeterRow("Payroll cleared", 64, Flame)
            SectionHeader("Chips & pills")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillChip("Today", true, {})
                PillChip("Week", false, {})
                PillChip("Month", false, {})
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusPill("Present", Lime)
                StatusPill("Late", Sun)
                StatusPill("Absent", Coral)
                StatusPill("Leave", Volt)
            }
        }
    }
}
