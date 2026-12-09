import ExpoModulesCore

public final class YukiVncModule: Module {
  public func definition() -> ModuleDefinition {
    Name("YukiVnc")

    View(YukiVncView.self) {
      Events(
        "onConnected",
        "onResized",
        "onDisconnected",
        "onError"
      )

      Prop("rfbWsUrl") { (view: YukiVncView, url: String?) in
        view.rfbWsUrl = url ?? ""
      }

      Prop("vncPassword") { (view: YukiVncView, password: String?) in
        view.vncPassword = password ?? ""
      }

      AsyncFunction("sendPointerEvent") { (view: YukiVncView, x: Int, y: Int, buttonMask: Int) in
        view.sendPointerEvent(x: x, y: y, buttonMask: buttonMask)
      }

      AsyncFunction("sendKeyEvent") { (view: YukiVncView, keysym: Int, down: Bool) in
        view.sendKeyEvent(keysym: keysym, down: down)
      }

      AsyncFunction("requestDesktopSize") { (view: YukiVncView, width: Int, height: Int) in
        view.requestDesktopSize(width: width, height: height)
      }

      AsyncFunction("disconnect") { (view: YukiVncView) in
        view.disconnect()
      }

      OnViewDidUpdateProps { (view: YukiVncView) in
        view.syncConnectionIfNeeded()
      }
    }
  }
}
