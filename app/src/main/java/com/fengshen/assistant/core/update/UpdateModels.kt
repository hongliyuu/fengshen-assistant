package com.fengshen.assistant.core.update

/** 更新清单，对应 GitHub Release 中的 update.json */
data class UpdateManifest(
    val versionCode: Long,
    val versionName: String,
    val minSupportedVersionCode: Long,
    val force: Boolean,
    val apkUrl: String,
    val apkSize: Long,
    val sha256: String,
    val changelog: List<String>,
    val publishedAt: String,
)

data class UpdateInfo(
    val manifest: UpdateManifest,
    val currentVersionCode: Long,
    val currentVersionName: String,
) {
    val available: Boolean
        get() = manifest.versionCode > currentVersionCode

    /** force 为真或当前版本低于最低支持版本时强制更新 */
    val forceUpdate: Boolean
        get() = manifest.force ||
            (manifest.minSupportedVersionCode > 0L && currentVersionCode < manifest.minSupportedVersionCode)
}

enum class UpdateFailure {
    NETWORK,
    CHECKSUM,
    SIGNATURE,
    PACKAGE,
}

class UpdateException(
    val failure: UpdateFailure,
    cause: Throwable? = null,
) : Exception(failure.name, cause)

enum class UpdateCheckFailure {
    UNAVAILABLE,
    INVALID,
    NETWORK,
}

class UpdateCheckException(
    val failure: UpdateCheckFailure,
    cause: Throwable? = null,
) : Exception(failure.name, cause)
