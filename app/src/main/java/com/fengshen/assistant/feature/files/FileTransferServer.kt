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

                    request.method == "POST" && request.path == "/mkdir" -> {
                        handleMkdir(request, output)
                    }

                    request.method == "POST" && request.path == "/rename" -> {
                        handleRename(request, output)
                    }

                    request.method == "POST" && request.path == "/delete" -> {
                        handleDelete(request, output)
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
        val searchQuery = request.query["q"].orEmpty().trim()
        val entries = if (searchQuery.isEmpty()) {
            listDirectory(relativePath)
        } else {
            searchDirectory(relativePath, searchQuery)
        } ?: run {
            respondText(output, 404, "Not Found", "无法读取目录")
            return
        }
        val html = buildIndexHtml(relativePath, directory, entries, searchQuery)
        respondText(output, 200, "OK", html, "text/html; charset=utf-8")
    }

    private fun buildIndexHtml(
        relativePath: String,
        directory: String,
        entries: List<TransferEntry>,
        searchQuery: String,
    ): String {
        val parent = if (relativePath.isEmpty()) null else relativePath.substringBeforeLast('/', "")
        val searching = searchQuery.isNotEmpty()
        val rows = buildString {
            if (!searching && relativePath.isNotEmpty() && parent != null) {
                val parentHref = if (parent.isEmpty()) "/" else "/?path=${encodeQuery(parent)}"
                append("<tr><td><a class=\"parent\" href=\"").append(parentHref)
                    .append("\">↑ 返回上一级</a></td><td class=\"detail\">上一级目录</td><td></td></tr>")
            }
            entries.forEach { entry ->
                val encoded = encodeQuery(entry.relativePath)
                val displayName = if (searching) {
                    entry.relativePath + if (entry.isDirectory) "/" else ""
                } else {
                    entry.name + if (entry.isDirectory) "/" else ""
                }
                val link = if (entry.isDirectory) "/?path=$encoded" else "/download?path=$encoded"
                val detail = if (entry.isDirectory) {
                    "文件夹"
                } else {
                    val size = formatSize(entry.sizeBytes)
                    val time = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
                        .format(Date(entry.modifiedEpochSec * 1000L))
                    "$size<br><span class=\"time\">$time</span>"
                }
                append("<tr><td><a class=\"")
                    .append(if (entry.isDirectory) "folder" else "file")
                    .append("\" href=\"").append(link).append("\">")
                    .append(htmlEscape(displayName)).append("</a></td><td class=\"detail\">")
                    .append(detail).append("</td><td class=\"actions\">")
                    .append("<button class=\"mini\" data-path=\"").append(htmlEscape(entry.relativePath))
                    .append("\" data-name=\"").append(htmlEscape(entry.name))
                    .append("\" onclick=\"renameEntry(this.dataset.path, this.dataset.name)\">重命名</button>")
                    .append("<button class=\"mini danger\" data-path=\"").append(htmlEscape(entry.relativePath))
                    .append("\" data-name=\"").append(htmlEscape(entry.name))
                    .append("\" onclick=\"deleteEntry(this.dataset.path, this.dataset.name)\">删除</button>")
                    .append("</td></tr>")
            }
        }
        val displayPath = if (relativePath.isEmpty()) {
            directory
        } else {
            "${sharedRoot.trimEnd('/')}/$relativePath"
        }
        val searchTip = if (searching) {
            "<div class=\"sub\">搜索“${htmlEscape(searchQuery)}”的结果：${entries.size} 项</div>"
        } else {
            ""
        }
        val clearSearch = if (searching) {
            "<a class=\"clear\" href=\"/?path=${encodeQuery(relativePath)}\">清除</a>"
        } else {
            ""
        }
        val emptyText = if (searching) "没有匹配的文件或文件夹" else "目录为空"
        val currentPathEscaped = htmlEscape(relativePath)
        val searchQueryEscaped = htmlEscape(searchQuery)
        return """
            <!doctype html>
            <html lang="zh-CN">
            <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <title>风神助手 - 文件互传</title>
            <style>
            *{box-sizing:border-box}body{margin:0;background:#f4f6f9;color:#1b2430;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif}
            .wrap{max-width:1000px;margin:0 auto;padding:20px}
            h1{font-size:22px;margin:0 0 8px}.path{color:#5f6b7a;font-size:14px;word-break:break-all}
            .sub{color:#5f6b7a;font-size:14px;margin-top:6px}
            .bar{display:flex;flex-wrap:wrap;align-items:center;margin:16px 0 12px}
            .btn,.upload{display:inline-flex;align-items:center;justify-content:center;height:40px;min-width:120px;padding:0 16px;border-radius:10px;border:0;font:inherit;font-size:14px;line-height:1;cursor:pointer;white-space:nowrap}
            .upload{background:#246bfd;color:#fff;margin-right:12px}
            .btn{background:#e8eefb;color:#1b56d6}
            .upload input{display:none}
            .search-row{display:flex;flex-wrap:wrap;align-items:center;margin:0 0 16px}
            .search-input{flex:1;min-width:180px;height:40px;border:1px solid #d7deea;border-radius:10px;padding:0 12px;margin-right:10px;font-size:14px;background:#fff;color:#1b2430}
            .search-row .btn{flex:none;margin-right:10px}
            .clear{font-size:14px;color:#1b56d6;text-decoration:none;white-space:nowrap}
            .status{font-size:14px;color:#5f6b7a;margin-left:16px}
            .table-wrap{overflow-x:auto}
            table{width:100%;min-width:620px;border-collapse:collapse;background:#fff;border-radius:14px;overflow:hidden;box-shadow:0 2px 10px rgba(20,40,80,.06)}
            th,td{text-align:left;padding:13px 16px;border-bottom:1px solid #edf0f4;font-size:15px;vertical-align:middle}
            th{background:#f8fafc;color:#5f6b7a;font-weight:500}
            tr:last-child td{border-bottom:0}a{color:#1b56d6;text-decoration:none}a:hover{text-decoration:underline}
            td:first-child{word-break:break-all}.file,.folder,.parent{font-weight:500}.folder{color:#1b56d6}.parent{color:#1b56d6}
            .time{font-size:12px;color:#8a96a6}.detail{width:120px;white-space:nowrap;color:#5f6b7a}
            .actions{width:170px;white-space:nowrap}
            .mini{background:#eef2f7;border:0;border-radius:8px;padding:6px 10px;margin-right:6px;font-size:13px;color:#2c3a4b;cursor:pointer}
            .mini.danger{color:#c73535;background:#fdeeee}.mini:last-child{margin-right:0}
            .empty{text-align:center;color:#8a96a6;padding:28px}
            </style>
            </head>
            <body><div class="wrap">
            <h1>文件互传</h1>
            <div class="path">共享目录：${htmlEscape(displayPath)}</div>
            $searchTip
            <div class="bar">
              <label class="upload">选择文件上传<input id="picker" type="file" multiple onchange="uploadFiles(this.files)"></label>
              <button class="btn" type="button" onclick="createFolder()">新建文件夹</button>
              <span id="status" class="status"></span>
            </div>
            <form class="search-row" method="get" action="/">
              <input type="hidden" name="path" value="$currentPathEscaped">
              <input class="search-input" type="search" name="q" value="$searchQueryEscaped" placeholder="搜索当前目录">
              <button class="btn" type="submit">搜索</button>
              $clearSearch
            </form>
            <div class="table-wrap">
            <table><thead><tr><th>名称</th><th>大小 / 时间</th><th>操作</th></tr></thead><tbody>
            ${rows.ifEmpty { "<tr><td colspan=\"3\" class=\"empty\">$emptyText</td></tr>" }}
            </tbody></table>
            </div>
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
            async function postAction(url, failText) {
              try {
                const res = await fetch(url, { method: 'POST' });
                if (!res.ok) {
                  alert(failText + '：' + (await res.text()));
                  return false;
                }
                return true;
              } catch (e) {
                alert(failText + '：网络错误');
                return false;
              }
            }
            async function createFolder() {
              const name = prompt('请输入新文件夹名称');
              if (name === null) return;
              const ok = await postAction('/mkdir?path=' + encodeURIComponent(currentPath) + '&name=' + encodeURIComponent(name), '新建失败');
              if (ok) location.reload();
            }
            async function renameEntry(path, currentName) {
              const name = prompt('请输入新名称', currentName);
              if (name === null || name === currentName) return;
              const ok = await postAction('/rename?target=' + encodeURIComponent(path) + '&name=' + encodeURIComponent(name), '重命名失败');
              if (ok) location.reload();
            }
            async function deleteEntry(path, name) {
              if (!confirm('确定删除「' + name + '」吗？此操作不可恢复。')) return;
              const ok = await postAction('/delete?target=' + encodeURIComponent(path), '删除失败');
              if (ok) location.reload();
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

    private fun handleMkdir(request: HttpRequest, output: OutputStream) {
        val relativePath = normalizeRelative(request.query["path"].orEmpty())
        val name = sanitizeUploadName(request.query["name"].orEmpty())
        if (relativePath == null || name == null) {
            respondText(output, 400, "Bad Request", "参数无效")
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
        if (existing.any { it.name == name }) {
            respondText(output, 409, "Conflict", "同名文件或文件夹已存在")
            return
        }
        val destination = joinPath(directory, name)
        val created = LocalAdb.execShell(
            "mkdir ${shellQuote(destination)} && echo $MARK_OP_OK",
            OP_TIMEOUT_MS,
        ).getOrNull().orEmpty().contains(MARK_OP_OK)
        if (!created) {
            respondText(output, 500, "Internal Server Error", "新建文件夹失败")
            return
        }
        respondText(output, 200, "OK", "OK")
    }

    private fun handleRename(request: HttpRequest, output: OutputStream) {
        val targetRelative = normalizeRelative(request.query["target"].orEmpty())
        val newName = sanitizeUploadName(request.query["name"].orEmpty())
        if (targetRelative.isNullOrEmpty() || newName == null) {
            respondText(output, 400, "Bad Request", "参数无效")
            return
        }
        val oldName = targetRelative.substringAfterLast('/')
        if (oldName == newName) {
            respondText(output, 200, "OK", "OK")
            return
        }
        val parentRelative = targetRelative.substringBeforeLast('/', "")
        val parentDirectory = absolutePath(parentRelative)
        val existing = listDirectory(parentRelative) ?: run {
            respondText(output, 404, "Not Found", "目标目录不存在")
            return
        }
        if (existing.none { it.name == oldName }) {
            respondText(output, 404, "Not Found", "文件或文件夹不存在")
            return
        }
        if (existing.any { it.name == newName }) {
            respondText(output, 409, "Conflict", "同名文件或文件夹已存在")
            return
        }
        val source = absolutePath(targetRelative)
        val destination = joinPath(parentDirectory, newName)
        val moved = LocalAdb.execShell(
            "mv ${shellQuote(source)} ${shellQuote(destination)} && echo $MARK_OP_OK",
            OP_TIMEOUT_MS,
        ).getOrNull().orEmpty().contains(MARK_OP_OK)
        if (!moved) {
            respondText(output, 500, "Internal Server Error", "重命名失败")
            return
        }
        respondText(output, 200, "OK", "OK")
    }

    private fun handleDelete(request: HttpRequest, output: OutputStream) {
        val targetRelative = normalizeRelative(request.query["target"].orEmpty())
        if (targetRelative.isNullOrEmpty()) {
            respondText(output, 400, "Bad Request", "无法删除共享根目录")
            return
        }
        val target = absolutePath(targetRelative)
        val exists = LocalAdb.execShell(
            "if [ -e ${shellQuote(target)} ] || [ -L ${shellQuote(target)} ]; then echo ok; fi",
            LIST_TIMEOUT_MS,
        ).getOrNull().orEmpty().contains("ok")
        if (!exists) {
            respondText(output, 404, "Not Found", "文件或文件夹不存在")
            return
        }
        val deleted = LocalAdb.execShell(
            "rm -rf ${shellQuote(target)} && echo $MARK_OP_OK",
            OP_TIMEOUT_MS,
        ).getOrNull().orEmpty().contains(MARK_OP_OK)
        if (!deleted) {
            respondText(output, 500, "Internal Server Error", "删除失败")
            return
        }
        respondText(output, 200, "OK", "OK")
    }

    private fun searchDirectory(relativePath: String, query: String): List<TransferEntry>? {
        val basePath = absolutePath(relativePath)
        val escaped = query.replace("\\", "\\\\").replace("*", "\\*")
            .replace("?", "\\?").replace("[", "\\[").replace("]", "\\]")
        val pattern = "*$escaped*"
        val command = "if cd ${shellQuote(basePath)} 2>/dev/null; then echo $MARK_DIR_OK; " +
            "find . -mindepth 1 -iname ${shellQuote(pattern)} 2>/dev/null | head -n 200 | " +
            "while IFS= read -r f; do stat -Lc '%F|%s|%Y|%n' \"\$f\" 2>/dev/null; done; " +
            "else echo $MARK_DIR_ERR; fi"
        val output = LocalAdb.execShell(command, 20_000).getOrNull() ?: return null
        if (output.contains(MARK_DIR_ERR)) return null
        val content = output.substringAfter(MARK_DIR_OK, "")
        val entries = content.lineSequence().mapNotNull { line ->
            val clean = line.trimEnd('\r')
            if (clean.isEmpty()) return@mapNotNull null
            val parts = clean.split("|", limit = 4)
            if (parts.size < 4) return@mapNotNull null
            val foundRelative = parts[3].removePrefix("./").trimEnd('/')
            if (foundRelative.isEmpty()) return@mapNotNull null
            val fullRelative = if (relativePath.isEmpty()) foundRelative else "$relativePath/$foundRelative"
            TransferEntry(
                name = foundRelative.substringAfterLast('/'),
                relativePath = fullRelative,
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
                collator.compare(first.relativePath, second.relativePath)
            }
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
