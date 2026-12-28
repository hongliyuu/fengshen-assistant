package com.fengshen.assistant.core.update

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 下载安装包到应用内部更新目录，逐个代理源尝试并完成大小与 SHA-256 校验 */
object UpdateDownloader {
    private const val TAG = "UpdateDownloader"

    fun apkFile(context: Context, manifest: UpdateManifest): File {
        val safeName = manifest.versionName.replace(Regex("[^0-9A-Za-z._-]"), "_")
        val dir = File(context.filesDir, "updates")
        return File(dir, "fengshen-assistant-$safeName.apk")
    }

    suspend fun download(
        context: Context,
        manifest: UpdateManifest,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        val target = apkFile(context, manifest)
        var sawChecksumError = false
        var lastError: Throwable? = null
        for (candidate in UpdateNetwork.candidateUrls(manifest.apkUrl)) {
            coroutineContext.ensureActive()
            val temp = try {
                File.createTempFile("update-", ".part", dir)
            } catch (e: IOException) {
                throw UpdateException(UpdateFailure.NETWORK, e)
            }
            try {
                downloadCandidate(candidate, temp, manifest.apkSize, onProgress)
                coroutineContext.ensureActive()
                val hash = UpdateHash.sha256Hex(temp)
                if (temp.length() != manifest.apkSize || hash != manifest.sha256) {
                    sawChecksumError = true
                    lastError = IOException("checksum mismatch")
                    continue
                }
                if (target.exists()) target.delete()
                if (!temp.renameTo(target)) throw IOException("rename update package failed")
                return@withContext target
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "download failed: $candidate", e)
                lastError = e
            } finally {
                if (temp.exists()) temp.delete()
            }
        }
        throw UpdateException(
            failure = if (sawChecksumError) UpdateFailure.CHECKSUM else UpdateFailure.NETWORK,
            cause = lastError,
        )
    }

    private suspend fun downloadCandidate(
        url: String,
        target: File,
        expectedSize: Long,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ) {
        val connection = UpdateNetwork.open(url)
        try {
            connection.setRequestProperty("Accept", "application/octet-stream")
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val total = if (expectedSize > 0) expectedSize else connection.contentLengthLong
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var downloaded = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                    output.flush()
                }
            }
        } finally {
            connection.disconnect()
        }
    }
}
