import ExpoModulesCore
import UIKit

public final class YukiVncView: ExpoView, RfbClientDelegate {
  let onConnected = EventDispatcher()
  let onResized = EventDispatcher()
  let onDisconnected = EventDispatcher()
  let onError = EventDispatcher()

  var rfbWsUrl: String = ""
  var vncPassword: String = ""

  private var activeUrl: String = ""
  private var activePassword: String = ""
  private var client: RfbClient?

  public required init(appContext: AppContext? = nil) {
    super.init(appContext: appContext)
    backgroundColor = .black
    layer.contentsGravity = .resize
    clipsToBounds = true
  }

  func syncConnectionIfNeeded() {
    let url = rfbWsUrl.trimmingCharacters(in: .whitespacesAndNewlines)
    let pwd = vncPassword
    if url.isEmpty {
      disconnect()
      return
    }
    if url == activeUrl && pwd == activePassword && client != nil {
      return
    }
    disconnect()
    activeUrl = url
    activePassword = pwd
    let next = RfbClient(wsUrl: url, password: pwd, delegate: self)
    client = next
    next.start()
  }

  func disconnect() {
    activeUrl = ""
    activePassword = ""
    client?.close(reason: "disconnected")
    client = nil
  }

  func sendPointerEvent(x: Int, y: Int, buttonMask: Int) {
    client?.sendPointerEvent(x: x, y: y, buttonMask: buttonMask)
  }

  func sendKeyEvent(keysym: Int, down: Bool) {
    client?.sendKeyEvent(keysym: keysym, down: down)
  }

  func requestDesktopSize(width: Int, height: Int) {
    client?.requestDesktopSize(width: width, height: height)
  }

  func rfbDidConnect(width: Int, height: Int) {
    DispatchQueue.main.async {
      self.onConnected(["width": width, "height": height])
    }
  }

  func rfbDidResize(width: Int, height: Int) {
    DispatchQueue.main.async {
      self.onResized(["width": width, "height": height])
    }
  }

  func rfbDidUpdateFrame(_ image: CGImage) {
    DispatchQueue.main.async {
      self.layer.contents = image
    }
  }

  func rfbDidDisconnect(reason: String) {
    DispatchQueue.main.async {
      self.onDisconnected(["reason": reason])
    }
  }

  func rfbDidError(message: String) {
    DispatchQueue.main.async {
      self.onError(["message": message])
    }
  }

  public override func removeFromSuperview() {
    disconnect()
    super.removeFromSuperview()
  }
}
