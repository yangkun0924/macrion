/*
 * Copyright (C) 2023 Kevin Buzeau
 * Copyright (C) 2026 Vibhor Goel
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package io.github.vibhor1102.macrion.scenarios

import io.github.vibhor1102.macrion.core.base.capture.ScreenCaptureContract
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.withResumed
import io.github.vibhor1102.macrion.core.base.crash.CrashDiagnostics
import io.github.vibhor1102.macrion.feature.backup.ui.BackupViewModel
import io.github.vibhor1102.macrion.scenarios.creation.ScenarioCreationViewModel
import io.github.vibhor1102.macrion.scenarios.list.copy.ScenarioCopyViewModel
import io.github.vibhor1102.macrion.scenarios.migration.ConditionsMigrationViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job

import io.github.vibhor1102.macrion.R
import io.github.vibhor1102.macrion.scenarios.list.ScenarioListHost
import io.github.vibhor1102.macrion.scenarios.list.ScenarioListViewModel
import io.github.vibhor1102.macrion.scenarios.list.model.ScenarioListUiState
import io.github.vibhor1102.macrion.core.display.recorder.MediaProjectionRequest
import io.github.vibhor1102.macrion.core.domain.model.scenario.Scenario
import io.github.vibhor1102.macrion.core.dumb.domain.model.DumbScenario
import io.github.vibhor1102.macrion.core.ui.errors.createNoMediaProjectionDialog
import io.github.vibhor1102.macrion.feature.revenue.UserConsentState
import io.github.vibhor1102.macrion.scenarios.viewmodel.ScenarioViewModel
import io.github.vibhor1102.macrion.feature.externallaunch.localeplugin.domain.LocalePluginLaunchFailureStore
import io.github.vibhor1102.macrion.feature.externallaunch.localeplugin.notification.LocalePluginNotificationController

import io.github.vibhor1102.macrion.feature.externallaunch.autorun.AutoRunCountdownDialog
import io.github.vibhor1102.macrion.feature.externallaunch.autorun.AutoRunOnOpen
import io.github.vibhor1102.macrion.feature.externallaunch.shortcut.ShortcutLauncherActivity
import io.github.vibhor1102.macrion.core.ui.compose.MacrionTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.util.Log

import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Entry point activity for the application.
 * Shown when the user clicks on the launcher icon for the application, this activity will displays the list of
 * available scenarios, if any.
 */
@AndroidEntryPoint
class ScenarioActivity : ComponentActivity() {

    /** ViewModel providing the click scenarios data to the UI. */
    private val scenarioViewModel: ScenarioViewModel by viewModels()
    private val scenarioListViewModel: ScenarioListViewModel by viewModels()
    private val scenarioCreationViewModel: ScenarioCreationViewModel by viewModels()
    private val scenarioCopyViewModel: ScenarioCopyViewModel by viewModels()
    private val backupViewModel: BackupViewModel by viewModels()
    private val conditionsMigrationViewModel: ConditionsMigrationViewModel by viewModels()
    private lateinit var scenarioListHost: ScenarioListHost
    @Inject lateinit var localePluginLaunchFailureStore: LocalePluginLaunchFailureStore
    @Inject lateinit var localePluginNotifications: LocalePluginNotificationController

    /** The result launcher for the projection permission dialog. */
    private val mediaProjectionRequest: MediaProjectionRequest = MediaProjectionRequest()

    /** Scenario clicked by the user. */
    private var requestedItem: ScenarioListUiState.Item.ScenarioItem? = null
    private var startupHelpChecked = false
    private var startupCheckJob: Job? = null
    private val startupConsentFinished = CompletableDeferred<Unit>()

    /** Scenario about to run by itself because the app was opened from its icon (see [AutoRunOnOpen]). */
    private var pendingAutoRun by mutableStateOf<AutoRunOnOpen.Entry?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition {
            scenarioViewModel.userConsentState.value == UserConsentState.UNKNOWN
        }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        CrashDiagnostics.record(CrashDiagnostics.Event.HOME_OPENED)
        scenarioListHost = ScenarioListHost(
            activity = this,
            scenarioListViewModel = scenarioListViewModel,
            scenarioCreationViewModel = scenarioCreationViewModel,
            scenarioCopyViewModel = scenarioCopyViewModel,
            backupViewModel = backupViewModel,
            conditionsMigrationViewModel = conditionsMigrationViewModel,
            permissionsController = scenarioViewModel.permissionController,
            onLaunchScenario = ::launchScenario,
        )
        setContent {
            scenarioListHost.Content()
            pendingAutoRun?.let { entry ->
                MacrionTheme {
                    AutoRunCountdownDialog(
                        entry = entry,
                        onRun = { runAutoRun(entry) },
                        onCancel = { pendingAutoRun = null },
                        onTurnOff = {
                            pendingAutoRun = null
                            AutoRunOnOpen.clear(this)
                            Toast.makeText(this, io.github.vibhor1102.macrion.feature.externallaunch.R.string.toast_auto_run_on_open_off, Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
        }
        scenarioListHost.start()

        scenarioViewModel.stopScenario()
        scenarioViewModel.requestUserConsentIfNeeded(this) { startupConsentFinished.complete(Unit) }

        mediaProjectionRequest.registerForActivityResult(this)

        // Not on a configuration change or when the activity is recreated: only on a real opening.
        if (savedInstanceState == null) checkAutoRun(intent)
    }

    /** The app is already open in the background and is opened again from its icon (or a routine). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        checkAutoRun(intent)
    }

    private fun checkAutoRun(intent: Intent?) {
        if (!AutoRunOnOpen.isOpenedFromIcon(intent)) return
        val entry = AutoRunOnOpen.get(this) ?: return
        Log.i(TAG, "Opened from the app icon, scenario ${entry.scenarioId} runs in ${AutoRunOnOpen.COUNTDOWN_SECONDS}s")
        pendingAutoRun = entry
    }

    private fun runAutoRun(entry: AutoRunOnOpen.Entry) {
        if (pendingAutoRun != entry) return
        pendingAutoRun = null
        Log.i(TAG, "Auto run on open: starting scenario ${entry.scenarioId}")
        startActivity(ShortcutLauncherActivity.getLaunchIntent(this, entry.scenarioId, entry.isDumb))
        finish()
    }

    override fun onResume() {
        super.onResume()
        scenarioViewModel.refreshPurchaseState()
    }

    override fun onDestroy() {
        scenarioListHost.destroy()
        super.onDestroy()
    }

    override fun onPostResume() {
        super.onPostResume()
        if (startupCheckJob?.isActive == true) return
        startupHelpChecked = false
        startupCheckJob = lifecycleScope.launch {
            startupConsentFinished.await()
            val needsHelp = localePluginLaunchFailureStore.consumePendingDirectLaunchFailure()
            lifecycle.withResumed {
                if (needsHelp) showLocalePluginBackgroundLaunchHelp()
                startupHelpChecked = true
            }
        }
    }

    private fun showLocalePluginBackgroundLaunchHelp() {
        if (scenarioListHost.isShowingBackgroundLaunchHelp()) return
        scenarioListHost.showLocalePluginBackgroundLaunchHelp()
    }

    private fun launchScenario(item: ScenarioListUiState.Item.ScenarioItem) {
        requestedItem = item

        scenarioViewModel.startPermissionFlowIfNeeded(
            activity = this,
            onAllGranted = ::onMandatoryPermissionsGranted,
        )
    }

    private fun onMandatoryPermissionsGranted() {
        scenarioViewModel.startTroubleshootingFlowIfNeeded(
            showTroubleshooting = scenarioListHost::showAccessibilityTroubleshootingDialog,
        ) {
            when (val scenario = requestedItem?.scenario) {
                is DumbScenario -> launchDumbScenario(scenario)
                is Scenario -> scenarioViewModel.needsScreenCapture(scenario) { needsCapture ->
                    // Scenarios without screen events (recorded taps, element taps...) don't need the screen
                    // content: start them without the system "share your screen" dialog.
                    if (!needsCapture) launchSmartScenario(ScreenCaptureContract.RESULT_CODE_NO_SCREEN_CAPTURE, Intent(), scenario)
                    else mediaProjectionRequest.showMediaProjectionWarning(
                        context = this,
                        forceEntireScreen = scenarioViewModel.isEntireScreenCaptureForced(),
                        onSuccess = { resultCode, data -> launchSmartScenario(resultCode, data, scenario) },
                        onFailure = { showProjectionDeniedToast() },
                        onError = { showUnsupportedDeviceDialog() },
                    )
                }
            }
        }
    }

    /**
     * Some devices messes up too much with Android.
     * Display a dialog in those cases and stop the application.
     */
    private fun showUnsupportedDeviceDialog() {
        createNoMediaProjectionDialog { finish() }.show()
    }

    private fun launchDumbScenario(scenario: DumbScenario) {
        handleScenarioStartResult(scenarioViewModel.loadDumbScenario(
            context = this,
            scenario = scenario,
        ))
    }

    private fun launchSmartScenario(resultCode: Int, data: Intent, scenario: Scenario) {
        handleScenarioStartResult(scenarioViewModel.loadSmartScenario(
            context = this,
            resultCode = resultCode,
            data = data,
            scenario = scenario,
        ))
    }

    private fun handleScenarioStartResult(result: Boolean) {
        if (result) {
            localePluginNotifications.cancelLaunchFallback()
            finish()
        }
        else Toast.makeText(this, R.string.toast_denied_foreground_permission, Toast.LENGTH_SHORT).show()
    }

    private fun showProjectionDeniedToast() {
        Toast.makeText(this, R.string.toast_denied_screen_sharing_permission, Toast.LENGTH_SHORT).show()
    }
}

private const val TAG = "ScenarioActivity"
private const val DONT_KILL_MY_APP_URL = "https://dontkillmyapp.com/?app=Macrion"
