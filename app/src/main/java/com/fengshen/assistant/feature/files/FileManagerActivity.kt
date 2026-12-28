package com.fengshen.assistant.feature.files

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.fengshen.assistant.R
import com.fengshen.assistant.core.LanNetwork
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.databinding.ActivityFileManagerBinding
import com.fengshen.assistant.databinding.DialogFileTransferBinding
import com.fengshen.assistant.databinding.DialogFileTransferQrBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FileManagerActivity : AppCompatActivity() {
    private lateinit var binding: ActivityFileManagerBinding
    private val viewModel: FileManagerViewModel by viewModels()
    private lateinit var adapter: FileManagerAdapter

    private val storageManager: StorageManager by lazy { getSystemService(StorageManager::class.java) }
    private val volumeCallback = object : StorageManager.StorageVolumeCallback() {
        override fun onStateChanged(volume: StorageVolume) {
            viewModel.refresh()
        }
    }

    private var renderedTabsKey: String? = null
    private var renderedBreadcrumbKey: String? = null
    private var updatingSearchText = false
    private var wasSearchActive = false
    private var transferDialog: AlertDialog? = null
    private var transferBinding: DialogFileTransferBinding? = null
    private var transferDialogSharedPath = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFileManagerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        adapter = FileManagerAdapter(
            onEntryClick = ::onEntryClick,
            onEntryLongClick = ::onEntryLongClick,
            onEntryMoreClick = ::onEntryMoreClick,
        )
        binding.fileList.layoutManager = LinearLayoutManager(this)
        binding.fileList.adapter = adapter

        setupActions()
        setupSearchInput()
        registerBackHandling()
        observeState()
    }

    override fun onStart() {
        super.onStart()
        storageManager.registerStorageVolumeCallback(mainExecutor, volumeCallback)
    }

    override fun onStop() {
        storageManager.unregisterStorageVolumeCallback(volumeCallback)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }

    private fun setupActions() {
        binding.backButton.setOnClickListener {
            if (!handleBackAction()) finish()
        }
        binding.newFolderButton.setOnClickListener { promptNewFolder() }
        binding.transferButton.setOnClickListener { showTransferDialog() }
        binding.searchButton.setOnClickListener { viewModel.startSearch() }
        binding.cancelSearchButton.setOnClickListener {
            hideKeyboard()
            viewModel.cancelSearch()
        }
        binding.selectAllButton.setOnClickListener { viewModel.toggleSelectAll() }
        binding.copySelectedButton.setOnClickListener { viewModel.copySelected() }
        binding.cutSelectedButton.setOnClickListener { viewModel.cutSelected() }
        binding.deleteSelectedButton.setOnClickListener { confirmDeleteSelected() }
        binding.cancelSelectionButton.setOnClickListener { viewModel.exitSelectionMode() }
        binding.pasteButton.setOnClickListener { viewModel.pasteClipboard() }
        binding.cancelPasteButton.setOnClickListener { viewModel.cancelClipboard() }
    }

    private fun setupSearchInput() {
        binding.searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updatingSearchText) return
                viewModel.setSearchQuery(s?.toString().orEmpty())
            }
        })
        binding.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
    }

    private fun registerBackHandling() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!handleBackAction()) {
                    finish()
                }
            }
        })
    }

    private fun handleBackAction(): Boolean {
        val state = viewModel.uiState.value
        if (state.selectionMode) {
            viewModel.exitSelectionMode()
            return true
        }
        if (state.searchActive) {
            hideKeyboard()
            viewModel.cancelSearch()
            return true
        }
        val tab = state.tabs.firstOrNull { it.id == state.selectedTabId }
        if (tab != null && normalizePath(state.currentPath) != normalizePath(tab.rootPath)) {
            viewModel.navigateUp()
            return true
        }
        return false
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect(::render)
                }
                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            is FileManagerEvent.ShowMessage -> {
                                Toast.makeText(this@FileManagerActivity, event.messageRes, Toast.LENGTH_SHORT).show()
                            }
                            is FileManagerEvent.OpenFile -> {
                                openFileWithSystem(event.uri, event.mimeType)
                            }
                        }
                    }
                }
                launch {
                    FileTransferService.state.collect(::updateTransferDialog)
                }
                launch {
                    FileTransferService.events.collect { messageRes ->
                        transferBinding?.startTransferButton?.isEnabled = true
                        Toast.makeText(this@FileManagerActivity, messageRes, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun render(state: FileManagerUiState) {
        renderTabs(state)
        renderBreadcrumb(state)
        renderSearchAndSelection(state)
        renderClipboard(state)
        renderList(state)
    }

    private fun renderTabs(state: FileManagerUiState) {
        val key = state.tabs.joinToString("|") { "${it.id}@${it.labelRes}:${it.rootPath}" } +
            "#${state.selectedTabId}"
        if (renderedTabsKey != key) {
            renderedTabsKey = key
            binding.tabsContainer.removeAllViews()
            val selectedColor = ContextCompat.getColor(this, R.color.accent)
            val normalColor = ContextCompat.getColor(this, R.color.text_secondary)
            val tabHeight = resources.getDimensionPixelSize(R.dimen.segment_height)
            val tabPadding = resources.getDimensionPixelSize(R.dimen.segment_tab_padding_horizontal)
            val tabIconSize = resources.getDimensionPixelSize(R.dimen.segment_tab_icon_size)
            val tabIconGap = resources.getDimensionPixelSize(R.dimen.segment_tab_icon_gap)
            state.tabs.forEach { tab ->
                val selected = tab.id == state.selectedTabId
                val color = if (selected) selectedColor else normalColor
                val chip = LinearLayout(this).apply {
                    gravity = Gravity.CENTER
                    minimumHeight = tabHeight
                    orientation = LinearLayout.HORIZONTAL
                    isClickable = true
                    isFocusable = true
                    setPadding(tabPadding, 0, tabPadding, 0)
                    setBackgroundResource(if (selected) R.drawable.bg_segment_selected else 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener { viewModel.selectTab(tab.id) }
                }
                chip.addView(
                    ImageView(this).apply {
                        setImageResource(R.drawable.ic_file_folder)
                        imageTintList = ColorStateList.valueOf(color)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        layoutParams = LinearLayout.LayoutParams(tabIconSize, tabIconSize)
                    },
                )
                chip.addView(
                    TextView(this).apply {
                        text = tabLabel(tab)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextAppearance(R.style.TextAppearance_Fengshen_Label)
                        setTextColor(color)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            marginStart = tabIconGap
                        }
                    },
                )
                binding.tabsContainer.addView(chip)
            }
        }
    }

    private fun renderBreadcrumb(state: FileManagerUiState) {
        val tabsKey = state.tabs.joinToString("|") { "${it.id}:${it.rootPath}" }
        val key = "$tabsKey#${state.selectedTabId}#${state.currentPath}"
        if (renderedBreadcrumbKey != key) {
            renderedBreadcrumbKey = key
            binding.breadcrumbContainer.removeAllViews()
            val tab = state.tabs.firstOrNull { it.id == state.selectedTabId } ?: return
            val segments = buildBreadcrumbSegments(tab, state.currentPath)
            val secondaryColor = ContextCompat.getColor(this, R.color.text_secondary)
            val currentColor = ContextCompat.getColor(this, R.color.accent)
            val pillHeight = resources.getDimensionPixelSize(R.dimen.file_pill_min_height)
            val pillPadding = resources.getDimensionPixelSize(R.dimen.file_pill_padding_horizontal)
            val chevronSize = resources.getDimensionPixelSize(R.dimen.path_chevron_size)
            val chevronGap = resources.getDimensionPixelSize(R.dimen.path_chevron_gap)
            segments.forEachIndexed { index, (label, path) ->
                if (index > 0) {
                    binding.breadcrumbContainer.addView(
                        ImageView(this).apply {
                            setImageResource(R.drawable.ic_chevron_right)
                            imageTintList = ColorStateList.valueOf(secondaryColor)
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            layoutParams = LinearLayout.LayoutParams(chevronSize, chevronSize).apply {
                                marginStart = chevronGap
                                marginEnd = chevronGap
                            }
                        },
                    )
                }
                val isCurrent = path == state.currentPath
                binding.breadcrumbContainer.addView(
                    TextView(this).apply {
                        text = label
                        maxLines = 1
                        gravity = Gravity.CENTER
                        minHeight = pillHeight
                        setPadding(pillPadding, 0, pillPadding, 0)
                        setTextAppearance(R.style.TextAppearance_Fengshen_Label)
                        setTextColor(if (isCurrent) currentColor else secondaryColor)
                        setBackgroundResource(
                            if (isCurrent) R.drawable.bg_pill_selected else R.drawable.bg_pill_normal,
                        )
                        if (!isCurrent) {
                            isClickable = true
                            setOnClickListener { viewModel.openDirectory(path) }
                        }
                    },
                )
            }
            binding.breadcrumbScroll.post { binding.breadcrumbScroll.fullScroll(View.FOCUS_RIGHT) }
        }
    }

    private fun renderSearchAndSelection(state: FileManagerUiState) {
        val selectionVisible = state.selectionMode
        val searchVisible = state.searchActive && !selectionVisible
        val normalVisible = !selectionVisible && !searchVisible
        binding.selectionBar.visibility = if (selectionVisible) View.VISIBLE else View.GONE
        binding.searchBarRow.visibility = if (searchVisible) View.VISIBLE else View.GONE
        binding.normalActionBar.visibility = if (normalVisible) View.VISIBLE else View.GONE

        val adbReady = state.adbAvailable && !state.operationRunning
        binding.newFolderButton.isEnabled = adbReady
        binding.searchButton.isEnabled = adbReady
        binding.searchInput.isEnabled = adbReady
        binding.cancelSearchButton.isEnabled = !state.operationRunning
        val currentText = binding.searchInput.text?.toString().orEmpty()
        if (currentText != state.searchQuery) {
            updatingSearchText = true
            binding.searchInput.setText(state.searchQuery)
            binding.searchInput.setSelection(state.searchQuery.length)
            updatingSearchText = false
        }
        if (state.searchActive && !wasSearchActive) {
            binding.searchBarRow.post {
                if (binding.searchBarRow.visibility != View.VISIBLE) return@post
                binding.searchInput.requestFocus()
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(binding.searchInput, 0)
            }
        }
        wasSearchActive = state.searchActive

        binding.selectedCount.text = getString(R.string.file_manager_selected_count, state.selectedPaths.size)
        val allSelected = state.entries.isNotEmpty() && state.selectedPaths.size == state.entries.size
        binding.selectAllButton.text = getString(
            if (allSelected) R.string.file_manager_deselect_all else R.string.file_manager_select_all,
        )
        binding.selectAllButton.isEnabled = !state.operationRunning && state.entries.isNotEmpty()
        binding.copySelectedButton.isEnabled = !state.operationRunning && state.selectedPaths.isNotEmpty()
        binding.cutSelectedButton.isEnabled = !state.operationRunning && state.selectedPaths.isNotEmpty()
        binding.deleteSelectedButton.isEnabled = !state.operationRunning && state.selectedPaths.isNotEmpty()
        binding.cancelSelectionButton.isEnabled = !state.operationRunning
    }

    private fun renderClipboard(state: FileManagerUiState) {
        val clipboard = state.clipboard
        val showClipboard = clipboard != null && !state.selectionMode && !state.searchActive
        binding.clipboardBar.visibility = if (showClipboard) View.VISIBLE else View.GONE
        if (clipboard != null) {
            val first = clipboard.items.first()
            binding.clipboardText.text = if (clipboard.items.size == 1) {
                getString(R.string.file_manager_paste_label, first.name)
            } else {
                getString(R.string.file_manager_paste_multi, first.name, clipboard.items.size)
            }
        }
        val adbReady = state.adbAvailable && !state.operationRunning
        binding.pasteButton.isEnabled = adbReady
        binding.cancelPasteButton.isEnabled = !state.operationRunning
    }

    private fun renderList(state: FileManagerUiState) {
        val searchingResults = state.searchActive && state.searchQuery.isNotBlank()
        val entries = if (searchingResults) state.searchResults else state.entries
        adapter.submit(
            entries = entries,
            selectionMode = state.selectionMode,
            selectedPaths = state.selectedPaths,
            searchMode = searchingResults,
            searchBasePath = state.searchBasePath,
        )

        val showLoading = state.loading || (searchingResults && state.searching)
        binding.loadingIndicator.visibility = if (showLoading) View.VISIBLE else View.GONE
        binding.fileList.visibility = if (showLoading) View.GONE else View.VISIBLE

        val emptyMessage = when {
            showLoading -> null
            !state.adbAvailable && !state.searchActive -> getString(R.string.adb_unavailable_hint)
            searchingResults && entries.isEmpty() -> getString(R.string.file_manager_search_empty)
            state.directoryError -> getString(R.string.file_manager_open_failed)
            !searchingResults && entries.isEmpty() -> getString(R.string.file_manager_empty)
            else -> null
        }
        binding.emptyText.visibility = if (emptyMessage != null) View.VISIBLE else View.GONE
        if (emptyMessage != null) {
            binding.emptyText.text = emptyMessage
        }
    }

    private fun onEntryClick(entry: FileEntry) {
        val state = viewModel.uiState.value
        if (state.selectionMode) {
            viewModel.toggleSelection(entry.path)
            return
        }
        if (entry.isDirectory) {
            viewModel.openDirectory(entry.path)
            return
        }
        if (entry.isApk) {
            confirmInstall(entry)
        } else {
            viewModel.openFile(entry)
        }
    }

    private fun onEntryLongClick(entry: FileEntry) {
        val state = viewModel.uiState.value
        if (state.searchActive) return
        if (!state.selectionMode) {
            viewModel.enterSelectionMode()
        }
        viewModel.toggleSelection(entry.path)
    }

    private fun onEntryMoreClick(entry: FileEntry, anchor: View) {
        val popup = PopupMenu(this, anchor)
        if (entry.isApk) {
            popup.menu.add(0, MENU_INSTALL, 0, R.string.file_manager_install)
        }
        popup.menu.add(0, MENU_RENAME, 1, R.string.file_manager_rename)
        popup.menu.add(0, MENU_COPY, 2, R.string.file_manager_copy)
        popup.menu.add(0, MENU_CUT, 3, R.string.file_manager_cut)
        popup.menu.add(0, MENU_DELETE, 4, R.string.file_manager_delete)
        popup.menu.add(0, MENU_DETAILS, 5, R.string.file_manager_details)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                MENU_INSTALL -> confirmInstall(entry)
                MENU_RENAME -> promptRename(entry)
                MENU_COPY -> viewModel.copyEntry(entry)
                MENU_CUT -> viewModel.cutEntry(entry)
                MENU_DELETE -> confirmDeleteEntries(listOf(entry))
                MENU_DETAILS -> showFileInfo(entry)
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        popup.show()
    }

    private fun promptNewFolder() {
        promptInput(
            titleRes = R.string.file_manager_input_new_folder_title,
            initial = "",
            hintRes = R.string.file_manager_input_new_folder_hint,
        ) { name ->
            viewModel.createFolder(name)
        }
    }

    private fun promptRename(entry: FileEntry) {
        promptInput(
            titleRes = R.string.file_manager_input_rename_title,
            initial = entry.name,
            hintRes = R.string.file_manager_input_hint,
        ) { name ->
            viewModel.renameEntry(entry, name)
        }
    }

    private fun promptInput(
        titleRes: Int,
        initial: String,
        hintRes: Int,
        onConfirm: (String) -> Unit,
    ) {
        val input = TextInputEditText(this)
        val layout = TextInputLayout(this).apply {
            hint = getString(hintRes)
            addView(input)
        }
        val horizontalPadding = resources.getDimensionPixelSize(R.dimen.dialog_content_padding_horizontal)
        val topPadding = resources.getDimensionPixelSize(R.dimen.dialog_content_padding_top)
        val container = FrameLayout(this).apply {
            setPadding(horizontalPadding, topPadding, horizontalPadding, 0)
            addView(layout, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setView(container)
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.common_confirm) { _, _ ->
                onConfirm(input.text?.toString().orEmpty())
            }
            .show()
        input.setText(initial)
        input.setSelection(initial.length)
        input.requestFocus()
    }

    private fun confirmDeleteSelected() {
        val state = viewModel.uiState.value
        val entries = state.entries.filter { it.path in state.selectedPaths }
        confirmDeleteEntries(entries)
    }

    private fun confirmDeleteEntries(entries: List<FileEntry>) {
        if (entries.isEmpty()) return
        val message = if (entries.size == 1) {
            getString(R.string.file_manager_delete_confirm_one, entries.first().name)
        } else {
            getString(R.string.file_manager_delete_confirm_multi, entries.size)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.file_manager_delete)
            .setMessage(message)
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.common_confirm) { _, _ ->
                viewModel.deleteEntries(entries)
            }
            .show()
    }

    private fun confirmInstall(entry: FileEntry) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.file_manager_install)
            .setMessage(getString(R.string.file_manager_install_confirm, entry.name))
            .setNegativeButton(R.string.common_cancel, null)
            .setPositiveButton(R.string.common_confirm) { _, _ ->
                viewModel.installApk(entry)
            }
            .show()
    }

    private fun openFileWithSystem(uri: Uri, mimeType: String) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.file_manager_no_viewer, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showFileInfo(entry: FileEntry) {
        val type = when {
            entry.isDirectory -> getString(R.string.file_manager_type_folder)
            entry.isApk -> getString(R.string.file_manager_type_apk)
            else -> getString(R.string.file_manager_type_file)
        }
        val size = if (entry.isDirectory) "--" else Formatter.formatShortFileSize(this, entry.sizeBytes)
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
            .format(Date(entry.modifiedEpochSec * 1000L))
        val message = getString(
            R.string.file_manager_info_format,
            entry.name,
            entry.path,
            type,
            size,
            time,
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.file_manager_info_title)
            .setMessage(message)
            .setPositiveButton(R.string.common_confirm, null)
            .show()
    }

    private fun showTransferDialog() {
        if (transferDialog?.isShowing == true) return
        val dialogBinding = DialogFileTransferBinding.inflate(layoutInflater)
        transferDialogSharedPath = viewModel.uiState.value.currentPath
        dialogBinding.startTransferButton.setOnClickListener {
            val state = viewModel.uiState.value
            val tab = state.tabs.firstOrNull { it.id == state.selectedTabId }
            when {
                tab?.kind == StorageTabKind.ROOT -> {
                    Toast.makeText(this, R.string.file_manager_transfer_root_not_supported, Toast.LENGTH_SHORT).show()
                }

                !state.adbAvailable -> {
                    Toast.makeText(this, R.string.adb_not_available, Toast.LENGTH_SHORT).show()
                }

                LanNetwork.primaryIpv4().isBlank() -> {
                    Toast.makeText(this, R.string.file_manager_transfer_no_network, Toast.LENGTH_SHORT).show()
                }

                else -> {
                    dialogBinding.startTransferButton.isEnabled = false
                    FileTransferService.start(this, state.currentPath)
                }
            }
        }
        dialogBinding.stopTransferButton.setOnClickListener {
            FileTransferService.stop(this)
        }
        dialogBinding.showQrButton.setOnClickListener {
            val url = FileTransferService.state.value.url
            if (url.isNotBlank()) showTransferQrDialog(url)
        }
        dialogBinding.transferAddressText.setOnClickListener {
            val url = FileTransferService.state.value.url
            if (url.isNotBlank()) copyTransferUrl(url)
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.file_manager_transfer_title)
            .setView(dialogBinding.root)
            .setNegativeButton(R.string.file_manager_transfer_close, null)
            .setOnDismissListener {
                transferDialog = null
                transferBinding = null
                transferDialogSharedPath = ""
            }
            .show()
        transferDialog = dialog
        transferBinding = dialogBinding
        updateTransferDialog(FileTransferService.state.value)
    }

    private fun updateTransferDialog(state: FileTransferState) {
        val dialogBinding = transferBinding ?: return
        val running = state.running
        val sharedPath = if (running) state.sharedPath else transferDialogSharedPath
        dialogBinding.transferStatusText.setText(
            if (running) R.string.file_manager_transfer_status_running else R.string.file_manager_transfer_status_stopped,
        )
        dialogBinding.transferPathText.text = getString(R.string.file_manager_transfer_shared_path, sharedPath)
        dialogBinding.startTransferButton.isEnabled = !running
        dialogBinding.startTransferButton.visibility = if (running) View.GONE else View.VISIBLE
        dialogBinding.showQrButton.visibility = if (running) View.VISIBLE else View.GONE
        dialogBinding.stopTransferButton.visibility = if (running) View.VISIBLE else View.GONE
        val showAddress = running && state.url.isNotBlank()
        dialogBinding.transferAddressText.visibility = if (showAddress) View.VISIBLE else View.GONE
        if (showAddress) {
            dialogBinding.transferAddressText.text =
                getString(R.string.file_manager_transfer_address, state.url)
        }
    }

    private fun copyTransferUrl(url: String) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(
            ClipData.newPlainText(getString(R.string.file_manager_transfer_title), url),
        )
        Toast.makeText(this, R.string.file_manager_transfer_url_copied, Toast.LENGTH_SHORT).show()
    }

    private fun showTransferQrDialog(url: String) {
        val bitmap = generateQrBitmap(url)
        if (bitmap == null) {
            Toast.makeText(this, R.string.file_manager_transfer_qr_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val qrBinding = DialogFileTransferQrBinding.inflate(layoutInflater)
        qrBinding.transferQrImage.setImageBitmap(bitmap)
        qrBinding.transferQrUrl.text = url
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.file_manager_transfer_qr_title)
            .setView(qrBinding.root)
            .setPositiveButton(R.string.file_manager_transfer_close, null)
            .show()
    }

    private fun generateQrBitmap(content: String): Bitmap? {
        val size = resources.getDimensionPixelSize(R.dimen.transfer_qr_size)
        val hints = mapOf<EncodeHintType, Any>(
            EncodeHintType.MARGIN to 2,
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        )
        return runCatching {
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
            val pixels = IntArray(size * size)
            for (y in 0 until size) {
                val offset = y * size
                for (x in 0 until size) {
                    pixels[offset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }

    private fun buildBreadcrumbSegments(tab: StorageTab, currentPath: String): List<Pair<String, String>> {
        val root = normalizePath(tab.rootPath)
        val current = normalizePath(currentPath)
        val result = mutableListOf(tabLabel(tab) to root)
        if (current == root) return result
        val relative = if (root == "/") {
            current.trimStart('/')
        } else if (current.startsWith("$root/")) {
            current.removePrefix("$root/")
        } else {
            ""
        }
        var path = root
        relative.split('/').filter { it.isNotEmpty() }.forEach { part ->
            path = if (path == "/") "/$part" else "$path/$part"
            result.add(part to path)
        }
        return result
    }

    private fun tabLabel(tab: StorageTab): String = getString(tab.labelRes)

    private fun normalizePath(path: String): String {
        val trimmed = path.trim().let { if (it.length > 1) it.trimEnd('/') else it }
        return trimmed.ifEmpty { "/" }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)
        binding.searchInput.clearFocus()
    }

    private companion object {
        const val MENU_INSTALL = 1
        const val MENU_RENAME = 2
        const val MENU_COPY = 3
        const val MENU_CUT = 4
        const val MENU_DELETE = 5
        const val MENU_DETAILS = 6
    }
}
