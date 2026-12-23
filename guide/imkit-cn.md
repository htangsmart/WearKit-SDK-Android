# IMKit SDK Android 接入指南

> IMKit（`com.topstep.imkit`）是独立于 WearKit 的手表即时通讯客户端库，负责将手表与 WhatsApp / Telegram / MAX 云端桥接。设备侧通信与语音转文字统一走 WearKit 的 `chatAppAbility`（`WKChatAppAbility`），当前在 **FitCloud** 平台（`WKDeviceType.FIT_CLOUD` / `FcSDK`）上实现。

---

<a id="1-about-imkit"></a>

## 1. IMKit 说明

```
手表固件 ⇄ WearKit chatAppAbility ⇄ IMKit ChatManager ⇄ WhatsApp / Telegram / MAX 云端
```

按需引入以下模块：

| 模块（`com.topstep.imkit:*`） | 公开入口 | 说明 |
|---|---|---|
| `whatsapp-client` | `WhatsAppChat` | WhatsApp 聊天平台 |
| `telegram-client` | `TelegramChat`、`TelegramConfig` | Telegram 聊天平台 |
| `max-client` | `MaxChat` | MAX 聊天平台 |
| `offlinestt-zipformer` | `ZipformerSpeechRecognizer` | 可选，中英文离线语音转文字（推荐用于手表语音转文字） |
| `offlinestt-whisper` | `WhisperSpeechRecognizer` | 可选，多语言离线语音转文字 |

> - 引入某个平台模块 **不代表**每只手表都支持该平台。连接后以 `chatManager.getCapability(WKChatApp.WHATSAPP / TELEGRAM / MAX)`（或 `wearKit.chatAppAbility.compat.isSupport(...)`）为准。
> - **搭配 WearKit 或 FcSDK**：使用 `WKWearKit` 时传 `ChatManager.Builder(application, wearKit)`；仅直连 `FcSDK` 时传 `ChatManager.Builder(application, FcSDKChatWatchHold(fcSdk))`（由宿主提供 FitCloud 依赖）。**不要**对同一设备混用两者。

---

<a id="2-quick-integration"></a>

## 2. 快速集成

> - 支持 Kotlin 与 Java（Java 8 及以上，带默认参数的方法均已标注 `@JvmOverloads`）。
> - IMKit `minSdk` 为 **21**；与 WearKit 联用时沿用 [WearKit 接入指南 · 第 2 章](wearkit-cn.md#2-quick-integration) 的 `minSdk`、Timber 与 `RxJavaPlugins` 初始化要求。
> - `ChatManager` 应在 **Application 级初始化一次并长期持有**，页面仅订阅状态并在销毁时 `dispose()`。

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

```kotlin
dependencies {
    val imkitVersion = "2.1.0-SNAPSHOT"
    val offlineSttVersion = "2.1.0-SNAPSHOT" // 离线语音识别版本与聊天客户端独立管理

    // 按需选择一个或多个聊天平台
    implementation("com.topstep.imkit:whatsapp-client:$imkitVersion")
    implementation("com.topstep.imkit:telegram-client:$imkitVersion")
    implementation("com.topstep.imkit:max-client:$imkitVersion")

    // 可选：离线语音转文字（手表语音转文字推荐至少接入一款）
    implementation("com.topstep.imkit:offlinestt-zipformer:$offlineSttVersion")
    // implementation("com.topstep.imkit:offlinestt-whisper:$offlineSttVersion")
}
```

> 若采用本地离线 AAR 集成，除各平台 AAR 外需一并引入 `chat-base` AAR（Maven 接入自动传递）。

<a id="2-3-permissions"></a>

### 2.3 权限与清单

- **网络权限**：宿主需声明 `android.permission.INTERNET`。
- **蓝牙权限**：按 [WearKit 接入指南 · 2.7 权限](wearkit-cn.md#2-7-permission) 声明并动态申请蓝牙运行时权限。
- **通知权限（可选）**：`whatsapp-client` 已内置保活前台服务所需清单声明；Android 13+ 如需通知栏显示同步状态，可按需申请 `POST_NOTIFICATIONS`。
- **语音转文字**：手表录音来自蓝牙通道，**不需要**申请手机麦克风 `RECORD_AUDIO` 权限。

<a id="2-4-init"></a>

### 2.4 Application 级初始化

在 `Application.onCreate()` 初始化一次 `ChatManager` 并注册所需平台，后续连接监听、能力刷新、系统语言同步与两步验证弹窗均自动生效。

Kotlin 示例：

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
            // 直连 FcSDK 时改为：ChatManager.Builder(this, FcSDKChatWatchHold(fcSdk))
            .speechRecognizer(ZipformerSpeechRecognizer(this))
            // .userId(currentLoggedInUserId())       // 多用户 App 传入当前用户 ID（未登录传 null）；单用户可不传
            // .language(null)                        // 默认跟随系统语言；应用内自定义语言可传 BCP-47 标签
            // .suppressOfficialNotifications(false)  // 默认 false，详见第 6 章
            // .authorizationUi(true)                 // 默认 true，Telegram / MAX 共用内置前台弹窗
            // .foregroundActivity(currentActivity)   // 可选：仅在 Activity 已 onResume 后延迟初始化（如同意隐私协议后）时传入
            .register(WhatsAppChat())
            .register(MaxChat())

        // 仅在配置了宿主自己的 Telegram API 凭据时注册
        if (YOUR_TELEGRAM_API_ID > 0 && YOUR_TELEGRAM_API_HASH.isNotBlank()) {
            builder.register(
                TelegramChat(
                    TelegramConfig(
                        apiId = YOUR_TELEGRAM_API_ID,         // 宿主自行向 Telegram 申请
                        apiHash = YOUR_TELEGRAM_API_HASH,     // 32 位十六进制字符串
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

Java 示例：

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

### 2.5 常用控制时机与页面联动

初始化后，正常调用 `wearKit.connector.connect(...)` 即可自动工作；宿主只需在以下场景调用对应控制方法：

| 场景 | 调用方法 | 说明 |
|---|---|---|
| **登录 / 切换宿主账号** | `chatManager.setUserId(userId)` | 按用户隔离数据并保留旧账号凭证 |
| **退出宿主账号** | `chatManager.setUserId(null)` | 停止同步（如需同时清除聊天登录凭证，先调 `logout()`） |
| **展示聊天状态** | `chatManager.observeStates()` 或 `observeState(app)` | 离开页面只 `dispose()` UI 订阅，不要调用 `close()` |
| **暂停 / 恢复聊天** | `chatManager.setPaused(true / false)` 或 `setPaused(app, paused)` | 保留登录凭证，重启 App 后保持暂停状态 |
| **应用内切换语言** | `chatManager.setLanguage("zh-Hant-TW")` | 同步语音识别与聊天语言；传 `null` 恢复跟随系统 |
| **解绑 / 恢复出厂** | 拆链前先订阅 `chatManager.unbound(oldAddress)` | 详见 [第 4 章](#4-lifecycle-unbind) |

设备页（`DeviceConnectActivity`）最小示例：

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
                    // 渲染各平台 phase / accountName / watchAligned / error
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

**登录方式**：WhatsApp、Telegram、MAX 均由**手表端发起扫码**。连上手表后在手表打开对应应用请求登录，手机官方 App 扫码后即自动完成对齐并开始双向收发。

---

<a id="3-clients"></a>

## 3. 统一总管与各平台说明

<a id="3-0-common-lifecycle"></a>

### 3.0 统一总管与状态模型（`ChatManager` & `ChatState`）

包名：`com.topstep.imkit.chat.base`

- **`ChatManager.Builder` 配置项**：

| 方法 | 默认值 | 说明 |
|---|---|---|
| `Builder(application, wearKit)` | — | 配合 `WKWearKit` 初始化 |
| `Builder(application, hold)` | — | 配合 `FcSDKChatWatchHold(fcSdk)` 或自定义 `ChatWatchHold` 初始化 |
| `register(platform: ChatPlatform)` | — | 按需注册 `WhatsAppChat()`、`TelegramChat(...)`、`MaxChat()`（重复注册同一平台抛 `IllegalArgumentException`） |
| `speechRecognizer(recognizer: WKSpeechRecognizer)` | — | 设置手表语音转文字识别器 |
| `userId(userId: String?)` | `"default"` | 初始宿主用户标识；多用户未登录时传 `null` |
| `language(languageTag: String?)` | `null` | 初始语言覆盖；`null` 跟随系统语言 |
| `suppressOfficialNotifications(suppress: Boolean)` | `false` | 是否开启官方通知栏镜像抑制，详见 [第 6 章](#6-notification-gate) |
| `authorizationUi(enabled: Boolean)` | `true` | 是否启用内置前台两步验证 / 手表退出确认弹窗 |
| `foregroundActivity(activity: Activity?)` | `null` | 可选；在 `Activity` 已 `onResume` 后延迟初始化（如同意隐私协议或登录后）时传入当前页面，仅保留弱引用，常规在 `Application.onCreate()` 初始化无需调用 |

- **`ChatManager` 公开方法**（`Completable` 均在订阅后生效，勿在主线程阻塞等待）：

| 方法 | 说明 |
|---|---|
| `setUserId(userId: String?)` / `getUserId(): String?` | 切换或读取当前宿主用户（传 `null` 停止同步） |
| `setPaused(paused: Boolean)` / `setPaused(app: WKChatApp, paused: Boolean)` | 全局或按单平台暂停 / 恢复（保留授权并持久化） |
| `isPaused(): Boolean` / `isPaused(app: WKChatApp): Boolean` | 查询当前是否暂停 |
| `setLanguage(languageTag: String?)` | 指定应用内 BCP 47 语言；传 `null` 恢复跟随系统 |
| `unbound(address: String): Completable` | 解绑 / 恢复出厂拆链前调用，详见 [第 4 章](#4-lifecycle-unbind) |
| `logout(): Completable` / `logout(app: WKChatApp): Completable` | 退出全部或指定平台聊天账号并清除本地凭证（不解绑手表） |
| `getState(app: WKChatApp): ChatState` | 读取指定平台当前状态（未注册返回 `ChatPhase.STOPPED`） |
| `observeState(app: WKChatApp, replay: Boolean = true): Observable<ChatState>` | 订阅指定平台状态流（`replay = false` 仅接收后续变化） |
| `observeStates(): Observable<Map<WKChatApp, ChatState>>` | 一次订阅全部已注册平台的最新状态映射 |
| `getCapability(app: WKChatApp): ChatCapability` | 查询手表能力：`UNKNOWN`、`SUPPORTED`、`UNSUPPORTED` |
| `submitPassword(app: WKChatApp, password: String): Completable` | 关闭内置弹窗（`authorizationUi(false)`）时提交两步验证密码 |
| `cancelLogin(app: WKChatApp): Completable` | 关闭内置弹窗时取消当前登录轮次 |
| `confirmWatchLogout(app: WKChatApp, confirm: Boolean): Completable` | 关闭内置弹窗时响应手表退出确认请求 |
| `closeAsync(): Completable` / `close()` | 永久释放 `ChatManager`（保留凭证，关闭后不可复用；应用级单例一般无需调用） |

- **统一状态模型**：
  - `ChatState`：`app`、`phase`、`accountName`、`watchAligned`、`watchLogoutConfirmationRequired`、`error`、`reason`、`updatedAt`。
  - `ChatPhase`：`STOPPED`、`PAUSED`、`UNSUPPORTED`、`UNLINKED`、`WAITING_FOR_SCAN`、`PASSWORD_REQUIRED`、`CHECKING_PASSWORD`、`CONNECTING`、`CONNECTED`、`RECONNECTING`、`ERROR`。
  - `ChatError`：`PASSWORD_REJECTED`、`LOGIN_FAILED`、`CORE_UNAVAILABLE`、`STORE_BUSY`、`CLEANUP_REQUIRED`、`REVOKED`、`STORAGE`、`UNKNOWN`。

---

<a id="3-1-whatsapp"></a>

### 3.1 WhatsApp（`WhatsAppChat`）

包名：`com.topstep.imkit.whatsapp.client`

```kotlin
builder.register(WhatsAppChat())
```

- 全程由手表发起扫码登录，无需手机端输入密码或额外界面。
- 普通蓝牙断开或重启后重连同一手表会自动恢复，无需重新扫码。

---

<a id="3-2-telegram"></a>

### 3.2 Telegram（`TelegramChat` & `TelegramConfig`）

包名：`com.topstep.imkit.telegram.client`

需通过 `TelegramConfig(apiId, apiHash, applicationVersion)` 提供宿主向 Telegram 官方申请的凭据（`apiId > 0`、`apiHash` 为 32 位十六进制字符串、`applicationVersion` 非空）；未配置有效凭据时不要注册：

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

- **默认内置弹窗（`authorizationUi(true)`）**：遇到两步验证密码或手表发起退出确认时，自动在当前前台页面弹出对话框，宿主页面无需额外代码。
- **自定义弹窗（`authorizationUi(false)`）**：监听 `observeState(WKChatApp.TELEGRAM)` 中的 `phase == ChatPhase.PASSWORD_REQUIRED`（密码错误时 `error == ChatError.PASSWORD_REJECTED`）及 `watchLogoutConfirmationRequired == true`，调用 `submitPassword` / `cancelLogin` / `confirmWatchLogout`。

---

<a id="3-3-max"></a>

### 3.3 MAX（`MaxChat`）

包名：`com.topstep.imkit.max.client`

```kotlin
builder.register(MaxChat())
```

- 与 WhatsApp / Telegram 一致，统一由手表发起扫码登录，无需单独的手机扫码页。
- 开启两步验证的账号默认复用内置前台密码弹窗；关闭内置弹窗时监听 `phase == ChatPhase.PASSWORD_REQUIRED` 并调用 `submitPassword(WKChatApp.MAX, password)` / `cancelLogin(WKChatApp.MAX)`。
- 手表离线恢复出厂或退出后，重连会自动回到未登录态，用户在手表端直接重新扫码即可。

---

<a id="4-lifecycle-unbind"></a>

## 4. 设备生命周期与解绑必读（重要）

**WearKit 与 IMKit 之间无反向依赖**：调用 `wearKit.connector.clear(...)`、`close()` 或 `deviceAbility.reset()` 时，WearKit **不会**自动通知 IMKit。

明确解绑或恢复出厂时，**必须**在拆链前先订阅 `chatManager.unbound(oldAddress)`，确保手表在连接存活期间收到退出通知并清理本地凭证。

### 4.1 场景与调用对照表

| 业务场景 | IMKit 处理 | WearKit 处理 | 说明 |
|---|---|---|---|
| **普通蓝牙断开 / 离开页面 / 自动重连** | 无需调用 | `disconnect()`（或不做处理） | 保留授权，同表重连自动恢复 |
| **暂停 / 恢复聊天** | `chatManager.setPaused(true / false)` | 不影响连接 | 保留凭证并持久化暂停状态 |
| **明确解绑设备** | 1. 订阅 `chatManager.unbound(oldAddress)` | 2. 执行 `wearKit.connector.clear(removeBond)` | 解绑后继续复用 `ChatManager`，**不要调用 `close()`** |
| **设备恢复出厂** | 1. 订阅 `chatManager.unbound(oldAddress)` | 2. 执行 `wearKit.deviceAbility.reset()`，完成后 `close()` | 必须先调 `unbound(oldAddress)` |
| **未解绑直接连接另一台手表** | 无需调用 | `connect(newAddress)` | 自动按设备隔离，旧表凭证不受影响 |
| **切换 / 退出宿主账号** | 保留凭证：`chatManager.setUserId(newUserIdOrNull)`<br>清除凭证：先 `chatManager.logout()` 再 `setUserId(null)` | 按业务决定 | 按 `userId` 隔离；未连手表时 `logout()` 也会清除当前用户本地凭证 |

### 4.2 退出与释放类 API 对照

| 方法 | 作用 | 是否保留凭证 | 之后是否继续复用 | 适用场景 |
|---|---|---|---|---|
| `setPaused(true)` | 暂停全部或指定平台 | 保留 | 继续复用（`setPaused(false)` 恢复） | 临时关闭手表聊天 |
| `logout()` / `logout(app)` | 退出聊天账号并清除本地凭证（在线对齐时会同步通知手表） | 清除 | 继续复用（可重新扫码） | 主动退出聊天账号、注销 App 账号 |
| `unbound(oldAddress)` | 通知原手表退出并清理该设备的本地授权（离线也可调用） | 清除 | 继续复用 | 明确解绑设备、恢复出厂设置 |
| `close()` / `closeAsync()` | 永久释放 `ChatManager` | 保留 | 不可复用 | 进程或测试销毁；**切勿在离开页面或解绑后调用** |

### 4.3 标准代码示例：解绑（`clear`）与恢复出厂（`reset`）

```kotlin
// 场景 A：明确解绑设备
fun unbindDevice(oldAddress: String) {
    val connector = MyApplication.wearKit.connector
    clearLocalSavedDevice(oldAddress)

    MyApplication.chatManager.unbound(oldAddress)
        .observeOn(AndroidSchedulers.mainThread())
        .andThen(Completable.defer { connector.clear(true).timeout(5, TimeUnit.SECONDS) })
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(
            { /* 解绑完成 */ },
            { connector.close() },
        )
}

// 场景 B：设备恢复出厂设置
fun factoryResetDevice(oldAddress: String) {
    val connector = MyApplication.wearKit.connector
    clearLocalSavedDevice(oldAddress)

    MyApplication.chatManager.unbound(oldAddress)
        .observeOn(AndroidSchedulers.mainThread())
        .andThen(MyApplication.wearKit.deviceAbility.reset())
        .observeOn(AndroidSchedulers.mainThread())
        .subscribe(
            { connector.close() },
            { /* 复位失败提示 */ },
        )
}
```

> - `unbound(oldAddress)` 最多前台等待 **3 秒**即完成，不会阻断后续 `connector.clear()` / `reset()`；未收尾的清理会在后台或下次启动时自动完成。
> - 仅当 `oldAddress` 为空、`ChatManager` 已关闭或本地写入失败时才会返回错误。

---

<a id="5-stt-audio"></a>

## 5. 语音转文字与音频处理

手表侧的语音转文字（STT）与音频前处理由 WhatsApp、Telegram、MAX 共用。

<a id="5-1-stt"></a>

### 5.1 配置语音识别器（`speechRecognizer`）

WearKit 默认使用 `SystemSpeechRecognizer`，在 Android 12 及以下或无系统语音服务的机型上会报 `UnsupportedOperationException`。**正式上线前建议在 `ChatManager.Builder` 中显式配置离线识别器或链式识别器**：

```kotlin
import com.topstep.imkit.offlinestt.whisper.WhisperSpeechRecognizer
import com.topstep.imkit.offlinestt.zipformer.ZipformerSpeechRecognizer
import com.topstep.wearkit.apis.ability.special.ChainedSpeechRecognizer

// 方案 1：仅中英文离线识别（体积小、速度快）
val recognizer = ZipformerSpeechRecognizer(applicationContext)

// 方案 2：中英文优先 Zipformer，其他语言或失败时回退 Whisper 多语言离线识别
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

- 如需对接自研或第三方云端 ASR，实现 `WKSpeechRecognizer`（输入为 `16 kHz` 单声道 `16-bit` 有符号 PCM `ShortArray` 与 BCP 47 `languageTag`，返回 `Single<String>`）并传给 `.speechRecognizer(...)`。

<a id="5-2-language-audio"></a>

### 5.2 识别语言与音频前处理

- **语言设置**：默认自动跟随系统语言；应用内手动切语言时调用 `chatManager.setLanguage("zh-Hant-TW")` 一次同步语音识别与所有已注册平台，传 `null` 恢复跟随系统。
- **音频前处理（可选）**：通过 `wearKit.chatAppAbility.setAudioProcessor(processor)` 安装 `WKAudioProcessor`（例如降噪 / AGC）。回调入参为整段 `16 kHz` 单声道 `16-bit` PCM 及 `WKAudioPurpose`（`VOICE_MESSAGE` 或 `SPEECH_TO_TEXT`），需返回等长 PCM；出错、超时或长度不匹配时自动回退原始音频。

---

<a id="6-notification-gate"></a>

## 6. 官方通知栏镜像抑制（`WKChatAppNotificationGate`）

当伴侣通道正在向手表推送消息时，如果宿主同时开启了系统通知栏推送（`NotificationListenerService`），官方 App 的手机通知也会被转发到手表导致重复提醒。WearKit 提供 `com.topstep.wearkit.apis.util.WKChatAppNotificationGate` 用于避免重复推送。

### 6.1 自动联动与开启条件

> **默认关闭**：只有当宿主能够确认官方 App 账号归属与手表聊天通道一致时，再在构建 `ChatManager` 时开启：
>
> ```kotlin
> ChatManager.Builder(application, wearKit)
>     .suppressOfficialNotifications(true)
>     // .register(...)
>     .build()
> ```

开启后，以下包名在对应平台处于 `ChatPhase.CONNECTED` 且 `watchAligned == true` 时自动抑制，断连、暂停、登出或关闭时自动解除：

| 平台（`WKChatApp`） | 抑制的官方包名 |
|---|---|
| `WKChatApp.WHATSAPP` | `com.whatsapp`、`com.whatsapp.w4b` |
| `WKChatApp.TELEGRAM` | `org.telegram.messenger`、`org.telegram.messenger.web`、`org.thunderdog.challegram` |
| `WKChatApp.MAX` | `ru.oneme.app` |

以下 SDK 内置通知链路已自动生效，无需额外代码：
- `wearKit.notificationAbility.sendAppNotification(packageName, ...)`
- 继承 `AbsNotificationListenerService` / `AbsNotificationListenerService2`

### 6.2 自研 `NotificationListenerService` 接入

若宿主自研了通知监听且未经过上述内置链路，在 `onNotificationPosted` 顶部加一行判断即可：

```kotlin
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.topstep.wearkit.apis.util.WKChatAppNotificationGate

class MyNotificationListenerService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val packageName = sbn?.packageName ?: return
        if (WKChatAppNotificationGate.shouldSuppress(packageName)) return
        // ... 其余通知解析与下发逻辑
    }
}
```

### 6.3 监听抑制状态与公开 API

| 方法 | 说明 |
|---|---|
| `shouldSuppress(packageName: String?): Boolean` | 判断指定包名当前是否应跳过通知栏推送 |
| `isSuppressed(app: WKChatApp): Boolean` | 同步查询某个平台当前是否处于抑制状态 |
| `observeSuppressedApps(): Observable<Set<WKChatApp>>` | 监听当前被抑制的平台集合（首次订阅立即回放） |
| `setSuppressed(app: WKChatApp, suppressed: Boolean)`<br>`setSuppressed(app: WKChatApp, suppressed: Boolean, owner: String)` | 手动开启或关闭指定平台的抑制 |
| `clear()` | 清空所有抑制状态 |

```kotlin
val disposable = WKChatAppNotificationGate.observeSuppressedApps()
    .observeOn(AndroidSchedulers.mainThread())
    .subscribe { suppressedApps ->
        val whatsappManaged = WKChatApp.WHATSAPP in suppressedApps
    }
```

---

<a id="7-verify-faq"></a>

## 7. 验证与常见问题

**验证清单**

1. 在 `Application.onCreate()` 初始化 `ChatManager`，连接支持聊天的 FitCloud 手表后 `chatManager.getCapability(WKChatApp.*)` 返回 `ChatCapability.SUPPORTED`。
2. 在手表端发起扫码登录成功，状态达到 `ChatPhase.CONNECTED` 且 `watchAligned == true`；开启两步验证的 Telegram / MAX 账号可在前台自动弹出密码框。
3. 双向验证文字、图片/贴纸、语音收发、手表端语音点播及语音转文字（重点核验 Android 12 及以下离线/自定义识别器）。
4. 验证 `setPaused(true / false)` 保留授权且冷启动保持暂停，普通蓝牙断连重连自动恢复。
5. 若开启 `suppressOfficialNotifications(true)`，验证消息不重复提醒且退出/断连后通知镜像恢复。
6. 验证 `unbound` → `clear` / `reset` 后手表退出登录且重新绑定扫码正常。

**常见问题**

1. **解绑或恢复出厂后，手表上仍然显示已登录**：未在 `connector.clear()` / `deviceAbility.reset()` 前订阅 `chatManager.unbound(oldAddress)`，请参考 [4.3 节](#4-lifecycle-unbind)。
2. **Android 12 及以下手表语音转文字失败**：未通过 `ChatManager.Builder.speechRecognizer(...)` 配置离线或自定义识别器。
3. **切换 App 内语言后转写或占位文案语言未生效**：请调用 `chatManager.setLanguage(tag)`（传 `null` 恢复跟随系统）。
4. **退出设备页后收不到消息或无法扫码**：误在页面 `onDestroy()` 或解绑后调用了 `chatManager.close()`，离开页面只应 dispose UI 订阅。
5. **Telegram / MAX 两步验证密码框不显示**：确认未设置 `authorizationUi(false)`；常规应在 `Application.onCreate()` 中初始化，若在某个 `Activity` 已 `onResume` 后才延迟构建 `ChatManager`（如同意隐私协议后），请在 `Builder` 中传入 `.foregroundActivity(currentActivity)`。
6. **手表离线恢复出厂后 MAX 能否直接重扫**：可以，重连后会自动回到未登录态，在手表端再次扫码即可。
7. **构建时报类或原生库冲突**：移除旧版 `whatsapp-core`、`sdk-whatsapp` / `sdk-telegram` 或重复本地 AAR。
8. **多平台互相干扰**：确认整个进程对同一设备只创建一个 `ChatManager`，不要混用 `WKWearKit` 与 `FcSDKChatWatchHold`。
9. **`getCapability(app)` 返回 `UNSUPPORTED` 或 `UNKNOWN`**：确认已连接支持对应平台的 FitCloud 固件；刚连上时短暂返回 `UNKNOWN` 属正常，设备信息就绪后会自动更新。
10. **手表上同一条消息提醒两次**：确认构建时已开启 `.suppressOfficialNotifications(true)`；自研 `NotificationListenerService` 需在入口调用 `WKChatAppNotificationGate.shouldSuppress(packageName)`（见 [第 6 章](#6-notification-gate)）。

---

*以 android-sdk-imkit 公开 API、IMKit sample 与 WearKit `WKChatAppAbility` 实现为准。*
