package com.fengshen.assistant.core.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import java.io.File

/** 安装前校验：包名、目标版本号和签名证书必须与当前安装应用一致 */
object ApkVerifier {
    sealed interface Result {
        data object Valid : Result
        data class Invalid(val failure: UpdateFailure) : Result
    }

    fun verify(context: Context, apkFile: File, expectedVersionCode: Long): Result {
        if (!apkFile.exists()) return Result.Invalid(UpdateFailure.PACKAGE)
        val packageManager = context.packageManager
        val archive = packageManager.getPackageArchiveInfo(
            apkFile.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES,
        ) ?: return Result.Invalid(UpdateFailure.PACKAGE)
        if (archive.packageName != context.packageName) {
            return Result.Invalid(UpdateFailure.PACKAGE)
        }
        if (archive.longVersionCode != expectedVersionCode) {
            return Result.Invalid(UpdateFailure.PACKAGE)
        }
        val current = runCatching {
            packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }.getOrNull() ?: return Result.Invalid(UpdateFailure.SIGNATURE)
        if (archive.longVersionCode <= current.longVersionCode) {
            return Result.Invalid(UpdateFailure.PACKAGE)
        }
        val archiveSigners = signerDigests(archive)
        val currentSigners = signerDigests(current)
        if (archiveSigners.isEmpty() || currentSigners.isEmpty() || archiveSigners != currentSigners) {
            return Result.Invalid(UpdateFailure.SIGNATURE)
        }
        return Result.Valid
    }

    private fun signerDigests(info: PackageInfo): Set<String> {
        val signers = info.signingInfo?.apkContentsSigners ?: return emptySet()
        return signers.map { UpdateHash.sha256Hex(it.toByteArray()) }.toSet()
    }
}
