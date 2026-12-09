package app.maltese.yuki.vnc

import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * RFC 6143 §7.2.2 VNC Authentication (DES-ECB with bit-reversed 8-byte key).
 */
internal object VncAuthDes {
  fun encryptChallenge(password: String, challenge: ByteArray): ByteArray {
    require(challenge.size == 16) { "VNC auth challenge must be 16 bytes" }
    val rawKey = ByteArray(8)
    val pwdBytes = password.toByteArray(Charsets.UTF_8)
    val copyLen = minOf(pwdBytes.size, 8)
    for (i in 0 until copyLen) {
      rawKey[i] = reverseBits(pwdBytes[i])
    }
    val keySpec = SecretKeySpec(rawKey, "DES")
    val cipher = Cipher.getInstance("DES/ECB/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, keySpec)
    return cipher.doFinal(challenge)
  }

  internal fun reverseBits(b: Byte): Byte {
    var v = b.toInt() and 0xFF
    var out = 0
    for (i in 0 until 8) {
      out = (out shl 1) or (v and 1)
      v = v ushr 1
    }
    return out.toByte()
  }
}
