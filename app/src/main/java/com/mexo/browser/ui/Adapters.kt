package com.mexo.browser.ui

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.mexo.browser.R
import com.mexo.browser.core.BrowserTab
import com.mexo.browser.data.Bookmark
import com.mexo.browser.data.HistoryEntry
import java.text.DateFormat
import java.util.Date

data class SpeedDialItem(val name: String, val url: String, val custom: Boolean = false, val iconRes: Int = 0)

class SpeedDialAdapter(
    private var items: List<SpeedDialItem>,
    private val onClick: (SpeedDialItem) -> Unit,
    private val onLongClick: (SpeedDialItem) -> Unit
) : RecyclerView.Adapter<SpeedDialAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val initial: TextView = v.findViewById(R.id.dialInitial)
        val icon: ImageView = v.findViewById(R.id.dialIcon)
        val name: TextView = v.findViewById(R.id.dialName)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_speed_dial, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        if (item.iconRes != 0) {
            holder.icon.visibility = View.VISIBLE
            holder.icon.setImageResource(item.iconRes)
            holder.initial.visibility = View.GONE
        } else {
            holder.icon.visibility = View.GONE
            holder.initial.visibility = View.VISIBLE
            holder.initial.text = item.name.firstOrNull()?.uppercase() ?: "?"
        }
        holder.name.text = item.name
        holder.itemView.setOnClickListener { onClick(item) }
        holder.itemView.setOnLongClickListener { onLongClick(item); true }
    }

    override fun getItemCount(): Int = items.size

    fun submit(list: List<SpeedDialItem>) {
        items = list
        notifyDataSetChanged()
    }
}

/** Simple title + subtitle rows used for recent history, news and suggestions. */
class LinkRowAdapter(
    private var items: List<Pair<String, String>>,
    private val onLongClick: ((Pair<String, String>) -> Unit)? = null,
    private val onClick: (Pair<String, String>) -> Unit
) : RecyclerView.Adapter<LinkRowAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.rowTitle)
        val subtitle: TextView = v.findViewById(R.id.rowSubtitle)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_link_row, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.title.text = item.first
        holder.subtitle.text = item.second
        holder.itemView.setOnClickListener { onClick(item) }
        if (onLongClick != null) {
            holder.itemView.setOnLongClickListener { onLongClick.invoke(item); true }
        }
    }

    override fun getItemCount(): Int = items.size

    fun submit(list: List<Pair<String, String>>) {
        items = list
        notifyDataSetChanged()
    }
}

class TabCardAdapter(
    private var tabs: List<BrowserTab>,
    private var activeId: Long,
    private val onSelect: (BrowserTab) -> Unit,
    private val onClose: (BrowserTab) -> Unit,
    private val onLongClick: (BrowserTab) -> Unit = {}
) : RecyclerView.Adapter<TabCardAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val thumb: ImageView = v.findViewById(R.id.tabThumb)
        val title: TextView = v.findViewById(R.id.tabTitle)
        val url: TextView = v.findViewById(R.id.tabUrl)
        val close: ImageView = v.findViewById(R.id.tabClose)
        val privateBadge: TextView = v.findViewById(R.id.tabPrivateBadge)
        val pinBadge: TextView = v.findViewById(R.id.tabPinBadge)
        val groupDot: View = v.findViewById(R.id.tabGroupDot)
        val favicon: ImageView = v.findViewById(R.id.tabFavicon)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_tab_card, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val tab = tabs[position]
        holder.title.text = if (tab.showingHome) "Start Page" else tab.title.ifBlank { tab.currentUrl }
        holder.url.text = if (tab.showingHome) "Mexo" else tab.currentUrl
        holder.privateBadge.visibility = if (tab.isPrivate) View.VISIBLE else View.GONE
        holder.pinBadge.visibility = if (tab.pinned) View.VISIBLE else View.GONE
        val groupColor = when (tab.groupTag) {
            1 -> R.color.group_pink
            2 -> R.color.group_blue
            3 -> R.color.group_green
            4 -> R.color.group_orange
            else -> null
        }
        if (groupColor != null) {
            holder.groupDot.visibility = View.VISIBLE
            holder.groupDot.backgroundTintList =
                android.content.res.ColorStateList.valueOf(
                    androidx.core.content.ContextCompat.getColor(holder.itemView.context, groupColor)
                )
        } else {
            holder.groupDot.visibility = View.GONE
        }
        val fav = tab.favicon
        if (fav != null) holder.favicon.setImageBitmap(fav)
        else holder.favicon.setImageResource(R.drawable.ic_globe)
        val bmp: Bitmap? = tab.thumbnail
        if (bmp != null) holder.thumb.setImageBitmap(bmp) else holder.thumb.setImageResource(R.drawable.ic_logo)
        holder.thumb.scaleType = if (bmp != null) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.CENTER_INSIDE
        holder.itemView.setBackgroundResource(
            if (tab.id == activeId) R.drawable.bg_tab_card_active else R.drawable.bg_card
        )
        holder.itemView.setOnClickListener { onSelect(tab) }
        holder.itemView.setOnLongClickListener { onLongClick(tab); true }
        holder.close.setOnClickListener { onClose(tab) }
    }

    override fun getItemCount(): Int = tabs.size

    fun submit(list: List<BrowserTab>, active: Long) {
        tabs = list
        activeId = active
        notifyDataSetChanged()
    }
}

class BookmarkAdapter(
    private var items: List<Bookmark>,
    private val onClick: (Bookmark) -> Unit,
    private val onLongClick: (Bookmark) -> Unit
) : RecyclerView.Adapter<BookmarkAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.rowTitle)
        val subtitle: TextView = v.findViewById(R.id.rowSubtitle)
        val fav: TextView = v.findViewById(R.id.rowBadge)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_link_row, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val b = items[position]
        holder.title.text = b.title
        holder.subtitle.text = "${b.folder} • ${b.url}"
        holder.fav.visibility = if (b.isFavorite) View.VISIBLE else View.GONE
        holder.fav.text = "★"
        holder.itemView.setOnClickListener { onClick(b) }
        holder.itemView.setOnLongClickListener { onLongClick(b); true }
    }

    override fun getItemCount(): Int = items.size

    fun submit(list: List<Bookmark>) {
        items = list
        notifyDataSetChanged()
    }
}

class HistoryAdapter(
    private var items: List<HistoryEntry>,
    private val onClick: (HistoryEntry) -> Unit,
    private val onDelete: (HistoryEntry) -> Unit
) : RecyclerView.Adapter<HistoryAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val title: TextView = v.findViewById(R.id.rowTitle)
        val subtitle: TextView = v.findViewById(R.id.rowSubtitle)
        val delete: ImageView = v.findViewById(R.id.rowDelete)
    }

    private val timeFmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_history_row, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val h = items[position]
        holder.title.text = h.title.ifBlank { h.url }
        holder.subtitle.text = "${h.url}\n${timeFmt.format(Date(h.visitedAt))}"
        holder.itemView.setOnClickListener { onClick(h) }
        holder.delete.setOnClickListener { onDelete(h) }
    }

    override fun getItemCount(): Int = items.size

    fun submit(list: List<HistoryEntry>) {
        items = list
        notifyDataSetChanged()
    }
}
