package app.maltese.yuki.vnc

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.viewevent.EventDispatcher
import expo.modules.kotlin.views.ExpoView

@SuppressLint("ViewConstructor")
class YukiVncView(
  context: Context,
  appContext: AppContext,
) : ExpoView(context, appContext), TextureView.SurfaceTextureListener, RfbClientListener {

  private val mainHandler = Handler(Looper.getMainLooper())
  private val renderPaint = Paint(Paint.FILTER_BITMAP_FLAG)
  private val renderLock = Any()

  private val textureView = TextureView(context).apply {
    layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    isOpaque = true
    surfaceTextureListener = this@YukiVncView
  }

  internal val onConnected by EventDispatcher<Map<String, Any>>()
  internal val onResized by EventDispatcher<Map<String, Any>>()
  internal val onDisconnected by EventDispatcher<Map<String, Any>>()
  internal val onError by EventDispatcher<Map<String, Any>>()

  internal var rfbWsUrl: String = ""
  internal var vncPassword: String = ""

  private var activeUrl: String = ""
  private var activePassword: String = ""
  private var client: RfbClient? = null
  @Volatile
  private var surfaceReady = false

  init {
    setBackgroundColor(Color.BLACK)
    addView(textureView)
  }

  fun syncConnectionIfNeeded() {
    val url = rfbWsUrl.trim()
    val pwd = vncPassword
    if (url.isEmpty()) {
      disconnect()
      return
    }
    if (url == activeUrl && pwd == activePassword && client != null) {
      return
    }
    disconnect()
    activeUrl = url
    activePassword = pwd
    val newClient = RfbClient(url, pwd, this)
    client = newClient
    newClient.start()
  }

  fun disconnect() {
    activeUrl = ""
    activePassword = ""
    client?.close("disconnected")
    client = null
  }

  fun sendPointerEvent(x: Int, y: Int, buttonMask: Int) {
    client?.sendPointerEvent(x, y, buttonMask)
  }

  fun sendKeyEvent(keysym: Int, down: Boolean) {
    client?.sendKeyEvent(keysym, down)
  }

  fun requestDesktopSize(width: Int, height: Int) {
    client?.requestDesktopSize(width, height)
  }

  override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
    synchronized(renderLock) {
      surfaceReady = true
    }
    renderLatestFrame()
  }

  override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
    renderLatestFrame()
  }

  override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
    synchronized(renderLock) {
      surfaceReady = false
    }
    return true
  }

  override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

  override fun onConnected(width: Int, height: Int) {
    mainHandler.post {
      onConnected(mapOf("width" to width, "height" to height))
    }
  }

  override fun onResized(width: Int, height: Int) {
    mainHandler.post {
      onResized(mapOf("width" to width, "height" to height))
    }
  }

  override fun onFrameUpdated() {
    renderLatestFrame()
  }

  override fun onDisconnected(reason: String) {
    mainHandler.post {
      onDisconnected(mapOf("reason" to reason))
    }
  }

  override fun onError(message: String) {
    mainHandler.post {
      onError(mapOf("message" to message))
    }
  }

  private fun renderLatestFrame() {
    synchronized(renderLock) {
      if (!surfaceReady || !textureView.isAvailable) return
      val currentClient = client ?: return
      val canvas = try {
        textureView.lockCanvas()
      } catch (_: Exception) {
        null
      } ?: return
      try {
        canvas.drawColor(Color.BLACK)
        currentClient.withFramebuffer { bmp ->
          val src = Rect(0, 0, bmp.width, bmp.height)
          val dst = Rect(0, 0, canvas.width, canvas.height)
          canvas.drawBitmap(bmp, src, dst, renderPaint)
        }
      } finally {
        try {
          textureView.unlockCanvasAndPost(canvas)
        } catch (_: Exception) {
        }
      }
    }
  }

  override fun onDetachedFromWindow() {
    disconnect()
    super.onDetachedFromWindow()
  }
}
