import Foundation
import UIKit
import CoreGraphics
import zlib

protocol RfbClientDelegate: AnyObject {
  func rfbDidConnect(width: Int, height: Int)
  func rfbDidResize(width: Int, height: Int)
  func rfbDidUpdateFrame(_ image: CGImage)
  func rfbDidDisconnect(reason: String)
  func rfbDidError(message: String)
}

private final class BlockingByteQueue {
  private let cond = NSCondition()
  private var chunks: [[UInt8]] = []
  private var headIndex = 0
  private var headOffset = 0
  private var closed = false
  private var closeReason: String?

  func offer(_ data: Data) {
    if data.isEmpty { return }
    let bytes = [UInt8](data)
    cond.lock()
    if !closed {
      chunks.append(bytes)
      cond.broadcast()
    }
    cond.unlock()
  }

  func close(reason: String) {
    cond.lock()
    if !closed {
      closed = true
      closeReason = reason
      cond.broadcast()
    }
    cond.unlock()
  }

  func readBytes(_ count: Int) throws -> [UInt8] {
    if count == 0 { return [] }
    var out = [UInt8](repeating: 0, count: count)
    var written = 0
    cond.lock()
    defer { cond.unlock() }
    while written < count {
      while headIndex >= chunks.count {
        if closed {
          throw NSError(
            domain: "YukiVnc",
            code: -2,
            userInfo: [NSLocalizedDescriptionKey: closeReason ?? "RFB stream closed"]
          )
        }
        cond.wait()
      }
      let chunk = chunks[headIndex]
      let avail = chunk.count - headOffset
      let toCopy = min(avail, count - written)
      out.replaceSubrange(written..<(written + toCopy), with: chunk[headOffset..<(headOffset + toCopy)])
      written += toCopy
      headOffset += toCopy
      if headOffset >= chunk.count {
        headIndex += 1
        headOffset = 0
        if headIndex > 32 {
          chunks.removeFirst(headIndex)
          headIndex = 0
        }
      }
    }
    return out
  }

  func skip(_ count: Int) throws {
    if count > 0 {
      _ = try readBytes(count)
    }
  }

  func readU8() throws -> Int {
    Int((try readBytes(1))[0])
  }

  func readU16() throws -> Int {
    let b = try readBytes(2)
    return (Int(b[0]) << 8) | Int(b[1])
  }

  func readS32() throws -> Int32 {
    let b = try readBytes(4)
    let u = (UInt32(b[0]) << 24) | (UInt32(b[1]) << 16) | (UInt32(b[2]) << 8) | UInt32(b[3])
    return Int32(bitPattern: u)
  }

  func readU32() throws -> UInt32 {
    let b = try readBytes(4)
    return (UInt32(b[0]) << 24) | (UInt32(b[1]) << 16) | (UInt32(b[2]) << 8) | UInt32(b[3])
  }
}

private final class ZlibStream {
  private var stream = z_stream()
  private var initialized = false

  init() {
    if inflateInit_(&stream, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size)) == Z_OK {
      initialized = true
    }
  }

  deinit {
    if initialized {
      inflateEnd(&stream)
    }
  }

  func reset() {
    if initialized {
      inflateReset(&stream)
    }
  }

  func inflateBytes(_ input: [UInt8], expectedSize: Int? = nil) -> [UInt8] {
    guard initialized, !input.isEmpty else { return [] }
    var output = [UInt8]()
    if let exp = expectedSize {
      output.reserveCapacity(exp)
    }
    var buf = [UInt8](repeating: 0, count: 16384)
    input.withUnsafeBufferPointer { inPtr in
      stream.next_in = UnsafeMutablePointer(mutating: inPtr.baseAddress)
      stream.avail_in = uInt(input.count)
      while stream.avail_in > 0 {
        let produced: Int = buf.withUnsafeMutableBufferPointer { outPtr in
          stream.next_out = outPtr.baseAddress
          stream.avail_out = uInt(outPtr.count)
          let rc = inflate(&stream, Z_SYNC_FLUSH)
          let have = outPtr.count - Int(stream.avail_out)
          if rc == Z_STREAM_ERROR || rc == Z_DATA_ERROR || rc == Z_MEM_ERROR {
            return -1
          }
          return have
        }
        if produced < 0 { break }
        if produced > 0 {
          output.append(contentsOf: buf[0..<produced])
        } else {
          break
        }
        if let exp = expectedSize, output.count >= exp {
          break
        }
      }
    }
    return output
  }
}

final class RfbClient: NSObject, URLSessionWebSocketDelegate {
  private static let encRaw: Int32 = 0
  private static let encCopyRect: Int32 = 1
  private static let encTight: Int32 = 7
  private static let encZrle: Int32 = 16
  private static let encTightJpegQ6: Int32 = -26
  private static let encTightComp6: Int32 = -250
  private static let encDesktopSize: Int32 = -223
  private static let encLastRect: Int32 = -224
  private static let encExtendedDesktopSize: Int32 = -308

  private let wsUrl: String
  private let password: String
  private weak var delegate: RfbClientDelegate?

  private let queue = BlockingByteQueue()
  private let stateLock = NSLock()
  private var closed = false
  private var session: URLSession?
  private var wsTask: URLSessionWebSocketTask?
  private var readerThread: Thread?

  // BGRA32 framebuffer backing buffer (byteOrder32Little | premultipliedFirst)
  private var fbBytes: [UInt8] = []
  private var fbWidth = 0
  private var fbHeight = 0

  private var supportsExtendedDesktopSize = false
  private var primaryScreenId: Int32 = 0
  private var primaryScreenFlags: Int32 = 0

  private let tightStreams = [ZlibStream(), ZlibStream(), ZlibStream(), ZlibStream()]
  private let zrleStream = ZlibStream()

  init(wsUrl: String, password: String, delegate: RfbClientDelegate) {
    self.wsUrl = wsUrl
    self.password = password
    self.delegate = delegate
    super.init()
  }

  func start() {
    guard let url = URL(string: wsUrl) else {
      delegate?.rfbDidError(message: "Invalid RFB WebSocket URL")
      return
    }
    var req = URLRequest(url: url)
    req.setValue("binary", forHTTPHeaderField: "Sec-WebSocket-Protocol")
    let cfg = URLSessionConfiguration.default
    let sess = URLSession(configuration: cfg, delegate: self, delegateQueue: nil)
    let task = sess.webSocketTask(with: req)
    session = sess
    wsTask = task
    task.resume()
    receiveLoop()
  }

  func close(reason: String = "client closed") {
    stateLock.lock()
    if closed {
      stateLock.unlock()
      return
    }
    closed = true
    stateLock.unlock()

    queue.close(reason: reason)
    wsTask?.cancel(with: .normalClosure, reason: reason.data(using: .utf8))
    wsTask = nil
    session?.invalidateAndCancel()
    session = nil
    delegate?.rfbDidDisconnect(reason: reason)
  }

  func sendPointerEvent(x: Int, y: Int, buttonMask: Int) {
    guard fbWidth > 0, fbHeight > 0 else { return }
    let cx = max(0, min(x, fbWidth - 1))
    let cy = max(0, min(y, fbHeight - 1))
    let msg: [UInt8] = [
      5,
      UInt8(buttonMask & 0xFF),
      UInt8((cx >> 8) & 0xFF),
      UInt8(cx & 0xFF),
      UInt8((cy >> 8) & 0xFF),
      UInt8(cy & 0xFF)
    ]
    sendBytes(msg)
  }

  func sendKeyEvent(keysym: Int, down: Bool) {
    let ks = UInt32(bitPattern: Int32(truncatingIfNeeded: keysym))
    let msg: [UInt8] = [
      4,
      down ? 1 : 0,
      0, 0,
      UInt8((ks >> 24) & 0xFF),
      UInt8((ks >> 16) & 0xFF),
      UInt8((ks >> 8) & 0xFF),
      UInt8(ks & 0xFF)
    ]
    sendBytes(msg)
  }

  func requestDesktopSize(width: Int, height: Int) {
    guard supportsExtendedDesktopSize else { return }
    let w = max(320, min(width, 3840))
    let h = max(240, min(height, 2160))
    let sid = UInt32(bitPattern: primaryScreenId)
    let flags = UInt32(bitPattern: primaryScreenFlags)
    let msg: [UInt8] = [
      251, 0,
      UInt8((w >> 8) & 0xFF), UInt8(w & 0xFF),
      UInt8((h >> 8) & 0xFF), UInt8(h & 0xFF),
      1, 0,
      UInt8((sid >> 24) & 0xFF), UInt8((sid >> 16) & 0xFF), UInt8((sid >> 8) & 0xFF), UInt8(sid & 0xFF),
      0, 0, 0, 0,
      UInt8((w >> 8) & 0xFF), UInt8(w & 0xFF),
      UInt8((h >> 8) & 0xFF), UInt8(h & 0xFF),
      UInt8((flags >> 24) & 0xFF), UInt8((flags >> 16) & 0xFF), UInt8((flags >> 8) & 0xFF), UInt8(flags & 0xFF)
    ]
    sendBytes(msg)
  }

  private func sendBytes(_ bytes: [UInt8]) {
    wsTask?.send(.data(Data(bytes))) { _ in }
  }

  private func receiveLoop() {
    wsTask?.receive { [weak self] result in
      guard let self = self else { return }
      switch result {
      case .success(let message):
        switch message {
        case .data(let data):
          self.queue.offer(data)
        case .string(let text):
          if let data = text.data(using: .utf8) {
            self.queue.offer(data)
          }
        @unknown default:
          break
        }
        self.receiveLoop()
      case .failure(let error):
        let msg = error.localizedDescription
        self.delegate?.rfbDidError(message: msg)
        self.close(reason: msg)
      }
    }
  }

  func urlSession(_ session: URLSession, webSocketTask: URLSessionWebSocketTask, didOpenWithProtocol protocol: String?) {
    let thread = Thread { [weak self] in
      guard let self = self else { return }
      do {
        try self.runProtocol()
      } catch {
        let msg = error.localizedDescription
        self.delegate?.rfbDidError(message: msg)
        self.close(reason: msg)
      }
    }
    thread.name = "yuki-rfb-reader"
    readerThread = thread
    thread.start()
  }

  private func runProtocol() throws {
    let banner = try queue.readBytes(12)
    guard let verStr = String(bytes: banner, encoding: .ascii), verStr.hasPrefix("RFB ") else {
      throw NSError(domain: "YukiVnc", code: -3, userInfo: [NSLocalizedDescriptionKey: "Invalid RFB server banner"])
    }
    sendBytes(Array("RFB 003.008\n".utf8))

    let secCount = try queue.readU8()
    if secCount == 0 {
      let reasonLen = Int(min(try queue.readU32(), 4096))
      let reason = String(bytes: try queue.readBytes(reasonLen), encoding: .utf8) ?? "Refused"
      throw NSError(domain: "YukiVnc", code: -4, userInfo: [NSLocalizedDescriptionKey: reason])
    }
    let secTypes = try queue.readBytes(secCount)
    let chosen: UInt8
    if secTypes.contains(2) {
      chosen = 2
    } else if secTypes.contains(1) {
      chosen = 1
    } else {
      throw NSError(domain: "YukiVnc", code: -5, userInfo: [NSLocalizedDescriptionKey: "Unsupported VNC security type"])
    }
    sendBytes([chosen])

    if chosen == 2 {
      let challenge = try queue.readBytes(16)
      let response = try VncAuthDes.encryptChallenge(password: password, challenge: challenge)
      sendBytes(response)
    }

    let secResult = try queue.readU32()
    if secResult != 0 {
      let reasonLen = Int(min(try queue.readU32(), 4096))
      let reason = String(bytes: try queue.readBytes(reasonLen), encoding: .utf8) ?? "Auth failed"
      throw NSError(domain: "YukiVnc", code: -6, userInfo: [NSLocalizedDescriptionKey: reason])
    }

    sendBytes([1]) // ClientInit shared=true

    let w = try queue.readU16()
    let h = try queue.readU16()
    try queue.skip(16)
    let nameLen = Int(min(try queue.readU32(), 65536))
    try queue.skip(nameLen)

    allocateFramebuffer(width: w, height: h)
    delegate?.rfbDidConnect(width: w, height: h)

    sendSetPixelFormat()
    sendSetEncodings([
      Self.encTight,
      Self.encZrle,
      Self.encCopyRect,
      Self.encRaw,
      Self.encTightJpegQ6,
      Self.encTightComp6,
      Self.encExtendedDesktopSize,
      Self.encDesktopSize,
      Self.encLastRect
    ])
    sendFramebufferUpdateRequest(incremental: false, x: 0, y: 0, w: fbWidth, h: fbHeight)

    while true {
      let msgType = try queue.readU8()
      switch msgType {
      case 0:
        try handleFramebufferUpdate()
      case 1:
        try queue.skip(3)
        let cnt = try queue.readU16()
        try queue.skip(cnt * 6)
      case 2:
        break
      case 3:
        try queue.skip(3)
        let len = Int(try queue.readU32())
        try queue.skip(len)
      default:
        throw NSError(domain: "YukiVnc", code: -7, userInfo: [NSLocalizedDescriptionKey: "Unsupported RFB msg \(msgType)"])
      }
    }
  }

  private func allocateFramebuffer(width: Int, height: Int) {
    fbWidth = max(1, width)
    fbHeight = max(1, height)
    fbBytes = [UInt8](repeating: 0, count: fbWidth * fbHeight * 4)
    for i in stride(from: 3, to: fbBytes.count, by: 4) {
      fbBytes[i] = 255
    }
  }

  private func sendSetPixelFormat() {
    sendBytes([
      0, 0, 0, 0,
      32, 24, 0, 1,
      0, 255, 0, 255, 0, 255,
      16, 8, 0,
      0, 0, 0
    ])
  }

  private func sendSetEncodings(_ encodings: [Int32]) {
    var buf = [UInt8](repeating: 0, count: 4 + encodings.count * 4)
    buf[0] = 2
    buf[2] = UInt8((encodings.count >> 8) & 0xFF)
    buf[3] = UInt8(encodings.count & 0xFF)
    var off = 4
    for enc in encodings {
      let u = UInt32(bitPattern: enc)
      buf[off] = UInt8((u >> 24) & 0xFF)
      buf[off + 1] = UInt8((u >> 16) & 0xFF)
      buf[off + 2] = UInt8((u >> 8) & 0xFF)
      buf[off + 3] = UInt8(u & 0xFF)
      off += 4
    }
    sendBytes(buf)
  }

  private func sendFramebufferUpdateRequest(incremental: Bool, x: Int, y: Int, w: Int, h: Int) {
    sendBytes([
      3,
      incremental ? 1 : 0,
      UInt8((x >> 8) & 0xFF), UInt8(x & 0xFF),
      UInt8((y >> 8) & 0xFF), UInt8(y & 0xFF),
      UInt8((w >> 8) & 0xFF), UInt8(w & 0xFF),
      UInt8((h >> 8) & 0xFF), UInt8(h & 0xFF)
    ])
  }

  private func handleFramebufferUpdate() throws {
    try queue.skip(1)
    let count = try queue.readU16()
    var resized = false
    var painted = false

    for _ in 0..<count {
      let rx = try queue.readU16()
      let ry = try queue.readU16()
      let rw = try queue.readU16()
      let rh = try queue.readU16()
      let enc = try queue.readS32()

      switch enc {
      case Self.encLastRect:
        break
      case Self.encDesktopSize:
        if rw > 0, rh > 0, (rw != fbWidth || rh != fbHeight) {
          allocateFramebuffer(width: rw, height: rh)
          delegate?.rfbDidResize(width: rw, height: rh)
          resized = true
        }
      case Self.encExtendedDesktopSize:
        supportsExtendedDesktopSize = true
        let numScreens = try queue.readU8()
        try queue.skip(3)
        for s in 0..<numScreens {
          let sid = try queue.readS32()
          try queue.skip(8)
          let flags = try queue.readS32()
          if s == 0 {
            primaryScreenId = sid
            primaryScreenFlags = flags
          }
        }
        if rw > 0, rh > 0, (rw != fbWidth || rh != fbHeight) {
          allocateFramebuffer(width: rw, height: rh)
          delegate?.rfbDidResize(width: rw, height: rh)
          resized = true
        }
      case Self.encRaw:
        let raw = try queue.readBytes(rw * rh * 4)
        blitBGRA(raw, x: rx, y: ry, w: rw, h: rh)
        painted = true
      case Self.encCopyRect:
        let sx = try queue.readU16()
        let sy = try queue.readU16()
        copyRect(srcX: sx, srcY: sy, dstX: rx, dstY: ry, w: rw, h: rh)
        painted = true
      case Self.encTight:
        try decodeTight(x: rx, y: ry, w: rw, h: rh)
        painted = true
      case Self.encZrle:
        try decodeZrle(x: rx, y: ry, w: rw, h: rh)
        painted = true
      default:
        throw NSError(domain: "YukiVnc", code: -8, userInfo: [NSLocalizedDescriptionKey: "Unsupported encoding \(enc)"])
      }
      if enc == Self.encLastRect { break }
    }

    if (painted || resized), let img = makeCGImage() {
      delegate?.rfbDidUpdateFrame(img)
    }
    sendFramebufferUpdateRequest(incremental: !resized, x: 0, y: 0, w: fbWidth, h: fbHeight)
  }

  private func setPixel(x: Int, y: Int, r: UInt8, g: UInt8, b: UInt8) {
    guard x >= 0, y >= 0, x < fbWidth, y < fbHeight else { return }
    let off = (y * fbWidth + x) * 4
    fbBytes[off] = b
    fbBytes[off + 1] = g
    fbBytes[off + 2] = r
    fbBytes[off + 3] = 255
  }

  private func blitBGRA(_ src: [UInt8], x: Int, y: Int, w: Int, h: Int) {
    guard x >= 0, y >= 0, x + w <= fbWidth, y + h <= fbHeight else { return }
    for row in 0..<h {
      let srcOff = row * w * 4
      let dstOff = ((y + row) * fbWidth + x) * 4
      for col in 0..<w {
        let s = srcOff + col * 4
        let d = dstOff + col * 4
        fbBytes[d] = src[s]
        fbBytes[d + 1] = src[s + 1]
        fbBytes[d + 2] = src[s + 2]
        fbBytes[d + 3] = 255
      }
    }
  }

  private func copyRect(srcX: Int, srcY: Int, dstX: Int, dstY: Int, w: Int, h: Int) {
    guard srcX + w <= fbWidth, srcY + h <= fbHeight, dstX + w <= fbWidth, dstY + h <= fbHeight else { return }
    var temp = [UInt8](repeating: 0, count: w * h * 4)
    for row in 0..<h {
      let sOff = ((srcY + row) * fbWidth + srcX) * 4
      let tOff = row * w * 4
      temp.replaceSubrange(tOff..<(tOff + w * 4), with: fbBytes[sOff..<(sOff + w * 4)])
    }
    for row in 0..<h {
      let tOff = row * w * 4
      let dOff = ((dstY + row) * fbWidth + dstX) * 4
      fbBytes.replaceSubrange(dOff..<(dOff + w * 4), with: temp[tOff..<(tOff + w * 4)])
    }
  }

  private func readCompactLength() throws -> Int {
    let b0 = try queue.readU8()
    var len = b0 & 0x7F
    if (b0 & 0x80) != 0 {
      let b1 = try queue.readU8()
      len |= (b1 & 0x7F) << 7
      if (b1 & 0x80) != 0 {
        let b2 = try queue.readU8()
        len |= (b2 & 0xFF) << 14
      }
    }
    return len
  }

  private func readTightData(streamId: Int, uncompressedSize: Int) throws -> [UInt8] {
    if uncompressedSize < 12 {
      return try queue.readBytes(uncompressedSize)
    }
    let compLen = try readCompactLength()
    let comp = try queue.readBytes(compLen)
    return tightStreams[streamId].inflateBytes(comp, expectedSize: uncompressedSize)
  }

  private func decodeTight(x: Int, y: Int, w: Int, h: Int) throws {
    let compControl = try queue.readU8()
    for i in 0..<4 where (compControl & (1 << i)) != 0 {
      tightStreams[i].reset()
    }
    let sub = (compControl >> 4) & 0x0F
    if sub == 0x08 {
      let rgb = try queue.readBytes(3)
      for row in 0..<h {
        for col in 0..<w {
          setPixel(x: x + col, y: y + row, r: rgb[0], g: rgb[1], b: rgb[2])
        }
      }
      return
    }
    if sub == 0x09 {
      let jpegLen = try readCompactLength()
      let jpegBytes = try queue.readBytes(jpegLen)
      if let img = UIImage(data: Data(jpegBytes))?.cgImage {
        var decoded = [UInt8](repeating: 0, count: w * h * 4)
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue
        if let ctx = CGContext(data: &decoded, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: colorSpace, bitmapInfo: bitmapInfo) {
          ctx.draw(img, in: CGRect(x: 0, y: 0, width: w, height: h))
          blitBGRA(decoded, x: x, y: y, w: w, h: h)
        }
      }
      return
    }

    let streamId = sub & 0x03
    let filterId = ((sub & 0x04) != 0) ? (try queue.readU8()) : 0
    if filterId == 0 {
      let data = try readTightData(streamId: streamId, uncompressedSize: w * h * 3)
      var idx = 0
      for row in 0..<h {
        for col in 0..<w where idx + 2 < data.count {
          setPixel(x: x + col, y: y + row, r: data[idx], g: data[idx + 1], b: data[idx + 2])
          idx += 3
        }
      }
    } else if filterId == 1 {
      let numColors = (try queue.readU8()) + 1
      let pal = try queue.readBytes(numColors * 3)
      if numColors <= 2 {
        let rowBytes = (w + 7) / 8
        let data = try readTightData(streamId: streamId, uncompressedSize: rowBytes * h)
        for row in 0..<h {
          let rowOff = row * rowBytes
          for col in 0..<w where rowOff + (col >> 3) < data.count {
            let bit = Int((data[rowOff + (col >> 3)] >> (7 - (col & 7))) & 1)
            let pi = min(bit, numColors - 1) * 3
            setPixel(x: x + col, y: y + row, r: pal[pi], g: pal[pi + 1], b: pal[pi + 2])
          }
        }
      } else {
        let data = try readTightData(streamId: streamId, uncompressedSize: w * h)
        var idx = 0
        for row in 0..<h {
          for col in 0..<w where idx < data.count {
            let pi = min(Int(data[idx]), numColors - 1) * 3
            setPixel(x: x + col, y: y + row, r: pal[pi], g: pal[pi + 1], b: pal[pi + 2])
            idx += 1
          }
        }
      }
    } else if filterId == 2 {
      let data = try readTightData(streamId: streamId, uncompressedSize: w * h * 3)
      var prevRow = [Int](repeating: 0, count: w * 3)
      var curRow = [Int](repeating: 0, count: w * 3)
      var idx = 0
      for row in 0..<h {
        for col in 0..<w {
          let base = col * 3
          for c in 0..<3 where idx < data.count {
            let left = col > 0 ? curRow[base - 3 + c] : 0
            let up = row > 0 ? prevRow[base + c] : 0
            let upLeft = (row > 0 && col > 0) ? prevRow[base - 3 + c] : 0
            let est = max(0, min(255, left + up - upLeft))
            curRow[base + c] = (est + Int(data[idx])) & 0xFF
            idx += 1
          }
          setPixel(
            x: x + col,
            y: y + row,
            r: UInt8(curRow[base]),
            g: UInt8(curRow[base + 1]),
            b: UInt8(curRow[base + 2])
          )
        }
        swap(&prevRow, &curRow)
      }
    }
  }

  private func decodeZrle(x: Int, y: Int, w: Int, h: Int) throws {
    let compLen = Int(try queue.readU32())
    let comp = try queue.readBytes(compLen)
    let data = zrleStream.inflateBytes(comp)
    var pos = 0
    func nextByte() -> UInt8 {
      guard pos < data.count else { return 0 }
      defer { pos += 1 }
      return data[pos]
    }
    func nextCPixel() -> (UInt8, UInt8, UInt8) {
      let b = nextByte()
      let g = nextByte()
      let r = nextByte()
      return (r, g, b)
    }

    var ty = y
    while ty < y + h {
      let th = min(64, y + h - ty)
      var tx = x
      while tx < x + w {
        let tw = min(64, x + w - tx)
        let sub = Int(nextByte())
        let isRle = (sub & 0x80) != 0
        let palSize = sub & 0x7F
        let total = tw * th
        var tile = [(UInt8, UInt8, UInt8)](repeating: (0, 0, 0), count: total)

        if !isRle {
          if palSize == 0 {
            for i in 0..<total { tile[i] = nextCPixel() }
          } else if palSize == 1 {
            let c = nextCPixel()
            for i in 0..<total { tile[i] = c }
          } else if palSize <= 16 {
            let pal = (0..<palSize).map { _ in nextCPixel() }
            let bpp = palSize == 2 ? 1 : (palSize <= 4 ? 2 : 4)
            let mask = (1 << bpp) - 1
            var outIdx = 0
            for _ in 0..<th {
              var bitsLeft = 0
              var cur: UInt8 = 0
              for _ in 0..<tw {
                if bitsLeft == 0 {
                  cur = nextByte()
                  bitsLeft = 8
                }
                bitsLeft -= bpp
                let pi = min((Int(cur) >> bitsLeft) & mask, palSize - 1)
                tile[outIdx] = pal[pi]
                outIdx += 1
              }
            }
          }
        } else {
          if palSize == 0 {
            var outIdx = 0
            while outIdx < total {
              let c = nextCPixel()
              var runLen = 1
              var b: UInt8
              repeat {
                b = nextByte()
                runLen += Int(b)
              } while b == 255
              let end = min(outIdx + runLen, total)
              for i in outIdx..<end { tile[i] = c }
              outIdx = end
            }
          } else {
            let pal = (0..<palSize).map { _ in nextCPixel() }
            var outIdx = 0
            while outIdx < total {
              let raw = nextByte()
              let c = pal[min(Int(raw & 0x7F), palSize - 1)]
              var runLen = 1
              if (raw & 0x80) != 0 {
                var b: UInt8
                repeat {
                  b = nextByte()
                  runLen += Int(b)
                } while b == 255
              }
              let end = min(outIdx + runLen, total)
              for i in outIdx..<end { tile[i] = c }
              outIdx = end
            }
          }
        }

        for row in 0..<th {
          for col in 0..<tw {
            let c = tile[row * tw + col]
            setPixel(x: tx + col, y: ty + row, r: c.0, g: c.1, b: c.2)
          }
        }
        tx += 64
      }
      ty += 64
    }
  }

  private func makeCGImage() -> CGImage? {
    guard fbWidth > 0, fbHeight > 0 else { return nil }
    let data = Data(fbBytes)
    guard let provider = CGDataProvider(data: data as CFData) else { return nil }
    let colorSpace = CGColorSpaceCreateDeviceRGB()
    let bitmapInfo = CGBitmapInfo(rawValue: CGBitmapInfo.byteOrder32Little.rawValue | CGImageAlphaInfo.premultipliedFirst.rawValue)
    return CGImage(
      width: fbWidth,
      height: fbHeight,
      bitsPerComponent: 8,
      bitsPerPixel: 32,
      bytesPerRow: fbWidth * 4,
      space: colorSpace,
      bitmapInfo: bitmapInfo,
      provider: provider,
      decode: nil,
      shouldInterpolate: true,
      intent: .defaultIntent
    )
  }
}
