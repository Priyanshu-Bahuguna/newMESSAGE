# newMESSAGE App Flowcharts

This document outlines the physical key controls and resulting state transitions for each screen of the **newMESSAGE** application.

---

## 1. Home Screen (MainActivity)
*Focus: Managing the message list and switching modes.*

```mermaid
flowchart TD
    Start([<b>START: OPEN APP</b>]) --> Home[<b>MESSAGE LIST</b>]

    %% Navigation
    Home --> KeyPlus[Press <b>+</b> / <b>=</b>]
    KeyPlus --> Next[Focus next message + Speak details]
    
    Home --> KeyMinus[Press <b>-</b>]
    KeyMinus --> Prev[Focus previous message + Speak details]

    %% Modes
    Home --> KeySlash[Press <b>/</b>]
    KeySlash --> Cycle{Cycle Mode}
    Cycle -->|"1st Press"| Unread[State: <b>PENDING UNREAD</b><br>TTS: 'Press enter for unread']
    Cycle -->|"2nd Press"| Search[State: <b>PENDING SEARCH</b><br>TTS: 'Press enter to search']
    Cycle -->|"3rd Press"| Compose[State: <b>PENDING COMPOSE</b><br>TTS: 'Press enter to compose']

    %% Transitions
    Unread -->|Press <b>ENTER</b>| ListUnread[State: <b>UNREAD MESSAGES</b><br>Filter list to unread only]
    Search -->|Press <b>ENTER</b>| OpenSearch[State: <b>SEARCH MODE</b><br>Show Search Bar]
    Compose -->|Press <b>ENTER</b>| NewMsgScreen[<b>GOTO: NEW MESSAGE SCREEN</b>]
    
    Home -->|Press <b>ENTER (2x)</b>| OpenChat[<b>GOTO: CHAT SCREEN</b>]

    %% Global/Special
    Home --> KeyStar[Press <b>*</b>]
    KeyStar --> DelThread[State: <b>PENDING DELETE</b><br>TTS: 'Confirm delete?']
    DelThread -->|Press <b>ENTER</b>| Delete[Conversation Deleted]

    style Start fill:#f9f,stroke:#333,stroke-width:2px
    style Home fill:#bbf,stroke:#333,stroke-width:2px
```

---

## 2. Search Mode (Inside MainActivity)
*Focus: Filtering messages using T9 input.*

```mermaid
flowchart TD
    SearchInit[<b>SEARCH OVERLAY</b>] --> T9[Press <b>NUMPAD KEYS</b>]
    T9 --> Input[T9 Multi-tap cycles characters]
    Input --> Filter[List filters in real-time<br>TTS: 'X results found']

    SearchInit --> Nav[Press <b>+</b> / <b>-</b>]
    Nav --> Res[Navigate filtered results + Speak]

    SearchInit --> KeyEnter[Press <b>ENTER (2x)</b>]
    KeyEnter --> Chat[<b>GOTO: CHAT SCREEN</b>]

    SearchInit --> KeyDel[Press <b>DEL</b>]
    KeyDel --> Exit[State: <b>ALL MESSAGES</b><br>Hide Search Bar]

    style SearchInit fill:#fdb,stroke:#333,stroke-width:2px
```

---

## 3. Chat Screen (ChatActivity)
*Focus: Reading and sending messages in a thread.*

```mermaid
flowchart TD
    ChatInit[<b>CHAT VIEW</b>] --> KeyPlus[Press <b>+</b> / <b>=</b>]
    KeyPlus --> ReadNext[Focus older message + Speak]

    ChatInit --> KeyMinus[Press <b>-</b>]
    KeyMinus --> ReadPrev[Focus newer message + Speak]

    ChatInit --> T9[Press <b>NUMPAD KEYS</b>]
    T9 --> Type[T9 Multi-tap characters into input field]

    ChatInit --> KeyEnter[Press <b>ENTER (2x)</b>]
    KeyEnter --> Send[Message Sent<br>TTS: 'Message sent']

    ChatInit --> KeyStar[Press <b>*</b>]
    KeyStar --> Menu{Action Menu}
    Menu -->|"1st Press"| PDelete[State: <b>DELETING</b><br>TTS: 'Enter to delete']
    Menu -->|"2nd Press"| PFoward[State: <b>FORWARDING</b><br>TTS: 'Enter to forward']

    PDelete -->|Press <b>ENTER</b>| Deleted[Message Deleted]
    PFoward -->|Press <b>ENTER</b>| FwdScreen[<b>GOTO: NEW MESSAGE SCREEN</b><br>Prefills message body]

    ChatInit --> KeyDel[Press <b>DEL</b>]
    KeyDel --> Back[<b>GOTO: HOME SCREEN</b>]

    style ChatInit fill:#bfb,stroke:#333,stroke-width:2px
```

---

## 4. New Message Screen (NewMessageActivity)
*Focus: Searching for contacts to start a chat.*

```mermaid
flowchart TD
    NewMsgInit[<b>CONTACT SEARCH</b>] --> T9[Press <b>NUMPAD KEYS</b>]
    T9 --> Input[T9 Multi-tap contact name]
    Input --> Suggestions[List filters contacts<br>TTS: 'X results found']

    NewMsgInit --> Nav[Press <b>+</b> / <b>-</b>]
    Nav --> Select[Focus contact + Speak name/number]

    NewMsgInit --> KeyEnter[Press <b>ENTER (2x)</b>]
    KeyEnter --> Chat[<b>GOTO: CHAT SCREEN</b>]

    NewMsgInit --> KeyDel[Press <b>DEL</b>]
    KeyDel --> Back[<b>GOTO: HOME SCREEN</b>]

    style NewMsgInit fill:#fdb,stroke:#333,stroke-width:2px
```

---

## 5. Global Shortcut Actions
*Actions available on any screen.*

```mermaid
flowchart TD
    Any[<b>ANY SCREEN</b>] --> TripleEnter[Press <b>ENTER (3x quickly)</b>]
    TripleEnter --> Quit[TTS: 'Quitting app'<br>Action: <b>CLOSE APP</b>]

    Any --> KeyDel[Press <b>DEL</b>]
    KeyDel --> Stop[Action: <b>STOP TTS SPEECH</b>]

    Any --> NumLock[Press <b>NAV KEY</b> while NumLock Off]
    NumLock --> Warning[TTS: 'Turn on NumLock']

    style Any fill:#eee,stroke:#333,stroke-width:2px
```
