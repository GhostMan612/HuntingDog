// As Above, So Below. As Within, So Without.
// The Future Dictates the Past and the Past is Always Present.
//
// Track recording as a foreground service the UI observes, never assumes.
//
// Adapted from Organic Maps' TrackRecordingService
// (android/app/src/main/java/app/organicmaps/location/TrackRecordingService.java,
// head 389c466, Apache License 2.0, Copyright Organic Maps contributors).
// SPDX-License-Identifier: Apache-2.0
// (http://www.apache.org/licenses/LICENSE-2.0)
//
// What was adapted: the service shape — a foreground service on a
// low-importance notification channel, a stop action in the notification,
// startable while the activity is backgrounded, owning the single location
// listener and exposing isRecording + statistics streams the UI observes
// instead of assuming its state (recording can start from a widget and stop
// from the notification while the activity is covered). The notification
// builder, the permission-revoked bail-out in onStartCommand, the
// stop-action path, the location-warning notification, and the commented-out
// onTaskRemoved (see organicmaps/organicmaps#11840) all follow the original.
//
// What was reimplemented, not copied: the recorder itself. Organic Maps
// records through C++ (sdk/location/TrackRecorder native* calls); HuntingDog
// has no such core, so the recorder is TrackRecordingStateMachine — pure
// Kotlin over HuntingDog's own location pipeline (the FieldSensorRepository
// acceptFix gate, BreadcrumbTrack as the finished-track model). LiveData
// becomes StateFlow (the app's existing idiom; no LiveData dependency).
// The "core is not initialized" guard has no HuntingDog counterpart and is
// omitted; the "recorder off in settings" guard is omitted too — starting
// this service IS the toggle. On destroy, a partial track is surfaced on
// lastCompletedTrack instead of discarded, so the UI can offer to keep it.
//
// Locus 9A extension (REA pass 2, ideas-only): Locus Map is proprietary, so
// the additions below are a fresh reimplementation from the behavioral spec
// in rea-pass-2-2026-12-07.md pattern 9A — no decompiled code, no Locus
// strings, no Locus package names. What Locus adds over the Organic Maps
// shape: (a) partial save — snapshot the track so far without stopping the
// recording, with a save-in-progress guard that cancels a second concurrent
// request; (b) a public intent API so outside apps (Tasker, automation) can
// start / pause / resume / stop / partially save a recording. HuntingDog's
// action strings live under com.huntingdog.api (Locus uses
// locus.api.android.ACTION_TRACK_RECORD_*); RESUME is a HuntingDog addition —
// Locus's published set has no resume action, and pause without resume is
// unusable from outside. See docs/rea/track-partial-save-public-api.md.
// HD-27: that public API is consent-gated — automation is off until the user
// opts in under All settings (RecordingAutomationConsentStore), and every
// public action is refused with a toast while it is off. In-app controls use
// internal actions carrying a per-process token, so they never depend on
// automation consent and cannot be spoofed by guessing an action string.
// REA pass 2, pattern 8G (onX Hunt 26.44.0, ideas-only fresh reimplementation
// — proprietary, no source copied): the accuracy filter with accepted/skipped
// counters, post-hoc smoothing at save time, the Discarded state (discard
// action + recorder.discard()), and the typed start result
// (startRecordingTyped) follow onX's TrackService behavior as a spec.
// Watch-driven control (start/pause/resume/stop from Wear OS) is follow-up,
// not built here.

package com.huntingdog.core.sensors

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.huntingdog.MainActivity
import com.huntingdog.R
import com.huntingdog.data.map.SpatialExchangeCodec
import com.huntingdog.data.vault.BreadcrumbTrack
import com.huntingdog.data.vault.RecordingSessionStore
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * HD-04: the one decision behind the dropped-fix counter. A fix accepted in
 * memory is counted as dropped when there is no store to write it to, when
 * the durable append was rejected, or when it threw. Pure, so the truth table
 * is JVM-tested without an Android service.
 */
internal object DroppedFixCounter {
    fun shouldCount(hasStore: Boolean, appendAccepted: Boolean, threw: Boolean): Boolean =
        !hasStore || threw || !appendAccepted
}

class TrackRecordingService : Service(), LocationListener {
    private val locations by lazy { getSystemService(Context.LOCATION_SERVICE) as LocationManager }
    private val recorder = TrackRecordingStateMachine()
    private val sessionStartedNanos = SystemClock.elapsedRealtimeNanos()
    private var cachedNotificationBuilder: NotificationCompat.Builder? = null
    private var contentPendingIntent: PendingIntent? = null
    private var exitPendingIntent: PendingIntent? = null
    private var warningNotification = false

    /**
     * Locus 9A save guard: a partial save is a snapshot + publish, normally
     * instant, but a second request arriving while one is in flight is
     * canceled with feedback instead of queuing behind it ("track save is
     * currently in progress, another request canceled").
     */
    private val partialSaveInProgress = AtomicBoolean(false)
    private var partialSaveCount = 0

    /**
     * Field audit HD-04: durable session writes, serialized on one background
     * thread so fixes keep their order and SQLCipher never runs on the main
     * looper. The store is installed by the app while the vault is open
     * (RecordingStoreProvider); with the vault locked there is nothing to
     * persist and the service says so instead of claiming a save.
     */
    private val persistExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "track-recording-persist")
    }
    private val persistScope = CoroutineScope(SupervisorJob() + persistExecutor.asCoroutineDispatcher())
    private val mainHandler = Handler(Looper.getMainLooper())
    private var sessionCoordinator: RecorderSessionCoordinator? = null
    private var coordinatorStore: RecordingSessionStore? = null

    private fun coordinator(): RecorderSessionCoordinator? {
        val store = RecordingStoreProvider.current() ?: return null
        // The vault can lock and unlock while recording. A coordinator bound to
        // the closed database must never be reused after the store is replaced.
        if (coordinatorStore !== store) {
            coordinatorStore = store
            sessionCoordinator = RecorderSessionCoordinator(store)
        }
        return sessionCoordinator
    }

    /**
     * Serializes one durable-session action on the persist thread, re-attaching
     * to the (possibly resumed) session first. startOrResume is idempotent, so
     * this also recovers the session after a vault lock/unlock cycle without
     * losing later fixes.
     */
    private fun persist(
        countDropOnFailure: Boolean = false,
        action: suspend (RecorderSessionCoordinator) -> Boolean
    ) {
        val previous = sessionCoordinator
        val durable = coordinator()
        if (durable == null) {
            if (countDropOnFailure &&
                DroppedFixCounter.shouldCount(hasStore = false, appendAccepted = false, threw = false)
            ) {
                recordDroppedFix()
            }
            return
        }
        val reattached = durable !== previous
        persistScope.launch {
            try {
                durable.startOrResume(TrackRecordingStateMachine.DEFAULT_TRACK_NAME)
                // Mirror the live phase: a resumed PAUSED session must accept
                // fixes, and a paused recorder must not keep writing.
                if (recorder.isPaused) durable.pause() else durable.resume()
                // Re-attach after a vault lock or process gap: split the
                // segment so the recovered track never draws a straight line
                // across the gap.
                if (reattached && durable.fixCount() > 0) {
                    durable.pause()
                    durable.resume()
                }
                val appendAccepted = action(durable)
                if (countDropOnFailure &&
                    DroppedFixCounter.shouldCount(hasStore = true, appendAccepted = appendAccepted, threw = false)
                ) {
                    recordDroppedFix()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The vault can close under the service; the next action
                // rebinds to a fresh store. A fix lost this way is counted.
                if (countDropOnFailure &&
                    DroppedFixCounter.shouldCount(hasStore = true, appendAccepted = false, threw = true)
                ) {
                    recordDroppedFix()
                }
            }
        }
    }

    /** A fix was accepted in memory but could not be written durably. */
    private fun recordDroppedFix() {
        droppedFixesMutable.update { it + 1 }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel(this)
    }

    override fun onDestroy() {
        persistScope.cancel()
        persistExecutor.shutdown()
        cachedNotificationBuilder = null
        runCatching { locations.removeUpdates(this) }
        // onStartCommand() bails out with stopSelf() when the location
        // permission is gone: Android re-delivers a start command that was in
        // flight when the process crashed, even for START_NOT_STICKY.
        // Surface a partial track instead of dropping it, so the UI can offer
        // to keep it; a stop-action save already consumed the session, so a
        // second stop() here returns null and publishes nothing twice.
        lastCompletedTrackMutable.value = recorder.stop(System.currentTimeMillis())
            ?.let { SpatialExchangeCodec.replaceUnsmoothedPoints(it) }
            ?: lastCompletedTrackMutable.value
        statisticsMutable.value = null
        isPausedMutable.value = false
        automationStartedMutable.value = false
        // Publish only here: after this point the recording is off, so false
        // always means the service state.
        isRecordingMutable.value = false
    }

    // Uncommenting this code leads to stopping track recording after closing
    // the app, and more importantly, not resuming it when the app is reopened.
    // See https://github.com/organicmaps/organicmaps/issues/11840
    // override fun onTaskRemoved(rootIntent: Intent?) {
    //     stopSelf()
    //     super.onTaskRemoved(rootIntent)
    // }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // HD-27: consent gate first, before any action runs. Public
        // automation actions need the user's opt-in; internal actions need
        // this process's token; a null or unknown action is refused instead
        // of treated as a start. A refusal never disturbs a live session —
        // it only stops the service when nothing is recording.
        val decision = RecordingAutomationGate.decide(
            action = intent?.action,
            consentGranted = RecordingAutomationConsentStore.load(noBackupFilesDir),
            internalTokenMatches = intent?.getStringExtra(EXTRA_INTERNAL_TOKEN) == internalToken
        )
        if (decision != RecordingAutomationGate.Decision.ALLOW) {
            if (decision == RecordingAutomationGate.Decision.REFUSE_NOT_CONSENTED) {
                Toast.makeText(
                    this, R.string.track_recording_automation_off, Toast.LENGTH_LONG
                ).show()
            }
            if (!recorder.isRecording && !recorder.isPaused) stopSelf()
            return START_NOT_STICKY
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            // The user could have revoked the location permission while the
            // process was dead, before Android re-delivered the start command
            // that was in flight when it crashed.
            stopSelf()
            return START_NOT_STICKY // The service will be stopped by stopSelf().
        }

        // Public API actions (Locus 9A, consent-gated above) plus their
        // internal token-carrying counterparts for in-app controls and the
        // notification stop action. Null/unknown actions never reach here.
        when (intent?.action) {
            STOP_TRACK_RECORDING, ACTION_TRACK_RECORD_STOP -> {
                stopAndPersist()
                return START_NOT_STICKY
            }
            ACTION_TRACK_RECORD_PAUSE, INTERNAL_TRACK_RECORD_PAUSE -> {
                if (recorder.pause(SystemClock.elapsedRealtimeNanos())) {
                    isPausedMutable.value = true
                    refreshNotification()
                    persist { it.pause() }
                } else if (!recorder.isRecording && !recorder.isPaused) {
                    // No session at all: this start was a no-op, don't linger.
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_TRACK_RECORD_RESUME, INTERNAL_TRACK_RECORD_RESUME -> {
                if (recorder.resume(SystemClock.elapsedRealtimeNanos())) {
                    isPausedMutable.value = false
                    refreshNotification()
                    persist { it.resume() }
                } else if (!recorder.isRecording && !recorder.isPaused) {
                    // No session at all: this start was a no-op, don't linger.
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_TRACK_RECORD_PARTIAL_SAVE, INTERNAL_TRACK_RECORD_PARTIAL_SAVE -> {
                partialSave()
                return START_NOT_STICKY
            }
            ACTION_TRACK_RECORD_START, INTERNAL_TRACK_RECORD_START -> Unit // Start below.
            else -> Unit // Discard is handled below; the gate refused the rest.
        }

        if (intent?.action == DISCARD_TRACK_RECORDING) {
            // REA pass 2, pattern 8G (onX `TrackState.Discarded`): drop the
            // session without saving and without publishing a track. Handled
            // before the foreground start, so a discard never starts a
            // recording to throw away; when nothing is recording this is a
            // no-op that just stops the service.
            recorder.discard()
            statisticsMutable.value = null
            isPausedMutable.value = false
            automationStartedMutable.value = false
            isRecordingMutable.value = false
            val discarded = coordinator()
            if (discarded == null) {
                stopSelf()
            } else {
                persistScope.launch {
                    runCatching { discarded.discard() }
                    mainHandler.post { stopSelf() }
                }
            }
            return START_NOT_STICKY
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this, TRACK_REC_NOTIFICATION_ID, notificationBuilder(this).build(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } else {
                ServiceCompat.startForeground(this, TRACK_REC_NOTIFICATION_ID, notificationBuilder(this).build(), 0)
            }
        } catch (_: IllegalStateException) {
            // Android 14+ checks location access here.
            stopSelf() // onDestroy() stops the recording.
            return START_NOT_STICKY
        } catch (_: SecurityException) {
            stopSelf() // onDestroy() stops the recording.
            return START_NOT_STICKY
        }

        // Subscribe to location updates. This call is idempotent, and the
        // service — not the activity — owns the listener, so the recording
        // survives the activity being backgrounded.
        val started = recorder.start(System.currentTimeMillis(), SystemClock.elapsedRealtimeNanos())
        // HD-27: remember who created this session so opting out of
        // automation can stop an automation-started recording without
        // touching one the user started in the app.
        if (started) {
            automationStartedMutable.value =
                intent?.action == ACTION_TRACK_RECORD_START
        }
        isRecordingMutable.value = true
        isPausedMutable.value = recorder.isPaused
        // Only a real new session resets the count: a re-delivered start while
        // recording must not zero earlier drops.
        if (started) droppedFixesMutable.value = 0
        persist { true }
        try {
            locations.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper()
            )
        } catch (_: SecurityException) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    /** Finishes the session and publishes the smoothed track, or null when nothing was recorded. */
    private fun saveAndStop(): BreadcrumbTrack? {
        val track = recorder.stop(System.currentTimeMillis())
            ?.let { SpatialExchangeCodec.replaceUnsmoothedPoints(it) }
        if (track != null) lastCompletedTrackMutable.value = track
        statisticsMutable.value = null
        isPausedMutable.value = false
        automationStartedMutable.value = false
        return track
    }

    /**
     * Stops the session and finalizes the durable copy exactly once. The
     * "saved" toast is shown only after the store transaction succeeded; a
     * locked vault (no store installed) is reported as not saved instead of
     * pretending the in-memory track is safe. A repeated stop returns the
     * same finished track and never duplicates rows.
     */
    private fun stopAndPersist() {
        val inMemory = saveAndStop()
        val durable = coordinator()
        val sink = RecordingStoreProvider.currentTrackSink()
        if (durable == null || sink == null) {
            Toast.makeText(
                this,
                if (inMemory == null) R.string.track_recording_nothing_to_save
                else R.string.track_recording_not_saved_locked,
                Toast.LENGTH_LONG
            ).show()
            stopSelf()
            return
        }
        persistScope.launch {
            val finished = try {
                Result.success(durable.finishAndCommit { track -> sink.commit(track) })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            finished.getOrNull()?.let { lastCompletedTrackMutable.value = it }
            // "Saved" only when the durable track exists - a successful call
            // that returned null saved nothing, whatever the in-memory copy has.
            val message = when {
                finished.isFailure -> R.string.track_recording_save_failed
                finished.getOrNull() != null -> R.string.track_recording_saved
                inMemory != null -> R.string.track_recording_not_saved_locked
                else -> R.string.track_recording_nothing_to_save
            }
            mainHandler.post {
                Toast.makeText(this@TrackRecordingService, message, Toast.LENGTH_SHORT).show()
                stopSelf()
            }
        }
    }

    /**
     * Partial save (Locus 9A): snapshots the track recorded so far and
     * publishes it on [lastPartialSave] without stopping the recording, so
     * the UI can persist it to the vault or export it (GeoJSON / GPX) while
     * the session continues. Each snapshot gets its own id and a part
     * number in its name ("Breadcrumb track (partial N)"); fixes accepted
     * afterwards never appear in an earlier snapshot. A request that arrives
     * while another save is in flight is canceled with feedback, and a
     * request with nothing to save yet reports that instead of publishing.
     */
    private fun partialSave() {
        if (!partialSaveInProgress.compareAndSet(false, true)) {
            Toast.makeText(this, R.string.track_recording_save_in_progress, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val track = recorder.snapshot(
                System.currentTimeMillis(),
                getString(R.string.track_recording_partial_name, partialSaveCount + 1)
            )
            if (track == null) {
                Toast.makeText(this, R.string.track_recording_nothing_to_save, Toast.LENGTH_SHORT).show()
                if (!recorder.isRecording && !recorder.isPaused) stopSelf() // No session: don't linger.
                return
            }
            partialSaveCount += 1
            partialSaveCountMutable.value = partialSaveCount
            lastPartialSaveMutable.value = track
            Toast.makeText(this, R.string.track_recording_partial_saved, Toast.LENGTH_SHORT).show()
        } finally {
            partialSaveInProgress.set(false)
        }
    }

    /** Re-posts the foreground notification after a pause/resume state change. */
    private fun refreshNotification() {
        cachedNotificationBuilder = null
        if (!canPostNotifications()) return
        NotificationManagerCompat.from(this)
            .notify(TRACK_REC_NOTIFICATION_ID, notificationBuilder(this).build())
    }

    override fun onLocationChanged(location: Location) {
        @Suppress("DEPRECATION")
        val mock = if (Build.VERSION.SDK_INT >= 31) location.isMock else location.isFromMockProvider
        if (!mock && location.elapsedRealtimeNanos >= sessionStartedNanos &&
            location.provider == LocationManager.GPS_PROVIDER && location.latitude.isFinite() &&
            location.latitude in -90.0..90.0 && location.longitude.isFinite() &&
            location.longitude in -180.0..180.0
        ) {
            val accepted = recorder.onFix(
                FixSample(
                    location.latitude, location.longitude,
                    location.takeIf { it.hasAccuracy() }?.accuracy,
                    location.elapsedRealtimeNanos
                ),
                location.takeIf { it.hasAltitude() }?.altitude,
                System.currentTimeMillis()
            )
            if (accepted) {
                statisticsMutable.value = recorder.statistics
                persist(countDropOnFailure = true) {
                    it.appendFix(
                        location.latitude, location.longitude,
                        location.takeIf { it.hasAltitude() }?.altitude,
                        location.takeIf { it.hasAccuracy() }?.accuracy,
                        location.takeIf { it.hasBearing() }?.bearing,
                        location.elapsedRealtimeNanos
                    )
                }
                if (warningNotification) {
                    warningNotification = false
                    if (canPostNotifications()) {
                        NotificationManagerCompat.from(this)
                            .notify(TRACK_REC_NOTIFICATION_ID, notificationBuilder(this).build())
                    }
                }
            }
        }
    }

    override fun onProviderEnabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER && warningNotification) {
            warningNotification = false
            if (canPostNotifications()) {
                NotificationManagerCompat.from(this)
                    .notify(TRACK_REC_NOTIFICATION_ID, notificationBuilder(this).build())
            }
        }
    }

    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) showLocationWarning(unavailable = true)
    }

    @Deprecated("Legacy location callback")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    private fun showLocationWarning(unavailable: Boolean) {
        warningNotification = true
        // Post-notification permission may be absent, but the warning flag
        // stays set: if the permission is granted mid-recording the warning
        // still clears on the next fix instead of going stale.
        if (!canPostNotifications()) return
        NotificationManagerCompat.from(this)
            .notify(TRACK_REC_NOTIFICATION_ID, warningNotification(unavailable))
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun notificationBuilder(context: Context): NotificationCompat.Builder {
        cachedNotificationBuilder?.let { return it }
        val builder = NotificationCompat.Builder(context, TRACK_REC_CHANNEL_ID)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationManager.IMPORTANCE_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setOngoing(true)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setSmallIcon(R.drawable.ic_splash_hound)
            .setContentTitle(
                context.getString(
                    if (recorder.isPaused) R.string.track_recording_paused else R.string.track_recording
                )
            )
            .addAction(
                0,
                context.getString(
                    if (RecordingStoreProvider.current() == null) R.string.track_recording_stop
                    else R.string.track_recording_stop_and_save
                ),
                exitPendingIntent(context)
            )
            .setContentIntent(contentPendingIntent(context))
            .setColor(ContextCompat.getColor(context, R.color.notification))
        cachedNotificationBuilder = builder
        return builder
    }

    private fun warningNotification(unavailable: Boolean): Notification {
        val builder = NotificationCompat.Builder(this, TRACK_REC_CHANNEL_ID)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationManager.IMPORTANCE_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setShowWhen(true)
            .setOnlyAlertOnce(true)
            .setSmallIcon(R.drawable.ic_splash_hound)
            .setContentTitle(getString(R.string.track_recording_location_unknown_title))
            .setContentText(getString(R.string.track_recording_location_unknown_text))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(getString(R.string.track_recording_location_unknown_text))
            )
            .addAction(0, getString(R.string.track_recording_stop_and_save), exitPendingIntent(this))
            .setContentIntent(contentPendingIntent(this))
            .setColor(ContextCompat.getColor(this, R.color.notification_warning))
        if (unavailable) {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag()
            val retry = PendingIntent.getService(
                this, 2, internalIntent(this, INTERNAL_TRACK_RECORD_START), flags
            )
            builder.addAction(0, getString(R.string.track_recording_try_again), retry)
        }
        return builder.build()
    }

    private fun contentPendingIntent(context: Context): PendingIntent {
        contentPendingIntent?.let { return it }
        val intent = Intent(context, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag()
        )
        contentPendingIntent = pending
        return pending
    }

    private fun exitPendingIntent(context: Context): PendingIntent {
        exitPendingIntent?.let { return it }
        val exitIntent = internalIntent(context, STOP_TRACK_RECORDING)
        val pending = PendingIntent.getService(
            context, 1, exitIntent, PendingIntent.FLAG_UPDATE_CURRENT or immutableFlag()
        )
        exitPendingIntent = pending
        return pending
    }

    private fun immutableFlag(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0

    companion object {
        const val TRACK_REC_CHANNEL_ID = "TRACK_RECORDING"
        const val STOP_TRACK_RECORDING = "STOP_TRACK_RECORDING"
        const val DISCARD_TRACK_RECORDING = "DISCARD_TRACK_RECORDING"
        const val TRACK_REC_NOTIFICATION_ID = 54321

        // HD-27 internal counterparts of the public actions, for in-app
        // controls and notification actions. They are not in the manifest
        // intent-filter, and the gate only honors them with EXTRA_INTERNAL_TOKEN
        // matching this process's token, so an outside app cannot drive the
        // recorder by guessing these strings. The token is minted per
        // process and never persisted; a re-delivered intent from a dead
        // process fails closed.
        const val INTERNAL_TRACK_RECORD_START = "com.huntingdog.internal.ACTION_TRACK_RECORD_START"
        const val INTERNAL_TRACK_RECORD_PAUSE = "com.huntingdog.internal.ACTION_TRACK_RECORD_PAUSE"
        const val INTERNAL_TRACK_RECORD_RESUME = "com.huntingdog.internal.ACTION_TRACK_RECORD_RESUME"
        const val INTERNAL_TRACK_RECORD_PARTIAL_SAVE = "com.huntingdog.internal.ACTION_TRACK_RECORD_PARTIAL_SAVE"
        const val EXTRA_INTERNAL_TOKEN = "com.huntingdog.internal.EXTRA_TOKEN"
        private val internalToken: String = UUID.randomUUID().toString()

        internal fun internalIntent(context: Context, action: String): Intent =
            Intent(context, TrackRecordingService::class.java)
                .setAction(action)
                .putExtra(EXTRA_INTERNAL_TOKEN, internalToken)

        /**
         * Public track-recording API (Locus 9A pattern, HuntingDog action
         * strings). Any app can send these to
         * `com.huntingdog.core.sensors.TrackRecordingService` — start, pause,
         * resume, stop, or partially save a recording — e.g. from Tasker or
         * another automation app:
         *
         *     adb shell am startservice -a com.huntingdog.api.ACTION_TRACK_RECORD_START \
         *         -n com.huntingdog/.core.sensors.TrackRecordingService
         *
         * The service is exported with an intent-filter for these actions
         * (AndroidManifest.xml). This is deliberate — it mirrors Locus's
         * published `locus.api.android.ACTION_TRACK_RECORD_*` API. HD-27:
         * every one of these actions is refused unless the user has opted
         * in to recording automation in All settings (off by default);
         * with consent on, any installed app can drive recording and there
         * is no per-app approval. See
         * docs/rea/track-partial-save-public-api.md.
         */
        const val ACTION_TRACK_RECORD_START = "com.huntingdog.api.ACTION_TRACK_RECORD_START"
        const val ACTION_TRACK_RECORD_PAUSE = "com.huntingdog.api.ACTION_TRACK_RECORD_PAUSE"
        const val ACTION_TRACK_RECORD_RESUME = "com.huntingdog.api.ACTION_TRACK_RECORD_RESUME"
        const val ACTION_TRACK_RECORD_STOP = "com.huntingdog.api.ACTION_TRACK_RECORD_STOP"
        const val ACTION_TRACK_RECORD_PARTIAL_SAVE = "com.huntingdog.api.ACTION_TRACK_RECORD_PARTIAL_SAVE"

        // Recording can be started from a widget and stopped from the
        // notification while the activity is in the background or covered by
        // the notification shade, so the UI observes the service instead of
        // assuming its state.
        private val isRecordingMutable = MutableStateFlow(false)
        val isRecording: StateFlow<Boolean> = isRecordingMutable.asStateFlow()

        /**
         * Fixes the recorder accepted in memory but could not persist (vault
         * locked, or the store vanished mid-flight). Reset when a new session
         * starts; the UI shows it instead of silently losing points.
         */
        private val droppedFixesMutable = MutableStateFlow(0)
        val droppedFixes: StateFlow<Int> = droppedFixesMutable.asStateFlow()

        private val isPausedMutable = MutableStateFlow(false)
        val isPaused: StateFlow<Boolean> = isPausedMutable.asStateFlow()

        /**
         * HD-27: true while the live session was started by an outside app
         * through the public automation API. Opting out of automation stops
         * such a session; an in-app recording is left alone.
         */
        private val automationStartedMutable = MutableStateFlow(false)
        val automationStarted: StateFlow<Boolean> = automationStartedMutable.asStateFlow()

        /** Null when not recording or before the first accepted fix. */
        private val statisticsMutable = MutableStateFlow<TrackRecordingStatistics?>(null)
        val statistics: StateFlow<TrackRecordingStatistics?> = statisticsMutable.asStateFlow()

        /**
         * The most recently finished track, for the UI to persist (vault) or
         * export (SpatialExchangeCodec). Null until a track is saved. The UI
         * observes this instead of assuming a stop saved anything.
         */
        private val lastCompletedTrackMutable = MutableStateFlow<BreadcrumbTrack?>(null)
        val lastCompletedTrack: StateFlow<BreadcrumbTrack?> = lastCompletedTrackMutable.asStateFlow()

        /**
         * The most recent partial save: a snapshot of the track so far,
         * published without stopping the recording. The UI observes this to
         * persist or export the partial track (vault / GeoJSON / GPX) while
         * the session continues. Null until the first partial save.
         */
        private val lastPartialSaveMutable = MutableStateFlow<BreadcrumbTrack?>(null)
        val lastPartialSave: StateFlow<BreadcrumbTrack?> = lastPartialSaveMutable.asStateFlow()

        /** How many partial saves the current session has published. */
        private val partialSaveCountMutable = MutableStateFlow(0)
        val partialSaveCount: StateFlow<Int> = partialSaveCountMutable.asStateFlow()

        /**
         * Starts recording. Returns false when fine location is not granted.
         * The service re-checks the permission in onStartCommand (it can be
         * revoked while the process is dead) and stops itself there.
         * Kept for existing callers; new callers should use
         * [startRecordingTyped] to tell GPS-off from permission-missing.
         */
        fun startRecording(context: Context): Boolean =
            startRecordingTyped(context) == StartTrackingResult.Started

        /**
         * Typed start (REA pass 2, pattern 8G — onX `StartTrackingResult`):
         * [StartTrackingResult.Started] when the service was launched,
         * [StartTrackingResult.LocationPermissionRequired] when fine location
         * is not granted, [StartTrackingResult.GpsDisabled] when the GPS
         * provider is off, [StartTrackingResult.ServiceNotStarted] when the
         * foreground-service launch itself failed. The `isRecording` flow is
         * only set on [StartTrackingResult.Started]; a failed start never
         * publishes a recording state the service does not hold.
         */
        fun startRecordingTyped(context: Context): StartTrackingResult {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                return StartTrackingResult.LocationPermissionRequired
            }
            val locations = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            if (!locations.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                return StartTrackingResult.GpsDisabled
            }
            return try {
                isRecordingMutable.value = true
                ContextCompat.startForegroundService(context, internalIntent(context, INTERNAL_TRACK_RECORD_START))
                StartTrackingResult.Started
            } catch (_: RuntimeException) {
                isRecordingMutable.value = false
                StartTrackingResult.ServiceNotStarted
            }
        }

        /**
         * Discards the in-progress recording without saving (onX 8G
         * `TrackState.Discarded`). Sends the discard action to the running
         * service; when the service is not running there is nothing to
         * discard and the launch is a no-op that stops itself. Never
         * publishes a track.
         */
        fun discardRecording(context: Context) {
            runCatching {
                context.startService(internalIntent(context, DISCARD_TRACK_RECORDING))
            }
        }

        /** Pauses the recording, if one is running. No-op otherwise. */
        fun pauseRecording(context: Context) {
            context.startService(
                internalIntent(context, INTERNAL_TRACK_RECORD_PAUSE)
            )
        }

        /** Resumes a paused recording. No-op unless paused. */
        fun resumeRecording(context: Context) {
            context.startService(
                internalIntent(context, INTERNAL_TRACK_RECORD_RESUME)
            )
        }

        /**
         * Stops the recording and saves the finished track (published on
         * [lastCompletedTrack]). Unlike [stopService], which only destroys
         * the service, this goes through the save path.
         */
        fun stopRecording(context: Context) {
            context.startService(
                internalIntent(context, STOP_TRACK_RECORDING)
            )
        }

        /**
         * Snapshots the track so far without stopping the recording
         * (published on [lastPartialSave]). No-op with feedback when nothing
         * is recording or nothing is saved yet.
         */
        fun partialSave(context: Context) {
            context.startService(
                internalIntent(context, INTERNAL_TRACK_RECORD_PARTIAL_SAVE)
            )
        }

        fun stopService(context: Context) {
            context.stopService(Intent(context, TrackRecordingService::class.java))
        }

        fun createNotificationChannel(context: Context) {
            val notificationManager = NotificationManagerCompat.from(context)
            val channel = NotificationChannelCompat.Builder(
                TRACK_REC_CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW
            )
                .setName(context.getString(R.string.track_recording))
                .setLightsEnabled(false)
                .setVibrationEnabled(false)
                .build()
            notificationManager.createNotificationChannel(channel)
        }
    }
}
