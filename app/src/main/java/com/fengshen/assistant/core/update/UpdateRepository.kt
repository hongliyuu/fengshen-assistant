package com.fengshen.assistant.core.update

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale

/** 拉取更新清单并与当前安装版本比较 */
object UpdateRepository {
    private const val MAX_MANIFEST_BYTES = 128 * 1024

    suspend fun check(context: Context): Result<UpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val manifest = fetchManifest()
            val (versionCode, versionName) = currentVersion(context)
            UpdateInfo(
                manifest = manifest,
                currentVersionCode = versionCode,
                currentVersionName = versionName,
            )
        }
    }

    fun currentVersion(context: Context): Pair<Long, String> {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return info.longVersionCode to info.versionName.orEmpty()
    }

    private fun fetchManifest(): UpdateManifest {
        var lastError: Throwable? = null
        var sawNotFound = false
        var sawInvalid = false
        for (candidate in UpdateNetwork.candidateUrls(UpdateConfig.MANIFEST_URL)) {
            val text = try {
                readText(candidate)
            } catch (e: HttpStatusException) {
                if (e.code == 404) sawNotFound = true
                lastError = e
                continue
            } catch (e: Exception) {
                lastError = e
                continue
            }
            try {
                return parseManifest(text)
            } catch (e: Exception) {
                sawInvalid = true
                lastError = e
            }
        }
        val failure = when {
            sawNotFound -> UpdateCheckFailure.UNAVAILABLE
            sawInvalid -> UpdateCheckFailure.INVALID
            else -> UpdateCheckFailure.NETWORK
        }
        throw UpdateCheckException(failure, lastError)
    }

    private fun readText(url: String): String {
        val connection = UpdateNetwork.open(url)
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw HttpStatusException(code)
            val bytes = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    if (output.size() > MAX_MANIFEST_BYTES) throw IOException("manifest too large")
                }
                output.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }

    internal fun parseManifest(text: String): UpdateManifest {
        val root = JSONObject(text)
        val apk = root.getJSONObject("apk")
        val manifest = UpdateManifest(
            versionCode = root.getLong("versionCode"),
            versionName = root.getString("versionName").trim(),
            minSupportedVersionCode = root.optLong("minSupportedVersionCode", 0L),
            force = root.optBoolean("force", false),
            apkUrl = apk.getString("url").trim(),
            apkSize = apk.getLong("size"),
            sha256 = apk.getString("sha256").trim().lowercase(Locale.ROOT),
            changelog = parseChangelog(root),
            publishedAt = root.optString("publishedAt", "").trim(),
        )
        require(manifest.versionCode > 0) { "invalid versionCode" }
        require(manifest.versionName.isNotEmpty()) { "empty versionName" }
        require(manifest.apkUrl.startsWith("https://")) { "apk url must be https" }
        require(manifest.apkSize > 0) { "invalid apk size" }
        require(manifest.sha256.length == 64 && manifest.sha256.all { it in "0123456789abcdef" }) {
            "invalid sha256"
        }
        return manifest
    }

    private fun parseChangelog(root: JSONObject): List<String> {
        val array = root.optJSONArray("changelog") ?: return emptyList()
        val items = mutableListOf<String>()
        for (index in 0 until array.length()) {
            val line = array.optString(index).trim()
            if (line.isNotEmpty()) items += line
        }
        return items
    }

    private class HttpStatusException(val code: Int) : IOException("HTTP $code")
}
