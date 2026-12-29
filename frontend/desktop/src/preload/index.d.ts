import type { YukiDesktopBridge } from './index'

declare global {
  interface Window {
    yukiDesktop?: YukiDesktopBridge
  }
}
