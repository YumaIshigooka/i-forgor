package es.ishigooka.iforgor.alarm

import android.annotation.SuppressLint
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
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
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
import kotlinx.coroutines.withContext
import java.io.File

/** One active ring. A second alarm merges into this service instead of starting another sound. */
@SuppressLint("MissingPermission")
class RingService : Service() {
    private val exceptionHandler =
        CoroutineExceptionHandler { _, throwable -> Log.e("RingService", "ring service coroutine", throwable) }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private val startMutex = Mutex()
    private val doseIds = mutableSetOf<Long>()

    @Volatile private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var timeout: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as IForgorApp
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            app.container.notifications.foregroundNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            },
        )
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        intent?.getLongArrayExtra(EXTRA_DOSE_IDS)?.let { incoming ->
            synchronized(doseIds) { doseIds.addAll(incoming.toList()) }
        }
        val snapshotIds = synchronized(doseIds) { doseIds.toSet() }
        if (snapshotIds.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val app = application as IForgorApp
        serviceScope.launch {
            startMutex.withLock {
                val snapshot = app.container.repository.current()
                val doses = snapshot.doses.filter { it.id in snapshotIds && it.status == DoseStatus.PENDING }
                if (doses.isEmpty()) {
                    stopSelf()
                    return@launch
                }
                val pills = snapshot.pills.associateBy { it.id }
                val fullScreen = doses.any { pills[it.pillId]?.ringStyle == RingStyle.FULL_SCREEN }
                val exactAlarms = app.container.scheduler.canScheduleExactAlarms()
                val hadPlayer = mediaPlayer != null
                val player =
                    if (exactAlarms && !hadPlayer) {
                        withContext(Dispatchers.IO) { createPlayer(pills[doses.first().pillId]) }
                    } else {
                        null
                    }
                if (!isActive) {
                    player?.release()
                    return@withLock
                }
                val useSystemSound = !exactAlarms || (!hadPlayer && player == null)
                val notification =
                    app.container.notifications.ringNotification(
                        doses = doses,
                        pills = pills,
                        fullScreen = fullScreen,
                        snoozeMinutes = app.container.settings.settings.value.defaultSnoozeMinutes,
                        useSystemSound = useSystemSound,
                    )

                withContext(Dispatchers.Main) {
                    app.container.notifications.showRing(notification)
                    if (player != null) {
                        mediaPlayer = player
                        player.start()
                        startVibrating()
                    }
                    acquireWakeLock()
                    scheduleTimeout(doses.map { it.id })
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun createPlayer(pill: Pill?): MediaPlayer? =
        runCatching {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setWakeMode(this@RingService, PowerManager.PARTIAL_WAKE_LOCK)
                setDataSource(this@RingService, alarmUri(pill?.soundPath))
                isLooping = true
                setOnPreparedListener { prepared ->
                    if (mediaPlayer === prepared) prepared.start()
                }
                prepareAsync()
            }
        }.getOrNull()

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

    private fun scheduleTimeout(ids: List<Long>) {
        timeout?.cancel()
        val app = application as IForgorApp
        timeout =
            serviceScope.launch {
                delay(app.container.settings.settings.value.ringTimeoutSeconds * 1_000L)
                app.appScope.launch { app.container.runtime.onRingTimeout(ids) }
                stopSelf()
            }
    }

    override fun onDestroy() {
        timeout?.cancel()
        timeout = null
        serviceScope.cancel()
        mediaPlayer?.release()
        mediaPlayer = null
        vibrator?.cancel()
        vibrator = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        (application as IForgorApp).container.notifications.cancelRing()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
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
