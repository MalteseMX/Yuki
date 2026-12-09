import { BlurTargetView } from 'expo-blur';
import {
  createContext,
  useContext,
  useRef,
  type ComponentRef,
  type ReactNode,
  type RefObject,
} from 'react';
import { StyleSheet, View } from 'react-native';
import { useAppTheme } from '@/theme/theme-provider';

export type BlurTargetRef = RefObject<ComponentRef<typeof View> | null>;

export const GlassTargetContext = createContext<BlurTargetRef | null>(null);

export function useGlassTarget(): BlurTargetRef | null {
  return useContext(GlassTargetContext);
}

interface GlassStageProps {
  /** 置于纯净系统画布上的滚动内容（会被上方悬浮液态玻璃实时模糊折射） */
  children: ReactNode;
  /** 置于 BlurTargetView 之上的悬浮岛屿层（顶部导航岛、灵动岛、底部悬浮导航、悬浮输入岛等） */
  overlay?: ReactNode;
}

export function GlassStage({ children, overlay }: GlassStageProps) {
  const { palette } = useAppTheme();
  const targetRef = useRef<ComponentRef<typeof View>>(null);

  return (
    <View style={[styles.root, { backgroundColor: palette.canvasBase }]}>
      <GlassTargetContext.Provider value={null}>
        <BlurTargetView
          ref={targetRef}
          style={[styles.stage, { backgroundColor: palette.canvasBase }]}
        >
          {children}
        </BlurTargetView>
      </GlassTargetContext.Provider>

      {overlay ? (
        <GlassTargetContext.Provider value={targetRef}>
          <View style={StyleSheet.absoluteFill} pointerEvents="box-none">
            {overlay}
          </View>
        </GlassTargetContext.Provider>
      ) : null}
    </View>
  );
}

const styles = StyleSheet.create({
  root: {
    flex: 1,
  },
  stage: {
    flex: 1,
  },
});
