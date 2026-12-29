import { YUKI_LAYOUT } from '@yuki/core';
import { createContext, useContext, useEffect, useState } from 'react';
import type { MainTabKey } from '@/components/glass/dock-constants.ts';

export interface SplitShellContextValue {
  isRegular: boolean;
  sidebarHidden: boolean;
  toggleSidebar: () => void;
}

export const SplitShellContext = createContext<SplitShellContextValue | null>(null);

export function useSplitShell(): SplitShellContextValue | null {
  return useContext(SplitShellContext);
}

export function useIsRegularWidth(): boolean {
  const [isRegular, setIsRegular] = useState<boolean>(() => {
    if (typeof window === 'undefined' || !window.matchMedia) return true;
    return window.matchMedia(`(min-width: ${YUKI_LAYOUT.splitBreakpointPx}px)`).matches;
  });

  useEffect(() => {
    if (typeof window === 'undefined' || !window.matchMedia) return;
    const mq = window.matchMedia(`(min-width: ${YUKI_LAYOUT.splitBreakpointPx}px)`);
    const onChange = (e: MediaQueryListEvent) => setIsRegular(e.matches);
    mq.addEventListener('change', onChange);
    return () => mq.removeEventListener('change', onChange);
  }, []);

  return isRegular;
}

export function resolveActiveTab(pathname: string): MainTabKey {
  if (pathname.startsWith('/schedules') || pathname.startsWith('/schedule/')) return 'schedules';
  if (
    pathname.startsWith('/profile') ||
    pathname.startsWith('/security') ||
    pathname.startsWith('/mcp') ||
    pathname.startsWith('/credits') ||
    pathname.startsWith('/server')
  ) {
    return 'profile';
  }
  return 'chats';
}

export function isRootTabRoute(pathname: string): boolean {
  return (
    pathname === '/' ||
    pathname === '/chats' ||
    pathname === '/schedules' ||
    pathname === '/profile'
  );
}
