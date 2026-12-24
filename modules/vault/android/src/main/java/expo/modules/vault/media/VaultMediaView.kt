package expo.modules.vault.media

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.viewevent.EventDispatcher
import expo.modules.vault.VaultSession
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Plays a vault video or track, in front only. Deliberately separate from the ordinary player: no media session,
 * notification, picture-in-picture, background service, casting, resume position or history.
 *
 * As in the ordinary player, libVLC calls run on [worker] only, because stop() can wait on the main thread.
 */
class VaultMediaView(context: Context, appContext: AppContext) : VaultContentView(context, appContext) {
  private val onState by EventDispatcher<Map<String, Any>>()
  private val onProgress by EventDispatcher<Map<String, Any>>()

  private val videoLayout = VLCVideoLayout(context)
  private val worker = Executors.newSingleThreadExecutor()
  private val audio = context.getSystemService(AudioManager::class.java)

  // Worker only.
  private var libVLC: LibVLC? = null
  private var player: MediaPlayer? = null
  private var source: DecryptingDescriptor? = null
  private var shielded = false

  // Main thread only.
  private var openId: String? = null
  private var wantPlaying = true
  private var ended = false
  private var software = false
  private var viewsAttached = false
  private var hasVideoTrack = false
  private var hasVideoOutput = false
  private var firstTimeMs = -1L
  private var lastTimeMs = 0L
  private var reportedMs = -1L
  private var durationMs = 0L
  private var openedAt = 0L

  private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
    .setOnAudioFocusChangeListener({ change -> if (change < 0) pause() }, mainHandler)
    .build()

  private val noisy = object : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) = pause()
  }
  private var noisyRegistered = false

  init {
    addView(videoLayout)
  }

  override fun open(activity: Activity, id: String) {
    openId = id
    val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      context.registerReceiver(noisy, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
      context.registerReceiver(noisy, filter)
    }
    noisyRegistered = true
    wantPlaying = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    onState(mapOf("state" to "opening"))
    load(0)
  }

  fun play() {
    if (disposed || openId == null) return
    if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return
    wantPlaying = true
    if (ended) load(0) else onWorker { player?.play() }
  }

  fun pause() {
    if (disposed || openId == null) return
    wantPlaying = false
    onWorker { player?.takeIf { it.isPlaying }?.pause() }
  }

  fun seekTo(ms: Long) {
    if (disposed || openId == null) return
    val target = ms.coerceAtLeast(0)
    lastTimeMs = target
    if (ended) load(target) else onWorker { player?.setTime(target) }
  }

  /** Opens the file from the start of a fresh descriptor: a used one does not rewind. */
  private fun load(startAtMs: Long) {
    val fileId = openId ?: return
    ended = false
    hasVideoTrack = false
    hasVideoOutput = false
    firstTimeMs = -1
    reportedMs = -1
    lastTimeMs = startAtMs
    openedAt = SystemClock.elapsedRealtime()
    val hardware = !software
    onWorker {
      try {
        val appContext = context.applicationContext
        if (!shielded) {
          PlaybackShield.acquire(appContext)
          shielded = true
        }
        val vlc = libVLC ?: LibVLC(appContext, ArrayList(OPTIONS)).also { libVLC = it }
        val current = player?.also { it.stop() } ?: MediaPlayer(vlc).also { created ->
          player = created
          mainHandler.post { attach(created) }
        }
        source?.close()
        source = null
        val next = DecryptingDescriptor(appContext, openReader(fileId))
        source = next
        val media = Media(vlc, next.descriptor.fileDescriptor)
        media.setHWDecoderEnabled(hardware, false)
        media.addOption(":file-caching=$CACHING_MS")
        if (startAtMs > 0) media.addOption(":start-time=${startAtMs / 1000.0}")
        current.setMedia(media)
        media.release()
        // Runs after [attach], which is already queued for a new player.
        mainHandler.post { onWorker { current.play() } }
      } catch (_: Exception) {
        mainHandler.post { fail() }
      }
    }
  }

  private fun attach(created: MediaPlayer) {
    if (disposed) return
    // A TextureView draws into this window, so FLAG_SECURE covers the picture with no second surface to protect.
    created.attachViews(videoLayout, null, false, true)
    viewsAttached = true
    created.setEventListener { event -> onPlayerEvent(event) }
  }

  private fun onPlayerEvent(event: MediaPlayer.Event) {
    if (disposed) return
    when (event.type) {
      MediaPlayer.Event.Playing -> {
        logTiming("playing")
        // The pause asked for while it was opening.
        if (!wantPlaying) onWorker { player?.pause() } else setActive(true, "playing")
        onWorker { player?.setVideoScale(MediaPlayer.ScaleType.SURFACE_BEST_FIT) }
      }
      MediaPlayer.Event.Paused -> setActive(false, "paused")
      MediaPlayer.Event.EndReached -> {
        ended = true
        wantPlaying = false
        setActive(false, "ended")
      }
      MediaPlayer.Event.EncounteredError -> if (software) fail() else retryInSoftware()
      MediaPlayer.Event.LengthChanged -> durationMs = event.lengthChanged
      MediaPlayer.Event.TimeChanged -> onTime(event.timeChanged)
      MediaPlayer.Event.Vout -> if (event.voutCount > 0 && !hasVideoOutput) {
        hasVideoOutput = true
        logTiming("first picture")
      }
      MediaPlayer.Event.ESAdded -> if (event.esChangedType == TRACK_TYPE_VIDEO) hasVideoTrack = true
    }
  }

  private fun onTime(time: Long) {
    lastTimeMs = time
    if (firstTimeMs < 0) firstTimeMs = time
    // Sound without a picture: the hardware decoder took the video and produced nothing.
    if (!software && hasVideoTrack && !hasVideoOutput && time - firstTimeMs >= NO_PICTURE_TIMEOUT_MS) {
      retryInSoftware()
      return
    }
    if (reportedMs >= 0 && abs(time - reportedMs) < PROGRESS_INTERVAL_MS) return
    reportedMs = time
    onProgress(mapOf("position" to time, "duration" to durationMs))
  }

  private fun retryInSoftware() {
    software = true
    load(lastTimeMs)
  }

  private fun fail() {
    if (disposed) return
    wantPlaying = false
    setActive(false, "error")
  }

  private fun setActive(active: Boolean, state: String) {
    VaultSession.setPlaying(active)
    // Letting the screen sleep would lock the vault halfway through.
    videoLayout.keepScreenOn = active
    onState(mapOf("state" to state))
  }

  /** Where the wait before the first picture goes. Debug builds only, and only times. */
  private fun logTiming(step: String) {
    if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
    Log.d(TAG, "$step after ${SystemClock.elapsedRealtime() - openedAt} ms")
  }

  override fun close() {
    VaultSession.setPlaying(false)
    videoLayout.keepScreenOn = false
    audio.abandonAudioFocusRequest(focus)
    if (noisyRegistered) context.unregisterReceiver(noisy)
    noisyRegistered = false
    onState(mapOf("state" to "stopped"))
    val attached = viewsAttached
    worker.execute {
      val current = player
      current?.setEventListener(null)
      current?.stop()
      mainHandler.post {
        if (attached) current?.detachViews()
        worker.execute {
          current?.release()
          player = null
          source?.close()
          source = null
          libVLC?.release()
          libVLC = null
          if (shielded) PlaybackShield.release(context.applicationContext)
          shielded = false
        }
        worker.shutdown()
      }
    }
  }

  private fun onWorker(block: () -> Unit) {
    if (disposed) return
    worker.execute {
      // Disposed while this was queued: the release behind it in the queue takes care of the rest.
      if (!disposed) block()
    }
  }

  private companion object {
    const val TAG = "VaultMedia"
    const val CACHING_MS = 300
    const val PROGRESS_INTERVAL_MS = 250L
    const val NO_PICTURE_TIMEOUT_MS = 3000L
    const val TRACK_TYPE_VIDEO = 1 // libvlc_track_video

    val OPTIONS = listOf("--audio-time-stretch", "--avcodec-threads=0", "--no-sub-autodetect-file")
  }
}
