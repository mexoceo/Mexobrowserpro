package com.mexo.browser.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mexo.browser.data.Bookmark
import com.mexo.browser.data.BrowserDatabase
import com.mexo.browser.data.HistoryEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Shared data access for bookmarks and history (MVVM layer over Room). */
class BrowserViewModel(app: Application) : AndroidViewModel(app) {

    private val db = BrowserDatabase.get(app)

    val bookmarks: Flow<List<Bookmark>> = db.bookmarkDao().all()
    val bookmarkFolders: Flow<List<String>> = db.bookmarkDao().folders()
    val recentHistory: Flow<List<HistoryEntry>> = db.historyDao().recent()

    fun bookmarksInFolder(folder: String): Flow<List<Bookmark>> = db.bookmarkDao().byFolder(folder)
    fun searchHistory(q: String): Flow<List<HistoryEntry>> = db.historyDao().search(q)

    fun addHistory(title: String, url: String) {
        if (url.startsWith("mexo://") || url.startsWith("about:") || url.startsWith("data:")) return
        viewModelScope.launch {
            db.historyDao().insert(
                HistoryEntry(title = title.ifBlank { url }, url = url)
            )
        }
    }

    fun deleteHistory(entry: HistoryEntry) {
        viewModelScope.launch { db.historyDao().delete(entry) }
    }

    fun clearHistory() {
        viewModelScope.launch { db.historyDao().clearAll() }
    }

    fun clearHistoryFrom(fromMillis: Long) {
        viewModelScope.launch { db.historyDao().deleteFrom(fromMillis) }
    }

    fun clearHistoryOlderThan(beforeMillis: Long) {
        viewModelScope.launch { db.historyDao().deleteOlderThan(beforeMillis) }
    }

    suspend fun findBookmark(url: String): Bookmark? = db.bookmarkDao().findByUrl(url)

    fun addBookmark(title: String, url: String, folder: String = "General", favorite: Boolean = false) {
        viewModelScope.launch {
            if (db.bookmarkDao().findByUrl(url) == null) {
                db.bookmarkDao().insert(
                    Bookmark(title = title.ifBlank { url }, url = url, folder = folder, isFavorite = favorite)
                )
            }
        }
    }

    fun updateBookmark(bookmark: Bookmark) {
        viewModelScope.launch { db.bookmarkDao().update(bookmark) }
    }

    fun deleteBookmark(bookmark: Bookmark) {
        viewModelScope.launch { db.bookmarkDao().delete(bookmark) }
    }

    suspend fun exportBookmarks(): List<Bookmark> = bookmarks.first()
}
