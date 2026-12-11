package com.mexo.browser.ui

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mexo.browser.R
import com.mexo.browser.databinding.ActivityDownloadsBinding
import java.io.File

data class DownloadItem(
    val id: Long,
    val title: String,
    val status: Int,
    val bytesDownloaded: Long,
    val bytesTotal: Long,
    val localUri: String?,
    val mimeType: String?
)

class DownloadsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDownloadsBinding
    private lateinit var dm: DownloadManager
    private lateinit var adapter: DownloadAdapter
    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        binding = ActivityDownloadsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }
        dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        adapter = DownloadAdapter(
            onClick = { openDownload(it) },
            onAction = { showActions(it) }
        )
        binding.downloadsList.layoutManager = LinearLayoutManager(this)
        binding.downloadsList.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        handler.post(refreshRunnable)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refreshRunnable)
    }

    private fun refresh() {
        val items = queryDownloads()
        adapter.submit(items)
        binding.emptyText.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun queryDownloads(): List<DownloadItem> {
        val result = mutableListOf<DownloadItem>()
        var cursor: Cursor? = null
        try {
            cursor = dm.query(DownloadManager.Query())
            while (cursor.moveToNext()) {
                val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                result.add(
                    DownloadItem(
                        id = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)),
                        title = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TITLE))
                            ?: "Download",
                        status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                        bytesDownloaded = cursor.getLong(
                            cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                        ),
                        bytesTotal = total,
                        localUri = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)),
                        mimeType = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_MEDIA_TYPE))
                    )
                )
            }
        } catch (_: Exception) {
        } finally {
            cursor?.close()
        }
        return result.sortedByDescending { it.id }
    }

    private fun openDownload(item: DownloadItem) {
        if (item.status != DownloadManager.STATUS_SUCCESSFUL) {
            Toast.makeText(this, "Download is not finished yet", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = dm.getUriForDownloadedFile(item.id)
        if (uri == null) {
            Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType ?: "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "No app can open this file", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showActions(item: DownloadItem) {
        val running = item.status == DownloadManager.STATUS_RUNNING ||
            item.status == DownloadManager.STATUS_PENDING ||
            item.status == DownloadManager.STATUS_PAUSED
        val items = if (item.status == DownloadManager.STATUS_SUCCESSFUL) {
            arrayOf("Open", "Share", "Delete")
        } else if (running) {
            arrayOf("Cancel download", "Delete")
        } else {
            arrayOf("Delete")
        }
        AlertDialog.Builder(this)
            .setTitle(item.title)
            .setItems(items) { _, which ->
                val action = items[which]
                when (action) {
                    "Open" -> openDownload(item)
                    "Share" -> shareDownload(item)
                    "Cancel download" -> {
                        dm.remove(item.id)
                        refresh()
                    }
                    "Delete" -> {
                        // remove() deletes the downloaded file as well.
                        dm.remove(item.id)
                        refresh()
                    }
                }
            }
            .show()
    }

    private fun shareDownload(item: DownloadItem) {
        val localUri = item.localUri ?: return
        val file = try {
            File(Uri.parse(localUri).path ?: return)
        } catch (_: Exception) {
            return
        }
        if (!file.exists()) {
            Toast.makeText(this, "File not found", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = item.mimeType ?: "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, "Share file"))
    }

    inner class DownloadAdapter(
        private val onClick: (DownloadItem) -> Unit,
        private val onAction: (DownloadItem) -> Unit
    ) : RecyclerView.Adapter<DownloadAdapter.VH>() {

        private var items: List<DownloadItem> = emptyList()

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val title: TextView = v.findViewById(R.id.dlTitle)
            val status: TextView = v.findViewById(R.id.dlStatus)
            val progress: ProgressBar = v.findViewById(R.id.dlProgress)
            val action: ImageButton = v.findViewById(R.id.dlAction)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_download_row, parent, false))

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            val statusText = when (item.status) {
                DownloadManager.STATUS_RUNNING -> "Downloading"
                DownloadManager.STATUS_PENDING -> "Waiting"
                DownloadManager.STATUS_PAUSED -> "Paused"
                DownloadManager.STATUS_SUCCESSFUL -> "Completed"
                DownloadManager.STATUS_FAILED -> "Failed"
                else -> "Unknown"
            }
            val sizeText = if (item.bytesTotal > 0) {
                " • ${formatSize(item.bytesDownloaded)} / ${formatSize(item.bytesTotal)}"
            } else if (item.bytesDownloaded > 0) {
                " • ${formatSize(item.bytesDownloaded)}"
            } else ""
            holder.status.text = statusText + sizeText
            if (item.bytesTotal > 0) {
                holder.progress.visibility = View.VISIBLE
                holder.progress.progress =
                    ((item.bytesDownloaded * 100) / item.bytesTotal).toInt()
            } else {
                holder.progress.visibility =
                    if (item.status == DownloadManager.STATUS_RUNNING) View.VISIBLE else View.GONE
                holder.progress.isIndeterminate = true
            }
            holder.itemView.setOnClickListener { onClick(item) }
            holder.action.setOnClickListener { onAction(item) }
        }

        override fun getItemCount(): Int = items.size

        fun submit(list: List<DownloadItem>) {
            items = list
            notifyDataSetChanged()
        }

        private fun formatSize(bytes: Long): String {
            if (bytes < 1024) return "$bytes B"
            val units = arrayOf("KB", "MB", "GB")
            var value = bytes.toDouble()
            var unit = -1
            while (value >= 1024 && unit < units.size - 1) {
                value /= 1024
                unit++
            }
            return String.format("%.1f %s", value, units[unit])
        }
    }
}
