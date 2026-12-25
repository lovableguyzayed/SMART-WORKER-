package com.example.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.DividerColor
import com.example.ui.theme.Flame
import com.example.ui.theme.Hairline
import com.example.ui.theme.Navy
import com.example.ui.theme.OnDark
import com.example.ui.theme.OnDarkMuted
import com.example.ui.theme.PrimaryBlue
import com.example.ui.theme.Surface3
import com.example.ui.theme.TextSecondary
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import java.time.LocalTime
import java.util.Locale
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.material3.SelectableDates

/** Shared outlined text field used across admin forms. */
@Composable
fun SwFormField(
    label: String,
    value: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 13.sp) },
        singleLine = singleLine,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        colors = swFieldColors(),
    )
}

/** Hidden text with an eye to check what was typed. */
@Composable
fun SwPasswordField(label: String, value: String, onChange: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 13.sp) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    if (visible) "Hide $label" else "Show $label",
                )
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = swFieldColors(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwFormDropdown(
    label: String,
    value: String,
    options: List<String>,
    modifier: Modifier = Modifier.fillMaxWidth(),
    display: (String) -> String = { it },
    onChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = display(value),
            onValueChange = {},
            readOnly = true,
            label = { Text(label, fontSize = 13.sp) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable),
            shape = RoundedCornerShape(12.dp),
            colors = swFieldColors(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(display(option)) },
                    onClick = { onChange(option); expanded = false },
                )
            }
        }
    }
}

/**
 * Read-only field that opens a Material date picker. Pass null to allow "not set".
 * Days after [latest] cannot be chosen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwDateField(
    label: String,
    value: LocalDate?,
    modifier: Modifier = Modifier.fillMaxWidth(),
    latest: LocalDate? = null,
    onChange: (LocalDate?) -> Unit,
) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value?.format(DateTimeFormatter.ofPattern("dd MMM yyyy")) ?: "Not set",
        onValueChange = {},
        readOnly = true,
        label = { Text(label, fontSize = 13.sp) },
        modifier = modifier.clickable { show = true },
        enabled = false,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            disabledContainerColor = Surface3,
            disabledBorderColor = Hairline,
            disabledTextColor = OnDark,
            disabledLabelColor = OnDarkMuted,
            disabledTrailingIconColor = OnDarkMuted,
        ),
    )
    if (show) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = (value ?: LocalDate.now()).utcMillis(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) =
                    latest == null || utcTimeMillis <= latest.utcMillis()
            },
        )
        DatePickerDialog(
            onDismissRequest = { show = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let {
                        onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                    show = false
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { onChange(null); show = false }) { Text("Clear") }
            },
        ) { DatePicker(state = state) }
    }
}

private fun LocalDate.utcMillis(): Long = atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()

/** "9:05 AM" everywhere a clock time is shown. */
internal fun LocalTime.clockText(): String = format(CLOCK_FORMAT)

private val CLOCK_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwTimePickerDialog(
    initial: LocalTime,
    onDismiss: () -> Unit,
    onPick: (LocalTime) -> Unit,
    onClear: (() -> Unit)? = null,
) {
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = false)
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                TimePicker(state = state)
            }
        },
        confirmButton = {
            TextButton(onClick = { onPick(LocalTime.of(state.hour, state.minute)) }) { Text("OK") }
        },
        dismissButton = {
            Row {
                if (onClear != null) TextButton(onClick = onClear) { Text("Clear") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

/**
 * A time stored as "HH:mm", chosen from a clock. Typing it let "9:00" fail to
 * parse and silently save the worker without a shift.
 */
@Composable
fun SwTimeField(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), onChange: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    val time = runCatching { LocalTime.parse(value) }.getOrNull()
    OutlinedTextField(
        value = time?.clockText() ?: "Not set",
        onValueChange = {},
        readOnly = true,
        enabled = false,
        label = { Text(label, fontSize = 13.sp) },
        modifier = modifier.clickable { show = true },
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            disabledContainerColor = Surface3,
            disabledBorderColor = Hairline,
            disabledTextColor = OnDark,
            disabledLabelColor = OnDarkMuted,
        ),
    )
    if (show) {
        SwTimePickerDialog(
            initial = time ?: LocalTime.of(9, 0),
            onDismiss = { show = false },
            onPick = { onChange("%02d:%02d".format(Locale.US, it.hour, it.minute)); show = false },
            onClear = { onChange(""); show = false },
        )
    }
}

@Composable
fun SwSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Navy)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = TextSecondary)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Flame),
        )
    }
}

/**
 * One palette for every form field: a filled dark well like the search and
 * login pills, with the hero accent only on focus.
 */
@Composable
internal fun swFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = OnDark,
    unfocusedTextColor = OnDark,
    focusedContainerColor = Surface3,
    unfocusedContainerColor = Surface3,
    disabledContainerColor = Surface3,
    cursorColor = Flame,
    focusedBorderColor = Flame,
    unfocusedBorderColor = Hairline,
    focusedLabelColor = Flame,
    unfocusedLabelColor = OnDarkMuted,
    focusedTrailingIconColor = OnDarkMuted,
    unfocusedTrailingIconColor = OnDarkMuted,
)
