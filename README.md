# 极简投屏 (CastScreen)

Android TV 盒子上的 DLNA 投屏接收端 (DMR)。对标「乐播投屏」的极简版本,只做核心投屏:手机端在 B 站、抖音、腾讯视频、爱奇艺等 App 中点击「投屏 / TV」按钮,选中本设备即可投屏到电视。

**当前版本:v1.0.0** · [下载 APK](https://github.com/fgc1101/screenTV/releases/tag/v1.0.0)

## 特性

- 纯自研 DLNA/UPnP 协议栈:SSDP 发现 + 设备/服务描述 + SOAP 控制 + GENA 事件
- 标准 MediaRenderer:1 设备 + AVTransport / RenderingControl / ConnectionManager 三服务
- 兼容主流 App:B 站、抖音、腾讯视频、爱奇艺(依赖各家 SDK 实际行为已逐项兼容)
- 极简待机页 + 全屏播放页,遥控器 D-pad 直接旋转画面
- 前台服务保活:开机自启,网络抖动后服务仍在线
- 横屏 / 竖屏视频均正确显示(等比适配 contain,无变形)
- 单进程,无 IPC Binder 开销;无第三方投屏 SDK 依赖

## 协议栈实现

| 层 | 文件 | 说明 |
|---|---|---|
| SSDP | `core/ssdp/SsdpServer.kt` | 监听 239.255.255.250:1900,应答 M-SEARCH,周期 alive 通告 |
| HTTP | `core/http/MicroHttpServer.kt` | 自研 HTTP/1.1,支持 SUBSCRIBE/UNSUBSCRIBE 方法 |
| 路由 | `core/http/DmrHttpServer.kt` | 描述 / SCPD / SOAP 控制 / GENA 订阅统一分发 |
| 描述 | `core/http/DeviceDescription.kt` + `assets/scpd_*.xml` | 根设备描述与三服务 SCPD |
| SOAP | `core/soap/*` | 宽容解析 + AVT/RCS/CMS handler |
| GENA | `core/gena/*` | 订阅管理 + LastChange 双重转义事件构造 |
| 业务 | `service/RendererStateMachine.kt`、`service/VolumeController.kt` | 单一状态源,驱动 GENA 事件 |
| 播放 | `player/*` | ExoPlayer 封装 + 旋转 / 等比适配算法 |

## 安装

### 方式一:下载已构建的 APK

到 [Releases 页面](https://github.com/fgc1101/screenTV/releases) 下载 `app-debug.apk`,通过 adb 推送到 TV 盒子:

```bash
adb install -r app-debug.apk
```

> 注:v1.0.0 提供 debug 构建(`debuggable=true`,未签名 release)。可正常安装使用,适合早期测试分发。后续版本会切到签名 release。

### 方式二:自己构建

需要 JDK 17 与 Android SDK 36。Media3 必须锁在 1.8.x(1.9.0 起 minSdk 23,本项目 minSdk 21)。

```bash
./gradlew :app:assembleDebug
# 输出:app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

启动后在 Android TV 桌面从应用列表点「极简投屏」即可。

## 使用

1. 启动 App → 待机页显示设备名与 IP,服务自动后台运行
2. 手机与 TV 接入同一 WiFi
3. 手机端 B 站 / 抖音 / 腾讯 / 爱奇艺 → 点击「投屏」 → 选择本设备
4. 画面自动起播;遥控器 D-pad 上下键旋转画面,中心键暂停 / 恢复,Back 退出
5. 手机端关闭投屏(发 Stop)→ TV 自动退回待机页,不停留在最后一帧

## 键位说明

| 键 | 行为 |
|---|---|
| D-pad 上 | 顺时针旋转 90° |
| D-pad 下 | 逆时针旋转 90° |
| D-pad 中心 / OK | 暂停 / 恢复 |
| Back | 退出播放(通知手机端「已停止」) |

## 视频显示策略

**等比适配 contain**:视频经旋转后,短边贴满屏幕对应边,长边方向居中留黑边。不变形、不裁剪。

| 视频类型 | TV(16:9)上的显示 |
|---|---|
| 横屏 16:9 | 正好铺满,无黑边 |
| 横屏 4:3 | 水平居中,左右各一条窄黑边 |
| 竖屏 9:16(抖音 / 快手直播流) | 居中显示,左右大黑边 |
| 竖屏 9:16 + 旋转 90° | 完美铺满,无黑边 |

## 已知限制

- 不支持 AirPlay(暂只做 DLNA)
- 旋转仅 90° 步进,不支持任意角度
- WiFi 切换或网络断开后,SSDP/HTTP 需重启 App 才能恢复(本版不监听网络变化)
- 设备名随机生成,UI 中暂无修改入口
- v1.0.0 APK 为 debug 构建,未做混淆与签名裁剪

## 架构

```
CastApp (Application, 持久化 uuid/deviceName)
   │
   ▼
DlnaService (前台服务, foregroundServiceType=specialUse)
   ├─ SsdpServer            设备发现
   ├─ DmrHttpServer
   │   ├─ DeviceDescription  设备描述
   │   ├─ AVT/RCS/CMS Handler
   │   └─ GenaSubscriptionManager + LastChangeNotifier
   ├─ RendererStateMachine   唯一状态源,launchPlayerUi 回调
   └─ VolumeController       音量/静音
        │
        ▼ startActivity
PlayerActivity (UI)
   ├─ TextureView
   ├─ PlayerController (ExoPlayer 封装)
   └─ VideoTransformer (旋转 / 等比适配)

MainActivity (待机页, 绑定到 DlnaService)
BootReceiver → startForegroundService(DlnaService)
```

## 开发

```bash
# 单元测试(VideoMath 纯算法)
./gradlew :app:testDebugUnitTest

# Debug APK
./gradlew :app:assembleDebug
```

设计文档见 `docs/superpowers/specs/`,实现计划见 `docs/superpowers/plans/`。

## License

私有项目,保留所有权利。
