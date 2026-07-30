package com.gc.castscreen.core.soap

import com.gc.castscreen.core.UpnpConst

/** ConnectionManager:1:规范必需,部分 App 投屏前会探测 Sink 能力 */
class ConnectionManagerHandler {

    fun handle(action: SoapParser.SoapAction): SoapResult {
        return when (action.name) {
            "GetProtocolInfo" -> SoapResult.Ok(
                mapOf("Source" to "", "Sink" to UpnpConst.SINK_PROTOCOL_INFO)
            )

            "GetCurrentConnectionIDs" -> SoapResult.Ok(mapOf("ConnectionIDs" to "0"))

            "GetCurrentConnectionInfo" -> SoapResult.Ok(
                mapOf(
                    "RcsID" to "0",
                    "AVTransportID" to "0",
                    "ProtocolInfo" to "",
                    "PeerConnectionManager" to "",
                    "PeerConnectionID" to "-1",
                    "Direction" to "Input",
                    "Status" to "OK"
                )
            )

            else -> SoapResult.invalidAction()
        }
    }
}
