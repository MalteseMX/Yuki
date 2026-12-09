import type { StyleProp, ViewStyle } from 'react-native';

export interface YukiVncConnectedEvent {
  width: number;
  height: number;
}

export interface YukiVncResizedEvent {
  width: number;
  height: number;
}

export interface YukiVncDisconnectedEvent {
  reason: string;
}

export interface YukiVncErrorEvent {
  message: string;
}

export interface NativeEventPayload<T> {
  nativeEvent: T;
}

export interface YukiVncViewProps {
  /** Authenticated ticket-scoped WebSocket URL pointing to /ws/rfb */
  rfbWsUrl: string;
  /** Per-sandbox VNC password (truncated to 8 bytes by RFB VncAuth) */
  vncPassword: string;
  style?: StyleProp<ViewStyle>;
  onConnected?: (event: NativeEventPayload<YukiVncConnectedEvent>) => void;
  onResized?: (event: NativeEventPayload<YukiVncResizedEvent>) => void;
  onDisconnected?: (event: NativeEventPayload<YukiVncDisconnectedEvent>) => void;
  onError?: (event: NativeEventPayload<YukiVncErrorEvent>) => void;
}

export interface YukiVncViewRef {
  sendPointerEvent: (x: number, y: number, buttonMask: number) => Promise<void>;
  sendKeyEvent: (keysym: number, down: boolean) => Promise<void>;
  requestDesktopSize: (width: number, height: number) => Promise<void>;
  disconnect: () => Promise<void>;
}
