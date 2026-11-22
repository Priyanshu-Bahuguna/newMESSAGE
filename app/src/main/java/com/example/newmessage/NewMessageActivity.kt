package com.example.newmessage

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ContactSuggestionAdapter(
    private var contacts: List<Contact>,
    private var selectedPosition: Int = -1,
    private val onContactClick: (Contact) -> Unit
) : RecyclerView.Adapter<ContactSuggestionAdapter.ContactViewHolder>() {

    class ContactViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvName: TextView = view.findViewById(R.id.tvContactName)
        val tvNumber: TextView = view.findViewById(R.id.tvContactNumber)
    }

    fun updateContacts(newContacts: List<Contact>) {
        contacts = newContacts
        selectedPosition = if (contacts.isNotEmpty()) 0 else -1
        notifyDataSetChanged()
    }

    fun setSelectedPosition(position: Int) {
        val old = selectedPosition
        selectedPosition = position
        notifyItemChanged(old)
        notifyItemChanged(selectedPosition)
    }

    fun getSelectedContact(): Contact? {
        if (selectedPosition in contacts.indices) return contacts[selectedPosition]
        return null
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ContactViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_contact_suggestion, parent, false)
        return ContactViewHolder(view)
    }

    override fun onBindViewHolder(holder: ContactViewHolder, position: Int) {
        val contact = contacts[position]
        holder.tvName.text = contact.name
        holder.tvNumber.text = contact.number

        if (position == selectedPosition) {
            holder.itemView.setBackgroundResource(R.color.selected_item_background)
        } else {
            holder.itemView.setBackgroundResource(android.R.color.transparent)
        }

        holder.itemView.setOnClickListener { onContactClick(contact) }
    }

    override fun getItemCount(): Int = contacts.size
}

class NewMessageActivity : AppCompatActivity() {

    private lateinit var t9Handler: T9InputHandler
    private lateinit var ttsManager: TTSManager
    private lateinit var suggestionAdapter: ContactSuggestionAdapter
    private val handler = Handler(Looper.getMainLooper())
    private var allContacts: List<Contact> = emptyList()
    private var filteredContacts: List<Contact> = emptyList()
    private var selectedSuggestionIndex: Int = -1
    private var hasSpokenFirstSuggestion = false
    private var isForwardMode = false
    private var messageToForward: String? = null

    private val voiceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            Log.d("NewMessageActivity", "voiceReceiver: Intent received! Action: ${intent?.action}")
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
                    reportContext("creating message")
                }
            }
        }
    }
    
    private var lastEnterTime: Long = 0
    private var enterPressCount: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_new_message)

        if (intent?.getBooleanExtra("VOICE_SESSION", false) == true) {
            Log.d("NewMessageActivity", "onCreate: VOICE_SESSION extra detected. Silencing local TTS.")
            TTSManager.isVoiceSessionActive = true
        }
        
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.newMessageRoot)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        ttsManager = TTSManager(this) {
            if (isForwardMode) {
                ttsManager.speak("forward message, write contact name")
            }
        }

        isForwardMode = intent.getBooleanExtra("forward_mode", false)
        messageToForward = intent.getStringExtra("message_body")

        val prefillRecipient = intent.getStringExtra("prefill_recipient")
        val prefillBody = intent.getStringExtra("prefill_body")

        val etRecipient: EditText = findViewById(R.id.etRecipient)
        if (!prefillRecipient.isNullOrEmpty()) {
            etRecipient.setText(prefillRecipient)
        } else {
            etRecipient.setText("")
        }

        if (!prefillBody.isNullOrEmpty()) {
            // NewMessageActivity doesn't have a body field yet, it transitions to ChatActivity.
            // But we can store it or pass it forward.
            // For now, let's just use it if we transition.
        }
        t9Handler = T9InputHandler(etRecipient, ttsManager)
        t9Handler.isSilentMode = true

        val rvSuggestions: RecyclerView = findViewById(R.id.rvContactSuggestions)
        rvSuggestions.layoutManager = LinearLayoutManager(this)
        suggestionAdapter = ContactSuggestionAdapter(emptyList()) { contact ->
            startChatWithContact(contact)
        }
        rvSuggestions.adapter = suggestionAdapter

        // Restore focusability for hardware key reception
        findViewById<View>(android.R.id.content).apply {
            isFocusable = true
            isFocusableInTouchMode = true
        }
        etRecipient.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            requestFocus()
        }

        etRecipient.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                filterContacts(s?.toString() ?: "")
            }
        })

        loadAllContacts()
        broadcastNavState()

        if (intent?.action == "com.example.newmessage.VOICE_COMMAND") {
            handleVoiceCommand(intent)
        }
    }

    private fun broadcastNavState() {
        val intent = Intent("com.example.newmessage.NAV_STATE_CHANGED").apply {
            putExtra("STATE", "MESSAGE_COMPOSE_CONTACT")
            setPackage("com.example.interactive")
        }
        sendBroadcast(intent)
    }

    private fun loadAllContacts() {
        Log.d("NewMessageActivity", "loadAllContacts started")
        lifecycleScope.launch(Dispatchers.IO) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(this@NewMessageActivity, android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Log.e("NewMessageActivity", "Permission READ_CONTACTS not granted")
                return@launch
            }
            // Use LinkedHashMap keyed by normalized phone numbers to deduplicate
            val contactsMap = mutableMapOf<String, Contact>()
            try {
                val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                val projection = arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                )
                contentResolver.query(uri, projection, null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    Log.d("NewMessageActivity", "Query successful, cursor count: ${cursor.count}")
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameIndex) ?: ""
                        val rawNumber = cursor.getString(numberIndex) ?: ""
                        
                        // Normalize number for deduplication (digits only)
                        val normalized = rawNumber.replace(Regex("[^0-9]"), "")
                        if (normalized.isNotEmpty() && !contactsMap.containsKey(normalized)) {
                            contactsMap[normalized] = Contact(name, rawNumber)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("NewMessageActivity", "Error loading contacts", e)
            }
            allContacts = contactsMap.values.toList()
            Log.d("NewMessageActivity", "Loaded ${allContacts.size} unique contacts")
        }
    }

    private fun filterContacts(query: String) {
        if (query.isBlank()) {
            filteredContacts = emptyList()
            suggestionAdapter.updateContacts(filteredContacts)
            selectedSuggestionIndex = -1
            return
        }

        val q = query.trim().lowercase()
        val parts = q.split(" ")

        val results = if (parts.size >= 2) {
            // Dual prefix match (e.g., "ar n" matches "Arya nada")
            val p1 = parts[0]
            val p2 = parts[1]
            allContacts.filter { contact ->
                val nameParts = contact.name.lowercase().split(" ")
                if (nameParts.size >= 2) {
                    nameParts[0].startsWith(p1) && nameParts[1].startsWith(p2)
                } else {
                    false
                }
            }
        } else {
            // Priority 1: Exact first name match (or starts with)
            val exactFirst = allContacts.filter { it.name.lowercase().startsWith(q) && (it.name.length == q.length || it.name[q.length] == ' ') }
            
            // Priority 2: Starts with (but not exact first name)
            val startsWith = allContacts.filter { it.name.lowercase().startsWith(q) && !exactFirst.contains(it) }
            
            // Priority 3: Subpart match
            val contains = allContacts.filter { it.name.lowercase().contains(q) && !exactFirst.contains(it) && !startsWith.contains(it) }
            
            exactFirst + startsWith + contains
        }

        filteredContacts = results
        selectedSuggestionIndex = if (filteredContacts.isNotEmpty()) 0 else -1
        hasSpokenFirstSuggestion = false // Reset for new query
        suggestionAdapter.updateContacts(filteredContacts)

        if (query.isNotEmpty()) {
            val lastChar = query.last()
            val textToSpeak = if (lastChar == ' ') "space" else lastChar.toString()
            ttsManager.speak("$textToSpeak, ${filteredContacts.size} results found")
        }

        // Broadcast results for Accessibility Service
        if (intent.action == "com.example.newmessage.VOICE_COMMAND") {
            val summary = filteredContacts.take(5).joinToString(";") { "${it.name} (${it.number})" }
            val resultIntent = Intent("com.example.newmessage.SEARCH_RESULTS").apply {
                putExtra("COUNT", filteredContacts.size)
                putExtra("SUMMARY", summary)
            }
            sendBroadcast(resultIntent)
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
            registerReceiver(voiceReceiver, filter, Context.RECEIVER_EXPORTED)
            registerReceiver(sessionReceiver, sessionFilter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(voiceReceiver, filter)
            registerReceiver(sessionReceiver, sessionFilter)
        }

        if (TTSManager.isVoiceSessionActive) {
            if (!isForwardMode) {
                ttsManager.speak("composing new message, speak contact name")
            }
        } else {
            if (ttsManager != null && !isForwardMode) {
                ttsManager.speak("You are on New Message home screen")
            }
        }
        broadcastNavState()
        reportContext("speak contact name")
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(voiceReceiver)
            unregisterReceiver(sessionReceiver)
        } catch (e: Exception) {
            Log.e("NewMessageActivity", "Error unregistering receivers", e)
        }
    }

    private fun reportContext(actionDesc: String) {
        val intent = Intent("com.example.UPDATE_UI_CONTEXT").apply {
            putExtra("SCREEN", "Messaging - Create Message")
            putExtra("ACTION_DESC", actionDesc)
            putExtra("PACKAGE", packageName)
            setPackage("com.example.interactive")
        }
        sendBroadcast(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra("VOICE_SESSION", false) == true) {
            Log.d("NewMessageActivity", "onNewIntent: VOICE_SESSION extra detected. Silencing local TTS.")
            ttsManager.setSessionActive(true)
        }
        if (intent.action == "com.example.newmessage.VOICE_COMMAND") {
            handleVoiceCommand(intent)
        }
        broadcastNavState()
    }

    private fun handleVoiceCommand(intent: Intent) {
        val action = intent.getStringExtra("ACTION") ?: return
        val data = intent.getStringExtra("DATA") ?: ""
        Log.d("NewMessageActivity", "handleVoiceCommand: action=$action")

        when (action) {
            "NEXT" -> {
                navigateSuggestions(1)
            }
            "PREVIOUS" -> {
                navigateSuggestions(-1)
            }
            "SEARCH_CONTACTS" -> {
                val etRecipient: EditText = findViewById(R.id.etRecipient)
                etRecipient.setText(data)
                // Result count will be spoken by filterContacts -> ttsManager.speak
            }
            "CONFIRM" -> {
                val contact = if (selectedSuggestionIndex != -1) filteredContacts[selectedSuggestionIndex] else null
                if (contact != null) {
                    if (isForwardMode) forwardToContact(contact) else startChatWithContact(contact)
                }
            }
            "CANCEL" -> {
                onBackPressedDispatcher.onBackPressed()
            }
            "GO_BACK" -> {
                onBackPressedDispatcher.onBackPressed()
            }
        }
    }

    private var lastHandledDownCode: Int = -1

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode

        if (event.action == KeyEvent.ACTION_DOWN && T9InputHandler.isNumLockOffKey(keyCode)) {
            ttsManager.speak("numlock is off, turn it on to use numeric keys")
            return true
        }

        // Triple-Enter Exit (Global Priority)
        if (event.action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            val currentTime = System.currentTimeMillis()
            if (currentTime - lastEnterTime < 600) {
                enterPressCount++
            } else {
                enterPressCount = 1
            }
            lastEnterTime = currentTime

            if (enterPressCount == 3) {
                handler.removeCallbacksAndMessages(null)
                ttsManager.speak("quitting messages app")
                handler.postDelayed({ finishAffinity() }, 1000)
                return true
            }
        }

        val etRecipient: EditText = findViewById(R.id.etRecipient)

        // Pre-emptively block navigation keys from entering the input field
        val isNavigationKey = keyCode == KeyEvent.KEYCODE_PLUS || 
                              keyCode == KeyEvent.KEYCODE_MINUS || 
                              keyCode == KeyEvent.KEYCODE_EQUALS ||
                              keyCode == KeyEvent.KEYCODE_NUMPAD_ADD || 
                              keyCode == KeyEvent.KEYCODE_NUMPAD_SUBTRACT

        if (isNavigationKey) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> {
                        navigateSuggestions(1)
                    }
                    KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> {
                        navigateSuggestions(-1)
                    }
                }
            }
            return true // Consume both DOWN and UP to block character entry
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            // DOT key: Disabled
            if (keyCode == KeyEvent.KEYCODE_PERIOD || keyCode == KeyEvent.KEYCODE_NUMPAD_DOT) {
                return true
            }

            when (keyCode) {
                KeyEvent.KEYCODE_DEL -> {
                    if (etRecipient.text.isEmpty()) {
                        finish()
                        return true
                    }
                }
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    when (enterPressCount) {
                        1 -> {
                            handler.postDelayed({
                                if (enterPressCount == 1) {
                                    val contact = if (selectedSuggestionIndex != -1) filteredContacts[selectedSuggestionIndex] else null
                                    if (contact != null) {
                                        val instruction = if (isForwardMode) "double press enter to forward" else "double press enter to open chat"
                                        ttsManager.speak("${contact.name}, $instruction")
                                    } else {
                                        val text = etRecipient.text.toString()
                                        if (text.isNotEmpty()) ttsManager.speak(text)
                                    }
                                }
                            }, 500)
                        }
                        2 -> {
                            handler.postDelayed({
                                if (enterPressCount == 2) {
                                    handler.removeCallbacksAndMessages(null)
                                    if (selectedSuggestionIndex != -1 && selectedSuggestionIndex in filteredContacts.indices) {
                                        val contact = filteredContacts[selectedSuggestionIndex]
                                        if (isForwardMode) {
                                            forwardToContact(contact)
                                        } else {
                                            startChatWithContact(contact)
                                        }
                                    } else {
                                        startConversation()
                                    }
                                }
                            }, 500)
                        }
                    }
                    return true
                }
            }

            if (t9Handler.isT9Key(keyCode) || keyCode == KeyEvent.KEYCODE_DEL) {
                if (!etRecipient.isFocused) {
                    etRecipient.requestFocus()
                }
                lastHandledDownCode = keyCode
                t9Handler.onKeyDown(keyCode, event)
                return true
            }
        } else if (event.action == KeyEvent.ACTION_UP) {
            if (t9Handler.isT9Key(keyCode) || keyCode == KeyEvent.KEYCODE_DEL ||
                keyCode == KeyEvent.KEYCODE_PERIOD || keyCode == KeyEvent.KEYCODE_NUMPAD_DOT) {
                lastHandledDownCode = -1
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                return true
            }
        }

        return super.dispatchKeyEvent(event)
    }

    private fun navigateSuggestions(direction: Int) {
        if (filteredContacts.isEmpty()) {
            ttsManager.speak("no matching contact found")
            return
        }
        
        val oldPos = selectedSuggestionIndex
        
        if (!hasSpokenFirstSuggestion) {
            // First time pressing + or -, read the currently highlighted (top) contact
            val contact = filteredContacts[selectedSuggestionIndex]
            ttsManager.speak("${contact.name} ${contact.number}")
            hasSpokenFirstSuggestion = true
            return
        }

        // Check for end of list
        if (direction == 1 && selectedSuggestionIndex == filteredContacts.size - 1) {
            ttsManager.speak("reached end of list")
            return
        }

        selectedSuggestionIndex += direction
        
        if (selectedSuggestionIndex < 0) selectedSuggestionIndex = 0
        if (selectedSuggestionIndex >= filteredContacts.size) selectedSuggestionIndex = filteredContacts.size - 1
        
        if (oldPos != selectedSuggestionIndex) {
            suggestionAdapter.setSelectedPosition(selectedSuggestionIndex)
            findViewById<RecyclerView>(R.id.rvContactSuggestions).scrollToPosition(selectedSuggestionIndex)
            val contact = filteredContacts[selectedSuggestionIndex]
            ttsManager.speak("${contact.name} ${contact.number}")
        }
    }

    private fun forwardToContact(contact: Contact) {
        messageToForward?.let { body ->
            ttsManager.speak("message forwarded to ${contact.name}")
            sendMessage(contact.number, body)
            handler.postDelayed({ finish() }, 1000)
        }
    }

    private fun sendMessage(phoneNumber: String, message: String) {
        try {
            // Clean the phone number: keep only digits and leading '+'
            val cleanAddress = phoneNumber.replace(Regex("[^0-9+]"), "")

            val smsManager: android.telephony.SmsManager = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                this.getSystemService(android.telephony.SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                android.telephony.SmsManager.getDefault()
            }

            val parts = smsManager.divideMessage(message)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(cleanAddress, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(cleanAddress, null, message, null, null)
            }

            saveSentMessage(phoneNumber, message)
        } catch (e: Exception) {
            Log.e("NewMessageActivity", "Error sending SMS", e)
        }
    }

    private fun saveSentMessage(phoneNumber: String, message: String) {
        val values = android.content.ContentValues()
        values.put("address", phoneNumber)
        values.put("body", message)
        values.put("date", System.currentTimeMillis())
        values.put("read", 1)
        values.put("type", android.provider.Telephony.Sms.MESSAGE_TYPE_SENT)
        // Resolve threadId if possible to maintain thread consistency
        val threadId = resolveThreadId(phoneNumber)
        if (threadId != -1L) {
            values.put("thread_id", threadId)
        }
        contentResolver.insert(Uri.parse("content://sms/sent"), values)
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

    private fun startChatWithContact(contact: Contact) {
        ttsManager.speak("opened chat with ${contact.name}")
        val threadId = resolveThreadId(contact.number)
        val intent = Intent(this, ChatActivity::class.java)
        intent.putExtra("display_name", contact.name)
        intent.putExtra("address", contact.number)
        val prefillBody = intent.getStringExtra("prefill_body")
        if (prefillBody != null) {
            intent.putExtra("prefill_body", prefillBody)
        }
        if (threadId != -1L) {
            intent.putExtra("thread_id", threadId)
        }
        handler.postDelayed({
            startActivity(intent)
            finish()
        }, 1000)
    }

    private fun startConversation() {
        val recipient = findViewById<EditText>(R.id.etRecipient).text.toString()
        if (recipient.isNotEmpty()) {
            ttsManager.speak("opened chat with $recipient")
            val intent = Intent(this, ChatActivity::class.java)
            intent.putExtra("display_name", recipient)
            intent.putExtra("address", recipient)
            handler.postDelayed({
                startActivity(intent)
                finish()
            }, 1000)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        ttsManager.shutdown()
        t9Handler.cleanup()
    }
}
