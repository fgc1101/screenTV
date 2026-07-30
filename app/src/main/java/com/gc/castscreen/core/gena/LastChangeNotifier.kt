package com.gc.castscreen.core.gena

import com.gc.castscreen.core.UpnpConst
import com.gc.castscreen.service.RendererStateMachine
import com.gc.castscreen.util.TimeUtils
import com.gc.castscreen.util.XmlUtils

/**
 * 组装 GENA 事件报文。
 * AVT/RCS 走 LastChange 机制:propertyset 里的 LastChange 值是"转义后的 Event XML",
 * Event 内部属性值本身还要再转义一次(双重转义),这是最容易踩的坑。
 * B站/腾讯依赖 TransportState 变为 STOPPED 的事件触发"自动下一集"。
 */
object LastChangeNotifier {

    const val KEY_AVT = "AVT"
    const val KEY_RCS = "RCS"
    const val KEY_CMS = "CMS"

    fun avtEventBody(snapshot: RendererStateMachine.Snapshot): String {
        val event = buildString {
            append("<Event xmlns=\"urn:schemas-upnp-org:metadata-1-0/AVT/\">")
            append("<InstanceID val=\"0\">")
            append(variable("TransportState", snapshot.state.upnpName))
            append(variable("TransportStatus", "OK"))
            append(variable("AVTransportURI", snapshot.uri))
            append(variable("CurrentTrackURI", snapshot.uri))
            append(variable("CurrentTrackDuration", TimeUtils.toTimeString(snapshot.durationMs)))
            append(variable("CurrentTransportActions", "Play,Pause,Stop,Seek"))
            append("</InstanceID>")
            append("</Event>")
        }
        return propertySet("LastChange", event)
    }

    fun rcsEventBody(volume: Int, mute: Boolean): String {
        val event = buildString {
            append("<Event xmlns=\"urn:schemas-upnp-org:metadata-1-0/RCS/\">")
            append("<InstanceID val=\"0\">")
            append("<Volume channel=\"Master\" val=\"$volume\"/>")
            append("<Mute channel=\"Master\" val=\"${if (mute) 1 else 0}\"/>")
            append("</InstanceID>")
            append("</Event>")
        }
        return propertySet("LastChange", event)
    }

    /** ConnectionManager 不用 LastChange,直接 event 其状态变量 */
    fun cmsEventBody(): String {
        return """<?xml version="1.0" encoding="utf-8"?>
<e:propertyset xmlns:e="urn:schemas-upnp-org:event-1-0">
<e:property><SourceProtocolInfo></SourceProtocolInfo></e:property>
<e:property><SinkProtocolInfo>${XmlUtils.escape(UpnpConst.SINK_PROTOCOL_INFO)}</SinkProtocolInfo></e:property>
<e:property><CurrentConnectionIDs>0</CurrentConnectionIDs></e:property>
</e:propertyset>
"""
    }

    private fun variable(name: String, value: String): String =
        "<$name val=\"${XmlUtils.escape(value)}\"/>"

    private fun propertySet(varName: String, innerXml: String): String {
        return """<?xml version="1.0" encoding="utf-8"?>
<e:propertyset xmlns:e="urn:schemas-upnp-org:event-1-0">
<e:property><$varName>${XmlUtils.escape(innerXml)}</$varName></e:property>
</e:propertyset>
"""
    }
}
