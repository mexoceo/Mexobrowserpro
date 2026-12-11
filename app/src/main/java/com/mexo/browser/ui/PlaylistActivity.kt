package com.mexo.browser.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.mexo.browser.data.Bookmark
import com.mexo.browser.data.SettingsStore
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Playlist: pages saved for later (bookmarks in the "Playlist" folder) plus
 * pages saved offline as WebArchive (.mht) files by the Offline Pages module.
 */
class PlaylistActivity : AppCompatActivity() {

    private lateinit var settings: SettingsStore
    private val viewModel: BrowserViewModel by viewModels()
    private lateinit var root: LinearLayout
    private var playlistBookmarks: List<Bookmark> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        settings = SettingsStore(this)
        root = SettingsUi.column(this)
        val outer = SettingsUi.column(this)
        outer.addView(SettingsUi.topBar(this, "Playlist") { finish() })
        outer.addView(SettingsUi.scrollRoot(this, root))
        setContentView(outer)

        lifecycleScope.launch {
            viewModel.bookmarksInFolder(PLAYLIST_FOLDER).collectLatest { list ->
                playlistBookmarks = list
                rebuild()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        rebuild()
    }

    private fun rebuild() {
        root.removeAllViews()

        root.addView(SettingsUi.sectionHeader(this, "Saved for later"))
        if (playlistBookmarks.isEmpty()) {
            root.addView(SettingsUi.noteText(this, "Nothing saved yet. Open a page, then ⋮ menu → Add to Playlist."))
        } else {
            val list = RecyclerView(this).apply {
                layoutManager = LinearLayoutManager(this@PlaylistActivity)
                isNestedScrollingEnabled = false
            }
            val adapter = LinkRowAdapter(
                playlistBookmarks.map { it.title to it.url },
                onClick = { pair ->
                    playlistBookmarks.firstOrNull { it.url == pair.second }?.let { openInBrowser(it.url) }
                },
                onLongClick = { pair ->
                    playlistBookmarks.firstOrNull { it.url == pair.second }?.let { bookmark ->
                        AlertDialog.Builder(this)
                            .setTitle(bookmark.title)
                            .setItems(arrayOf("Open", "Remove from Playlist")) { _, which ->
                                if (which == 0) openInBrowser(bookmark.url)
                                else viewModel.deleteBookmark(bookmark)
                            }
                            .show()
                    }
                })
            list.adapter = adapter
            root.addView(list)
        }

        root.addView(SettingsUi.sectionHeader(this, "Offline pages"))
        val offline = readOfflinePages()
        if (offline.isEmpty()) {
            root.addView(
                SettingsUi.noteText(
                    this,
                    "No offline pages. With the Offline Pages module on (Extensions), use ⋮ menu → " +
                        "Save page offline. Note: some sites save incompletely as .mht archives."
                )
            )
        } else {
            val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            val list = RecyclerView(this).apply {
                layoutManager = LinearLayoutManager(this@PlaylistActivity)
                isNestedScrollingEnabled = false
            }
            val adapter = LinkRowAdapter(
                offline.map { it.title to ("Saved " + fmt.format(Date(it.savedAt))) },
                onClick = { pair ->
                    offline.firstOrNull { it.title == pair.first }?.let { entry ->
                        if (File(entry.path).exists()) openOffline(entry.path)
                        else Toast.makeText(this, "Saved file is missing", Toast.LENGTH_SHORT).show()
                    }
                },
                onLongClick = { pair ->
                    offline.firstOrNull { it.title == pair.first }?.let { entry ->
                        AlertDialog.Builder(this)
                            .setTitle(entry.title)
                            .setItems(arrayOf("Open", "Delete offline copy")) { _, which ->
                                if (which == 0) openOffline(entry.path)
                                else deleteOffline(entry)
                            }
                            .show()
                    }
                })
            list.adapter = adapter
            root.addView(list)
        }
    }

    private data class OfflineEntry(val title: String, val url: String, val path: String, val savedAt: Long)

    private fun readOfflinePages(): List<OfflineEntry> {
        val result = mutableListOf<OfflineEntry>()
        try {
            val json = kotlinx.coroutines.runBlocking {
                SettingsStore.str(settings.prefs.first(), SettingsStore.Keys.OFFLINE_PAGES_JSON, "")
            }
            if (json.isNotBlank()) {
                val arr = JSONArray(json)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    result.add(
                        OfflineEntry(
                            o.optString("title").ifBlank { o.optString("url") },
                            o.optString("url"),
                            o.optString("path"),
                            o.optLong("savedAt")
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    private fun deleteOffline(entry: OfflineEntry) {
        lifecycleScope.launch {
            try {
                File(entry.path).delete()
                val current = readOfflinePages().filter { it.path != entry.path }
                val arr = JSONArray()
                current.forEach {
                    arr.put(
                        JSONObject().put("title", it.title).put("url", it.url)
                            .put("path", it.path).put("savedAt", it.savedAt)
                    )
                }
                settings.set(SettingsStore.Keys.OFFLINE_PAGES_JSON, arr.toString())
            } catch (_: Exception) {
            }
            rebuild()
        }
    }

    private fun openInBrowser(url: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse(url)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        finish()
    }

    private fun openOffline(path: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_FILE, path)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        finish()
    }

    companion object {
        const val PLAYLIST_FOLDER = "Playlist"
    }
}
