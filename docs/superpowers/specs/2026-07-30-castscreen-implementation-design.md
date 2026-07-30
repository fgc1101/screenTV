# CastScreen 剩余组件实现设计

日期:2026-07-30
范围:把已实现的 DLNA 协议栈(SSDP/HTTP/SOAP/GENA)与业务核心(状态机/音量)装配为可运行的投屏接收端 App,补齐 6 项缺口。

## 1. 背景与现状

项目目标:Android TV 盒子上的极简 DLNA 投屏接收端,对标"乐播投屏"的简化版。

已实现(不在本设计范围):
- 协议栈:`SsdpServer` / `DmrHttpServer` / `MicroHttpServer` / `SoapParser` / `SoapXml` / `GenaSubscriptionManager` / `LastChangeNotifier`
- 业务核心:`RendererStateMachine` / `VolumeController` / `DidlParser`
- HTTP handler:`AvTransportHandler` / `RenderingControlHandler` / `ConnectionManagerHandler`
- 设备描述:`DeviceDescription.build()`
- App 壳:`CastApp`(持久化 uuid / deviceName)
- 资源:待机页/播放页 layout、drawable、strings、themes、AndroidManifest 中所有组件声明

待实现(本设计范围):
1. 三个 SCPD XML
2. `DlnaService` 前台服务装配
3. `BootReceiver`
4. 播放器三件套:`PlayerActivity` / `PlayerController` / `VideoTransformer`
5. `MainActivity` 待机页
6. README

## 2. 关键决策

| 决策点 | 选定方案 | 理由 |
|---|---|---|
| 旋转键映射 | 上下键旋转(上=+90°,下=-90°),无缩放模式切换 | 符合 TV 遥控习惯,简化交互 |
| 缩放策略 | 始终铺满裁剪(scale = max(screen/content)) | 满足需求"不留黑边、不显示不全" |
| 后台行为 | 用户 Back/Home 离开 PlayerActivity → 置 STOPPED | 符合 TV 投屏接收端默认预期 |
| 文档语言 | README 中文为主 | 受众为国内 TV 盒子开发者 |
| 进程模型 | 单进程,Activity 与 Service 通过 bindService 直取引用,不引 IPC Binder | 单进程场景 IPC 复杂度不必要 |
| AirPlay | 不做 | 需求文档是"或",DLNA 优先落地 |

## 3. 架构总览

```
CastApp (Application)
  └─ 持久化 uuid / deviceName

DlnaService (Foreground Service, specialUse type)
  ├─ WiFi: MulticastLock + WifiLock
  ├─ SsdpServer          (设备发现)
  ├─ DmrHttpServer
  │   ├─ DeviceDescription
  │   ├─ AvTransportHandler → RendererStateMachine
  │   ├─ RenderingControlHandler → VolumeController
  │   ├─ ConnectionManagerHandler
  │   └─ GenaSubscriptionManager + LastChangeNotifier
  ├─ RendererStateMachine  ← launchPlayerUi 回调
  └─ VolumeController

MainActivity (待机页)
  └─ bindService → 订阅 stateMachine 变化

PlayerActivity (UI)
  ├─ TextureView
  ├─ PlayerController (ExoPlayer 封装)
  └─ VideoTransformer (旋转/铺满裁剪)

BootReceiver → startForegroundService(DlnaService)
```

## 4. 组件设计

### 4.1 三个 SCPD XML

位置:`app/src/main/assets/`
- `scpd_avtransport.xml`
- `scpd_renderingcontrol.xml`
- `scpd_connectionmanager.xml`

要点:
- `<specVersion><major>1</major><minor>0</minor></specVersion>`
- 每个 service 必须包含 `<actionList>` 与 `<serviceStateTable>`
- 事件变量必须 `sendEvents="yes"`,与 `LastChangeNotifier`/`DeviceDescription` 中声明的变量一致
- AVT:TransportState/AVTransportURI/CurrentTrackURI/CurrentTrackDuration/CurrentMediaDuration/TransportStatus 等
- RCS:Volume(channel=Master)/Mute(channel=Master)/Presets
- CMS:SourceProtocolInfo/SinkProtocolInfo/CurrentConnectionIDs

`DmrHttpServer` 已经从 assets 读取这些文件,文件名与现有路径常量(`PATH_SCPD_*`)和 `scpd()` 函数读取的 `assetName` 对齐:
- `/scpd/AVTransport.xml` → `assets/scpd_avtransport.xml`
- `/scpd/RenderingControl.xml` → `assets/scpd_renderingcontrol.xml`
- `/scpd/ConnectionManager.xml` → `assets/scpd_connectionmanager.xml`

### 4.2 DlnaService

包名:`com.gc.castscreen.service.DlnaService`

字段(均为 public val,供 Binder 取用):
- `val stateMachine: RendererStateMachine`
- `val volume: VolumeController`
- `private val gena: GenaSubscriptionManager`
- `private val ssdp: SsdpServer`
- `private val http: DmrHttpServer`
- `private val multicastLock: WifiManager.MulticastLock`
- `private val wifiLock: WifiManager.WifiLock`

onCreate 顺序:
1. 取 `CastApp.instance.deviceUuid` / `deviceName`
2. `NetUtils.selectNetInfo()` 取本地网卡;失败记日志但不抛(等系统网络就绪后下次重试,本版接受手动重启)
3. 申请 `MulticastLock`(让 SSDP 组播可达)与 `WifiLock`(避免 WiFi 休眠)
4. 实例化 `stateMachine`(launchPlayerUi 回调 → `startActivity(PlayerActivity)`)
5. 实例化 `volume`,`onVolumeChanged` → `LastChangeNotifier.rcsEventBody` → `gena.notifySubscribers(KEY_RCS, ...)`
6. 实例化 `gena`,initialEventBodyProvider 按 serviceKey 返回对应初始事件体(AVT 当前 snapshot,RCS 当前音量,CMS sink 列表)
7. `stateMachine.addListener` → 状态变化触发 `LastChangeNotifier.avtEventBody` → `gena.notifySubscribers(KEY_AVT, ...)`
8. 实例化 3 个 handler、`DmrHttpServer`、`SsdpServer`,依次 start

onStartCommand:
- 调 `startForeground(NOTIF_ID, buildNotification(), FOREGROUND_SERVICE_TYPE_SPECIAL_USE)`
- 返回 `START_STICKY`(被杀后系统重启,保活 SSDP/HTTP socket)

通知:
- Channel ID `castservice`,importance LOW(无声)
- 内容:"投屏服务运行中,等待手机投屏"(已有 string)
- 不可滑动/取消

Binder:简单暴露自身引用
```kotlin
inner class LocalBinder : Binder() { fun service(): DlnaService = this@DlnaService }
override fun onBind(intent: Intent?) = LocalBinder()
```

onDestroy:
- 逆序 stop:SsdpServer → DmrHttpServer → GenaSubscriptionManager.clear
- 释放 WifiLock / MulticastLock

### 4.3 BootReceiver

包名:`com.gc.castscreen.boot.BootReceiver`

```kotlin
override fun onReceive(context: Context, intent: Intent) {
    if (intent.action in BOOT_ACTIONS) {
        val i = Intent(context, DlnaService::class.java)
        ContextCompat.startForegroundService(context, i)
    }
}
```

BOOT_ACTIONS:`BOOT_COMPLETED` / `QUICKBOOT_POWERON` / `com.htc.intent.action.QUICKBOOT_POWERON`

### 4.4 PlayerController

包名:`com.gc.castscreen.player.PlayerController`

构造: `PlayerController(context: Context, stateMachine: RendererStateMachine)`

字段:
- `player: ExoPlayer`
- `mainHandler: Handler`
- `progressRunnable: Runnable`(500ms 心跳)

API:
- `fun setSource(uri: String)` → `player.setMediaItem(MediaItem.fromUri(uri)); prepare()`
- `fun play()` / `fun pause()` / `fun seekTo(ms: Long)` / `fun stop()` / `fun release()`
- `fun setSurface(surface: Surface)` → `player.setVideoSurface(surface)`

Player.Listener:
- `onPlaybackStateChanged(state)` → 映射到 TransportState(IDLE/ENDED → STOPPED,BUFFERING → TRANSITIONING,READY → 由 playWhenReady 决定)
- `onIsPlayingChanged(isPlaying)` → isPlaying true 时 PLAYING,false 时 PAUSED_PLAYBACK(只在 READY 时)
- `onPlayerError(error)` → 记录 + updateFromPlayer(STOPPED)

AnalyticsListener / 心跳:
- `mainHandler.postDelayed(progressRunnable, 500)`:每次取 `player.currentPosition` / `player.duration` → `stateMachine.updateProgress(pos, dur)`
- 在 setSource 时启动,release 时移除

缓冲指示:UI 回调接口
```kotlin
interface UiListener {
    fun onBuffering(visible: Boolean)
    fun onError(message: String)
}
var uiListener: UiListener? = null
```
由 PlayerActivity 在 onBufferingStateChanged 内转 `progressBuffering.visibility = if (visible) VISIBLE else GONE`。

### 4.5 VideoTransformer

包名:`com.gc.castscreen.player.VideoTransformer`

纯算法对象,无 Android 依赖部分抽出便于测试:

```kotlin
object VideoTransformer {
    /** 旋转角度归一化到 [0, 360) */
    fun normalize(deg: Int): Int

    /**
     * 计算"始终铺满裁剪"的变换矩阵。
     * @param rotation 0/90/180/270
     * @param videoW 视频原始宽
     * @param videoH 视频原始高
     * @param viewW TextureView 显示宽
     * @param viewH TextureView 显示高
     * @return 4x4 等价 Matrix(实际用 android.graphics.Matrix)
     */
    fun computeTransform(rotation: Int, videoW: Float, videoH: Float, viewW: Float, viewH: Float): Matrix
}
```

算法:
1. 视频中心点为 (videoW/2, videoH/2)
2. 缩放因子:
   - rotation ∈ {0, 180}: `scale = max(viewW / videoW, viewH / videoH)`
   - rotation ∈ {90, 270}: 旋转后视频的"逻辑宽"=videoH,"逻辑高"=videoW,要让逻辑边贴屏幕:`scale = max(viewW / videoH, viewH / videoW)`
3. Matrix 操作:
   ```
   matrix.reset()
   matrix.setTranslate(videoW/2, videoH/2)   // 移到原点为视频中心
   matrix.postRotate(rotation.toFloat())     // 旋转
   matrix.postScale(scale, scale)            // 缩放
   matrix.postTranslate(-videoW/2, -videoH/2) // 平移回去
   ```
4. TextureView 用 `setTransform(matrix)`,不调整 view 自身尺寸(match_parent)

测试断言:
- 0°, 视频 16:9, 屏幕 16:9 → scale = 1,无黑边
- 90°, 视频 16:9, 屏幕 16:9 → scale = max(16/9, 16/9) = 16/9 ≈ 1.78,视频短边(原 9)贴满屏幕高(16),长边(原 16)变 16·16/9 ≈ 28.4,左右各裁 6.2 单位
- 0°, 视频 4:3, 屏幕 16:9 → scale = max(16/4, 9/3) = 4,视频缩成 16×12,上下各裁 1.5 单位

### 4.6 PlayerActivity

包名:`com.gc.castscreen.player.PlayerActivity`

onCreate:
1. setContentView(activity_player)
2. 绑定 DlnaService:`bindService(Intent(this, DlnaService::class.java), conn, BIND_AUTO_CREATE)`
3. ServiceConnection:onServiceConnected → 拿 `stateMachine` → 注册 `PlayerCommands`(`onPlayerAttached`)
4. 在 PlayerCommands 各回调里转调 PlayerController
5. 从 `stateMachine.snapshot()` 读 `uri`,若非空则 `controller.setSource(uri); controller.play()`
6. TextureView.setSurfaceTextureListener:available 时 `controller.setSurface(Surface(st))` + 触发首次 transform 重算
7. 添加 `Player.Listener` 用于缓冲指示 + OSD 更新

按键处理(dispatchKeyEvent 或 onKeyDown):
- `KEYCODE_DPAD_UP` → rotation += 90;应用 transform;tvOsd 显示"已旋转 N°",postDelayed 2s 隐藏
- `KEYCODE_DPAD_DOWN` → rotation -= 90;同上
- `KEYCODE_DPAD_CENTER` / `KEYCODE_OK` → if isPlaying pause() else play()
- `KEYCODE_BACK` → finish()

生命周期:
- `onStop`:用户离开(Back/Home)
  - `stateMachine.onPlayerDetached(commands)` → 状态机置 STOPPED → GENA 通知手机端
  - `controller.release()`
  - `unbindService(conn)`
  - `finish()`(确保下次投屏是新 Activity 实例)
- `onDestroy`:保险再 release

OSD 显示(tvOsd):旋转角度、暂停状态短暂显示(2s)

### 4.7 MainActivity 待机页

包名:`com.gc.castscreen.ui.MainActivity`

onCreate:
1. setContentView(activity_main)
2. `startForegroundService(Intent(this, DlnaService::class.java))`(幂等,Service onCreate 内置 running 标志)
3. `bindService` 拿到 Service 引用
4. 取 stateMachine,addListener 监听状态

填充数据:
- `tvDeviceName.text = CastApp.instance.deviceName`
- `tvIp.text = "IP: ${NetUtils.selectNetInfo()?.address?.hostAddress ?: "未连接网络"}"`
- `dotStatus` 根据 SSDP 启动成功显示绿点

状态切换:
- `state == NO_MEDIA_PRESENT || state == STOPPED` → `tvWaiting.text = "等待投屏…"`
- 有 URI 且不在 STOPPED → `tvWaiting.text = "正在投屏: $title"`

## 5. 数据流(以 SetAVTransportURI 为例)

```
手机 App → SSDP M-SEARCH → SsdpServer 应答 LOCATION
手机 App → GET /description.xml → DeviceDescription.build()
手机 App → GET /scpd/AVTransport.xml → assets/scpd_avtransport.xml
手机 App → POST /control/AVTransport (SetAVTransportURI)
  → DmrHttpServer.handleControl
  → SoapParser.parse → AvTransportHandler.handle
  → RendererStateMachine.setAvTransportUri()
       ├─ state ← TRANSITIONING, currentUri ← uri
       ├─ notifyChanged() → LastChangeNotifier.avtEventBody → gena.notifySubscribers(AVT)
       └─ dispatchToPlayer(startUiIfAbsent=true)
              ├─ playerCommands == null → launchPlayerUi() → startActivity(PlayerActivity)
              │   PlayerActivity onCreate → bindService → onPlayerAttached(commands)
              │   → 读 snapshot.uri → controller.setSource(uri).play()
              └─ playerCommands != null → commands.onSetSource(uri)
PlayerController → ExoPlayer.Listener → stateMachine.updateFromPlayer(PLAYING)
  → notifyChanged → LastChangeNotifier → gena.notifySubscribers(AVT) (TransportState=PLAYING)
```

## 6. YAGNI 简化

- 删除 strings.xml 里 `scale_mode_stretch`/`scale_mode_fit`/`scale_mode_crop` 三条(不再支持切换)
- 不引入 IPC Binder 抽象,Service 直接暴露自身引用
- 不做 AirPlay,不做媒体元数据缓存,不做播放列表 UI
- 不做设备名自定义 UI(沿用 CastApp 默认生成逻辑)

## 7. 验证策略

- 编译:`./gradlew :app:assembleDebug` 通过
- 单元测试:VideoTransformer 算法,`app/src/test/java/`,覆盖 0/90/180/270 × 多种宽高比组合
- 真机集成(由用户完成):
  - 手机 B站/抖音/腾讯/爱奇艺 App 投屏到本设备
  - 验证发现 → 起播 → 暂停/恢复 → 上下旋转 → Seek → Stop 全链路
  - 验证多 App 顺序投屏(切换源不崩溃)
  - 验证投屏中按 Back 返回待机页 → 手机端按钮变为"继续播放"

## 8. 已知限制

- AirPlay 不支持(iOS 用户暂不可用)
- 旋转仅 90° 步进(不支持任意角度)
- 待机页无设备名修改入口(需重新安装 App 才能重置随机名)
- WiFi 切换/网络断开后 SSDP/HTTP 需重启 Service 才能恢复(本版不监听网络变化)
