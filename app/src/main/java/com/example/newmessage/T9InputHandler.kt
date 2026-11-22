package com.example.newmessage

import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.util.Log
import android.view.KeyEvent
import android.widget.EditText

class T9InputHandler(
    private val editText: EditText,
    private val ttsManager: TTSManager
) {

    private val handler = Handler(Looper.getMainLooper())
    private var lastKeyCode: Int = -1
    private var charIndex: Int = 0
    private var isCycling = false
    private var isNumericMode = false
    var isSilentMode = false

    companion object {
        fun isNumLockOffKey(keyCode: Int): Boolean {
            return when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP,      // Numpad 8
                KeyEvent.KEYCODE_DPAD_DOWN,    // Numpad 2
                KeyEvent.KEYCODE_DPAD_LEFT,    // Numpad 4
                KeyEvent.KEYCODE_DPAD_RIGHT,   // Numpad 6
                KeyEvent.KEYCODE_MOVE_HOME,    // Numpad 7
                KeyEvent.KEYCODE_MOVE_END,     // Numpad 1
                KeyEvent.KEYCODE_PAGE_UP,      // Numpad 9
                KeyEvent.KEYCODE_PAGE_DOWN,    // Numpad 3
                KeyEvent.KEYCODE_INSERT,       // Numpad 0
                KeyEvent.KEYCODE_FORWARD_DEL -> true // Numpad .
                else -> false
            }
        }
    }

    init {
        // No longer using InputFilter here as it can block programmatic text insertion 
        // on some hardware. We handle digit blocking by consuming the key events.
    }

    private val keyMap = mapOf(
        KeyEvent.KEYCODE_8 to charArrayOf('a', 'b', 'c'),
        KeyEvent.KEYCODE_NUMPAD_8 to charArrayOf('a', 'b', 'c'),
        KeyEvent.KEYCODE_9 to charArrayOf('d', 'e', 'f'),
        KeyEvent.KEYCODE_NUMPAD_9 to charArrayOf('d', 'e', 'f'),
        KeyEvent.KEYCODE_4 to charArrayOf('g', 'h', 'i'),
        KeyEvent.KEYCODE_NUMPAD_4 to charArrayOf('g', 'h', 'i'),
        KeyEvent.KEYCODE_5 to charArrayOf('j', 'k', 'l'),
        KeyEvent.KEYCODE_NUMPAD_5 to charArrayOf('j', 'k', 'l'),
        KeyEvent.KEYCODE_6 to charArrayOf('m', 'n', 'o'),
        KeyEvent.KEYCODE_NUMPAD_6 to charArrayOf('m', 'n', 'o'),
        KeyEvent.KEYCODE_1 to charArrayOf('p', 'q', 'r', 's'),
        KeyEvent.KEYCODE_NUMPAD_1 to charArrayOf('p', 'q', 'r', 's'),
        KeyEvent.KEYCODE_2 to charArrayOf('t', 'u', 'v'),
        KeyEvent.KEYCODE_NUMPAD_2 to charArrayOf('t', 'u', 'v'),
        KeyEvent.KEYCODE_3 to charArrayOf('w', 'x', 'y', 'z'),
        KeyEvent.KEYCODE_NUMPAD_3 to charArrayOf('w', 'x', 'y', 'z'),
        KeyEvent.KEYCODE_0 to charArrayOf(' '),
        KeyEvent.KEYCODE_NUMPAD_0 to charArrayOf(' ')
    )

    private val commitRunnable = Runnable {
        // Speak the final character before resetting
        val editable = editText.text
        val start = editText.selectionStart
        if (isCycling && start > 0) {
            val committedChar = editable[start - 1]
            if (!isSilentMode) {
                val textToSpeak = if (committedChar == ' ') "space" else committedChar.toString()
                ttsManager.speak(textToSpeak)
            }
        }

        isCycling = false
        lastKeyCode = -1
        charIndex = 0
    }

    fun cleanup() {
        handler.removeCallbacks(commitRunnable)
    }

    fun isT9Key(keyCode: Int): Boolean {
        return keyMap.containsKey(keyCode) || 
               keyCode == KeyEvent.KEYCODE_7 || 
               keyCode == KeyEvent.KEYCODE_NUMPAD_7 ||
               keyCode == KeyEvent.KEYCODE_STAR || 
               keyCode == KeyEvent.KEYCODE_NUMPAD_MULTIPLY ||
               keyCode == KeyEvent.KEYCODE_SLASH ||
               keyCode == KeyEvent.KEYCODE_NUMPAD_DIVIDE
    }

    fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        Log.d("T9InputHandler", "onKeyDown: keyCode=$keyCode")
        
        // Handle Numeric Mode Toggle
        if (keyCode == KeyEvent.KEYCODE_SLASH || keyCode == KeyEvent.KEYCODE_NUMPAD_DIVIDE) {
            isNumericMode = !isNumericMode
            if (isNumericMode) {
                ttsManager.speak("can enter numbers now")
            } else {
                ttsManager.speak("can enter characters now")
            }
            return true
        }

        // Guard against navigation keys that should never be typed
        if (keyCode == KeyEvent.KEYCODE_PLUS || keyCode == KeyEvent.KEYCODE_MINUS || 
            keyCode == KeyEvent.KEYCODE_EQUALS || keyCode == KeyEvent.KEYCODE_NUMPAD_ADD || 
            keyCode == KeyEvent.KEYCODE_NUMPAD_SUBTRACT) {
            return false
        }

        // We handle focus check in dispatchKeyEvent of Activities now, 
        // but keeping a safety check here.
        if (!editText.isFocused) {
            Log.d("T9InputHandler", "Requesting focus for EditText")
            editText.requestFocus()
        }

        // Handle backspace
        if (keyCode == KeyEvent.KEYCODE_DEL) {
            val editable = editText.text
            val start = editText.selectionStart
            Log.d("T9InputHandler", "Backspace: start=$start")
            if (start > 0) {
                val charToRemove = editable[start - 1]
                val ttsText = if (charToRemove == ' ') "space" else charToRemove.toString()
                ttsManager.speak("removed $ttsText")
                editable.delete(start - 1, start)
                return true
            }
            return false
        }

        // Ensure '*' does not trigger '8'
        if (keyCode == KeyEvent.KEYCODE_STAR || keyCode == KeyEvent.KEYCODE_NUMPAD_MULTIPLY) {
            return true // Explicitly consume and do nothing
        }

        handler.removeCallbacks(commitRunnable)

        val editable = editText.text
        var start = editText.selectionStart
        if (start < 0) start = 0
        
        if (isNumericMode) {
            val digit = getBaseKeyCode(keyCode)
            if (digit != -1) {
                editable.insert(start, digit.toString())
                ttsManager.speak(digit.toString())
                editText.setSelection(start + 1)
                return true
            }
        }

        val chars = keyMap[keyCode] ?: run {
            Log.d("T9InputHandler", "No chars mapped for keyCode $keyCode")
            return false
        }

        Log.d("T9InputHandler", "Insertion: start=$start, isCycling=$isCycling, lastKeyCode=$lastKeyCode")

        if (isCycling && (keyCode == lastKeyCode || isEquivalentNumpad(keyCode, lastKeyCode))) {
            // Cycle through characters
            charIndex = (charIndex + 1) % chars.size
            if (start > 0) {
                val newChar = chars[charIndex]
                Log.d("T9InputHandler", "Replacing with cycle: $newChar at ${start-1}")
                editable.replace(start - 1, start, newChar.toString())
                editText.setSelection(start) 
            }
        } else {
            // New character
            isCycling = true
            lastKeyCode = keyCode
            charIndex = 0
            val newChar = chars[charIndex]
            Log.d("T9InputHandler", "Inserting new: $newChar at $start")
            editable.insert(start, newChar.toString())
            editText.setSelection(start + 1)
        }

        handler.postDelayed(commitRunnable, 700)
        return true
    }

    private fun isEquivalentNumpad(code1: Int, code2: Int): Boolean {
        if (code1 == code2) return true
        val base1 = getBaseKeyCode(code1)
        val base2 = getBaseKeyCode(code2)
        return base1 != -1 && base1 == base2
    }

    private fun getBaseKeyCode(keyCode: Int): Int {
        return when (keyCode) {
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> 0
            KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> 1
            KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> 2
            KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> 3
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> 4
            KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> 5
            KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> 6
            KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7 -> 7
            KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8 -> 8
            KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9 -> 9
            else -> -1
        }
    }
}
