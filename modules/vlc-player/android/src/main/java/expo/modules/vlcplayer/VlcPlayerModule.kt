package expo.modules.vlcplayer

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.media.projection.MediaProjectionManager
import android.net.Uri
import expo.modules.kotlin.Promise
import expo.modules.kotlin.functions.Queues
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import expo.modules.vlcplayer.cast.CastService
import expo.modules.vlcplayer.cast.CastSession
import org.json.JSONArray
import java.io.IOException
import java.util.concurrent.Executors

private const val SCREEN_CAST_REQUEST_CODE = 7411

class VlcPlayerModule : Module() {
  private val context: Context
    get() = requireNotNull(appContext.reactContext) { "React context is not available" }

  private var pendingPick: Promise? = null
  private var pendingFolderPick: Promise? = null
  private var pendingSubtitlePick: Promise? = null
  private var pendingScreenCast: Promise? = null
  private var pendingScreenReceiver: String? = null
  private var pendingScreenAudio = false
  @Volatile private var pendingMutation: MediaMutations.Job? = null

  private val scanExecutor = Executors.newSingleThreadExecutor()

  // Two decoders at most: keeps MediaTek chips responsive while the list scrolls.
  private val thumbnailExecutor = Executors.newFixedThreadPool(2)

  // Starting the server binds a socket; kept off the JS and main threads.
  private val castExecutor = Executors.newSingleThreadExecutor()

  /** Shows a MediaStore consent dialog; the result comes back through OnActivityResult to [pendingMutation]. */
  private fun mutationLauncher() = MediaMutations.Launcher { sender, requestCode, job ->
    val activity = appContext.currentActivity ?: throw MediaMutations.MediaException("ERR_NO_ACTIVITY", "The app is not in the foreground")
    pendingMutation = job
    activity.runOnUiThread {
      try {
        activity.startIntentSenderForResult(sender, requestCode, null, 0, 0, 0)
      } catch (_: Exception) {
        pendingMutation = null
        scanExecutor.execute { job.onResult(Activity.RESULT_CANCELED) }
      }
    }
  }

  override fun definition() = ModuleDefinition {
    Name("VlcPlayer")

    Events("onSoundSettingsChanged", "onCastStateChanged", "onCastPlaybackChanged", "onAudioStateChanged")

    OnCreate {
      SoundEffectsController.listener = { settings -> sendEvent("onSoundSettingsChanged", mapOf("settings" to settings)) }
      CastSession.listener = { state -> sendEvent("onCastStateChanged", mapOf("state" to state)) }
      CastSession.playbackListener = { playback -> sendEvent("onCastPlaybackChanged", mapOf("playback" to playback)) }
      AudioPlayback.listener = { state -> sendEvent("onAudioStateChanged", mapOf("state" to state)) }
    }

    OnDestroy {
      SoundEffectsController.listener = null
      CastSession.listener = null
      CastSession.playbackListener = null
      AudioPlayback.listener = null
      thumbnailExecutor.shutdown()
      scanExecutor.shutdown()
      castExecutor.shutdown()
    }

    AsyncFunction("castMedia") { receiverId: String, uri: String, title: String, startMs: Double, durationMs: Double, promise: Promise ->
      val appContext = context
      castExecutor.execute {
        try {
          CastSession.castMedia(appContext, receiverId, uri, title, startMs.toLong(), durationMs.toLong())
          promise.resolve(null)
        } catch (e: CastSession.CastException) {
          promise.reject(e.code, e.message ?: "Could not cast this video", e)
        } catch (e: InterruptedException) {
          Thread.currentThread().interrupt()
          promise.reject("ERR_CAST", "Casting was interrupted", e)
          throw e
        } catch (e: Exception) {
          promise.reject("ERR_CAST", e.message ?: "Could not cast this video", e)
        }
      }
    }

    AsyncFunction("castControl") { action: String, positionMs: Double ->
      CastSession.castControl(action, positionMs.toLong())
    }

    AsyncFunction("getCastPlayback") {
      CastSession.playbackSnapshot()
    }

    AsyncFunction("startScreenCast") { receiverId: String, withAudio: Boolean, promise: Promise ->
      if (pendingScreenCast != null) {
        promise.reject("ERR_PICK_IN_PROGRESS", "Screen sharing is already being set up", null)
        return@AsyncFunction
      }
      val activity = appContext.throwingActivity
      val manager = context.getSystemService(MediaProjectionManager::class.java)
      if (manager == null) {
        promise.reject("ERR_SCREEN", "This phone does not support screen sharing", null)
        return@AsyncFunction
      }
      pendingScreenCast = promise
      pendingScreenReceiver = receiverId
      pendingScreenAudio = withAudio
      try {
        activity.startActivityForResult(manager.createScreenCaptureIntent(), SCREEN_CAST_REQUEST_CODE)
      } catch (e: ActivityNotFoundException) {
        pendingScreenCast = null
        promise.reject("ERR_SCREEN", "This phone does not support screen sharing", e)
      }
    }

    AsyncFunction("startCast") { promise: Promise ->
      val appContext = context
      castExecutor.execute {
        try {
          promise.resolve(CastSession.start(appContext))
        } catch (e: CastSession.NoNetworkException) {
          promise.reject("ERR_NO_NETWORK", "Connect the phone to Wi-Fi or turn on its hotspot", e)
        } catch (e: IOException) {
          promise.reject("ERR_CAST_SERVER", e.message ?: "Could not start casting", e)
        } catch (e: InterruptedException) {
          Thread.currentThread().interrupt()
          promise.reject("ERR_CAST_SERVER", "Casting was interrupted", e)
          throw e
        } catch (e: Exception) {
          promise.reject("ERR_CAST_SERVER", e.message ?: "Could not start casting", e)
        }
      }
    }

    AsyncFunction("stopCast") {
      CastSession.stop(context)
    }

    AsyncFunction("getCastState") {
      CastSession.snapshot()
    }

    AsyncFunction("forgetCastReceivers") {
      CastSession.forgetReceivers(context)
    }

    AsyncFunction("setCastReceiverAccess") { receiverId: String, allowed: Boolean, canControl: Boolean ->
      CastSession.setReceiverAccess(context, receiverId, allowed, canControl)
    }

    AsyncFunction("scanVideos") { promise: Promise ->
      val appContext = context
      scanExecutor.execute {
        try {
          promise.resolve(MediaScanner.scanVideos(appContext))
        } catch (e: SecurityException) {
          promise.reject("ERR_PERMISSION", "Video access is not granted", e)
        } catch (e: Exception) {
          promise.reject("ERR_SCAN", e.message ?: "Could not scan videos", e)
        }
      }
    }

    AsyncFunction("audioSetQueue") { queueJson: String, startIndex: Int, positionMs: Double, autoPlay: Boolean ->
      AudioPlayback.setQueue(context, queueJson, startIndex, positionMs.toLong(), autoPlay)
    }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioQueueAdd") { queueJson: String, playNext: Boolean ->
      AudioPlayback.queueAdd(context, queueJson, playNext)
    }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioQueueMove") { from: Int, to: Int -> AudioPlayback.queueMove(from, to) }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioQueueRemove") { index: Int -> AudioPlayback.queueRemove(index) }.runOnQueue(Queues.MAIN)

    AsyncFunction("getAudioQueue") { AudioPlayback.queueSnapshot() }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioPlay") { AudioPlayback.play() }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioPause") { AudioPlayback.pause() }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioToggle") { AudioPlayback.toggle() }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioNext") { AudioPlayback.next() }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioPrevious") { AudioPlayback.previous() }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioPlayIndex") { index: Int -> AudioPlayback.playIndex(index) }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioSeek") { positionMs: Double -> AudioPlayback.seek(positionMs.toLong()) }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioSetRepeat") { mode: String -> AudioPlayback.setRepeat(mode) }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioSetShuffle") { enabled: Boolean -> AudioPlayback.setShuffle(enabled) }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioSetRate") { rate: Double -> AudioPlayback.setRate(rate.toFloat()) }.runOnQueue(Queues.MAIN)

    AsyncFunction("audioStop") { AudioPlayback.stop() }.runOnQueue(Queues.MAIN)

    AsyncFunction("getAudioState") { AudioPlayback.state() }.runOnQueue(Queues.MAIN)

    AsyncFunction("getMediaCapabilities") { MediaMutations.capabilities() }

    AsyncFunction("checkMediaExists") { uris: List<String>, promise: Promise ->
      val appContext = context
      scanExecutor.execute {
        try {
          promise.resolve(MediaMutations.existing(appContext, uris))
        } catch (e: SecurityException) {
          promise.reject("ERR_PERMISSION", "Media access is not granted", e)
        } catch (e: Exception) {
          promise.reject("ERR_SCAN", e.message ?: "Could not check the files", e)
        }
      }
    }

    AsyncFunction("deleteMedia") { uris: List<String>, kind: String, promise: Promise ->
      val appContext = context
      try {
        MediaMutations.requireSupported()
        val items = MediaMutations.parseUris(uris, kind)
        if (items.isEmpty()) {
          promise.resolve(mapOf("deleted" to emptyList<String>(), "failed" to emptyList<Map<String, String>>(), "cancelled" to false))
          return@AsyncFunction
        }
        if (!MediaMutations.busy.compareAndSet(false, true)) {
          promise.reject("ERR_IN_PROGRESS", "Another delete or rename is in progress", null)
          return@AsyncFunction
        }
        val job = MediaMutations.DeleteJob(
          appContext,
          kind,
          items,
          mutationLauncher(),
          { result -> promise.resolve(result) },
          { error -> promise.reject(error.code, error.message ?: "Could not delete", error) }
        )
        scanExecutor.execute { job.run() }
      } catch (e: MediaMutations.MediaException) {
        promise.reject(e.code, e.message ?: "Could not delete", e)
      }
    }

    AsyncFunction("renameMedia") { uri: String, baseName: String, extension: String, kind: String, promise: Promise ->
      val appContext = context
      try {
        MediaMutations.requireSupported()
        val target = MediaMutations.parseUri(uri, kind)
        val fileName = MediaMutations.validateName(baseName, extension, kind)
        if (!MediaMutations.busy.compareAndSet(false, true)) {
          promise.reject("ERR_IN_PROGRESS", "Another delete or rename is in progress", null)
          return@AsyncFunction
        }
        val job = MediaMutations.RenameJob(
          appContext,
          kind,
          target,
          fileName,
          mutationLauncher(),
          { result -> promise.resolve(result) },
          { error -> promise.reject(error.code, error.message ?: "Could not rename", error) }
        )
        scanExecutor.execute { job.run() }
      } catch (e: MediaMutations.MediaException) {
        promise.reject(e.code, e.message ?: "Could not rename", e)
      }
    }

    AsyncFunction("audioQueueRemoveUris") { urisJson: String ->
      val array = JSONArray(urisJson)
      val uris = HashSet<String>()
      for (i in 0 until array.length()) uris.add(array.getString(i))
      AudioPlayback.queueRemoveUris(uris)
    }.runOnQueue(Queues.MAIN)

    AsyncFunction("scanAudio") { promise: Promise ->
      val appContext = context
      scanExecutor.execute {
        try {
          promise.resolve(MediaScanner.scanAudio(appContext))
        } catch (e: SecurityException) {
          promise.reject("ERR_PERMISSION", "Audio access is not granted", e)
        } catch (e: Exception) {
          promise.reject("ERR_SCAN", e.message ?: "Could not scan audio", e)
        }
      }
    }

    AsyncFunction("getAlbumArt") { uri: String, key: String, width: Int, promise: Promise ->
      val appContext = context
      thumbnailExecutor.execute {
        try {
          promise.resolve(ThumbnailCache.get(appContext, uri, key, width, artwork = true))
        } catch (_: Throwable) {
          promise.resolve(null)
        }
      }
    }

    AsyncFunction("getThumbnail") { uri: String, key: String, width: Int, promise: Promise ->
      val appContext = context
      thumbnailExecutor.execute {
        try {
          promise.resolve(ThumbnailCache.get(appContext, uri, key, width))
        } catch (_: Throwable) {
          promise.resolve(null)
        }
      }
    }

    AsyncFunction("trimThumbnailCache") { maxBytes: Double, promise: Promise ->
      val appContext = context
      thumbnailExecutor.execute {
        promise.resolve(ThumbnailCache.trim(appContext, maxBytes.toLong()).toDouble())
      }
    }

    AsyncFunction("pickFolder") { promise: Promise ->
      if (pendingFolderPick != null) {
        promise.reject("ERR_PICK_IN_PROGRESS", "A folder picker is already open", null)
        return@AsyncFunction
      }
      val activity = appContext.throwingActivity
      pendingFolderPick = promise
      val launched = FolderSources.createIntents().any { intent ->
        try {
          activity.startActivityForResult(intent, FolderSources.REQUEST_CODE)
          true
        } catch (_: ActivityNotFoundException) {
          false
        }
      }
      if (!launched) {
        pendingFolderPick = null
        promise.reject("ERR_NO_PICKER", "No folder picker is available on this device", null)
      }
    }

    AsyncFunction("scanFolder") { treeUri: String, promise: Promise ->
      val appContext = context
      scanExecutor.execute {
        try {
          promise.resolve(FolderSources.scan(appContext, Uri.parse(treeUri)))
        } catch (e: SecurityException) {
          promise.reject("ERR_PERMISSION", "Access to this folder was lost", e)
        } catch (e: Exception) {
          promise.reject("ERR_SCAN", e.message ?: "Could not scan the folder", e)
        }
      }
    }

    AsyncFunction("releaseFolder") { treeUri: String ->
      FolderSources.release(context, Uri.parse(treeUri))
    }

    AsyncFunction("pickVideo") { promise: Promise ->
      if (pendingPick != null) {
        promise.reject("ERR_PICK_IN_PROGRESS", "A file picker is already open", null)
        return@AsyncFunction
      }
      val activity = appContext.throwingActivity
      pendingPick = promise
      val launched = VideoPicker.createIntents().any { intent ->
        try {
          activity.startActivityForResult(intent, VideoPicker.REQUEST_CODE)
          true
        } catch (_: ActivityNotFoundException) {
          false
        }
      }
      if (!launched) {
        pendingPick = null
        promise.reject("ERR_NO_PICKER", "No file picker app is available on this device", null)
      }
    }

    AsyncFunction("pickSubtitle") { promise: Promise ->
      if (pendingSubtitlePick != null) {
        promise.reject("ERR_PICK_IN_PROGRESS", "A file picker is already open", null)
        return@AsyncFunction
      }
      val activity = appContext.throwingActivity
      pendingSubtitlePick = promise
      val launched = SubtitleFinder.createPickerIntents().any { intent ->
        try {
          activity.startActivityForResult(intent, SubtitleFinder.REQUEST_CODE)
          true
        } catch (_: ActivityNotFoundException) {
          false
        }
      }
      if (!launched) {
        pendingSubtitlePick = null
        promise.reject("ERR_NO_PICKER", "No file picker app is available on this device", null)
      }
    }

    OnActivityResult { _, (requestCode, resultCode, intent) ->
      if (requestCode == MediaMutations.DELETE_REQUEST_CODE || requestCode == MediaMutations.RENAME_REQUEST_CODE) {
        val job = pendingMutation ?: return@OnActivityResult
        pendingMutation = null
        scanExecutor.execute { job.onResult(resultCode) }
        return@OnActivityResult
      }
      if (requestCode == SCREEN_CAST_REQUEST_CODE) {
        val screenPromise = pendingScreenCast ?: return@OnActivityResult
        val receiverId = pendingScreenReceiver.orEmpty()
        val withAudio = pendingScreenAudio
        pendingScreenCast = null
        pendingScreenReceiver = null
        if (resultCode != Activity.RESULT_OK || intent == null) {
          screenPromise.reject("ERR_DENIED", "Screen sharing was not allowed", null)
          return@OnActivityResult
        }
        // The capture itself starts inside the cast service: Android 14+ only allows it once that service runs
        // with the projection type, and anything that fails afterwards shows on the phone's remote.
        CastService.startProjection(context, resultCode, intent, receiverId, withAudio)
        screenPromise.resolve(null)
        return@OnActivityResult
      }
      if (requestCode == SubtitleFinder.REQUEST_CODE) {
        val subtitlePromise = pendingSubtitlePick ?: return@OnActivityResult
        pendingSubtitlePick = null
        val uri = intent?.data
        if (resultCode != Activity.RESULT_OK || uri == null) {
          subtitlePromise.resolve(null)
        } else {
          val persisted = VideoPicker.persistReadAccess(context, uri)
          subtitlePromise.resolve(VideoPicker.describe(context, uri, persisted))
        }
        return@OnActivityResult
      }
      if (requestCode == FolderSources.REQUEST_CODE) {
        val folderPromise = pendingFolderPick ?: return@OnActivityResult
        pendingFolderPick = null
        val treeUri = intent?.data
        when {
          resultCode != Activity.RESULT_OK || treeUri == null -> folderPromise.resolve(null)
          !FolderSources.persist(context, treeUri) ->
            folderPromise.reject("ERR_PERMISSION", "Android did not allow lasting access to this folder", null)
          else -> folderPromise.resolve(FolderSources.describe(context, treeUri))
        }
        return@OnActivityResult
      }
      if (requestCode != VideoPicker.REQUEST_CODE) return@OnActivityResult
      val promise = pendingPick ?: return@OnActivityResult
      pendingPick = null
      val uri = intent?.data
      if (resultCode != Activity.RESULT_OK || uri == null) {
        promise.resolve(null)
        return@OnActivityResult
      }
      val persisted = VideoPicker.persistReadAccess(context, uri)
      promise.resolve(VideoPicker.describe(context, uri, persisted))
    }

    AsyncFunction("warmUp") {
      VlcEngine.warmUp(context)
    }

    AsyncFunction("getEqualizerInfo") {
      SystemAudioEffects.equalizerInfo()
    }

    AsyncFunction("getSoundSettings") {
      SoundEffectsController.storedSettings(context)
    }

    AsyncFunction("updateSoundEffects") { requestJson: String ->
      SoundEffectsController.update(context, requestJson)
    }

    AsyncFunction("configureSubtitles") { scale: Int, color: Int, background: Boolean ->
      VlcEngine.configureSubtitles(context, scale, color, background)
    }

    Function("isPictureInPictureSupported") {
      PictureInPicture.isSupported(context)
    }

    AsyncFunction("enterPictureInPicture") { width: Int, height: Int, promise: Promise ->
      val activity = appContext.throwingActivity
      activity.runOnUiThread { promise.resolve(PictureInPicture.enter(activity, width, height)) }
    }

    AsyncFunction("setAutoPictureInPicture") { enabled: Boolean, width: Int, height: Int ->
      val activity = appContext.currentActivity ?: return@AsyncFunction
      activity.runOnUiThread { PictureInPicture.setAutoEnter(activity, enabled, width, height) }
    }

    AsyncFunction("setPictureInPicturePlayback") { paused: Boolean, skipSeconds: Int ->
      val activity = appContext.currentActivity ?: return@AsyncFunction
      activity.runOnUiThread { PictureInPicture.setPlayback(activity, paused, skipSeconds) }
    }

    AsyncFunction("openPictureInPictureSettings") {
      PictureInPicture.openSettings(context)
    }

    AsyncFunction("getDeviceProfile") {
      DeviceProfiler.profile(context)
    }

    AsyncFunction("getMediaInfo") { uri: String ->
      MediaProbe.probe(context, uri)
    }

    AsyncFunction("getBrightness") {
      SystemControls.getBrightness(appContext.throwingActivity)
    }

    AsyncFunction("setBrightness") { value: Double ->
      SystemControls.setBrightness(appContext.throwingActivity, value)
    }

    AsyncFunction("getMediaVolume") {
      SystemControls.getVolume(context)
    }

    AsyncFunction("setMediaVolume") { index: Int ->
      SystemControls.setVolume(context, index)
    }

    View(VlcPlayerView::class) {
      Events(
        "onLoad",
        "onProgress",
        "onBuffering",
        "onPlaybackStateChange",
        "onEnd",
        "onError",
        "onDecoderFallback",
        "onTracksChanged",
        "onPictureInPictureChange",
        "onPlaybackControl"
      )

      Prop("source") { view: VlcPlayerView, source: String? -> view.source = source }
      Prop("startPosition") { view: VlcPlayerView, ms: Double? -> view.startPositionMs = ms?.toLong() ?: 0L }
      Prop("externalSubtitle") { view: VlcPlayerView, uri: String? -> view.externalSubtitle = uri }
      Prop("matchFrameRate") { view: VlcPlayerView, enabled: Boolean? -> view.matchFrameRate = enabled ?: true }
      Prop("skipSeconds") { view: VlcPlayerView, seconds: Int? -> view.skipSeconds = seconds ?: 10 }
      Prop("paused") { view: VlcPlayerView, paused: Boolean? -> view.setPausedFromProps(paused) }
      Prop("rate") { view: VlcPlayerView, rate: Float? -> view.setRate(rate) }
      Prop("volume") { view: VlcPlayerView, volume: Int? -> view.setVolume(volume) }
      Prop("aspect") { view: VlcPlayerView, aspect: String? -> view.setAspect(aspect) }
      Prop("zoom") { view: VlcPlayerView, zoom: Float? -> view.setZoom(zoom) }
      Prop("hwDecoding") { view: VlcPlayerView, mode: String? -> view.setHwMode(mode) }
      Prop("audioTrack") { view: VlcPlayerView, id: Int? -> view.setAudioTrack(id) }
      Prop("subtitleTrack") { view: VlcPlayerView, id: Int? -> view.setSubtitleTrack(id) }
      Prop("audioDelay") { view: VlcPlayerView, ms: Double? -> view.setAudioDelay(ms?.toLong()) }
      Prop("subtitleDelay") { view: VlcPlayerView, ms: Double? -> view.setSubtitleDelay(ms?.toLong()) }

      OnViewDidUpdateProps { view: VlcPlayerView -> view.commit() }

      AsyncFunction("seek") { view: VlcPlayerView, positionMs: Double -> view.seek(positionMs.toLong()) }
      AsyncFunction("addSubtitle") { view: VlcPlayerView, uri: String -> view.addSubtitle(uri) }

      OnViewDestroys { view: VlcPlayerView -> view.release() }
    }
  }
}
