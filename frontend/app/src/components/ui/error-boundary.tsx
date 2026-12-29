import { Component, Fragment, type ReactNode } from 'react';
import { Appearance, Pressable, StyleSheet, View } from 'react-native';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text } from '@/components/ui/app-text';
import { hapticTap } from '@/lib/haptics';
import { PALETTES } from '@/theme/tokens';
import { translate as t } from '@/lib/i18n';

interface AppErrorBoundaryProps {
  children: ReactNode;
}

interface AppErrorBoundaryState {
  hasError: boolean;
  resetKey: number;
}

/**
 * 根级渲染错误边界：捕获未处理渲染异常并展示极简苹果风恢复页面，
 * 绝不暴露错误堆栈或技术术语，且不依赖上层 Provider 以保证崩溃兜底绝对可靠。
 */
export class AppErrorBoundary extends Component<AppErrorBoundaryProps, AppErrorBoundaryState> {
  state: AppErrorBoundaryState = {
    hasError: false,
    resetKey: 0,
  };

  static getDerivedStateFromError(): Partial<AppErrorBoundaryState> {
    return { hasError: true };
  }

  componentDidCatch(): void {
    // 保持对终端用户完全静默，不暴露底层堆栈
  }

  private handleReload = (): void => {
    try {
      hapticTap();
    } catch {
      // ignore haptic unavailability during recovery
    }
    this.setState((prev) => ({
      hasError: false,
      resetKey: prev.resetKey + 1,
    }));
  };

  render() {
    if (!this.state.hasError) {
      return <Fragment key={this.state.resetKey}>{this.props.children}</Fragment>;
    }

    const mode = Appearance.getColorScheme() === 'dark' ? 'dark' : 'light';
    const palette = PALETTES[mode];

    return (
      <View style={[styles.canvas, { backgroundColor: palette.canvasBase }]}>
        <View style={styles.content}>
          <View style={[styles.iconCircle, { backgroundColor: palette.accentSoft }]}>
            <AppIcon name="refresh" size={28} color={palette.accent} />
          </View>

          <Text style={[styles.title, { color: palette.text }]}>{t('error.screenTitle')}</Text>

          <Text style={[styles.subtitle, { color: palette.textSecondary }]}>
            {t('error.screenBody')}
          </Text>

          <Pressable
            onPress={this.handleReload}
            style={({ pressed }) => [
              styles.reloadBtn,
              {
                backgroundColor: palette.accentFill,
                opacity: pressed ? 0.82 : 1,
              },
            ]}
          >
            <Text style={styles.reloadBtnText}>{t('error.reload')}</Text>
          </Pressable>
        </View>
      </View>
    );
  }
}

const styles = StyleSheet.create({
  canvas: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 32,
  },
  content: {
    width: '100%',
    maxWidth: 320,
    alignItems: 'center',
    gap: 12,
  },
  iconCircle: {
    width: 68,
    height: 68,
    borderRadius: 34,
    alignItems: 'center',
    justifyContent: 'center',
    marginBottom: 4,
  },
  title: {
    fontSize: 20,
    fontWeight: '700',
    textAlign: 'center',
    letterSpacing: -0.3,
  },
  subtitle: {
    fontSize: 14.5,
    lineHeight: 21,
    textAlign: 'center',
  },
  reloadBtn: {
    marginTop: 12,
    height: 50,
    minWidth: 184,
    paddingHorizontal: 28,
    borderRadius: 16,
    alignItems: 'center',
    justifyContent: 'center',
  },
  reloadBtnText: {
    color: '#FFFFFF',
    fontSize: 16,
    fontWeight: '600',
  },
});
