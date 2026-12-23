# IMKit SDK Android Integration Guide

> IMKit (`com.topstep.imkit`) is a watch instant-messaging client library independent of WearKit, bridging watches to WhatsApp, Telegram, and MAX cloud services. Device-side communication and speech-to-text go through WearKit `chatAppAbility` (`WKChatAppAbility`), currently implemented on **FitCloud** devices (`WKDeviceType.FIT_CLOUD` / `FcSDK`).

---

<a id="1-about-imkit"></a>

## 1. About IMKit

```
Watch firmware ⇄ WearKit chatAppAbility ⇄ IMKit ChatManager ⇄ WhatsApp / Telegram / MAX cloud
```

Add only the modules you ship:

| Module (`com.topstep.imkit:*`) | Public entry point | Notes |
|---|---|---|
| `whatsapp-client` | `WhatsAppChat` | WhatsApp chat platform |
| `telegram-client` | `TelegramChat`, `TelegramConfig` | Telegram chat platform |
| `max-client` | `MaxChat` | MAX chat platform |
| `offlinestt-zipformer` | `ZipformerSpeechRecognizer` | Optional offline Chinese/English STT (recommended for watch voice-to-text) |
| `offlinestt-whisper` | `WhisperSpeechRecognizer` | Optional offline multilingual STT |

> - Adding a platform module does **not** guarantee every watch supports it. After connecting, check `chatManager.getCapability(WKChatApp.WHATSAPP / TELEGRAM / MAX)` (or `wearKit.chatAppAbility.compat.isSupport(...)`).
> - **Pairing with WearKit or FcSDK**: use `ChatManager.Builder(application, wearKit)` with `WKWearKit`, or `ChatManager.Builder(application, FcSDKChatWatchHold(fcSdk))` when integrating `FcSDK` directly (host provides the FitCloud dependency). Do **not** mix both on the same device.

---

<a id="2-quick-integration"></a>

## 2. Quick integration

> - Supports Kotlin and Java (Java 8+; methods with default parameters are annotated with `@JvmOverloads`).
> - IMKit declares `minSdk` **21**; when paired with WearKit, follow the `minSdk`, Timber, and `RxJavaPlugins` setup in [WearKit guide · chapter 2](wearkit-en.md#2-quick-integration).
> - Initialize `ChatManager` **once in Application scope** and hold it for the app's lifetime; Activities only observe state and `dispose()` UI subscriptions on destroy.

<a id="2-1-maven"></a>

### 2.1 Maven repositories

IMKit shares WearKit’s Maven repository: `https://maven.topstepht.com/repository/maven-public/`.

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
        maven {
            url = uri("https://maven.topstepht.com/repository/maven-public/")
        }
    }
}
```

<a id="2-2-dependencies"></a>

### 2.2 Dependencies

```kotlin
dependencies {
    val imkitVersion = "2.1.0-SNAPSHOT"
    val offlineSttVersion = "2.1.0-SNAPSHOT" // Versioned independently from chat clients

    // Pick one or more chat platforms
    implementation("com.topstep.imkit:whatsapp-client:$imkitVersion")
    implementation("com.topstep.imkit:telegram-client:$imkitVersion")
    implementation("com.topstep.imkit:max-client:$imkitVersion")

    // Optional: offline speech-to-text (recommended for watch voice-to-text)
    implementation("com.topstep.imkit:offlinestt-zipformer:$offlineSttVersion")
    // implementation("com.topstep.imkit:offlinestt-whisper:$offlineSttVersion")
}
```

> For offline local-AAR integration, include the `chat-base` AAR alongside the platform AARs (Maven pulls it transitively).

<a id="2-3-permissions"></a>

### 2.3 Permissions and manifest

- **Network**: declare `android.permission.INTERNET`.
- **Bluetooth**: declare and request runtime Bluetooth permissions per [WearKit guide · 2.7 Permissions](wearkit-en.md#2-7-permission).
- **Notifications (optional)**: `whatsapp-client` bundles its foreground-service manifest entries; request `POST_NOTIFICATIONS` on Android 13+ if you want the ongoing sync notification displayed.
- **Speech-to-text**: watch audio arrives over Bluetooth, so phone microphone `RECORD_AUDIO` permission is **not** required.

<a id="2-4-init"></a>

### 2.4 Application-scoped initialization

Initialize `ChatManager` once in `Application.onCreate()` and register the platforms you need; connection tracking, capability refresh, system language sync, and 2FA dialogs work automatically.

Kotlin example:

```kotlin
import android.app.Application
import com.polidea.rxandroidble3.RxBleClient
import com.topstep.imkit.chat.base.ChatManager
import com.topstep.imkit.max.client.MaxChat
import com.topstep.imkit.offlinestt.zipformer.ZipformerSpeechRecognizer
import com.topstep.imkit.telegram.client.TelegramChat
import com.topstep.imkit.telegram.client.TelegramConfig
import com.topstep.imkit.whatsapp.client.WhatsAppChat
import com.topstep.wearkit.apis.WKWearKit
import timber.log.Timber

class MyApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        Timber.plant(Timber.DebugTree())
        wearKit = initWearKit(this, RxBleClient.create(this))

        val builder = ChatManager.Builder(this, wearKit)
            // For direct FcSDK integration: ChatManager.Builder(this, FcSDKChatWatchHold(fcSdk))
            .speechRecognizer(ZipformerSpeechRecognizer(this))
            // .userId(currentLoggedInUserId())       // Multi-user apps pass current user ID (or null before sign-in); single-user apps can omit
            // .language(null)                        // Follows system locale by default; pass a BCP-47 tag to override
            // .suppressOfficialNotifications(false)  // Defaults to false; see chapter 6
            // .authorizationUi(true)                 // Defaults to true; shared foreground dialog for Telegram / MAX
            // .foregroundActivity(currentActivity)   // Optional: pass only when initializing after an Activity has already resumed (e.g. post-privacy consent)
            .register(WhatsAppChat())
            .register(MaxChat())

        // Register TelegramChat only when host Telegram API credentials are configured
        if (YOUR_TELEGRAM_API_ID > 0 && YOUR_TELEGRAM_API_HASH.isNotBlank()) {
            builder.register(
                TelegramChat(
                    TelegramConfig(
                        apiId = YOUR_TELEGRAM_API_ID,         // Obtain from Telegram for your app
                        apiHash = YOUR_TELEGRAM_API_HASH,     // 32-character hex string
                        applicationVersion = "1.0.0",
                    ),
                ),
            )
        }
        chatManager = builder.build()
    }

    companion object {
        lateinit var wearKit: WKWearKit
            private set
        lateinit var chatManager: ChatManager
            private set
    }
}
```

Java example:

```java
ChatManager chatManager = new ChatManager.Builder(application, wearKit)
        .speechRecognizer(new ZipformerSpeechRecognizer(application))
        .register(new WhatsAppChat())
        .register(new MaxChat())
        .build();

Disposable stateSub = chatManager.observeState(WKChatApp.WHATSAPP, false)
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(this::renderState, this::reportError);
```

<a id="2-5-wiring"></a>

### 2.5 Control triggers and Activity wiring

After initialization, connect the watch normally via `wearKit.connector.connect(...)`; call control methods only for these host events:

| Event | Method | Notes |
|---|---|---|
| **Host sign-in / user switch** | `chatManager.setUserId(userId)` | Isolates per user and preserves the previous user's credentials |
| **Host sign-out** | `chatManager.setUserId(null)` | Stops syncing (call `logout()` first if you also want to wipe chat credentials) |
| **Display chat status** | `chatManager.observeStates()` or `observeState(app)` | Dispose UI subscriptions on destroy; never call `close()` |
| **Pause / resume chat** | `chatManager.setPaused(true / false)` or `setPaused(app, paused)` | Preserves credentials and keeps paused state across restarts |
| **In-app language switch** | `chatManager.setLanguage("zh-Hant-TW")` | Syncs speech recognition and chat languages; pass `null` to follow system |
| **Unbind / factory reset** | Subscribe to `chatManager.unbound(oldAddress)` before tearing down the link | See [chapter 4](#4-lifecycle-unbind) |

Minimal device screen (`DeviceConnectActivity`) example:

```kotlin
class DeviceConnectActivity : AppCompatActivity() {

    private val uiDisposables = CompositeDisposable()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        uiDisposables.add(
            MyApplication.chatManager.observeStates()
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe { states ->
                    val wa = states[WKChatApp.WHATSAPP]
                    val tg = states[WKChatApp.TELEGRAM]
                    val max = states[WKChatApp.MAX]
                    // Render phase / accountName / watchAligned / error per platform
                },
        )

        pauseButton.setOnClickListener { MyApplication.chatManager.setPaused(true) }
        resumeButton.setOnClickListener { MyApplication.chatManager.setPaused(false) }

        connectWatch()
    }

    override fun onDestroy() {
        uiDisposables.dispose()
        super.onDestroy()
    }
}
```

**Sign-in flow**: WhatsApp, Telegram, and MAX all use **watch-initiated QR login**. Once connected, open the chat app on the watch to request login and scan the QR code with the official phone app to align and start messaging.

---

<a id="3-clients"></a>

## 3. Unified manager and platforms

<a id="3-0-common-lifecycle"></a>

### 3.0 Unified manager & state model (`ChatManager` & `ChatState`)

Package: `com.topstep.imkit.chat.base`

- **`ChatManager.Builder` options**:

| Method | Default | Description |
|---|---|---|
| `Builder(application, wearKit)` | — | Initialize with `WKWearKit` |
| `Builder(application, hold)` | — | Initialize with `FcSDKChatWatchHold(fcSdk)` or a custom `ChatWatchHold` |
| `register(platform: ChatPlatform)` | — | Register `WhatsAppChat()`, `TelegramChat(...)`, and/or `MaxChat()` (duplicate registration throws `IllegalArgumentException`) |
| `speechRecognizer(recognizer: WKSpeechRecognizer)` | — | Set the watch speech-to-text recognizer |
| `userId(userId: String?)` | `"default"` | Initial host user identifier; pass `null` before sign-in in multi-user apps |
| `language(languageTag: String?)` | `null` | Initial language override; `null` follows system locale |
| `suppressOfficialNotifications(suppress: Boolean)` | `false` | Enable official notification mirroring suppression; see [chapter 6](#6-notification-gate) |
| `authorizationUi(enabled: Boolean)` | `true` | Enable built-in foreground 2FA / watch-logout confirmation dialogs |
| `foregroundActivity(activity: Activity?)` | `null` | Optional; pass the currently resumed Activity when deferring initialization past `Application.onCreate()` (e.g. after privacy consent or sign-in); held via `WeakReference` only |

- **`ChatManager` public methods** (`Completable` calls run when subscribed; never block the main thread):

| Method | Description |
|---|---|
| `setUserId(userId: String?)` / `getUserId(): String?` | Switch or query the current host user (pass `null` to stop syncing) |
| `setPaused(paused: Boolean)` / `setPaused(app: WKChatApp, paused: Boolean)` | Pause or resume all registered platforms or one platform (preserves credentials and persists) |
| `isPaused(): Boolean` / `isPaused(app: WKChatApp): Boolean` | Query current pause state |
| `setLanguage(languageTag: String?)` | Lock an in-app BCP 47 language tag; pass `null` to follow system locale |
| `unbound(address: String): Completable` | Call before unbind / factory reset; see [chapter 4](#4-lifecycle-unbind) |
| `logout(): Completable` / `logout(app: WKChatApp): Completable` | Sign out all or one platform and clear local credentials (without unbinding the watch) |
| `getState(app: WKChatApp): ChatState` | Read current state for one platform (returns `ChatPhase.STOPPED` if unregistered) |
| `observeState(app: WKChatApp, replay: Boolean = true): Observable<ChatState>` | Observe one platform's state (`replay = false` emits subsequent changes only) |
| `observeStates(): Observable<Map<WKChatApp, ChatState>>` | Observe latest states for all registered platforms together |
| `getCapability(app: WKChatApp): ChatCapability` | Query watch capability: `UNKNOWN`, `SUPPORTED`, or `UNSUPPORTED` |
| `submitPassword(app: WKChatApp, password: String): Completable` | Submit 2FA password when `authorizationUi(false)` is set |
| `cancelLogin(app: WKChatApp): Completable` | Cancel current login round in custom UI mode |
| `confirmWatchLogout(app: WKChatApp, confirm: Boolean): Completable` | Respond to watch-initiated logout confirmation in custom UI mode |
| `closeAsync(): Completable` / `close()` | Permanently release `ChatManager` (preserves credentials; not reusable; typically unneeded for Application singletons) |

- **Unified state model**:
  - `ChatState`: `app`, `phase`, `accountName`, `watchAligned`, `watchLogoutConfirmationRequired`, `error`, `reason`, `updatedAt`.
  - `ChatPhase`: `STOPPED`, `PAUSED`, `UNSUPPORTED`, `UNLINKED`, `WAITING_FOR_SCAN`, `PASSWORD_REQUIRED`, `CHECKING_PASSWORD`, `CONNECTING`, `CONNECTED`, `RECONNECTING`, `ERROR`.
  - `ChatError`: `PASSWORD_REJECTED`, `LOGIN_FAILED`, `CORE_UNAVAILABLE`, `STORE_BUSY`, `CLEANUP_REQUIRED`, `REVOKED`, `STORAGE`, `UNKNOWN`.

---

<a id="3-1-whatsapp"></a>

### 3.1 WhatsApp (`WhatsAppChat`)

Package: `com.topstep.imkit.whatsapp.client`

```kotlin
builder.register(WhatsAppChat())
```

- Entirely watch-initiated QR login with no phone password entry or extra screens.
- Recovers automatically on ordinary Bluetooth reconnects or app restarts without re-scanning.

---

<a id="3-2-telegram"></a>

### 3.2 Telegram (`TelegramChat` & `TelegramConfig`)

Package: `com.topstep.imkit.telegram.client`

Supply host-owned Telegram API credentials via `TelegramConfig(apiId, apiHash, applicationVersion)` (`apiId > 0`, 32-char hex `apiHash`, non-blank `applicationVersion`); do not register without valid credentials:

```kotlin
builder.register(
    TelegramChat(
        TelegramConfig(
            apiId = YOUR_TELEGRAM_API_ID,
            apiHash = YOUR_TELEGRAM_API_HASH,
            applicationVersion = "1.0.0",
        ),
    ),
)
```

- **Built-in dialogs (`authorizationUi(true)`, default)**: automatically displays foreground dialogs for 2FA passwords and watch-initiated logout confirmations with zero Activity boilerplate.
- **Custom UI (`authorizationUi(false)`)**: observe `observeState(WKChatApp.TELEGRAM)` for `phase == ChatPhase.PASSWORD_REQUIRED` (`error == ChatError.PASSWORD_REJECTED` on wrong password) and `watchLogoutConfirmationRequired == true`, then call `submitPassword` / `cancelLogin` / `confirmWatchLogout`.

---

<a id="3-3-max"></a>

### 3.3 MAX (`MaxChat`)

Package: `com.topstep.imkit.max.client`

```kotlin
builder.register(MaxChat())
```

- Aligned with WhatsApp and Telegram: watch-initiated QR login only, no separate phone QR screen required.
- Accounts with 2FA enabled share the built-in foreground password dialog; with `authorizationUi(false)`, observe `phase == ChatPhase.PASSWORD_REQUIRED` and call `submitPassword(WKChatApp.MAX, password)` / `cancelLogin(WKChatApp.MAX)`.
- If the watch is factory-reset or signed out offline, reconnecting resets MAX back to `UNLINKED` so the user can scan again directly from the watch.

---

<a id="4-lifecycle-unbind"></a>

## 4. Device lifecycle and unbinding (required reading)

**WearKit has no reverse dependency on IMKit**: calling `wearKit.connector.clear(...)`, `close()`, or `deviceAbility.reset()` does **not** automatically notify IMKit.

Before tearing down the link for an explicit unbind or factory reset, you **must** subscribe to `chatManager.unbound(oldAddress)` so the watch receives logout while connected and local credentials are cleared.

### 4.1 Scenario matrix

| Scenario | IMKit action | WearKit action | Notes |
|---|---|---|---|
| **Ordinary Bluetooth disconnect / leaving Activity / auto-reconnect** | None | `disconnect()` (or nothing) | Keeps credentials and recovers on reconnect |
| **Pause / resume chat** | `chatManager.setPaused(true / false)` | Link unaffected | Preserves credentials and persists pause state |
| **Explicit device unbind** | 1. Subscribe to `chatManager.unbound(oldAddress)` | 2. Call `wearKit.connector.clear(removeBond)` | Keep reusing `ChatManager`; **do not call `close()`** |
| **Device factory reset** | 1. Subscribe to `chatManager.unbound(oldAddress)` | 2. Call `wearKit.deviceAbility.reset()`, then `close()` | Must call `unbound(oldAddress)` first |
| **Switching watches without unbinding** | None | `connect(newAddress)` | Automatically isolated per watch without affecting the old watch's credentials |
| **Switching / signing out host user** | Keep credentials: `chatManager.setUserId(newUserIdOrNull)`<br>Clear credentials: `chatManager.logout()` then `setUserId(null)` | Business decision | Isolated per `userId`; `logout()` also clears local credentials when disconnected |

### 4.2 Exit & release API comparison

| Method | Effect | Keeps credentials? | Reusable? | When to use |
|---|---|---|---|---|
| `setPaused(true)` | Pause all or one platform | Yes | Yes (`setPaused(false)` to resume) | Temporarily disable watch chat |
| `logout()` / `logout(app)` | Sign out and clear local credentials (notifies watch when aligned) | No | Yes (can scan again) | User sign-out or host account logout |
| `unbound(oldAddress)` | Notify watch logout and wipe authorization for this watch (works offline too) | No | Yes | Explicit unbind or factory reset |
| `close()` / `closeAsync()` | Permanently release `ChatManager` | Yes | No | Process or test teardown; **never call on leaving an Activity or after unbind** |

### 4.3 Reference example: unbind (`clear`) and factory reset (`reset`)

```kotlin
// Scenario A: explicit device unbind
fun unbindDevice(oldAddress: String) {
    val connector = MyApplication.wearKit.connector
    clearLocalSavedDevice(oldAddress)

    MyApplication.chatManager.unbound(oldAddress)
        .observeOn(AndroidSchedulers.mainThread())
        .andThen(Completable.defer { connector.clear(true).timeout(5, TimeUnit.SECONDS) })
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(
            { /* Unbind complete */ },
            { connector.close() },
        )
}

// Scenario B: device factory reset
fun factoryResetDevice(oldAddress: String) {
    val connector = MyApplication.wearKit.connector
    clearLocalSavedDevice(oldAddress)

    MyApplication.chatManager.unbound(oldAddress)
        .observeOn(AndroidSchedulers.mainThread())
        .andThen(MyApplication.wearKit.deviceAbility.reset())
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(
            { connector.close() },
            { /* Handle reset failure */ },
        )
}
```

> - `unbound(oldAddress)` completes within at most **3 seconds** so it never blocks `connector.clear()` / `reset()`; any unfinished cleanup completes automatically in the background or on next launch.
> - Only blank addresses, closed `ChatManager`, or local persistence failures emit an error.

---

<a id="5-stt-audio"></a>

## 5. Speech-to-text and audio processing

Watch-side speech-to-text (STT) and audio preprocessing are shared across WhatsApp, Telegram, and MAX.

<a id="5-1-stt"></a>

### 5.1 Configuring the speech recognizer (`speechRecognizer`)

WearKit defaults to `SystemSpeechRecognizer`, which throws `UnsupportedOperationException` on Android 12 and below or devices without a system recognition service. **Configure an offline or chained recognizer on `ChatManager.Builder` before shipping**:

```kotlin
import com.topstep.imkit.offlinestt.whisper.WhisperSpeechRecognizer
import com.topstep.imkit.offlinestt.zipformer.ZipformerSpeechRecognizer
import com.topstep.wearkit.apis.ability.special.ChainedSpeechRecognizer

// Option 1: offline Chinese/English (compact and fast)
val recognizer = ZipformerSpeechRecognizer(applicationContext)

// Option 2: Zipformer first, falling back to multilingual Whisper
val chainedRecognizer = ChainedSpeechRecognizer(
    recognizers = listOf(
        ZipformerSpeechRecognizer(applicationContext),
        WhisperSpeechRecognizer(applicationContext),
    ),
    eachTimeoutMs = 8_000,
)

ChatManager.Builder(application, wearKit)
    .speechRecognizer(recognizer)
    // .register(...)
    .build()
```

- For custom or cloud ASR, implement `WKSpeechRecognizer` (receives `16 kHz` mono `16-bit` signed PCM `ShortArray` + BCP 47 `languageTag`, returns `Single<String>`) and pass it to `.speechRecognizer(...)`.

<a id="5-2-language-audio"></a>

### 5.2 Recognition language and audio preprocessing

- **Language**: follows system locale by default; call `chatManager.setLanguage("zh-Hant-TW")` to update speech recognition and all registered platforms together, or pass `null` to resume following the system locale.
- **Audio preprocessing (optional)**: install a `WKAudioProcessor` via `wearKit.chatAppAbility.setAudioProcessor(processor)` (e.g., denoise / AGC). Receives full `16 kHz` mono `16-bit` PCM and `WKAudioPurpose` (`VOICE_MESSAGE` or `SPEECH_TO_TEXT`), and must return same-length PCM; errors, timeouts, or length mismatches fall back to raw audio.

---

<a id="6-notification-gate"></a>

## 6. Official notification mirroring suppression (`WKChatAppNotificationGate`)

When companion chat channels are delivering messages to the watch, forwarding Android system notifications (`NotificationListenerService`) can alert the watch twice for the same message. WearKit provides `com.topstep.wearkit.apis.util.WKChatAppNotificationGate` to suppress duplicate official notifications.

### 6.1 Automatic integration and opt-in condition

> **Disabled by default**: enable it on `ChatManager.Builder` only when you can confirm the official app account matches the watch companion session:
>
> ```kotlin
> ChatManager.Builder(application, wearKit)
>     .suppressOfficialNotifications(true)
>     // .register(...)
>     .build()
> ```

When enabled, the following official packages are automatically suppressed while the corresponding platform is `ChatPhase.CONNECTED` and `watchAligned == true`, and released on disconnect, pause, logout, or close:

| Platform (`WKChatApp`) | Suppressed official packages |
|---|---|
| `WKChatApp.WHATSAPP` | `com.whatsapp`, `com.whatsapp.w4b` |
| `WKChatApp.TELEGRAM` | `org.telegram.messenger`, `org.telegram.messenger.web`, `org.thunderdog.challegram` |
| `WKChatApp.MAX` | `ru.oneme.app` |

Built-in notification paths honor this gate automatically:
- `wearKit.notificationAbility.sendAppNotification(packageName, ...)`
- Subclasses of `AbsNotificationListenerService` / `AbsNotificationListenerService2`

### 6.2 Custom `NotificationListenerService` integration

If you run a custom notification forwarder bypassing the paths above, add one check at the top of `onNotificationPosted`:

```kotlin
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.topstep.wearkit.apis.util.WKChatAppNotificationGate

class MyNotificationListenerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val packageName = sbn?.packageName ?: return
        if (WKChatAppNotificationGate.shouldSuppress(packageName)) return
        // ... remaining notification forwarding logic
    }
}
```

### 6.3 Observing suppression state and public API

| Method | Description |
|---|---|
| `shouldSuppress(packageName: String?): Boolean` | Whether notifications for this package should be skipped |
| `isSuppressed(app: WKChatApp): Boolean` | Synchronously check whether a platform is suppressed |
| `observeSuppressedApps(): Observable<Set<WKChatApp>>` | Observe currently suppressed platforms (replays immediately) |
| `setSuppressed(app: WKChatApp, suppressed: Boolean)`<br>`setSuppressed(app: WKChatApp, suppressed: Boolean, owner: String)` | Manually enable or disable suppression |
| `clear()` | Reset all suppression states |

```kotlin
val disposable = WKChatAppNotificationGate.observeSuppressedApps()
    .observeOn(AndroidSchedulers.mainThread())
    .subscribe { suppressedApps ->
        val whatsappManaged = WKChatApp.WHATSAPP in suppressedApps
    }
```

---

<a id="7-verify-faq"></a>

## 7. Verification and FAQ

**Verification checklist**

1. Initialize `ChatManager` in `Application.onCreate()`; after connecting a chat-capable FitCloud watch, `chatManager.getCapability(WKChatApp.*)` returns `ChatCapability.SUPPORTED`.
2. Watch-initiated QR login reaches `ChatPhase.CONNECTED` with `watchAligned == true`; Telegram / MAX 2FA accounts show the foreground password dialog automatically.
3. Bi-directional text, image/sticker, voice messaging, watch playback, and speech-to-text work (especially verify offline/custom STT on Android 12 and below).
4. `setPaused(true / false)` preserves credentials and persists across restarts; ordinary Bluetooth disconnects recover automatically.
5. With `suppressOfficialNotifications(true)`, messages alert only once and mirroring resumes after logout or disconnect.
6. `unbound` → `clear` / `reset` logs the watch out and allows clean rebinding.

**FAQ**

1. **Watch still shows signed in after unbind or factory reset**: `chatManager.unbound(oldAddress)` was not subscribed before `connector.clear()` / `deviceAbility.reset()` (see [4.3](#4-lifecycle-unbind)).
2. **Watch speech-to-text fails on Android 12 and below**: configure an offline or custom recognizer via `ChatManager.Builder.speechRecognizer(...)`.
3. **In-app language switch did not affect STT or placeholders**: call `chatManager.setLanguage(tag)` (pass `null` to follow system locale).
4. **Chat stops working after leaving the device Activity**: `chatManager.close()` was called in `onDestroy()` or after unbind; dispose UI subscriptions only.
5. **Telegram / MAX 2FA password dialog does not appear**: verify `authorizationUi(false)` was not set; normally initialize in `Application.onCreate()`, or pass `.foregroundActivity(currentActivity)` on `ChatManager.Builder` when deferring initialization until after an Activity has already resumed (such as after privacy consent).
6. **Watch was factory-reset offline — can MAX scan again?**: yes; reconnecting automatically resets MAX to `UNLINKED` so the user can scan again on the watch.
7. **Duplicate class or native library conflict at build time**: remove legacy `whatsapp-core`, `sdk-whatsapp` / `sdk-telegram`, or duplicate local AARs.
8. **Multiple platforms interfere with each other**: create only one `ChatManager` per process/device and do not mix `WKWearKit` with `FcSDKChatWatchHold`.
9. **`getCapability(app)` returns `UNSUPPORTED` or `UNKNOWN`**: verify a chat-capable FitCloud device is connected; brief `UNKNOWN` right after connect updates automatically once device info arrives.
10. **Watch alerts twice for the same message**: verify `.suppressOfficialNotifications(true)` is enabled, and call `WKChatAppNotificationGate.shouldSuppress(packageName)` in any custom `NotificationListenerService` (see [chapter 6](#6-notification-gate)).

---

*Authoritative against android-sdk-imkit public APIs, the IMKit sample, and WearKit `WKChatAppAbility` implementation.*
