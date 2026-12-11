package com.mexo.browser.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.mexo.browser.databinding.ActivityHistoryBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Calendar

class HistoryActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHistoryBinding
    private val viewModel: BrowserViewModel by viewModels()
    private lateinit var adapter: HistoryAdapter
    private var observeJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.applyAccent(this)
        super.onCreate(savedInstanceState)
        binding = ActivityHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }

        adapter = HistoryAdapter(emptyList(),
            onClick = { entry ->
                val intent = Intent(this, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    data = Uri.parse(entry.url)
                    flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                startActivity(intent)
                finish()
            },
            onDelete = { entry -> viewModel.deleteHistory(entry) })
        binding.historyList.layoutManager = LinearLayoutManager(this)
        binding.historyList.adapter = adapter

        binding.historySearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                observe(s?.toString()?.trim() ?: "")
            }

            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        binding.btnClearHistory.setOnClickListener { showClearDialog() }
        observe("")
    }

    private fun observe(query: String) {
        observeJob?.cancel()
        observeJob = lifecycleScope.launch {
            val flow = if (query.isEmpty()) viewModel.recentHistory else viewModel.searchHistory(query)
            flow.collectLatest { list ->
                adapter.submit(list)
                binding.emptyText.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun startOfToday(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun showClearDialog() {
        val items = arrayOf(
            "Clear last hour",
            "Clear today",
            "Clear last 7 days",
            "Clear all history"
        )
        AlertDialog.Builder(this)
            .setTitle("Clear history")
            .setItems(items) { _, which ->
                val now = System.currentTimeMillis()
                when (which) {
                    0 -> viewModel.clearHistoryFrom(now - 60 * 60 * 1000)
                    1 -> viewModel.clearHistoryFrom(startOfToday())
                    2 -> viewModel.clearHistoryFrom(now - 7 * 24 * 60 * 60 * 1000L)
                    3 -> viewModel.clearHistory()
                }
                Toast.makeText(this, "History cleared", Toast.LENGTH_SHORT).show()
            }
            .show()
    }
}
