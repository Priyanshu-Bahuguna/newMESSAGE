package com.example.newmessage

import android.app.IntentService
import android.content.Intent

class HeadlessSmsSendService : IntentService("HeadlessSmsSendService") {
    override fun onHandleIntent(intent: Intent?) {
        // Mandatory for default SMS app, implementation can be added later
    }
}