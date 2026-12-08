/* Copyright (C) 2026 Macrion contributors. Licensed under the GNU GPL v3 or later. */
package io.github.vibhor1102.macrion.feature.externallaunch.autorun

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast

import io.github.vibhor1102.macrion.feature.externallaunch.R

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The scenario that runs by itself when the app is opened from its icon.
 *
 * Automation apps like Samsung's "Modes and Routines" can only open an app, not press one of its shortcuts: with
 * this, opening the app is enough to run a chosen scenario. Only one scenario can be chosen.
 */
object AutoRunOnOpen {

    data class Entry(val scenarioId: Long, val isDumb: Boolean, val name: String)

    /** Seconds left to cancel before the scenario starts, so the list can still be opened by hand. */
    const val COUNTDOWN_SECONDS = 3

    private val state = MutableStateFlow<Entry?>(null)
    private var loaded = false

    /** The chosen scenario, null if none. Follows the changes. */
    fun observe(context: Context): StateFlow<Entry?> {
        load(context)
        return state.asStateFlow()
    }

    fun get(context: Context): Entry? {
        load(context)
        return state.value
    }

    fun isChosen(context: Context, scenarioId: Long, isDumb: Boolean): Boolean =
        get(context)?.let { it.scenarioId == scenarioId && it.isDumb == isDumb } == true

    fun set(context: Context, scenarioId: Long, isDumb: Boolean, name: String) {
        val entry = Entry(scenarioId, isDumb, name)
        prefs(context).edit()
            .putLong(KEY_ID, scenarioId)
            .putBoolean(KEY_DUMB, isDumb)
            .putString(KEY_NAME, name)
            .apply()
        state.value = entry
        Log.i(TAG, "Auto run on open set to scenario $scenarioId (dumb=$isDumb)")
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
        state.value = null
        Log.i(TAG, "Auto run on open turned off")
    }

    fun onScenarioDeleted(context: Context, scenarioId: Long, isDumb: Boolean) {
        if (isChosen(context, scenarioId, isDumb)) clear(context)
    }

    fun onScenarioRenamed(context: Context, scenarioId: Long, isDumb: Boolean, name: String) {
        if (isChosen(context, scenarioId, isDumb)) set(context, scenarioId, isDumb, name)
    }

    /**
     * True if [intent] is a fresh opening of the app from its icon, or from an app that opens it the same way
     * (routines, other automation apps). Not when coming back from the recent apps.
     */
    fun isOpenedFromIcon(intent: Intent?): Boolean {
        intent ?: return false
        if (intent.action != Intent.ACTION_MAIN) return false
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        return intent.categories?.contains(Intent.CATEGORY_LAUNCHER) == true
    }

    /** Dialog from a scenario card: turn the auto run on for this scenario, or off if it is already the chosen one. */
    fun showDialog(context: Context, scenarioId: Long, scenarioName: String, isDumb: Boolean) {
        val current = get(context)
        if (current != null && current.scenarioId == scenarioId && current.isDumb == isDumb) {
            AlertDialog.Builder(context)
                .setTitle(R.string.dialog_title_auto_run_on_open)
                .setMessage(context.getString(R.string.message_auto_run_on_open_is_on, scenarioName))
                .setPositiveButton(R.string.button_auto_run_on_open_off) { _, _ ->
                    clear(context)
                    Toast.makeText(context, R.string.toast_auto_run_on_open_off, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(R.string.button_auto_run_on_open_close, null)
                .show()
            return
        }

        var message = context.getString(R.string.message_auto_run_on_open, scenarioName, COUNTDOWN_SECONDS)
        if (current != null) message += "\n\n" + context.getString(R.string.message_auto_run_on_open_replace, current.name)
        AlertDialog.Builder(context)
            .setTitle(R.string.dialog_title_auto_run_on_open)
            .setMessage(message)
            .setPositiveButton(R.string.button_auto_run_on_open_on) { _, _ ->
                set(context, scenarioId, isDumb, scenarioName)
                Toast.makeText(context, context.getString(R.string.toast_auto_run_on_open_on, scenarioName), Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(R.string.button_auto_run_on_open_cancel, null)
            .show()
    }

    private fun load(context: Context) {
        if (loaded) return
        val prefs = prefs(context)
        state.value =
            if (!prefs.contains(KEY_ID)) null
            else Entry(prefs.getLong(KEY_ID, -1L), prefs.getBoolean(KEY_DUMB, false), prefs.getString(KEY_NAME, "").orEmpty())
        loaded = true
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}

private const val TAG = "AutoRunOnOpen"
private const val PREFS_NAME = "auto_run_on_open"
private const val KEY_ID = "scenarioId"
private const val KEY_DUMB = "isDumb"
private const val KEY_NAME = "name"
