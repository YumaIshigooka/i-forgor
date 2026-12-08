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
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import es.ishigooka.iforgor.IForgorApp
import es.ishigooka.iforgor.domain.Pill
import es.ishigooka.iforgor.domain.RingStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One active ring. A second alarm merges into this service instead of starting another sound. */
@SuppressLint("MissingPermission")
class RingService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val doseIds = mutableSetOf<Long>()
    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var timeout: Job? = null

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
        intent?.getLongArrayExtra(EXTRA_DOSE_IDS)?.let { doseIds.addAll(it.toList()) }
        if (doseIds.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val app = application as IForgorApp
        app.appScope.launch {
            val snapshot = app.container.repository.current()
            val doses =
                snapshot.doses.filter {
                    it.id in doseIds &&
                        it.status == es.ishigooka.iforgor.domain.DoseStatus.PENDING
                }
            if (doses.isEmpty()) {
                stopSelf()
                return@launch
            }
            val pills = snapshot.pills.associateBy { it.id }
            val fullScreen = doses.any { pills[it.pillId]?.ringStyle == RingStyle.FULL_SCREEN }
            val notification =
                app.container.notifications.ringNotification(
                    doses,
                    pills,
                    fullScreen,
                    app.container.settings.settings.value.defaultSnoozeMinutes,
                )

            withContext(Dispatchers.Main) {
                app.container.notifications.showRing(notification)
                playAlarm(pills[doses.first().pillId])
                startVibrating()
                scheduleTimeout(doses.map { it.id })
            }
        }
        return START_NOT_STICKY
    }

    private fun playAlarm(pill: Pill?) {
        mediaPlayer?.release()
        mediaPlayer = createPlayer(pill?.soundPath) ?: createPlayer(null)
    }

    private fun createPlayer(soundPath: String?): MediaPlayer? =
        runCatching {
            MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setDataSource(this@RingService, alarmUri(soundPath))
                isLooping = true
                prepare()
                start()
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
        mediaPlayer?.release()
        mediaPlayer = null
        vibrator?.cancel()
        vibrator = null
        (application as IForgorApp).container.notifications.cancelRing()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val NOTIFICATION_ID = 42
        const val EXTRA_DOSE_IDS = "dose_ids"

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
