package com.example.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

/**
 * The calendar day the app believes it is.
 *
 * ViewModels here live as long as the activity, so one that reads
 * LocalDate.now() once keeps yesterday's date when the app is left open
 * overnight — and attendance then lands on the wrong day. They observe [today]
 * instead; MainActivity calls [refresh] on every return to the foreground and
 * periodically while the app is visible.
 */
class DayClock(private val now: () -> LocalDate = { LocalDate.now() }) {
    private val _today = MutableStateFlow(now())
    val today: StateFlow<LocalDate> = _today.asStateFlow()

    fun refresh() { _today.value = now() }
}
