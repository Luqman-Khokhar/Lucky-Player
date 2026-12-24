package expo.modules.vault.media

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView

/** Fit to the view, pinch or double-tap to zoom, drag to pan. */
@SuppressLint("ViewConstructor", "AppCompatCustomView")
internal class ZoomImageView(context: Context) : ImageView(context) {
  private var zoom = 1f
  private var panX = 0f
  private var panY = 0f

  private val scaling = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
    override fun onScale(detector: ScaleGestureDetector): Boolean {
      zoomTo(zoom * detector.scaleFactor, detector.focusX, detector.focusY)
      return true
    }
  })

  private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
    override fun onDown(event: MotionEvent) = true

    override fun onScroll(first: MotionEvent?, current: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
      panX -= distanceX
      panY -= distanceY
      place()
      return true
    }

    override fun onDoubleTap(event: MotionEvent): Boolean {
      zoomTo(if (zoom > 1f) 1f else DOUBLE_TAP_ZOOM, event.x, event.y)
      return true
    }
  })

  init {
    scaleType = ScaleType.MATRIX
  }

  fun show(drawable: Drawable?) {
    zoom = 1f
    panX = 0f
    panY = 0f
    setImageDrawable(drawable)
    place()
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    place()
  }

  @SuppressLint("ClickableViewAccessibility")
  override fun onTouchEvent(event: MotionEvent): Boolean {
    parent?.requestDisallowInterceptTouchEvent(true)
    scaling.onTouchEvent(event)
    gestures.onTouchEvent(event)
    return true
  }

  /** Zooms about a point, so what is under the fingers stays there. */
  private fun zoomTo(next: Float, x: Float, y: Float) {
    val clamped = next.coerceIn(1f, MAX_ZOOM)
    val factor = clamped / zoom
    val fromX = x - width / 2f
    val fromY = y - height / 2f
    panX = fromX - (fromX - panX) * factor
    panY = fromY - (fromY - panY) * factor
    zoom = clamped
    place()
  }

  private fun place() {
    val image = drawable ?: return
    if (width == 0 || height == 0 || image.intrinsicWidth <= 0 || image.intrinsicHeight <= 0) return
    val bounds = RectF(0f, 0f, image.intrinsicWidth.toFloat(), image.intrinsicHeight.toFloat())
    val scale = minOf(width / bounds.width(), height / bounds.height()) * zoom
    // Pan no further than the edge of the picture.
    val limitX = maxOf(0f, (bounds.width() * scale - width) / 2f)
    val limitY = maxOf(0f, (bounds.height() * scale - height) / 2f)
    panX = panX.coerceIn(-limitX, limitX)
    panY = panY.coerceIn(-limitY, limitY)
    imageMatrix = Matrix().apply {
      setScale(scale, scale)
      postTranslate((width - bounds.width() * scale) / 2f + panX, (height - bounds.height() * scale) / 2f + panY)
    }
  }

  private companion object {
    const val MAX_ZOOM = 8f
    const val DOUBLE_TAP_ZOOM = 2.5f
  }
}
