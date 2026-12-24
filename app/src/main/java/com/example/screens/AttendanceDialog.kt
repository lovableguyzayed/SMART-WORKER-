package com.example.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.AttendanceRecord
import com.example.data.model.AttendanceStatus
import com.example.data.model.Worker
import com.example.data.repo.AttendanceAction
import com.example.domain.PayrollCalculator
import com.example.ui.PillChip
import com.example.ui.SwTimePickerDialog
import com.example.ui.clockText
import com.example.ui.contentColorsFor
import com.example.ui.theme.Coral
import com.example.ui.theme.Flame
import com.example.ui.theme.Lime
import com.example.ui.theme.OnDark
import com.example.ui.theme.OnDarkMuted
import com.example.ui.theme.Sun
import com.example.ui.theme.Surface2
import com.example.ui.theme.Surface3
import com.example.ui.theme.SwType
import com.example.ui.theme.Volt
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val WORKING = listOf(AttendanceStatus.PRESENT, AttendanceStatus.LATE)

/**
 * One worker's day. Offers only what makes sense next: "Aaya" until they are
 * in, then "Gaya" until they are out. Correcting times is a separate step, so a
 * repeated tap can never close a shift.
 */
@Composable
internal fun AttendanceDialog(
    worker: Worker,
    record: AttendanceRecord?,
    date: LocalDate,
    isAdmin: Boolean,
    onDismiss: () -> Unit,
    onAction: (AttendanceAction) -> Unit,
) {
    var fixing by remember { mutableStateOf(false) }
    if (fixing) {
        FixEntryDialog(worker, record, date, onDismiss, onAction)
        return
    }

    val isToday = date == LocalDate.now()
    val working = record != null && record.status in WORKING
    val isIn = working && record?.checkInTime != null
    val isOut = isIn && record?.checkOutTime != null
    // Unmarked, or marked absent/leave: an admin may still record an arrival.
    val canCome = !isIn && (record == null || working || isAdmin)

    var time by remember { mutableStateOf<LocalTime?>(null) }
    var picking by remember { mutableStateOf(false) }
    val fallback = if (isIn) worker.endTime ?: LocalTime.of(18, 0) else worker.startTime ?: LocalTime.of(9, 0)
    val timeLabel = time?.clockText() ?: if (isToday) "abhi (now)" else fallback.clockText()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface2,
        title = { DialogTitle(worker, date) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                if (record != null) {
                    Text(dayLine(record), style = SwType.Title.copy(fontSize = 15.sp), color = statusAccent(record.status))
                }
                if (canCome) {
                    Choice("Aaya", "Check in  ·  $timeLabel", Lime) { onAction(AttendanceAction.CheckIn(time)) }
                    Choice("Late aaya", "Check in, marked late  ·  $timeLabel", Sun) {
                        onAction(AttendanceAction.CheckIn(time, late = true))
                    }
                }
                if (isIn && !isOut) {
                    Choice("Gaya", "Check out  ·  $timeLabel", Sun) { onAction(AttendanceAction.CheckOut(time)) }
                }
                if (isAdmin && (canCome || (isIn && !isOut))) {
                    TimeLine("Time", timeLabel) { picking = true }
                }
                if (isAdmin && record == null) {
                    Choice("Nahi aaya", "Absent", Coral) { onAction(AttendanceAction.SetStatus(AttendanceStatus.ABSENT)) }
                    Choice("Chhutti", "On leave", Volt) { onAction(AttendanceAction.SetStatus(AttendanceStatus.LEAVE)) }
                }
                if (isAdmin && record != null) {
                    TextButton(onClick = { fixing = true }) {
                        Text("Theek karo ya hatao (fix / remove)", color = Flame)
                    }
                }
                if (!isAdmin && record != null && (isOut || !working)) {
                    Text("Only the administrator can change this entry.", style = SwType.Caption, color = OnDarkMuted)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = OnDarkMuted) } },
    )

    if (picking) {
        SwTimePickerDialog(
            initial = time ?: if (isToday) LocalTime.now() else fallback,
            onDismiss = { picking = false },
            onPick = { time = it; picking = false },
        )
    }
}

/** Admin correction of the whole day: status, both times, or removing the entry. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FixEntryDialog(
    worker: Worker,
    record: AttendanceRecord?,
    date: LocalDate,
    onDismiss: () -> Unit,
    onAction: (AttendanceAction) -> Unit,
) {
    var status by remember { mutableStateOf(record?.status ?: AttendanceStatus.PRESENT) }
    var came by remember {
        mutableStateOf(record?.checkInTime?.toLocalTime() ?: worker.startTime ?: LocalTime.of(9, 0))
    }
    var left by remember { mutableStateOf(record?.checkOutTime?.toLocalTime()) }
    var picking by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Surface2,
        title = { DialogTitle(worker, date) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        Triple(AttendanceStatus.PRESENT, "Present", Lime),
                        Triple(AttendanceStatus.LATE, "Late", Sun),
                        Triple(AttendanceStatus.ABSENT, "Absent", Coral),
                        Triple(AttendanceStatus.LEAVE, "Leave", Volt),
                    ).forEach { (value, label, accent) ->
                        PillChip(label, status == value, { status = value }, accent = accent)
                    }
                }
                if (status in WORKING) {
                    TimeLine("Aaya (in)", came.clockText()) { picking = "in" }
                    TimeLine("Gaya (out)", left?.clockText() ?: "Set nahi hai") { picking = "out" }
                }
                if (record != null) {
                    TextButton(onClick = { onAction(AttendanceAction.Remove) }) {
                        Text("Entry hatao (remove)", color = Coral)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAction(AttendanceAction.Edit(status, came, left)) }) {
                Text("Save", color = Lime)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = OnDarkMuted) } },
    )

    when (picking) {
        "in" -> SwTimePickerDialog(
            initial = came,
            onDismiss = { picking = null },
            onPick = {
                came = it
                // The new time decides late or on time; the admin can still override it.
                status = if (PayrollCalculator.isLateCheckIn(worker, date, date.atTime(it))) {
                    AttendanceStatus.LATE
                } else {
                    AttendanceStatus.PRESENT
                }
                picking = null
            },
        )
        "out" -> SwTimePickerDialog(
            initial = left ?: worker.endTime ?: LocalTime.of(18, 0),
            onDismiss = { picking = null },
            onPick = { left = it; picking = null },
            onClear = { left = null; picking = null },
        )
    }
}

/** "Came 9:02 AM, not out yet" — the day's state in one line. */
internal fun dayLine(record: AttendanceRecord): String {
    val came = record.checkInTime
    val left = record.checkOutTime
    return when {
        record.status == AttendanceStatus.ABSENT -> "Absent"
        record.status == AttendanceStatus.LEAVE -> "On leave"
        came == null -> "Present, no time recorded"
        left == null -> "In ${came.toLocalTime().clockText()}, not out yet"
        else -> "In ${came.toLocalTime().clockText()}, out ${left.toLocalTime().clockText()}"
    }
}

@Composable
private fun DialogTitle(worker: Worker, date: LocalDate) {
    Column {
        Text(worker.fullName, style = SwType.Title.copy(fontSize = 17.sp), color = OnDark)
        Text(
            "${worker.workerCode}  ·  ${date.format(DateTimeFormatter.ofPattern("EEE, dd MMM"))}",
            style = SwType.Caption, color = OnDarkMuted,
        )
    }
}

@Composable
private fun Choice(label: String, sub: String, color: Color, onClick: () -> Unit) {
    val (fg, subtle) = contentColorsFor(color)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(color)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(label, style = SwType.Title.copy(fontSize = 16.sp), color = fg)
        Text(sub, style = SwType.Caption, color = subtle)
    }
}

@Composable
private fun TimeLine(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Surface3)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = SwType.Body, color = OnDarkMuted, modifier = Modifier.weight(1f))
        Text(value, style = SwType.Title.copy(fontSize = 15.sp), color = OnDark)
        Spacer(Modifier.width(10.dp))
        Text("Badlo", style = SwType.Caption, color = Flame)
    }
}
