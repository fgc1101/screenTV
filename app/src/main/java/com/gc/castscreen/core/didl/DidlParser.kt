package com.gc.castscreen.core.didl

import android.util.Xml
import com.gc.castscreen.util.Logger
import com.gc.castscreen.util.TimeUtils
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

/**
 * 解析 SetAVTransportURI 的 CurrentURIMetaData(DIDL-Lite)。
 * 各家 App 的 metadata 质量参差,解析失败绝不阻塞播放,返回空结果即可。
 */
object DidlParser {

    data class DidlInfo(val title: String, val durationMs: Long)

    private val EMPTY = DidlInfo("", -1)

    fun parse(metadata: String?): DidlInfo {
        if (metadata.isNullOrBlank()) return EMPTY
        return try {
            val parser = Xml.newPullParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                setInput(StringReader(metadata))
            }
            var title = ""
            var durationMs = -1L
            var inTitle = false
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "title" -> inTitle = true
                        "res" -> {
                            if (durationMs <= 0) {
                                for (i in 0 until parser.attributeCount) {
                                    if (parser.getAttributeName(i) == "duration") {
                                        durationMs = TimeUtils.parseTimeString(parser.getAttributeValue(i))
                                    }
                                }
                            }
                        }
                    }
                    XmlPullParser.TEXT -> if (inTitle && title.isEmpty()) title = parser.text.orEmpty().trim()
                    XmlPullParser.END_TAG -> if (parser.name == "title") inTitle = false
                }
                event = parser.next()
            }
            DidlInfo(title, durationMs)
        } catch (e: Exception) {
            Logger.w("didl parse failed (ignored): ${e.message}")
            EMPTY
        }
    }
}
