package com.example.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.SwFormField
import com.example.ui.SwPasswordField
import com.example.ui.theme.Coral
import com.example.ui.theme.Flame
import com.example.ui.theme.Ink
import com.example.ui.theme.OnDark
import com.example.ui.theme.OnDarkFaint
import com.example.ui.theme.OnDarkMuted
import com.example.ui.theme.Surface3
import com.example.ui.theme.SwType
import com.example.ui.theme.White

@Composable
private fun AccountPage(title: String, subtitle: String, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(Ink).imePadding()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(24.dp))
            Text(title, style = SwType.Headline.copy(fontSize = 28.sp), color = OnDark)
            Text(subtitle, style = SwType.Body, color = OnDarkMuted)
            Spacer(Modifier.height(4.dp))
            content()
        }
    }
}

@Composable
private fun MainButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(CircleShape)
            .background(if (enabled) Flame else Surface3)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = SwType.Title.copy(fontSize = 16.sp), color = if (enabled) White else OnDarkFaint)
    }
}

/** The two boxes must match before anything is sent. */
private fun mismatch(password: String, again: String) =
    if (password != again) "Dono password ek jaise nahi hain." else null

/** First opening: the owner's own account, or a backup from another phone. */
@Composable
internal fun SetupScreen(
    onCreate: (company: String, name: String, username: String, password: String, onResult: (String?) -> Unit) -> Unit,
    onRestore: () -> Unit,
) {
    var company by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    AccountPage("Shuru karte hain", "Apna account banao. Isi se aap app khologe, aur sirf aap paisa dekh paoge.") {
        SwFormField("Company ka naam", company) { company = it }
        SwFormField("Aapka naam", name) { name = it }
        SwFormField("Username", username) { username = it }
        SwPasswordField("Password", password) { password = it }
        SwPasswordField("Password dobara", again) { again = it }
        error?.let { Text(it, style = SwType.Body, color = Coral) }
        MainButton("Account banao", enabled = !busy && name.isNotBlank() && username.isNotBlank() && password.isNotBlank()) {
            error = mismatch(password, again)
            if (error == null) {
                busy = true
                onCreate(company, name, username, password) { error = it; busy = false }
            }
        }
        TextButton(onClick = onRestore, modifier = Modifier.fillMaxWidth()) {
            Text("Mere paas backup file hai", color = OnDark, fontSize = 15.sp)
        }
    }
}

/** Shown instead of the app while the account still has a password everyone knows. */
@Composable
internal fun NewPasswordScreen(
    name: String,
    onSave: (name: String, password: String, onResult: (String?) -> Unit) -> Unit,
    onLogout: () -> Unit,
) {
    var fullName by remember { mutableStateOf(name) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    AccountPage(
        "Apna password rakho",
        "Purana password sabko pata hai. Aage badhne ke liye apna naya password rakho. Aapka data waisa hi rahega.",
    ) {
        SwFormField("Aapka naam", fullName) { fullName = it }
        SwPasswordField("Naya password", password) { password = it }
        SwPasswordField("Password dobara", again) { again = it }
        error?.let { Text(it, style = SwType.Body, color = Coral) }
        MainButton("Password badlo", enabled = !busy && password.isNotBlank()) {
            error = mismatch(password, again)
            if (error == null) {
                busy = true
                onSave(fullName, password) { error = it; busy = false }
            }
        }
        TextButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) { Text("Log out", color = OnDarkMuted) }
    }
}

@Composable
internal fun ChangePasswordDialog(
    onDismiss: () -> Unit,
    onSave: (current: String, new: String, onResult: (String?) -> Unit) -> Unit,
) {
    var current by remember { mutableStateOf("") }
    PasswordDialog(
        title = "Password badlo",
        firstReady = current.isNotBlank(),
        firstField = { SwPasswordField("Purana password", current) { current = it } },
        onDismiss = onDismiss,
        onSave = { new, onResult -> onSave(current, new, onResult) },
    )
}

@Composable
internal fun ForgotPasswordDialog(
    onDismiss: () -> Unit,
    onSave: (code: String, new: String, onResult: (String?) -> Unit) -> Unit,
) {
    var code by remember { mutableStateOf("") }
    PasswordDialog(
        title = "Password bhool gaye?",
        firstReady = code.isNotBlank(),
        firstField = {
            Text("Malik: account banate waqt jo recovery code likha tha, wo dalo. Supervisor: malik se naya password lo.")
            SwFormField("Recovery code", code) { code = it }
        },
        onDismiss = onDismiss,
        onSave = { new, onResult -> onSave(code, new, onResult) },
    )
}

@Composable
private fun PasswordDialog(
    title: String,
    firstReady: Boolean,
    firstField: @Composable ColumnScope.() -> Unit,
    onDismiss: () -> Unit,
    onSave: (new: String, onResult: (String?) -> Unit) -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                firstField()
                SwPasswordField("Naya password", password) { password = it }
                SwPasswordField("Password dobara", again) { again = it }
                error?.let { Text(it, color = Coral) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = firstReady && password.isNotBlank(),
                onClick = {
                    error = mismatch(password, again)
                    if (error == null) onSave(password) { problem -> if (problem == null) onDismiss() else error = problem }
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Closes only with the button: without this code a forgotten password locks the data away. */
@Composable
internal fun RecoveryCodeDialog(code: String, onNoted: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Ye code likh lo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Password bhool gaye to sirf isi code se app khulega. Kaagaz par likhkar sambhal lo. Ye dobara nahi dikhega.")
                SelectionContainer {
                    Text(code, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, color = OnDark)
                }
                Text("Pehle ka koi code ab kaam nahi karega.", fontSize = 13.sp, color = OnDarkMuted)
            }
        },
        confirmButton = { TextButton(onClick = onNoted) { Text("Likh liya") } },
    )
}

/** Opens the phone's file picker. Types vary between file apps, so any file may be chosen; it is checked after. */
@Composable
internal fun rememberBackupPicker(onPicked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(onPicked) }
    return { launcher.launch(arrayOf("*/*")) }
}
