package com.fengshen.assistant.feature.files

import android.content.Context
import android.text.format.Formatter
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.fengshen.assistant.R
import com.fengshen.assistant.databinding.ItemFileEntryBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FileManagerAdapter(
    private val onEntryClick: (FileEntry) -> Unit,
    private val onEntryLongClick: (FileEntry) -> Unit,
    private val onEntryMoreClick: (FileEntry, View) -> Unit,
) : RecyclerView.Adapter<FileManagerAdapter.EntryViewHolder>() {

    private var entries: List<FileEntry> = emptyList()
    private var selectionMode: Boolean = false
    private var selectedPaths: Set<String> = emptySet()
    private var searchMode: Boolean = false
    private var searchBasePath: String = ""
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)

    fun submit(
        entries: List<FileEntry>,
        selectionMode: Boolean,
        selectedPaths: Set<String>,
        searchMode: Boolean,
        searchBasePath: String,
    ) {
        this.entries = entries
        this.selectionMode = selectionMode
        this.selectedPaths = selectedPaths
        this.searchMode = searchMode
        this.searchBasePath = searchBasePath
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EntryViewHolder {
        val binding = ItemFileEntryBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return EntryViewHolder(binding)
    }

    override fun onBindViewHolder(holder: EntryViewHolder, position: Int) {
        holder.bind(entries[position])
    }

    override fun getItemCount(): Int = entries.size

    inner class EntryViewHolder(
        private val binding: ItemFileEntryBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(entry: FileEntry) {
            val context = binding.root.context
            binding.fileName.text = entry.name
            binding.fileDetail.text = entryDetail(entry, context)
            binding.fileIcon.setImageResource(
                when {
                    entry.isDirectory -> R.drawable.ic_file_folder
                    entry.isApk -> R.drawable.ic_file_apk
                    else -> R.drawable.ic_file_document
                },
            )
            val showSelection = selectionMode && !searchMode
            binding.fileCheckbox.visibility = if (showSelection) View.VISIBLE else View.GONE
            binding.fileCheckbox.isChecked = entry.path in selectedPaths
            binding.fileMore.visibility = if (!selectionMode && !searchMode) View.VISIBLE else View.GONE
            binding.root.setOnClickListener { onEntryClick(entry) }
            binding.root.setOnLongClickListener {
                onEntryLongClick(entry)
                true
            }
            binding.fileMore.setOnClickListener { onEntryMoreClick(entry, it) }
        }

        private fun entryDetail(entry: FileEntry, context: Context): String {
            if (searchMode) {
                val base = searchBasePath.trimEnd('/')
                val relative = entry.path.removePrefix(base).trimStart('/')
                return if (entry.isDirectory) relative else "$relative · ${formatSize(entry.sizeBytes, context)}"
            }
            val time = if (entry.modifiedEpochSec > 0L) {
                timeFormat.format(Date(entry.modifiedEpochSec * 1000L))
            } else {
                "--"
            }
            return if (entry.isDirectory) {
                time
            } else {
                "${formatSize(entry.sizeBytes, context)} · $time"
            }
        }

        private fun formatSize(bytes: Long, context: Context): String {
            return Formatter.formatShortFileSize(context, bytes)
        }
    }
}
