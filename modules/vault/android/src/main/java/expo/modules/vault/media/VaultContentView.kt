package expo.modules.vault.media

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import expo.modules.vault.VaultSession
import expo.modules.vault.VaultStore
import expo.modules.vault.storage.VaultReader
import expo.modules.vault.storage.VaultRepository

/**
 * A native view showing one vault file. It opens only while the app is in front and the vault unlocked, and is
 * disposed of for good when either stops being true or the view leaves the window. JS mounts a new one to reopen.
 */
abstract class VaultContentView(context: Context, appContext: AppContext) : ExpoView(context, appContext) {
  override val shouldUseAndroidLayout = true

  var fileId: String? = null
  protected val mainHandler = Handler(Looper.getMainLooper())
  @Volatile
  protected var disposed = false
    private set
  private var started = false
  private var activity: Activity? = null

  private val onLock: () -> Unit = { mainHandler.post { dispose() } }

  private val lifecycle = object : Application.ActivityLifecycleCallbacks {
    override fun onActivityPaused(pausedActivity: Activity) {
      if (pausedActivity === activity) dispose()
    }

    override fun onActivityCreated(createdActivity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(startedActivity: Activity) = Unit
    override fun onActivityResumed(resumedActivity: Activity) = Unit
    override fun onActivityStopped(stoppedActivity: Activity) = Unit
    override fun onActivitySaveInstanceState(savedActivity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(destroyedActivity: Activity) = Unit
  }

  /** Main thread. Does nothing until the view is in a window and has a file. */
  fun start() {
    val id = fileId ?: return
    if (started || disposed || !isAttachedToWindow) return
    val host = appContext.currentActivity ?: return
    val front = (host as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true
    if (!front || !VaultSession.isOpen) return
    started = true
    activity = host
    SecureWindow.acquire(host)
    host.application.registerActivityLifecycleCallbacks(lifecycle)
    VaultSession.addLockListener(onLock)
    open(host, id)
  }

  fun dispose() {
    if (disposed) return
    disposed = true
    mainHandler.removeCallbacksAndMessages(null)
    val host = activity
    if (host != null) {
      host.application.unregisterActivityLifecycleCallbacks(lifecycle)
      VaultSession.removeLockListener(onLock)
    }
    close()
    host?.let { SecureWindow.release(it) }
    activity = null
  }

  protected abstract fun open(activity: Activity, id: String)

  /** Main thread, once. Also runs for a view that never opened. */
  protected abstract fun close()

  /** Call off the main thread. */
  protected fun openReader(id: String): VaultReader {
    val key = VaultSession.copyKey()
    try {
      return VaultRepository(VaultStore(context.applicationContext).dir, key).openReader(id)
    } finally {
      key.fill(0)
    }
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    start()
  }

  override fun onDetachedFromWindow() {
    dispose()
    super.onDetachedFromWindow()
  }

  // Touching the content counts as using the vault.
  override fun dispatchTouchEvent(event: MotionEvent): Boolean {
    VaultSession.touch()
    return super.dispatchTouchEvent(event)
  }

  // React Native sizes this view but never measures native children.
  override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
    val width = r - l
    val height = b - t
    for (index in 0 until childCount) {
      val child = getChildAt(index)
      child.measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
      )
      child.layout(0, 0, width, height)
    }
  }
}
