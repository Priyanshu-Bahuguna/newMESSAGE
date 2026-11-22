package com.example.newmessage

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Telephony
import android.telephony.SmsManager
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class ComposeSmsActivity : AppCompatActivity() {

    private val TAG = "ComposeSmsActivity"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        processVoiceIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        processVoiceIntent(intent)
    }

    private fun processVoiceIntent(intent: Intent?) {
        val recipient = intent?.getStringExtra("EXTRA_RECIPIENT")
        val body = intent?.getStringExtra("EXTRA_MESSAGE_BODY")
        val autoSend = intent?.getBooleanExtra("AUTO_SEND", false) ?: false

        if (autoSend && !recipient.isNullOrEmpty() && !body.isNullOrEmpty()) {
            sendMessage(recipient, body)
            finish()
        } else if (!recipient.isNullOrEmpty() || !body.isNullOrEmpty()) {
            // If we have data but not auto-sending, we could open NewMessageActivity with these prefilled
            val newMessageIntent = Intent(this, NewMessageActivity::class.java).apply {
                putExtra("prefill_recipient", recipient)
                putExtra("prefill_body", body)
            }
            startActivity(newMessageIntent)
            finish()
        } else {
            // Default behavior: just finish or go to NewMessage
            val newMessageIntent = Intent(this, NewMessageActivity::class.java)
            startActivity(newMessageIntent)
            finish()
        }
    }

    private fun sendMessage(phoneNumber: String, message: String) {
        try {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            smsManager.sendTextMessage(phoneNumber, null, message, null, null)
            saveSentMessage(phoneNumber, message)
            Log.d(TAG, "SMS sent to $phoneNumber")
        } catch (e: Exception) {
            Log.e(TAG, "Error sending SMS", e)
            Toast.makeText(this, "Failed to send message", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveSentMessage(phoneNumber: String, message: String) {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, phoneNumber)
            put(Telephony.Sms.BODY, message)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
        }
        contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
    }
}
