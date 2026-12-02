package com.example.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BroadcastLogEntry(
    val timestampMs: Long = System.currentTimeMillis(),
    val tag: String,
    val message: String
) {
    val formattedTime: String
        get() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestampMs))
}

object BroadcastEventLog {
    private val dateFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val _logs = MutableStateFlow<List<BroadcastLogEntry>>(emptyList())
    val logs: StateFlow<List<BroadcastLogEntry>> = _logs.asStateFlow()

    fun log(tag: String, message: String) {
        val entry = BroadcastLogEntry(System.currentTimeMillis(), tag, message)
        val current = _logs.value
        val updated = (listOf(entry) + current).take(250) // keep last 250 events
        _logs.value = updated
    }

    fun exportPlainText(): String {
        return _logs.value.joinToString("\n") { "[${it.formattedTime}] [${it.tag}] ${it.message}" }
    }
}
