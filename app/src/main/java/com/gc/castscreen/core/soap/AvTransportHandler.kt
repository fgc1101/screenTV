package com.gc.castscreen.core.soap

import com.gc.castscreen.core.didl.DidlParser
import com.gc.castscreen.service.RendererStateMachine
import com.gc.castscreen.util.TimeUtils

/**
 * AVTransport:1 action 分发。与手机 App 兼容性的主战场:
 * 参数缺失/格式不标准时尽量宽容处理而不是报错。
 */
class AvTransportHandler(private val sm: RendererStateMachine) {

    fun handle(action: SoapParser.SoapAction): SoapResult {
        val args = action.args
        return when (action.name) {
            "SetAVTransportURI" -> {
                val uri = args["CurrentURI"]?.trim().orEmpty()
                if (uri.isEmpty()) return SoapResult.invalidArgs()
                val metadata = args["CurrentURIMetaData"].orEmpty()
                val didl = DidlParser.parse(metadata)
                sm.setAvTransportUri(uri, metadata, didl.title, didl.durationMs)
                SoapResult.OK_EMPTY
            }

            "SetNextAVTransportURI" -> {
                sm.setNextAvTransportUri(args["NextURI"].orEmpty(), args["NextURIMetaData"].orEmpty())
                SoapResult.OK_EMPTY
            }

            "Play" -> {
                sm.play()
                SoapResult.OK_EMPTY
            }

            "Pause" -> {
                sm.pause()
                SoapResult.OK_EMPTY
            }

            "Stop" -> {
                sm.stop()
                SoapResult.OK_EMPTY
            }

            "Seek" -> {
                // Unit 一般为 REL_TIME;有的 App 传 ABS_TIME,语义等同处理
                val target = TimeUtils.parseTimeString(args["Target"])
                if (target >= 0) sm.seek(target)
                SoapResult.OK_EMPTY
            }

            "GetPositionInfo" -> {
                val s = sm.snapshot()
                val hasMedia = s.uri.isNotEmpty()
                // 直播流(抖音FLV)无时长:返回 0:00:00,不能报错更不能崩
                SoapResult.Ok(
                    mapOf(
                        "Track" to if (hasMedia) "1" else "0",
                        "TrackDuration" to TimeUtils.toTimeString(s.durationMs),
                        "TrackMetaData" to s.metadata,
                        "TrackURI" to s.uri,
                        "RelTime" to TimeUtils.toTimeString(s.positionMs),
                        "AbsTime" to TimeUtils.toTimeString(s.positionMs),
                        "RelCount" to "2147483647",
                        "AbsCount" to "2147483647"
                    )
                )
            }

            "GetTransportInfo" -> {
                SoapResult.Ok(
                    mapOf(
                        "CurrentTransportState" to sm.snapshot().state.upnpName,
                        "CurrentTransportStatus" to "OK",
                        "CurrentSpeed" to "1"
                    )
                )
            }

            "GetMediaInfo" -> {
                val s = sm.snapshot()
                SoapResult.Ok(
                    mapOf(
                        "NrTracks" to if (s.uri.isEmpty()) "0" else "1",
                        "MediaDuration" to TimeUtils.toTimeString(s.durationMs),
                        "CurrentURI" to s.uri,
                        "CurrentURIMetaData" to s.metadata,
                        "NextURI" to "",
                        "NextURIMetaData" to "",
                        "PlayMedium" to "NETWORK",
                        "RecordMedium" to "NOT_IMPLEMENTED",
                        "WriteStatus" to "NOT_IMPLEMENTED"
                    )
                )
            }

            "GetDeviceCapabilities" -> SoapResult.Ok(
                mapOf(
                    "PlayMedia" to "NETWORK",
                    "RecMedia" to "NOT_IMPLEMENTED",
                    "RecQualityModes" to "NOT_IMPLEMENTED"
                )
            )

            "GetTransportSettings" -> SoapResult.Ok(
                mapOf("PlayMode" to "NORMAL", "RecQualityMode" to "NOT_IMPLEMENTED")
            )

            "GetCurrentTransportActions" -> SoapResult.Ok(
                mapOf("Actions" to "Play,Pause,Stop,Seek")
            )

            "SetPlayMode" -> SoapResult.OK_EMPTY

            else -> SoapResult.invalidAction()
        }
    }
}
