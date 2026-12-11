package com.mexo.browser.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.mexo.browser.data.Bookmark
import com.mexo.browser.databinding.ActivityBookmarksBinding
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class BookmarksActivity : AppCompatActivity() {

    private lateinit var binding: ActivityBookmarksBinding
    private val viewModel: BrowserViewModel by viewModels()
    private lateinit var adapter: BookmarkAdapter
    private var currentFolder: String? = null // null = all
    private var favoritesOnly = false

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri != null) exportTo(uri)
        }

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importFrom(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        binding = ActivityBookmarksBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }
        favoritesOnly = intent.getBooleanExtra(EXTRA_FAVORITES, false)
        if (favoritesOnly) binding.toolbar.title = "Favorites"

        adapter = BookmarkAdapter(emptyList(),
            onClick = { openBookmark(it) },
            onLongClick = { showBookmarkMenu(it) })
        binding.bookmarksList.layoutManager = LinearLayoutManager(this)
        binding.bookmarksList.adapter = adapter

        binding.btnExport.setOnClickListener { exportLauncher.launch("mexo-bookmarks.json") }
        binding.btnImport.setOnClickListener { importLauncher.launch(arrayOf("application/json", "*/*")) }
        binding.chipAll.setOnClickListener { setFolder(null) }

        observeBookmarks()
        observeFolders()
    }

    private fun setFolder(folder: String?) {
        currentFolder = folder
        observeBookmarks()
    }

    private var observeJob: kotlinx.coroutines.Job? = null

    private fun observeBookmarks() {
        observeJob?.cancel()
        observeJob = lifecycleScope.launch {
            val flow = if (currentFolder == null) viewModel.bookmarks
            else viewModel.bookmarksInFolder(currentFolder!!)
            flow.collectLatest { list ->
                val shown = if (favoritesOnly) list.filter { it.isFavorite } else list
                adapter.submit(shown)
                binding.emptyText.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun observeFolders() {
        lifecycleScope.launch {
            viewModel.bookmarkFolders.collectLatest { folders ->
                binding.folderChips.removeAllViews()
                binding.folderChips.addView(binding.chipAll)
                for (folder in folders) {
                    if (folder.isBlank()) continue
                    val chip = com.google.android.material.chip.Chip(this@BookmarksActivity).apply {
                        text = folder
                        isClickable = true
                        setOnClickListener { setFolder(folder) }
                    }
                    binding.folderChips.addView(chip)
                }
            }
        }
    }

    private fun openBookmark(bookmark: Bookmark) {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse(bookmark.url)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        finish()
    }

    private fun showBookmarkMenu(bookmark: Bookmark) {
        val items = arrayOf("Open", "Edit", "Toggle favourite", "Delete")
        AlertDialog.Builder(this)
            .setTitle(bookmark.title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openBookmark(bookmark)
                    1 -> showEditDialog(bookmark)
                    2 -> viewModel.updateBookmark(bookmark.copy(isFavorite = !bookmark.isFavorite))
                    3 -> viewModel.deleteBookmark(bookmark)
                }
            }
            .show()
    }

    private fun showEditDialog(bookmark: Bookmark) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val titleInput = EditText(this).apply { setText(bookmark.title); hint = "Name" }
        val urlInput = EditText(this).apply { setText(bookmark.url); hint = "URL" }
        val folderInput = EditText(this).apply { setText(bookmark.folder); hint = "Folder" }
        val favBox = CheckBox(this).apply {
            text = "Favourite"
            isChecked = bookmark.isFavorite
        }
        layout.addView(titleInput)
        layout.addView(urlInput)
        layout.addView(folderInput)
        layout.addView(favBox)
        AlertDialog.Builder(this)
            .setTitle("Edit bookmark")
            .setView(layout)
            .setPositiveButton("Save") { _, _ ->
                val url = urlInput.text.toString().trim()
                if (url.isNotEmpty()) {
                    viewModel.updateBookmark(
                        bookmark.copy(
                            title = titleInput.text.toString().trim().ifBlank { url },
                            url = url,
                            folder = folderInput.text.toString().trim().ifBlank { "General" },
                            isFavorite = favBox.isChecked
                        )
                    )
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    companion object {
        const val EXTRA_FAVORITES = "favorites_only"
    }

    private fun exportTo(uri: Uri) {
        lifecycleScope.launch {
            try {
                val bookmarks = viewModel.exportBookmarks()
                val arr = JSONArray()
                for (b in bookmarks) {
                    arr.put(
                        JSONObject()
                            .put("title", b.title)
                            .put("url", b.url)
                            .put("folder", b.folder)
                            .put("favorite", b.isFavorite)
                    )
                }
                contentResolver.openOutputStream(uri)?.bufferedWriter()?.use {
                    it.write(arr.toString(2))
                }
                Toast.makeText(this@BookmarksActivity, "Exported ${bookmarks.size} bookmarks", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@BookmarksActivity, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun importFrom(uri: Uri) {
        lifecycleScope.launch {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                    ?: throw IllegalStateException("Could not read file")
                val arr = JSONArray(text)
                var count = 0
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val url = o.optString("url")
                    if (url.startsWith("http")) {
                        viewModel.addBookmark(
                            o.optString("title").ifBlank { url },
                            url,
                            o.optString("folder").ifBlank { "General" },
                            o.optBoolean("favorite", false)
                        )
                        count++
                    }
                }
                Toast.makeText(this@BookmarksActivity, "Imported $count bookmarks", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this@BookmarksActivity, "Import failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
}
