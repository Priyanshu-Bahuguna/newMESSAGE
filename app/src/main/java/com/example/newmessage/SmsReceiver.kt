package com.example.newmessage

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Telephony
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class SmsReceiver : BroadcastReceiver() {
    private val receiverScope = CoroutineScope(Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Telephony.Sms.Intents.SMS_DELIVER_ACTION) {
            val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
            if (messages.isEmpty()) return

            val address = messages[0].displayOriginatingAddress ?: ""
            val body = messages.joinToString("") { it.displayMessageBody ?: "" }
            val timestamp = messages[0].timestampMillis

            Log.d("SmsReceiver", "Received SMS from $address: $body")

            val pendingResult = goAsync()
            receiverScope.launch {
                try {
                    kotlinx.coroutines.withTimeoutOrNull(10000) {
                        val values = ContentValues().apply {
                            put(Telephony.Sms.ADDRESS, address)
                            put(Telephony.Sms.BODY, body)
                            put(Telephony.Sms.DATE, timestamp)
                            put(Telephony.Sms.READ, 0) // Unread
                            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                        }
                        context.contentResolver.insert(Uri.parse("content://sms/inbox"), values)
                        
                        // Resolve threadId to show notification and open ChatActivity correctly
                        val threadId = resolveThreadId(context, address)
                        NotificationHelper.showNotification(context, address, body, threadId)
                        
                        // Broadcast event for real-time UI/TTS updates
                        SmsEventBus.emit(IncomingSms(address, body, timestamp))
                    }
                } catch (e: Exception) {
                    Log.e("SmsReceiver", "Error saving SMS to database", e)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    private fun resolveThreadId(context: Context, address: String): Long {
        val uri = Uri.parse("content://sms/")
        val projection = arrayOf("thread_id")
        val selection = "address = ?"
        val selectionArgs = arrayOf(address)
        context.contentResolver.query(uri, projection, selection, selectionArgs, "date DESC LIMIT 1")?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getLong(0)
            }
        }
        return -1L
    }
}
