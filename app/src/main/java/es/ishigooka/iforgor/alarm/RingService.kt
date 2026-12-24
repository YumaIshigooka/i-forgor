package es.ishigooka.iforgor.alarm

import android.annotation.SuppressLint
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.domain.AlarmSettings
import es.ishigooka.iforgor.domain.DoseStatus
import es.ishigooka.iforgor.domain.ringPresentation
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Duration
import java.time.Instant

/** One active ring. A second alarm merges into this service instead of starting another sound. */
@SuppressLint("MissingPermission")
class RingService : Service() {
    private val exceptionHandler =
        CoroutineExceptionHandler { _, throwable -> Log.e("RingService", "ring service coroutine", throwable) }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private val startMutex = Mutex()

    @Volatile private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var timeout: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    /** See [onForegroundStartRejected]; guards [onDestroy]'s notification cancel. */
    private var fallbackOwnsNotification = false

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        val incoming = intent?.getLongArrayExtra(EXTRA_DOSE_IDS)?.toSet().orEmpty()
        if (incoming.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val app = application as IForgorApp
        serviceScope.launch {
            startMutex.withLock {
                val snapshot = app.container.repository.current()
                val requestDoses = snapshot.doses.filter { it.id in incoming && it.status == DoseStatus.PENDING }
                val active = app.container.ringSession.active()
                if (requestDoses.isEmpty() && active == null) {
                    // No live ring and nothing pending: satisfy the
                    // startForegroundService contract, then stop.
                    startForegroundNotification(app.container.notifications.foregroundNotification())
                    stopSelf()
                    return@withLock
                }
                val doseIds = active?.doseIds.orEmpty() + requestDoses.map { it.id }
                val doses = snapshot.doses.filter { it.id in doseIds && it.status == DoseStatus.PENDING }
                if (doses.isEmpty()) {
                    // A stale start whose ring has no pending dose left: satisfy
                    // startForegroundService without tearing down the session.
                    startForegroundNotification(app.container.notifications.foregroundNotification())
                    return@withLock
                }
                val pills = snapshot.pills.associateBy { it.id }
                val presentation = ringPresentation(doses, pills)
                val exactAlarms = app.container.scheduler.canScheduleExactAlarms()
                val hadPlayer = mediaPlayer != null
                val player =
                    if (requestDoses.isNotEmpty() && exactAlarms && !hadPlayer) {
                        createPlayer(presentation.soundPath)
                    } else {
                        null
                    }
                if (!isActive) {
                    player?.release()
                    mediaPlayer = null
                    return@withLock
                }
                val useSystemSound = !exactAlarms || (!hadPlayer && player == null)
                val notification =
                    app.container.notifications.ringNotification(
                        doses = doses,
                        pills = pills,
                        fullScreen = presentation.fullScreen,
                        snoozeMinutes = app.container.settings.settings.value.defaultSnoozeMinutes,
                        useSystemSound = useSystemSound,
                    )
                // Post the ring notification itself as the first foreground
                // notification. Updating an already-posted notification with a
                // full-screen intent does not trigger the full-screen launch;
                // the notification carrying it must be newly posted.
                val foregrounded = startForegroundNotification(notification)
                if (!foregrounded) {
                    player?.let { releasePlayer(it) }
                    if (player != null) mediaPlayer = null
                    if (requestDoses.isNotEmpty()) onForegroundStartRejected(incoming.toList())
                    return@withLock
                }
                if (requestDoses.isEmpty()) return@withLock
                val begin =
                    app.container.ringSession.begin(
                        requestDoses.map { it.id },
                        app.container.time.now().plusSeconds(
                            app.container.settings.settings.value.ringTimeoutSeconds
                                .toLong(),
                        ),
                    )
                if (player != null) startVibrating()
                acquireWakeLock()
                // A duplicate/merge keeps the original deadline (R9); only the
                // start that established the ring arms the timeout.
                if (begin.deadlineChanged) scheduleTimeout(begin.active.deadline)
            }
        }
        return START_NOT_STICKY
    }

    /**
     * Starts (or updates) the foreground notification. Returns false on a
     * platform rejection so the caller can fall back instead of crashing.
     */
    private fun startForegroundNotification(notification: Notification): Boolean {
        val started =
            runCatching {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    } else {
                        0
                    },
                )
            }.onFailure { Log.e(TAG, "startForeground rejected; using the notification fallback", it) }
                .isSuccess
        if (started) fallbackOwnsNotification = false
        return started
    }

    /**
     * The notification fallback owns id 42 when the foreground start is
     * rejected. The fallback is posted from [IForgorApp.appScope], so it can
     * outlive this service instance; [onDestroy] must not cancel it.
     *
     * Internal so a Robolectric test can drive the rejection path (the real
     * `startForeground` rejection cannot be forced on the JVM).
     */
    internal fun onForegroundStartRejected(doseIds: List<Long>) {
        val app = application as IForgorApp
        if (app.container.ringSession.active() != null) return
        fallbackOwnsNotification = true
        app.appScope.launch { app.container.runtime.onRingServiceUnavailable(doseIds) }
        stopSelf()
    }

    /**
     * Creates and prepares the player on the main thread; the service scope is
     * main-confined, so create, use and release all happen on one thread.
     */
    private fun createPlayer(soundPath: String?): MediaPlayer? {
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            player.setDataSource(this, alarmUri(soundPath))
            player.isLooping = true
            // start() is only valid once prepared; never call it after
            // prepareAsync() directly.
            player.setOnPreparedListener { prepared ->
                if (mediaPlayer === prepared) prepared.start()
            }
            player.setOnErrorListener { failing, what, extra ->
                Log.e(TAG, "ring sound failed (what=$what, extra=$extra)")
                onPlayerError(failing)
                true
            }
            mediaPlayer = player
            player.prepareAsync()
            player
        } catch (e: Exception) {
            // setDataSource throws IOException for a missing/corrupt sound;
            // return null so the ring falls back to the system-sound channel.
            Log.e(TAG, "cannot prepare the ring sound", e)
            mediaPlayer = null
            releasePlayer(player)
            null
        }
    }

    /**
     * A file can open and still fail asynchronously while preparing. Release
     * that player and replace the silent ring notification with the
     * system-sound channel so the ring does not become silent.
     */
    private fun onPlayerError(player: MediaPlayer) {
        if (mediaPlayer !== player) {
            releasePlayer(player)
            return
        }
        mediaPlayer = null
        releasePlayer(player)
        showSystemSoundFallback()
    }

    private fun showSystemSoundFallback() {
        val app = application as IForgorApp
        val active = app.container.ringSession.active() ?: return
        val snapshot = app.container.repository.current()
        val doses = snapshot.doses.filter { it.id in active.doseIds && it.status == DoseStatus.PENDING }
        if (doses.isEmpty()) return
        val pills = snapshot.pills.associateBy { it.id }
        val presentation = ringPresentation(doses, pills)
        val notification =
            app.container.notifications.ringNotification(
                doses = doses,
                pills = pills,
                fullScreen = presentation.fullScreen,
                snoozeMinutes = app.container.settings.settings.value.defaultSnoozeMinutes,
                useSystemSound = true,
            )
        app.container.notifications.showRing(notification)
    }

    private fun releasePlayer(player: MediaPlayer) {
        try {
            player.release()
        } catch (_: RuntimeException) {
            // The player may already be in an error or released state.
        }
    }

    private fun alarmUri(soundPath: String?): Uri {
        if (soundPath.isNullOrBlank()) {
            return android.media.RingtoneManager.getDefaultUri(
                android.media.RingtoneManager.TYPE_ALARM,
            )
        }
        return when {
            soundPath.startsWith("content://") ||
                soundPath.startsWith("file://") ||
                soundPath.startsWith("android.resource://") -> soundPath.toUri()

            else -> File(soundPath).toUri()
        }
    }

    private fun startVibrating() {
        vibrator =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 1_000, 1_000), 0))
    }

    private fun acquireWakeLock() {
        if (wakeLock != null) return
        val power = getSystemService(PowerManager::class.java)
        wakeLock =
            power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "iforgor:ring").apply {
                setReferenceCounted(false)
                acquire(RING_WAKE_LOCK_MS)
            }
    }

    private fun scheduleTimeout(deadline: Instant) {
        timeout?.cancel()
        val app = application as IForgorApp
        timeout =
            serviceScope.launch {
                val remaining =
                    Duration.between(app.container.time.now(), deadline).toMillis().coerceAtLeast(0)
                delay(remaining)
                // Read the ids at fire time so a merged ring times out every
                // dose it covers.
                val ids =
                    app.container.ringSession
                        .active()
                        ?.doseIds
                        ?.toList()
                        .orEmpty()
                if (ids.isNotEmpty()) app.appScope.launch { app.container.runtime.onRingTimeout(ids) }
                stopSelf()
            }
    }

    override fun onDestroy() {
        timeout?.cancel()
        timeout = null
        serviceScope.cancel()
        (application as IForgorApp).container.ringSession.end()
        mediaPlayer?.release()
        mediaPlayer = null
        vibrator?.cancel()
        vibrator = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        if (!fallbackOwnsNotification) {
            (application as IForgorApp).container.notifications.cancelRing()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "RingService"
        const val NOTIFICATION_ID = 42
        const val EXTRA_DOSE_IDS = "dose_ids"
        private val RING_WAKE_LOCK_MS: Long = AlarmSettings.RING_TIMEOUT_SECONDS.last * 1_000L + 300_000L

        fun start(
            context: Context,
            doseIds: LongArray,
        ) {
            if (doseIds.isEmpty()) return
            ContextCompat.startForegroundService(
                context,
                Intent(context, RingService::class.java).putExtra(EXTRA_DOSE_IDS, doseIds),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RingService::class.java))
        }
    }
}
