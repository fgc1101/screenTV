package com.gc.castscreen.core.soap

import com.gc.castscreen.util.XmlUtils

/** SOAP 响应/错误报文构造 */
object SoapXml {

    const val CONTENT_TYPE = "text/xml; charset=\"utf-8\""

    /** 成功响应:<u:XxxResponse> 包含出参 */
    fun response(serviceType: String, actionName: String, outArgs: Map<String, String> = emptyMap()): String {
        val argsXml = outArgs.entries.joinToString("") { (k, v) ->
            "<$k>${XmlUtils.escape(v)}</$k>"
        }
        return """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body>
<u:${actionName}Response xmlns:u="$serviceType">$argsXml</u:${actionName}Response>
</s:Body>
</s:Envelope>
"""
    }

    /** UPnP 错误(SOAP Fault),常用 code:401 无效Action / 402 无效参数 / 701 无效状态转换 / 716 资源未找到 */
    fun fault(errorCode: Int, errorDescription: String): String {
        return """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
<s:Body>
<s:Fault>
<faultcode>s:Client</faultcode>
<faultstring>UPnPError</faultstring>
<detail>
<UPnPError xmlns="urn:schemas-upnp-org:control-1-0">
<errorCode>$errorCode</errorCode>
<errorDescription>${XmlUtils.escape(errorDescription)}</errorDescription>
</UPnPError>
</detail>
</s:Fault>
</s:Body>
</s:Envelope>
"""
    }
}
