package com.example.newmessage

import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Telephony
import android.telephony.SmsManager
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.KeyEvent
import android.text.format.DateFormat
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ChatMessage(
    val id: Long,
    val body: String,
    val isSent: Boolean,
    val date: Long
)

class ChatAdapter(
    private val messages: List<ChatMessage>,
    private val onLongClick: (ChatMessage) -> Unit
) :
    RecyclerView.Adapter<ChatAdapter.ChatViewHolder>() {

    class ChatViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvChatMessageText: TextView = view.findViewById(R.id.tvChatMessageText)
        val container: ConstraintLayout = view.findViewById(R.id.clChatItem)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChatViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_chat_message, parent, false)
        return ChatViewHolder(view)
    }

    override fun onBindViewHolder(holder: ChatViewHolder, position: Int) {
        val message = messages[position]
        holder.tvChatMessageText.text = message.body
        
        holder.container.setOnLongClickListener {
            onLongClick(message)
            true
        }

        val set = ConstraintSet()
        set.clone(holder.container)
        if (message.isSent) {
            set.connect(R.id.tvChatMessageText, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END)
            set.clear(R.id.tvChatMessageText, ConstraintSet.START)
            holder.tvChatMessageText.setBackgroundResource(R.drawable.chat_bubble_sent_background)
        } else {
            set.connect(R.id.tvChatMessageText, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START)
            set.clear(R.id.tvChatMessageText, ConstraintSet.END)
            holder.tvChatMessageText.setBackgroundResource(R.drawable.chat_bubble_background)
        }
        set.applyTo(holder.container)
    }

    override fun getItemCount(): Int = messages.size
}

class ChatActivity : AppCompatActivity() {

    private lateinit var t9Handler: T9InputHandler
    private lateinit var ttsManager: TTSManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var threadId: Long = -1
    private var address: String = ""
    private var displayName: String = ""

    private var chatMessages: List<ChatMessage> = emptyList()
    private var navIndex: Int = -1
    private var enterPressCount: Int = 0
    private var isDeleting: Boolean = false
    private var isForwarding: Boolean = false

    private val voiceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            handleVoiceCommand(intent ?: return)
        }
    }

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "com.example.SESSION_CONTROL" -> {
                    val action = intent.getStringExtra("ACTION") ?: ""
                    ttsManager.setSessionActive(action == "START")
                }
                "com.example.REQUEST_CONTEXT" -> {
                    reportContext("viewing chat")
                }
            }
        }
    }

    private var lastEnterTime: Long = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_chat)

        if (intent?.getBooleanExtra("VOICE_SESSION", false) == true) {
            Log.d("ChatActivity", "onCreate: VOICE_SESSION extra detected. Silencing local TTS.")
            TTSManager.isVoiceSessionActive = true
        }
        
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.chatRoot)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        ttsManager = TTSManager(this) {}

        threadId = intent.getLongExtra("thread_id", -1)
        displayName = intent.getStringExtra("display_name") ?: "Chat"
        address = intent.getStringExtra("address") ?: ""

        findViewById<TextView>(R.id.tvChatContactName).text = displayName
        findViewById<TextView>(R.id.tvChatContactNumber).text = address

        val etChatMessage: EditText = findViewById(R.id.etChatMessage)
        val prefillBody = intent.getStringExtra("prefill_body")
        if (!prefillBody.isNullOrEmpty()) {
            etChatMessage.setText(prefillBody)
        }

        t9Handler = T9InputHandler(etChatMessage, ttsManager)

        val btnSendMessage: Button = findViewById(R.id.btnSendMessage)
        btnSendMessage.setOnClickListener {
            onSendMessageClicked()
        }

        findViewById<View>(android.R.id.content).apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
        etChatMessage.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            requestFocus()
        }

        if (threadId != -1L) {
            loadMessages(threadId)
            markAsRead(threadId)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SmsEventBus.events.collectLatest {
                    if (threadId != -1L) loadMessages(threadId)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter("com.example.VOICE_COMMAND")
        val sessionFilter = IntentFilter().apply {
            addAction("com.example.SESSION_CONTROL")
            addAction("com.example.REQUEST_CONTEXT")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(voiceReceiver, filter, RECEIVER_EXPORTED)
            registerReceiver(sessionReceiver, sessionFilter, RECEIVER_EXPORTED)
        } else {
            registerReceiver(voiceReceiver, filter)
            registerReceiver(sessionReceiver, sessionFilter)
        }

        if (TTSManager.isVoiceSessionActive) {
            ttsManager.speak("opened chats with $displayName, you can say next, previous to navigate messages. and forward or delete for dedicated actions, and say anything else to write it in the message")
        }
        reportContext("viewing chat")
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(voiceReceiver)
            unregisterReceiver(sessionReceiver)
        } catch (e: Exception) {}
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("VOICE_SESSION", false) == true) {
            Log.d("ChatActivity", "onNewIntent: VOICE_SESSION extra detected. Silencing local TTS.")
            ttsManager.setSessionActive(true)
        }
    }

    private fun reportContext(actionDesc: String) {
        val intent = Intent("com.example.UPDATE_UI_CONTEXT").apply {
            putExtra("SCREEN", "Messaging Chat with $displayName")
            putExtra("ACTION_DESC", actionDesc)
            putExtra("PACKAGE", packageName)
            setPackage("com.example.interactive")
        }
        sendBroadcast(intent)
    }

    private fun handleVoiceCommand(intent: Intent) {
        val action = intent.getStringExtra("ACTION") ?: return
        val data = intent.getStringExtra("DATA") ?: ""
        
        when (action) {
            "NEXT" -> {
                // Rule: Read latest to oldest. In ASC list, latest is at the end.
                if (chatMessages.isEmpty()) {
                    ttsManager.speak("no previous conversation found")
                    return
                }
                if (navIndex == -1) {
                    navIndex = chatMessages.size - 1
                } else if (navIndex > 0) {
                    navIndex--
                } else {
                    ttsManager.speak("reached end of list")
                    return
                }
                speakCurrentNavMessage()
            }
            "PREVIOUS" -> {
                if (chatMessages.isEmpty()) {
                    ttsManager.speak("no previous conversation found")
                    return
                }
                if (navIndex == -1) {
                    navIndex = chatMessages.size - 1
                } else if (navIndex < chatMessages.size - 1) {
                    navIndex++
                } else {
                    ttsManager.speak("reached end of list")
                    return
                }
                speakCurrentNavMessage()
            }
            "OPEN" -> {
                if (navIndex in chatMessages.indices) {
                    ttsManager.speak(chatMessages[navIndex].body)
                }
            }
            "DELETE" -> {
                if (navIndex in chatMessages.indices) {
                    isDeleting = true
                    ttsManager.speak("say confirm to delete, or cancel to stop this deletion")
                } else {
                    ttsManager.speak("say next to read a message and then your command to delete or forward that particular message")
                }
            }
            "CONFIRM" -> {
                if (isDeleting) {
                    deleteCurrentMessage()
                    isDeleting = false
                } else if (isForwarding) {
                    initiateForwarding()
                    isForwarding = false
                } else {
                    onSendMessageClicked()
                }
            }
            "CANCEL" -> {
                val et: EditText = findViewById(R.id.etChatMessage)
                if (et.text.isNotEmpty()) {
                    // Rule: Don't erase, just continue
                    ttsManager.speak("continuing message, speak more or say confirm to send")
                    isDeleting = false
                    isForwarding = false
                } else if (isDeleting || isForwarding) {
                    isDeleting = false
                    isForwarding = false
                    ttsManager.speak("cancelled")
                } else {
                    onBackPressedDispatcher.onBackPressed()
                }
            }
            "SEND_MESSAGE_PART" -> {
                val et: EditText = findViewById(R.id.etChatMessage)
                val currentText = et.text.toString()
                val newText = if (currentText.isNotEmpty()) "$currentText $data" else data
                et.setText(newText)
                ttsManager.speak("$newText, say confirm to send it or cancel to continue speaking the message")
            }
            "FORWARD" -> {
                if (navIndex in chatMessages.indices) {
                    isForwarding = true
                    ttsManager.speak("forwarding message, say confirm to choose contact or cancel to stop")
                } else {
                    ttsManager.speak("say next to read a message and then your command to delete or forward that particular message")
                }
            }
            "GO_BACK" -> {
                val et: EditText = findViewById(R.id.etChatMessage)
                et.setText("") // Rule: remove message
                finish() // go back to all messages
            }
        }
    }

    private fun speakCurrentNavMessage() {
        if (navIndex in chatMessages.indices) {
            val msg = chatMessages[navIndex]
            val prefix = if (msg.isSent) "You said: " else "$displayName said: "
            // Rule: This must go through ttsManager.speak to trigger redirection if session is active
            ttsManager.speak(prefix + msg.body)
            findViewById<RecyclerView>(R.id.rvChatMessages).smoothScrollToPosition(navIndex)
        }
    }

    private fun loadMessages(threadId: Long) {
        lifecycleScope.launch(Dispatchers.IO) {
            val messages = mutableListOf<ChatMessage>()
            val uri = Uri.parse("content://sms/conversations/$threadId")
            val projection = arrayOf("_id", "body", "type", "date")
            contentResolver.query(uri, projection, null, null, "date ASC")?.use { cursor ->
                val idIdx = cursor.getColumnIndex("_id")
                val bodyIdx = cursor.getColumnIndex("body")
                val typeIdx = cursor.getColumnIndex("type")
                val dateIdx = cursor.getColumnIndex("date")
                while (cursor.moveToNext()) {
                    messages.add(
                        ChatMessage(
                            cursor.getLong(idIdx),
                            cursor.getString(bodyIdx) ?: "",
                            cursor.getInt(typeIdx) == Telephony.Sms.MESSAGE_TYPE_SENT,
                            cursor.getLong(dateIdx)
                        )
                    )
                }
            }
            withContext(Dispatchers.Main) {
                chatMessages = messages
                val rv: RecyclerView = findViewById(R.id.rvChatMessages)
                rv.layoutManager = LinearLayoutManager(this@ChatActivity).apply {
                    stackFromEnd = true
                }
                rv.adapter = ChatAdapter(chatMessages) { message ->
                    showActionMenu(message)
                }
                rv.scrollToPosition(chatMessages.size - 1)
            }
        }
    }

    private fun onSendMessageClicked() {
        val et: EditText = findViewById(R.id.etChatMessage)
        val text = et.text.toString().trim()
        if (text.isNotEmpty() && address.isNotEmpty()) {
            try {
                // Clean the phone number: keep only digits and leading '+'
                val cleanAddress = address.replace(Regex("[^0-9+]"), "")
                
                val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }

                val parts = smsManager.divideMessage(text)
                if (parts.size > 1) {
                    smsManager.sendMultipartTextMessage(cleanAddress, null, parts, null, null)
                } else {
                    smsManager.sendTextMessage(cleanAddress, null, text, null, null)
                }

                saveSentMessage(address, text)
                et.setText("")
                ttsManager.speak("Message sent")
                
                // If it's a new conversation, resolve the thread ID
                if (threadId == -1L) {
                    threadId = resolveThreadId(address)
                }

                // Slight delay to ensure the system provider has finished the insertion
                mainHandler.postDelayed({
                    loadMessages(threadId)
                }, 400)
            } catch (e: Exception) {
                Log.e("ChatActivity", "Error sending message", e)
                ttsManager.speak("Failed to send message")
            }
        }
    }

    private fun saveSentMessage(address: String, body: String) {
        val values = ContentValues().apply {
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, System.currentTimeMillis())
            put(Telephony.Sms.READ, 1)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT)
            put(Telephony.Sms.THREAD_ID, threadId)
        }
        contentResolver.insert(Telephony.Sms.Sent.CONTENT_URI, values)
    }

    private fun markAsRead(threadId: Long) {
        val values = ContentValues().apply { put("read", 1) }
        contentResolver.update(Uri.parse("content://sms/inbox"), values, "thread_id = ?", arrayOf(threadId.toString()))
    }

    private fun resolveThreadId(address: String): Long {
        val uri = Uri.parse("content://sms/")
        val projection = arrayOf("thread_id")
        val selection = "address = ?"
        val selectionArgs = arrayOf(address)
        contentResolver.query(uri, projection, selection, selectionArgs, "date DESC LIMIT 1")?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getLong(0)
            }
        }
        return -1L
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode

        // Triple-Enter Exit
        if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            val currentTime = System.currentTimeMillis()
            if (currentTime - lastEnterTime < 600) {
                enterPressCount++
            } else {
                enterPressCount = 1
            }
            lastEnterTime = currentTime

            if (enterPressCount == 3) {
                mainHandler.removeCallbacksAndMessages(null)
                ttsManager.speak("quitting messages app")
                mainHandler.postDelayed({ finishAffinity() }, 1000)
                return true
            }
        }

        // STAR key logic for deletion/forwarding
        val isStarKey = keyCode == KeyEvent.KEYCODE_STAR || 
                        keyCode == KeyEvent.KEYCODE_NUMPAD_MULTIPLY || 
                        keyCode == 17 || 155 == keyCode ||
                        (keyCode == KeyEvent.KEYCODE_8 && event.isShiftPressed)

        if (event.action == KeyEvent.ACTION_DOWN && isStarKey) {
            if (navIndex in chatMessages.indices) {
                if (!isDeleting && !isForwarding) {
                    isDeleting = true
                    ttsManager.speak("press enter to delete current message, backspace to cancel")
                } else if (isDeleting) {
                    isDeleting = false
                    isForwarding = true
                    ttsManager.speak("press enter to forward current message, backspace to cancel")
                } else {
                    isForwarding = false
                    isDeleting = true
                    ttsManager.speak("press enter to delete current message, backspace to cancel")
                }
            }
            return true
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            // Handle confirmation/cancellation
            if (isDeleting) {
                if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                    deleteCurrentMessage()
                } else if (keyCode == KeyEvent.KEYCODE_DEL) {
                    isDeleting = false
                    ttsManager.speak("cancelled")
                }
                return true
            }

            if (isForwarding) {
                if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                    initiateForwarding()
                } else if (keyCode == KeyEvent.KEYCODE_DEL) {
                    isForwarding = false
                    ttsManager.speak("cancelled")
                }
                return true
            }

            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                val curr = System.currentTimeMillis()
                if (curr - lastEnterTime < 600) {
                    onSendMessageClicked()
                    return true
                }
                lastEnterTime = curr
            }

            if (keyCode == KeyEvent.KEYCODE_PLUS || keyCode == KeyEvent.KEYCODE_NUMPAD_ADD || keyCode == KeyEvent.KEYCODE_EQUALS) {
                navigateChat(1)
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_MINUS || keyCode == KeyEvent.KEYCODE_NUMPAD_SUBTRACT) {
                navigateChat(-1)
                return true
            }
            
            // Handle Backspace: stop TTS or normal backspace
            if (keyCode == KeyEvent.KEYCODE_DEL) {
                ttsManager.stop()
                val etChatMessage: EditText = findViewById(R.id.etChatMessage)
                if (etChatMessage.text.isEmpty()) {
                    finish()
                    return true
                }
            }
        }
        
        return super.dispatchKeyEvent(event)
    }

    private fun showActionMenu(message: ChatMessage) {
        val options = arrayOf("Forward", "Delete")
        android.app.AlertDialog.Builder(this)
            .setTitle("Message Options")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> { // Forward
                        isForwarding = false
                        val intent = Intent(this, NewMessageActivity::class.java)
                        intent.putExtra("forward_mode", true)
                        intent.putExtra("message_body", message.body)
                        startActivity(intent)
                    }
                    1 -> { // Delete
                        deleteSingleSms(message.id)
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteCurrentMessage() {
        if (navIndex in chatMessages.indices) {
            deleteSingleSms(chatMessages[navIndex].id)
        }
    }

    private fun deleteSingleSms(messageId: Long) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val uri = Uri.parse("content://sms/$messageId")
                val deleted = contentResolver.delete(uri, null, null)
                withContext(Dispatchers.Main) {
                    if (deleted > 0) {
                        ttsManager.speak("message deleted")
                        isDeleting = false
                        navIndex = -1
                        loadMessages(threadId)
                    } else {
                        ttsManager.speak("could not delete message")
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    ttsManager.speak("error deleting message")
                }
            }
        }
    }

    private fun initiateForwarding() {
        if (navIndex in chatMessages.indices) {
            val msg = chatMessages[navIndex]
            isForwarding = false
            val intent = Intent(this, NewMessageActivity::class.java)
            intent.putExtra("forward_mode", true)
            intent.putExtra("message_body", msg.body)
            startActivity(intent)
        }
    }

    private fun navigateChat(dir: Int) {
        if (chatMessages.isEmpty()) return
        navIndex = if (navIndex == -1) chatMessages.size - 1 else (navIndex + dir).coerceIn(0, chatMessages.size - 1)
        val msg = chatMessages[navIndex]
        ttsManager.speak((if (msg.isSent) "You said: " else "$displayName said: ") + msg.body)
        findViewById<RecyclerView>(R.id.rvChatMessages).smoothScrollToPosition(navIndex)
    }
}
