import { Tabs, usePathname, useRouter } from 'expo-router';
import {
  FloatingIslandDock,
  type MainTabKey,
} from '@/components/glass/floating-island-dock';
import { GlassStage } from '@/components/glass/glass-stage';
import { useChat } from '@/stores/chat-store';
import { useAppTranslation } from '@/lib/i18n/provider';

export default function TabsLayout() {
  const { t } = useAppTranslation();
  const { totalUnread } = useChat();
  const pathname = usePathname();
  const router = useRouter();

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
          onSelect={handleSelect}
        />
      }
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
    </GlassStage>
  );
}
