package com.mexo.browser.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.mexo.browser.R

/** Small builders for the Quetta-style grouped-card settings screens. */
object SettingsUi {

    fun Context.dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    /** Quetta top bar: back arrow on the left, title centred. */
    fun topBar(ctx: Context, title: String, onBack: () -> Unit): LinearLayout {
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.color.app_bg)
            setPadding(ctx.dp(8), ctx.dp(10), ctx.dp(8), ctx.dp(6))
        }
        val back = ImageButton(ctx).apply {
            setImageResource(R.drawable.ic_back)
            background = null
            layoutParams = LinearLayout.LayoutParams(ctx.dp(42), ctx.dp(42))
            setOnClickListener { onBack() }
        }
        val label = TextView(ctx).apply {
            text = title
            textSize = 19f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val spacer = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ctx.dp(42), ctx.dp(42))
        }
        bar.addView(back)
        bar.addView(label)
        bar.addView(spacer)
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

    /** Small gray uppercase section header, Quetta style. */
    fun sectionHeader(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text.uppercase()
        textSize = 12f
        alpha = 0.5f
        letterSpacing = 0.06f
        setTypeface(typeface, Typeface.BOLD)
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

    private fun textsColumn(ctx: Context, title: String, subtitle: String?): LinearLayout {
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
                alpha = 0.55f
            })
        }
        return texts
    }

    private fun leadingIcon(ctx: Context, icon: Int): ImageView = ImageView(ctx).apply {
        setImageResource(icon)
        layoutParams = LinearLayout.LayoutParams(ctx.dp(24), ctx.dp(24)).apply {
            marginEnd = ctx.dp(14)
        }
    }

    private fun ripple(ctx: Context, root: LinearLayout) {
        val out = TypedValue()
        ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, out, true)
        root.setBackgroundResource(out.resourceId)
    }

    /**
     * Title (+ optional subtitle, right-side value, small chip like "Beta",
     * trailing icon) row. Quetta rows have no chevron.
     */
    fun row(
        ctx: Context,
        title: String,
        subtitle: String? = null,
        value: String? = null,
        icon: Int = 0,
        chip: String? = null,
        trailingIcon: Int = 0,
        onClick: (() -> Unit)? = null
    ): View {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(14), ctx.dp(13), ctx.dp(14), ctx.dp(13))
            if (onClick != null) {
                ripple(ctx, this)
                setOnClickListener { onClick() }
            }
        }
        if (icon != 0) root.addView(leadingIcon(ctx, icon))
        root.addView(textsColumn(ctx, title, subtitle))
        if (chip != null) {
            root.addView(TextView(ctx).apply {
                text = chip
                textSize = 11f
                alpha = 0.65f
                setBackgroundResource(R.drawable.bg_chip)
                setPadding(ctx.dp(8), ctx.dp(2), ctx.dp(8), ctx.dp(2))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = ctx.dp(6) }
            })
        }
        if (value != null) {
            root.addView(TextView(ctx).apply {
                text = value
                textSize = 13f
                alpha = 0.55f
            })
        }
        if (trailingIcon != 0) {
            root.addView(ImageView(ctx).apply {
                setImageResource(trailingIcon)
                alpha = 0.55f
                layoutParams = LinearLayout.LayoutParams(ctx.dp(20), ctx.dp(20)).apply {
                    marginStart = ctx.dp(8)
                }
            })
        }
        return root
    }

    /** Radio row: red filled check circle when selected, hollow circle otherwise. */
    fun radioRow(
        ctx: Context,
        title: String,
        subtitle: String? = null,
        selected: Boolean,
        icon: Int = 0,
        onClick: () -> Unit
    ): View {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(ctx.dp(14), ctx.dp(13), ctx.dp(14), ctx.dp(13))
            ripple(ctx, this)
            setOnClickListener { onClick() }
        }
        if (icon != 0) root.addView(leadingIcon(ctx, icon))
        root.addView(textsColumn(ctx, title, subtitle))
        val pink = ContextCompat.getColor(ctx, R.color.mexo_pink)
        val radio = TextView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ctx.dp(26), ctx.dp(26))
            gravity = Gravity.CENTER
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            if (selected) {
                text = "✓"
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(pink)
                }
            } else {
                text = ""
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(ctx.dp(2), 0x66808080)
                }
            }
        }
        root.addView(radio)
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
        if (icon != 0) root.addView(leadingIcon(ctx, icon))
        root.addView(textsColumn(ctx, title, subtitle))
        val pink = ContextCompat.getColor(ctx, R.color.mexo_pink)
        val sw = SwitchCompat(ctx).apply {
            isChecked = checked
            // Quetta toggles are red-pink when on.
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.WHITE, 0xFFBDBDBD.toInt())
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(pink, 0xFF4A4A4F.toInt())
            )
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
        root.addView(sw)
        root.setOnClickListener { sw.isChecked = !sw.isChecked }
        return root
    }

    /** Label + percentage + slider row (Accessibility page zoom). */
    fun sliderRow(
        ctx: Context,
        title: String,
        valuePercent: Int,
        minPercent: Int,
        maxPercent: Int,
        onChange: (Int) -> Unit
    ): View {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(14), ctx.dp(12), ctx.dp(14), ctx.dp(12))
        }
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(ctx).apply {
            text = title
            textSize = 16f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val valueLabel = TextView(ctx).apply {
            text = "$valuePercent%"
            textSize = 14f
            alpha = 0.7f
        }
        head.addView(valueLabel)
        root.addView(head)
        val seek = SeekBar(ctx).apply {
            max = (maxPercent - minPercent).coerceAtLeast(1)
            progress = (valuePercent - minPercent).coerceIn(0, max)
            progressTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.mexo_pink)
            )
            thumbTintList = ColorStateList.valueOf(
                ContextCompat.getColor(ctx, R.color.mexo_pink)
            )
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, value: Int, fromUser: Boolean) {
                    valueLabel.text = "${value + minPercent}%"
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    onChange(progress + minPercent)
                }
            })
        }
        root.addView(seek)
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
