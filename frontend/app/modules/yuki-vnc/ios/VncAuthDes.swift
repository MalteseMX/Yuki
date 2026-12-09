import Foundation
import CommonCrypto

/// RFC 6143 §7.2.2 VNC Authentication (DES-ECB with bit-reversed 8-byte key).
enum VncAuthDes {
  static func encryptChallenge(password: String, challenge: [UInt8]) throws -> [UInt8] {
    guard challenge.count == 16 else {
      throw NSError(domain: "YukiVnc", code: -1, userInfo: [NSLocalizedDescriptionKey: "VNC challenge must be 16 bytes"])
    }
    var rawKey = [UInt8](repeating: 0, count: 8)
    let pwdBytes = Array(password.utf8)
    for i in 0..<min(pwdBytes.count, 8) {
      rawKey[i] = reverseBits(pwdBytes[i])
    }

    var out = [UInt8](repeating: 0, count: 16)
    var outMoved: Int = 0
    let status = CCCrypt(
      CCOperation(kCCEncrypt),
      CCAlgorithm(kCCAlgorithmDES),
      CCOptions(kCCOptionECBMode),
      rawKey,
      kCCKeySizeDES,
      nil,
      challenge,
      challenge.count,
      &out,
      out.count,
      &outMoved
    )
    guard status == kCCSuccess, outMoved == 16 else {
      throw NSError(domain: "YukiVnc", code: Int(status), userInfo: [NSLocalizedDescriptionKey: "DES encryption failed"])
    }
    return out
  }

  private static func reverseBits(_ b: UInt8) -> UInt8 {
    var v = b
    var out: UInt8 = 0
    for _ in 0..<8 {
      out = (out << 1) | (v & 1)
      v >>= 1
    }
    return out
  }
}
