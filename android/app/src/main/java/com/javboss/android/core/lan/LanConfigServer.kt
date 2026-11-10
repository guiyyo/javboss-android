package com.javboss.android.core.lan

import com.javboss.android.core.log.AppLog
import com.javboss.android.data.settings.UiPrefs
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * 电视端局域网配置服务。
 *
 * 只在「手机扫码配置」弹窗打开期间运行：start() 起服务、stop() 关掉。
 *  - 随机端口 + 16 位一次性 token（URL 必须带，否则 403），弹窗关闭即失效；
 *  - 只接受 GET / POST，请求头 > 8KB 或 body > 4KB 直接拒绝；
 *  - 不读写任何文件，只调用 snapshot 取当前设置、applyField 写回。
 */
class LanConfigServer(
    private val snapshot: () -> UiPrefs,
    private val applyField: (key: String, value: String) -> String?,
    private val pageHtml: (String) -> String,
    /** 服务器版本/更新信息（JSON） */
    private val capsInfo: suspend () -> String = { "{}" },
    /** 动作类：日志 / 导出 / 检查更新 等（name → JSON） */
    private val actionCall: suspend (String, Map<String, String>) -> String = { _, _ -> "{}" },
    /** 电视设置页镜像（分组/行/二级菜单，JSON） */
    private val mirrorJson: suspend () -> String = { "{}" },
    private val serverInfo: suspend () -> String = { "{}" },
    private val serverCheck: suspend () -> String = { "{}" },
    /** 目录列表（JSON 数组） */
    private val dirList: suspend () -> String = { "[]" },
    /** 垃圾扫描预览：dir + 类别 → JSON */
    private val cleanupPreview: suspend (Long, List<String>) -> String = { _, _ -> "{}" },
    /** 执行清理：dir + files JSON → 结果 JSON */
    private val cleanupRun: suspend (Long, String) -> String = { _, _ -> "{}" },
    /** 目录整理：dir + 参数 → 结果 JSON */
    private val processDir: suspend (Long, Map<String, String>) -> String = { _, _ -> "{}" },
) {

    var port: Int = 0
        private set

    /** 进程内固定 token：同一个 URL 在整个应用生命周期内有效（应用重启才换） */
    val token: String = sessionToken

    private var serverSocket: ServerSocket? = null
    private var worker: Thread? = null
    private val running = AtomicBoolean(false)

    /** @return 实际端口，0 表示启动失败 */
    fun start(): Int {
        if (running.get()) return port
        return runCatching {
            // 固定端口：优先复用本进程之前用过的端口；被占用则换一个（并记住）
            val ss = runCatching { ServerSocket(sessionPort) }.getOrElse { ServerSocket(0) }
            sessionPort = ss.localPort
            serverSocket = ss
            port = ss.localPort
            running.set(true)
            worker = thread(name = "LanConfigServer", isDaemon = true) {
                while (running.get()) {
                    val socket = runCatching { ss.accept() }.getOrNull() ?: break
                    socket.use { s ->
                        runCatching { handle(s) }.onFailure { AppLog.w("LanConfig", "handle: " + it.message) }
                    }
                }
            }
            AppLog.i("LanConfig", "started on port " + port)
            port
        }.getOrElse {
            AppLog.w("LanConfig", "start failed: " + it.message)
            0
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        worker = null
        port = 0
        AppLog.i("LanConfig", "stopped")
    }

    fun url(host: String): String = "http://" + host + ":" + port + "/?t=" + token

    private fun handle(s: Socket) {
        s.soTimeout = 10_000
        val input = BufferedInputStream(s.getInputStream())
        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(" ")
        if (parts.size < 2) return respond(s.getOutputStream(), 400, "text/plain", "bad request")
        val method = parts[0].uppercase()
        val path = parts[1]

        var contentLength = 0
        var headerBytes = 0
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            headerBytes += line.length
            if (headerBytes > 8192) return respond(s.getOutputStream(), 431, "text/plain", "header too large")
            if (line.lowercase().startsWith("content-length:")) {
                contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
            }
        }
        if (contentLength > 4096) return respond(s.getOutputStream(), 413, "text/plain", "too large")
        val body = if (contentLength > 0) {
            val buf = ByteArray(contentLength)
            var read = 0
            while (read < contentLength) {
                val n = input.read(buf, read, contentLength - read)
                if (n <= 0) break
                read += n
            }
            String(buf, 0, read, Charsets.UTF_8)
        } else ""

        val rawPath = path.substringBefore('?')
        val query = path.substringAfter('?', "")
        val params = parseQuery(query)
        if (params["t"] != token) {
            return respond(s.getOutputStream(), 403, "text/plain; charset=utf-8", "token invalid")
        }
        val form = parseQuery(body)
        val settingsForm = form
        when {
            rawPath == "/" || rawPath == "/index.html" ->
                respond(s.getOutputStream(), 200, "text/html; charset=utf-8", pageHtml(token))
            rawPath == "/api/settings" && method == "GET" ->
                respond(s.getOutputStream(), 200, "application/json; charset=utf-8", TvConfigValues.toJson(snapshot()))
            rawPath == "/api/settings" && method == "POST" -> {
                val form = settingsForm
                val entry = form.entries.firstOrNull()
                if (entry == null) {
                    return respond(s.getOutputStream(), 400, "application/json; charset=utf-8", "{\"err\":\"missing key\"}")
                }
                val error = applyField(entry.key, entry.value)
                val payload = if (error == null) "{\"ok\":true}"
                else "{\"err\":\"" + error.replace("\"", "") + "\"}"
                respond(s.getOutputStream(), 200, "application/json; charset=utf-8", payload)
            }
            // ---- 服务器 / 目录工具（电视端通过手机网页操作） ----
            rawPath == "/api/server" && method == "GET" ->
                respond(s.getOutputStream(), 200, "application/json; charset=utf-8", runBlockingJson(serverInfo))
            rawPath == "/api/server/check" && method == "POST" ->
                respond(s.getOutputStream(), 200, "application/json; charset=utf-8", runBlockingJson(serverCheck))
            rawPath == "/api/action" && method == "POST" -> {
                val name = form.get("name").orEmpty()
                respond(
                    s.getOutputStream(), 200, "application/json; charset=utf-8",
                    runBlockingJson { actionCall(name, form) },
                )
            }
            rawPath == "/api/tv/mirror" && method == "GET" ->
                respond(s.getOutputStream(), 200, "application/json; charset=utf-8", runBlockingJson(mirrorJson))
            rawPath == "/api/caps" && method == "GET" ->
                respond(s.getOutputStream(), 200, "application/json; charset=utf-8", runBlockingJson(capsInfo))
            rawPath == "/api/dirs" && method == "GET" ->
                respond(s.getOutputStream(), 200, "application/json; charset=utf-8", runBlockingJson(dirList))
            rawPath == "/api/cleanup/preview" && method == "POST" -> {
                val dirId = form.get("dir")?.toLongOrNull() ?: 0L
                val cats = form.get("cats").orEmpty().split(',').filter { it.isNotBlank() }
                respond(
                    s.getOutputStream(), 200, "application/json; charset=utf-8",
                    runBlockingJson { cleanupPreview(dirId, cats) },
                )
            }
            rawPath == "/api/cleanup/run" && method == "POST" -> {
                val dirId = form.get("dir")?.toLongOrNull() ?: 0L
                val filesJson = form.get("files").orEmpty()
                respond(
                    s.getOutputStream(), 200, "application/json; charset=utf-8",
                    runBlockingJson { cleanupRun(dirId, filesJson) },
                )
            }
            rawPath == "/api/process" && method == "POST" -> {
                val dirId = form.get("dir")?.toLongOrNull() ?: 0L
                respond(
                    s.getOutputStream(), 200, "application/json; charset=utf-8",
                    runBlockingJson { processDir(dirId, form) },
                )
            }
            rawPath == "/favicon.ico" -> respond(s.getOutputStream(), 204, "text/plain", "")
            else -> respond(s.getOutputStream(), 404, "text/plain; charset=utf-8", "not found")
        }
    }

    private fun runBlockingJson(block: suspend () -> String): String = try {
        kotlinx.coroutines.runBlocking { block() }
    } catch (e: Throwable) {
        "{\"err\":\"" + (e.message ?: "failed").replace("\"", "") + "\"}"
    }

    private fun respond(out: OutputStream, code: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 " + code + " " + reason(code) + "\r\n" +
            "Content-Type: " + contentType + "\r\n" +
            "Content-Length: " + bytes.size + "\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        runCatching {
            out.write(head.toByteArray(Charsets.UTF_8))
            out.write(bytes)
            out.flush()
        }
    }

    private fun reason(code: Int): String = when (code) {
        200 -> "OK"
        204 -> "No Content"
        400 -> "Bad Request"
        403 -> "Forbidden"
        404 -> "Not Found"
        413 -> "Payload Too Large"
        431 -> "Request Header Fields Too Large"
        else -> "Error"
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == 10) {
                if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') sb.setLength(sb.length - 1)
                return sb.toString()
            }
            sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split('&').mapNotNull { pair ->
            if (pair.isBlank()) return@mapNotNull null
            val idx = pair.indexOf('=')
            val k = if (idx < 0) pair else pair.substring(0, idx)
            val v = if (idx < 0) "" else pair.substring(idx + 1)
            runCatching { URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8") }.getOrNull()
        }.toMap()
    }

    companion object {
        /** 进程级固定端口/token（应用退出即失效） */
        private var sessionPort: Int = 0
        private var sessionToken: String = UUID.randomUUID().toString().replace("-", "").take(16)

        /** 复用的固定端口（0 = 还没确定） */
        fun currentPort(): Int = sessionPort

        /** 进程内单例：整个应用生命周期只跑一个服务，端口常开 */
        @Volatile
        private var singleton: LanConfigServer? = null

        /**
         * 启动（或复用）常开服务。切换菜单、退出设置页都不会停；
         * 只有应用进程结束时端口才释放。
         */
        fun ensureStarted(
            snapshot: () -> UiPrefs,
            applyField: (String, String) -> String?,
            pageHtml: (String) -> String,
            capsInfo: suspend () -> String,
            actionCall: suspend (String, Map<String, String>) -> String,
            mirrorJson: suspend () -> String,
            serverInfo: suspend () -> String,
            serverCheck: suspend () -> String,
            dirList: suspend () -> String,
            cleanupPreview: suspend (Long, List<String>) -> String,
            cleanupRun: suspend (Long, String) -> String,
            processDir: suspend (Long, Map<String, String>) -> String,
        ): LanConfigServer {
            val existing = singleton
            if (existing != null && existing.port > 0) return existing
            val server = LanConfigServer(
                snapshot, applyField, pageHtml, capsInfo, actionCall, mirrorJson,
                serverInfo, serverCheck, dirList, cleanupPreview, cleanupRun, processDir,
            )
            server.start()
            singleton = server
            return server
        }

        fun current(): LanConfigServer? = singleton
        /** 取本机局域网 IPv4（优先 192.168/10./172.16-31 网段）。 */
        fun lanIp(): String? = runCatching {
            val candidates = ArrayList<String>()
            for (nif in NetworkInterface.getNetworkInterfaces()) {
                if (!nif.isUp || nif.isLoopback) continue
                for (addr in nif.inetAddresses) {
                    if (addr !is Inet4Address || addr.isLoopbackAddress) continue
                    val ip = addr.hostAddress ?: continue
                    candidates.add(ip)
                }
            }
            candidates.firstOrNull { it.startsWith("192.168.") }
                ?: candidates.firstOrNull { it.startsWith("10.") }
                ?: candidates.firstOrNull { it.startsWith("172.") }
                ?: candidates.firstOrNull()
        }.getOrNull()
    }
}
