package app.maltese.yuki.vnc

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.Inflater
import kotlin.concurrent.withLock

internal interface RfbClientListener {
  fun onConnected(width: Int, height: Int)
  fun onResized(width: Int, height: Int)
  fun onFrameUpdated()
  fun onDisconnected(reason: String)
  fun onError(message: String)
}

/**
 * Pure Kotlin RFC 6143 RFB 3.8 client over WebSocket (binary subprotocol).
 * Supports VncAuth (DES), Tight (Fill/JPEG/Copy/Palette/Gradient), ZRLE,
 * CopyRect, Raw, DesktopSize, and ExtendedDesktopSize (TigerVNC dynamic resize).
 */
internal class RfbClient(
  private val wsUrl: String,
  private val password: String,
  private val listener: RfbClientListener,
) {
  companion object {
    private const val ENC_RAW = 0
    private const val ENC_COPY_RECT = 1
    private const val ENC_TIGHT = 7
    private const val ENC_ZRLE = 16
    private const val ENC_TIGHT_JPEG_QUALITY_6 = -26
    private const val ENC_TIGHT_COMPRESS_LEVEL_6 = -250
    private const val ENC_DESKTOP_SIZE = -223
    private const val ENC_LAST_RECT = -224
    private const val ENC_EXTENDED_DESKTOP_SIZE = -308

    private val sharedHttpClient: OkHttpClient by lazy {
      OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()
    }
  }

  private val stream = BlockingByteStream()
  private val writeLock = Any()
  private val closed = AtomicBoolean(false)
  private val bitmapLock = ReentrantLock()

  @Volatile
  private var webSocket: WebSocket? = null
  private var readerThread: Thread? = null

  private var framebuffer: Bitmap? = null
  private var fbCanvas: Canvas? = null
  @Volatile
  var fbWidth: Int = 0
    private set
  @Volatile
  var fbHeight: Int = 0
    private set

  @Volatile
  private var supportsExtendedDesktopSize = false
  @Volatile
  private var primaryScreenId: Int = 0
  @Volatile
  private var primaryScreenFlags: Int = 0

  private val tightInflaters = Array(4) { Inflater() }
  private val zrleInflater = Inflater()
  private val fillPaint = Paint().apply { style = Paint.Style.FILL }

  fun start() {
    if (closed.get()) return
    val request = Request.Builder()
      .url(wsUrl)
      .header("Sec-WebSocket-Protocol", "binary")
      .build()

    webSocket = sharedHttpClient.newWebSocket(
      request,
      object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
          startReaderLoop()
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
          stream.offer(bytes.toByteArray())
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
          stream.close(IOException(reason.ifEmpty { "closed ($code)" }))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
          stream.close(IOException(reason.ifEmpty { "closed ($code)" }))
          notifyDisconnected(reason.ifEmpty { "closed" })
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
          val msg = t.message ?: response?.message ?: "WebSocket connection failed"
          stream.close(IOException(msg, t))
          if (!closed.getAndSet(true)) {
            listener.onError(msg)
            listener.onDisconnected(msg)
          }
        }
      },
    )
  }

  fun close(reason: String = "client closed") {
    if (!closed.getAndSet(true)) {
      stream.close(IOException(reason))
      try {
        webSocket?.close(1000, reason)
      } catch (_: Exception) {
      }
      webSocket = null
      readerThread?.interrupt()
      readerThread = null
      cleanupResources()
      listener.onDisconnected(reason)
    }
  }

  fun <T> withFramebuffer(block: (Bitmap) -> T): T? {
    return bitmapLock.withLock {
      val bmp = framebuffer
      if (bmp != null && !bmp.isRecycled) {
        block(bmp)
      } else {
        null
      }
    }
  }

  fun sendPointerEvent(x: Int, y: Int, buttonMask: Int) {
    if (closed.get() || fbWidth <= 0 || fbHeight <= 0) return
    val cx = x.coerceIn(0, fbWidth - 1)
    val cy = y.coerceIn(0, fbHeight - 1)
    val msg = byteArrayOf(
      5,
      (buttonMask and 0xFF).toByte(),
      ((cx ushr 8) and 0xFF).toByte(),
      (cx and 0xFF).toByte(),
      ((cy ushr 8) and 0xFF).toByte(),
      (cy and 0xFF).toByte(),
    )
    sendBytes(msg)
  }

  fun sendKeyEvent(keysym: Int, down: Boolean) {
    if (closed.get()) return
    val msg = byteArrayOf(
      4,
      if (down) 1 else 0,
      0,
      0,
      ((keysym ushr 24) and 0xFF).toByte(),
      ((keysym ushr 16) and 0xFF).toByte(),
      ((keysym ushr 8) and 0xFF).toByte(),
      (keysym and 0xFF).toByte(),
    )
    sendBytes(msg)
  }

  fun requestDesktopSize(width: Int, height: Int) {
    if (closed.get() || !supportsExtendedDesktopSize) return
    val w = width.coerceIn(320, 3840)
    val h = height.coerceIn(240, 2160)
    val id = primaryScreenId
    val flags = primaryScreenFlags
    val msg = byteArrayOf(
      251.toByte(), // SetDesktopSize
      0,
      ((w ushr 8) and 0xFF).toByte(),
      (w and 0xFF).toByte(),
      ((h ushr 8) and 0xFF).toByte(),
      (h and 0xFF).toByte(),
      1, // number-of-screens
      0,
      ((id ushr 24) and 0xFF).toByte(),
      ((id ushr 16) and 0xFF).toByte(),
      ((id ushr 8) and 0xFF).toByte(),
      (id and 0xFF).toByte(),
      0, 0, // x-pos
      0, 0, // y-pos
      ((w ushr 8) and 0xFF).toByte(),
      (w and 0xFF).toByte(),
      ((h ushr 8) and 0xFF).toByte(),
      (h and 0xFF).toByte(),
      ((flags ushr 24) and 0xFF).toByte(),
      ((flags ushr 16) and 0xFF).toByte(),
      ((flags ushr 8) and 0xFF).toByte(),
      (flags and 0xFF).toByte(),
    )
    sendBytes(msg)
  }

  private fun sendBytes(data: ByteArray) {
    synchronized(writeLock) {
      if (closed.get()) return
      webSocket?.send(data.toByteString(0, data.size))
    }
  }

  private fun notifyDisconnected(reason: String) {
    if (!closed.getAndSet(true)) {
      cleanupResources()
      listener.onDisconnected(reason)
    }
  }

  private fun cleanupResources() {
    for (inf in tightInflaters) {
      try {
        inf.end()
      } catch (_: Exception) {
      }
    }
    try {
      zrleInflater.end()
    } catch (_: Exception) {
    }
    bitmapLock.withLock {
      framebuffer?.recycle()
      framebuffer = null
      fbCanvas = null
    }
  }

  private fun startReaderLoop() {
    val thread = Thread({
      try {
        runProtocol()
      } catch (e: Exception) {
        if (!closed.get()) {
          val msg = e.message ?: "RFB protocol error"
          listener.onError(msg)
          close(msg)
        }
      }
    }, "yuki-rfb-reader")
    thread.isDaemon = true
    readerThread = thread
    thread.start()
  }

  private fun runProtocol() {
    // 1. ProtocolVersion handshake
    val serverVersion = String(stream.readBytes(12), Charsets.US_ASCII)
    if (!serverVersion.startsWith("RFB ")) {
      throw IOException("Invalid RFB server banner: $serverVersion")
    }
    sendBytes("RFB 003.008\n".toByteArray(Charsets.US_ASCII))

    // 2. Security negotiation (RFB 3.8)
    val secCount = stream.readU8()
    if (secCount == 0) {
      val reasonLen = stream.readU32().toInt().coerceIn(0, 4096)
      val reason = String(stream.readBytes(reasonLen), Charsets.UTF_8)
      throw IOException("VNC server refused connection: $reason")
    }
    val secTypes = stream.readBytes(secCount)
    val hasVncAuth = secTypes.any { (it.toInt() and 0xFF) == 2 }
    val hasNone = secTypes.any { (it.toInt() and 0xFF) == 1 }

    val chosenSec = when {
      hasVncAuth -> 2
      hasNone -> 1
      else -> throw IOException("Unsupported VNC security types")
    }
    sendBytes(byteArrayOf(chosenSec.toByte()))

    if (chosenSec == 2) {
      val challenge = stream.readBytes(16)
      val response = VncAuthDes.encryptChallenge(password, challenge)
      sendBytes(response)
    }

    val secResult = stream.readU32()
    if (secResult != 0L) {
      val reasonLen = stream.readU32().toInt().coerceIn(0, 4096)
      val reason = String(stream.readBytes(reasonLen), Charsets.UTF_8)
      throw IOException("VNC authentication failed: $reason")
    }

    // 3. ClientInit (shared = 1)
    sendBytes(byteArrayOf(1))

    // 4. ServerInit
    val initWidth = stream.readU16()
    val initHeight = stream.readU16()
    stream.skipFully(16) // ServerPixelFormat (we override with SetPixelFormat)
    val nameLen = stream.readU32().toInt().coerceIn(0, 65536)
    stream.skipFully(nameLen)

    allocateFramebuffer(initWidth, initHeight)
    listener.onConnected(initWidth, initHeight)

    // 5. SetPixelFormat: 32bpp, depth 24, little-endian, true-color BGRA -> 0xFFRRGGBB
    sendSetPixelFormat()

    // 6. SetEncodings: Tight + ZRLE + CopyRect + Raw + JPEG Q6 + Resize pseudo-encodings
    sendSetEncodings(
      intArrayOf(
        ENC_TIGHT,
        ENC_ZRLE,
        ENC_COPY_RECT,
        ENC_RAW,
        ENC_TIGHT_JPEG_QUALITY_6,
        ENC_TIGHT_COMPRESS_LEVEL_6,
        ENC_EXTENDED_DESKTOP_SIZE,
        ENC_DESKTOP_SIZE,
        ENC_LAST_RECT,
      ),
    )

    // 7. Request initial full framebuffer
    sendFramebufferUpdateRequest(false, 0, 0, fbWidth, fbHeight)

    // 8. Server-to-client message loop
    while (!closed.get()) {
      when (val msgType = stream.readU8()) {
        0 -> handleFramebufferUpdate()
        1 -> {
          // SetColourMapEntries
          stream.skipFully(1)
          stream.skipFully(2) // firstColor
          val count = stream.readU16()
          stream.skipFully(count * 6)
        }
        2 -> {
          // Bell
        }
        3 -> {
          // ServerCutText (ignored: UTF-8 clipboard handled over /ws/control)
          stream.skipFully(3)
          val textLen = stream.readU32().toInt().coerceAtLeast(0)
          stream.skipFully(textLen)
        }
        else -> throw IOException("Unsupported RFB server message type: $msgType")
      }
    }
  }

  private fun allocateFramebuffer(width: Int, height: Int) {
    val w = width.coerceAtLeast(1)
    val h = height.coerceAtLeast(1)
    bitmapLock.withLock {
      framebuffer?.recycle()
      val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
      bmp.eraseColor(0xFF000000.toInt())
      framebuffer = bmp
      fbCanvas = Canvas(bmp)
      fbWidth = w
      fbHeight = h
    }
  }

  private fun sendSetPixelFormat() {
    val msg = byteArrayOf(
      0, 0, 0, 0, // msgType=0, padding
      32, // bits-per-pixel
      24, // depth
      0, // big-endian = false
      1, // true-colour = true
      0, 255.toByte(), // red-max = 255
      0, 255.toByte(), // green-max = 255
      0, 255.toByte(), // blue-max = 255
      16, // red-shift
      8, // green-shift
      0, // blue-shift
      0, 0, 0, // padding
    )
    sendBytes(msg)
  }

  private fun sendSetEncodings(encodings: IntArray) {
    val buf = ByteArray(4 + encodings.size * 4)
    buf[0] = 2
    buf[1] = 0
    buf[2] = ((encodings.size ushr 8) and 0xFF).toByte()
    buf[3] = (encodings.size and 0xFF).toByte()
    var off = 4
    for (enc in encodings) {
      buf[off++] = ((enc ushr 24) and 0xFF).toByte()
      buf[off++] = ((enc ushr 16) and 0xFF).toByte()
      buf[off++] = ((enc ushr 8) and 0xFF).toByte()
      buf[off++] = (enc and 0xFF).toByte()
    }
    sendBytes(buf)
  }

  private fun sendFramebufferUpdateRequest(
    incremental: Boolean,
    x: Int,
    y: Int,
    w: Int,
    h: Int,
  ) {
    val msg = byteArrayOf(
      3,
      if (incremental) 1 else 0,
      ((x ushr 8) and 0xFF).toByte(),
      (x and 0xFF).toByte(),
      ((y ushr 8) and 0xFF).toByte(),
      (y and 0xFF).toByte(),
      ((w ushr 8) and 0xFF).toByte(),
      (w and 0xFF).toByte(),
      ((h ushr 8) and 0xFF).toByte(),
      (h and 0xFF).toByte(),
    )
    sendBytes(msg)
  }

  private fun handleFramebufferUpdate() {
    stream.skipFully(1) // padding
    val rectCount = stream.readU16()
    var resized = false
    var painted = false

    for (i in 0 until rectCount) {
      val rx = stream.readU16()
      val ry = stream.readU16()
      val rw = stream.readU16()
      val rh = stream.readU16()
      val encoding = stream.readS32()

      when (encoding) {
        ENC_LAST_RECT -> break

        ENC_DESKTOP_SIZE -> {
          if (rw > 0 && rh > 0 && (rw != fbWidth || rh != fbHeight)) {
            allocateFramebuffer(rw, rh)
            listener.onResized(rw, rh)
            resized = true
          }
        }

        ENC_EXTENDED_DESKTOP_SIZE -> {
          supportsExtendedDesktopSize = true
          val numScreens = stream.readU8()
          stream.skipFully(3)
          for (s in 0 until numScreens) {
            val sid = stream.readS32()
            stream.skipFully(8) // x, y, w, h
            val flags = stream.readS32()
            if (s == 0) {
              primaryScreenId = sid
              primaryScreenFlags = flags
            }
          }
          if (rw > 0 && rh > 0 && (rw != fbWidth || rh != fbHeight)) {
            allocateFramebuffer(rw, rh)
            listener.onResized(rw, rh)
            resized = true
          }
        }

        ENC_RAW -> {
          decodeRaw(rx, ry, rw, rh)
          painted = true
        }

        ENC_COPY_RECT -> {
          decodeCopyRect(rx, ry, rw, rh)
          painted = true
        }

        ENC_TIGHT -> {
          decodeTight(rx, ry, rw, rh)
          painted = true
        }

        ENC_ZRLE -> {
          decodeZrle(rx, ry, rw, rh)
          painted = true
        }

        else -> throw IOException("Unsupported RFB rectangle encoding: $encoding")
      }
    }

    if (painted || resized) {
      listener.onFrameUpdated()
    }
    sendFramebufferUpdateRequest(!resized, 0, 0, fbWidth, fbHeight)
  }

  private fun decodeRaw(x: Int, y: Int, w: Int, h: Int) {
    val raw = stream.readBytes(w * h * 4)
    val pixels = IntArray(w * h)
    var src = 0
    for (i in pixels.indices) {
      val b = raw[src++].toInt() and 0xFF
      val g = raw[src++].toInt() and 0xFF
      val r = raw[src++].toInt() and 0xFF
      src++ // padding
      pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    setPixelsSafe(pixels, x, y, w, h)
  }

  private fun decodeCopyRect(dstX: Int, dstY: Int, w: Int, h: Int) {
    val srcX = stream.readU16()
    val srcY = stream.readU16()
    bitmapLock.withLock {
      val bmp = framebuffer ?: return
      val canvas = fbCanvas ?: return
      if (srcX + w > bmp.width || srcY + h > bmp.height || dstX + w > bmp.width || dstY + h > bmp.height) {
        return
      }
      val copy = Bitmap.createBitmap(bmp, srcX, srcY, w, h)
      try {
        canvas.drawBitmap(copy, dstX.toFloat(), dstY.toFloat(), null)
      } finally {
        copy.recycle()
      }
    }
  }

  private fun decodeTight(x: Int, y: Int, w: Int, h: Int) {
    val compControl = stream.readU8()
    for (i in 0 until 4) {
      if ((compControl and (1 shl i)) != 0) {
        tightInflaters[i].reset()
      }
    }

    val subencoding = (compControl ushr 4) and 0x0F
    when {
      subencoding == 0x08 -> {
        // Solid fill (TPIXEL = 3 bytes R, G, B)
        val rgb = stream.readBytes(3)
        val color = (0xFF shl 24) or
          ((rgb[0].toInt() and 0xFF) shl 16) or
          ((rgb[1].toInt() and 0xFF) shl 8) or
          (rgb[2].toInt() and 0xFF)
        bitmapLock.withLock {
          val canvas = fbCanvas ?: return
          fillPaint.color = color
          canvas.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), fillPaint)
        }
      }

      subencoding == 0x09 -> {
        // JPEG
        val jpegLen = readCompactLength()
        val jpegData = stream.readBytes(jpegLen)
        val decoded = BitmapFactory.decodeByteArray(jpegData, 0, jpegData.size)
        if (decoded != null) {
          try {
            bitmapLock.withLock {
              val canvas = fbCanvas ?: return
              canvas.drawBitmap(
                decoded,
                Rect(0, 0, decoded.width, decoded.height),
                Rect(x, y, x + w, y + h),
                null,
              )
            }
          } finally {
            decoded.recycle()
          }
        }
      }

      (subencoding and 0x08) == 0 -> {
        // Basic compression
        val streamId = subencoding and 0x03
        val filterId = if ((subencoding and 0x04) != 0) stream.readU8() else 0
        when (filterId) {
          0 -> {
            // Copy filter (3-byte RGB per pixel)
            val data = readTightData(streamId, w * h * 3)
            val pixels = IntArray(w * h)
            var idx = 0
            for (i in pixels.indices) {
              val r = data[idx++].toInt() and 0xFF
              val g = data[idx++].toInt() and 0xFF
              val b = data[idx++].toInt() and 0xFF
              pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            setPixelsSafe(pixels, x, y, w, h)
          }

          1 -> {
            // Palette filter
            val numColors = stream.readU8() + 1
            val palBytes = stream.readBytes(numColors * 3)
            val palette = IntArray(numColors)
            for (i in 0 until numColors) {
              val r = palBytes[i * 3].toInt() and 0xFF
              val g = palBytes[i * 3 + 1].toInt() and 0xFF
              val b = palBytes[i * 3 + 2].toInt() and 0xFF
              palette[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            val pixels = IntArray(w * h)
            if (numColors <= 2) {
              val rowBytes = (w + 7) / 8
              val data = readTightData(streamId, rowBytes * h)
              var outIdx = 0
              for (row in 0 until h) {
                val rowOff = row * rowBytes
                for (col in 0 until w) {
                  val bit = (data[rowOff + (col ushr 3)].toInt() ushr (7 - (col and 7))) and 1
                  pixels[outIdx++] = palette[bit.coerceIn(0, numColors - 1)]
                }
              }
            } else {
              val data = readTightData(streamId, w * h)
              for (i in pixels.indices) {
                val palIdx = (data[i].toInt() and 0xFF).coerceIn(0, numColors - 1)
                pixels[i] = palette[palIdx]
              }
            }
            setPixelsSafe(pixels, x, y, w, h)
          }

          2 -> {
            // Gradient filter
            val data = readTightData(streamId, w * h * 3)
            val pixels = IntArray(w * h)
            var prevRow = IntArray(w * 3)
            var curRow = IntArray(w * 3)
            var srcIdx = 0
            var dstIdx = 0
            for (row in 0 until h) {
              for (col in 0 until w) {
                val base = col * 3
                for (c in 0 until 3) {
                  val left = if (col > 0) curRow[base - 3 + c] else 0
                  val up = if (row > 0) prevRow[base + c] else 0
                  val upLeft = if (row > 0 && col > 0) prevRow[base - 3 + c] else 0
                  val est = (left + up - upLeft).coerceIn(0, 255)
                  val v = (est + (data[srcIdx++].toInt() and 0xFF)) and 0xFF
                  curRow[base + c] = v
                }
                pixels[dstIdx++] = (0xFF shl 24) or
                  (curRow[base] shl 16) or
                  (curRow[base + 1] shl 8) or
                  curRow[base + 2]
              }
              val tmp = prevRow
              prevRow = curRow
              curRow = tmp
            }
            setPixelsSafe(pixels, x, y, w, h)
          }

          else -> throw IOException("Unsupported Tight filter id: $filterId")
        }
      }

      else -> throw IOException("Unsupported Tight subencoding: $subencoding")
    }
  }

  private fun readCompactLength(): Int {
    val b0 = stream.readU8()
    var len = b0 and 0x7F
    if ((b0 and 0x80) != 0) {
      val b1 = stream.readU8()
      len = len or ((b1 and 0x7F) shl 7)
      if ((b1 and 0x80) != 0) {
        val b2 = stream.readU8()
        len = len or ((b2 and 0xFF) shl 14)
      }
    }
    return len
  }

  private fun readTightData(streamId: Int, uncompressedSize: Int): ByteArray {
    if (uncompressedSize < 12) {
      return stream.readBytes(uncompressedSize)
    }
    val compLen = readCompactLength()
    val compressed = stream.readBytes(compLen)
    return inflateExact(tightInflaters[streamId], compressed, uncompressedSize)
  }

  private fun inflateExact(inflater: Inflater, compressed: ByteArray, expectedLen: Int): ByteArray {
    inflater.setInput(compressed)
    val out = ByteArray(expectedLen)
    var offset = 0
    while (offset < expectedLen) {
      val n = inflater.inflate(out, offset, expectedLen - offset)
      if (n > 0) {
        offset += n
      } else if (inflater.needsInput() || inflater.finished()) {
        break
      }
    }
    return out
  }

  private fun inflateAll(inflater: Inflater, compressed: ByteArray): ByteArray {
    inflater.setInput(compressed)
    val out = ByteArrayOutputStream(compressed.size * 2)
    val buf = ByteArray(16384)
    while (!inflater.needsInput() && !inflater.finished()) {
      val n = inflater.inflate(buf)
      if (n > 0) {
        out.write(buf, 0, n)
      } else {
        break
      }
    }
    return out.toByteArray()
  }

  private fun decodeZrle(x: Int, y: Int, w: Int, h: Int) {
    val compLen = stream.readU32().toInt()
    val compressed = stream.readBytes(compLen)
    val data = inflateAll(zrleInflater, compressed)
    var pos = 0

    fun readByte(): Int = data[pos++].toInt() and 0xFF
    fun readCPixel(): Int {
      val b = readByte()
      val g = readByte()
      val r = readByte()
      return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    var ty = y
    while (ty < y + h) {
      val th = minOf(64, y + h - ty)
      var tx = x
      while (tx < x + w) {
        val tw = minOf(64, x + w - tx)
        val sub = readByte()
        val isRle = (sub and 0x80) != 0
        val palSize = sub and 0x7F
        val pixels = IntArray(tw * th)

        if (!isRle) {
          when {
            palSize == 0 -> {
              for (i in pixels.indices) pixels[i] = readCPixel()
            }
            palSize == 1 -> {
              val solid = readCPixel()
              pixels.fill(solid)
            }
            palSize in 2..16 -> {
              val pal = IntArray(palSize) { readCPixel() }
              val bpp = when {
                palSize == 2 -> 1
                palSize <= 4 -> 2
                else -> 4
              }
              val mask = (1 shl bpp) - 1
              var outIdx = 0
              for (row in 0 until th) {
                var bitsLeft = 0
                var curByte = 0
                for (col in 0 until tw) {
                  if (bitsLeft == 0) {
                    curByte = readByte()
                    bitsLeft = 8
                  }
                  bitsLeft -= bpp
                  val idx = ((curByte ushr bitsLeft) and mask).coerceIn(0, palSize - 1)
                  pixels[outIdx++] = pal[idx]
                }
              }
            }
          }
        } else {
          if (palSize == 0) {
            var outIdx = 0
            while (outIdx < pixels.size) {
              val color = readCPixel()
              var runLen = 1
              var b: Int
              do {
                b = readByte()
                runLen += b
              } while (b == 255)
              val end = minOf(outIdx + runLen, pixels.size)
              pixels.fill(color, outIdx, end)
              outIdx = end
            }
          } else {
            val pal = IntArray(palSize) { readCPixel() }
            var outIdx = 0
            while (outIdx < pixels.size) {
              val rawIdx = readByte()
              val color = pal[(rawIdx and 0x7F).coerceIn(0, palSize - 1)]
              var runLen = 1
              if ((rawIdx and 0x80) != 0) {
                var b: Int
                do {
                  b = readByte()
                  runLen += b
                } while (b == 255)
              }
              val end = minOf(outIdx + runLen, pixels.size)
              pixels.fill(color, outIdx, end)
              outIdx = end
            }
          }
        }
        setPixelsSafe(pixels, tx, ty, tw, th)
        tx += 64
      }
      ty += 64
    }
  }

  private fun setPixelsSafe(pixels: IntArray, x: Int, y: Int, w: Int, h: Int) {
    bitmapLock.withLock {
      val bmp = framebuffer ?: return
      if (x < 0 || y < 0 || x + w > bmp.width || y + h > bmp.height) return
      bmp.setPixels(pixels, 0, w, x, y, w, h)
    }
  }
}
