# IMKit SDK Android Integration Guide

> IMKit (`com.topstep.imkit`) is a watch instant-messaging client library independent of WearKit, bridging watches to WhatsApp, Telegram, and MAX cloud services. Device-side BLE protocol, media conversion, Opus audio streaming, and speech-to-text all go through WearKit `chatAppAbility` (`WKChatAppAbility`), currently implemented on **FitCloud** devices (`WKDeviceType.FIT_CLOUD` / `FcSDK`).

---

<a id="1-about-imkit"></a>

## 1. About IMKit

Responsibility split:

```
Watch firmware ⇄ WearKit chatAppAbility (BLE protocol / image & Opus codec / speech-to-text)
               ⇄ IMKit clients (auth / offline queue / media cache / cloud relay)
               ⇄ WhatsApp / Telegram / MAX cloud
```

Modules covered by this guide (add only what you ship):

| Module (`com.topstep.imkit:*`) | Entry class | Hold adapter | Notes |
|---|---|---|---|
| `whatsapp-client` | `WhatsAppClient` | `WearKitWhatsAppHold` / `FcSDKWhatsAppHold` | WhatsApp linked-device client; transitively pulls `chat-base` and `chat-core` |
| `telegram-client` | `TelegramClient` | `WearKitTelegramHold` / `FcSDKTelegramHold` | Telegram client (TDLib); transitively pulls `chat-base` and `telegram-core` |
| `max-client` | `MaxClient` | `WearKitMaxHold` / `FcSDKMaxHold` | MAX client; transitively pulls `chat-base`, `chat-core`, and `lib-opustool` |
| `offlinestt-zipformer` | `ZipformerSpeechRecognizer` | — | Optional offline Chinese/English STT (recommended for watch voice-to-text) |
| `offlinestt-whisper` | `WhisperSpeechRecognizer` | — | Optional offline multilingual STT |

> - Adding a client module does **not** guarantee every watch supports that platform. After connecting, check `wearKit.chatAppAbility.compat.isSupport(WKChatApp.WHATSAPP / TELEGRAM / MAX)`.
> - **Pairing with WearKit vs raw `FcSDK`**: pass `WearKit*Hold(wearKit)` when using `WKWearKit`, or `FcSDK*Hold(fcSdk)` when integrating `FcSDK` directly without `WKWearKit`. Multiple chat clients on the same `FcSDK` automatically share one `FcChatAppAbility` (via `FcChatAppAbility.get(sdk)`, released with `FcSDK.release()`). Do **not** mix `WearKit*Hold` and `FcSDK*Hold` on the same device.

---

<a id="2-quick-integration"></a>

## 2. Quick integration

> - Android application module, Kotlin, Java 8+ language level.
> - IMKit libraries declare `minSdk` **21**; when paired with WearKit, follow the `minSdk` recommendation in [WearKit guide · chapter 2](wearkit-en.md#2-quick-integration).
> - Plant a Timber `Tree` and register `RxJavaPlugins.setErrorHandler` per the WearKit guide before initializing.
> - Construct and hold all chat clients in **Application scope**. Activities/Fragments only observe state and `dispose()` their UI subscriptions on destroy.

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

Add only the chat client(s) and optional offline STT module(s) you need (use the release versions delivered with your release):

```kotlin
dependencies {
    val imkitVersion = "2.0.0"      // Use your delivered release version
    val sttVersion = "1.0.0"        // Use your delivered release version

    // Pick one or more chat clients
    implementation("com.topstep.imkit:whatsapp-client:$imkitVersion")
    implementation("com.topstep.imkit:telegram-client:$imkitVersion")
    implementation("com.topstep.imkit:max-client:$imkitVersion")

    // Optional: offline speech-to-text (recommended for watch voice-to-text)
    implementation("com.topstep.imkit:offlinestt-zipformer:$sttVersion")
    // implementation("com.topstep.imkit:offlinestt-whisper:$sttVersion")
}
```

> - `whatsapp-client` and `max-client` share the combined `chat-core` artifact (containing the single `libgojni.so`). Remove any legacy `whatsapp-core` dependency or duplicate local AAR to avoid duplicate classes or native library conflicts.
> - Consumer ProGuard/R8 rules are bundled in each client module’s `consumer-rules.pro`; apps that do not ship `sdk-fitcloud` do not need extra `-dontwarn` rules.

<a id="2-3-permissions"></a>

### 2.3 Permissions and manifest

- **Network**: declare `android.permission.INTERNET`.
- **Bluetooth**: declare and request runtime Bluetooth permissions per [WearKit guide · 2.7 Permissions](wearkit-en.md#2-7-permission).
- **Foreground sync service (WhatsApp)**: `whatsapp-client` automatically merges `WKWhatsAppService` (`foregroundServiceType="connectedDevice|dataSync"`) and `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_CONNECTED_DEVICE` / `FOREGROUND_SERVICE_DATA_SYNC` / `ACCESS_NETWORK_STATE`. Request `POST_NOTIFICATIONS` on Android 13+ if you want the ongoing sync notification displayed.
- **Speech-to-text**: watch audio arrives over Bluetooth, so phone microphone `RECORD_AUDIO` permission is **not** required. If you use the default `SystemSpeechRecognizer`, its `android.speech.RecognitionService` `<queries>` entry is already merged by `sdk-apis`.

<a id="2-4-init"></a>

### 2.4 Application-scoped initialization

In `Application.onCreate()`, after initializing `WKWearKit`, install the shared speech recognizer and create the chat clients:

```kotlin
import android.app.Application
import com.polidea.rxandroidble3.RxBleClient
import com.topstep.imkit.max.client.MaxClient
import com.topstep.imkit.max.client.MaxConfig
import com.topstep.imkit.max.client.WearKitMaxHold
import com.topstep.imkit.offlinestt.zipformer.ZipformerSpeechRecognizer
import com.topstep.imkit.telegram.client.TelegramClient
import com.topstep.imkit.telegram.client.WearKitTelegramHold
import com.topstep.imkit.whatsapp.client.WearKitWhatsAppHold
import com.topstep.imkit.whatsapp.client.WhatsAppClient
import com.topstep.wearkit.apis.WKWearKit
import timber.log.Timber

class MyApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        Timber.plant(Timber.DebugTree())
        wearKit = initWearKit(this, RxBleClient.create(this))
        initChatApps()
    }

    private fun initChatApps() {
        // 1. Install speech recognizer on chatAppAbility (shared by WhatsApp / Telegram / MAX)
        wearKit.chatAppAbility.setSpeechRecognizer(ZipformerSpeechRecognizer(this))

        // 2. Create chat clients as needed (Application-scoped singletons)
        whatsApp = WhatsAppClient(this, WearKitWhatsAppHold(wearKit))

        telegram = TelegramClient.openWithAuthorizationUi(
            this,
            WearKitTelegramHold(wearKit),
            TelegramClient.Config(
                apiId = YOUR_TELEGRAM_API_ID,          // Obtain from Telegram for your app
                apiHash = YOUR_TELEGRAM_API_HASH,      // 32-character hex string
                applicationVersion = "1.0.0",
            ),
        )

        // userPartition: stable, non-PII identifier for the host app user (1..128 chars)
        max = MaxClient(this, WearKitMaxHold(wearKit), MaxConfig(userPartition = currentUserPartition()))
    }

    companion object {
        lateinit var wearKit: WKWearKit
            private set
        lateinit var whatsApp: WhatsAppClient
            private set
        lateinit var telegram: TelegramClient
            private set
        lateinit var max: MaxClient
            private set
    }
}
```

---

<a id="3-clients"></a>

## 3. Platform clients

<a id="3-1-whatsapp"></a>

### 3.1 WhatsApp (`WhatsAppClient`)

Package: `com.topstep.imkit.whatsapp.client`

After construction, `WhatsAppClient` follows its `WhatsAppHold` automatically:
- Connected + watch supports WhatsApp → runs `start()` automatically.
- Held device address becomes blank (after `close()` / `clear()`) → runs `stop()` automatically.
- Ordinary BLE disconnect does **not** stop the session; queued messages wait and are delivered after reconnecting and re-aligning the same watch.
- Switching directly to a different watch address without `close()` → retires the previous runtime and opens a separate store for the new address, preventing cross-device store/account leakage.

Key APIs:

| Method | Description |
|---|---|
| `isSupport(): Boolean` | Whether the connected watch supports WhatsApp |
| `observeState(replay: Boolean): Observable<WhatsAppState>` | Observe state snapshots; `replay = true` emits the current state immediately |
| `getState(): WhatsAppState` | Current state snapshot |
| `setAppLanguage(languageTag: String)` | Set placeholder and speech-to-text language (BCP 47, e.g. `"zh-Hant-TW"`, `"en-US"`) |
| `start(): Completable` | Manually start or re-check login alignment (normally handled automatically) |
| `onDeviceUnbound(address: String?): Completable` | Call before explicit unbind / factory reset (see [chapter 4](#4-lifecycle-unbind)) |
| `stop(): Completable` | Stop session, log out of WhatsApp, and delete the current device store |

`WhatsAppState` & `WhatsAppPhase`:
- `phase`: `IDLE`, `UNSUPPORTED`, `UNLINKED`, `LINKING` (QR payload in `state.qrCode`), `CONNECTING`, `CONNECTED`, `DISCONNECTED_RETRYING`, `STOPPED`.
- `displayName`: linked account name; `watchAligned`: whether phone and watch agree on the account; `reason`: machine-readable cause.
- Local store path: `filesDir/wearkit-whatsapp/<deviceAddress>/`.

```kotlin
val disposable = MyApplication.whatsApp.observeState(replay = true)
    .observeOn(AndroidSchedulers.mainThread())
    .subscribe { state ->
        // state.phase, state.displayName, state.qrCode, state.watchAligned
    }
```

---

<a id="3-2-telegram"></a>

### 3.2 Telegram (`TelegramClient`)

Package: `com.topstep.imkit.telegram.client`

The host app must supply its own Telegram API credentials via `TelegramClient.Config(apiId, apiHash, applicationVersion)`; the SDK does not bundle app credentials.

Two factory methods:
- **`TelegramClient.openWithAuthorizationUi(application, hold, config)` (recommended)**: shows built-in foreground dialogs for 2FA password entry and watch-initiated logout confirmation, and enables capability probing on first connect.
- **`TelegramClient.open(context, hold, config, probeOnConnect = false)`**: host observes `observeState()` and renders its own password/logout confirmation UI.

Key APIs:

| Method | Description |
|---|---|
| `observeState(): Observable<TelegramClient.State>` | Replays current state (`authorization`, `serviceConnection`, `connected`, `telegramChatSupported`, `aligned`, `accountName`, `watchLogoutConfirmationRequired`) |
| `setAppLanguage(languageTag: String)` | Set placeholder and speech-to-text language (BCP 47) and refresh own profile language |
| `submitPassword(password: String)` | Submit 2FA password (custom UI mode) |
| `confirmWatchLogout(confirm: Boolean)` | Approve or deny a watch-initiated logout request (custom UI mode) |
| `cancelLogin()` | Cancel the active QR/password login round |
| `logOut()` | Explicitly log out of the Telegram account |
| `refreshDeviceCapability()` | Re-read firmware capability if it arrives asynchronously after connection |
| `onDeviceUnbound(address: String?): Completable` | Call before explicit unbind / factory reset (see [chapter 4](#4-lifecycle-unbind)) |
| `close()` | Permanently close the session and native resources; do **not** call when leaving a screen or as a substitute for unbinding |

> `TelegramClient.Authorization` values: `STARTING`, `UNAVAILABLE`, `WAITING_FOR_WATCH`, `WAITING_FOR_SCAN`, `PASSWORD_REQUIRED`, `CHECKING_PASSWORD`, `PASSWORD_REJECTED`, `AUTHORIZED`, `CLOSED`.

---

<a id="3-3-max"></a>

### 3.3 MAX (`MaxClient`)

Package: `com.topstep.imkit.max.client`

`MaxClient` partitions local state per host app user via `MaxConfig(userPartition)` (a stable, non-PII string of `1..128` characters).

`MaxClient` does not open the underlying store at construction; call the idempotent `start()` when connecting a watch or entering the MAX screen:

```kotlin
MyApplication.max.start()
    .subscribe({}, { Timber.w("MAX start failed: %s", it.javaClass.simpleName) })
```

Key APIs:

| Method | Description |
|---|---|
| `start(): Completable` | Idempotently start and follow watch connections; restores saved credentials when present |
| `observeState(replay: Boolean = true): Observable<MaxState>` | Observe phone (`MaxPhone`) and watch (`MaxWatch`) states |
| `getState(): MaxState` | Read current state snapshot (never carries QR payload or password) |
| `requestLogin(): Completable` | Start a QR login round |
| `loginQr(revision: Long): String?` | Fetch the ephemeral QR string for `state.qrRevision` when `phone == MaxPhone.SCAN`; never persist or log it, and set `FLAG_SECURE` on the login screen |
| `submitPassword(round: Long, password: String): Completable` | Submit 2FA password when `phone == MaxPhone.PASSWORD` |
| `cancelLogin(round: Long): Completable` | Cancel the active login round |
| `confirmBinding(ticket: Long, allow: Boolean): Completable` | Approve or reject binding the current account to the watch when `watch == MaxWatch.AWAITING_CONSENT` and `state.bindingTicket != null` |
| `checkBinding(): Completable` | Re-verify watch account alignment (e.g., from `MISMATCH`, `UNBOUND`, or `INDETERMINATE`) |
| `stop(): Completable` | Pause and disconnect cloud while **keeping** local credentials |
| `logout(): Completable` | Log out and clear local credentials and dedup ledger |
| `onDeviceUnbound(address: String?): Completable` | Call before explicit unbind / factory reset (see [chapter 4](#4-lifecycle-unbind)) |
| `close()` | Asynchronously terminate the instance (cannot be reused); when switching app users, await `stop()` before calling `close()` |

---

<a id="4-lifecycle-unbind"></a>

## 4. Device lifecycle & unbinding (Important)

**WearKit has no reverse dependency on IMKit**: calling `wearKit.connector.clear(...)`, `wearKit.connector.close()`, or `wearKit.deviceAbility.reset()` does **not** automatically notify IMKit clients.

Because the watch can only be instructed to log out while the Bluetooth link is still up, the host app **must** call `onDeviceUnbound(oldAddress)` on every enabled chat client **before** tearing down the link for unbinding or factory reset.

### 4.1 Scenario matrix

| Scenario | IMKit action | WearKit action | Notes |
|---|---|---|---|
| **Ordinary disconnect / leave screen / auto reconnect** | Do **not** call `onDeviceUnbound`, `stop`, or `close` | `disconnect()` (or none) | Keeps chat authorization and pending queues; re-aligns automatically on reconnect |
| **Explicit unbind** | 1. Capture `oldAddress` first<br>2. Call `onDeviceUnbound(oldAddress)` on enabled clients (bounded timeout, e.g. 3 s) | 3. Call `wearKit.connector.clear(removeBond)` | Notifies the watch while connected, then clears bonding and closes the link |
| **Factory reset** | 1. Capture `oldAddress` first<br>2. Call `onDeviceUnbound(oldAddress)` on enabled clients (bounded timeout, e.g. 3 s) | 3. Call `wearKit.deviceAbility.reset()`, then `close()` | `reset()` does not clear the held device address; explicit `onDeviceUnbound` is required |
| **Switch directly to another watch without unbinding** | None required | Call `connect(newAddress)` directly | `WhatsAppClient` retires the old runtime and opens a new store; Telegram/MAX re-align on the new link |
| **Host app user switch / sign out** | WhatsApp: `stop()`<br>Telegram: `logOut()`<br>MAX: `logout()` if clearing auth, else `stop()` then `close()` | Per product requirement | MAX isolates storage by `userPartition`; await `stop()` before `close()` on user switch |

### 4.2 Exit API comparison across the three clients

| Method | `WhatsAppClient` | `TelegramClient` | `MaxClient` |
|---|---|---|---|
| `onDeviceUnbound(oldAddress)` | **Use for unbind / reset**: notifies original watch + logs out & clears device store (covers cold-start unopened stores too) | **Use for unbind / reset**: notifies original watch + isolates & clears local auth (keeps session reusable for next QR scan) | **Use for unbind / reset**: notifies original watch + logs out & clears partition credentials |
| `stop()` | Stops session, logs out, clears store | Not available | Pauses and disconnects, **keeps** local credentials |
| `logout()` / `logOut()` | — (handled by `stop()`) | Logs out of Telegram | Logs out and clears credentials & dedup ledger |
| `close()` | — | Permanently closes session (**not reusable**); never call on screen exit or unbind | Permanently closes instance (**not reusable**); never use for ordinary disconnect |

### 4.3 Reference code: unbind (`clear`) and factory reset (`reset`)

```kotlin
private fun unbindAllChatApps(oldAddress: String): Completable {
    // Include only the chat clients enabled in your app
    return Completable.mergeArrayDelayError(
        MyApplication.whatsApp.onDeviceUnbound(oldAddress),
        MyApplication.telegram.onDeviceUnbound(oldAddress),
        MyApplication.max.onDeviceUnbound(oldAddress),
    )
        .timeout(3, TimeUnit.SECONDS)
        .doOnError { Timber.w(it, "chat unbind did not finish cleanly") }
        .onErrorComplete()
}

// Case A: explicit device unbind
fun unbindDevice() {
    val connector = MyApplication.wearKit.connector
    val oldAddress = connector.getDevice()?.address ?: return

    // Clear your app's saved auto-reconnect device first so it cannot race with unbinding
    clearLocalSavedDevice(oldAddress)

    unbindAllChatApps(oldAddress)
        .andThen(Completable.defer { connector.clear(true).timeout(5, TimeUnit.SECONDS) })
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(
            { /* unbind complete */ },
            {
                // Fall back to close() if clear() fails or times out
                connector.close()
            },
        )
}

// Case B: device factory reset
fun factoryResetDevice() {
    val connector = MyApplication.wearKit.connector
    val oldAddress = connector.getDevice()?.address ?: return

    clearLocalSavedDevice(oldAddress)

    unbindAllChatApps(oldAddress)
        .andThen(MyApplication.wearKit.deviceAbility.reset())
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(
            { connector.close() },
            { /* handle reset failure */ },
        )
}
```

> - Even if the watch is already offline or the 3 s wait times out, `onDeviceUnbound(oldAddress)` persists an unbind marker and clears local credentials so the app does not reclaim stale auth after restart; the next connection re-verifies watch state.
> - See `sample/.../device/DeviceConnectActivity.kt` in the IMKit repository for a full reference flow.

---

<a id="5-stt-audio"></a>

## 5. Speech-to-text & audio processing

Watch speech-to-text (STT) and audio pre-processing are configured once on `wearKit.chatAppAbility` and **shared across WhatsApp, Telegram, and MAX**.

<a id="5-1-stt"></a>

### 5.1 Speech recognizer (`setSpeechRecognizer`)

WearKit defaults to `SystemSpeechRecognizer`, which relies on Android 13+ (API 33) audio injection and a compatible system speech service; on Android 12 and below (or devices without system speech services) it fails with `UnsupportedOperationException`. **Install an offline or chained recognizer before production release**:

```kotlin
import com.topstep.imkit.offlinestt.whisper.WhisperSpeechRecognizer
import com.topstep.imkit.offlinestt.zipformer.ZipformerSpeechRecognizer
import com.topstep.wearkit.apis.ability.special.ChainedSpeechRecognizer

// Option 1: offline Chinese/English (compact and fast)
wearKit.chatAppAbility.setSpeechRecognizer(ZipformerSpeechRecognizer(applicationContext))

// Option 2: Zipformer first, falling back to multilingual Whisper
wearKit.chatAppAbility.setSpeechRecognizer(
    ChainedSpeechRecognizer(
        recognizers = listOf(
            ZipformerSpeechRecognizer(applicationContext),
            WhisperSpeechRecognizer(applicationContext),
        ),
        eachTimeoutMs = 8_000,
    )
)
```

- Offline models are extracted from APK `assets` to app-private storage and verified via SHA-256 on first recognition.
- To integrate a custom or cloud ASR engine, implement `WKSpeechRecognizer` (input: 16 kHz mono signed 16-bit PCM `ShortArray` + BCP 47 `languageTag`; output: `Single<String>`) and pass it to `setSpeechRecognizer`.

<a id="5-2-language-audio"></a>

### 5.2 Language and audio processor

- **Speech language**: call `wearKit.chatAppAbility.setSpeechLanguage("zh-Hant-TW")` with a BCP 47 tag (`null` follows the system language). Calling `whatsApp.setAppLanguage(tag)` or `telegram.setAppLanguage(tag)` also updates this shared speech language.
- **Audio pre-processing (optional)**: install a `WKAudioProcessor` via `wearKit.chatAppAbility.setAudioProcessor(processor)` (e.g. noise reduction / AGC). It receives the full 16 kHz mono 16-bit PCM capture and `WKAudioPurpose` (`VOICE_MESSAGE` or `SPEECH_TO_TEXT`) and must return same-length PCM; errors, timeouts, or length mismatches automatically fall back to the original audio.

---

<a id="6-notification-gate"></a>

## 6. Official notification mirror suppression (`WKChatAppNotificationGate`)

While a WhatsApp / Telegram / MAX companion channel is actively delivering messages to the watch, if the host app also forwards Android status-bar notifications via `NotificationListenerService`, notifications posted by the official chat apps would also be pushed to the watch—causing duplicate alerts for the same message.

WearKit provides a process-wide gate in `sdk-apis`: `com.topstep.wearkit.apis.util.WKChatAppNotificationGate`.

### 6.1 Automatic coordination & covered packages

All three IMKit clients **automatically update** `WKChatAppNotificationGate` when their active delivery state changes, and clear suppression on disconnect, logout, `stop()`, `close()`, or device switch:

| App (`WKChatApp`) | Suppressed official packages | Auto-enabled when |
|---|---|---|
| `WKChatApp.WHATSAPP` | `com.whatsapp`, `com.whatsapp.w4b` | `WhatsAppPhase.CONNECTED`, watch connected and `watchAligned` |
| `WKChatApp.TELEGRAM` | `org.telegram.messenger`, `org.telegram.messenger.web`, `org.thunderdog.challegram` | `Authorization.AUTHORIZED`, `ServiceConnection.READY`, watch `connected` and `aligned` |
| `WKChatApp.MAX` | `ru.oneme.app` | `MaxPhone.READY` and `MaxWatch.CONFIRMED` |

The following built-in SDK notification paths **respect this gate automatically** with zero extra host code:
- **WearKit unified notification API**: `wearKit.notificationAbility.sendAppNotification(packageName, ...)` silently completes without forwarding to the watch when `packageName` is suppressed.
- **FitCloud / FlyWear built-in listener**: `AbsNotificationListenerService` (including `AbsNotificationListenerService2`) skips suppressed packages at the top of `onNotificationPosted`.

### 6.2 Custom `NotificationListenerService` integration

If the host app implements its own `NotificationListenerService` and **bypasses** the built-in paths above (for example, calling raw `FcSDK.notificationAbility.sendAppNotification(@FcAppType, ...)` or a custom forwarding path), add one check at the top of `onNotificationPosted`:

```kotlin
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.topstep.wearkit.apis.util.WKChatAppNotificationGate

class MyNotificationListenerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val packageName = sbn?.packageName ?: return
        // Skip official app notification mirroring while the watch companion channel is active
        if (WKChatAppNotificationGate.shouldSuppress(packageName)) return

        // ... remaining notification parsing & forwarding
    }
}
```

> `shouldSuppress(packageName)` performs only a lock-free `@Volatile` set lookup and has negligible overhead on high-frequency notification callbacks.

### 6.3 Observing suppression state & public API

If your notification settings UI needs to indicate that an app's alerts are currently handled by the watch chat client, or if you need manual control, use the 5 public methods on `WKChatAppNotificationGate`:

| Method | Description |
|---|---|
| `shouldSuppress(packageName: String?): Boolean` | Whether status-bar notification forwarding should be skipped for `packageName` |
| `isSuppressed(app: WKChatApp): Boolean` | Synchronously check whether `app` is currently suppressing official notifications |
| `observeSuppressedApps(): Observable<Set<WKChatApp>>` | Observe the set of currently suppressed chat apps (replays current state immediately) |
| `setSuppressed(app: WKChatApp, suppressed: Boolean)`<br>`setSuppressed(app: WKChatApp, suppressed: Boolean, owner: String)` | Enable or disable suppression for `app` (each IMKit client instance uses a unique `owner` so instances never clobber one another; external callers can also control suppression directly) |
| `clear()` | Clear all suppression states (e.g. on host user reset or unit test teardown) |

```kotlin
val disposable = WKChatAppNotificationGate.observeSuppressedApps()
    .observeOn(AndroidSchedulers.mainThread())
    .subscribe { suppressedApps ->
        val whatsappManaged = WKChatApp.WHATSAPP in suppressedApps
        // Update notification settings UI
    }
```

---

<a id="7-verify-faq"></a>

## 7. Verification & FAQ

**Verification checklist**

1. Dependencies resolve cleanly and the APK contains a single `libgojni.so` (no legacy `whatsapp-core` leftover).
2. After connecting a supported FitCloud watch, `wearKit.chatAppAbility.compat.isSupport(WKChatApp.*)` returns `true`.
3. QR login succeeds and watch/phone states align (WhatsApp `watchAligned == true`, Telegram `aligned == true`, MAX `watch == MaxWatch.CONFIRMED`).
4. Bidirectional text, image/sticker, voice message send/receive, and on-watch voice playback work as expected.
5. Watch speech-to-text succeeds (especially verified on Android 12 and below with an offline/custom recognizer installed).
6. With system notification forwarding enabled, verify active chat apps alert only once via the watch chat channel and resume normal notification mirroring after disconnect or logout.
7. Ordinary disconnect/reconnect recovers chat automatically; explicit unbind and factory reset log out the watch and clear local credentials.

**FAQ**

1. **Watch still shows logged in after unbind / factory reset**: `onDeviceUnbound(oldAddress)` was not called before `connector.clear()` or `deviceAbility.reset()`. Follow [section 4.3](#4-lifecycle-unbind).
2. **Watch speech-to-text fails on Android 12 and below**: `wearKit.chatAppAbility.setSpeechRecognizer(...)` was not set; the default `SystemSpeechRecognizer` requires Android 13+ and a compatible system speech service.
3. **Telegram stops receiving messages or cannot scan QR after leaving a screen**: `telegram.close()` was called in `Activity.onDestroy()`. Keep `TelegramClient` in Application scope and dispose only UI subscriptions.
4. **Duplicate class or `libgojni.so` conflict during build**: `whatsapp-client` and `max-client` share `chat-core`; remove any legacy `whatsapp-core` dependency or duplicate local AAR.
5. **Clients interfere with each other when using multiple chat apps**: ensure the same Hold type is used across all clients on the device (all `WearKit*Hold` or all `FcSDK*Hold`); never mix them.
6. **`WKUnsupportedException` or stuck in `UNSUPPORTED`**: verify the connected device is FitCloud with the corresponding firmware capability bit enabled (`wearKit.chatAppAbility.compat.isSupport(WKChatApp.*)`). If firmware capabilities arrive asynchronously after connect, call `telegram.refreshDeviceCapability()`.
7. **Duplicate watch alerts for the same WhatsApp / Telegram / MAX message**: if your app uses a custom `NotificationListenerService` that does not go through `wearKit.notificationAbility.sendAppNotification(...)` or built-in `AbsNotificationListenerService`, call `WKChatAppNotificationGate.shouldSuppress(packageName)` at the top of `onNotificationPosted` (see [chapter 6](#6-notification-gate)).

---

*Authoritative against android-sdk-imkit public APIs, the IMKit sample, and WearKit `WKChatAppAbility`.*
