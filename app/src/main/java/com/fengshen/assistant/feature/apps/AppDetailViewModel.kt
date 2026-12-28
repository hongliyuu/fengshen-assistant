package com.fengshen.assistant.feature.apps

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.R
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.core.IpoWhitelist
import com.fengshen.assistant.core.LocalAdb
import com.fengshen.assistant.core.scaleAppIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class AppDetailUiState(
    val loading: Boolean = true,
    val adbAvailable: Boolean = false,
    val packageName: String = "",
    val label: String = "",
    val versionName: String = "",
    val icon: Drawable? = null,
    val installed: Boolean = true,
    val isSystem: Boolean = false,
    val isCoreSystem: Boolean = false,
    val stopped: Boolean = false,
    val memoryUsageMb: Int? = null,
    val apkSizeBytes: Long? = null,
    val dataSizeBytes: Long? = null,
    val cacheSizeBytes: Long? = null,
    val storageLoading: Boolean = false,
    val hasBootReceiver: Boolean = false,
    val bootStartEnabled: Boolean = false,
    val hasAccessibilityService: Boolean = false,
    val overlayAllowed: Boolean = false,
    val backgroundAllowed: Boolean = false,
    val deviceIdleWhitelisted: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val ipoWhitelisted: Boolean = false,
    val saving: Boolean = false,
)

sealed interface AppDetailEvent {
    data class ShowMessage(@param:StringRes val messageRes: Int) : AppDetailEvent
    data class ShowMessageText(val message: String) : AppDetailEvent
    data class LaunchApp(val intent: Intent) : AppDetailEvent
    data object Finished : AppDetailEvent
}

/** 单个应用的运行状态、权限与保活操作，所有修改走本机 ADB root shell */
class AppDetailViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(AppDetailUiState())
    val uiState: StateFlow<AppDetailUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<AppDetailEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<AppDetailEvent> = _events.asSharedFlow()

    private var targetPackage: String = ""

    fun setPackage(packageName: String) {
        if (targetPackage == packageName) return
        targetPackage = packageName
        _uiState.update { it.copy(packageName = packageName) }
    }

    fun refresh() {
        val packageName = targetPackage
        if (packageName.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, memoryUsageMb = null, storageLoading = false) }
            val local = withContext(Dispatchers.IO) { loadLocalInfo(packageName) }
            _uiState.update {
                it.copy(
                    packageName = packageName,
                    label = local.label,
                    versionName = local.versionName,
                    icon = local.icon,
                    installed = local.installed,
                    isSystem = local.isSystem,
                    isCoreSystem = local.isCoreSystem,
                    apkSizeBytes = local.apkSizeBytes,
                    dataSizeBytes = null,
                    cacheSizeBytes = null,
                    hasBootReceiver = local.hasBootReceiver,
                    bootStartEnabled = local.bootStartEnabled,
                    hasAccessibilityService = local.hasAccessibilityService,
                )
            }
            val remote = withContext(Dispatchers.IO) { loadRemoteState(packageName, local.installed) }
            val storageLoading = remote.adbAvailable && local.installed
            _uiState.update {
                it.copy(
                    loading = false,
                    adbAvailable = remote.adbAvailable,
                    stopped = remote.stopped,
                    memoryUsageMb = remote.memoryUsageMb,
                    storageLoading = storageLoading,
                    overlayAllowed = remote.overlayAllowed,
                    backgroundAllowed = remote.backgroundAllowed,
                    deviceIdleWhitelisted = remote.deviceIdleWhitelisted,
                    accessibilityEnabled = remote.accessibilityEnabled,
                    ipoWhitelisted = remote.ipoWhitelisted,
                )
            }
            if (storageLoading) {
                val storage = withContext(Dispatchers.IO) { loadStorageInfo(packageName) }
                _uiState.update {
                    it.copy(
                        storageLoading = false,
                        dataSizeBytes = storage?.dataBytes,
                        cacheSizeBytes = storage?.cacheBytes,
                    )
                }
            }
        }
    }

    fun onBootStartToggled(enable: Boolean) = runOperation {
        setBootStartForPackage(targetPackage, enable)
    }

    fun onOverlayToggled(enable: Boolean) = runOperation {
        setAppOp(targetPackage, "SYSTEM_ALERT_WINDOW", enable)
    }

    fun onBackgroundToggled(enable: Boolean) = runOperation {
        setAppOp(targetPackage, "RUN_IN_BACKGROUND", enable) &&
            setAppOp(targetPackage, "RUN_ANY_IN_BACKGROUND", enable)
    }

    fun onDeviceIdleToggled(enable: Boolean) = runOperation {
        val sign = if (enable) "+" else "-"
        LocalAdb.execShell("dumpsys deviceidle whitelist $sign$targetPackage").isSuccess &&
            isDeviceIdleWhitelisted(targetPackage) == enable
    }

    fun onAccessibilityToggled(enable: Boolean) = runOperation {
        setAccessibilityForPackage(targetPackage, enable)
    }

    fun onIpoToggled(enable: Boolean) = runOperation(
        successMessageRes = R.string.sleep_keepalive_saved,
    ) {
        IpoWhitelist.setWhitelisted(targetPackage, enable)
    }

    fun onLaunchRequested() {
        val state = _uiState.value
        if (!state.installed) return
        val launchIntent = getApplication<Application>().packageManager
            .getLaunchIntentForPackage(state.packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            _events.tryEmit(AppDetailEvent.LaunchApp(launchIntent))
            return
        }
        runOperation {
            LocalAdb.execShell("monkey -p ${shellQuote(state.packageName)} -c android.intent.category.LAUNCHER 1").isSuccess
        }
    }

    fun onForceStopRequested() = runOperation {
        LocalAdb.execShell("am force-stop ${shellQuote(targetPackage)}").isSuccess
    }

    fun onClearDataRequested() = runOperation {
        val output = LocalAdb.execShell("pm clear ${shellQuote(targetPackage)}").getOrNull().orEmpty()
        output.contains("Success", ignoreCase = true)
    }

    fun onClearCacheRequested() {
        if ((_uiState.value.cacheSizeBytes ?: 0L) <= 0L) return
        runOperation {
            clearCacheForPackage(targetPackage)
        }
    }

    fun onExtractApkRequested() {
        val state = _uiState.value
        if (state.saving || !state.installed) return
        if (!state.adbAvailable) {
            _events.tryEmit(AppDetailEvent.ShowMessage(R.string.adb_not_available))
            return
        }
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                extractApkForPackage(state.packageName, state.versionName)
            }
            _uiState.update { it.copy(saving = false) }
            result.fold(
                onSuccess = { savedPath ->
                    val message = getApplication<Application>()
                        .getString(R.string.app_detail_extract_success, savedPath)
                    _events.tryEmit(AppDetailEvent.ShowMessageText(message))
                },
                onFailure = {
                    _events.tryEmit(AppDetailEvent.ShowMessage(R.string.app_detail_extract_failed))
                },
            )
        }
    }

    fun onUninstallRequested() {
        if (_uiState.value.saving || !_uiState.value.adbAvailable) {
            _events.tryEmit(AppDetailEvent.ShowMessage(R.string.adb_not_available))
            return
        }
        if (_uiState.value.isCoreSystem) {
            _events.tryEmit(AppDetailEvent.ShowMessage(R.string.app_detail_core_system_hint))
            return
        }
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            val output = withContext(Dispatchers.IO) {
                LocalAdb.execShell("pm uninstall ${shellQuote(targetPackage)}").getOrNull().orEmpty()
            }
            _uiState.update { it.copy(saving = false) }
            if (output.contains("Success", ignoreCase = true)) {
                _events.tryEmit(AppDetailEvent.ShowMessage(R.string.app_detail_action_done))
                _events.tryEmit(AppDetailEvent.Finished)
            } else {
                _events.tryEmit(AppDetailEvent.ShowMessage(R.string.app_detail_action_failed))
            }
        }
    }

    private fun runOperation(
        @StringRes successMessageRes: Int? = null,
        block: suspend () -> Boolean,
    ) {
        val state = _uiState.value
        if (state.saving) return
        if (state.isCoreSystem) {
            _events.tryEmit(AppDetailEvent.ShowMessage(R.string.app_detail_core_system_hint))
            return
        }
        if (!state.adbAvailable) {
            _events.tryEmit(AppDetailEvent.ShowMessage(R.string.adb_not_available))
            return
        }
        _uiState.update { it.copy(saving = true) }
        viewModelScope.launch {
            val success = withContext(Dispatchers.IO) {
                try {
                    block()
                } catch (_: Throwable) {
                    false
                }
            }
            _uiState.update { it.copy(saving = false) }
            if (success) {
                if (successMessageRes != null) {
                    _events.tryEmit(AppDetailEvent.ShowMessage(successMessageRes))
                } else {
                    _events.tryEmit(AppDetailEvent.ShowMessage(R.string.app_detail_action_done))
                }
                refresh()
            } else {
                _events.tryEmit(AppDetailEvent.ShowMessage(R.string.app_detail_action_failed))
                refresh()
            }
        }
    }

    private suspend fun loadLocalInfo(packageName: String): LocalInfo {
        val context = getApplication<Application>()
        val pm = context.packageManager
        val appInfo = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull()
        val installed = appInfo != null
        val label = appInfo?.let {
            runCatching { pm.getApplicationLabel(it).toString() }.getOrDefault(packageName)
        } ?: packageName
        val versionName = appInfo?.let {
            runCatching { pm.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        }.orEmpty()
        val apkSizeBytes = appInfo?.let { info ->
            val apkPaths = buildList {
                add(info.sourceDir)
                info.splitSourceDirs?.let { addAll(it) }
            }
            apkPaths.distinct().sumOf { path -> runCatching { File(path).length() }.getOrDefault(0L) }
        } ?: 0L
        val iconSize = context.resources.getDimensionPixelSize(R.dimen.icon_container)
        val icon = appInfo?.let { info ->
            runCatching { scaleAppIcon(context, info.loadIcon(pm), iconSize) }.getOrNull()
        }
        val isSystem = appInfo != null &&
            (appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
        val isCoreSystem = appInfo != null && isSystem && (
            packageName == "android" || (appInfo.flags and ApplicationInfo.FLAG_PERSISTENT) != 0
        )
        val hasAccessibilityService = accessibilityComponents(packageName).isNotEmpty()
        val bootReceivers = bootReceiverComponents(packageName)
        val hasBootReceiver = bootReceivers.isNotEmpty()
        val bootStartEnabled = when {
            !hasBootReceiver -> false
            packageName == context.packageName -> {
                getApplication<AssistantApp>().graph.settingsStore.selfBootStartEnabled.first()
            }
            else -> bootReceivers.all { it.enabled }
        }
        return LocalInfo(
            label = label,
            versionName = versionName,
            icon = icon,
            installed = installed,
            isSystem = isSystem,
            isCoreSystem = isCoreSystem,
            apkSizeBytes = if (installed) apkSizeBytes else null,
            hasBootReceiver = hasBootReceiver,
            bootStartEnabled = bootStartEnabled,
            hasAccessibilityService = hasAccessibilityService,
        )
    }

    /** 合并为单次 ADB shell，避免详情页为每项权限分别建立连接导致加载缓慢 */
    private fun loadRemoteState(packageName: String, installed: Boolean): RemoteState {
        val quotedPackage = shellQuote(packageName)
        val command = listOf(
            "echo $MARK_OVERLAY",
            "cmd appops get $quotedPackage SYSTEM_ALERT_WINDOW",
            "echo $MARK_BG",
            "cmd appops get $quotedPackage RUN_IN_BACKGROUND",
            "echo $MARK_IDLE",
            "dumpsys deviceidle whitelist",
            "echo $MARK_ACC_ENABLED",
            "settings get secure accessibility_enabled",
            "echo $MARK_ACC_SERVICES",
            "settings get secure enabled_accessibility_services",
            "echo $MARK_IPO",
            "getprop ${IpoWhitelist.PROP}",
            "echo $MARK_PKG",
            "dumpsys package $quotedPackage | grep 'stopped='",
            "echo $MARK_MEM",
            "dumpsys meminfo $quotedPackage | grep -m1 'TOTAL PSS'",
            "echo $MARK_END",
        ).joinToString("; ")
        val output = LocalAdb.execShell(command).getOrNull().orEmpty()
        if (!output.contains(MARK_END)) return RemoteState(adbAvailable = false)

        val overlay = section(output, MARK_OVERLAY, MARK_BG)
        val background = section(output, MARK_BG, MARK_IDLE)
        val idle = section(output, MARK_IDLE, MARK_ACC_ENABLED)
        val accEnabled = section(output, MARK_ACC_ENABLED, MARK_ACC_SERVICES)
        val accServices = section(output, MARK_ACC_SERVICES, MARK_IPO)
        val ipoProp = section(output, MARK_IPO, MARK_PKG)
        val packageDump = section(output, MARK_PKG, MARK_MEM)
        val memoryDump = section(output, MARK_MEM, MARK_END)
        return RemoteState(
            adbAvailable = true,
            stopped = if (installed) {
                Regex("stopped=(true|false)")
                    .find(packageDump)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toBooleanStrictOrNull()
                    ?: false
            } else {
                false
            },
            memoryUsageMb = parseMemoryPssMb(memoryDump),
            overlayAllowed = Regex("""(?i)\ballow\b""").containsMatchIn(overlay),
            backgroundAllowed = Regex("""(?i)\ballow\b""").containsMatchIn(background),
            deviceIdleWhitelisted = parseDeviceIdleWhitelisted(idle, packageName),
            accessibilityEnabled = isAccessibilityListed(accEnabled, accServices, packageName),
            ipoWhitelisted = packageName in IpoWhitelist.parse(ipoProp),
        )
    }

    private fun section(output: String, start: String, end: String): String {
        val startIndex = output.indexOf(start)
        if (startIndex < 0) return ""
        val contentStart = startIndex + start.length
        val endIndex = output.indexOf(end, contentStart)
        if (endIndex < 0) return ""
        return output.substring(contentStart, endIndex).trim()
    }

    private fun parseMemoryPssMb(output: String): Int? {
        val kb = Regex("""TOTAL PSS:\s*(\d+)""")
            .find(output)
            ?.groupValues
            ?.getOrNull(1)
            ?.toLongOrNull()
            ?: return null
        return ((kb + 512) / 1024).toInt()
    }

    private fun loadStorageInfo(packageName: String): StorageInfo? {
        val internalDir = "/data/user/0/$packageName"
        val externalDir = "/sdcard/Android/data/$packageName"
        val internalCachePrefix = shellQuote("$internalDir/cache/")
        val externalCachePrefix = shellQuote("$externalDir/cache/")
        val command = listOf(
            "echo $MARK_DU_INT",
            "du -sk ${shellQuote(internalDir)} 2>/dev/null",
            "echo $MARK_DU_CACHE",
            "du -sk ${internalCachePrefix}* ${internalCachePrefix}.[!.]* ${internalCachePrefix}..?* 2>/dev/null",
            "echo $MARK_DU_EXT",
            "du -sk ${shellQuote(externalDir)} 2>/dev/null",
            "echo $MARK_DU_EXT_CACHE",
            "du -sk ${externalCachePrefix}* ${externalCachePrefix}.[!.]* ${externalCachePrefix}..?* 2>/dev/null",
            "echo $MARK_DU_END",
        ).joinToString("; ")
        val output = LocalAdb.execShell(command).getOrNull().orEmpty()
        if (!output.contains(MARK_DU_END)) return null
        val internalTotal = parseDuKb(section(output, MARK_DU_INT, MARK_DU_CACHE))
        val internalCache = parseDuKb(section(output, MARK_DU_CACHE, MARK_DU_EXT))
        val externalTotal = parseDuKb(section(output, MARK_DU_EXT, MARK_DU_EXT_CACHE))
        val externalCache = parseDuKb(section(output, MARK_DU_EXT_CACHE, MARK_DU_END))
        val cacheBytes = internalCache + externalCache
        val dataBytes = maxOf(0L, internalTotal + externalTotal - cacheBytes)
        return StorageInfo(dataBytes = dataBytes, cacheBytes = cacheBytes)
    }

    private fun parseDuKb(output: String): Long {
        val totalKb = output.lineSequence()
            .mapNotNull { line ->
                line.trim()
                    .takeIf { it.isNotEmpty() }
                    ?.split(Regex("\\s+"))
                    ?.firstOrNull()
                    ?.toLongOrNull()
            }
            .sum()
        return totalKb * 1024
    }

    private fun clearCacheForPackage(packageName: String): Boolean {
        val paths = listOf(
            "/data/user/0/$packageName/cache",
            "/sdcard/Android/data/$packageName/cache",
        )
        val commands = paths.map { path ->
            val prefix = shellQuote("$path/")
            "rm -rf ${prefix}* ${prefix}.[!.]* ${prefix}..?* 2>/dev/null"
        }
        return LocalAdb.execShell(commands.joinToString("; ")).isSuccess
    }

    private fun extractApkForPackage(packageName: String, versionName: String): Result<String> {
        val pathsOutput = LocalAdb.execShell("pm path ${shellQuote(packageName)}").getOrNull().orEmpty()
        val apkPath = pathsOutput.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("package:") }
            .map { it.removePrefix("package:") }
            .firstOrNull()
            ?: return Result.failure(IllegalStateException("apk path missing"))
        val directory = "/sdcard/Download/FengshenAssistant"
        val safeVersion = versionName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "unknown" }
        val destination = "$directory/$packageName-$safeVersion.apk"
        val command = "mkdir -p ${shellQuote(directory)} && " +
            "cp ${shellQuote(apkPath)} ${shellQuote(destination)} && " +
            "test -f ${shellQuote(destination)} && echo $MARK_EXTRACT_OK"
        val output = LocalAdb.execShell(command).getOrNull().orEmpty()
        return if (output.contains(MARK_EXTRACT_OK)) {
            Result.success(destination)
        } else {
            Result.failure(IllegalStateException("extract failed"))
        }
    }

    private fun isAppOpAllowed(packageName: String, op: String): Boolean {
        val output = LocalAdb.execShell("cmd appops get $packageName $op").getOrNull().orEmpty()
        return Regex("""(?i)\ballow\b""").containsMatchIn(output)
    }

    private fun setAppOp(packageName: String, op: String, allow: Boolean): Boolean {
        val mode = if (allow) "allow" else "default"
        val result = LocalAdb.execShell("cmd appops set ${shellQuote(packageName)} $op $mode")
        if (result.isFailure) return false
        return isAppOpAllowed(packageName, op) == allow
    }

    private fun isDeviceIdleWhitelisted(packageName: String): Boolean {
        val output = LocalAdb.execShell("dumpsys deviceidle whitelist").getOrNull().orEmpty()
        return parseDeviceIdleWhitelisted(output, packageName)
    }

    private fun parseDeviceIdleWhitelisted(output: String, packageName: String): Boolean =
        output.lineSequence().any { line ->
            line.split(',').any { token -> token.trim() == packageName }
        }

    /**
     * 查询目标应用声明监听 BOOT_COMPLETED 的接收器及当前启用状态。
     * 必须带 MATCH_DISABLED_COMPONENTS，否则关闭后的组件会从查询结果里消失，无法再次开启。
     */
    private fun bootReceiverComponents(packageName: String): List<BootReceiver> {
        val pm = getApplication<Application>().packageManager
        val intent = Intent(Intent.ACTION_BOOT_COMPLETED)
        val receivers = runCatching {
            pm.queryBroadcastReceivers(intent, PackageManager.MATCH_DISABLED_COMPONENTS)
                .mapNotNull { info ->
                    val activityInfo = info.activityInfo ?: return@mapNotNull null
                    if (activityInfo.packageName != packageName) return@mapNotNull null
                    val component = ComponentName(activityInfo.packageName, activityInfo.name)
                    val setting = pm.getComponentEnabledSetting(component)
                    val enabled = when (setting) {
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> activityInfo.enabled
                        else -> false
                    }
                    BootReceiver(component, enabled)
                }
                .distinctBy { it.component }
        }.getOrDefault(emptyList())
        return receivers
    }

    /** 通过系统组件开关控制应用自身的开机广播接收器，不代替应用启动 */
    private suspend fun setBootStartForPackage(packageName: String, enable: Boolean): Boolean {
        val app = getApplication<Application>()
        if (packageName == app.packageName) {
            val store = getApplication<AssistantApp>().graph.settingsStore
            store.setSelfBootStartEnabled(enable)
            return store.selfBootStartEnabled.first() == enable
        }
        val receivers = bootReceiverComponents(packageName)
        if (receivers.isEmpty()) return false
        receivers.forEach { receiver ->
            val spec = shellQuote("${receiver.component.packageName}/${receiver.component.className}")
            if (enable) {
                LocalAdb.execShell("pm enable --user 0 $spec")
            } else {
                LocalAdb.execShell("pm disable --user 0 $spec")
                val setting = getApplication<Application>().packageManager
                    .getComponentEnabledSetting(receiver.component)
                if (setting == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                    setting == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                ) {
                    LocalAdb.execShell("pm disable-user --user 0 $spec")
                }
            }
        }
        val updated = bootReceiverComponents(packageName)
        return updated.isNotEmpty() && updated.all { it.enabled == enable }
    }

    private fun accessibilityComponents(packageName: String): List<String> {
        val pm = getApplication<Application>().packageManager
        val intent = Intent("android.accessibilityservice.AccessibilityService")
        return runCatching {
            pm.queryIntentServices(intent, PackageManager.GET_META_DATA)
                .filter { it.serviceInfo.packageName == packageName }
                .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name).flattenToString() }
                .distinct()
        }.getOrDefault(emptyList())
    }

    private fun readEnabledAccessibility(): List<String> {
        val raw = LocalAdb.execShell("settings get secure enabled_accessibility_services")
            .getOrNull()
            .orEmpty()
            .trim()
        if (raw.isEmpty() || raw == "null") return emptyList()
        return raw.split(':').map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun isAccessibilityEnabledFor(packageName: String): Boolean {
        val enabled = LocalAdb.execShell("settings get secure accessibility_enabled")
            .getOrNull()
            .orEmpty()
            .trim()
        if (enabled != "1") return false
        val services = LocalAdb.execShell("settings get secure enabled_accessibility_services")
            .getOrNull()
            .orEmpty()
        return isAccessibilityListed(enabled, services, packageName)
    }

    private fun isAccessibilityListed(enabledRaw: String, servicesRaw: String, packageName: String): Boolean {
        if (enabledRaw.trim() != "1") return false
        val raw = servicesRaw.trim()
        if (raw.isEmpty() || raw == "null") return false
        return raw.split(':').map { it.trim() }.any { it.startsWith("$packageName/") }
    }

    private fun setAccessibilityForPackage(packageName: String, enable: Boolean): Boolean {
        val components = accessibilityComponents(packageName)
        if (enable && components.isEmpty()) return false
        val current = readEnabledAccessibility().toMutableList()
        if (enable) {
            components.forEach { if (it !in current) current += it }
        } else {
            current.removeAll { it.startsWith("$packageName/") }
        }
        val value = current.joinToString(":")
        val put = if (value.isEmpty()) {
            LocalAdb.execShell("settings put secure enabled_accessibility_services ''")
        } else {
            LocalAdb.execShell("settings put secure enabled_accessibility_services ${shellQuote(value)}")
        }
        if (put.isFailure) return false
        if (enable) {
            val enabled = LocalAdb.execShell("settings put secure accessibility_enabled 1")
            if (enabled.isFailure) return false
        }
        return isAccessibilityEnabledFor(packageName) == enable
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private data class LocalInfo(
        val label: String,
        val versionName: String,
        val icon: Drawable?,
        val installed: Boolean,
        val isSystem: Boolean,
        val isCoreSystem: Boolean,
        val apkSizeBytes: Long?,
        val hasBootReceiver: Boolean,
        val bootStartEnabled: Boolean,
        val hasAccessibilityService: Boolean,
    )

    private data class RemoteState(
        val adbAvailable: Boolean,
        val stopped: Boolean = false,
        val memoryUsageMb: Int? = null,
        val overlayAllowed: Boolean = false,
        val backgroundAllowed: Boolean = false,
        val deviceIdleWhitelisted: Boolean = false,
        val accessibilityEnabled: Boolean = false,
        val ipoWhitelisted: Boolean = false,
    )

    private data class StorageInfo(
        val dataBytes: Long,
        val cacheBytes: Long,
    )

    private data class BootReceiver(
        val component: ComponentName,
        val enabled: Boolean,
    )

    private companion object {
        const val MARK_OVERLAY = "__FS_OVERLAY__"
        const val MARK_BG = "__FS_BG__"
        const val MARK_IDLE = "__FS_IDLE__"
        const val MARK_ACC_ENABLED = "__FS_ACC_ENABLED__"
        const val MARK_ACC_SERVICES = "__FS_ACC_SERVICES__"
        const val MARK_IPO = "__FS_IPO__"
        const val MARK_PKG = "__FS_PKG__"
        const val MARK_MEM = "__FS_MEM__"
        const val MARK_END = "__FS_END__"
        const val MARK_DU_INT = "__FS_DU_INT__"
        const val MARK_DU_CACHE = "__FS_DU_CACHE__"
        const val MARK_DU_EXT = "__FS_DU_EXT__"
        const val MARK_DU_EXT_CACHE = "__FS_DU_EXT_CACHE__"
        const val MARK_DU_END = "__FS_DU_END__"
        const val MARK_EXTRACT_OK = "__FS_EXTRACT_OK__"
    }
}
