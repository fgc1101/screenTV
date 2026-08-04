# 极简投屏 (CastScreen)

Android TV 盒子上的 DLNA 投屏接收端。对标"乐播投屏"的极简版本,只做核心投屏:手机端在 B站、抖音、腾讯视频、爱奇艺等 App 中点击「投屏 / TV」按钮,选中本设备即可投屏到电视。

## 特性

- 纯自研 DLNA/UPnP 协议栈:SSDP 发现 + 设备/服务描述 + SOAP 控制 + GENA 事件
- 标准 MediaRenderer:1 设备 + AVTransport/RenderingControl/ConnectionManager 三服务
- 兼容主流 App:B站、抖音、腾讯视频、爱奇艺(依赖各家 SDK 实际行为已逐项兼容)
- 极简待机页 + 全屏播放页,遥控器 D-pad 直接旋转画面
- 前台服务保活:开机自启,网络抖动后服务仍在线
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
| 播放 | `player/*` | ExoPlayer 封装 + 旋转/铺满裁剪算法 |

## 构建

需要 JDK 17 与 Android SDK 35。Media3 必须锁在 1.8.x(1.9.0 起 minSdk 23,本项目 minSdk 21)。

```bash
./gradlew :app:assembleDebug
# 输出:app/build/outputs/apk/debug/app-debug.apk
```

## 安装到 TV 盒子

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

或在 Android TV 桌面从应用列表启动「极简投屏」。

## 使用

1. 启动 App → 待机页显示设备名与 IP,服务自动后台运行
2. 手机与 TV 接入同一 WiFi
3. 手机端 B站 / 抖音 / 腾讯 / 爱奇艺 → 点击「投屏」 → 选择本设备
4. 画面自动起播;遥控器 D-pad 上下键旋转画面,中心键暂停/恢复,Back 退出

## 键位说明

| 键 | 行为 |
|---|---|
| D-pad 上 | 顺时针旋转 90° |
| D-pad 下 | 逆时针旋转 90° |
| D-pad 中心 / OK | 暂停 / 恢复 |
| Back | 退出播放(通知手机端「已停止」) |

画面始终以「铺满裁剪」策略显示:旋转后视频短边贴屏幕,长边溢出部分被裁掉,既不留黑边也不显示不全。

## 已知限制

- 不支持 AirPlay(暂只做 DLNA)
- 旋转仅 90° 步进,不支持任意角度
- WiFi 切换或网络断开后,SSDP/HTTP 需重启 App 才能恢复(本版不监听网络变化)
- 设备名随机生成,UI 中暂无修改入口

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
   └─ VideoTransformer (旋转/铺满裁剪)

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
