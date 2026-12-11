package com.mexo.browser.ui

import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.mexo.browser.R

/** Small builders for the Quetta-style grouped-card settings screens. */
object SettingsUi {

    fun Context.dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    fun topBar(ctx: Context, title: String, onBack: () -> Unit): LinearLayout {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(8), ctx.dp(10), ctx.dp(16), ctx.dp(6))
        }
        val back = ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_back)
            background = null
            layoutParams = LinearLayout.LayoutParams(ctx.dp(42), ctx.dp(42))
            setOnClickListener { onBack() }
        }
        val label = TextView(ctx).apply {
            text = title
            textSize = 22f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        bar.addView(back)
        bar.addView(label)
        return bar
    }

    fun scrollRoot(ctx: Context, content: LinearLayout): android.widget.ScrollView {
        val scroll = android.widget.ScrollView(ctx).apply {
            setBackgroundResource(R.color.app_bg)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        content.setPadding(ctx.dp(16), ctx.dp(8), ctx.dp(16), ctx.dp(28))
        scroll.addView(content)
        return scroll
    }

    fun column(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    fun sectionHeader(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text
        textSize = 13f
        alpha = 0.55f
        letterSpacing = 0.04f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = ctx.dp(22)
        lp.bottomMargin = ctx.dp(8)
        lp.marginStart = ctx.dp(4)
        layoutParams = lp
    }

    fun card(ctx: Context): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundResource(R.drawable.bg_card)
        setPadding(ctx.dp(4), ctx.dp(4), ctx.dp(4), ctx.dp(4))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    fun noteText(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text
        textSize = 13f
        alpha = 0.7f
        setPadding(ctx.dp(10), ctx.dp(8), ctx.dp(10), ctx.dp(8))
    }

    /** Title (+ optional subtitle, optional right-side value) row. */
    fun row(
        ctx: Context,
        title: String,
        subtitle: String? = null,
        value: String? = null,
        icon: Int = 0,
        onClick: (() -> Unit)? = null
    ): View {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(14), ctx.dp(13), ctx.dp(14), ctx.dp(13))
            if (onClick != null) {
                val out = TypedValue()
                ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)
                setBackgroundResource(out.resourceId)
                setOnClickListener { onClick() }
            }
        }
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(ctx).apply {
            text = title
            textSize = 16f
        })
        if (!subtitle.isNullOrBlank()) {
            texts.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 12.5f
                alpha = 0.6f
            })
        }
        if (icon != 0) {
            root.addView(ImageView(ctx).apply {
                setImageResource(icon)
                layoutParams = LinearLayout.LayoutParams(ctx.dp(24), ctx.dp(24)).apply {
                    marginEnd = ctx.dp(14)
                }
            })
        }
        root.addView(texts)
        if (value != null) {
            root.addView(TextView(ctx).apply {
                text = value
                textSize = 13f
                alpha = 0.6f
            })
        }
        if (onClick != null) {
            root.addView(TextView(ctx).apply {
                text = "›"
                textSize = 20f
                alpha = 0.35f
                setPadding(ctx.dp(8), 0, 0, 0)
            })
        }
        return root
    }

    fun switchRow(
        ctx: Context,
        title: String,
        subtitle: String? = null,
        checked: Boolean,
        icon: Int = 0,
        onChange: (Boolean) -> Unit
    ): View {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(14), ctx.dp(11), ctx.dp(10), ctx.dp(11))
        }
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(ctx).apply {
            text = title
            textSize = 16f
        })
        if (!subtitle.isNullOrBlank()) {
            texts.addView(TextView(ctx).apply {
                text = subtitle
                textSize = 12.5f
                alpha = 0.6f
            })
        }
        if (icon != 0) {
            root.addView(ImageView(ctx).apply {
                setImageResource(icon)
                layoutParams = LinearLayout.LayoutParams(ctx.dp(24), ctx.dp(24)).apply {
                    marginEnd = ctx.dp(14)
                }
            })
        }
        root.addView(texts)
        val sw = SwitchCompat(ctx).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        root.addView(sw)
        root.setOnClickListener { sw.isChecked = !sw.isChecked }
        return root
    }

    fun divider(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(0x14808080)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
            marginStart = ctx.dp(14)
            marginEnd = ctx.dp(14)
        }
    }
}
