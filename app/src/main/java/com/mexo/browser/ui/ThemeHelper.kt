package com.mexo.browser.ui

import android.app.Activity
import android.content.Context
import com.mexo.browser.R

/**
 * Applies the user's accent-colour theme overlay. The chosen accent is kept
 * in DataStore (source of truth) and mirrored into SharedPreferences so any
 * activity can read it synchronously in onCreate, before setContentView.
 */
object ThemeHelper {

    private const val SP_NAME = "mexo_ui"
    private const val KEY_ACCENT = "accent"

    fun mirrorAccent(context: Context, accent: String) {
        context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_ACCENT, accent).apply()
    }

    fun currentAccent(context: Context): String =
        context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ACCENT, "pink") ?: "pink"

    /** Call in onCreate before setContentView / binding inflation. */
    fun applyAccent(activity: Activity) {
        activity.setTheme(
            when (currentAccent(activity)) {
                "purple" -> R.style.ThemeOverlay_Mexo_Purple
                "blue" -> R.style.ThemeOverlay_Mexo_Blue
                "green" -> R.style.ThemeOverlay_Mexo_Green
                "orange" -> R.style.ThemeOverlay_Mexo_Orange
                else -> R.style.ThemeOverlay_Mexo_Pink
            }
        )
    }
}
