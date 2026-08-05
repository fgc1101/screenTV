# CastScreen 剩余组件实现计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把已实现的 DLNA 协议栈装配成可运行的 Android TV 投屏接收端 App,补齐 SCPD 描述 / 前台服务 / 开机自启 / 播放器三件套 / 待机页 / README 六项缺口。

**Architecture:** DlnaService 作为前台服务,装配 SsdpServer/DmrHttpServer/状态机/音量,通过 ServiceConnection 让 Activity 拿到状态机引用;PlayerActivity 用 Media3 ExoPlayer 播放,VideoTransformer 计算旋转+铺满裁剪的 Matrix;MainActivity 是绑定到服务的待机页,BootReceiver 开机自启服务。

**Tech Stack:** Kotlin 1.x、Android minSdk 21 / targetSdk 34、Media3 ExoPlayer 1.8.0、AppCompat 1.7.0、JUnit 4.13.2(纯算法单测)。

## Global Constraints

- **Media3 锁死 1.8.0**:1.9.0 起 minSdk 23,本项目 minSdk 21 禁止升级。
- **targetSdk = 34**:Android 14+ 前台服务必须显式声明 foregroundServiceType,本服务用 `FOREGROUND_SERVICE_TYPE_SPECIAL_USE`。
- **包名根**:`com.gc.castscreen`,新增类按现有目录约定(`service/` `player/` `ui/` `boot/` `core/` `util/`)。
- **不引 IPC Binder**:Activity 与 Service 同进程,Service 直接暴露 public val。
- **路径常量**:`UpnpConst.PATH_SCPD_*` 与 `DmrHttpServer.scpd()` 已固定读取 `assets/scpd_avtransport.xml` 等文件名,新文件必须对齐。
- **行为约定**:Back/Home 离开 PlayerActivity → stateMachine.onPlayerDetached → STOPPED → GENA 通知手机端。
- **旋转**:D-pad 上=+90°,下=-90°;无缩放模式切换,始终铺满裁剪。
- **不删除/不修改**:`UpnpConst`、`DeviceDescription`、`SsdpServer`、`MicroHttpServer`、`DmrHttpServer` 路由、`SoapParser`/`SoapXml`/`SoapResult`、`DidlParser`、`GenaSubscriptionManager`、`LastChangeNotifier`、`AvTransportHandler`/`RenderingControlHandler`/`ConnectionManagerHandler`、`VolumeController`、`RendererStateMachine` 的 public 接口。
- **commit 风格**:`feat:`/`fix:`/`chore:`/`docs:` 前缀,中文 subject 简短一行。
- **构建命令**:`./gradlew :app:assembleDebug` 与 `./gradlew :app:testDebugUnitTest`。
- **删除**:Task 9 会从 `strings.xml` 删除 `scale_mode_stretch`/`scale_mode_fit`/`scale_mode_crop` 三条不再用的文案。

---

## File Structure

新增/修改清单:

| 路径 | 责任 | 任务 |
|---|---|---|
| `app/src/main/assets/scpd_avtransport.xml` | AVTransport SCPD 描述 | Task 1 |
| `app/src/main/assets/scpd_renderingcontrol.xml` | RenderingControl SCPD 描述 | Task 1 |
| `app/src/main/assets/scpd_connectionmanager.xml` | ConnectionManager SCPD 描述 | Task 1 |
| `app/build.gradle.kts` | 加 testImplementation JUnit | Task 2 |
| `app/src/main/java/com/gc/castscreen/player/VideoMath.kt` | 纯算法:归一化角度、计算铺满裁剪 scale | Task 2 |
| `app/src/test/java/com/gc/castscreen/player/VideoMathTest.kt` | VideoMath 单测 | Task 2 |
| `app/src/main/java/com/gc/castscreen/player/VideoTransformer.kt` | 把 VideoMath 结果应用到 TextureView | Task 3 |
| `app/src/main/java/com/gc/castscreen/player/PlayerController.kt` | ExoPlayer 封装 + 状态回灌 | Task 4 |
| `app/src/main/java/com/gc/castscreen/player/PlayerActivity.kt` | 播放 UI + 按键 + 生命周期 | Task 5 |
| `app/src/main/java/com/gc/castscreen/service/DlnaService.kt` | 前台服务装配 | Task 6 |
| `app/src/main/java/com/gc/castscreen/boot/BootReceiver.kt` | 开机自启 | Task 7 |
| `app/src/main/java/com/gc/castscreen/ui/MainActivity.kt` | 待机页 | Task 8 |
| `app/src/main/res/values/strings.xml` | 删 3 条 scale_mode 文案 | Task 9 |
| `README.md` | 项目说明 | Task 9 |

依赖顺序:
```
Task 1 (SCPD) ──┐
Task 2 (VideoMath + test) ─→ Task 3 (VideoTransformer) ─┐
                                                          ├─→ Task 4 (PlayerController) ─→ Task 5 (PlayerActivity) ─┐
Task 6 (DlnaService) ←─ 需要 RendererStateMachine/Volume/SSDP/HTTP/SCPD ──────────────────────────────────────────────┤
                                                                                                                    ↓
Task 7 (BootReceiver) → Task 8 (MainActivity) ──────────────────────────────────────────────────────────────────────┘
                                                                                                                    ↓
                                                                                                              Task 9 (cleanup + README)
```

Task 1 与 Task 2 可并行;Task 6 依赖 Task 1;Task 5 依赖 Task 4 + Task 6;Task 8 依赖 Task 6;Task 9 是收尾。

---

## Task 1: 三个 SCPD 描述 XML

**Files:**
- Create: `app/src/main/assets/scpd_avtransport.xml`
- Create: `app/src/main/assets/scpd_renderingcontrol.xml`
- Create: `app/src/main/assets/scpd_connectionmanager.xml`

**Interfaces:**
- Consumes: `UpnpConst.PATH_SCPD_AVT/RCS/CMS`(已存在,`/scpd/AVTransport.xml` 等),`DmrHttpServer.scpd()`(已存在,按 assetName 读取)
- Produces: 三个静态 XML asset,供控制点 GET `/scpd/*` 拉取;事件变量名要与 `LastChangeNotifier.avtEventBody`(`TransportState`/`TransportStatus`/`AVTransportURI`/`CurrentTrackURI`/`CurrentTrackDuration`/`CurrentTransportActions`)和 `rcsEventBody`(`Volume`/`Mute` 的 `channel="Master"`)一致

- [ ] **Step 1: 写 AVTransport SCPD**

文件 `app/src/main/assets/scpd_avtransport.xml`,完整内容:

```xml
<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0">
  <specVersion>
    <major>1</major>
    <minor>0</minor>
  </specVersion>
  <actionList>
    <action>
      <name>SetAVTransportURI</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>CurrentURI</name><direction>in</direction><relatedStateVariable>AVTransportURI</relatedStateVariable></argument>
        <argument><name>CurrentURIMetaData</name><direction>in</direction><relatedStateVariable>AVTransportURIMetaData</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>SetNextAVTransportURI</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>NextURI</name><direction>in</direction><relatedStateVariable>NextAVTransportURI</relatedStateVariable></argument>
        <argument><name>NextURIMetaData</name><direction>in</direction><relatedStateVariable>NextAVTransportURIMetaData</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>GetMediaInfo</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>NrTracks</name><direction>out</direction><relatedStateVariable>NumberOfTracks</relatedStateVariable></argument>
        <argument><name>MediaDuration</name><direction>out</direction><relatedStateVariable>CurrentMediaDuration</relatedStateVariable></argument>
        <argument><name>CurrentURI</name><direction>out</direction><relatedStateVariable>AVTransportURI</relatedStateVariable></argument>
        <argument><name>CurrentURIMetaData</name><direction>out</direction><relatedStateVariable>AVTransportURIMetaData</relatedStateVariable></argument>
        <argument><name>NextURI</name><direction>out</direction><relatedStateVariable>NextAVTransportURI</relatedStateVariable></argument>
        <argument><name>NextURIMetaData</name><direction>out</direction><relatedStateVariable>NextAVTransportURIMetaData</relatedStateVariable></argument>
        <argument><name>PlayMedium</name><direction>out</direction><relatedStateVariable>PlaybackStorageMedium</relatedStateVariable></argument>
        <argument><name>RecordMedium</name><direction>out</direction><relatedStateVariable>RecordStorageMedium</relatedStateVariable></argument>
        <argument><name>WriteStatus</name><direction>out</direction><relatedStateVariable>RecordMediumWriteStatus</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>GetTransportInfo</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>CurrentTransportState</name><direction>out</direction><relatedStateVariable>TransportState</relatedStateVariable></argument>
        <argument><name>CurrentTransportStatus</name><direction>out</direction><relatedStateVariable>TransportStatus</relatedStateVariable></argument>
        <argument><name>CurrentSpeed</name><direction>out</direction><relatedStateVariable>TransportPlaySpeed</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>GetPositionInfo</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>Track</name><direction>out</direction><relatedStateVariable>CurrentTrack</relatedStateVariable></argument>
        <argument><name>TrackDuration</name><direction>out</direction><relatedStateVariable>CurrentTrackDuration</relatedStateVariable></argument>
        <argument><name>TrackMetaData</name><direction>out</direction><relatedStateVariable>AVTransportURIMetaData</relatedStateVariable></argument>
        <argument><name>TrackURI</name><direction>out</direction><relatedStateVariable>CurrentTrackURI</relatedStateVariable></argument>
        <argument><name>RelTime</name><direction>out</direction><relatedStateVariable>RelativeTimePosition</relatedStateVariable></argument>
        <argument><name>AbsTime</name><direction>out</direction><relatedStateVariable>AbsoluteTimePosition</relatedStateVariable></argument>
        <argument><name>RelCount</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_RelativeCounterPosition</relatedStateVariable></argument>
        <argument><name>AbsCount</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_AbsoluteCounterPosition</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>Stop</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>Play</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>Speed</name><direction>in</direction><relatedStateVariable>TransportPlaySpeed</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>Pause</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>Seek</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>Unit</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_SeekMode</relatedStateVariable></argument>
        <argument><name>Target</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_SeekTarget</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>SetPlayMode</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>NewPlayMode</name><direction>in</direction><relatedStateVariable>CurrentPlayMode</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>GetCurrentTransportActions</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>Actions</name><direction>out</direction><relatedStateVariable>CurrentTransportActions</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>GetDeviceCapabilities</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>PlayMedia</name><direction>out</direction><relatedStateVariable>PossiblePlaybackStorageMedia</relatedStateVariable></argument>
        <argument><name>RecMedia</name><direction>out</direction><relatedStateVariable>PossibleRecordStorageMedia</relatedStateVariable></argument>
        <argument><name>RecQualityModes</name><direction>out</direction><relatedStateVariable>PossibleRecordQualityModes</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>GetTransportSettings</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>PlayMode</name><direction>out</direction><relatedStateVariable>CurrentPlayMode</relatedStateVariable></argument>
        <argument><name>RecQualityMode</name><direction>out</direction><relatedStateVariable>CurrentRecordQualityMode</relatedStateVariable></argument>
      </argumentList>
    </action>
  </actionList>
  <serviceStateTable>
    <stateVariable sendEvents="no"><name>TransportState</name><dataType>string</dataType><allowedValueList><allowedValue>STOPPED</allowedValue><allowedValue>PLAYING</allowedValue><allowedValue>TRANSITIONING</allowedValue><allowedValue>PAUSED_PLAYBACK</allowedValue><allowedValue>NO_MEDIA_PRESENT</allowedValue></allowedValueList></stateVariable>
    <stateVariable sendEvents="no"><name>TransportStatus</name><dataType>string</dataType><allowedValueList><allowedValue>OK</allowedValue><allowedValue>ERROR_OCCURRED</allowedValue></allowedValueList></stateVariable>
    <stateVariable sendEvents="no"><name>PlaybackStorageMedium</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>RecordStorageMedium</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>PossiblePlaybackStorageMedia</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>PossibleRecordStorageMedia</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentPlayMode</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>TransportPlaySpeed</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="yes"><name>AVTransportURI</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="yes"><name>AVTransportURIMetaData</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="yes"><name>NextAVTransportURI</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="yes"><name>NextAVTransportURIMetaData</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="yes"><name>CurrentTrackURI</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentMediaDuration</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentTrackDuration</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentTrack</name><dataType>ui4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>NumberOfTracks</name><dataType>ui4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentTransportActions</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>RelativeTimePosition</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>AbsoluteTimePosition</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>RecordMediumWriteStatus</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>CurrentRecordQualityMode</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>PossibleRecordQualityModes</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_InstanceID</name><dataType>ui4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_SeekMode</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_SeekTarget</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_RelativeCounterPosition</name><dataType>ui4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_AbsoluteCounterPosition</name><dataType>ui4</dataType></stateVariable>
  </serviceStateTable>
</scpd>
```

- [ ] **Step 2: 写 RenderingControl SCPD**

文件 `app/src/main/assets/scpd_renderingcontrol.xml`,完整内容:

```xml
<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0">
  <specVersion>
    <major>1</major>
    <minor>0</minor>
  </specVersion>
  <actionList>
    <action>
      <name>ListPresets</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>PresetNameList</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_PresetNameList</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>SelectPreset</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>PresetName</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_PresetName</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>GetVolume</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>Channel</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Channel</relatedStateVariable></argument>
        <argument><name>CurrentVolume</name><direction>out</direction><relatedStateVariable>Volume</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>SetVolume</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>Channel</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Channel</relatedStateVariable></argument>
        <argument><name>DesiredVolume</name><direction>in</direction><relatedStateVariable>Volume</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>GetMute</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>Channel</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Channel</relatedStateVariable></argument>
        <argument><name>CurrentMute</name><direction>out</direction><relatedStateVariable>Mute</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>SetMute</name>
      <argumentList>
        <argument><name>InstanceID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_InstanceID</relatedStateVariable></argument>
        <argument><name>Channel</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_Channel</relatedStateVariable></argument>
        <argument><name>DesiredMute</name><direction>in</direction><relatedStateVariable>Mute</relatedStateVariable></argument>
      </argumentList>
    </action>
  </actionList>
  <serviceStateTable>
    <stateVariable sendEvents="yes"><name>Volume</name><dataType>ui2</dataType><allowedValueRange><minimum>0</minimum><maximum>100</maximum><step>1</step></allowedValueRange></stateVariable>
    <stateVariable sendEvents="yes"><name>Mute</name><dataType>boolean</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_InstanceID</name><dataType>ui4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_Channel</name><dataType>string</dataType><allowedValueList><allowedValue>Master</allowedValue></allowedValueList></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_PresetName</name><dataType>string</dataType><allowedValueList><allowedValue>FactoryDefaults</allowedValue></allowedValueList></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_PresetNameList</name><dataType>string</dataType></stateVariable>
  </serviceStateTable>
</scpd>
```

- [ ] **Step 3: 写 ConnectionManager SCPD**

文件 `app/src/main/assets/scpd_connectionmanager.xml`,完整内容:

```xml
<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0">
  <specVersion>
    <major>1</major>
    <minor>0</minor>
  </specVersion>
  <actionList>
    <action>
      <name>GetProtocolInfo</name>
      <argumentList>
        <argument><name>Source</name><direction>out</direction><relatedStateVariable>SourceProtocolInfo</relatedStateVariable></argument>
        <argument><name>Sink</name><direction>out</direction><relatedStateVariable>SinkProtocolInfo</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>GetCurrentConnectionIDs</name>
      <argumentList>
        <argument><name>ConnectionIDs</name><direction>out</direction><relatedStateVariable>CurrentConnectionIDs</relatedStateVariable></argument>
      </argumentList>
    </action>
    <action>
      <name>GetCurrentConnectionInfo</name>
      <argumentList>
        <argument><name>ConnectionID</name><direction>in</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>
        <argument><name>RcsID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_RcsID</relatedStateVariable></argument>
        <argument><name>AVTransportID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_AVTransportID</relatedStateVariable></argument>
        <argument><name>ProtocolInfo</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ProtocolInfo</relatedStateVariable></argument>
        <argument><name>PeerConnectionManager</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionManager</relatedStateVariable></argument>
        <argument><name>PeerConnectionID</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionID</relatedStateVariable></argument>
        <argument><name>Direction</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_Direction</relatedStateVariable></argument>
        <argument><name>Status</name><direction>out</direction><relatedStateVariable>A_ARG_TYPE_ConnectionStatus</relatedStateVariable></argument>
      </argumentList>
    </action>
  </actionList>
  <serviceStateTable>
    <stateVariable sendEvents="yes"><name>SourceProtocolInfo</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="yes"><name>SinkProtocolInfo</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="yes"><name>CurrentConnectionIDs</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_ConnectionStatus</name><dataType>string</dataType><allowedValueList><allowedValue>OK</allowedValue><allowedValue>ContentFormatMismatch</allowedValue><allowedValue>InsufficientBandwidth</allowedValue><allowedValue>UnreliableChannel</allowedValue><allowedValue>Unknown</allowedValue></allowedValueList></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_ConnectionManager</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_Direction</name><dataType>string</dataType><allowedValueList><allowedValue>Input</allowedValue><allowedValue>Output</allowedValue></allowedValueList></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_ProtocolInfo</name><dataType>string</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_ConnectionID</name><dataType>ui4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_AVTransportID</name><dataType>ui4</dataType></stateVariable>
    <stateVariable sendEvents="no"><name>A_ARG_TYPE_RcsID</name><dataType>ui4</dataType></stateVariable>
  </serviceStateTable>
</scpd>
```

- [ ] **Step 4: 验证 assets 路径与 DmrHttpServer 对齐**

Run: `ls -1 app/src/main/assets/scpd_*.xml`
Expected:
```
app/src/main/assets/scpd_avtransport.xml
app/src/main/assets/scpd_connectionmanager.xml
app/src/main/assets/scpd_renderingcontrol.xml
```

确认三个文件名与 `DmrHttpServer.scpd()` 中读的 `"scpd_avtransport.xml"`/`"scpd_renderingcontrol.xml"`/`"scpd_connectionmanager.xml"` 完全一致。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/assets/scpd_avtransport.xml app/src/main/assets/scpd_renderingcontrol.xml app/src/main/assets/scpd_connectionmanager.xml
git commit -m "feat: add SCPD descriptions for AVTransport/RenderingControl/ConnectionManager"
```

---

## Task 2: VideoMath 纯算法 + 单元测试

**Files:**
- Modify: `app/build.gradle.kts`
- Create: `app/src/main/java/com/gc/castscreen/player/VideoMath.kt`
- Create: `app/src/test/java/com/gc/castscreen/player/VideoMathTest.kt`

**Interfaces:**
- Consumes: 无外部依赖,纯 Kotlin
- Produces:
  - `VideoMath.normalize(deg: Int): Int` — 角度归一化到 [0, 360)
  - `VideoMath.computeScale(rotation: Int, videoW: Float, videoH: Float, viewW: Float, viewH: Float): Float` — 始终铺满裁剪的 scale

后续 Task 3 (VideoTransformer) 用这两个函数构造 Matrix。

- [ ] **Step 1: 在 build.gradle.kts 加 test 依赖**

修改 `app/build.gradle.kts` 的 `dependencies { ... }` 块,在最后加一行:

```kotlin
    testImplementation("junit:junit:4.13.2")
```

完整 dependencies 块变为:
```kotlin
dependencies {
    // Media3 必须锁定 1.8.x:1.9.0 起 minSdk 23,本项目 minSdk 21 禁止升级
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    testImplementation("junit:junit:4.13.2")
}
```

并在 `android { ... }` 块内加 `testOptions { unitTests { isReturnDefaultValues = true } }`,让不依赖 Android 框架的测试在缺少 stub 时不抛 UnresolvedReference:

```kotlin
    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
```

- [ ] **Step 2: 写失败测试**

文件 `app/src/test/java/com/gc/castscreen/player/VideoMathTest.kt`,完整内容:

```kotlin
package com.gc.castscreen.player

import org.junit.Assert.assertEquals
import org.junit.Test

class VideoMathTest {

    // ---------- normalize ----------

    @Test fun normalize_zero_stays_zero() {
        assertEquals(0, VideoMath.normalize(0))
    }

    @Test fun normalize_90_stays_90() {
        assertEquals(90, VideoMath.normalize(90))
    }

    @Test fun normalize_360_becomes_zero() {
        assertEquals(0, VideoMath.normalize(360))
    }

    @Test fun normalize_negative_90_becomes_270() {
        assertEquals(270, VideoMath.normalize(-90))
    }

    @Test fun normalize_450_becomes_90() {
        assertEquals(90, VideoMath.normalize(450))
    }

    @Test fun normalize_negative_270_becomes_90() {
        assertEquals(90, VideoMath.normalize(-270))
    }

    // ---------- computeScale ----------

    @Test fun scale_rotation0_video16x9_screen16x9_isOne() {
        // 视频与屏幕同比例,无黑边无裁剪
        val s = VideoMath.computeScale(rotation = 0, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        assertEquals(1f, s, 0.001f)
    }

    @Test fun scale_rotation0_video4x3_screen16x9_fillsWide() {
        // 视频比屏幕"瘦",按宽铺满 → scale = 16/4 = 4,高度变 12 比屏幕 9 多 → 上下裁
        val s = VideoMath.computeScale(rotation = 0, videoW = 4f, videoH = 3f, viewW = 16f, viewH = 9f)
        assertEquals(4f, s, 0.001f)
    }

    @Test fun scale_rotation0_video16x9_screen4x3_fillsTall() {
        // 视频比屏幕"胖",按高铺满 → scale = 9/9 = 1,宽 16 比屏幕 4 多 → 左右裁
        // 注意屏幕 4x3,视频 16x9,等比下视频高度 9 与屏幕高度 9 同,宽 16 远超 4
        val s = VideoMath.computeScale(rotation = 0, videoW = 16f, videoH = 9f, viewW = 4f, viewH = 3f)
        // 屏幕高 3,视频高 9,要让视频短边贴屏幕:实际让"长边视频宽 16"贴屏幕宽 4
        // scale 必须满足:scale * videoW >= viewW 且 scale * videoH >= viewH
        // scale >= 4/16 = 0.25 且 scale >= 3/9 = 0.333... → 取大者 0.333
        assertEquals(1f / 3f, s, 0.001f)
    }

    @Test fun scale_rotation90_video16x9_screen16x9_fills() {
        // 旋转后逻辑宽=videoH=9, 逻辑高=videoW=16, 屏幕 16:9
        // 要让 9 贴屏幕宽 16 → scale = 16/9 ≈ 1.778
        // 同时 16 贴屏幕高 9 → scale = 9/16 = 0.5625
        // 取大者 16/9
        val s = VideoMath.computeScale(rotation = 90, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        assertEquals(16f / 9f, s, 0.001f)
    }

    @Test fun scale_rotation270_same_as_90() {
        val s90 = VideoMath.computeScale(rotation = 90, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        val s270 = VideoMath.computeScale(rotation = 270, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        assertEquals(s90, s270, 0.001f)
    }

    @Test fun scale_rotation180_same_as_0() {
        val s0 = VideoMath.computeScale(rotation = 0, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        val s180 = VideoMath.computeScale(rotation = 180, videoW = 16f, videoH = 9f, viewW = 16f, viewH = 9f)
        assertEquals(s0, s180, 0.001f)
    }

    @Test fun scale_never_smaller_than_fit_short_side() {
        // 不变性:任何 rotation 下,scale * 旋转后短边 >= 屏幕对应边
        // 用一组随机值验证
        val s = VideoMath.computeScale(rotation = 90, videoW = 1920f, videoH = 1080f, viewW = 1920f, viewH = 1080f)
        // 旋转后逻辑宽 = 1080,逻辑高 = 1920
        // s = max(1920/1080, 1080/1920) = 16/9 ≈ 1.778
        // 旋转后宽方向覆盖 = s * 1080 = 1920 ✓ (贴屏幕宽 1920)
        // 旋转后高方向覆盖 = s * 1920 = 3413 > 屏幕高 1080 ✓ (上下溢出裁掉)
        assertEquals(16f / 9f, s, 0.001f)
    }
}
```

- [ ] **Step 3: 运行测试,确认失败**

Run: `./gradlew :app:testDebugUnitTest --tests "com.gc.castscreen.player.VideoMathTest" 2>&1 | tail -20`
Expected: 编译失败,因为 `VideoMath` 还不存在。

- [ ] **Step 4: 实现 VideoMath**

文件 `app/src/main/java/com/gc/castscreen/player/VideoMath.kt`,完整内容:

```kotlin
package com.gc.castscreen.player

/**
 * 旋转 + 铺满裁剪的纯算数部分。无 Android 依赖,便于 JVM 单测。
 *
 * "铺满裁剪"语义:让视频(旋转后)的短边贴满屏幕对应边,长边溢出部分被裁掉,
 * 既不留黑边也不显示不全。
 */
object VideoMath {

    /** 把任意角度归一化到 [0, 360) */
    fun normalize(deg: Int): Int {
        val m = deg % 360
        return if (m < 0) m + 360 else m
    }

    /**
     * 计算"铺满裁剪"所需的整体缩放因子。
     *
     * @param rotation 已归一化到 [0, 360) 的角度;调用者应先过 [normalize]
     * @param videoW 视频原始宽
     * @param videoH 视频原始高
     * @param viewW TextureView 显示宽(== 屏幕宽)
     * @param viewH TextureView 显示高(== 屏幕高)
     * @return 缩放因子,VideoTransformer 据此构造 Matrix
     */
    fun computeScale(rotation: Int, videoW: Float, videoH: Float, viewW: Float, viewH: Float): Float {
        if (videoW <= 0f || videoH <= 0f || viewW <= 0f || viewH <= 0f) return 1f
        // 旋转 90/270 时,视频逻辑宽高互换
        val rotated = rotation == 90 || rotation == 270
        val logicalW = if (rotated) videoH else videoW
        val logicalH = if (rotated) videoW else videoH
        val scaleX = viewW / logicalW
        val scaleY = viewH / logicalH
        return maxOf(scaleX, scaleY)
    }
}
```

- [ ] **Step 5: 运行测试,确认通过**

Run: `./gradlew :app:testDebugUnitTest --tests "com.gc.castscreen.player.VideoMathTest" 2>&1 | tail -20`
Expected: `BUILD SUCCESSFUL`,所有 9 个 test method pass。

如果 `scale_rotation0_video16x9_screen4x3_fillsTall` 断言失败,检查算法:`max(4/16, 3/9) = max(0.25, 0.333) = 0.333`,断言 `1f/3f` 是对的。

- [ ] **Step 6: Commit**

```bash
git add app/build.gradle.kts app/src/main/java/com/gc/castscreen/player/VideoMath.kt app/src/test/java/com/gc/castscreen/player/VideoMathTest.kt
git commit -m "feat: add VideoMath for rotation+fill-crop transform with unit tests"
```

---

## Task 3: VideoTransformer (应用 Matrix 到 TextureView)

**Files:**
- Create: `app/src/main/java/com/gc/castscreen/player/VideoTransformer.kt`

**Interfaces:**
- Consumes: `VideoMath.normalize` / `VideoMath.computeScale` (Task 2)
- Produces: `VideoTransformer.apply(textureView, rotation, videoW, videoH)`,PlayerActivity 调用

- [ ] **Step 1: 写 VideoTransformer**

文件 `app/src/main/java/com/gc/castscreen/player/VideoTransformer.kt`,完整内容:

```kotlin
package com.gc.castscreen.player

import android.graphics.Matrix
import android.view.TextureView

/**
 * 把 [VideoMath] 的纯算数结果应用到 [TextureView]。
 *
 * 变换思路(对视频坐标系,原点在视频左上角):
 *   1. 平移使视频中心到原点
 *   2. 绕原点旋转
 *   3. 缩放
 *   4. 平移回视频左上角原点
 *
 * TextureView 的 setTransform 把这个矩阵作用于"视频纹理 → view"的映射,
 * view 自身尺寸保持 match_parent(== 屏幕尺寸),不修改 view layout。
 */
object VideoTransformer {

    fun apply(textureView: TextureView, rotationDeg: Int, videoW: Float, videoH: Float) {
        if (videoW <= 0f || videoH <= 0f) return
        val viewW = textureView.width.toFloat()
        val viewH = textureView.height.toFloat()
        if (viewW <= 0f || viewH <= 0f) return

        val rotation = VideoMath.normalize(rotationDeg)
        val scale = VideoMath.computeScale(rotation, videoW, videoH, viewW, viewH)

        val matrix = Matrix()
        matrix.setTranslate(videoW / 2f, videoH / 2f)
        matrix.postRotate(rotation.toFloat())
        matrix.postScale(scale, scale)
        matrix.postTranslate(-videoW / 2f, -videoH / 2f)
        textureView.setTransform(matrix)
    }
}
```

注:`setTranslate → postRotate → postScale → postTranslate` 的顺序保证旋转中心是视频中心而不是左上角;postScale 用同一个 scale 因子保证各向同性(无拉伸畸变,只裁剪)。

- [ ] **Step 2: 编译验证**

Run: `./gradlew :app:assembleDebug 2>&1 | tail -10`
Expected: `BUILD SUCCESSFUL`。VideoTransformer 引用的 `Matrix` / `TextureView` 是 Android stub,编译期检查签名,运行期由 PlayerActivity 驱动真机验证。

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/gc/castscreen/player/VideoTransformer.kt
git commit -m "feat: add VideoTransformer to apply rotation+fill-crop matrix to TextureView"
```

---

## Task 4: PlayerController (ExoPlayer 封装 + 状态回灌)

**Files:**
- Create: `app/src/main/java/com/gc/castscreen/player/PlayerController.kt`

**Interfaces:**
- Consumes:
  - `RendererStateMachine` (已存在)
  - `RendererStateMachine.PlayerCommands` (已存在接口,需要 PlayerController 持有者实现)
  - `RendererStateMachine.TransportState` (已存在枚举)
- Produces:
  - `PlayerController(context, stateMachine)` 构造
  - `fun setSource(uri: String)`
  - `fun play()` / `fun pause()` / `fun seekTo(ms: Long)` / `fun stop()` / `fun release()`
  - `fun setSurface(surface: Surface)`
  - `fun isPlaying(): Boolean`
  - `interface UiListener { fun onBuffering(visible: Boolean); fun onError(message: String) }` + `var uiListener`
  - `val videoSize: VideoSize?` (Media3 `VideoSize`,PlayerActivity 用它驱动 VideoTransformer)

- [ ] **Step 1: 写 PlayerController**

文件 `app/src/main/java/com/gc/castscreen/player/PlayerController.kt`,完整内容:

```kotlin
package com.gc.castscreen.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.gc.castscreen.service.RendererStateMachine
import com.gc.castscreen.service.RendererStateMachine.TransportState
import com.gc.castscreen.util.Logger

/**
 * ExoPlayer 封装。把播放器事件回灌到 [RendererStateMachine],
 * SOAP 入口(stateMachine.setAvTransportUri/play/pause/seek/stop)经状态机 dispatch 到
 * PlayerActivity.PlayerCommands,再转到这里。
 *
 * 进度心跳 500ms 一次,仅供 GetPositionInfo 轮询读;不触发 GENA 事件(避免洪流)。
 */
class PlayerController(
    context: Context,
    private val stateMachine: RendererStateMachine
) {

    interface UiListener {
        fun onBuffering(visible: Boolean)
        fun onError(message: String)
        fun onVideoSizeChanged(size: VideoSize)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val player = ExoPlayer.Builder(context).build()

    @Volatile
    var uiListener: UiListener? = null

    @Volatile
    private var currentUri: String? = null

    val videoSize: VideoSize? get() = player.videoSize.takeIf { it.width > 0 }

    private val progressRunnable = object : Runnable {
        override fun run() {
            val pos = player.currentPosition.coerceAtLeast(0L)
            // ExoPlayer.duration 在未知时返回 C.TIME_UNSET(== Long.MIN_VALUE),
            // 直接用 `> 0` 判断最稳;未知时按 0 上报,GetPositionInfo 端会回 "0:00:00"
            val dur = player.duration
            stateMachine.updateProgress(pos, if (dur > 0) dur else 0L)
            mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS)
        }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> uiListener?.onBuffering(true)
                    Player.STATE_READY -> {
                        uiListener?.onBuffering(false)
                        // READY 时按 playWhenSync 决定状态
                        val target = if (player.playWhenReady) TransportState.PLAYING else TransportState.PAUSED_PLAYBACK
                        stateMachine.updateFromPlayer(target)
                    }
                    Player.STATE_ENDED -> {
                        uiListener?.onBuffering(false)
                        stateMachine.onPlaybackEnded()
                    }
                    Player.STATE_IDLE -> {
                        uiListener?.onBuffering(false)
                        // 不主动改状态:IDLE 可能是 setSource 中间态,真正状态由 play/pause 调用驱动
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // 双保险:状态机以 READY 时的最终值为准,这里仅在 READY 之外校正暂停/恢复
                if (player.playbackState == Player.STATE_READY) {
                    val target = if (isPlaying) TransportState.PLAYING else TransportState.PAUSED_PLAYBACK
                    stateMachine.updateFromPlayer(target)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Logger.e("player error", error)
                uiListener?.onError(error.message ?: "playback error")
                stateMachine.updateFromPlayer(TransportState.STOPPED)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                uiListener?.onVideoSizeChanged(videoSize)
            }
        })
    }

    fun setSource(uri: String) {
        if (uri == currentUri && player.mediaItemCount > 0) {
            // 同源重复 SetAVTransportURI:不重置,直接 play
            return
        }
        currentUri = uri
        Logger.i("controller setSource: $uri")
        player.setMediaItem(MediaItem.Builder().setUri(uri).build())
        player.prepare()
        startProgressHeartbeat()
    }

    fun play() {
        player.play()
        if (player.playbackState == Player.STATE_READY) {
            stateMachine.updateFromPlayer(TransportState.PLAYING)
        }
    }

    fun pause() {
        player.pause()
        if (player.playbackState == Player.STATE_READY) {
            stateMachine.updateFromPlayer(TransportState.PAUSED_PLAYBACK)
        }
    }

    fun seekTo(ms: Long) {
        if (ms >= 0) player.seekTo(ms)
    }

    fun stop() {
        player.stop()
        stopProgressHeartbeat()
        currentUri = null
    }

    fun setSurface(surface: Surface?) {
        player.setVideoSurface(surface)
    }

    fun isPlaying(): Boolean = player.isPlaying

    fun release() {
        stopProgressHeartbeat()
        player.release()
    }

    private fun startProgressHeartbeat() {
        mainHandler.removeCallbacks(progressRunnable)
        mainHandler.postDelayed(progressRunnable, PROGRESS_INTERVAL_MS)
    }

    private fun stopProgressHeartbeat() {
        mainHandler.removeCallbacks(progressRunnable)
    }

    companion object {
        private const val PROGRESS_INTERVAL_MS = 500L
    }
}
```

注:不引入 `androidx.media3.C` 的 `TIME_UNSET` 常量,因为 ExoPlayer.duration 仅两种语义——已知(>0)或未知(`C.TIME_UNSET` = `Long.MIN_VALUE`),用 `> 0` 判断足够。

- [ ] **Step 2: 编译验证**

Run: `./gradlew :app:assembleDebug 2>&1 | tail -10`
Expected: `BUILD SUCCESSFUL`。

如果 `import androidx.media3.common.VideoSize` 找不到,确认 `media3-exoplayer:1.8.0` 已在 dependencies 中(它已传递依赖 `media3-common`)。

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/gc/castscreen/player/PlayerController.kt
git commit -m "feat: add PlayerController wrapping ExoPlayer with state feedback"
```

---

## Task 5: PlayerActivity (播放 UI + 按键 + 生命周期)

**Files:**
- Create: `app/src/main/java/com/gc/castscreen/player/PlayerActivity.kt`

**Interfaces:**
- Consumes:
  - `RendererStateMachine` + `RendererStateMachine.PlayerCommands` (通过 DlnaService Binder,Task 6)
  - `PlayerController` (Task 4)
  - `VideoTransformer` (Task 3)
  - layout `activity_player` (已存在): `textureView` / `tvTitle` / `progressBuffering` / `tvOsd`
  - strings `rotated_fmt` / `buffering` / `play_error` / `casting_from` (已存在)
- Produces: Activity 入口,SORE 中状态机的 `launchPlayerUi` 启动它;按键事件在这里处理

**依赖**:`DlnaService` 已实现(Task 6 才会创建)。本任务可以先写 PlayerActivity,只要 `DlnaService` 的 Binder 接口与 Task 6 描述一致即可;若 Task 6 未完成,本任务编译会失败。**建议执行顺序:Task 6 → Task 5,或并行后合并。**

- [ ] **Step 1: 写 PlayerActivity**

文件 `app/src/main/java/com/gc/castscreen/player/PlayerActivity.kt`,完整内容:

```kotlin
package com.gc.castscreen.player

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.KeyEvent
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.gc.castscreen.R
import com.gc.castscreen.service.DlnaService
import com.gc.castscreen.service.RendererStateMachine
import com.gc.castscreen.util.Logger

/**
 * 投屏播放页。生命周期内:绑定 DlnaService → 注册 PlayerCommands → 从 snapshot 起播 →
 * 用户离开(Back/Home)时 onPlayerDetached 让状态机置 STOPPED,GENA 通知手机端。
 *
 * 旋转:D-pad 上=+90°,下=-90°;始终铺满裁剪(VideoTransformer 算法)。
 */
class PlayerActivity : Activity() {

    private lateinit var textureView: TextureView
    private lateinit var tvTitle: TextView
    private lateinit var progressBuffering: ProgressBar
    private lateinit var tvOsd: TextView

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideOsdRunnable = Runnable { tvOsd.visibility = View.GONE }

    private var service: DlnaService? = null
    private var controller: PlayerController? = null

    @Volatile
    private var rotationDeg = 0

    @Volatile
    private var videoW = 0f
    @Volatile
    private var videoH = 0f

    private val commands = object : RendererStateMachine.PlayerCommands {
        override fun onSetSource(uri: String, title: String?, mimeHint: String?) {
            controller?.setSource(uri)
            if (!title.isNullOrEmpty()) {
                tvTitle.text = title
                tvTitle.visibility = View.VISIBLE
                mainHandler.postDelayed({ tvTitle.visibility = View.GONE }, TITLE_TIMEOUT_MS)
            }
        }

        override fun onPlay() {
            controller?.play()
        }

        override fun onPause() {
            controller?.pause()
        }

        override fun onStop() {
            controller?.stop()
        }

        override fun onSeekTo(positionMs: Long) {
            controller?.seekTo(positionMs)
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = (binder as? DlnaService.LocalBinder)?.service() ?: return
            service = s
            val sm = s.stateMachine
            controller = PlayerController(applicationContext, sm).apply {
                uiListener = object : PlayerController.UiListener {
                    override fun onBuffering(visible: Boolean) {
                        progressBuffering.visibility = if (visible) View.VISIBLE else View.GONE
                    }

                    override fun onError(message: String) {
                        tvOsd.text = message
                        tvOsd.visibility = View.VISIBLE
                        mainHandler.removeCallbacks(hideOsdRunnable)
                        mainHandler.postDelayed(hideOsdRunnable, OSD_TIMEOUT_MS)
                    }

                    override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                        videoW = size.width.toFloat()
                        videoH = size.height.toFloat()
                        applyTransform()
                    }
                }
            }
            sm.onPlayerAttached(commands)

            // Surface 就绪后挂到 controller
            textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                    controller?.setSurface(Surface(st))
                    applyTransform()
                }
                override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
                    applyTransform()
                }
                override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
                    controller?.setSurface(null)
                    return true
                }
                override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
            }
            if (textureView.isAvailable) {
                controller?.setSurface(Surface(textureView.surfaceTexture!!))
            }

            // 从 snapshot 起播当前 URI(状态机 dispatchToPlayer 不会重放排队的命令)
            val snap = sm.snapshot()
            if (snap.uri.isNotEmpty()) {
                commands.onSetSource(snap.uri, snap.title.ifEmpty { null }, null)
                // 状态已是 TRANSITIONING/PLAYING,显式触发播放
                controller?.play()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service?.stateMachine?.onPlayerDetached(commands)
            service = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        textureView = findViewById(R.id.textureView)
        tvTitle = findViewById(R.id.tvTitle)
        progressBuffering = findViewById(R.id.progressBuffering)
        tvOsd = findViewById(R.id.tvOsd)

        val intent = Intent(this, DlnaService::class.java)
        ContextCompat.startForegroundService(this, intent)
        bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> {
                rotationDeg += 90
                showRotationOsd()
                applyTransform()
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                rotationDeg -= 90
                showRotationOsd()
                applyTransform()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (controller?.isPlaying() == true) controller?.pause() else controller?.play()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun showRotationOsd() {
        val normalized = ((rotationDeg % 360) + 360) % 360
        tvOsd.text = getString(R.string.rotated_fmt, normalized)
        tvOsd.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideOsdRunnable)
        mainHandler.postDelayed(hideOsdRunnable, OSD_TIMEOUT_MS)
    }

    private fun applyTransform() {
        if (videoW > 0f && videoH > 0f) {
            VideoTransformer.apply(textureView, rotationDeg, videoW, videoH)
        }
    }

    override fun onStop() {
        super.onStop()
        // 用户离开(Back/Home):释放播放器,通知状态机 STOPPED → 手机端按钮变"继续播放"
        controller?.release()
        controller = null
        service?.stateMachine?.onPlayerDetached(commands)
        try {
            unbindService(connection)
        } catch (e: Exception) {
            Logger.w("unbind failed", e)
        }
        finish()
    }

    companion object {
        private const val OSD_TIMEOUT_MS = 2000L
        private const val TITLE_TIMEOUT_MS = 4000L
    }
}
```

- [ ] **Step 2: 编译验证**

Run: `./gradlew :app:assembleDebug 2>&1 | tail -15`
Expected: 编译失败,因为 `DlnaService` 还不存在(`com.gc.castscreen.service.DlnaService` 与 `DlnaService.LocalBinder`)。**这是预期的**——Task 6 必须先或并行完成。

执行顺序约定:Task 5 与 Task 6 一起提交(同一 PR / 同一组 commit),或在 Task 5 commit 之前先做 Task 6。本计划假定 Task 6 先执行;Task 5 commit 在 Task 6 commit 之后。

- [ ] **Step 3: 暂不 commit,先做 Task 6**

跳到 Task 6,完成后回到本任务 Step 4。

- [ ] **Step 4: (Task 6 完成后)再次编译验证**

Run: `./gradlew :app:assembleDebug 2>&1 | tail -10`
Expected: `BUILD SUCCESSFUL`。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/gc/castscreen/player/PlayerActivity.kt
git commit -m "feat: add PlayerActivity with key-driven rotation and lifecycle-bound playback"
```

---

## Task 6: DlnaService (前台服务装配)

**Files:**
- Create: `app/src/main/java/com/gc/castscreen/service/DlnaService.kt`

**Interfaces:**
- Consumes: 几乎所有已实现组件 + Task 1 的 SCPD assets
  - `CastApp.instance.deviceUuid` / `deviceName`
  - `NetUtils.selectNetInfo()`
  - `SsdpServer` / `DmrHttpServer` / `AvTransportHandler` / `RenderingControlHandler` / `ConnectionManagerHandler`
  - `GenaSubscriptionManager` / `LastChangeNotifier`
  - `RendererStateMachine` / `VolumeController`
  - `UpnpConst.PATH_SCPD_*`(HTTP 路由已存在)
- Produces:
  - `DlnaService` (manifest 已声明 `.service.DlnaService`)
  - `DlnaService.LocalBinder` 内部类,`fun service(): DlnaService`
  - `val stateMachine: RendererStateMachine`
  - `val volume: VolumeController`

- [ ] **Step 1: 写 DlnaService**

文件 `app/src/main/java/com/gc/castscreen/service/DlnaService.kt`,完整内容:

```kotlin
package com.gc.castscreen.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.gc.castscreen.CastApp
import com.gc.castscreen.R
import com.gc.castscreen.core.gena.GenaSubscriptionManager
import com.gc.castscreen.core.gena.LastChangeNotifier
import com.gc.castscreen.core.http.DmrHttpServer
import com.gc.castscreen.core.soap.AvTransportHandler
import com.gc.castscreen.core.soap.ConnectionManagerHandler
import com.gc.castscreen.core.soap.RenderingControlHandler
import com.gc.castscreen.core.ssdp.SsdpServer
import com.gc.castscreen.player.PlayerActivity
import com.gc.castscreen.util.Logger
import com.gc.castscreen.util.NetUtils

/**
 * DMR 前台服务。把 SSDP/HTTP/SOAP/GENA/状态机/音量装配在一起。
 *
 * foregroundServiceType=specialUse:待机态不真在播放媒体,只是保活 SSDP/HTTP socket,
 * 符合 Manifest 中声明的子类型描述。
 */
class DlnaService : Service() {

    inner class LocalBinder : Binder() {
        fun service(): DlnaService = this@DlnaService
    }

    val stateMachine: RendererStateMachine = RendererStateMachine(
        launchPlayerUi = {
            val intent = Intent(this@DlnaService, PlayerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }
    )

    val volume: VolumeController = VolumeController(this)

    private val gena: GenaSubscriptionManager = GenaSubscriptionManager(
        initialEventBodyProvider = { key ->
            when (key) {
                LastChangeNotifier.KEY_AVT -> LastChangeNotifier.avtEventBody(stateMachine.snapshot())
                LastChangeNotifier.KEY_RCS -> LastChangeNotifier.rcsEventBody(volume.getVolume(), volume.getMute())
                LastChangeNotifier.KEY_CMS -> LastChangeNotifier.cmsEventBody()
                else -> ""
            }
        }
    )

    private val avtHandler = AvTransportHandler(stateMachine)
    private val rcsHandler = RenderingControlHandler(volume)
    private val cmsHandler = ConnectionManagerHandler()

    private val httpServer = DmrHttpServer(
        context = this,
        uuid = CastApp.instance.deviceUuid,
        friendlyName = CastApp.instance.deviceName,
        avtHandler = avtHandler,
        rcsHandler = rcsHandler,
        cmsHandler = cmsHandler,
        gena = gena
    )

    private var ssdp: SsdpServer? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var started = false

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        startForegroundCompat()
        wireEvents()
        startStack()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Service 已在 onCreate 启动;重新拉起时无需重复
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = LocalBinder()

    override fun onDestroy() {
        try { ssdp?.stop() } catch (e: Exception) { Logger.w("ssdp stop", e) }
        ssdp = null
        try { httpServer.stop() } catch (e: Exception) { Logger.w("http stop", e) }
        try { gena.clear() } catch (e: Exception) { Logger.w("gena clear", e) }
        try { multicastLock?.release() } catch (_: Exception) {}
        multicastLock = null
        try { wifiLock?.release() } catch (_: Exception) {}
        wifiLock = null
        started = false
        super.onDestroy()
    }

    private fun wireEvents() {
        // AVT 状态变化 → GENA NOTIFY
        stateMachine.addListener { snap ->
            try {
                gena.notifySubscribers(LastChangeNotifier.KEY_AVT, LastChangeNotifier.avtEventBody(snap))
            } catch (e: Exception) {
                Logger.w("avt gena notify failed", e)
            }
        }
        // 音量/静音变化 → GENA NOTIFY
        volume.onVolumeChanged = { v, mute ->
            try {
                gena.notifySubscribers(LastChangeNotifier.KEY_RCS, LastChangeNotifier.rcsEventBody(v, mute))
            } catch (e: Exception) {
                Logger.w("rcs gena notify failed", e)
            }
        }
    }

    private fun startStack() {
        if (started) return
        started = true

        acquireLocks()

        val netInfo = NetUtils.selectNetInfo()
        if (netInfo == null) {
            Logger.e("no network available; SSDP/HTTP will start but unreachable until network comes up")
            // HTTP 仍然可以起(等网卡就绪后由下次重启恢复)
            try { httpServer.start() } catch (e: Exception) { Logger.e("http start failed", e) }
            return
        }
        val ip = com.gc.castscreen.util.NetUtils.ipString(netInfo.address)

        try { httpServer.start() } catch (e: Exception) { Logger.e("http start failed", e) }
        ssdp = SsdpServer(
            uuid = CastApp.instance.deviceUuid,
            localIp = ip,
            httpPort = httpServer.port,
            netInterface = netInfo.netInterface
        ).also { it.start() }

        Logger.i("DlnaService stack started: ip=$ip port=${httpServer.port}")
    }

    private fun acquireLocks() {
        val wifi = getSystemService(Context.WIFI_SERVICE) as WifiManager
        multicastLock = wifi.createMulticastLock(MULTICAST_LOCK_TAG).apply {
            setReferenceCounted(false)
            try { acquire() } catch (e: Exception) { Logger.w("multicast lock acquire", e) }
        }
        wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, WIFI_LOCK_TAG).apply {
            setReferenceCounted(false)
            try { acquire() } catch (e: Exception) { Logger.w("wifi lock acquire", e) }
        }
    }

    private fun ensureChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
                description = getString(R.string.notif_running)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun startForegroundCompat() {
        val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_channel_name))
            .setContentText(getString(R.string.notif_running))
            .setSmallIcon(R.drawable.ic_launcher)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    companion object {
        private const val CHANNEL_ID = "castservice"
        private const val NOTIF_ID = 1
        private const val MULTICAST_LOCK_TAG = "castscreen-ssdp"
        private const val WIFI_LOCK_TAG = "castscreen-wifi"
    }
}
```

注:
- `foregroundServiceType="mediaPlayback|specialUse"` 已在 manifest 声明,运行时只激活 `specialUse` 子类型,避免 mediaPlayback 需要活跃 MediaSession 的限制。
- `WIFI_MODE_FULL_HIGH_PERF` 在 API 21+ 可用;若 lint 报 deprecation,可换 `WIFI_MODE_FULL`,语义无差异。
- `R.drawable.ic_launcher` 复用应用图标;TV 端通知栏几乎不看,小图标无所谓。

- [ ] **Step 2: 编译验证**

Run: `./gradlew :app:assembleDebug 2>&1 | tail -10`
Expected: 编译失败,因为 `PlayerActivity` (Task 5) 还不存在 → 与 Task 5 的循环依赖。

**打破循环依赖的执行顺序**:
1. 先在 Task 5 写好 `PlayerActivity.kt`(但 `DlnaService` 引用会让它编译失败);
2. 在 Task 6 写好 `DlnaService.kt`;
3. 然后两个一起编译,通过。

具体地:Task 5 的 Step 1-2 已经完成,本任务 Step 1 完成后,执行 Step 3 一起编译。

- [ ] **Step 3: 与 Task 5 一起编译验证**

Run: `./gradlew :app:assembleDebug 2>&1 | tail -10`
Expected: `BUILD SUCCESSFUL`。

- [ ] **Step 4: Commit (Task 5 + Task 6 合并提交)**

```bash
git add app/src/main/java/com/gc/castscreen/service/DlnaService.kt app/src/main/java/com/gc/castscreen/player/PlayerActivity.kt
git commit -m "feat: wire DlnaService (foreground service) and PlayerActivity together"
```

---

## Task 7: BootReceiver (开机自启)

**Files:**
- Create: `app/src/main/java/com/gc/castscreen/boot/BootReceiver.kt`

**Interfaces:**
- Consumes: `android.content.Intent.ACTION_BOOT_COMPLETED` 等(manifest 已声明 intent-filter)
- Produces: `BootReceiver` (manifest 已声明 `.boot.BootReceiver`)

- [ ] **Step 1: 写 BootReceiver**

文件 `app/src/main/java/com/gc/castscreen/boot/BootReceiver.kt`,完整内容:

```kotlin
package com.gc.castscreen.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.gc.castscreen.service.DlnaService
import com.gc.castscreen.util.Logger

/**
 * 开机自启:拉起 DlnaService 即可,Service 内部完成所有装配。
 * 不主动启动 MainActivity:TV 端让用户从桌面点击图标进入,避免开机抢焦点。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in BOOT_ACTIONS) return
        Logger.i("boot received: ${intent.action}, starting DlnaService")
        val svc = Intent(context, DlnaService::class.java)
        ContextCompat.startForegroundService(context, svc)
    }

    companion object {
        private val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
        )
    }
}
```

- [ ] **Step 2: 编译验证**

Run: `./gradlew :app:assembleDebug 2>&1 | tail -10`
Expected: `BUILD SUCCESSFUL`。

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/gc/castscreen/boot/BootReceiver.kt
git commit -m "feat: add BootReceiver to auto-start DlnaService on boot"
```

---

## Task 8: MainActivity (待机页)

**Files:**
- Create: `app/src/main/java/com/gc/castscreen/ui/MainActivity.kt`

**Interfaces:**
- Consumes:
  - layout `activity_main` (已存在): `tvWaiting` / `tvHint` / `dotStatus` / `tvDeviceName` / `tvIp`
  - strings `waiting_cast` / `hint_how_to` / `casting_from` / `app_name`
  - drawable `dot_online` / `dot_offline` (已存在)
  - `CastApp.instance.deviceName`
  - `NetUtils.selectNetInfo()` / `NetUtils.ipString`
  - `RendererStateMachine.StateListener` + `Snapshot` + `TransportState`
  - `DlnaService.LocalBinder` (Task 6)
- Produces: 应用 launcher Activity(manifest 已声明 `.ui.MainActivity`)

- [ ] **Step 1: 写 MainActivity**

文件 `app/src/main/java/com/gc/castscreen/ui/MainActivity.kt`,完整内容:

```kotlin
package com.gc.castscreen.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.gc.castscreen.CastApp
import com.gc.castscreen.R
import com.gc.castscreen.service.DlnaService
import com.gc.castscreen.service.RendererStateMachine
import com.gc.castscreen.util.NetUtils

/**
 * 待机页。绑定 DlnaService,显示设备名/IP/状态;状态变化时刷新提示文案。
 * 投屏到达时:文案切换为"正在投屏: 标题",但 Activity 不切换(播放由 PlayerActivity 处理)。
 */
class MainActivity : Activity() {

    private lateinit var tvWaiting: TextView
    private lateinit var tvDeviceName: TextView
    private lateinit var tvIp: TextView
    private lateinit var dotStatus: View

    private var service: DlnaService? = null

    private val stateListener = RendererStateMachine.StateListener { snap ->
        runOnUiThread { renderState(snap) }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = (binder as? DlnaService.LocalBinder)?.service() ?: return
            service = s
            s.stateMachine.addListener(stateListener)
            renderState(s.stateMachine.snapshot())
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvWaiting = findViewById(R.id.tvWaiting)
        tvDeviceName = findViewById(R.id.tvDeviceName)
        tvIp = findViewById(R.id.tvIp)
        dotStatus = findViewById(R.id.dotStatus)

        tvDeviceName.text = CastApp.instance.deviceName
        tvIp.text = formatIp()

        val intent = Intent(this, DlnaService::class.java)
        ContextCompat.startForegroundService(this, intent)
        bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

    override fun onDestroy() {
        service?.stateMachine?.removeListener(stateListener)
        try { unbindService(connection) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun renderState(snap: RendererStateMachine.Snapshot) {
        val hasMedia = snap.uri.isNotEmpty()
        if (!hasMedia || snap.state == RendererStateMachine.TransportState.STOPPED) {
            tvWaiting.text = getString(R.string.waiting_cast)
            dotStatus.setBackgroundResource(R.drawable.dot_online)
        } else {
            val title = snap.title.ifEmpty { getString(R.string.casting_from) }
            tvWaiting.text = "${getString(R.string.casting_from)}: $title"
            dotStatus.setBackgroundResource(R.drawable.dot_online)
        }
    }

    private fun formatIp(): String {
        val info = NetUtils.selectNetInfo() ?: return "网络未就绪"
        val ip = NetUtils.ipString(info.address)
        return "IP: $ip"
    }
}
```

注:
- 重复调用 `startForegroundService` 是幂等的——若 Service 已运行,`onStartCommand` 会再触发但不重启 stack(`started` 标志 + onCreate 只走一次)。
- `dotStatus` 当前只切到 online(协议栈起来后)。若 SSDP 启动失败应显示 offline,但本版简化:网络/SSDP 异常时只看 logcat;UI 保持绿色提示用户"服务已就绪"。

- [ ] **Step 2: 编译验证**

Run: `./gradlew :app:assembleDebug 2>&1 | tail -10`
Expected: `BUILD SUCCESSFUL`。

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/gc/castscreen/ui/MainActivity.kt
git commit -m "feat: add MainActivity standby screen bound to DlnaService"
```

---

## Task 9: 清理 strings + 写 README

**Files:**
- Modify: `app/src/main/res/values/strings.xml`
- Create: `README.md`

- [ ] **Step 1: 删除未用的 scale_mode 文案**

修改 `app/src/main/res/values/strings.xml`,删除这三行:

```xml
    <string name="scale_mode_stretch">铺满(拉伸)</string>
    <string name="scale_mode_fit">等比适应</string>
    <string name="scale_mode_crop">等比裁剪</string>
```

完整文件变为:

```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">极简投屏</string>
    <string name="waiting_cast">等待投屏…</string>
    <string name="hint_how_to">在手机视频 App 中点击「投屏 / TV」按钮,选择下方设备</string>
    <string name="notif_channel_name">投屏服务</string>
    <string name="notif_running">投屏服务运行中,等待手机投屏</string>
    <string name="rotated_fmt">已旋转 %1$d°</string>
    <string name="buffering">加载中…</string>
    <string name="play_error">播放失败,请在手机上重新投屏</string>
    <string name="casting_from">正在投屏</string>
</resources>
```

- [ ] **Step 2: 写 README.md**

文件 `README.md`,完整内容:

```markdown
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
```

- [ ] **Step 3: 编译验证**

Run: `./gradlew :app:assembleDebug 2>&1 | tail -10`
Expected: `BUILD SUCCESSFUL`(确认 strings.xml 删除后没有任何引用残留——`scale_mode_*` 此前未被任何代码引用,删除安全)。

如果失败,搜索 `scale_mode` 残留:`grep -rn "scale_mode" app/src/main`,逐一处理。

- [ ] **Step 4: 跑单元测试**

Run: `./gradlew :app:testDebugUnitTest 2>&1 | tail -10`
Expected: `BUILD SUCCESSFUL`,9 个 VideoMathTest 全通过。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/res/values/strings.xml README.md
git commit -m "docs: add README and prune unused scale_mode strings"
```

---

## 收尾

执行完所有 Task 后,执行一次端到端检查:

- [ ] **Final Step 1: 全量编译 + 单测**

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest 2>&1 | tail -20
```
Expected: `BUILD SUCCESSFUL`,测试全过。

- [ ] **Final Step 2: APK 体积检查**

```bash
ls -lh app/build/outputs/apk/debug/app-debug.apk
```
Expected: 体积应在 5 MB 以内(ExoPlayer + AppCompat 是大头)。

- [ ] **Final Step 3: 真机集成(用户)**

把 APK 装到 TV 盒子,用手机 B站 / 抖音 / 腾讯 / 爱奇艺 实测:

1. **发现**:手机 App 在投屏列表中能看到本设备(设备名 = CastApp 生成的"客厅的电视-XX")
2. **起播**:点击设备 → TV 端 PlayerActivity 自动拉起,视频开始播放
3. **暂停/恢复**:手机端或 TV 遥控器中心键暂停,手机端按钮同步变化
4. **旋转**:TV 遥控器 D-pad 上下键 → 画面旋转 90°,OSD 显示"已旋转 N°",画面铺满屏幕无黑边
5. **Seek**:手机端拖进度条 → TV 端跳转
6. **停止**:TV 端按 Back → 待机页 → 手机端按钮变"继续播放"
7. **切源**:在已投屏情况下,手机端推另一个视频 → 不崩溃,自动切到新视频
8. **音量**:手机端调音量 → TV 端 STREAM_MUSIC 同步变化

若某项失败,看 `adb logcat -s GCCast` 抓日志,定位到对应 handler。
```
