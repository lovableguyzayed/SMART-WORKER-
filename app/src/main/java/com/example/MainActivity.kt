package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.update.DownloadState
import com.example.update.UpdateDialog
import com.example.update.UpdateState
import com.example.update.UpdateViewModel
import com.example.ui.LocalAppContainer
import com.example.ui.collectAsStateLifecycle
import com.example.screens.SmartWorkerAttendanceScreen
import com.example.screens.SmartWorkerMoreScreen
import com.example.screens.SmartWorkerPayrollScreen
import com.example.screens.SmartWorkerWorkerDetailsScreen
import com.example.screens.SmartWorkerWorkersScreen
import com.example.screens.HomeScreen
import com.example.screens.LoginScreen
import com.example.screens.NotificationsScreen
import com.example.screens.TransactionsScreen
import com.example.ui.theme.Flame
import com.example.ui.theme.Hairline
import com.example.ui.theme.OnBright
import com.example.ui.theme.OnDark
import com.example.ui.theme.OnDarkMuted
import com.example.ui.theme.SmartWorkerTheme
import com.example.ui.theme.Sun
import com.example.ui.theme.Surface2
import com.example.ui.theme.White
import com.example.ui.vm.AppViewModel
import com.example.ui.vm.VmFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.example.data.repo.AuthRepository
import com.example.screens.BackupDialogs
import com.example.screens.BackupScreen
import com.example.screens.NewPasswordScreen
import com.example.screens.RecoveryCodeDialog
import com.example.screens.SetupScreen
import com.example.screens.rememberBackupPicker
import com.example.ui.theme.Ink
import com.example.ui.vm.DataViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app renders on a dark canvas regardless of the phone's theme, so
        // pin the system bars to light-on-transparent. Letting enableEdgeToEdge()
        // auto-detect would paint dark status icons over our dark background on
        // a phone set to light mode.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val container = (application as SmartWorkerApp).container
        // Runs again on every return to the foreground, so an app left open
        // overnight moves to the new day before anything is marked.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    container.dayClock.refresh()
                    delay(30_000)
                }
            }
        }
        setContent {
            SmartWorkerTheme {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    val factory = remember { VmFactory(container) }
                    val appVm: AppViewModel = viewModel(factory = factory)
                    AppRoot(appVm, factory)
                    // OTA self-update: overlays an AlertDialog when a newer APK is hosted.
                    UpdateGate()
                }
            }
        }
    }
}

@Composable
fun AppRoot(appVm: AppViewModel, factory: VmFactory) {
    val currentUser by appVm.currentUser.collectAsStateLifecycle()
    val snackbarMessage by appVm.snackbar.collectAsStateLifecycle()
    val snackbarHost = remember { SnackbarHostState() }

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let {
            snackbarHost.showSnackbar(it)
            appVm.clearMessage()
        }
    }

    val hasAccount by appVm.hasAccount.collectAsStateLifecycle()
    val recoveryCode by appVm.recoveryCode.collectAsStateLifecycle()
    val dataVm: DataViewModel = viewModel(factory = factory)
    val user = currentUser
    val publicPassword = remember(user?.passwordHash) { user != null && AuthRepository.usesPublicPassword(user) }

    when {
        hasAccount == null -> Box(Modifier.fillMaxSize().background(Ink))
        hasAccount == false -> SetupScreen(
            onCreate = appVm::createOwner,
            onRestore = rememberBackupPicker(dataVm::choose),
        )
        user == null -> LoginScreen(appVm)
        publicPassword -> NewPasswordScreen(
            name = user.fullName,
            onSave = { name, password, onResult -> appVm.changePassword(null, password, name, onResult) },
            onLogout = appVm::logout,
        )
        else -> MainShell(appVm, factory, snackbarHost)
    }
    BackupDialogs(dataVm)
    recoveryCode?.let { RecoveryCodeDialog(it, appVm::recoveryCodeNoted) }
}

/**
 * Checks the hosted manifest on launch and drives the OTA dialog. Renders nothing
 * until an update is available, so it can safely overlay the whole app.
 */
@Composable
private fun UpdateGate() {
    val vm: UpdateViewModel = viewModel()
    val updateState by vm.updateState.collectAsStateWithLifecycle()
    val downloadState by vm.downloadState.collectAsStateWithLifecycle()

    // Run the version check once, off the main thread (inside the ViewModel).
    LaunchedEffect(Unit) { vm.checkForUpdate() }

    // API 26+ install-permission round trip: open the "unknown apps" settings
    // screen, then resume the install automatically when the user returns.
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { vm.onInstallPermissionResult() }

    LaunchedEffect(downloadState) {
        if (downloadState is DownloadState.NeedsPermission) {
            permissionLauncher.launch(vm.installPermissionIntent())
        }
    }

    (updateState as? UpdateState.UpdateAvailable)?.let { available ->
        UpdateDialog(
            update = available,
            downloadState = downloadState,
            onDownload = { vm.downloadAndInstall(available.manifest) },
            onDismiss = { vm.dismissUpdate() },
        )
    }
}

/** Money, records and settings: the owner's side of the app. */
private val ADMIN_SCREENS = setOf(
    "payroll", "payslip", "transactions", "worker_form", "worker_report", "id_card", "assignments", "manage",
    "closures", "attendance_users", "company_settings", "reports", "notifications", "backup",
)

@Composable
fun MainShell(appVm: AppViewModel, factory: VmFactory, snackbarHost: SnackbarHostState) {
    var requestedScreen by remember { mutableStateOf("home") }
    var detailWorkerId by remember { mutableStateOf<Long?>(null) }
    var payslipWorkerId by remember { mutableStateOf<Long?>(null) }
    var payslipPeriod by remember { mutableStateOf(java.time.YearMonth.now()) }
    var formEditWorkerId by remember { mutableStateOf<Long?>(null) }
    var reportWorkerId by remember { mutableStateOf<Long?>(null) }
    var idCardWorkerId by remember { mutableStateOf<Long?>(null) }
    val currentUser by appVm.currentUser.collectAsStateLifecycle()
    val user = currentUser ?: return
    // One gate for every way in: no button can lead an attendance user to pay or settings.
    val currentScreen = if (!user.isAdmin && requestedScreen in ADMIN_SCREENS) "home" else requestedScreen

    // The only way into the worker form: it must be told whether this is a new
    // worker or an edit before the screen appears.
    val formVm: com.example.ui.vm.WorkerFormViewModel = viewModel(factory = factory)
    fun openWorkerForm(workerId: Long?) {
        formVm.open(workerId)
        formEditWorkerId = workerId
        requestedScreen = "worker_form"
    }

    val isTab = currentScreen in listOf("home", "workers", "attendance", "payroll", "more", "quick_mark")

    // System back mirrors the on-screen back arrows instead of exiting the app.
    androidx.activity.compose.BackHandler(enabled = !isTab || currentScreen != "home") {
        requestedScreen = when (currentScreen) {
            "worker_details" -> "workers"
            "worker_form" -> if (formEditWorkerId == null) "workers" else "worker_details"
            "worker_report" -> if (detailWorkerId != null) "worker_details" else "reports"
            "id_card" -> "worker_details"
            "payslip" -> "payroll"
            "quick_mark" -> "attendance"
            "transactions", "manage", "closures", "attendance_users", "company_settings", "reports", "assignments", "backup" -> "more"
            "notifications" -> "home"
            else -> "home"
        }
    }

    Scaffold(
        bottomBar = {
            if (isTab) UnifiedBottomNavBar(currentScreen, showPayroll = user.isAdmin) { requestedScreen = it }
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (isTab) padding else PaddingValues(0.dp))
        ) {
            Crossfade(targetState = currentScreen, label = "screen") { screen ->
                when (screen) {
                    "home" -> HomeScreen(
                        vm = viewModel(factory = factory),
                        user = user,
                        onOpenNotifications = { requestedScreen = "notifications" },
                        onQuickAction = { destination ->
                            if (destination == "worker_form") openWorkerForm(null) else requestedScreen = destination
                        },
                    )
                    "workers" -> SmartWorkerWorkersScreen(
                        vm = viewModel(factory = factory),
                        onOpenWorker = { id -> detailWorkerId = id; requestedScreen = "worker_details" },
                        isAdmin = user.isAdmin,
                        onAddWorker = { openWorkerForm(null) },
                    )
                    "attendance" -> SmartWorkerAttendanceScreen(
                        vm = viewModel(factory = factory),
                        user = user,
                        onOpenQuickMark = { requestedScreen = "quick_mark" },
                    )
                    "payroll" -> SmartWorkerPayrollScreen(
                        vm = viewModel(factory = factory),
                        isAdmin = user.isAdmin,
                        onOpenPayslip = { workerId, period ->
                            payslipWorkerId = workerId
                            payslipPeriod = period
                            requestedScreen = "payslip"
                        },
                    )
                    "more" -> SmartWorkerMoreScreen(
                        appVm = appVm,
                        onNavigate = { destination -> requestedScreen = destination },
                        onLogout = { appVm.logout() },
                    )
                    "backup" -> BackupScreen(vm = viewModel(factory = factory), onBack = { requestedScreen = "more" })
                    "transactions" -> TransactionsScreen(
                        vm = viewModel(factory = factory),
                        onBack = { requestedScreen = "more" },
                    )
                    "notifications" -> NotificationsScreen(
                        vm = viewModel(factory = factory),
                        onBack = { requestedScreen = "home" },
                    )
                    "worker_details" -> SmartWorkerWorkerDetailsScreen(
                        workerId = detailWorkerId ?: 0L,
                        user = user,
                        adminVm = viewModel(factory = factory),
                        onBack = { requestedScreen = "workers" },
                        onEdit = { id -> openWorkerForm(id) },
                        onOpenReport = { id -> reportWorkerId = id; requestedScreen = "worker_report" },
                        onOpenIdCard = { id -> idCardWorkerId = id; requestedScreen = "id_card" },
                    )
                    "id_card" -> com.example.screens.IdCardScreen(
                        workerId = idCardWorkerId ?: 0L,
                        onBack = { requestedScreen = "worker_details" },
                    )
                    "worker_form" -> com.example.screens.WorkerFormScreen(
                        vm = formVm,
                        onBack = {
                            requestedScreen = if (formEditWorkerId == null) "workers" else "worker_details"
                        },
                        onSaved = { message ->
                            appVm.showMessage(message)
                            requestedScreen = if (formEditWorkerId == null) "workers" else "worker_details"
                        },
                    )
                    "worker_report" -> com.example.screens.WorkerReportScreen(
                        vm = viewModel(factory = factory),
                        workerId = reportWorkerId ?: 0L,
                        onBack = { requestedScreen = if (detailWorkerId != null) "worker_details" else "reports" },
                    )
                    "assignments" -> com.example.screens.AssignmentsScreen(
                        vm = viewModel(factory = factory),
                        onBack = { requestedScreen = "more" },
                    )
                    "manage" -> com.example.screens.ManageScreen(
                        vm = viewModel(factory = factory),
                        onBack = { requestedScreen = "more" },
                    )
                    "closures" -> com.example.screens.ClosuresScreen(
                        vm = viewModel(factory = factory),
                        onBack = { requestedScreen = "more" },
                    )
                    "attendance_users" -> com.example.screens.AttendanceUsersScreen(
                        vm = viewModel(factory = factory),
                        onBack = { requestedScreen = "more" },
                    )
                    "company_settings" -> com.example.screens.CompanySettingsScreen(
                        vm = viewModel(factory = factory),
                        onBack = { requestedScreen = "more" },
                    )
                    "reports" -> com.example.screens.ReportsScreen(
                        onBack = { requestedScreen = "more" },
                        onOpenWorkerReport = { id ->
                            detailWorkerId = null
                            reportWorkerId = id
                            requestedScreen = "worker_report"
                        },
                    )
                    "missing_checkout" -> com.example.screens.MissingCheckoutScreen(
                        vm = viewModel(factory = factory),
                        user = user,
                        onBack = { requestedScreen = "home" },
                    )
                    "quick_mark" -> com.example.screens.QuickMarkScreen(
                        vm = viewModel(factory = factory),
                        user = user,
                        onBack = { requestedScreen = "attendance" },
                    )
                    "payslip" -> com.example.screens.PayslipScreen(
                        vm = viewModel(factory = factory),
                        workerId = payslipWorkerId ?: 0L,
                        period = payslipPeriod,
                        onBack = { requestedScreen = "payroll" },
                    )
                }
            }
        }
    }
}

@Composable
fun UnifiedBottomNavBar(currentTab: String, showPayroll: Boolean, onTabSelected: (String) -> Unit) {
    // Floating dark pill. The selected tab expands into a bright capsule that
    // carries its label; the others stay as quiet icons, and Scan sits on the
    // right as the hero action.
    Box(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().height(66.dp),
            shape = RoundedCornerShape(33.dp),
            color = Surface2,
            shadowElevation = 16.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, Hairline),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NavTab(Icons.Filled.Home, "Home", currentTab == "home") { onTabSelected("home") }
                NavTab(Icons.Filled.Groups, "Workers", currentTab == "workers") { onTabSelected("workers") }
                if (showPayroll) {
                    NavTab(Icons.Filled.Payments, "Payroll", currentTab == "payroll") { onTabSelected("payroll") }
                }
                NavTab(Icons.Filled.MoreHoriz, "More", currentTab == "more") { onTabSelected("more") }
                Spacer(Modifier.width(4.dp))
                ScanFab(currentTab == "quick_mark") { onTabSelected("quick_mark") }
            }
        }
    }
}

@Composable
private fun NavTab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val pill by animateColorAsState(if (selected) Sun else Color.Transparent, label = "pill")
    val fg by animateColorAsState(if (selected) OnBright else OnDarkMuted, label = "fg")
    Row(
        modifier = Modifier
            .height(46.dp)
            .clip(RoundedCornerShape(23.dp))
            .background(pill)
            .clickable(onClick = onClick)
            .padding(horizontal = if (selected) 14.dp else 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(21.dp))
        if (selected) {
            Spacer(Modifier.width(7.dp))
            Text(
                label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Hero action — opens Quick Mark (scan-to-attend), the app's primary action. */
@Composable
private fun ScanFab(selected: Boolean, onClick: () -> Unit) {
    val ring by animateColorAsState(if (selected) OnDark else Flame, label = "ring")
    Box(
        Modifier
            .size(50.dp)
            .clip(CircleShape)
            .background(ring)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Filled.QrCodeScanner,
            "Scan QR",
            tint = if (selected) OnBright else White,
            modifier = Modifier.size(24.dp),
        )
    }
}
