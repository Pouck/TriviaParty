package com.example.triviaparty.kb

import android.content.Context

/**
 * "Mode expérimental" switch for the knowledge-base lab. Off by default: while it is off,
 * nothing in the app loads or uses the kb package, so the classic game is unchanged.
 */
object KbFeature {
    const val DEFAULT_ENABLED = false
    private const val PREFS = "kb-lab"
    private const val KEY = "experimental_mode"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, DEFAULT_ENABLED)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, enabled).apply()
    }
}
