package com.fengshen.assistant.feature.files

import android.app.Application
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.annotation.StringRes
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengshen.assistant.R
import com.fengshen.assistant.core.LocalAdb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Collator
import java.util.Locale

private const val INTERNAL_TAB_ID = "internal"
private const val USB_TAB_ID = "usb"
private const val ROOT_TAB_ID = "root"
private const val INTERNAL_ROOT = "/sdcard"
private const val ROOT_PATH = "/"
private const val LIST_TIMEOUT_MS = 8000
private const val OP_TIMEOUT_MS = 60_000
private const val INSTALL_TIMEOUT_MS = 120_000
private const val SEARCH_TIMEOUT_MS = 20_000
private const val SEARCH_LIMIT = 200
private const val MARK_USB_A = "__FS_USB_A__"
private const val MARK_USB_B = "__FS_USB_B__"
private const val MARK_USB_END = "__FS_USB_END__"
private const val MARK_DIR_OK = "__FS_DIR_OK__"
private const val MARK_DIR_ERR = "__FS_DIR_ERR__"
private const val MARK_OP_OK = "__FS_OP_OK__"

private val PROTECTED_TOP_LEVEL = setOf(
    "system", "vendor", "proc", "sys", "dev", "etc", "apex",
    "bin", "lib", "lib64", "product", "odm", "metadata", "linkerconfig", "root",
)

private fun defaultTabs(usbRoot: String = ""): List<StorageTab> = listOf(
    StorageTab(INTERNAL_TAB_ID, R.string.file_manager_tab_internal, rootPath = INTERNAL_ROOT, kind = StorageTabKind.INTERNAL),
    StorageTab(ROOT_TAB_ID, R.string.file_manager_tab_root, rootPath = ROOT_PATH, kind = StorageTabKind.ROOT),
    StorageTab(USB_TAB_ID, R.string.file_manager_tab_external, rootPath = usbRoot, kind = StorageTabKind.USB),
)

enum class StorageTabKind { INTERNAL, USB, ROOT }

data class StorageTab(
    val id: String,
    @param:StringRes val labelRes: Int,
    val rootPath: String,
    val kind: StorageTabKind,
)

data class FileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedEpochSec: Long,
) {
    val isApk: Boolean
        get() = !isDirectory && name.endsWith(".apk", ignoreCase = true)
}

data class FileClipboardItem(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
)

data class FileClipboard(
    val items: List<FileClipboardItem>,
    val cut: Boolean,
)

data class FileManagerUiState(
    val loading: Boolean = true,
    val adbAvailable: Boolean = false,
    val tabs: List<StorageTab> = defaultTabs(),
    val selectedTabId: String = INTERNAL_TAB_ID,
    val currentPath: String = INTERNAL_ROOT,
    val entries: List<FileEntry> = emptyList(),
    val directoryError: Boolean = false,
    val selectionMode: Boolean = false,
    val selectedPaths: Set<String> = emptySet(),
    val clipboard: FileClipboard? = null,
    val operationRunning: Boolean = false,
    val searchActive: Boolean = false,
    val searchBasePath: String = "",
    val searchQuery: String = "",
    val searchResults: List<FileEntry> = emptyList(),
    val searching: Boolean = false,
)

sealed interface FileManagerEvent {
    data class ShowMessage(@param:StringRes val messageRes: Int) : FileManagerEvent
    data class OpenFile(val uri: Uri, val mimeType: String) : FileManagerEvent
}

/** 文件管理：内部存储、根目录、外部存储浏览与基础文件操作，统一走本机 ADB root shell */
class FileManagerViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(FileManagerUiState())
    val uiState: StateFlow<FileManagerUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<FileManagerEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<FileManagerEvent> = _events.asSharedFlow()

    private var loadJob: Job? = null
    private var searchJob: Job? = null

    fun refresh() {
        loadJob?.cancel()
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                loading = true,
                directoryError = false,
                searchActive = false,
                searchBasePath = "",
                searchQuery = "",
                searchResults = emptyList(),
                searching = false,
            )
        }
        loadJob = viewModelScope.launch {
            val state = _uiState.value
            val snapshot = withContext(Dispatchers.IO) {
                loadSnapshot(state.selectedTabId, state.currentPath)
            }
            ensureActive()
            if (!snapshot.adbAvailable) {
                _uiState.update {
                    it.copy(
                        loading = false,
                        adbAvailable = false,
                        entries = emptyList(),
                        directoryError = false,
                    )
                }
                return@launch
            }
            _uiState.update {
                it.copy(
                    loading = false,
                    adbAvailable = true,
                    tabs = snapshot.tabs,
                    selectedTabId = snapshot.tabId,
                    currentPath = snapshot.path,
                    entries = snapshot.entries,
                    directoryError = snapshot.openFailed,
                    selectionMode = false,
                    selectedPaths = emptySet(),
                )
            }
        }
    }

    fun selectTab(tabId: String) {
        val tab = _uiState.value.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.kind == StorageTabKind.USB && tab.rootPath.isEmpty()) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_external_not_found))
            return
        }
        if (_uiState.value.selectionMode) exitSelectionMode()
        cancelSearch()
        _uiState.update {
            it.copy(
                selectedTabId = tab.id,
                currentPath = tab.rootPath,
            )
        }
        loadDirectory(tab.rootPath)
    }

    fun openDirectory(path: String) {
        if (_uiState.value.selectionMode) exitSelectionMode()
        cancelSearch()
        loadDirectory(path)
    }

    fun navigateUp() {
        val state = _uiState.value
        val tab = state.tabs.firstOrNull { it.id == state.selectedTabId } ?: return
        if (normalizePath(state.currentPath) == normalizePath(tab.rootPath)) return
        val parent = parentPath(state.currentPath)
        if (!isWithinRoot(parent, tab.rootPath)) return
        loadDirectory(parent)
    }

    fun enterSelectionMode() {
        val state = _uiState.value
        if (state.searchActive || state.entries.isEmpty()) return
        _uiState.update { it.copy(selectionMode = true, selectedPaths = emptySet()) }
    }

    fun exitSelectionMode() {
        _uiState.update { it.copy(selectionMode = false, selectedPaths = emptySet()) }
    }

    fun toggleSelection(path: String) {
        _uiState.update { state ->
            if (!state.selectionMode) return@update state
            val selected = if (path in state.selectedPaths) {
                state.selectedPaths - path
            } else {
                state.selectedPaths + path
            }
            state.copy(selectedPaths = selected)
        }
    }

    fun toggleSelectAll() {
        _uiState.update { state ->
            if (!state.selectionMode) return@update state
            val allPaths = state.entries.map { it.path }.toSet()
            val selected = if (state.selectedPaths.size == allPaths.size) emptySet() else allPaths
            state.copy(selectedPaths = selected)
        }
    }

    fun copySelected() = setClipboardFromSelection(cut = false)

    fun cutSelected() = setClipboardFromSelection(cut = true)

    fun copyEntry(entry: FileEntry) {
        setClipboard(listOf(entry.toClipboardItem()), cut = false)
    }

    fun cutEntry(entry: FileEntry) {
        if (isProtectedEntry(entry.path)) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_protected))
            return
        }
        setClipboard(listOf(entry.toClipboardItem()), cut = true)
    }

    fun cancelClipboard() {
        _uiState.update { it.copy(clipboard = null) }
    }

    fun pasteClipboard() {
        val state = _uiState.value
        val clipboard = state.clipboard ?: return
        if (state.operationRunning) return
        if (!state.adbAvailable) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.adb_not_available))
            return
        }
        val targetDir = state.currentPath
        if (isProtectedWriteDirectory(targetDir)) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_protected))
            return
        }
        if (clipboard.cut) {
            if (clipboard.items.any { isProtectedEntry(it.path) }) {
                _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_protected))
                return
            }
            if (clipboard.items.all { parentPath(it.path) == targetDir }) {
                _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_same_dir))
                return
            }
        }
        if (clipboard.items.any { item ->
                item.isDirectory && (targetDir == item.path || targetDir.startsWith(item.path.trimEnd('/') + "/"))
            }
        ) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_paste_into_self))
            return
        }
        val taken = state.entries.map { it.name }.toMutableSet()
        val destinations = clipboard.items.map { item ->
            item.path to uniqueDestination(targetDir, item, taken)
        }
        performOperation(
            successMessageRes = R.string.file_manager_paste_success,
            onSuccess = {
                if (clipboard.cut) {
                    _uiState.update { it.copy(clipboard = null) }
                }
            },
        ) {
            val parts = destinations.map { (source, destination) ->
                val quotedSource = shellQuote(source)
                val quotedDestination = shellQuote(destination)
                if (clipboard.cut) {
                    "mv $quotedSource $quotedDestination 2>/dev/null || " +
                        "(cp -a $quotedSource $quotedDestination && rm -rf $quotedSource)"
                } else {
                    "cp -a $quotedSource $quotedDestination"
                }
            }
            val command = parts.joinToString(" && ") + " && echo $MARK_OP_OK"
            LocalAdb.execShell(command, OP_TIMEOUT_MS).getOrNull().orEmpty().contains(MARK_OP_OK)
        }
    }

    fun deleteEntries(entries: List<FileEntry>) {
        if (entries.isEmpty()) return
        if (entries.any { isProtectedEntry(it.path) }) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_protected))
            return
        }
        performOperation(R.string.file_manager_delete_success) {
            val command = entries.joinToString(" && ") { "rm -rf ${shellQuote(it.path)}" } +
                " && echo $MARK_OP_OK"
            LocalAdb.execShell(command, OP_TIMEOUT_MS).getOrNull().orEmpty().contains(MARK_OP_OK)
        }
    }

    fun renameEntry(entry: FileEntry, newNameRaw: String) {
        val newName = newNameRaw.trim()
        if (!isValidName(newName)) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_invalid_name))
            return
        }
        if (newName == entry.name) return
        if (isProtectedEntry(entry.path)) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_protected))
            return
        }
        val destination = joinPath(parentPath(entry.path), newName)
        if (_uiState.value.entries.any { it.path != entry.path && it.name == newName }) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_name_exists))
            return
        }
        performOperation(R.string.file_manager_rename_success) {
            val command = "[ ! -e ${shellQuote(destination)} ] && " +
                "mv ${shellQuote(entry.path)} ${shellQuote(destination)} && echo $MARK_OP_OK"
            LocalAdb.execShell(command, OP_TIMEOUT_MS).getOrNull().orEmpty().contains(MARK_OP_OK)
        }
    }

    fun createFolder(nameRaw: String) {
        val name = nameRaw.trim()
        if (!isValidName(name)) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_invalid_name))
            return
        }
        val state = _uiState.value
        if (!state.adbAvailable) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.adb_not_available))
            return
        }
        if (isProtectedWriteDirectory(state.currentPath)) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_protected))
            return
        }
        if (state.entries.any { it.name == name }) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_name_exists))
            return
        }
        val destination = joinPath(state.currentPath, name)
        performOperation(R.string.file_manager_new_folder_success) {
            val command = "[ ! -e ${shellQuote(destination)} ] && " +
                "mkdir ${shellQuote(destination)} && echo $MARK_OP_OK"
            LocalAdb.execShell(command, OP_TIMEOUT_MS).getOrNull().orEmpty().contains(MARK_OP_OK)
        }
    }

    fun installApk(entry: FileEntry) {
        val state = _uiState.value
        if (state.operationRunning) return
        if (!state.adbAvailable) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.adb_not_available))
            return
        }
        performOperation(
            successMessageRes = R.string.file_manager_install_success,
            refresh = false,
        ) {
            val output = LocalAdb.execShell(
                "pm install -r ${shellQuote(entry.path)}",
                INSTALL_TIMEOUT_MS,
            ).getOrNull().orEmpty()
            output.contains("Success", ignoreCase = true)
        }
    }

    fun openFile(entry: FileEntry) {
        val state = _uiState.value
        if (state.operationRunning) return
        if (!state.adbAvailable) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.adb_not_available))
            return
        }
        _uiState.update { it.copy(operationRunning = true) }
        viewModelScope.launch {
            val opened = withContext(Dispatchers.IO) {
                copyFileForOpen(entry)
            }
            _uiState.update { it.copy(operationRunning = false) }
            if (opened == null) {
                _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_open_file_failed))
            } else {
                _events.tryEmit(FileManagerEvent.OpenFile(opened, resolveMimeType(entry.name)))
            }
        }
    }

    private fun copyFileForOpen(entry: FileEntry): Uri? {
        val app = getApplication<Application>()
        val openDir = File(app.cacheDir, "open")
        val target = File(openDir, entry.name)
        val command = "rm -rf ${shellQuote(openDir.absolutePath)} && " +
            "mkdir -p ${shellQuote(openDir.absolutePath)} && " +
            "cp ${shellQuote(entry.path)} ${shellQuote(target.absolutePath)} && " +
            "chmod 644 ${shellQuote(target.absolutePath)} && echo $MARK_OP_OK"
        val output = LocalAdb.execShell(command, OP_TIMEOUT_MS).getOrNull().orEmpty()
        if (!output.contains(MARK_OP_OK)) return null
        return runCatching {
            FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", target)
        }.getOrNull()
    }

    private fun resolveMimeType(fileName: String): String {
        val extension = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension.isEmpty()) return "*/*"
        val mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
        if (!mapped.isNullOrEmpty()) return mapped
        return when (extension) {
            "txt", "log", "md", "ini", "conf", "cfg", "properties", "rc" -> "text/plain"
            "json" -> "application/json"
            "xml" -> "text/xml"
            "csv" -> "text/csv"
            "yaml", "yml" -> "text/plain"
            "pdf" -> "application/pdf"
            else -> "*/*"
        }
    }

    fun startSearch() {
        val state = _uiState.value
        if (!state.adbAvailable) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.adb_not_available))
            return
        }
        if (state.selectionMode) exitSelectionMode()
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                searchActive = true,
                searchBasePath = state.currentPath,
                searchQuery = "",
                searchResults = emptyList(),
                searching = false,
            )
        }
    }

    fun cancelSearch() {
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                searchActive = false,
                searchBasePath = "",
                searchQuery = "",
                searchResults = emptyList(),
                searching = false,
            )
        }
    }

    fun setSearchQuery(query: String) {
        val state = _uiState.value
        if (!state.searchActive) return
        if (state.selectionMode) exitSelectionMode()
        _uiState.update { it.copy(searchQuery = query, searchBasePath = state.currentPath) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList(), searching = false) }
            return
        }
        val basePath = state.currentPath
        searchJob = viewModelScope.launch {
            delay(300)
            _uiState.update { it.copy(searching = true) }
            val results = withContext(Dispatchers.IO) { searchDirectory(basePath, query) }
            ensureActive()
            _uiState.update {
                if (!it.searchActive || it.searchQuery.isBlank() || it.currentPath != basePath) {
                    it
                } else {
                    it.copy(searching = false, searchResults = results)
                }
            }
        }
    }

    private fun setClipboardFromSelection(cut: Boolean) {
        val state = _uiState.value
        val items = state.entries
            .filter { it.path in state.selectedPaths }
            .map { it.toClipboardItem() }
        if (items.isEmpty()) return
        if (cut && items.any { isProtectedEntry(it.path) }) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_protected))
            return
        }
        setClipboard(items, cut)
    }

    private fun setClipboard(items: List<FileClipboardItem>, cut: Boolean) {
        _uiState.update {
            it.copy(
                clipboard = FileClipboard(items = items, cut = cut),
                selectionMode = false,
                selectedPaths = emptySet(),
            )
        }
    }

    private fun performOperation(
        @StringRes successMessageRes: Int,
        refresh: Boolean = true,
        onSuccess: () -> Unit = {},
        block: () -> Boolean,
    ) {
        val state = _uiState.value
        if (state.operationRunning) return
        if (!state.adbAvailable) {
            _events.tryEmit(FileManagerEvent.ShowMessage(R.string.adb_not_available))
            return
        }
        _uiState.update { it.copy(operationRunning = true) }
        viewModelScope.launch {
            val success = withContext(Dispatchers.IO) {
                runCatching(block).getOrDefault(false)
            }
            _uiState.update { it.copy(operationRunning = false) }
            if (success) {
                onSuccess()
                _events.tryEmit(FileManagerEvent.ShowMessage(successMessageRes))
                if (refresh) {
                    loadDirectory(_uiState.value.currentPath)
                }
            } else {
                _events.tryEmit(FileManagerEvent.ShowMessage(R.string.file_manager_operation_failed))
            }
        }
    }

    private fun loadDirectory(path: String) {
        loadJob?.cancel()
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                loading = true,
                directoryError = false,
                searchActive = false,
                searchBasePath = "",
                searchQuery = "",
                searchResults = emptyList(),
                searching = false,
            )
        }
        loadJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { listDirectory(path) }
            ensureActive()
            if (!result.adbAvailable) {
                _uiState.update {
                    it.copy(
                        loading = false,
                        adbAvailable = false,
                        entries = emptyList(),
                        directoryError = false,
                    )
                }
                return@launch
            }
            _uiState.update {
                it.copy(
                    loading = false,
                    adbAvailable = true,
                    currentPath = path,
                    entries = result.entries,
                    directoryError = result.failed,
                    selectionMode = false,
                    selectedPaths = emptySet(),
                )
            }
        }
    }

    private fun loadSnapshot(selectedTabId: String, currentPath: String): StateSnapshot {
        val tabs = detectTabs() ?: return StateSnapshot(adbAvailable = false)
        val selected = tabs.firstOrNull { it.id == selectedTabId && it.rootPath.isNotEmpty() }
        val tab = selected ?: tabs.first { it.rootPath.isNotEmpty() }
        val path = if (tab.id == selectedTabId && isWithinRoot(currentPath, tab.rootPath)) {
            currentPath
        } else {
            tab.rootPath
        }
        val result = listDirectory(path)
        if (!result.adbAvailable) return StateSnapshot(adbAvailable = false)
        return StateSnapshot(
            adbAvailable = true,
            tabs = tabs,
            tabId = tab.id,
            path = path,
            entries = result.entries,
            openFailed = result.failed,
        )
    }

    private fun detectTabs(): List<StorageTab>? {
        val command = "echo $MARK_USB_A; ls -1 /storage 2>/dev/null; " +
            "echo $MARK_USB_B; ls -1 /mnt/media_rw 2>/dev/null; echo $MARK_USB_END"
        val output = LocalAdb.execShell(command, LIST_TIMEOUT_MS).getOrNull() ?: return null
        val storageNames = section(output, MARK_USB_A, MARK_USB_B)
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it != "emulated" && it != "self" }
            .toList()
        val mediaNames = section(output, MARK_USB_B, MARK_USB_END)
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        val usbRoot = storageNames.firstOrNull()?.let { "/storage/$it" }
            ?: mediaNames.firstOrNull()?.let { "/mnt/media_rw/$it" }.orEmpty()
        return defaultTabs(usbRoot)
    }

    private fun listDirectory(path: String): DirectoryResult {
        // 先收集目录项再一次性调用 stat，避免根目录几十个条目时逐个启动 stat 进程
        val command = "if cd ${shellQuote(path)} 2>/dev/null; then echo $MARK_DIR_OK; " +
            "set --; for f in * .[!.]* ..?*; do [ -e \"\$f\" ] || continue; " +
            "set -- \"\$@\" \"\$f\"; done; " +
            "[ \"\$#\" -eq 0 ] || stat -Lc '%F|%s|%Y|%n' \"\$@\" 2>/dev/null; " +
            "else echo $MARK_DIR_ERR; fi"
        val output = LocalAdb.execShell(command, LIST_TIMEOUT_MS).getOrNull()
            ?: return DirectoryResult(adbAvailable = false, entries = emptyList(), failed = false)
        if (output.contains(MARK_DIR_ERR)) {
            return DirectoryResult(adbAvailable = true, entries = emptyList(), failed = true)
        }
        val content = output.substringAfter(MARK_DIR_OK, "")
        val entries = content.lineSequence()
            .mapNotNull { parseStatLine(it, baseDir = path) }
            .toList()
        val sorted = entries.sortedWith(collatorComparator())
        return DirectoryResult(adbAvailable = true, entries = sorted, failed = false)
    }

    private fun searchDirectory(basePath: String, query: String): List<FileEntry> {
        val escaped = query
            .replace("\\", "\\\\")
            .replace("*", "\\*")
            .replace("?", "\\?")
            .replace("[", "\\[")
            .replace("]", "\\]")
        val pattern = "*$escaped*"
        // 先 cd 进入目录再 find .，避免 /sdcard 符号链接作为 find 起点时不递归
        val command = "cd ${shellQuote(basePath)} 2>/dev/null || exit 0; " +
            "find . -mindepth 1 -iname ${shellQuote(pattern)} 2>/dev/null | " +
            "head -n $SEARCH_LIMIT | while IFS= read -r f; do " +
            "stat -Lc '%F|%s|%Y|%n' \"\$f\" 2>/dev/null; done"
        val output = LocalAdb.execShell(command, SEARCH_TIMEOUT_MS).getOrNull().orEmpty()
        return output.lineSequence()
            .mapNotNull { parseSearchStatLine(it, basePath) }
            .toList()
            .sortedWith(collatorComparator())
    }

    private fun parseSearchStatLine(line: String, basePath: String): FileEntry? {
        val cleanLine = line.trimEnd('\r')
        if (cleanLine.isEmpty()) return null
        val parts = cleanLine.split("|", limit = 4)
        if (parts.size < 4) return null
        val relativePath = parts[3].removePrefix("./").trimEnd('/')
        if (relativePath.isEmpty()) return null
        val name = relativePath.substringAfterLast('/')
        if (name.isEmpty()) return null
        return FileEntry(
            name = name,
            path = joinPath(basePath, relativePath),
            isDirectory = parts[0].contains("directory", ignoreCase = true),
            sizeBytes = parts[1].toLongOrNull() ?: 0L,
            modifiedEpochSec = parts[2].toLongOrNull() ?: 0L,
        )
    }

    private fun parseStatLine(line: String, baseDir: String): FileEntry? {
        val cleanLine = line.trimEnd('\r')
        if (cleanLine.isEmpty()) return null
        val parts = cleanLine.split("|", limit = 4)
        if (parts.size < 4) return null
        val rawName = parts[3]
        if (rawName.isEmpty()) return null
        val path = joinPath(baseDir, rawName)
        if (path.isEmpty()) return null
        return FileEntry(
            name = rawName,
            path = path,
            isDirectory = parts[0].contains("directory", ignoreCase = true),
            sizeBytes = parts[1].toLongOrNull() ?: 0L,
            modifiedEpochSec = parts[2].toLongOrNull() ?: 0L,
        )
    }

    private fun collatorComparator(): Comparator<FileEntry> {
        val collator = Collator.getInstance(Locale.CHINA)
        return Comparator { first, second ->
            if (first.isDirectory != second.isDirectory) {
                if (first.isDirectory) -1 else 1
            } else {
                collator.compare(first.name, second.name)
            }
        }
    }

    private fun uniqueDestination(
        targetDir: String,
        item: FileClipboardItem,
        takenNames: MutableSet<String>,
    ): String {
        val candidateBase: String
        val extension: String
        if (item.isDirectory) {
            candidateBase = item.name
            extension = ""
        } else {
            val dot = item.name.lastIndexOf('.')
            if (dot > 0) {
                candidateBase = item.name.substring(0, dot)
                extension = item.name.substring(dot)
            } else {
                candidateBase = item.name
                extension = ""
            }
        }
        var candidate = item.name
        var index = 1
        while (candidate in takenNames) {
            candidate = "$candidateBase ($index)$extension"
            index++
        }
        takenNames.add(candidate)
        return joinPath(targetDir, candidate)
    }

    private fun isProtectedEntry(path: String): Boolean {
        val normalized = normalizePath(path)
        if (normalized == "/") return true
        val tabs = _uiState.value.tabs
        if (tabs.any { normalizePath(it.rootPath) == normalized }) return true
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        val top = segments.firstOrNull() ?: return true
        if (top in PROTECTED_TOP_LEVEL) return true
        if (top == "data" && segments.size <= 2) return true
        if ((top == "storage" || top == "mnt") && segments.size <= 2) return true
        return false
    }

    private fun isProtectedWriteDirectory(path: String): Boolean {
        val normalized = normalizePath(path)
        if (normalized == "/") return true
        val tabs = _uiState.value.tabs
        if (tabs.any { it.kind == StorageTabKind.USB && normalizePath(it.rootPath) == normalized }) {
            return false
        }
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        val top = segments.firstOrNull() ?: return true
        if (top in PROTECTED_TOP_LEVEL) return true
        if (top == "data" && segments.size <= 2) return true
        if ((top == "storage" || top == "mnt") && segments.size <= 2) return true
        return false
    }

    private fun isValidName(name: String): Boolean {
        if (name.isBlank() || name == "." || name == "..") return false
        return !name.contains('/') && !name.contains('\u0000')
    }

    private fun isWithinRoot(path: String, rootPath: String): Boolean {
        val normalizedPath = normalizePath(path)
        val normalizedRoot = normalizePath(rootPath)
        if (normalizedRoot == "/") return normalizedPath.startsWith("/")
        return normalizedPath == normalizedRoot || normalizedPath.startsWith("$normalizedRoot/")
    }

    private fun normalizePath(path: String): String {
        val trimmed = path.trim().let { if (it.length > 1) it.trimEnd('/') else it }
        return trimmed.ifEmpty { "/" }
    }

    private fun joinPath(directory: String, name: String): String {
        return if (directory == "/") "/$name" else "${directory.trimEnd('/')}/$name"
    }

    private fun parentPath(path: String): String {
        val normalized = normalizePath(path)
        if (normalized == "/") return "/"
        return normalized.substringBeforeLast('/').ifEmpty { "/" }
    }

    private fun section(output: String, start: String, end: String): String {
        val startIndex = output.indexOf(start)
        if (startIndex < 0) return ""
        val contentStart = startIndex + start.length
        val endIndex = output.indexOf(end, contentStart)
        if (endIndex < 0) return ""
        return output.substring(contentStart, endIndex).trim()
    }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun FileEntry.toClipboardItem() = FileClipboardItem(path = path, name = name, isDirectory = isDirectory)

    private data class DirectoryResult(
        val adbAvailable: Boolean,
        val entries: List<FileEntry>,
        val failed: Boolean,
    )

    private data class StateSnapshot(
        val adbAvailable: Boolean,
        val tabs: List<StorageTab> = defaultTabs(),
        val tabId: String = INTERNAL_TAB_ID,
        val path: String = INTERNAL_ROOT,
        val entries: List<FileEntry> = emptyList(),
        val openFailed: Boolean = false,
    )
}
