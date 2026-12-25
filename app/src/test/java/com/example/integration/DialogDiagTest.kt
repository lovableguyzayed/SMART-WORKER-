package com.example.integration

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.espresso.IdlingPolicies
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.ui.SwDateField
import com.example.ui.SwFormField
import com.example.ui.theme.SmartWorkerTheme
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = RobolectricDeviceQualifiers.Pixel7)
class DialogDiagTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun quick() = IdlingPolicies.setMasterPolicyTimeout(8, TimeUnit.SECONDS)

    private fun dialog(content: @Composable () -> Unit) {
        compose.setContent {
            SmartWorkerTheme { AlertDialog(onDismissRequest = {}, confirmButton = { Text("ok") }, text = content) }
        }
        compose.waitForIdle()
    }

    @Composable
    private fun People() = LazyColumn(Modifier.heightIn(max = 210.dp)) { items(3) { Text("p") } }

    @Test fun a_textOnly() = dialog { Text("x") }
    @Test fun b_fieldOnly() = dialog { SwFormField("n", "") {} }
    @Test fun c_listOnly() = dialog { People() }
    @Test fun d_listInScroll() = dialog { Column(Modifier.verticalScroll(rememberScrollState())) { People() } }
    @Test fun e_dateOnly() = dialog { SwDateField("d", LocalDate.now()) {} }
    @Test fun f_fieldInWindow() {
        compose.setContent { SmartWorkerTheme { SwFormField("n", "") {} } }
        compose.waitForIdle()
    }
    @Test fun g_listInScrollInWindow() {
        compose.setContent { SmartWorkerTheme { Column(Modifier.verticalScroll(rememberScrollState())) { SwFormField("n", "") {}; People() } } }
        compose.waitForIdle()
    }
}
