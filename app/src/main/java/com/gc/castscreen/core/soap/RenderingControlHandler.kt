package com.gc.castscreen.core.soap

import com.gc.castscreen.service.VolumeController

/** RenderingControl:1:音量/静音,Channel 一律按 Master 处理 */
class RenderingControlHandler(private val volume: VolumeController) {

    fun handle(action: SoapParser.SoapAction): SoapResult {
        val args = action.args
        return when (action.name) {
            "SetVolume" -> {
                val v = args["DesiredVolume"]?.trim()?.toIntOrNull() ?: return SoapResult.invalidArgs()
                volume.setVolume(v)
                SoapResult.OK_EMPTY
            }

            "GetVolume" -> SoapResult.Ok(mapOf("CurrentVolume" to volume.getVolume().toString()))

            "SetMute" -> {
                val desired = args["DesiredMute"]?.trim().orEmpty()
                volume.setMute(desired == "1" || desired.equals("true", ignoreCase = true))
                SoapResult.OK_EMPTY
            }

            "GetMute" -> SoapResult.Ok(mapOf("CurrentMute" to if (volume.getMute()) "1" else "0"))

            "ListPresets" -> SoapResult.Ok(mapOf("CurrentPresetNameList" to "FactoryDefaults"))

            "SelectPreset" -> SoapResult.OK_EMPTY

            else -> SoapResult.invalidAction()
        }
    }
}
