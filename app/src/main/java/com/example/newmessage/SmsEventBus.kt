package com.example.newmessage

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

data class IncomingSms(
    val address: String,
    val body: String,
    val timestamp: Long
)

object SmsEventBus {
    private val _events = MutableSharedFlow<IncomingSms>()
    val events = _events.asSharedFlow()

    suspend fun emit(event: IncomingSms) {
        _events.emit(event)
    }
}
