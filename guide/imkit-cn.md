# IMKit SDK Android 接入指南

> IMKit（`com.topstep.imkit`）是独立于 WearKit 的手表即时通讯客户端库，负责将手表与 WhatsApp / Telegram / MAX 云端桥接。设备侧 BLE 协议、图片/语音编解码、Opus 音频流与语音转文字入口统一走 WearKit 的 `chatAppAbility`（`WKChatAppAbility`），当前在 **FitCloud** 平台（`WKDeviceType.FIT_CLOUD` / `FcSDK`）上实现。

---

<a id="1-about-imkit"></a>

## 1. IMKit 说明

职责划分：

```
手表固件 ⇄ WearKit chatAppAbility（BLE 协议 / 图片转码 / Opus / 语音转文字）
         ⇄ IMKit 客户端（账号授权 / 离线队列 / 媒体缓存 / 云端收发）
         ⇄ WhatsApp / Telegram / MAX 云端
```

本文覆盖以下模块（按需引入）：

| 模块（`com.topstep.imkit:*`） | 入口类 | Hold 适配器 | 说明 |
|---|---|---|---|
| `whatsapp-client` | `WhatsAppClient` | `WearKitWhatsAppHold` / `FcSDKWhatsAppHold` | WhatsApp 伴侣客户端；传递依赖 `chat-base` 与 `chat-core` |
| `telegram-client` | `TelegramClient` | `WearKitTelegramHold` / `FcSDKTelegramHold` | Telegram 客户端（基于 TDLib）；传递依赖 `chat-base` 与 `telegram-core` |
| `max-client` | `MaxClient` | `WearKitMaxHold` / `FcSDKMaxHold` | MAX 客户端；传递依赖 `chat-base`、`chat-core` 与 `lib-opustool` |
| `offlinestt-zipformer` | `ZipformerSpeechRecognizer` | — | 可选，中英文离线语音转文字（推荐用于手表语音转文字） |
| `offlinestt-whisper` | `WhisperSpeechRecognizer` | — | 可选，多语言离线语音转文字 |

> - 引入某个客户端模块**不代表**每只手表都支持该平台。连接后以 `wearKit.chatAppAbility.compat.isSupport(WKChatApp.WHATSAPP / TELEGRAM / MAX)` 为准。
> - **与 WearKit / FcSDK 搭配方式**：使用 `WKWearKit` 时传入 `WearKit*Hold(wearKit)`；若项目仅直连 `FcSDK`（不经过 `WKWearKit`），传入 `FcSDK*Hold(fcSdk)`。同一 `FcSDK` 上的多个聊天客户端会自动共用同一份 `FcChatAppAbility`（通过 `FcChatAppAbility.get(sdk)` 创建，随 `FcSDK.release()` 释放）。**不要**对同一设备混用 `WearKit*Hold` 与 `FcSDK*Hold`。

---

<a id="2-quick-integration"></a>

## 2. 快速集成

> - Android 应用模块、Kotlin、Java 8 及以上语言级别。
> - IMKit 自身 `minSdk` 为 **21**；与 WearKit 联用时，建议沿用 [WearKit 接入指南 · 第 2 章](wearkit-cn.md#2-quick-integration) 的 `minSdk` 要求。
> - 初始化前先 `Timber.plant(...)` 并按 WearKit 文档注册 `RxJavaPlugins.setErrorHandler`。
> - 所有聊天客户端均应**在 Application 级创建并长期持有**，Activity/Fragment 仅订阅状态并在生命周期结束时 `dispose()`。

<a id="2-1-maven"></a>

### 2.1 Maven 仓库

IMKit 与 WearKit 共用同一仓库：`https://maven.topstepht.com/repository/maven-public/`。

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

### 2.2 依赖

按项目需要引入对应客户端与可选离线语音转文字模块（版本请使用商务/发版交付的正式版本号）：

```kotlin
dependencies {
    val imkitVersion = "2.0.0"      // 以实际交付版本为准
    val sttVersion = "1.0.0"        // 以实际交付版本为准

    // 按需选择一个或多个聊天客户端
    implementation("com.topstep.imkit:whatsapp-client:$imkitVersion")
    implementation("com.topstep.imkit:telegram-client:$imkitVersion")
    implementation("com.topstep.imkit:max-client:$imkitVersion")

    // 可选：离线语音转文字（手表语音转文字推荐至少接入一款）
    implementation("com.topstep.imkit:offlinestt-zipformer:$sttVersion")
    // implementation("com.topstep.imkit:offlinestt-whisper:$sttVersion")
}
```

> - `whatsapp-client` 与 `max-client` 共同传递依赖合编后的 `chat-core`（含唯一的 `libgojni.so`）。升级或接入时**不要**再保留旧版 `whatsapp-core` 或重复的本地 AAR，以免发生类冲突或原生库冲突。
> - `whatsapp-client`、`telegram-client`、`max-client` 已在各自 `consumer-rules.pro` 中内置所需混淆规则；如仅接入非 FitCloud 的 WearKit 适配器，无需额外屏蔽 `sdk-fitcloud` 缺类告警。

<a id="2-3-permissions"></a>

### 2.3 权限与清单

- **网络权限**：宿主需声明 `android.permission.INTERNET`。
- **蓝牙权限**：按 [WearKit 接入指南 · 2.7 权限](wearkit-cn.md#2-7-permission) 声明并动态申请蓝牙运行时权限。
- **前台保活服务（WhatsApp）**：`whatsapp-client` 已自动合并 `WKWhatsAppService`（`foregroundServiceType="connectedDevice|dataSync"`）及 `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_CONNECTED_DEVICE` / `FOREGROUND_SERVICE_DATA_SYNC` / `ACCESS_NETWORK_STATE`。Android 13+ 如需通知栏可见同步状态，请按需申请 `POST_NOTIFICATIONS`。
- **语音转文字**：音频来自手表蓝牙通道，**不需要**申请手机麦克风 `RECORD_AUDIO` 权限。若使用默认的 `SystemSpeechRecognizer`，所需 `android.speech.RecognitionService` `<queries>` 已由 `sdk-apis` 清单合并。

<a id="2-4-init"></a>

### 2.4 Application 级初始化

在 `Application.onCreate()` 初始化 `WKWearKit` 后，装配共享语音识别器并按需创建聊天客户端：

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
        // 1. 为 chatAppAbility 配置语音识别器（WhatsApp / Telegram / MAX 共用）
        wearKit.chatAppAbility.setSpeechRecognizer(ZipformerSpeechRecognizer(this))

        // 2. 按需创建聊天客户端（Application 级单例）
        whatsApp = WhatsAppClient(this, WearKitWhatsAppHold(wearKit))

        telegram = TelegramClient.openWithAuthorizationUi(
            this,
            WearKitTelegramHold(wearKit),
            TelegramClient.Config(
                apiId = YOUR_TELEGRAM_API_ID,          // 宿主自行向 Telegram 申请
                apiHash = YOUR_TELEGRAM_API_HASH,      // 32 位十六进制字符串
                applicationVersion = "1.0.0",
            ),
        )

        // userPartition 为当前 App 用户的稳定匿名标识（非明文账号，1..128 字符）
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

## 3. 平台客户端接入

<a id="3-1-whatsapp"></a>

### 3.1 WhatsApp（`WhatsAppClient`）

包名：`com.topstep.imkit.whatsapp.client`

`WhatsAppClient` 构造后会自动跟随 `WhatsAppHold`：
- 已连接且手表支持 WhatsApp → 自动执行 `start()`；
- 设备地址被清空（`close()` / `clear()` 后）→ 自动执行 `stop()`；
- 普通蓝牙断开不会停止会话，未发出的消息会在同表重连并对账后补发；
- 不经 `close()` 直接切换连接另一台手表 → 自动关闭旧表运行实例、按新设备地址打开独立目录，不串库、不串账号。

常用接口：

| 方法 | 说明 |
|---|---|
| `isSupport(): Boolean` | 当前已连接设备是否支持 WhatsApp |
| `observeState(replay: Boolean): Observable<WhatsAppState>` | 监听状态变化；`replay = true` 立即回放当前状态 |
| `getState(): WhatsAppState` | 读取当前状态快照 |
| `setAppLanguage(languageTag: String)` | 设置占位文案与语音转文字语言（BCP 47，如 `"zh-Hant-TW"`、`"en-US"`） |
| `start(): Completable` | 手动启动或重核对登录状态（通常已由自动跟随触发） |
| `onDeviceUnbound(address: String?): Completable` | 明确解绑 / 恢复出厂前调用（详见 [第 4 章](#4-lifecycle-unbind)） |
| `stop(): Completable` | 停止会话、登出 WhatsApp 并清理当前设备目录 |

`WhatsAppState` 与 `WhatsAppPhase`：
- `phase`：`IDLE`（未启动）、`UNSUPPORTED`（设备不支持）、`UNLINKED`（未登录）、`LINKING`（等待扫码，二维码在 `state.qrCode`）、`CONNECTING`（连接云端中）、`CONNECTED`（已连接）、`DISCONNECTED_RETRYING`（重试中）、`STOPPED`（已停止）。
- `displayName`：已登录账号显示名；`watchAligned`：手机与手表账号是否已对齐；`reason`：状态变更原因码。
- 本地目录：`filesDir/wearkit-whatsapp/<deviceAddress>/`。

```kotlin
val disposable = MyApplication.whatsApp.observeState(replay = true)
    .observeOn(AndroidSchedulers.mainThread())
    .subscribe { state ->
        // state.phase, state.displayName, state.qrCode, state.watchAligned
    }
```

---

<a id="3-2-telegram"></a>

### 3.2 Telegram（`TelegramClient`）

包名：`com.topstep.imkit.telegram.client`

宿主必须通过 `TelegramClient.Config(apiId, apiHash, applicationVersion)` 提供自行向 Telegram 官方申请的应用凭证，SDK 不内置凭证。

两种创建方式：
- **`TelegramClient.openWithAuthorizationUi(application, hold, config)`（推荐）**：内置前台弹窗处理两步验证密码输入与手表发起的退出确认，并在首次连接时启用能力探测。
- **`TelegramClient.open(context, hold, config, probeOnConnect = false)`**：宿主自行订阅 `observeState()` 并渲染密码/退出确认 UI。

常用接口：

| 方法 | 说明 |
|---|---|
| `observeState(): Observable<TelegramClient.State>` | 订阅立即回放当前状态（`authorization`、`serviceConnection`、`connected`、`telegramChatSupported`、`aligned`、`accountName`、`watchLogoutConfirmationRequired`） |
| `setAppLanguage(languageTag: String)` | 设置占位文案与语音转文字语言（BCP 47），同时刷新本人资料语言 |
| `submitPassword(password: String)` | 提交 Telegram 两步验证密码（自定义 UI 模式下使用） |
| `confirmWatchLogout(confirm: Boolean)` | 确认或拒绝手表发起的退出请求（自定义 UI 模式下使用） |
| `cancelLogin()` | 取消当前扫码/密码登录轮次 |
| `logOut()` | 主动登出 Telegram 账号 |
| `refreshDeviceCapability()` | 固件能力在连接后异步就绪时主动刷新一次读取 |
| `onDeviceUnbound(address: String?): Completable` | 明确解绑 / 恢复出厂前调用（详见 [第 4 章](#4-lifecycle-unbind)） |
| `close()` | 永久关闭会话并释放原生资源；**不要**在离开页面时调用，也**不要**用来代替解绑 |

> `TelegramClient.Authorization` 依次涵盖 `STARTING`、`UNAVAILABLE`、`WAITING_FOR_WATCH`、`WAITING_FOR_SCAN`、`PASSWORD_REQUIRED`、`CHECKING_PASSWORD`、`PASSWORD_REJECTED`、`AUTHORIZED`、`CLOSED`。

---

<a id="3-3-max"></a>

### 3.3 MAX（`MaxClient`）

包名：`com.topstep.imkit.max.client`

`MaxClient` 按宿主用户分区隔离数据：`MaxConfig(userPartition)` 传入当前 App 用户的稳定匿名标识（不可为空，长度 `1..128`，勿传明文手机号/账号）。

`MaxClient` 构造后不会自动打开底层库；在准备连接设备或进入 MAX 授权页时调用幂等的 `start()`：

```kotlin
MyApplication.max.start()
    .subscribe({}, { Timber.w("MAX start failed: %s", it.javaClass.simpleName) })
```

常用接口：

| 方法 | 说明 |
|---|---|
| `start(): Completable` | 幂等启动并跟随手表连接；有本机凭证时尝试恢复 |
| `observeState(replay: Boolean = true): Observable<MaxState>` | 监听手机端 `phone`（`MaxPhone`）与手表端 `watch`（`MaxWatch`）状态 |
| `getState(): MaxState` | 读取当前状态快照（不含二维码与口令明文） |
| `requestLogin(): Completable` | 发起扫码登录轮次 |
| `loginQr(revision: Long): String?` | 当 `phone == MaxPhone.SCAN` 时按 `state.qrRevision` 临时获取二维码内容用于绘制；**不要**持久化或打印，页面建议加 `FLAG_SECURE` |
| `submitPassword(round: Long, password: String): Completable` | `phone == MaxPhone.PASSWORD` 时提交二次验证密码 |
| `cancelLogin(round: Long): Completable` | 取消当前登录轮次 |
| `confirmBinding(ticket: Long, allow: Boolean): Completable` | 当 `watch == MaxWatch.AWAITING_CONSENT` 且 `state.bindingTicket != null` 时，由用户确认或拒绝将当前账号绑定到手表 |
| `checkBinding(): Completable` | 主动重新核对手表账号（如处于 `MISMATCH` / `UNBOUND` / `INDETERMINATE` 时） |
| `stop(): Completable` | 暂停并断开云端，**保留**本机登录凭证 |
| `logout(): Completable` | 登出并清除本机凭证与防重记录 |
| `onDeviceUnbound(address: String?): Completable` | 明确解绑 / 恢复出厂前调用（详见 [第 4 章](#4-lifecycle-unbind)） |
| `close()` | 异步终止实例并释放资源（关闭后不可复用）；切换 App 用户时先等 `stop()` 完成再 `close()` |

---

<a id="4-lifecycle-unbind"></a>

## 4. 设备生命周期与解绑必读（重要）

**WearKit 与 IMKit 之间不存在反向依赖**：调用 `wearKit.connector.clear(...)`、`wearKit.connector.close()` 或 `wearKit.deviceAbility.reset()` 时，WearKit **不会**自动通知 IMKit。

由于只有在蓝牙链路仍然连接时才能向手表发送「账号退出」指令，宿主 App **必须**在明确解绑或恢复出厂**拆链之前**，先调用已接入聊天客户端的 `onDeviceUnbound(oldAddress)`。

### 4.1 场景与调用对照表

| 业务场景 | 聊天客户端处理 | WearKit 处理 | 说明 |
|---|---|---|---|
| **普通蓝牙断开 / 离开页面 / 自动重连** | **不调用** `onDeviceUnbound`、`stop`、`close` | `disconnect()`（或不做处理） | 保留聊天授权与待发队列；同表重连后自动对账恢复 |
| **明确解绑设备** | 1. 先保存原设备地址 `oldAddress`<br>2. 对已启用的客户端调用 `onDeviceUnbound(oldAddress)`（限时如 3 秒兜底） | 3. 调用 `wearKit.connector.clear(removeBond)` | 先在链路存活期通知手表退出，再清除蓝牙绑定与连接 |
| **设备恢复出厂** | 1. 先保存原设备地址 `oldAddress`<br>2. 对已启用的客户端调用 `onDeviceUnbound(oldAddress)`（限时如 3 秒兜底） | 3. 调用 `wearKit.deviceAbility.reset()`，完成后 `close()` | `reset()` 不会清设备地址，必须显式先调 `onDeviceUnbound` |
| **未解绑直接连接另一台手表** | 无需手动处理 | 直接 `connect(newAddress)` | `WhatsAppClient` 自动隔离旧表并打开新目录；Telegram/MAX 按新连接重新对账 |
| **App 退出或切换宿主账号** | WhatsApp：`stop()`<br>Telegram：`logOut()`<br>MAX：需清授权调 `logout()`，否则先 `stop()` 再 `close()` | 按业务决定是否解绑手表 | MAX 按 `userPartition` 分区；切换用户前需先等旧实例 `stop()` 再 `close()` |

### 4.2 三个客户端退出类 API 的区别（避免误用）

| 方法 | WhatsAppClient | TelegramClient | MaxClient |
|---|---|---|---|
| `onDeviceUnbound(oldAddress)` | **推荐用于解绑/复位**：通知原表退出 + 登出并清本机目录（覆盖冷启动未启动场景） | **推荐用于解绑/复位**：通知原表退出 + 隔离旧授权并清理本机库（保留会话供下次扫码） | **推荐用于解绑/复位**：通知原表退出 + 注销并清理当前分区凭证 |
| `stop()` | 停止会话、登出并清库 | 无此方法 | 仅暂停断开，**保留**登录凭证 |
| `logout()` / `logOut()` | —（由 `stop()` 完成） | 主动登出 Telegram 账号 | 登出并清除凭证及防重记录 |
| `close()` | — | 永久关闭会话，**不可复用**；切勿在离开页面或解绑时调用 | 永久关闭实例，**不可复用**；切勿用来代替普通断开 |

### 4.3 标准代码示例：解绑设备（`clear`）与恢复出厂（`reset`）

```kotlin
private fun unbindAllChatApps(oldAddress: String): Completable {
    // 仅传入项目实际启用的客户端即可
    return Completable.mergeArrayDelayError(
        MyApplication.whatsApp.onDeviceUnbound(oldAddress),
        MyApplication.telegram.onDeviceUnbound(oldAddress),
        MyApplication.max.onDeviceUnbound(oldAddress),
    )
        .timeout(3, TimeUnit.SECONDS)
        .doOnError { Timber.w(it, "chat unbind did not finish cleanly") }
        .onErrorComplete()
}

// 场景 A：明确解绑设备
fun unbindDevice() {
    val connector = MyApplication.wearKit.connector
    val oldAddress = connector.getDevice()?.address ?: return

    // 先清除 App 本地保存的自动重连设备记录，避免解绑中途自动回连
    clearLocalSavedDevice(oldAddress)

    unbindAllChatApps(oldAddress)
        .andThen(Completable.defer { connector.clear(true).timeout(5, TimeUnit.SECONDS) })
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(
            { /* 解绑完成 */ },
            {
                // clear 超时或失败时兜底关闭连接
                connector.close()
            },
        )
}

// 场景 B：设备恢复出厂设置
fun factoryResetDevice() {
    val connector = MyApplication.wearKit.connector
    val oldAddress = connector.getDevice()?.address ?: return

    clearLocalSavedDevice(oldAddress)

    unbindAllChatApps(oldAddress)
        .andThen(MyApplication.wearKit.deviceAbility.reset())
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(
            { connector.close() },
            { /* 复位失败提示 */ },
        )
}
```

> - 即使调用 `onDeviceUnbound(oldAddress)` 时手表已离线或超时，各客户端仍会落盘解绑标记并在本地清理凭证，防止重启后重新认领旧授权；下次同表重连时会重新核对状态。
> - 完整示例可参考 IMKit 仓库中的 `sample/.../device/DeviceConnectActivity.kt`。

---

<a id="5-stt-audio"></a>

## 5. 语音转文字与音频处理

手表侧的语音转文字（STT）和音频前处理统一配置在 `wearKit.chatAppAbility` 上，**WhatsApp、Telegram、MAX 共用同一份配置**。

<a id="5-1-stt"></a>

### 5.1 配置语音识别器（`setSpeechRecognizer`）

WearKit 默认使用 `SystemSpeechRecognizer`，但它依赖 Android 13（API 33）起才提供的音频注入能力与系统语音服务，在 Android 12 及以下或无系统语音服务的机型上会直接报 `UnsupportedOperationException`。**正式上线前建议显式安装离线识别器或链式识别器**：

```kotlin
import com.topstep.imkit.offlinestt.whisper.WhisperSpeechRecognizer
import com.topstep.imkit.offlinestt.zipformer.ZipformerSpeechRecognizer
import com.topstep.wearkit.apis.ability.special.ChainedSpeechRecognizer

// 方案 1：仅中英文离线识别（体积小、速度快）
wearKit.chatAppAbility.setSpeechRecognizer(ZipformerSpeechRecognizer(applicationContext))

// 方案 2：中英文优先 Zipformer，其他语言或失败时回退 Whisper 多语言离线识别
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

- 离线模型在首次识别时从 APK `assets` 解压到应用私有目录并校验 SHA-256。
- 如需对接自研或第三方云端 ASR，实现 `WKSpeechRecognizer`（输入为 `16 kHz`、单声道、`16-bit` 有符号 PCM `ShortArray` 与 BCP 47 `languageTag`，返回 `Single<String>`）并传给 `setSpeechRecognizer`。

<a id="5-2-language-audio"></a>

### 5.2 识别语言与音频前处理

- **识别语言**：调用 `wearKit.chatAppAbility.setSpeechLanguage("zh-Hant-TW")` 设置 BCP 47 标签（传 `null` 跟随系统语言）。调用 `whatsApp.setAppLanguage(tag)` 或 `telegram.setAppLanguage(tag)` 时，也会同步更新此共享识别语言。
- **音频前处理（可选）**：通过 `wearKit.chatAppAbility.setAudioProcessor(processor)` 安装 `WKAudioProcessor`（例如降噪 / AGC）。回调入参为整段 `16 kHz` 单声道 `16-bit` PCM 及用途 `WKAudioPurpose`（`VOICE_MESSAGE` 或 `SPEECH_TO_TEXT`），需返回等长 PCM；若报错、超时或长度不匹配，SDK 会自动回退原始音频。

---

<a id="6-notification-gate"></a>

## 6. 官方通知栏镜像抑制（`WKChatAppNotificationGate`）

当 WhatsApp / Telegram / MAX 伴侣通道正在向手表推送消息时，如果宿主 App 同时开启了系统通知栏推送（`NotificationListenerService`），官方 App 弹出的手机通知也会被转发到手表，造成同一条消息重复提醒两次。

WearKit 在 `sdk-apis` 中提供统一的进程级门禁 `com.topstep.wearkit.apis.util.WKChatAppNotificationGate`，用于避免重复推送。

### 6.1 自动联动与覆盖范围

IMKit 三个客户端会在活跃投递状态变化时**自动更新** `WKChatAppNotificationGate`，在断连、登出、`stop()`、`close()` 或切换设备时自动解除抑制：

| 平台（`WKChatApp`） | 抑制的官方包名 | 自动开启条件 |
|---|---|---|
| `WKChatApp.WHATSAPP` | `com.whatsapp`、`com.whatsapp.w4b` | `WhatsAppPhase.CONNECTED` 且手表已连接并账号对齐（`watchAligned`） |
| `WKChatApp.TELEGRAM` | `org.telegram.messenger`、`org.telegram.messenger.web`、`org.thunderdog.challegram` | `Authorization.AUTHORIZED` 且 `ServiceConnection.READY` 且手表已连接并账号对齐（`aligned`） |
| `WKChatApp.MAX` | `ru.oneme.app` | `MaxPhone.READY` 且 `MaxWatch.CONFIRMED` |

以下 SDK 内置通知链路**已自动接入**，无需宿主写额外代码：
- **WearKit 统一通知接口**：`wearKit.notificationAbility.sendAppNotification(packageName, ...)` 命中抑制包名时直接静默完成，不下发到手表。
- **FitCloud / FlyWear 内置服务**：继承 `AbsNotificationListenerService`（含 `AbsNotificationListenerService2`）时，`onNotificationPosted` 入口自动跳过命中包名。

### 6.2 自研 `NotificationListenerService` 接入

如果宿主自行实现了 `NotificationListenerService` 且**未经过**上述内置链路（例如直调底层 `FcSDK.notificationAbility.sendAppNotification(@FcAppType, ...)` 或自有转发通道），只需在 `onNotificationPosted` 顶部增加一行判断：

```kotlin
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.topstep.wearkit.apis.util.WKChatAppNotificationGate

class MyNotificationListenerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val packageName = sbn?.packageName ?: return
        // 伴侣通道活跃投递期间跳过官方 App 通知镜像，避免手表重复提醒
        if (WKChatAppNotificationGate.shouldSuppress(packageName)) return

        // ... 其余通知解析与下发逻辑
    }
}
```

> `shouldSuppress(packageName)` 内部仅做一次 `@Volatile` 只读集合查询，**完全无锁**，不会影响高频通知回调性能。

### 6.3 监听抑制状态与公开 API

若通知设置页需要提示用户“某应用当前已由手表端接管通知”，或需要手动控制门禁，可使用 `WKChatAppNotificationGate` 的 5 个公开方法：

| 方法 | 说明 |
|---|---|
| `shouldSuppress(packageName: String?): Boolean` | 判断指定包名当前是否应跳过通知栏推送 |
| `isSuppressed(app: WKChatApp): Boolean` | 同步查询某个聊天应用当前是否处于抑制状态 |
| `observeSuppressedApps(): Observable<Set<WKChatApp>>` | 响应式监听当前被抑制的聊天应用集合（首次订阅立即回放） |
| `setSuppressed(app: WKChatApp, suppressed: Boolean)`<br>`setSuppressed(app: WKChatApp, suppressed: Boolean, owner: String)` | 开启或关闭指定应用的抑制（IMKit 各客户端实例自动使用独立 `owner` 维护，互不覆盖；外部也可按需手动控制） |
| `clear()` | 清空所有抑制状态（如宿主切换账号全量重置或单测清理） |

```kotlin
val disposable = WKChatAppNotificationGate.observeSuppressedApps()
    .observeOn(AndroidSchedulers.mainThread())
    .subscribe { suppressedApps ->
        val whatsappManaged = WKChatApp.WHATSAPP in suppressedApps
        // 更新通知设置页 UI 提示
    }
```

---

<a id="7-verify-faq"></a>

## 7. 验证与常见问题

**验证清单**

1. 依赖解析成功且 APK 中仅包含一份 `libgojni.so`（无旧版 `whatsapp-core` 残留）。
2. 连接支持聊天功能的 FitCloud 手表后，`wearKit.chatAppAbility.compat.isSupport(WKChatApp.*)` 返回 `true`。
3. 扫码登录成功，手表与手机状态对齐（WhatsApp `watchAligned == true`、Telegram `aligned == true`、MAX `watch == MaxWatch.CONFIRMED`）。
4. 双向验证文字、图片/贴纸、语音消息收发，以及手表端点击语音点播。
5. 手表发起语音转文字（重点在 Android 12 及以下机型验证已生效离线/自定义识别器）。
6. 开启系统消息通知推送时，验证已登录的聊天应用只通过手表聊天通道提醒一次，退出或断连后官方通知栏镜像自动恢复。
7. 验证普通蓝牙断开重连后聊天自动恢复，以及执行解绑/恢复出厂后手表端退出登录且本机旧凭证已清理。

**常见问题**

1. **解绑或恢复出厂后，手表上仍然显示已登录**：未在 `connector.clear()` / `deviceAbility.reset()` 前调用 `onDeviceUnbound(oldAddress)`；参考 [第 4.3 节](#4-lifecycle-unbind) 调整顺序。
2. **Android 12 及以下机型手表语音转文字一直失败**：未调用 `wearKit.chatAppAbility.setSpeechRecognizer(...)`，默认 `SystemSpeechRecognizer` 仅支持 Android 13+ 且依赖系统语音服务。
3. **退出设备页后 Telegram 收不到消息或无法重新扫码**：误在页面 `onDestroy()` 中调用了 `telegram.close()`。`TelegramClient` 应在 Application 级持有，离开页面只 dispose UI 订阅。
4. **打包时报类重复或 `libgojni.so` 冲突**：`whatsapp-client` 和 `max-client` 已共享 `chat-core`，移除旧的 `whatsapp-core` 依赖或本地重复 AAR。
5. **同时接 WhatsApp / Telegram / MAX 时互相干扰**：确认同一设备只用一种 Hold（全部用 `WearKit*Hold` 或全部用 `FcSDK*Hold`），不要混用。
6. **调用聊天功能报 `WKUnsupportedException` 或始终 `UNSUPPORTED`**：先确认已连接的是 FitCloud 设备且固件开启了对应平台能力位，可通过 `wearKit.chatAppAbility.compat.isSupport(WKChatApp.*)` 查询；连接初期能力位异步就绪时，Telegram 可调用 `refreshDeviceCapability()`。
7. **手表上同一条 WhatsApp / Telegram / MAX 消息提醒两次**：若宿主自建了 `NotificationListenerService` 且未经过 `wearKit.notificationAbility.sendAppNotification(...)` 或内置 `AbsNotificationListenerService`，请在 `onNotificationPosted` 入口调用 `WKChatAppNotificationGate.shouldSuppress(packageName)` 跳过（详见 [第 6 章](#6-notification-gate)）。

---

*以 android-sdk-imkit 公开 API、IMKit sample 与 WearKit `WKChatAppAbility` 实现为准。*
