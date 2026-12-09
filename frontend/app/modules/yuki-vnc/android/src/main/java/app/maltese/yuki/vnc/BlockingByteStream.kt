package app.maltese.yuki.vnc

import java.io.EOFException
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Thread-safe blocking byte queue bridging asynchronous WebSocket binary frames
 * to synchronous RFC 6143 RFB stream reads.
 */
internal class BlockingByteStream {
  private val lock = ReentrantLock()
  private val notEmpty = lock.newCondition()
  private val chunks = ArrayDeque<ByteArray>()
  private var headOffset = 0
  private var closed = false
  private var closeError: IOException? = null

  fun offer(bytes: ByteArray) {
    if (bytes.isEmpty()) return
    lock.withLock {
      if (closed) return
      chunks.addLast(bytes)
      notEmpty.signalAll()
    }
  }

  fun close(error: IOException? = null) {
    lock.withLock {
      if (!closed) {
        closed = true
        closeError = error
        notEmpty.signalAll()
      }
    }
  }

  fun readFully(dst: ByteArray, offset: Int = 0, length: Int = dst.size) {
    var written = 0
    lock.withLock {
      while (written < length) {
        while (chunks.isEmpty()) {
          if (closed) {
            throw closeError ?: EOFException("RFB stream closed")
          }
          try {
            notEmpty.await()
          } catch (ie: InterruptedException) {
            Thread.currentThread().interrupt()
            throw EOFException("RFB stream interrupted")
          }
        }
        val head = chunks.first()
        val avail = head.size - headOffset
        val toCopy = minOf(avail, length - written)
        System.arraycopy(head, headOffset, dst, offset + written, toCopy)
        written += toCopy
        headOffset += toCopy
        if (headOffset >= head.size) {
          chunks.removeFirst()
          headOffset = 0
        }
      }
    }
  }

  fun readBytes(count: Int): ByteArray {
    if (count == 0) return ByteArray(0)
    val buf = ByteArray(count)
    readFully(buf, 0, count)
    return buf
  }

  fun skipFully(count: Int) {
    if (count <= 0) return
    var remaining = count
    val scratch = ByteArray(minOf(count, 4096))
    while (remaining > 0) {
      val step = minOf(remaining, scratch.size)
      readFully(scratch, 0, step)
      remaining -= step
    }
  }

  fun readU8(): Int {
    val b = ByteArray(1)
    readFully(b, 0, 1)
    return b[0].toInt() and 0xFF
  }

  fun readU16(): Int {
    val b = ByteArray(2)
    readFully(b, 0, 2)
    return ((b[0].toInt() and 0xFF) shl 8) or (b[1].toInt() and 0xFF)
  }

  fun readS32(): Int {
    val b = ByteArray(4)
    readFully(b, 0, 4)
    return ((b[0].toInt() and 0xFF) shl 24) or
      ((b[1].toInt() and 0xFF) shl 16) or
      ((b[2].toInt() and 0xFF) shl 8) or
      (b[3].toInt() and 0xFF)
  }

  fun readU32(): Long = readS32().toLong() and 0xFFFFFFFFL
}
