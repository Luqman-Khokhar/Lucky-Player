package expo.modules.vault.media

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.WindowManager

/** FLAG_SECURE for as long as anything of the vault exists: black in recent apps, no screenshots or screen capture. */
object SecureWindow {
  /** Outlasts a screen transition, so what is still animating out stays covered. */
  private const val CLEAR_DELAY_MS = 600L

  private val handler = Handler(Looper.getMainLooper())
  private var holders = 0

  fun acquire(activity: Activity) {
    handler.post {
      holders++
      activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
  }

  fun release(activity: Activity) {
    handler.post {
      holders = (holders - 1).coerceAtLeast(0)
      handler.postDelayed({
        if (holders == 0) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
      }, CLEAR_DELAY_MS)
    }
  }

  /** The activity may have been recreated while the vault was open. */
  fun reapply(activity: Activity?) {
    handler.post {
      if (holders > 0) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
  }
}
