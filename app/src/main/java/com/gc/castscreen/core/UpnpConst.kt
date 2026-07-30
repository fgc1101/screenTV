package com.gc.castscreen.core

object UpnpConst {
    const val DEVICE_TYPE = "urn:schemas-upnp-org:device:MediaRenderer:1"
    const val ST_ROOT = "upnp:rootdevice"

    const val SERVICE_AVT = "urn:schemas-upnp-org:service:AVTransport:1"
    const val SERVICE_RCS = "urn:schemas-upnp-org:service:RenderingControl:1"
    const val SERVICE_CMS = "urn:schemas-upnp-org:service:ConnectionManager:1"

    const val SID_AVT = "urn:upnp-org:serviceId:AVTransport"
    const val SID_RCS = "urn:upnp-org:serviceId:RenderingControl"
    const val SID_CMS = "urn:upnp-org:serviceId:ConnectionManager"

    // HTTP 路由
    const val PATH_DESCRIPTION = "/description.xml"
    const val PATH_SCPD_AVT = "/scpd/AVTransport.xml"
    const val PATH_SCPD_RCS = "/scpd/RenderingControl.xml"
    const val PATH_SCPD_CMS = "/scpd/ConnectionManager.xml"
    const val PATH_CTRL_AVT = "/control/AVTransport"
    const val PATH_CTRL_RCS = "/control/RenderingControl"
    const val PATH_CTRL_CMS = "/control/ConnectionManager"
    const val PATH_EVENT_AVT = "/event/AVTransport"
    const val PATH_EVENT_RCS = "/event/RenderingControl"
    const val PATH_EVENT_CMS = "/event/ConnectionManager"

    const val HTTP_PORT_DEFAULT = 9527
    const val SERVER_HEADER = "Android/5.0 UPnP/1.0 GCCast/1.0"
    const val MAX_AGE = 1800

    /** Sink 端支持的 protocolInfo,尽量宽泛以通过手机端能力探测 */
    val SINK_PROTOCOL_INFO = listOf(
        "http-get:*:video/mp4:*",
        "http-get:*:video/mpeg:*",
        "http-get:*:video/x-flv:*",
        "http-get:*:video/x-matroska:*",
        "http-get:*:video/avi:*",
        "http-get:*:video/3gpp:*",
        "http-get:*:video/quicktime:*",
        "http-get:*:video/x-ms-wmv:*",
        "http-get:*:application/vnd.apple.mpegurl:*",
        "http-get:*:application/x-mpegurl:*",
        "http-get:*:video/hls:*",
        "http-get:*:audio/mpeg:*",
        "http-get:*:audio/mp4:*",
        "http-get:*:audio/x-wav:*",
        "http-get:*:audio/flac:*",
        "http-get:*:audio/*:*",
        "http-get:*:video/*:*",
        "http-get:*:image/jpeg:*",
        "http-get:*:image/png:*",
        "http-get:*:*:*"
    ).joinToString(",")
}
