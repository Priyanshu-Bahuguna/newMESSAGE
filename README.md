# newMESSAGE 

**newMESSAGE** is an accessible, default-capable Android SMS messaging application designed specifically for users with visual impairments, low vision, or physical keypad interaction requirements. 

Built natively in Kotlin, **newMESSAGE** pairs a T9 multi-tap text entry system with an interactive Text-to-Speech (TTS) audio engine, intuitive physical key shortcuts, and seamless interoperability with external accessibility services or companion voice assistants.

---

## ✨ Features

- ⌨️ **T9 Multi-Tap Text Entry (`T9InputHandler`)**
  - Full support for hardware keypad and numeric numpad keys (`0`–`9`, `*`, `/`).
  - Multi-tap character selection with real-time TTS audio feedback for typed characters, backspacing, and spaces.
  - Dedicated numeric entry mode toggle using the `/` key.

- 🔊 **Text-to-Speech (TTS) Engine (`TTSManager`)**
  - Integrated audio readout for message previews, sender details, timestamps, contact search counts, and unread notifications.
  - Digit-by-digit pronunciation option (`formatText`) to ensure phone numbers and codes are spoken clearly.
  - Smart speech queueing and interruption handling when navigating lists or deleting content.

- ➕ **Physical Keypad & Numpad Navigation**
  - Fully navigable using hardware keyboard, feature phone keypads, or external Bluetooth controllers without requiring touch screen interaction.
  - `+` / `-` navigation for scrolling and listening to message threads, chat messages, or contact search suggestions.
  - Multi-function key actions (`Enter`, `Del`, `/`, `*`).
  - Built-in detection for `NumLock` status to alert users when numeric keys are inactive.

- 📩 **Default SMS Client Compliance (`ROLE_SMS`)**
  - Implements Android `RoleManager` (Android 10+) and standard Telephony intent filters.
  - High-priority SMS broadcast receiver (`SmsReceiver` with priority 999) for immediate message delivery & ContentProvider persistence.
  - Support for `MmsReceiver` and `HeadlessSmsSendService`.
  - System notification handling with direct deep-linking into conversation threads.

- 🔍 **Real-Time Search & Contact Matching**
  - Universal message search in `MainActivity` using T9 multi-tap filtering.
  - Intelligent contact search in `NewMessageActivity` supporting single/dual prefix searching, normalized phone number lookup, and contact deduplication.

- 🗣️ **Inter-Process Voice Session & Accessibility IPC**
  - Inter-app communication protocols (`com.example.VOICE_COMMAND`, `com.example.SESSION_CONTROL`, `com.example.READ_TEXT`, `com.example.UPDATE_UI_CONTEXT`).
  - Seamless redirection of local TTS to external accessibility engines (e.g., companion accessibility services like `interACTIVE`).

---

## ⌨️ Physical Key Controls & Shortcuts

| Key / Control | Screen / Context | Action |
| :--- | :--- | :--- |
| **`+` / `=` / Numpad `+`** | Home / Search / Chat / Contact Search | Navigate to next message/contact + speak details |
| **`-` / Numpad `-`** | Home / Search / Chat / Contact Search | Navigate to previous message/contact + speak details |
| **`Enter` (Single Press)** | Various | Confirm input / hear selected item details |
| **`Enter` (Double Press)** | Home / Search / Contact Search | Open selected chat conversation |
| **`Enter` (Triple Press)** | **Global (Any Screen)** | **Quit application** (plays exit TTS: *"quitting messages app"*) |
| **`/` / Numpad `/`** | Home Screen | Cycle view mode: `All Messages` ➔ `Pending Unread` ➔ `Pending Search` ➔ `Pending Compose` |
| **`/` / Numpad `/`** | Text Fields | Toggle numeric input mode |
| **`*` / Numpad `*`** | Home Screen | Initiate conversation delete mode (*"delete conversation with [Name]?"*) |
| **`*` / Numpad `*`** | Chat Screen | Cycle message actions (*Delete* / *Forward*) |
| **`Backspace` / `Del`** | Any Screen | Stop active TTS speech output / Go back / Delete character |
| **Numpad Keys (`0`–`9`)** | Text Fields | T9 multi-tap input for letters and numbers |

---

## 🏗️ Architecture & Component Overview

```
com.example.newmessage/
├── MainActivity.kt           # Main thread view, navigation modes, search overlay, unread filter
├── ChatActivity.kt           # Messaging thread view, real-time message sending/reading, delete/forward
├── NewMessageActivity.kt     # Contact search, recipient selection, forwarding workflow
├── ComposeSmsActivity.kt     # SMS/MMS system intent handler (android.intent.action.SENDTO)
├── T9InputHandler.kt         # T9 multi-tap keypad engine & character mapping logic
├── TTSManager.kt             # Text-To-Speech wrapper & IPC audio redirection controller
├── SmsReceiver.kt            # High-priority broadcast receiver for incoming SMS
├── MmsReceiver.kt            # MMS push notification receiver
├── HeadlessSmsSendService.kt # System service for quick reply / background messaging
├── NotificationHelper.kt     # Notification channels & system tray notifications
└── SmsEventBus.kt            # Coroutine Flow-based event bus for real-time UI synchronization
```

---

## 🚀 Getting Started

### Prerequisites
- **Android Studio**: Android Studio Jellyfish (2023.3.1) or newer.
- **JDK**: Java 11 or higher.
- **Android SDK**:
  - `minSdkVersion`: 26 (Android 8.0 Oreo)
  - `targetSdkVersion`: 37
  - `compileSdkVersion`: 37

### Building from Source

1. **Clone the repository:**
   ```bash
   git clone https://github.com/Priyanshu-Bahuguna/newMESSAGE.git
   cd newMESSAGE
   ```

2. **Build the Debug APK:**
   Using Gradle wrapper:
   - On Windows:
     ```cmd
     gradlew.bat assembleDebug
     ```
   - On Linux/macOS:
     ```bash
     ./gradlew assembleDebug
     ```

3. **Install on Device or Emulator:**
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

### Setting as Default SMS App

For full SMS functionality (including sending, receiving, saving messages, and deleting threads), `newMESSAGE` must be set as the default SMS app on your device:
1. Upon first launching the app, accept the system prompt requesting to set `newMESSAGE` as your default SMS handler.
2. Grant required permissions when requested (`READ_SMS`, `SEND_SMS`, `RECEIVE_SMS`, `READ_CONTACTS`, `POST_NOTIFICATIONS`).

---

## 🔌 External Voice Assistant & Accessibility IPC Protocols

`newMESSAGE` exposes broadcast interfaces to integrate seamlessly with custom voice assistants or screen reader accessibility services (such as the `interACTIVE` companion service):

- **Voice Command Broadcast (`com.example.VOICE_COMMAND`)**:
  - Accepts extras: `ACTION` (`"NEXT"`, `"PREVIOUS"`, `"OPEN"`, `"UNREAD"`, `"SEARCH"`, `"DELETE"`, `"COMPOSE"`, `"CONFIRM"`, `"CANCEL"`, `"GO_BACK"`, `"EXIT_APP"`), `DATA`.
- **Session Control Broadcast (`com.example.SESSION_CONTROL`)**:
  - Accepts extra: `ACTION` (`"START"`, `"STOP"`). Silences internal TTS speech in favor of external system voice synthesis.
- **UI Context Broadcast (`com.example.UPDATE_UI_CONTEXT`)**:
  - Emitted by `newMESSAGE` activities on resume or state changes to inform external services of current screen state (`SCREEN`, `ACTION_DESC`, `PACKAGE`).

---
