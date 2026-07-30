package com.gc.castscreen.core.http

import com.gc.castscreen.core.UpnpConst
import com.gc.castscreen.util.Logger
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 极简 HTTP/1.1 服务器。
 * 自研原因:GENA 需要 SUBSCRIBE/UNSUBSCRIBE 方法,NanoHTTPD 的 Method 枚举不含它们(会直接 400)。
 * 仅做本项目需要的最小集:按 Content-Length 读 body、响应后 Connection: close。
 */
class MicroHttpServer(
    preferredPort: Int,
    private val handler: (HttpRequest) -> HttpResponse
) {
    class HttpRequest(
        val method: String,
        val path: String,
        /** header 名统一小写 */
        val headers: Map<String, String>,
        val body: ByteArray,
        val remoteIp: String
    ) {
        fun header(name: String): String? = headers[name.lowercase(Locale.US)]
        fun bodyText(): String = String(body, Charsets.UTF_8)
    }

    class HttpResponse(
        val status: Int,
        val statusText: String,
        val contentType: String? = null,
        val body: ByteArray = ByteArray(0),
        val extraHeaders: Map<String, String> = emptyMap()
    ) {
        companion object {
            fun ok(contentType: String, body: String, extra: Map<String, String> = emptyMap()) =
                HttpResponse(200, "OK", contentType, body.toByteArray(Charsets.UTF_8), extra)

            fun okNoBody(extra: Map<String, String> = emptyMap()) =
                HttpResponse(200, "OK", null, ByteArray(0), extra)

            fun notFound() = HttpResponse(404, "Not Found")

            fun badRequest() = HttpResponse(400, "Bad Request")

            fun error(status: Int, statusText: String, contentType: String? = null, body: String = "") =
                HttpResponse(status, statusText, contentType, body.toByteArray(Charsets.UTF_8))
        }
    }

    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val executor = Executors.newCachedThreadPool { r ->
        Thread(r, "http-worker").apply { isDaemon = true }
    }

    @Volatile
    private var running = false

    /** 实际监听端口(首选端口被占用时向后顺延) */
    var port: Int = preferredPort
        private set

    @Synchronized
    fun start() {
        if (running) return
        var lastErr: Exception? = null
        for (offset in 0 until 10) {
            try {
                serverSocket = ServerSocket(port + offset).apply { reuseAddress = true }
                port += offset
                lastErr = null
                break
            } catch (e: IOException) {
                lastErr = e
            }
        }
        if (serverSocket == null) {
            Logger.e("http server bind failed", lastErr)
            return
        }
        running = true
        acceptThread = Thread({ acceptLoop() }, "http-accept").apply {
            isDaemon = true
            start()
        }
        Logger.i("HTTP server listening on :$port")
    }

    @Synchronized
    fun stop() {
        running = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        acceptThread = null
        Logger.i("HTTP server stopped")
    }

    private fun acceptLoop() {
        val ss = serverSocket ?: return
        while (running) {
            try {
                val socket = ss.accept()
                executor.execute { handleConnection(socket) }
            } catch (e: IOException) {
                if (running) Logger.w("http accept error: ${e.message}")
            }
        }
    }

    private fun handleConnection(socket: Socket) {
        try {
            socket.soTimeout = 15000
            val input = BufferedInputStream(socket.getInputStream())
            val request = parseRequest(input, socket) ?: run {
                writeResponse(socket, HttpResponse.badRequest())
                return
            }
            Logger.d("HTTP ${request.method} ${request.path} from ${request.remoteIp}")
            val response = try {
                handler(request)
            } catch (e: Exception) {
                Logger.e("http handler error for ${request.method} ${request.path}", e)
                HttpResponse.error(500, "Internal Server Error")
            }
            writeResponse(socket, response)
        } catch (e: Exception) {
            Logger.w("http connection error: ${e.message}")
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun parseRequest(input: InputStream, socket: Socket): HttpRequest? {
        val requestLine = readLine(input) ?: return null
        val parts = requestLine.trim().split(" ")
        if (parts.size < 3) return null
        val method = parts[0].uppercase(Locale.US)
        // path 可能是绝对 URI(部分控制点),取 path 部分
        var path = parts[1]
        if (path.startsWith("http://", ignoreCase = true)) {
            val idx = path.indexOf('/', 7)
            path = if (idx >= 0) path.substring(idx) else "/"
        }
        // 去掉 query(本服务不用)
        val q = path.indexOf('?')
        if (q >= 0) path = path.substring(0, q)

        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: return null
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase(Locale.US)] = line.substring(idx + 1).trim()
            }
        }

        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        val body = if (contentLength > 0) {
            if (contentLength > MAX_BODY) return null
            val buf = ByteArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val n = input.read(buf, read, contentLength - read)
                if (n < 0) break
                read += n
            }
            if (read < contentLength) buf.copyOf(read) else buf
        } else ByteArray(0)

        return HttpRequest(method, path, headers, body, socket.inetAddress?.hostAddress ?: "")
    }

    /** 按字节读一行(CRLF 或 LF 结尾),避免 Reader 预读吃掉 body */
    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder(96)
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) break
            if (c != '\r'.code) sb.append(c.toChar())
            if (sb.length > 8192) return null
        }
        return sb.toString()
    }

    private fun writeResponse(socket: Socket, resp: HttpResponse) {
        try {
            val out = socket.getOutputStream()
            val head = buildString {
                append("HTTP/1.1 ${resp.status} ${resp.statusText}\r\n")
                append("SERVER: ${UpnpConst.SERVER_HEADER}\r\n")
                if (resp.contentType != null) append("CONTENT-TYPE: ${resp.contentType}\r\n")
                append("CONTENT-LENGTH: ${resp.body.size}\r\n")
                for ((k, v) in resp.extraHeaders) append("$k: $v\r\n")
                append("CONNECTION: close\r\n")
                append("\r\n")
            }
            out.write(head.toByteArray(Charsets.ISO_8859_1))
            if (resp.body.isNotEmpty()) out.write(resp.body)
            out.flush()
        } catch (e: Exception) {
            Logger.w("http write error: ${e.message}")
        }
    }

    companion object {
        private const val MAX_BODY = 512 * 1024
    }
}
