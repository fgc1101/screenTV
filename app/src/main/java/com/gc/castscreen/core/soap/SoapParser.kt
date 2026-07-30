package com.gc.castscreen.core.soap

import android.util.Xml
import com.gc.castscreen.util.Logger
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

/**
 * 宽容的 SOAP 请求解析:各家 App 的命名空间前缀五花八门(u:/m:/ns0:…),
 * 一律按 localName 匹配,不校验前缀。
 */
object SoapParser {

    data class SoapAction(val name: String, val args: Map<String, String>)

    /**
     * 从请求体解析 action 与参数。失败时回退用 SOAPACTION 头中的 action 名。
     * SOAPACTION 头形如 "urn:schemas-upnp-org:service:AVTransport:1#Play"(通常带引号)
     */
    fun parse(body: String, soapActionHeader: String?): SoapAction? {
        val fromBody = parseBody(body)
        if (fromBody != null) return fromBody
        val headerName = soapActionHeader
            ?.trim()?.trim('"')
            ?.substringAfterLast('#')
            ?.takeIf { it.isNotEmpty() }
        return headerName?.let { SoapAction(it, emptyMap()) }
    }

    private fun parseBody(body: String): SoapAction? {
        if (body.isBlank()) return null
        return try {
            val parser = Xml.newPullParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                setInput(StringReader(body))
            }
            var inBody = false
            var actionName: String? = null
            var actionDepth = -1
            val args = LinkedHashMap<String, String>()
            var currentArg: String? = null
            val text = StringBuilder()

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val local = parser.name
                        when {
                            local.equals("Body", ignoreCase = true) -> inBody = true
                            inBody && actionName == null -> {
                                actionName = local
                                actionDepth = parser.depth
                            }
                            actionName != null && parser.depth == actionDepth + 1 -> {
                                currentArg = local
                                text.setLength(0)
                            }
                        }
                    }
                    XmlPullParser.TEXT -> if (currentArg != null) text.append(parser.text)
                    XmlPullParser.END_TAG -> {
                        if (currentArg != null && parser.name == currentArg && parser.depth == actionDepth + 1) {
                            args[currentArg] = text.toString()
                            currentArg = null
                        }
                    }
                }
                event = parser.next()
            }
            actionName?.let { SoapAction(it, args) }
        } catch (e: Exception) {
            Logger.w("soap parse failed: ${e.message}")
            null
        }
    }
}
