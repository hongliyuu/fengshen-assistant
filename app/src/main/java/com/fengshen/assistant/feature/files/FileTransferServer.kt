package com.fengshen.assistant.feature.files

import android.content.Context
import android.webkit.MimeTypeMap
import com.fengshen.assistant.core.LocalAdb
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

private const val LIST_TIMEOUT_MS = 15_000
private const val OP_TIMEOUT_MS = 60_000
private const val HTTP_READ_TIMEOUT_MS = 30_000
private const val MAX_HEADER_LINE = 8192
private const val MAX_HEADERS = 100
private const val MARK_DIR_OK = "__TF_DIR_OK__"
private const val MARK_DIR_ERR = "__TF_DIR_ERR__"
private const val MARK_OP_OK = "__TF_OP_OK__"
private val PORT_RANGE = 8080..8090

private data class TransferEntry(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedEpochSec: Long,
)

private data class HttpRequest(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    val input: InputStream,
)

/** 局域网文件互传 HTTP 服务：只暴露启动时固定的共享目录，文件操作复用本机 ADB root shell。 */
class FileTransferServer(
    private val context: Context,
    private val sharedRoot: String,
) {
    @Volatile
    private var running = false
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var executor: ExecutorService? = null

    val port: Int
        get() = serverSocket?.localPort ?: 0

    /** 绑定端口并启动接收线程；端口 8080 起自动向后尝试 */
    fun start() {
        var bound: ServerSocket? = null
        var lastError: IOException? = null
        for (candidatePort in PORT_RANGE) {
            try {
                bound = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(candidatePort))
                }
                break
            } catch (error: IOException) {
                lastError = error
            }
        }
        val socket = bound ?: throw IOException("no available port", lastError)
        serverSocket = socket
        running = true
        executor = Executors.newCachedThreadPool()
        acceptThread = Thread({ acceptLoop(socket) }, "file-transfer-http").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { executor?.shutdownNow() }
        executor = null
        acceptThread = null
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client = try {
                socket.accept()
            } catch (_: SocketException) {
                break
            } catch (_: IOException) {
                continue
            }
            try {
                executor?.execute { handleClient(client) }
            } catch (_: RejectedExecutionException) {
                runCatching { client.close() }
            }
        }
    }

    private fun handleClient(socket: Socket) {
        socket.use { client ->
            runCatching { client.soTimeout = HTTP_READ_TIMEOUT_MS }
            val output = BufferedOutputStream(client.getOutputStream())
            try {
                val input = BufferedInputStream(client.getInputStream())
                val request = parseRequest(input) ?: run {
                    respondText(output, 400, "Bad Request", "请求无效")
                    return
                }
                if (request.headers["expect"]?.contains("100-continue", ignoreCase = true) == true) {
                    output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                    output.flush()
                }
                when {
                    request.method == "GET" && (request.path == "/" || request.path == "/index.html") -> {
                        handleIndex(request, output)
                    }

                    request.method == "GET" && request.path == "/download" -> {
                        handleDownload(request, output)
                    }

                    request.method == "POST" && request.path == "/upload" -> {
                        handleUpload(request, output)
                    }

                    else -> respondText(output, 404, "Not Found", "页面不存在")
                }
            } catch (_: Throwable) {
                runCatching { respondText(output, 500, "Internal Server Error", "服务器内部错误") }
            } finally {
                runCatching { output.flush() }
            }
        }
    }

    private fun parseRequest(input: InputStream): HttpRequest? {
        val requestLine = readLine(input) ?: return null
        val parts = requestLine.split(' ', limit = 3)
        if (parts.size < 2) return null
        val method = parts[0].uppercase(Locale.ROOT)
        val target = parts[1]
        val question = target.indexOf('?')
        val path = if (question >= 0) target.substring(0, question) else target
        val rawQuery = if (question >= 0) target.substring(question + 1) else ""
        val headers = linkedMapOf<String, String>()
        repeat(MAX_HEADERS) {
            val line = readLine(input) ?: return null
            if (line.isEmpty()) return HttpRequest(method, path, parseQuery(rawQuery), headers, input)
            val colon = line.indexOf(':')
            if (colon <= 0) return@repeat
            headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] =
                line.substring(colon + 1).trim()
        }
        return null
    }

    private fun readLine(input: InputStream): String? {
        val buffer = ByteArrayOutputStream()
        while (true) {
            val value = input.read()
            if (value == -1) {
                return if (buffer.size() == 0) null else buffer.toString(StandardCharsets.UTF_8.name())
            }
            if (value == '\n'.code) {
                val bytes = buffer.toByteArray()
                val length = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) {
                    bytes.size - 1
                } else {
                    bytes.size
                }
                return String(bytes, 0, length, StandardCharsets.UTF_8)
            }
            buffer.write(value)
            if (buffer.size() > MAX_HEADER_LINE) throw IOException("header line too long")
        }
    }

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val result = linkedMapOf<String, String>()
        raw.split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val equal = pair.indexOf('=')
            val rawKey = if (equal >= 0) pair.substring(0, equal) else pair
            val rawValue = if (equal >= 0) pair.substring(equal + 1) else ""
            val key = runCatching { URLDecoder.decode(rawKey, "UTF-8") }.getOrDefault(rawKey)
            val value = runCatching { URLDecoder.decode(rawValue, "UTF-8") }.getOrDefault(rawValue)
            result[key] = value
        }
        return result
    }

    private fun handleIndex(request: HttpRequest, output: OutputStream) {
        val relativePath = normalizeRelative(request.query["path"].orEmpty())
        if (relativePath == null) {
            respondText(output, 400, "Bad Request", "路径无效")
            return
        }
        val directory = absolutePath(relativePath)
        val entries = listDirectory(relativePath) ?: run {
            respondText(output, 404, "Not Found", "无法读取目录")
            return
        }
        val html = buildIndexHtml(relativePath, directory, entries)
        respondText(output, 200, "OK", html, "text/html; charset=utf-8")
    }

    private fun buildIndexHtml(
        relativePath: String,
        directory: String,
        entries: List<TransferEntry>,
    ): String {
        val parent = if (relativePath.isEmpty()) null else relativePath.substringBeforeLast('/', "")
        val rows = buildString {
            if (relativePath.isNotEmpty() && parent != null) {
                val parentHref = if (parent.isEmpty()) "/" else "/?path=${encodeQuery(parent)}"
                append("<tr><td><a href=\"").append(parentHref).append("\">..</a></td><td>-</td></tr>")
            }
            entries.forEach { entry ->
                val encoded = encodeQuery(entry.relativePath)
                if (entry.isDirectory) {
                    append("<tr><td><a href=\"/?path=").append(encoded).append("\">")
                        .append(htmlEscape(entry.name)).append("/</a></td><td>-</td></tr>")
                } else {
                    val size = formatSize(entry.sizeBytes)
                    val time = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
                        .format(Date(entry.modifiedEpochSec * 1000L))
                    append("<tr><td><a class=\"file\" href=\"/download?path=").append(encoded).append("\">")
                        .append(htmlEscape(entry.name)).append("</a></td><td>")
                        .append(size).append("<br><span class=\"time\">").append(time)
                        .append("</span></td></tr>")
                }
            }
        }
        val displayPath = if (relativePath.isEmpty()) {
            directory
        } else {
            "${sharedRoot.trimEnd('/')}/$relativePath"
        }
        return """
            <!doctype html>
            <html lang="zh-CN">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>风神助手 - 文件互传</title>
            <style>
            *{box-sizing:border-box}body{margin:0;background:#f4f6f9;color:#1b2430;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif}
            .wrap{max-width:920px;margin:0 auto;padding:20px}
            h1{font-size:22px;margin:0 0 8px}.path{color:#5f6b7a;font-size:14px;word-break:break-all}
            .bar{display:flex;flex-wrap:wrap;gap:12px;align-items:center;margin:16px 0}
            .upload{display:inline-block;background:#246bfd;color:#fff;padding:10px 16px;border-radius:10px;cursor:pointer;font-size:15px}
            .upload input{display:none}
            .status{font-size:14px;color:#5f6b7a}
            table{width:100%;border-collapse:collapse;background:#fff;border-radius:14px;overflow:hidden;box-shadow:0 2px 10px rgba(20,40,80,.06)}
            th,td{text-align:left;padding:13px 16px;border-bottom:1px solid #edf0f4;font-size:15px}
            th{background:#f8fafc;color:#5f6b7a;font-weight:500}
            tr:last-child td{border-bottom:0}a{color:#1b56d6;text-decoration:none}a:hover{text-decoration:underline}
            .file{font-weight:500}.time{font-size:12px;color:#8a96a6}td:last-child{width:120px;white-space:nowrap;color:#5f6b7a}
            .empty{text-align:center;color:#8a96a6;padding:28px}
            </style>
            </head>
            <body><div class="wrap">
            <h1>文件互传</h1>
            <div class="path">共享目录：${htmlEscape(displayPath)}</div>
            <div class="bar">
              <label class="upload">选择文件上传<input id="picker" type="file" multiple onchange="uploadFiles(this.files)"></label>
              <span id="status" class="status"></span>
            </div>
            <table><thead><tr><th>名称</th><th>大小 / 时间</th></tr></thead><tbody>
            ${rows.ifEmpty { "<tr><td colspan=\"2\" class=\"empty\">目录为空</td></tr>" }}
            </tbody></table>
            </div>
            <script>
            const currentPath = new URLSearchParams(location.search).get('path') || '';
            async function uploadFiles(files) {
              if (!files || !files.length) return;
              const status = document.getElementById('status');
              for (let i = 0; i < files.length; i++) {
                const file = files[i];
                status.textContent = '正在上传 ' + (i + 1) + '/' + files.length + '：' + file.name;
                try {
                  const res = await fetch('/upload?path=' + encodeURIComponent(currentPath) + '&name=' + encodeURIComponent(file.name), { method: 'POST', body: file });
                  if (!res.ok) {
                    status.textContent = '上传失败：' + file.name + '（' + (await res.text()) + '）';
                    return;
                  }
                } catch (e) {
                  status.textContent = '上传失败：' + file.name;
                  return;
                }
              }
              status.textContent = '上传完成，正在刷新…';
              location.reload();
            }
            </script></body></html>
        """.trimIndent()
    }

    private fun handleDownload(request: HttpRequest, output: OutputStream) {
        val relativePath = normalizeRelative(request.query["path"].orEmpty())
        if (relativePath.isNullOrEmpty()) {
            respondText(output, 404, "Not Found", "文件不存在")
            return
        }
        val target = absolutePath(relativePath)
        val fileName = relativePath.substringAfterLast('/')
        val cacheDir = File(context.cacheDir, "transfer_download")
        val temp = File(cacheDir, fileName)
        val copyCommand = "rm -rf ${shellQuote(cacheDir.absolutePath)} && " +
            "mkdir -p ${shellQuote(cacheDir.absolutePath)} && " +
            "cp ${shellQuote(target)} ${shellQuote(temp.absolutePath)} && " +
            "chmod 644 ${shellQuote(temp.absolutePath)} && echo $MARK_OP_OK"
        val copied = LocalAdb.execShell(copyCommand, OP_TIMEOUT_MS).getOrNull().orEmpty().contains(MARK_OP_OK)
        if (!copied || !temp.isFile) {
            runCatching { LocalAdb.execShell("rm -rf ${shellQuote(cacheDir.absolutePath)}", OP_TIMEOUT_MS) }
            respondText(output, 404, "Not Found", "文件不存在或无法读取")
            return
        }
        try {
            val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
                ?: "application/octet-stream"
            val encodedName = encodeQuery(fileName)
            val fallbackName = if (extension.isEmpty()) "download" else "download.$extension"
            val headers = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: ").append(mimeType).append("\r\n")
                append("Content-Length: ").append(temp.length()).append("\r\n")
                append("Content-Disposition: attachment; filename=\"").append(fallbackName)
                    .append("\"; filename*=UTF-8''").append(encodedName).append("\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(headers.toByteArray(StandardCharsets.ISO_8859_1))
            FileInputStream(temp).use { fileInput ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = fileInput.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
            }
            output.flush()
        } finally {
            temp.delete()
            runCatching { LocalAdb.execShell("rm -rf ${shellQuote(cacheDir.absolutePath)}", OP_TIMEOUT_MS) }
        }
    }

    private fun handleUpload(request: HttpRequest, output: OutputStream) {
        val relativePath = normalizeRelative(request.query["path"].orEmpty())
        val name = sanitizeUploadName(request.query["name"].orEmpty())
        val contentLength = request.headers["content-length"]?.toLongOrNull()
        if (relativePath == null || name == null || contentLength == null || contentLength < 0) {
            respondText(output, 400, "Bad Request", "上传参数无效")
            return
        }
        val directory = absolutePath(relativePath)
        val dirExists = LocalAdb.execShell(
            "if [ -d ${shellQuote(directory)} ]; then echo ok; fi",
            LIST_TIMEOUT_MS,
        ).getOrNull().orEmpty().contains("ok")
        if (!dirExists) {
            respondText(output, 404, "Not Found", "目标目录不存在")
            return
        }
        val existing = listDirectory(relativePath) ?: run {
            respondText(output, 500, "Internal Server Error", "无法读取目标目录")
            return
        }
        val uploadDir = File(context.cacheDir, "transfer_upload").apply { mkdirs() }
        val temp = File(uploadDir, UUID.randomUUID().toString())
        try {
            FileOutputStream(temp).use { fileOutput ->
                val buffer = ByteArray(16 * 1024)
                var remaining = contentLength
                while (remaining > 0) {
                    val read = request.input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read <= 0) throw IOException("upload ended early")
                    fileOutput.write(buffer, 0, read)
                    remaining -= read
                }
            }
            temp.setReadable(true, false)
            val taken = existing.map { it.name }.toMutableSet()
            val destinationName = uniqueName(name, taken)
            val destination = if (relativePath.isEmpty()) {
                joinPath(sharedRoot, destinationName)
            } else {
                joinPath(directory, destinationName)
            }
            val uploadCommand = "cp -p ${shellQuote(temp.absolutePath)} ${shellQuote(destination)} && " +
                "(chmod 644 ${shellQuote(destination)} 2>/dev/null || true) && echo $MARK_OP_OK"
            val saved = LocalAdb.execShell(uploadCommand, OP_TIMEOUT_MS).getOrNull().orEmpty().contains(MARK_OP_OK)
            if (!saved) {
                respondText(output, 500, "Internal Server Error", "保存文件失败")
                return
            }
            respondText(output, 200, "OK", "OK")
        } catch (_: Throwable) {
            respondText(output, 400, "Bad Request", "上传中断")
        } finally {
            temp.delete()
        }
    }

    private fun listDirectory(relativePath: String): List<TransferEntry>? {
        val directory = absolutePath(relativePath)
        val command = "if cd ${shellQuote(directory)} 2>/dev/null; then echo $MARK_DIR_OK; " +
            "for f in * .[!.]* ..?*; do [ -e \"\$f\" ] || continue; " +
            "stat -Lc '%F|%s|%Y|%n' \"\$f\" 2>/dev/null; done; " +
            "else echo $MARK_DIR_ERR; fi"
        val output = LocalAdb.execShell(command, LIST_TIMEOUT_MS).getOrNull() ?: return null
        if (output.contains(MARK_DIR_ERR)) return null
        val content = output.substringAfter(MARK_DIR_OK, "")
        val entries = content.lineSequence().mapNotNull { line ->
            val clean = line.trimEnd('\r')
            if (clean.isEmpty()) return@mapNotNull null
            val parts = clean.split("|", limit = 4)
            if (parts.size < 4 || parts[3].isEmpty()) return@mapNotNull null
            val name = parts[3]
            TransferEntry(
                name = name,
                relativePath = if (relativePath.isEmpty()) name else "$relativePath/$name",
                isDirectory = parts[0].contains("directory", ignoreCase = true),
                sizeBytes = parts[1].toLongOrNull() ?: 0L,
                modifiedEpochSec = parts[2].toLongOrNull() ?: 0L,
            )
        }.toList()
        val collator = Collator.getInstance(Locale.CHINA)
        return entries.sortedWith { first, second ->
            if (first.isDirectory != second.isDirectory) {
                if (first.isDirectory) -1 else 1
            } else {
                collator.compare(first.name, second.name)
            }
        }
    }

    private fun respondText(
        output: OutputStream,
        code: Int,
        status: String,
        body: String,
        contentType: String = "text/plain; charset=utf-8",
    ) {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(code).append(' ').append(status).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.ISO_8859_1))
        output.write(bytes)
        output.flush()
    }

    private fun normalizeRelative(raw: String): String? {
        val trimmed = raw.trim().trim('/')
        if (trimmed.isEmpty()) return ""
        if (trimmed.contains('\u0000') || trimmed.contains('\\')) return null
        val parts = trimmed.split('/')
        if (parts.any { it.isEmpty() || it == "." || it == ".." }) return null
        return parts.joinToString("/")
    }

    private fun absolutePath(relativePath: String): String {
        if (relativePath.isEmpty()) return sharedRoot
        return if (sharedRoot == "/") "/$relativePath" else "${sharedRoot.trimEnd('/')}/$relativePath"
    }

    private fun joinPath(directory: String, name: String): String {
        return if (directory == "/") "/$name" else "${directory.trimEnd('/')}/$name"
    }

    private fun sanitizeUploadName(raw: String): String? {
        val name = raw.trim()
        if (name.isEmpty() || name == "." || name == "..") return null
        if (name.contains('/') || name.contains('\\') || name.contains('\u0000')) return null
        if (name.any { it.code < 32 || it.code == 127 }) return null
        return name
    }

    private fun uniqueName(name: String, taken: MutableSet<String>): String {
        if (name !in taken) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val extension = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (true) {
            val candidate = "$base ($index)$extension"
            if (candidate !in taken) return candidate
            index++
        }
    }

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun htmlEscape(value: String): String = buildString {
        value.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unitIndex = -1
        while (value >= 1024 && unitIndex < units.lastIndex) {
            value /= 1024
            unitIndex++
        }
        return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
}
