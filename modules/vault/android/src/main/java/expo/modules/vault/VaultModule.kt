package expo.modules.vault

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import expo.modules.kotlin.Promise
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import expo.modules.vault.crypto.VaultKeys
import expo.modules.vault.media.SecureWindow
import expo.modules.vault.media.VaultImageView
import expo.modules.vault.media.VaultMediaView
import java.util.concurrent.Executors
import javax.crypto.Cipher

class VaultModule : Module() {
  /** Key stretching and file work stay off the main thread and in order. */
  private val worker = Executors.newSingleThreadExecutor()

  private val context get() = requireNotNull(appContext.reactContext)
  private val store by lazy { VaultStore(context) }
  private val files by lazy { VaultFiles(context, store) { sendEvent("onProgress", it) } }

  private var pendingFiles: Promise? = null
  private var pendingFolder: Promise? = null

  private fun openPicker(intents: List<Intent>, requestCode: Int, promise: Promise, pending: (Promise?) -> Unit) {
    val activity = appContext.currentActivity
      ?: return promise.reject("ERR_NO_ACTIVITY", "The app is not in the foreground", null)
    VaultSession.expectDialog()
    pending(promise)
    val launched = intents.any { intent ->
      try {
        activity.startActivityForResult(intent, requestCode)
        true
      } catch (_: ActivityNotFoundException) {
        false
      }
    }
    if (!launched) {
      pending(null)
      VaultSession.dialogClosed()
      promise.reject("ERR_NO_PICKER", "This phone has no file picker", null)
    }
  }

  /** A transfer keeps the screen on, so the phone does not sleep and lock the vault halfway. */
  private fun <T> transfer(block: () -> T): T {
    keepScreenOn(true)
    VaultSession.setWorking(true)
    try {
      return block()
    } finally {
      VaultSession.setWorking(false)
      keepScreenOn(false)
    }
  }

  private fun keepScreenOn(on: Boolean) {
    val activity = appContext.currentActivity ?: return
    activity.runOnUiThread {
      if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
  }

  private val screenOff = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = VaultSession.lock()
  }

  private fun guard(promise: Promise, block: () -> Unit) {
    worker.execute {
      try {
        if (Build.VERSION.SDK_INT < MIN_SDK) throw VaultException("ERR_UNSUPPORTED", "The vault needs Android 8 or newer")
        block()
      } catch (e: VaultException) {
        promise.reject(e.code, e.message, null)
      } catch (_: Exception) {
        // The cause is left out: file errors carry paths.
        promise.reject("ERR_VAULT", "The vault could not do that", null)
      }
    }
  }

  private fun run(promise: Promise, block: () -> Any?) = guard(promise) { promise.resolve(block()) }

  /** What an unlock screen needs after an attempt. */
  private fun attempt(ok: Boolean) = mapOf("ok" to ok, "lockoutMs" to store.lockoutMs())

  /** Shows the fingerprint prompt, then hands the authorized cipher back to the worker. */
  private fun authorize(promise: Promise, title: String, cipher: Cipher, use: (Cipher) -> Any?) {
    val activity = appContext.currentActivity as? FragmentActivity
      ?: throw VaultException("ERR_NO_ACTIVITY", "The app is not in the foreground")
    // Some phones pause the app behind the prompt; that must not count as leaving it.
    VaultSession.expectDialog()
    activity.runOnUiThread {
      try {
        // The prompt silently does nothing once the app is on its way out, which would leave the promise open.
        if (activity.supportFragmentManager.isStateSaved) {
          VaultSession.dialogClosed()
          promise.reject("ERR_CANCELLED", "Cancelled", null)
          return@runOnUiThread
        }
        Biometrics.prompt(
          activity,
          title,
          cipher,
          onSuccess = { authorized ->
            // Closed only after use: the app may not have resumed from behind the prompt yet.
            run(promise) { use(authorized).also { VaultSession.dialogClosed() } }
          },
          onError = { error ->
            VaultSession.dialogClosed()
            promise.reject(error.code, error.message, null)
          }
        )
      } catch (_: Exception) {
        VaultSession.dialogClosed()
        promise.reject("ERR_BIOMETRIC", Biometrics.failed().message, null)
      }
    }
  }

  override fun definition() = ModuleDefinition {
    Name("Vault")

    Events("onLock", "onProgress")

    OnCreate {
      VaultSession.onLock = { sendEvent("onLock", emptyMap<String, Any>()) }
      // Covers the screen going off while a system picker holds the background lock back.
      context.registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    OnDestroy {
      VaultSession.onLock = null
      runCatching { context.unregisterReceiver(screenOff) }
      VaultSession.lock()
    }

    OnActivityEntersBackground {
      VaultSession.enteredBackground()
    }

    OnActivityEntersForeground {
      VaultSession.enteredForeground()
      SecureWindow.reapply(appContext.currentActivity)
    }

    View(VaultImageView::class) {
      Events("onState")
      Prop("fileId") { view: VaultImageView, id: String? -> view.fileId = id }
      OnViewDidUpdateProps { view: VaultImageView -> view.start() }
      OnViewDestroys { view: VaultImageView -> view.dispose() }
    }

    View(VaultMediaView::class) {
      Events("onState", "onProgress")
      Prop("fileId") { view: VaultMediaView, id: String? -> view.fileId = id }
      OnViewDidUpdateProps { view: VaultMediaView -> view.start() }
      OnViewDestroys { view: VaultMediaView -> view.dispose() }
      AsyncFunction("play") { view: VaultMediaView -> view.play() }
      AsyncFunction("pause") { view: VaultMediaView -> view.pause() }
      AsyncFunction("seekTo") { view: VaultMediaView, ms: Double -> view.seekTo(ms.toLong()) }
    }

    AsyncFunction("getStatus") { promise: Promise ->
      run(promise) {
        val unlocked = VaultSession.checkExpiry()
        store.status() + ("unlocked" to unlocked)
      }
    }

    AsyncFunction("generateRecoveryCode") { promise: Promise ->
      run(promise) { VaultKeys.newRecoveryCode() }
    }

    AsyncFunction("create") { secret: String, recoveryCode: String?, promise: Promise ->
      run(promise) { store.create(secret, recoveryCode) }
    }

    AsyncFunction("unlock") { secret: String, promise: Promise ->
      run(promise) { attempt(store.unlock(secret)) }
    }

    AsyncFunction("recover") { recoveryCode: String, nextSecret: String, promise: Promise ->
      run(promise) { attempt(store.recover(recoveryCode, nextSecret)) }
    }

    AsyncFunction("changeSecret") { current: String, next: String, promise: Promise ->
      run(promise) {
        VaultSession.requireUnlocked()
        attempt(store.changeSecret(current, next))
      }
    }

    AsyncFunction("enableBiometric") { secret: String, promise: Promise ->
      guard(promise) {
        if (!store.verifySecret(secret)) {
          promise.resolve(attempt(false))
          return@guard
        }
        authorize(promise, "Turn on fingerprint unlock", store.biometricEncryptCipher()) { cipher ->
          store.saveBiometric(cipher)
          attempt(true)
        }
      }
    }

    AsyncFunction("unlockBiometric") { promise: Promise ->
      guard(promise) {
        authorize(promise, "Unlock vault", store.biometricDecryptCipher()) { cipher -> store.unlockWithBiometric(cipher) }
      }
    }

    AsyncFunction("disableBiometric") { promise: Promise ->
      run(promise) { store.disableBiometric() }
    }

    AsyncFunction("setAutoLock") { seconds: Int, promise: Promise ->
      run(promise) { store.setTimeout(seconds) }
    }

    AsyncFunction("reset") { promise: Promise ->
      run(promise) { store.reset() }
    }

    AsyncFunction("listFiles") { promise: Promise ->
      run(promise) { files.list() }
    }

    AsyncFunction("pickFiles") { promise: Promise ->
      openPicker(VaultFiles.pickFilesIntents(), PICK_FILES, promise) { pendingFiles = it }
    }

    AsyncFunction("importFiles") { uris: List<String>, promise: Promise ->
      run(promise) { transfer { files.import(uris) } }
    }

    AsyncFunction("pickExportFolder") { promise: Promise ->
      openPicker(VaultFiles.pickFolderIntents(), PICK_FOLDER, promise) { pendingFolder = it }
    }

    AsyncFunction("exportFiles") { ids: List<String>, folder: String, promise: Promise ->
      run(promise) { transfer { files.export(ids, Uri.parse(folder)) } }
    }

    AsyncFunction("removeFiles") { ids: List<String>, promise: Promise ->
      run(promise) { transfer { files.remove(ids) } }
    }

    AsyncFunction("deleteFiles") { ids: List<String>, promise: Promise ->
      run(promise) { files.delete(ids) }
    }

    AsyncFunction("findOriginals") { uris: List<String>, promise: Promise ->
      run(promise) { files.originals(uris) }
    }

    AsyncFunction("stillPresent") { uris: List<String>, promise: Promise ->
      run(promise) { files.stillPresent(uris) }
    }

    /** Sync, so it gets through while a transfer holds the worker. */
    Function("cancelTransfer") {
      files.cancelRequested = true
    }

    Function("expectSystemDialog") {
      VaultSession.expectDialog()
    }

    Function("systemDialogClosed") {
      VaultSession.dialogClosed()
    }

    OnActivityResult { _, (requestCode, resultCode, intent) ->
      val ok = resultCode == Activity.RESULT_OK && intent != null
      when (requestCode) {
        PICK_FILES -> pendingFiles?.let { promise ->
          pendingFiles = null
          val clip = intent?.clipData
          val uris = when {
            !ok -> emptyList()
            clip != null -> List(clip.itemCount) { clip.getItemAt(it).uri }
            else -> listOfNotNull(intent?.data)
          }
          run(promise) { uris.map { it.toString() } }
        }
        PICK_FOLDER -> pendingFolder?.let { promise ->
          pendingFolder = null
          promise.resolve(if (ok) intent?.data?.toString() else null)
        }
      }
    }

    Function("lock") {
      VaultSession.lock()
    }

    Function("touch") {
      VaultSession.touch()
    }

    /** Blocks screenshots and the recents preview while at least one vault screen exists. */
    AsyncFunction("setSecure") { secure: Boolean ->
      appContext.currentActivity?.let { if (secure) SecureWindow.acquire(it) else SecureWindow.release(it) }
      Unit
    }
  }

  private companion object {
    const val MIN_SDK = Build.VERSION_CODES.O
    const val PICK_FILES = 7330
    const val PICK_FOLDER = 7331
  }
}
