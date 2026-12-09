import { forwardRef, useEffect, useImperativeHandle } from 'react';
import { View } from 'react-native';
import type { YukiVncViewProps, YukiVncViewRef } from './YukiVnc.types';

export const YukiVncView = forwardRef<YukiVncViewRef, YukiVncViewProps>(
  function YukiVncViewWeb({ style, onError }, ref) {
    useImperativeHandle(
      ref,
      () => ({
        async sendPointerEvent() {},
        async sendKeyEvent() {},
        async requestDesktopSize() {},
        async disconnect() {},
      }),
      [],
    );

    useEffect(() => {
      onError?.({
        nativeEvent: {
          message: 'Native RFB desktop viewer is only supported on Android and iOS.',
        },
      });
    }, [onError]);

    return <View style={style} />;
  },
);
