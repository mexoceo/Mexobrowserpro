package com.mexo.browser.ui

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.mexo.browser.R
import com.mexo.browser.data.Bookmark
import com.mexo.browser.data.HistoryEntry
import com.mexo.browser.data.SettingsStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Unified Library screen (Quetta-style): Favorites / History / Downloads /
 * Playlist behind one segmented pill, with live search per section.
 * Everything is backed by the real stores: Room bookmarks/history via
 * [BrowserViewModel], the system [DownloadManager], and the offline-pages
 * JSON in DataStore.
 */
class LibraryActivity : AppCompatActivity() {

    private enum class Section { FAVORITES, HISTORY, DOWNLOADS, PLAYLIST }

    private val viewModel: BrowserViewModel by viewModels()
    private lateinit var settings: SettingsStore
    private lateinit var dm: DownloadManager

    private var section: Section = Section.FAVORITES
    private var query: String = ""
    private var sortByName: Boolean = true

    // Favorites drill-in: null = folder list, STARRED = favourite bookmarks,
    // anything else = that folder's name.
    private var favFolder: String? = null

    private var allBookmarks: List<Bookmark> = emptyList()
    private var historyEntries: List<HistoryEntry> = emptyList()
    private var downloads: List<DlItem> = emptyList()
    private var offlinePages: List<OfflineEntry> = emptyList()

    private lateinit var content: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var clearSearchBtn: ImageButton
    private val segmentViews = mutableListOf<Pair<Section, ImageView>>()
    private var suppressSearchWatcher = false

    private var historyJob: Job? = null

    private val handler = Handler(Looper.getMainLooper())
    private val downloadRefresh = object : Runnable {
        override fun run() {
            if (section == Section.DOWNLOADS) {
                downloads = queryDownloads()
                render()
            }
            handler.postDelayed(this, 1000)
        }
    }
    private var downloadRefreshRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        settings = SettingsStore(this)
        dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

        section = when (intent.getStringExtra(EXTRA_TAB)) {
            TAB_HISTORY -> Section.HISTORY
            TAB_DOWNLOADS -> Section.DOWNLOADS
            TAB_PLAYLIST -> Section.PLAYLIST
            else -> Section.FAVORITES
        }

        setContentView(buildRoot())
        updateSegments()
        updateSearchHint()

        onBackPressedDispatcher.addCallback(this) {
            if (section == Section.FAVORITES && favFolder != null && query.isEmpty()) {
                favFolder = null
                render()
            } else {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        }

        observeBookmarks()
        observeHistory()
        observeOfflinePages()
        if (section == Section.DOWNLOADS) downloads = queryDownloads()
        render()
    }

    override fun onResume() {
        super.onResume()
        updateDownloadRefresh()
    }

    override fun onPause() {
        super.onPause()
        stopDownloadRefresh()
    }

    // ------------------------------------------------------------------ UI shell

    private fun buildRoot(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.color.app_bg)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(buildTopBar())
        root.addView(buildSearchBar())

        content = SettingsUi.column(this)
        content.setPadding(dp(16), dp(4), dp(16), dp(28))
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(content)
        }
        root.addView(scroll)
        return root
    }

    private fun buildTopBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(4))
        }
        bar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_chevron_down)
            background = null
            contentDescription = "Back"
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            setOnClickListener { finish() }
        })

        val segmented = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_url_bar)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val segments = listOf(
            Section.FAVORITES to (R.drawable.ic_heart to "Favorites"),
            Section.HISTORY to (R.drawable.ic_clock to "History"),
            Section.DOWNLOADS to (R.drawable.ic_download to "Downloads"),
            Section.PLAYLIST to (R.drawable.ic_playlist to "Playlist")
        )
        for ((sec, iconAndLabel) in segments) {
            val icon = ImageView(this).apply {
                setImageResource(iconAndLabel.first)
                contentDescription = iconAndLabel.second
                setPadding(dp(10), dp(9), dp(10), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                isClickable = true
                isFocusable = true
                setOnClickListener { selectSection(sec) }
            }
            segmentViews.add(sec to icon)
            segmented.addView(icon)
        }
        bar.addView(segmented)

        bar.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_more_vert)
            background = null
            contentDescription = "More options"
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            setOnClickListener { showOverflow(it) }
        })
        return bar
    }

    private fun buildSearchBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_url_bar)
            setPadding(dp(16), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
            ).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
                topMargin = dp(6)
                bottomMargin = dp(6)
            }
        }
        bar.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            alpha = 0.55f
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                marginEnd = dp(10)
            }
        })
        searchInput = EditText(this).apply {
            background = null
            textSize = 15.5f
            maxLines = 1
            setHintTextColor(GRAY)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    if (suppressSearchWatcher) return
                    query = s?.toString()?.trim() ?: ""
                    clearSearchBtn.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                    // History search goes through the DAO; the rest filter locally.
                    if (section == Section.HISTORY) observeHistory() else render()
                }

                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        bar.addView(searchInput)
        clearSearchBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_close)
            background = null
            contentDescription = "Clear search"
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener { searchInput.setText("") }
        }
        bar.addView(clearSearchBtn)
        return bar
    }

    private fun selectSection(target: Section) {
        if (target == section) return
        section = target
        favFolder = null
        suppressSearchWatcher = true
        searchInput.setText("")
        suppressSearchWatcher = false
        query = ""
        clearSearchBtn.visibility = View.GONE
        updateSegments()
        updateSearchHint()
        if (section == Section.HISTORY) observeHistory()
        if (section == Section.DOWNLOADS) downloads = queryDownloads()
        updateDownloadRefresh()
        render()
    }

    private fun updateSegments() {
        val pink = ContextCompat.getColor(this, R.color.mexo_pink)
        for ((sec, icon) in segmentViews) {
            if (sec == section) {
                icon.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(20).toFloat()
                    setColor(pink)
                }
                icon.setColorFilter(Color.WHITE)
            } else {
                icon.background = null
                icon.setColorFilter(GRAY)
            }
        }
    }

    private fun updateSearchHint() {
        searchInput.hint = when (section) {
            Section.FAVORITES -> "Search Favorites"
            Section.HISTORY -> "Search History"
            Section.DOWNLOADS -> "Search Downloads"
            Section.PLAYLIST -> "Search Playlist"
        }
    }

    // ------------------------------------------------------------------ data

    private fun observeBookmarks() {
        lifecycleScope.launch {
            viewModel.bookmarks.collectLatest { list ->
                allBookmarks = list
                if (section == Section.FAVORITES || section == Section.PLAYLIST) render()
            }
        }
    }

    private fun observeHistory() {
        historyJob?.cancel()
        historyJob = lifecycleScope.launch {
            val flow = if (query.isEmpty()) viewModel.recentHistory
            else viewModel.searchHistory(query)
            flow.collectLatest { list ->
                historyEntries = list
                if (section == Section.HISTORY) render()
            }
        }
    }

    private fun observeOfflinePages() {
        lifecycleScope.launch {
            settings.prefs
                .map { SettingsStore.str(it, SettingsStore.Keys.OFFLINE_PAGES_JSON, "") }
                .distinctUntilChanged()
                .collectLatest { json ->
                    offlinePages = parseOfflinePages(json)
                    if (section == Section.PLAYLIST) render()
                }
        }
    }

    private fun updateDownloadRefresh() {
        if (section == Section.DOWNLOADS && !downloadRefreshRunning) {
            downloadRefreshRunning = true
            handler.post(downloadRefresh)
        } else if (section != Section.DOWNLOADS) {
            stopDownloadRefresh()
        }
    }

    private fun stopDownloadRefresh() {
        downloadRefreshRunning = false
        handler.removeCallbacks(downloadRefresh)
    }

    // ------------------------------------------------------------------ render

    private fun render() {
        if (!::content.isInitialized) return
        content.removeAllViews()
        when (section) {
            Section.FAVORITES -> renderFavorites()
            Section.HISTORY -> renderHistory()
            Section.DOWNLOADS -> renderDownloads()
            Section.PLAYLIST -> renderPlaylist()
        }
    }

    // ---- Favorites

    private fun renderFavorites() {
        val folder = favFolder
        when {
            query.isNotEmpty() -> {
                content.addView(headerRow("Favorites", showSort = true))
                val matches = sortBookmarks(allBookmarks.filter { matchesQuery(it.title, it.url) })
                if (matches.isEmpty()) {
                    content.addView(emptyCard("No favorites match \"$query\"."))
                } else {
                    content.addView(bookmarkCard(matches))
                }
            }
            folder != null -> {
                val title = if (folder == STARRED) "Favorites" else folder
                content.addView(drillInHeader(title))
                val items = sortBookmarks(
                    if (folder == STARRED) allBookmarks.filter { it.isFavorite }
                    else allBookmarks.filter { folderOf(it) == folder }
                )
                if (items.isEmpty()) {
                    content.addView(emptyCard("Nothing here yet."))
                } else {
                    content.addView(bookmarkCard(items))
                }
            }
            else -> {
                content.addView(headerRow("Favorites", showSort = true))
                if (allBookmarks.isEmpty()) {
                    content.addView(
                        emptyCard(
                            "No bookmarks yet. Open a page, then ⋮ menu → Add bookmark."
                        )
                    )
                    return
                }
                val card = SettingsUi.card(this)
                var first = true
                val starred = allBookmarks.filter { it.isFavorite }
                if (starred.isNotEmpty()) {
                    card.addView(
                        folderRow(R.drawable.ic_heart, "Favorites", starred.size, pinkIcon = true) {
                            favFolder = STARRED
                            render()
                        }
                    )
                    first = false
                }
                val byFolder = allBookmarks.groupBy { folderOf(it) }
                val folderNames = if (sortByName) {
                    byFolder.keys.sortedBy { it.lowercase(Locale.getDefault()) }
                } else {
                    byFolder.entries
                        .sortedByDescending { entry -> entry.value.maxOf { it.createdAt } }
                        .map { it.key }
                }
                for (name in folderNames) {
                    if (!first) card.addView(rowDivider())
                    first = false
                    card.addView(
                        folderRow(R.drawable.ic_folder, name, byFolder[name]?.size ?: 0) {
                            favFolder = name
                            render()
                        }
                    )
                }
                content.addView(card)
            }
        }
    }

    private fun folderOf(bookmark: Bookmark): String =
        bookmark.folder.trim().ifBlank { "General" }

    private fun sortBookmarks(list: List<Bookmark>): List<Bookmark> =
        if (sortByName) list.sortedBy { it.title.lowercase(Locale.getDefault()) }
        else list.sortedByDescending { it.createdAt }

    private fun bookmarkCard(items: List<Bookmark>): View {
        val card = SettingsUi.card(this)
        items.forEachIndexed { index, bookmark ->
            if (index > 0) card.addView(rowDivider())
            card.addView(bookmarkRow(bookmark))
        }
        return card
    }

    private fun bookmarkRow(bookmark: Bookmark): View {
        val row = baseRow(
            onClick = { openInBrowser(bookmark.url) },
            onLongClick = { showBookmarkMenu(bookmark) }
        )
        row.addView(avatar(bookmark.title, bookmark.url))
        row.addView(texts(bookmark.title.ifBlank { bookmark.url }, bookmark.url))
        if (bookmark.isFavorite) {
            row.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_star)
                setColorFilter(ContextCompat.getColor(this@LibraryActivity, R.color.mexo_pink))
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                    marginStart = dp(8)
                }
            })
        }
        return row
    }

    private fun folderRow(
        icon: Int,
        name: String,
        count: Int,
        pinkIcon: Boolean = false,
        onClick: () -> Unit
    ): View {
        val row = baseRow(onClick = onClick)
        row.addView(iconTile(icon, pinkIcon))
        row.addView(texts(name, null))
        row.addView(TextView(this).apply {
            text = count.toString()
            textSize = 14f
            alpha = 0.55f
        })
        row.addView(TextView(this).apply {
            text = "›"
            textSize = 20f
            alpha = 0.35f
            setPadding(dp(8), 0, 0, 0)
        })
        return row
    }

    private fun showBookmarkMenu(bookmark: Bookmark) {
        val items = arrayOf("Open", "Edit", "Toggle favourite", "Delete")
        AlertDialog.Builder(this)
            .setTitle(bookmark.title.ifBlank { bookmark.url })
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openInBrowser(bookmark.url)
                    1 -> showBookmarkDialog(bookmark)
                    2 -> viewModel.updateBookmark(bookmark.copy(isFavorite = !bookmark.isFavorite))
                    3 -> {
                        viewModel.deleteBookmark(bookmark)
                        toast("Bookmark deleted")
                    }
                }
            }
            .show()
    }

    /** Edit an existing bookmark, or add a new one when [existing] is null. */
    private fun showBookmarkDialog(existing: Bookmark?) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val titleInput = EditText(this).apply {
            hint = "Name"
            setText(existing?.title ?: "")
        }
        val urlInput = EditText(this).apply {
            hint = "URL"
            setText(existing?.url ?: "")
        }
        val folderInput = EditText(this).apply {
            hint = "Folder"
            setText(existing?.folder ?: "General")
        }
        val favBox = CheckBox(this).apply {
            text = "Favourite"
            isChecked = existing?.isFavorite ?: false
        }
        layout.addView(titleInput)
        layout.addView(urlInput)
        layout.addView(folderInput)
        layout.addView(favBox)
        AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Add bookmark" else "Edit bookmark")
            .setView(layout)
            .setPositiveButton(if (existing == null) "Add" else "Save") { _, _ ->
                var url = urlInput.text.toString().trim()
                if (url.isEmpty()) {
                    toast("URL is empty")
                    return@setPositiveButton
                }
                if (!url.contains("://")) url = "https://$url"
                val title = titleInput.text.toString().trim().ifBlank { url }
                val folder = folderInput.text.toString().trim().ifBlank { "General" }
                if (existing == null) {
                    viewModel.addBookmark(title, url, folder, favBox.isChecked)
                    toast("Bookmark added")
                } else {
                    viewModel.updateBookmark(
                        existing.copy(
                            title = title, url = url, folder = folder,
                            isFavorite = favBox.isChecked
                        )
                    )
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---- History

    private fun renderHistory() {
        if (historyEntries.isEmpty()) {
            content.addView(
                emptyCard(
                    if (query.isEmpty()) "No history yet. Pages you visit will appear here."
                    else "No history matches \"$query\"."
                )
            )
            return
        }
        val todayStart = startOfDay(System.currentTimeMillis())
        val yesterdayStart = startOfDay(todayStart - 1)
        val groups = historyEntries
            .sortedByDescending { it.visitedAt }
            .groupBy { startOfDay(it.visitedAt) }
        val dateFmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
        val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
        for ((dayStart, entries) in groups) {
            val label = when (dayStart) {
                todayStart -> "Today"
                yesterdayStart -> "Yesterday"
                else -> dateFmt.format(Date(dayStart))
            }
            content.addView(sectionLabel(label))
            val card = SettingsUi.card(this)
            entries.forEachIndexed { index, entry ->
                if (index > 0) card.addView(rowDivider())
                card.addView(historyRow(entry, timeFmt))
            }
            content.addView(card)
        }
    }

    private fun historyRow(entry: HistoryEntry, timeFmt: SimpleDateFormat): View {
        val row = baseRow(
            onClick = { openInBrowser(entry.url) },
            onLongClick = {
                viewModel.deleteHistory(entry)
                toast("Removed from history")
            }
        )
        row.addView(avatar(entry.title, entry.url))
        row.addView(texts(entry.title.ifBlank { entry.url }, entry.url))
        row.addView(TextView(this).apply {
            text = timeFmt.format(Date(entry.visitedAt))
            textSize = 12f
            alpha = 0.5f
            setPadding(dp(8), 0, 0, 0)
        })
        return row
    }

    private fun startOfDay(millis: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = millis
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    // ---- Downloads

    private data class DlItem(
        val id: Long,
        val title: String,
        val status: Int,
        val bytesDownloaded: Long,
        val bytesTotal: Long,
        val localUri: String?,
        val mimeType: String?,
        val lastModified: Long
    )

    private fun renderDownloads() {
        val shown = downloads.filter { matchesQuery(it.title, "") }
        if (shown.isEmpty()) {
            content.addView(
                emptyCard(
                    if (query.isEmpty()) "No downloads yet."
                    else "No downloads match \"$query\"."
                )
            )
            return
        }
        content.addView(sectionLabel("Downloads"))
        val card = SettingsUi.card(this)
        shown.forEachIndexed { index, item ->
            if (index > 0) card.addView(rowDivider())
            card.addView(downloadRow(item))
        }
        content.addView(card)
    }

    private fun downloadRow(item: DlItem): View {
        val running = item.status == DownloadManager.STATUS_RUNNING ||
            item.status == DownloadManager.STATUS_PENDING ||
            item.status == DownloadManager.STATUS_PAUSED
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            isFocusable = true
            val out = android.util.TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)
            setBackgroundResource(out.resourceId)
            setOnClickListener { openDownload(item) }
            setOnLongClickListener {
                showDownloadMenu(item)
                true
            }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(iconTile(R.drawable.ic_download, pinkIcon = running))
        val statusText = when (item.status) {
            DownloadManager.STATUS_RUNNING -> "Downloading"
            DownloadManager.STATUS_PENDING -> "Waiting"
            DownloadManager.STATUS_PAUSED -> "Paused"
            DownloadManager.STATUS_SUCCESSFUL -> "Completed"
            DownloadManager.STATUS_FAILED -> "Failed"
            else -> "Unknown"
        }
        val sizeText = when {
            running && item.bytesTotal > 0 ->
                "${formatSize(item.bytesDownloaded)} / ${formatSize(item.bytesTotal)}"
            item.bytesTotal > 0 -> formatSize(item.bytesTotal)
            item.bytesDownloaded > 0 -> formatSize(item.bytesDownloaded)
            else -> ""
        }
        val dateText = if (item.lastModified > 0) {
            SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(item.lastModified))
        } else ""
        val subtitle = listOf(sizeText, dateText, statusText)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
        top.addView(texts(item.title, subtitle))
        container.addView(top)
        if (running) {
            container.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                if (item.bytesTotal > 0) {
                    isIndeterminate = false
                    progress = ((item.bytesDownloaded * 100) / item.bytesTotal).toInt()
                } else {
                    isIndeterminate = true
                }
                progressTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(this@LibraryActivity, R.color.mexo_pink)
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = dp(58)
                    topMargin = dp(8)
                }
            })
        }
        return container
    }

    private fun queryDownloads(): List<DlItem> {
        val result = mutableListOf<DlItem>()
        var cursor: android.database.Cursor? = null
        try {
            cursor = dm.query(DownloadManager.Query())
            while (cursor.moveToNext()) {
                fun col(name: String) = cursor.getColumnIndex(name)
                result.add(
                    DlItem(
                        id = cursor.getLong(col(DownloadManager.COLUMN_ID)),
                        title = cursor.getString(col(DownloadManager.COLUMN_TITLE))
                            ?.ifBlank { null } ?: "Download",
                        status = cursor.getInt(col(DownloadManager.COLUMN_STATUS)),
                        bytesDownloaded = cursor.getLong(
                            col(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                        ),
                        bytesTotal = cursor.getLong(col(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                        localUri = cursor.getString(col(DownloadManager.COLUMN_LOCAL_URI)),
                        mimeType = cursor.getString(col(DownloadManager.COLUMN_MEDIA_TYPE)),
                        lastModified = col(DownloadManager.COLUMN_LAST_MODIFIED_TIMESTAMP)
                            .takeIf { it >= 0 }?.let { cursor.getLong(it) } ?: 0L
                    )
                )
            }
        } catch (_: Exception) {
        } finally {
            cursor?.close()
        }
        return result.sortedByDescending { it.id }
    }

    private fun openDownload(item: DlItem) {
        if (item.status != DownloadManager.STATUS_SUCCESSFUL) {
            toast(
                when (item.status) {
                    DownloadManager.STATUS_FAILED -> "This download failed"
                    else -> "Download is not finished yet"
                }
            )
            return
        }
        val uri = dm.getUriForDownloadedFile(item.id)
        if (uri == null) {
            toast("File not found")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType ?: "*/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            toast("No app can open this file")
        }
    }

    private fun showDownloadMenu(item: DlItem) {
        val running = item.status == DownloadManager.STATUS_RUNNING ||
            item.status == DownloadManager.STATUS_PENDING ||
            item.status == DownloadManager.STATUS_PAUSED
        val items = when {
            item.status == DownloadManager.STATUS_SUCCESSFUL ->
                arrayOf("Open", "Share", "Delete")
            running -> arrayOf("Cancel download", "Delete")
            else -> arrayOf("Delete")
        }
        AlertDialog.Builder(this)
            .setTitle(item.title)
            .setItems(items) { _, which ->
                when (items[which]) {
                    "Open" -> openDownload(item)
                    "Share" -> shareDownload(item)
                    "Cancel download" -> {
                        dm.remove(item.id)
                        downloads = queryDownloads()
                        render()
                        toast("Download cancelled")
                    }
                    "Delete" -> {
                        // remove() deletes the downloaded file as well.
                        dm.remove(item.id)
                        downloads = queryDownloads()
                        render()
                        toast("Deleted")
                    }
                }
            }
            .show()
    }

    private fun shareDownload(item: DlItem) {
        val localUri = item.localUri
        if (localUri.isNullOrBlank()) {
            toast("File not found")
            return
        }
        val path = try {
            Uri.parse(localUri).path
        } catch (_: Exception) {
            null
        }
        if (path.isNullOrBlank()) {
            toast("File not found")
            return
        }
        val file = File(path)
        if (!file.exists()) {
            toast("File not found")
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = item.mimeType ?: "*/*"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share file"))
        } catch (_: Exception) {
            toast("Could not share this file")
        }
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
        return String.format(Locale.getDefault(), "%.1f %s", value, units[unit])
    }

    // ---- Playlist

    private data class OfflineEntry(
        val title: String,
        val url: String,
        val path: String,
        val savedAt: Long
    )

    private fun renderPlaylist() {
        val watchLater = allBookmarks
            .filter { folderOf(it) == PlaylistActivity.PLAYLIST_FOLDER }
            .filter { matchesQuery(it.title, it.url) }
            .sortedByDescending { it.createdAt }
        val offline = offlinePages
            .filter { matchesQuery(it.title, it.url) }
            .sortedByDescending { it.savedAt }

        if (watchLater.isEmpty() && offline.isEmpty()) {
            if (query.isNotEmpty()) {
                content.addView(emptyCard("Nothing in Playlist matches \"$query\"."))
            } else {
                content.addView(playlistEmptyState())
            }
            return
        }

        if (watchLater.isNotEmpty()) {
            content.addView(sectionLabel("Watch Later"))
            val card = SettingsUi.card(this)
            watchLater.forEachIndexed { index, bookmark ->
                if (index > 0) card.addView(rowDivider())
                val row = baseRow(
                    onClick = { openInBrowser(bookmark.url) },
                    onLongClick = {
                        AlertDialog.Builder(this)
                            .setTitle(bookmark.title.ifBlank { bookmark.url })
                            .setItems(arrayOf("Open", "Remove from Playlist")) { _, which ->
                                if (which == 0) openInBrowser(bookmark.url)
                                else {
                                    viewModel.deleteBookmark(bookmark)
                                    toast("Removed from Playlist")
                                }
                            }
                            .show()
                    }
                )
                row.addView(avatar(bookmark.title, bookmark.url))
                row.addView(texts(bookmark.title.ifBlank { bookmark.url }, bookmark.url))
                card.addView(row)
            }
            content.addView(card)
        }

        if (offline.isNotEmpty()) {
            content.addView(sectionLabel("Offline pages"))
            val card = SettingsUi.card(this)
            val fmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
            offline.forEachIndexed { index, entry ->
                if (index > 0) card.addView(rowDivider())
                val row = baseRow(
                    onClick = { openOffline(entry) },
                    onLongClick = {
                        AlertDialog.Builder(this)
                            .setTitle(entry.title)
                            .setItems(arrayOf("Open", "Delete offline copy")) { _, which ->
                                if (which == 0) openOffline(entry)
                                else deleteOffline(entry)
                            }
                            .show()
                    }
                )
                row.addView(iconTile(R.drawable.ic_download))
                val subtitle = if (entry.savedAt > 0) {
                    "Saved ${fmt.format(Date(entry.savedAt))}" +
                        if (entry.url.isNotBlank()) " • ${entry.url}" else ""
                } else entry.url
                row.addView(texts(entry.title, subtitle))
                card.addView(row)
            }
            content.addView(card)
        }
    }

    private fun playlistEmptyState(): View {
        val card = SettingsUi.card(this)
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(32), dp(24), dp(32))
        }
        inner.addView(FrameLayout(this).apply {
            setBackgroundResource(R.drawable.bg_tile)
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
            addView(ImageView(this@LibraryActivity).apply {
                setImageResource(R.drawable.ic_playlist)
                alpha = 0.6f
                layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
            })
        })
        inner.addView(TextView(this).apply {
            text = "Nothing saved yet. Open a page, then ⋮ menu → Add to Playlist."
            textSize = 14.5f
            alpha = 0.65f
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })
        card.addView(inner)
        return card
    }

    private fun parseOfflinePages(json: String): List<OfflineEntry> {
        if (json.isBlank()) return emptyList()
        val result = mutableListOf<OfflineEntry>()
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                result.add(
                    OfflineEntry(
                        title = o.optString("title").ifBlank { o.optString("url") },
                        url = o.optString("url"),
                        path = o.optString("path"),
                        savedAt = o.optLong("savedAt")
                    )
                )
            }
        } catch (_: Exception) {
        }
        return result
    }

    private fun deleteOffline(entry: OfflineEntry) {
        lifecycleScope.launch {
            try {
                File(entry.path).delete()
                writeOfflinePages(offlinePages.filter { it.path != entry.path })
            } catch (_: Exception) {
            }
            toast("Offline copy deleted")
        }
    }

    private suspend fun writeOfflinePages(entries: List<OfflineEntry>) {
        val arr = JSONArray()
        entries.forEach {
            arr.put(
                JSONObject().put("title", it.title).put("url", it.url)
                    .put("path", it.path).put("savedAt", it.savedAt)
            )
        }
        settings.set(SettingsStore.Keys.OFFLINE_PAGES_JSON, arr.toString())
    }

    private fun openOffline(entry: OfflineEntry) {
        if (!File(entry.path).exists()) {
            toast("Saved file is missing")
            return
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_FILE, entry.path)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        finish()
    }

    // ------------------------------------------------------------------ overflow

    private fun showOverflow(anchor: View) {
        val popup = PopupMenu(this, anchor)
        when (section) {
            Section.FAVORITES -> {
                popup.menu.add(0, 1, 0, "Add bookmark")
                popup.menu.add(0, 2, 1, if (sortByName) "Sort by date" else "Sort by name")
            }
            Section.HISTORY -> {
                popup.menu.add(0, 1, 0, "Clear history")
                popup.menu.add(0, 2, 1, "Delete last hour")
                popup.menu.add(0, 3, 2, "Delete today")
            }
            Section.DOWNLOADS -> {
                popup.menu.add(0, 1, 0, "Clear completed")
                popup.menu.add(0, 2, 1, "Open system Downloads")
            }
            Section.PLAYLIST -> {
                popup.menu.add(0, 1, 0, "Clear playlist")
                popup.menu.add(0, 2, 1, "Open Extensions")
            }
        }
        popup.setOnMenuItemClickListener { item ->
            when (section) {
                Section.FAVORITES -> when (item.itemId) {
                    1 -> showBookmarkDialog(null)
                    2 -> toggleSort()
                }
                Section.HISTORY -> when (item.itemId) {
                    1 -> AlertDialog.Builder(this)
                        .setTitle("Clear history?")
                        .setMessage("All browsing history will be deleted.")
                        .setPositiveButton("Clear") { _, _ ->
                            viewModel.clearHistory()
                            toast("History cleared")
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                    2 -> {
                        viewModel.clearHistoryFrom(System.currentTimeMillis() - 60 * 60 * 1000L)
                        toast("Deleted last hour")
                    }
                    3 -> {
                        viewModel.clearHistoryFrom(startOfDay(System.currentTimeMillis()))
                        toast("Deleted today")
                    }
                }
                Section.DOWNLOADS -> when (item.itemId) {
                    1 -> {
                        val done = downloads.filter {
                            it.status == DownloadManager.STATUS_SUCCESSFUL
                        }
                        if (done.isEmpty()) {
                            toast("No completed downloads")
                        } else {
                            done.forEach { dm.remove(it.id) }
                            downloads = queryDownloads()
                            render()
                            toast("Cleared ${done.size} completed download(s)")
                        }
                    }
                    2 -> try {
                        startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
                    } catch (_: Exception) {
                        toast("Could not open system Downloads")
                    }
                }
                Section.PLAYLIST -> when (item.itemId) {
                    1 -> clearPlaylist()
                    2 -> startActivity(Intent(this, ExtensionsActivity::class.java))
                }
            }
            true
        }
        popup.show()
    }

    private fun clearPlaylist() {
        val watchLater = allBookmarks.filter { folderOf(it) == PlaylistActivity.PLAYLIST_FOLDER }
        if (watchLater.isEmpty() && offlinePages.isEmpty()) {
            toast("Playlist is already empty")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Clear playlist?")
            .setMessage("Watch Later items and offline copies will be removed.")
            .setPositiveButton("Clear") { _, _ ->
                watchLater.forEach { viewModel.deleteBookmark(it) }
                val offline = offlinePages
                lifecycleScope.launch {
                    offline.forEach {
                        try {
                            File(it.path).delete()
                        } catch (_: Exception) {
                        }
                    }
                    writeOfflinePages(emptyList())
                }
                toast("Playlist cleared")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toggleSort() {
        sortByName = !sortByName
        toast(if (sortByName) "Sorted by name" else "Sorted by date")
        render()
    }

    // ------------------------------------------------------------------ shared bits

    private fun openInBrowser(url: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse(url)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        finish()
    }

    private fun matchesQuery(title: String, url: String): Boolean {
        if (query.isEmpty()) return true
        return title.contains(query, ignoreCase = true) ||
            url.contains(query, ignoreCase = true)
    }

    private fun headerRow(title: String, showSort: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(10), 0, dp(10))
        }
        row.addView(TextView(this).apply {
            text = title
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (showSort) {
            row.addView(TextView(this).apply {
                text = if (sortByName) "A–Z" else "Date"
                textSize = 13f
                alpha = 0.55f
                setPadding(0, 0, dp(2), 0)
            })
            row.addView(ImageButton(this).apply {
                setImageResource(R.drawable.ic_sliders)
                background = null
                alpha = 0.75f
                contentDescription = "Toggle sort order"
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                setOnClickListener { toggleSort() }
            })
        }
        return row
    }

    private fun drillInHeader(title: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(10))
        }
        row.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_back)
            background = null
            contentDescription = "Back to folders"
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener {
                favFolder = null
                render()
            }
        })
        row.addView(TextView(this).apply {
            text = title
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_sliders)
            background = null
            alpha = 0.75f
            contentDescription = "Toggle sort order"
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { toggleSort() }
        })
        return row
    }

    private fun sectionLabel(text: String): View {
        val header = SettingsUi.sectionHeader(this, text.uppercase(Locale.getDefault()))
        (header.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.topMargin = dp(16)
            it.bottomMargin = dp(8)
        }
        return header
    }

    private fun emptyCard(message: String): View {
        val card = SettingsUi.card(this)
        card.addView(SettingsUi.noteText(this, message))
        return card
    }

    private fun baseRow(onClick: () -> Unit, onLongClick: (() -> Unit)? = null): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            isFocusable = true
            val out = android.util.TypedValue()
            theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)
            setBackgroundResource(out.resourceId)
            setOnClickListener { onClick() }
            if (onLongClick != null) {
                setOnLongClickListener {
                    onLongClick()
                    true
                }
            }
        }
    }

    private fun texts(title: String, subtitle: String?): LinearLayout {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        column.addView(TextView(this).apply {
            text = title
            textSize = 15.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (!subtitle.isNullOrBlank()) {
            column.addView(TextView(this).apply {
                text = subtitle
                textSize = 12.5f
                alpha = 0.55f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        return column
    }

    private fun avatar(title: String, url: String): View {
        val source = title.trim().ifBlank { hostOf(url) }
        val letter = source.firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"
        val palette = intArrayOf(
            0xFFE63950.toInt(), 0xFF7C4DFF.toInt(), 0xFF42A5F5.toInt(),
            0xFF00BFA6.toInt(), 0xFFFFA726.toInt(), 0xFF66BB6A.toInt()
        )
        val color = palette[Math.floorMod(hostOf(url).hashCode(), palette.size)]
        return TextView(this).apply {
            text = letter
            textSize = 16f
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
            }
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                marginEnd = dp(14)
            }
        }
    }

    private fun hostOf(url: String): String = try {
        Uri.parse(url).host ?: url
    } catch (_: Exception) {
        url
    }

    private fun iconTile(icon: Int, pinkIcon: Boolean = false): View {
        return FrameLayout(this).apply {
            setBackgroundResource(R.drawable.bg_tile)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                marginEnd = dp(14)
            }
            addView(ImageView(this@LibraryActivity).apply {
                setImageResource(icon)
                if (pinkIcon) {
                    setColorFilter(
                        ContextCompat.getColor(this@LibraryActivity, R.color.mexo_pink)
                    )
                } else {
                    alpha = 0.8f
                }
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })
        }
    }

    private fun rowDivider(): View = View(this).apply {
        setBackgroundColor(0x14808080)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 1
        ).apply {
            marginStart = dp(72)
            marginEnd = dp(14)
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = with(SettingsUi) { this@LibraryActivity.dp(value) }

    companion object {
        const val EXTRA_TAB = "library_tab"
        const val TAB_FAVORITES = "favorites"
        const val TAB_HISTORY = "history"
        const val TAB_DOWNLOADS = "downloads"
        const val TAB_PLAYLIST = "playlist"

        private const val STARRED = "\u0000starred"
        private val GRAY = 0xFF8E8E93.toInt()
    }
}
