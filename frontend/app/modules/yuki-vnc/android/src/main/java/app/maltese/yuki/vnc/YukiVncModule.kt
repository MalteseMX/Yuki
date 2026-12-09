package app.maltese.yuki.vnc

import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

class YukiVncModule : Module() {
  override fun definition() = ModuleDefinition {
    Name("YukiVnc")

    View(YukiVncView::class) {
      Name("YukiVncView")

      Events(
        "onConnected",
        "onResized",
        "onDisconnected",
        "onError",
      )

      Prop("rfbWsUrl") { view: YukiVncView, url: String? ->
        view.rfbWsUrl = url ?: ""
      }

      Prop("vncPassword") { view: YukiVncView, password: String? ->
        view.vncPassword = password ?: ""
      }

      AsyncFunction("sendPointerEvent") { view: YukiVncView, x: Int, y: Int, buttonMask: Int ->
        view.sendPointerEvent(x, y, buttonMask)
      }

      AsyncFunction("sendKeyEvent") { view: YukiVncView, keysym: Int, down: Boolean ->
        view.sendKeyEvent(keysym, down)
      }

      AsyncFunction("requestDesktopSize") { view: YukiVncView, width: Int, height: Int ->
        view.requestDesktopSize(width, height)
      }

      AsyncFunction("disconnect") { view: YukiVncView ->
        view.disconnect()
      }

      OnViewDidUpdateProps { view: YukiVncView ->
        view.syncConnectionIfNeeded()
      }

      OnViewDestroys { view: YukiVncView ->
        view.disconnect()
      }
    }
  }
}
