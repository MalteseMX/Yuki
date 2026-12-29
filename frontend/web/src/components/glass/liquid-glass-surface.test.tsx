import { render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import {
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
import { SplitShellContext } from '@/layouts/shell-utils.ts';
import { cn } from '@/lib/cn.ts';
import { I18nProvider } from '@/stores/i18n-context.tsx';

describe('cn tailwind-merge utility', () => {
  it('resolves conflicting Tailwind layout and padding classes in favor of later overrides', () => {
    const merged = cn('absolute inset-x-0 top-0 px-4 pt-3', 'static px-0 pt-0');
    expect(merged).toContain('static');
    expect(merged).not.toContain('absolute');
    expect(merged).toContain('px-0');
    expect(merged).not.toContain('px-4');
  });
});

describe('FloatingTopBar layout and accessibility', () => {
  it('renders embedded topbar in normal flow with non-shrinking side groups and semantic h1', () => {
    const { container } = render(
      <I18nProvider>
        <FloatingTopBar
          embedded
          withScrollEdge={false}
          left={<FloatingNavCircle ariaLabel="Back">B</FloatingNavCircle>}
          center="Assistant Details"
          right={<FloatingNavCircle ariaLabel="Search">S</FloatingNavCircle>}
        />
      </I18nProvider>,
    );

    const header = container.querySelector('header');
    expect(header).not.toBeNull();
    expect(header?.className).toContain('relative');
    expect(header?.className).not.toContain('absolute');
    expect(screen.getByRole('heading', { level: 1, name: 'Assistant Details' })).toBeTruthy();
  });

  it('renders unified desktop toolbar and places sidebar restore button alongside Back when sidebar is hidden', () => {
    const toggleSidebar = vi.fn();
    const { container } = render(
      <I18nProvider>
        <SplitShellContext.Provider
          value={{ isRegular: true, sidebarHidden: true, toggleSidebar }}
        >
          <FloatingTopBar
            left={<FloatingNavCircle ariaLabel="Back">B</FloatingNavCircle>}
            center="Settings"
          />
        </SplitShellContext.Provider>
      </I18nProvider>,
    );

    const header = container.querySelector('header');
    expect(header?.className).toContain('yuki-desktop-toolbar');
    const backBtn = screen.getByRole('button', { name: 'Back' });
    const toggleBtn = screen.getByRole('button', { name: /展开或收起侧栏|Toggle sidebar/i });
    // Both buttons share the exact same leading flex container, borderless without floating island shadows
    expect(backBtn.parentElement).toBe(toggleBtn.parentElement);
    expect(backBtn.parentElement?.className).toContain('shrink-0');
    expect(backBtn.className).not.toContain('yuki-glass-island');
  });

  it('omits duplicate sidebar toggle in detail toolbar while desktop sidebar is visible', () => {
    render(
      <I18nProvider>
        <SplitShellContext.Provider
          value={{ isRegular: true, sidebarHidden: false, toggleSidebar: vi.fn() }}
        >
          <FloatingTopBar
            left={<FloatingNavCircle ariaLabel="Back">B</FloatingNavCircle>}
            center="Settings"
          />
        </SplitShellContext.Provider>
      </I18nProvider>,
    );

    expect(screen.getByRole('button', { name: 'Back' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: /展开或收起侧栏|Toggle sidebar/i })).toBeNull();
  });
});
