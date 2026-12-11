package com.mexo.browser.ui

import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast

/** "Set Mexo as default browser" via the Android role system (API 29+). */
object DefaultBrowser {

    fun isDefault(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(RoleManager::class.java)
            return rm?.isRoleHeld(RoleManager.ROLE_BROWSER) == true
        }
        return false
    }

    fun request(activity: Activity) {
        if (isDefault(activity)) {
            Toast.makeText(activity, "Mexo Browser is already your default browser", Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = activity.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
                try {
                    activity.startActivityForResult(
                        rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER), REQUEST_ROLE
                    )
                    return
                } catch (_: Exception) {
                }
            }
        }
        // Fallback: open the system default-apps screen.
        try {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(activity, "Open Android Settings → Apps → Default apps to set Mexo as default", Toast.LENGTH_LONG).show()
        }
    }

    const val REQUEST_ROLE = 7701
}
