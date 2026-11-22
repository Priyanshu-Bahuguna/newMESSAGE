package com.example.newmessage

import android.Manifest
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Telephony
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.util.Log
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import android.widget.ImageView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class MessageThread(
    val threadId: Long,
    val senderName: String,
    val address: String,
    val messagePreview: String,
    val timestamp: String,
    val date: Long
)

class MessageAdapter(
    private var threads: List<MessageThread>,
    private var selectedPosition: Int = -1,
    private val onItemClick: (MessageThread) -> Unit,
    private val onDeleteClick: (MessageThread) -> Unit
) :
    RecyclerView.Adapter<MessageAdapter.MessageViewHolder>() {

    class MessageViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvSenderName: TextView = view.findViewById(R.id.tvSenderName)
        val tvMessagePreview: TextView = view.findViewById(R.id.tvMessagePreview)
        val tvTimestamp: TextView = view.findViewById(R.id.tvTimestamp)
        val ivDelete: ImageView = view.findViewById(R.id.ivDelete)
    }

    fun updateThreads(newThreads: List<MessageThread>) {
        threads = newThreads
        notifyDataSetChanged()
    }

    fun setSelectedPosition(position: Int) {
        val oldPosition = selectedPosition
        selectedPosition = position
        notifyItemChanged(oldPosition)
        notifyItemChanged(selectedPosition)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_message, parent, false)
        return MessageViewHolder(view)
    }

    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        val thread = threads[position]
        holder.tvSenderName.text = thread.senderName
        holder.tvMessagePreview.text = thread.messagePreview
        holder.tvTimestamp.text = thread.timestamp

        holder.itemView.setOnClickListener {
            onItemClick(thread)
        }

        holder.ivDelete.setOnClickListener {
            onDeleteClick(thread)
        }

        if (position == selectedPosition) {
            holder.itemView.setBackgroundResource(R.color.selected_item_background)
        } else {
            holder.itemView.setBackgroundResource(android.R.color.transparent)
        }
    }

    override fun getItemCount(): Int = threads.size
}

class MainActivity : AppCompatActivity() {

    private lateinit var requestPermissionLauncher: ActivityResultLauncher<Array<String>>
    private lateinit var roleManagerLauncher: ActivityResultLauncher<Intent>
    private lateinit var ttsManager: TTSManager

    private var selectedPosition: Int = 0
    private var messageThreads: List<MessageThread> = emptyList()
    private var filteredThreads: List<MessageThread> = emptyList()
    
    private var isSearchModeActive = false
    private lateinit var searchT9Handler: T9InputHandler
    private val mainHandler = Handler(Looper.getMainLooper())

    private var lastEnterTime: Long = 0
    private var enterPressCount: Int = 0
    private var isInitialResume: Boolean = true
    private var isFirstVoiceGreetingDone = false
    private var hasSpokenFirstMessage = false
    private var limitThreads = 10
    private var isLoadingMore = false
    private var hasAnnouncedUnreadCount = false

    private val voiceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            Log.d("MainActivity", "voiceReceiver: Intent received! Action: ${intent?.action}")
            handleVoiceCommand(intent ?: return)
        }
    }

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "com.example.SESSION_CONTROL" -> {
                    val action = intent.getStringExtra("ACTION") ?: ""
                    Log.d("MainActivity", "SESSION_CONTROL received: $action")
                    ttsManager.setSessionActive(action == "START")
                }
                "com.example.REQUEST_CONTEXT" -> {
                    Log.d("MainActivity", "REQUEST_CONTEXT received")
                    reportContext("ready")
                }
            }
        }
    }

    enum class NavMode { ALL_MESSAGES, PENDING_NEW_MESSAGE, PENDING_SEARCH, UNREAD_MESSAGES, PENDING_UNREAD, PENDING_DELETE }
    private var currentNavMode = NavMode.ALL_MESSAGES
        set(value) {
            field = value
            broadcastNavState()
            reportContext("on " + value.name.lowercase().replace("_", " "))
        }

    private fun broadcastNavState() {
        val state = if (isSearchModeActive) "MESSAGE_SEARCH" else currentNavMode.name
        Log.d("MainActivity", "Broadcasting state: $state")
        val intent = Intent("com.example.newmessage.NAV_STATE_CHANGED").apply {
            putExtra("STATE", state)
            setPackage("com.example.interactive")
        }
        sendBroadcast(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }

        if (intent?.getBooleanExtra("VOICE_SESSION", false) == true) {
            Log.d("MainActivity", "onCreate: VOICE_SESSION extra detected. Silencing local TTS.")
            TTSManager.isVoiceSessionActive = true
        }

        if (intent?.action == "com.example.newmessage.VOICE_COMMAND") {
            handleVoiceCommand(intent)
        }

        ttsManager = TTSManager(this) {
            val unreadCount = getUnreadCount()
            val unreadText = if (unreadCount > 0) ", you have $unreadCount unread messages" else ""
            ttsManager.speak("opened messages app$unreadText")
        }

        requestPermissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { permissions ->
            if (permissions.values.all { it }) {
                loadMessages()
            }
        }

        roleManagerLauncher = registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == RESULT_OK) {
                checkPermissionsAndLoad()
            }
        }

        val rvMessages: RecyclerView = findViewById(R.id.rvMessages)
        rvMessages.layoutManager = LinearLayoutManager(this)

        rvMessages.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)
                val layoutManager = recyclerView.layoutManager as LinearLayoutManager
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                val totalItems = layoutManager.itemCount

                // When user reaches the end of current list, load more
                if (!isLoadingMore && !isSearchModeActive && lastVisible >= totalItems - 1 && totalItems >= limitThreads) {
                    limitThreads += 5 // Load in small batches for smoother feel
                    loadMessages()
                }
            }
        })

        val fabAdd: View = findViewById(R.id.fabAdd)
        fabAdd.setOnClickListener {
            val intent = Intent(this, NewMessageActivity::class.java)
            startActivity(intent)
        }

        findViewById<View>(R.id.ivSearchIcon).setOnClickListener {
            enterSearchMode()
        }

        findViewById<View>(R.id.ivFilterIcon).setOnClickListener {
            cycleNavMode()
        }

        val etSearch: EditText = findViewById(R.id.etUniversalSearch)
        searchT9Handler = T9InputHandler(etSearch, ttsManager)
        
        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                filterThreads(s?.toString() ?: "")
            }
        })

        // Ensure the root view is focusable so it can receive key events
        findViewById<View>(R.id.main).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            requestFocus()
        }

        checkDefaultSmsApp()
        NotificationHelper.createNotificationChannel(this)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isSearchModeActive) {
                    exitSearchMode()
                } else if (currentNavMode == NavMode.UNREAD_MESSAGES) {
                    currentNavMode = NavMode.ALL_MESSAGES
                    ttsManager.speak("showing all messages")
                    limitThreads = 10
                    loadMessages()
                } else {
                    // Do nothing - prevents minimizing/closing app from home screen
                    Log.d("MainActivity", "Back button pressed on home screen - ignoring")
                }
            }
        })

        // Listen for real-time incoming messages to refresh the list
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SmsEventBus.events.collectLatest {
                    loadMessages()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Log.d("MainActivity", "onResume: isVoiceSessionActive=${TTSManager.isVoiceSessionActive}")
        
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
        reportContext("ready")

        // Reload messages to show latest updates when returning from chat
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
            loadMessages()
            if (TTSManager.isVoiceSessionActive) {
                if (!isFirstVoiceGreetingDone) {
                    isFirstVoiceGreetingDone = true
                    ttsManager.speak("you can give commands like next, previous to navigate messages. open : to open the chat, unread : to list unread messages, search : to find a message, or delete to remove all chats from a recepient")
                } else if (!isInitialResume) {
                    ttsManager.speak("You are on Messages home screen")
                }
            } else if (!isInitialResume) {
                ttsManager.speak("You are on Messages home screen")
            }
            isInitialResume = false
        }
        broadcastNavState()
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(voiceReceiver)
            unregisterReceiver(sessionReceiver)
        } catch (e: Exception) {
            Log.e("MainActivity", "Error unregistering receivers", e)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

        if (intent.getBooleanExtra("VOICE_SESSION", false) == true) {
            Log.d("MainActivity", "onNewIntent: VOICE_SESSION extra detected. Silencing local TTS.")
            ttsManager.setSessionActive(true)
        }

        if (intent.action == "com.example.newmessage.VOICE_COMMAND") {
            handleVoiceCommand(intent)
        }
        broadcastNavState()
    }

    private fun reportContext(actionDesc: String) {
        val intent = Intent("com.example.UPDATE_UI_CONTEXT").apply {
            putExtra("SCREEN", "Messaging - " + currentNavMode.name)
            putExtra("ACTION_DESC", actionDesc)
            putExtra("PACKAGE", packageName)
            setPackage("com.example.interactive")
        }
        sendBroadcast(intent)
    }

    private fun handleVoiceCommand(intent: Intent) {
        val action = intent.getStringExtra("ACTION") ?: return
        val data = intent.getStringExtra("DATA") ?: ""
        Log.d("MainActivity", "handleVoiceCommand: action=$action")

        when (action) {
            "NEXT" -> {
                val threads = if (isSearchModeActive) filteredThreads else messageThreads
                if (threads.isEmpty()) return
                if (!hasSpokenFirstMessage) {
                    val thread = threads[selectedPosition]
                    speakMessageDetails(thread)
                    hasSpokenFirstMessage = true
                } else {
                    navigateList(1)
                }
            }
            "PREVIOUS" -> {
                val threads = if (isSearchModeActive) filteredThreads else messageThreads
                if (threads.isEmpty()) return
                if (!hasSpokenFirstMessage) {
                    val thread = threads[selectedPosition]
                    speakMessageDetails(thread)
                    hasSpokenFirstMessage = true
                } else {
                    navigateList(-1)
                }
            }
            "OPEN" -> {
                openSelectedChat()
            }
            "UNREAD" -> {
                currentNavMode = NavMode.UNREAD_MESSAGES
                limitThreads = 10
                loadMessages()
                ttsManager.speak("listed all unread messages")
            }
            "DELETE" -> {
                if (selectedPosition in messageThreads.indices) {
                    val thread = messageThreads[selectedPosition]
                    currentNavMode = NavMode.PENDING_DELETE
                    ttsManager.speak("say confirm to delete conversation with ${thread.senderName} or cancel to cancel it")
                }
            }
            "SEARCH_PROMPT" -> {
                val query = data.replace("search", "").trim()
                if (query.isNotEmpty()) {
                    if (!isSearchModeActive) enterSearchMode()
                    val etSearch: EditText = findViewById(R.id.etUniversalSearch)
                    etSearch.setText(query)
                } else {
                    ttsManager.speak("say the message you want to search for")
                    enterSearchMode()
                }
            }
            "SEARCH" -> {
                val query = data.trim()
                if (query.isNotEmpty()) {
                    if (!isSearchModeActive) enterSearchMode()
                    val etSearch: EditText = findViewById(R.id.etUniversalSearch)
                    etSearch.setText(query)
                }
            }
            "COMPOSE" -> {
                val intent = Intent(this, NewMessageActivity::class.java)
                startActivity(intent)
            }
            "SEARCH_CONTACTS" -> {
                val intent = Intent(this, NewMessageActivity::class.java)
                startActivity(intent)
            }
            "CONFIRM" -> {
                if (currentNavMode == NavMode.PENDING_DELETE) {
                    deleteSelectedConversation()
                }
            }
            "GO_BACK" -> {
                if (isSearchModeActive) {
                    exitSearchMode()
                } else {
                    onBackPressedDispatcher.onBackPressed()
                }
            }
            "CANCEL" -> {
                if (isSearchModeActive) exitSearchMode() else if (currentNavMode != NavMode.ALL_MESSAGES) {
                    currentNavMode = NavMode.ALL_MESSAGES
                    loadMessages()
                } else {
                    onBackPressedDispatcher.onBackPressed()
                }
            }
            "EXIT_APP" -> {
                finishAndRemoveTask()
                mainHandler.postDelayed({ System.exit(0) }, 200)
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
                mainHandler.removeCallbacksAndMessages(null)
                ttsManager.speak("quitting messages app")
                mainHandler.postDelayed({ finishAffinity() }, 1000)
                return true
            }
        }

        Log.d("MainActivity", "dispatchKeyEvent: action=${event.action}, keyCode=$keyCode")
        
        // STAR key logic for multiple hardware variations
        val isStarKey = keyCode == KeyEvent.KEYCODE_STAR || 
                        keyCode == KeyEvent.KEYCODE_NUMPAD_MULTIPLY || 
                        keyCode == 17 || 155 == keyCode ||
                        (keyCode == KeyEvent.KEYCODE_8 && event.isShiftPressed)

        if (event.action == KeyEvent.ACTION_DOWN && isStarKey) {
            if (currentNavMode == NavMode.ALL_MESSAGES || currentNavMode == NavMode.UNREAD_MESSAGES) {
                val threads = if (isSearchModeActive) filteredThreads else messageThreads
                if (selectedPosition in threads.indices) {
                    val thread = threads[selectedPosition]
                    currentNavMode = NavMode.PENDING_DELETE
                    ttsManager.speak("delete conversation with ${thread.senderName}? press enter to confirm, backspace to go back")
                }
            }
            return true
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            // DOT key: Disabled
            if (keyCode == KeyEvent.KEYCODE_PERIOD || keyCode == KeyEvent.KEYCODE_NUMPAD_DOT) {
                return true
            }

            // SLASH key: Numeric Mode for Search OR Mode cycling
            if (keyCode == KeyEvent.KEYCODE_SLASH || keyCode == KeyEvent.KEYCODE_NUMPAD_DIVIDE) {
                if (isSearchModeActive) {
                    searchT9Handler.onKeyDown(keyCode, event)
                } else {
                    cycleNavMode()
                }
                return true
            }

            // --- Search Mode Handling ---
            if (isSearchModeActive) {
                val etSearch: EditText = findViewById(R.id.etUniversalSearch)
                
                when (keyCode) {
                    KeyEvent.KEYCODE_DEL -> {
                        ttsManager.stop()
                        if (etSearch.text.isEmpty()) {
                            exitSearchMode()
                            return true
                        }
                    }
                    KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> {
                        if (filteredThreads.isEmpty()) return true
                        if (!hasSpokenFirstMessage) {
                            val thread = filteredThreads[selectedPosition]
                            speakMessageDetails(thread)
                            hasSpokenFirstMessage = true
                        } else {
                            navigateList(1)
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> {
                        navigateList(-1)
                        return true
                    }
                    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        if (enterPressCount == 1) {
                            val text = etSearch.text.toString()
                            mainHandler.postDelayed({
                                if (enterPressCount == 1 && text.isNotEmpty()) {
                                    ttsManager.speak(text)
                                }
                            }, 500)
                        } else if (enterPressCount == 2) {
                            mainHandler.postDelayed({
                                if (enterPressCount == 2) {
                                    mainHandler.removeCallbacksAndMessages(null)
                                    openSelectedChat()
                                }
                            }, 500)
                        }
                        return true
                    }
                }

                if (searchT9Handler.isT9Key(keyCode) || keyCode == KeyEvent.KEYCODE_DEL) {
                    if (!etSearch.isFocused) etSearch.requestFocus()
                    lastHandledDownCode = keyCode
                    searchT9Handler.onKeyDown(keyCode, event)
                    return true
                }
                // Fall through for other keys in search mode (or block them if needed)
            }

            // Handle keys based on currentNavMode
            when (currentNavMode) {
                NavMode.PENDING_DELETE -> {
                    if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                        if (enterPressCount == 1) {
                            mainHandler.postDelayed({
                                if (enterPressCount == 1) {
                                    deleteSelectedConversation()
                                }
                            }, 500)
                            return true
                        }
                    } else if (keyCode == KeyEvent.KEYCODE_DEL) {
                        if (isSearchModeActive) {
                            isSearchModeActive = false
                            findViewById<EditText>(R.id.etUniversalSearch).apply {
                                setText("")
                                visibility = View.GONE
                            }
                        }
                        currentNavMode = NavMode.ALL_MESSAGES
                        ttsManager.speak("showing all messages")
                        limitThreads = 10
                        loadMessages()
                        return true
                    }
                    return true // Block other keys
                }
                NavMode.PENDING_UNREAD -> {
                    if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                        if (enterPressCount == 1) {
                            currentNavMode = NavMode.UNREAD_MESSAGES
                            ttsManager.speak("showing all unread messages")
                            limitThreads = 10
                            loadMessages()
                            return true
                        }
                    } else if (keyCode == KeyEvent.KEYCODE_DEL) {
                        currentNavMode = NavMode.ALL_MESSAGES
                        ttsManager.speak("showing all messages")
                        limitThreads = 10
                        loadMessages()
                        return true
                    }
                    return true // Block other keys
                }
                NavMode.UNREAD_MESSAGES -> {
                    when (keyCode) {
                        KeyEvent.KEYCODE_DEL -> {
                            ttsManager.stop()
                            currentNavMode = NavMode.ALL_MESSAGES
                            ttsManager.speak("showing all messages")
                            limitThreads = 10
                            loadMessages()
                            return true
                        }
                        KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> {
                            if (messageThreads.isEmpty()) return true
                            if (!hasSpokenFirstMessage) {
                                val thread = messageThreads[selectedPosition]
                                speakMessageDetails(thread)
                                hasSpokenFirstMessage = true
                            } else {
                                navigateList(1)
                            }
                            return true
                        }
                        KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> {
                            navigateList(-1)
                            return true
                        }
                        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (enterPressCount == 2) {
                                mainHandler.postDelayed({
                                    if (enterPressCount == 2) {
                                        mainHandler.removeCallbacksAndMessages(null)
                                        openSelectedChat()
                                    }
                                }, 500)
                            }
                            return true
                        }
                    }
                    return true // Block other keys
                }
                NavMode.PENDING_NEW_MESSAGE -> {
                    if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                        if (enterPressCount == 1) {
                            currentNavMode = NavMode.ALL_MESSAGES
                            val intent = Intent(this, NewMessageActivity::class.java)
                            startActivity(intent)
                            ttsManager.speak("compose new message, write contact name")
                            return true
                        }
                    } else if (keyCode == KeyEvent.KEYCODE_DEL) {
                        currentNavMode = NavMode.ALL_MESSAGES
                        ttsManager.speak("showing all messages")
                        limitThreads = 10
                        loadMessages()
                        return true
                    }
                    return true // Block other keys
                }
                NavMode.PENDING_SEARCH -> {
                    if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                        if (enterPressCount == 1) {
                            enterSearchMode()
                            return true
                        }
                    } else if (keyCode == KeyEvent.KEYCODE_DEL) {
                        currentNavMode = NavMode.ALL_MESSAGES
                        ttsManager.speak("showing all messages")
                        limitThreads = 10
                        loadMessages()
                        return true
                    }
                    return true // Block other keys
                }
                NavMode.ALL_MESSAGES -> {
                    // Standard Message List Interaction
                    when (keyCode) {
                        KeyEvent.KEYCODE_DEL -> {
                            ttsManager.stop()
                            return true
                        }
                        KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> {
                            if (messageThreads.isEmpty()) return true
                            if (!hasSpokenFirstMessage) {
                                val thread = messageThreads[selectedPosition]
                                speakMessageDetails(thread)
                                hasSpokenFirstMessage = true
                            } else {
                                navigateList(1)
                            }
                            return true
                        }
                        KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> {
                            navigateList(-1)
                            return true
                        }
                        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                            if (enterPressCount == 2) {
                                mainHandler.postDelayed({
                                    if (enterPressCount == 2) {
                                        mainHandler.removeCallbacksAndMessages(null)
                                        openSelectedChat()
                                    }
                                }, 500)
                            }
                            return true
                        }
                    }
                }
            }
        } else if (event.action == KeyEvent.ACTION_UP) {
            if (isSearchModeActive && (searchT9Handler.isT9Key(keyCode) || keyCode == KeyEvent.KEYCODE_DEL)) {
                lastHandledDownCode = -1
                return true
            }
            if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || 
                keyCode == KeyEvent.KEYCODE_PLUS || keyCode == KeyEvent.KEYCODE_MINUS || 
                keyCode == KeyEvent.KEYCODE_EQUALS || keyCode == KeyEvent.KEYCODE_PERIOD ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_DOT || keyCode == KeyEvent.KEYCODE_STAR ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_MULTIPLY || keyCode == KeyEvent.KEYCODE_SLASH ||
                keyCode == KeyEvent.KEYCODE_NUMPAD_DIVIDE) {
                return true
            }
        }
        
        return super.dispatchKeyEvent(event)
    }

    private fun cycleNavMode() {
        currentNavMode = when (currentNavMode) {
            NavMode.ALL_MESSAGES -> {
                ttsManager.speak("press enter to list unread messages")
                NavMode.PENDING_UNREAD
            }
            NavMode.UNREAD_MESSAGES -> {
                ttsManager.speak("press enter to search messages")
                NavMode.PENDING_SEARCH
            }
            NavMode.PENDING_UNREAD -> {
                ttsManager.speak("press enter to search messages")
                NavMode.PENDING_SEARCH
            }
            NavMode.PENDING_SEARCH -> {
                ttsManager.speak("press enter to compose new message")
                NavMode.PENDING_NEW_MESSAGE
            }
            NavMode.PENDING_NEW_MESSAGE, NavMode.PENDING_DELETE -> {
                ttsManager.speak("showing all messages")
                if (currentNavMode != NavMode.ALL_MESSAGES) {
                    loadMessages() // reload full list if we were filtered
                }
                NavMode.ALL_MESSAGES
            }
        }
        broadcastNavState()
    }

    private fun enterSearchMode() {
        isSearchModeActive = true
        reportContext("search for message")
        broadcastNavState()
        searchT9Handler.isSilentMode = true
        val etSearch: EditText = findViewById(R.id.etUniversalSearch)
        etSearch.visibility = View.VISIBLE
        etSearch.requestFocus()
        filteredThreads = messageThreads
        selectedPosition = 0
        hasSpokenFirstMessage = false
        (findViewById<RecyclerView>(R.id.rvMessages).adapter as? MessageAdapter)?.setSelectedPosition(0)
        ttsManager.speak("search mode active, type to filter messages")
    }

    private fun exitSearchMode() {
        isSearchModeActive = false
        reportContext("ready")
        broadcastNavState()
        searchT9Handler.isSilentMode = false
        val etSearch: EditText = findViewById(R.id.etUniversalSearch)
        etSearch.setText("")
        etSearch.visibility = View.GONE
        findViewById<View>(R.id.main).requestFocus()
        filteredThreads = emptyList()
        selectedPosition = 0
        hasSpokenFirstMessage = false
        (findViewById<RecyclerView>(R.id.rvMessages).adapter as? MessageAdapter)?.updateThreads(messageThreads)
        (findViewById<RecyclerView>(R.id.rvMessages).adapter as? MessageAdapter)?.setSelectedPosition(0)
        
        val exitText = if (currentNavMode == NavMode.UNREAD_MESSAGES) {
            "closed search, showing unread messages"
        } else {
            "closed search, showing all messages"
        }
        ttsManager.speak(exitText)
    }

    private fun filterThreads(query: String) {
        if (query.isBlank()) {
            filteredThreads = messageThreads
        } else {
            val q = query.lowercase()
            filteredThreads = messageThreads.filter { 
                it.senderName.lowercase().contains(q) || it.messagePreview.lowercase().contains(q)
            }
        }
        
        selectedPosition = 0
        hasSpokenFirstMessage = false
        val rvMessages: RecyclerView = findViewById(R.id.rvMessages)
        val adapter = rvMessages.adapter as? MessageAdapter
        adapter?.updateThreads(filteredThreads)
        adapter?.setSelectedPosition(0)
        rvMessages.scrollToPosition(0)
        
        if (isSearchModeActive && query.isNotEmpty()) {
            val lastChar = query.last()
            val textToSpeak = if (lastChar == ' ') "space" else lastChar.toString()
            ttsManager.speak("$textToSpeak, ${filteredThreads.size} results found")
        }

        // Broadcast results for Accessibility Service
        if (intent.action == "com.example.newmessage.VOICE_COMMAND") {
            val summary = filteredThreads.take(5).joinToString(";") { it.senderName }
            val resultIntent = Intent("com.example.newmessage.SEARCH_RESULTS").apply {
                putExtra("COUNT", filteredThreads.size)
                putExtra("SUMMARY", summary)
            }
            sendBroadcast(resultIntent)
        }
    }

    private fun speakMessageDetails(thread: MessageThread) {
        val firstLine = thread.messagePreview.split("\n").firstOrNull() ?: ""
        val time = DateFormat.format("h:mm a", thread.date).toString()
        val date = DateFormat.format("MMMM d", thread.date).toString()
        
        ttsManager.speakSegments(listOf(
            thread.senderName to true,
            time to true,
            date to true,
            firstLine to false
        ))
    }

    private fun navigateList(direction: Int) {
        val threads = if (isSearchModeActive) filteredThreads else messageThreads
        if (threads.isEmpty()) return

        // Check for end of list
        if (direction == 1 && selectedPosition == threads.size - 1) {
            ttsManager.speak("you are on last message")
            return
        }

        val oldPosition = selectedPosition
        val newPos = selectedPosition + direction
        
        if (!isSearchModeActive && direction == 1 && newPos >= messageThreads.size && !isLoadingMore) {
            limitThreads++
            loadMessages()
        }

        selectedPosition = newPos
        if (selectedPosition < 0) selectedPosition = 0
        if (selectedPosition >= threads.size) selectedPosition = threads.size - 1

        if (oldPosition != selectedPosition) {
            val rvMessages: RecyclerView = findViewById(R.id.rvMessages)
            (rvMessages.adapter as? MessageAdapter)?.setSelectedPosition(selectedPosition)
            rvMessages.scrollToPosition(selectedPosition)
            
            val thread = threads[selectedPosition]
            speakMessageDetails(thread)
            hasSpokenFirstMessage = true
        }
    }

    private fun openSelectedChat() {
        val threads = if (isSearchModeActive) filteredThreads else messageThreads
        if (selectedPosition in threads.indices) {
            val thread = threads[selectedPosition]
            if (!TTSManager.isVoiceSessionActive) {
                ttsManager.speak("opened chat with ${thread.senderName}")
            }
            val intent = Intent(this, ChatActivity::class.java)
            intent.putExtra("thread_id", thread.threadId)
            intent.putExtra("display_name", thread.senderName)
            intent.putExtra("address", thread.address)
            startActivity(intent)
        }
    }

    private fun deleteSelectedConversation() {
        val threads = if (isSearchModeActive) filteredThreads else messageThreads
        if (selectedPosition in threads.indices) {
            val thread = threads[selectedPosition]
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val uri = Uri.parse("content://sms/conversations/${thread.threadId}")
                    val deletedRows = contentResolver.delete(uri, null, null)
                    withContext(Dispatchers.Main) {
                        if (deletedRows > 0) {
                            ttsManager.speak("conversation deleted")
                        } else {
                            ttsManager.speak("could not delete conversation")
                        }
                        if (isSearchModeActive) {
                            isSearchModeActive = false
                            findViewById<EditText>(R.id.etUniversalSearch).apply {
                                setText("")
                                visibility = View.GONE
                            }
                        }
                        currentNavMode = NavMode.ALL_MESSAGES
                        limitThreads = 10
                        loadMessages()
                    }
                } catch (e: Exception) {
                    Log.e("MainActivity", "Error deleting conversation", e)
                    withContext(Dispatchers.Main) {
                        ttsManager.speak("error deleting conversation")
                        currentNavMode = NavMode.ALL_MESSAGES
                        loadMessages()
                    }
                }
            }
        } else {
            currentNavMode = NavMode.ALL_MESSAGES
        }
    }

    private fun checkDefaultSmsApp() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = getSystemService(RoleManager::class.java)
            if (!roleManager.isRoleHeld(RoleManager.ROLE_SMS)) {
                val intent = roleManager.createRequestRoleIntent(RoleManager.ROLE_SMS)
                roleManagerLauncher.launch(intent)
            } else {
                checkPermissionsAndLoad()
            }
        } else {
            if (Telephony.Sms.getDefaultSmsPackage(this) != packageName) {
                val intent = Intent(Telephony.Sms.Intents.ACTION_CHANGE_DEFAULT)
                intent.putExtra(Telephony.Sms.Intents.EXTRA_PACKAGE_NAME, packageName)
                roleManagerLauncher.launch(intent)
            } else {
                checkPermissionsAndLoad()
            }
        }
    }

    private fun checkPermissionsAndLoad() {
        val permissions = mutableListOf(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        
        val permissionsArray = permissions.toTypedArray()
        if (permissionsArray.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            loadMessages()
        } else {
            requestPermissionLauncher.launch(permissionsArray)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        ttsManager.shutdown()
        searchT9Handler.cleanup()
    }

    private fun getContactName(phoneNumber: String): String {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phoneNumber))
        val projection = arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME)
        contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(0)
            }
        }
        return phoneNumber
    }

    private fun getUnreadCount(): Int {
        var count = 0
        try {
            val uri = Uri.parse("content://sms/inbox")
            val selection = "read = 0"
            contentResolver.query(uri, arrayOf("count(*)"), selection, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    count = cursor.getInt(0)
                }
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Error getting unread count", e)
        }
        return count
    }

    private fun loadMessages() {
        Log.d("MainActivity", "loadMessages started (limit=$limitThreads, mode=$currentNavMode)")
        isLoadingMore = true
        lifecycleScope.launch(Dispatchers.IO) {
            hasSpokenFirstMessage = false
            
            val threadsMap = mutableMapOf<Long, MessageThread>()
            val uri = Uri.parse("content://sms/")
            val projection = arrayOf("thread_id", "address", "body", "date", "read")
            
            val selection = if (currentNavMode == NavMode.UNREAD_MESSAGES) "read = 0" else null
            
            contentResolver.query(uri, projection, selection, null, "date DESC")?.use { cursor ->
                val threadIdIndex = cursor.getColumnIndex("thread_id")
                val addressIndex = cursor.getColumnIndex("address")
                val bodyIndex = cursor.getColumnIndex("body")
                val dateIndex = cursor.getColumnIndex("date")

                while (cursor.moveToNext()) {
                    val threadId = cursor.getLong(threadIdIndex)
                    if (threadsMap.containsKey(threadId)) continue
                    val address = cursor.getString(addressIndex) ?: ""
                    val body = cursor.getString(bodyIndex) ?: ""
                    val date = cursor.getLong(dateIndex)
                    if (address.isNotEmpty()) {
                        val senderName = getContactName(address)
                        val timestamp = DateFormat.format("MMM d, HH:mm", date).toString()
                        threadsMap[threadId] = MessageThread(threadId, senderName, address, body, timestamp, date)
                    }
                    if (threadsMap.size >= limitThreads) break
                }
            }

            val newThreads = threadsMap.values.toList()
            withContext(Dispatchers.Main) {
                isLoadingMore = false
                val rvMessages: RecyclerView = findViewById(R.id.rvMessages)
                val adapter = rvMessages.adapter as? MessageAdapter
                
                if (adapter == null || messageThreads.isEmpty() || newThreads.size <= messageThreads.size) {
                    messageThreads = newThreads
                    // Ensure selectedPosition is valid for the new list
                    if (selectedPosition >= messageThreads.size) selectedPosition = 0

                    rvMessages.adapter = MessageAdapter(messageThreads, selectedPosition, { thread ->
                        selectedPosition = messageThreads.indexOf(thread)
                        openSelectedChat()
                    }, { thread ->
                        selectedPosition = messageThreads.indexOf(thread)
                        currentNavMode = NavMode.PENDING_DELETE
                        ttsManager.speak("delete conversation with ${thread.senderName}? press enter to confirm, backspace to go back")
                    })
                } else {
                    messageThreads = newThreads
                    adapter.updateThreads(messageThreads)
                }
                findViewById<View>(R.id.main).requestFocus()
            }
        }
    }
}
