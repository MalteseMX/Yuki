import { requireNativeView } from 'expo';
import { forwardRef, useImperativeHandle, useRef, type Ref } from 'react';
import type { YukiVncViewProps, YukiVncViewRef } from './YukiVnc.types';

interface NativeVncRef {
  sendPointerEvent?: (x: number, y: number, buttonMask: number) => Promise<void>;
  sendKeyEvent?: (keysym: number, down: boolean) => Promise<void>;
  requestDesktopSize?: (width: number, height: number) => Promise<void>;
  disconnect?: () => Promise<void>;
}

const NativeYukiVncView = requireNativeView<YukiVncViewProps & { ref?: Ref<NativeVncRef> }>(
  'YukiVnc',
  'YukiVncView',
);

export const YukiVncView = forwardRef<YukiVncViewRef, YukiVncViewProps>(
  function YukiVncView(props, ref) {
    const nativeRef = useRef<NativeVncRef | null>(null);

    useImperativeHandle(
      ref,
      () => ({
        async sendPointerEvent(x: number, y: number, buttonMask: number) {
          await nativeRef.current?.sendPointerEvent?.(
            Math.round(x),
            Math.round(y),
            buttonMask & 0xff,
          );
        },
        async sendKeyEvent(keysym: number, down: boolean) {
          await nativeRef.current?.sendKeyEvent?.(keysym >>> 0, down);
        },
        async requestDesktopSize(width: number, height: number) {
          await nativeRef.current?.requestDesktopSize?.(
            Math.max(320, Math.round(width)),
            Math.max(240, Math.round(height)),
          );
        },
        async disconnect() {
          await nativeRef.current?.disconnect?.();
        },
      }),
      [],
    );

    return <NativeYukiVncView ref={nativeRef} {...props} />;
  },
);
