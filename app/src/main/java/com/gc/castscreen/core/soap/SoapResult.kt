package com.gc.castscreen.core.soap

/** SOAP action 处理结果:成功出参 或 UPnP 错误 */
sealed class SoapResult {
    data class Ok(val outArgs: Map<String, String> = emptyMap()) : SoapResult()
    data class Fault(val code: Int, val description: String) : SoapResult()

    companion object {
        val OK_EMPTY = Ok()
        fun invalidAction() = Fault(401, "Invalid Action")
        fun invalidArgs() = Fault(402, "Invalid Args")
    }
}
