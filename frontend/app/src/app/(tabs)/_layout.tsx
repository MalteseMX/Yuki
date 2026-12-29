import { Tabs, usePathname, useRouter } from 'expo-router';
import { StyleSheet, useWindowDimensions, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import {
  FloatingIslandDock,
  type MainTabKey,
} from '@/components/glass/floating-island-dock';
import { GlassStage } from '@/components/glass/glass-stage';
import { useAppTranslation } from '@/lib/i18n/provider';
import { useChatAssistants } from '@/stores/chat-store';
import { YUKI_LAYOUT } from '@/theme/tokens';

export default function TabsLayout() {
  const { t } = useAppTranslation();
  const { totalUnread } = useChatAssistants();
  const pathname = usePathname();
  const router = useRouter();
  const { width } = useWindowDimensions();
  const insets = useSafeAreaInsets();

  // Size-class adaptation matching Web 1:1 (tab-bars.md › Tablet):
  // Regular (>= 840pt) places the Liquid Glass tab bar at the top and constrains readable column width.
  const isRegular = width >= YUKI_LAYOUT.splitBreakpointPx;
  const topDockOffset = Math.max(insets.top, 8) + 74;

  const activeTab: MainTabKey = pathname.endsWith('/schedules')
    ? 'schedules'
    : pathname.endsWith('/profile')
      ? 'profile'
      : 'index';

  const handleSelect = (tab: MainTabKey) => {
    if (tab === 'index') {
      router.replace('/(tabs)');
    } else if (tab === 'schedules') {
      router.replace('/(tabs)/schedules');
    } else {
      router.replace('/(tabs)/profile');
    }
  };

  return (
    <GlassStage
      overlay={
        <FloatingIslandDock
          activeTab={activeTab}
          totalUnread={totalUnread}
          placement={isRegular ? 'top' : 'bottom'}
          onSelect={handleSelect}
        />
      }
    >
      <View
        style={[
          styles.sceneWrap,
          isRegular ? [styles.sceneRegular, { paddingTop: topDockOffset }] : null,
        ]}
      >
        <Tabs
          screenOptions={{
            headerShown: false,
            tabBarStyle: { display: 'none' },
            sceneStyle: { backgroundColor: 'transparent' },
          }}
          tabBar={() => null}
        >
          <Tabs.Screen name="index" options={{ title: t('tabs.messages') }} />
          <Tabs.Screen name="schedules" options={{ title: t('tabs.schedules') }} />
          <Tabs.Screen name="profile" options={{ title: t('tabs.profile') }} />
        </Tabs>
      </View>
    </GlassStage>
  );
}

const styles = StyleSheet.create({
  sceneWrap: {
    flex: 1,
  },
  sceneRegular: {
    width: '100%',
    maxWidth: YUKI_LAYOUT.detailMaxWidthPx,
    alignSelf: 'center',
  },
});
