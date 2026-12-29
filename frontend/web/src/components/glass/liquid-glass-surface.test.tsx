import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import {
  FloatingNavCircle,
  FloatingTopBar,
} from '@/components/glass/liquid-glass-surface.tsx';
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
  it('renders unified translucent bar with borderless action buttons and semantic h1', () => {
    const { container } = render(
      <I18nProvider>
        <FloatingTopBar
          embedded
          left={<FloatingNavCircle ariaLabel="Back">B</FloatingNavCircle>}
          center="Assistant Details"
          right={<FloatingNavCircle ariaLabel="Search">S</FloatingNavCircle>}
        />
      </I18nProvider>,
    );

    const header = container.querySelector('header');
    expect(header).not.toBeNull();
    expect(header?.className).toContain('yuki-topbar');
    expect(header?.className).toContain('relative');
    expect(header?.className).not.toContain('absolute');
    expect(screen.getByRole('heading', { level: 1, name: 'Assistant Details' })).toBeTruthy();

    const backBtn = screen.getByRole('button', { name: 'Back' });
    const searchBtn = screen.getByRole('button', { name: 'Search' });
    expect(backBtn.className).not.toContain('yuki-glass-island');
    expect(searchBtn.className).not.toContain('yuki-glass-island');
  });

  it('keeps standalone FloatingNavCircle floating outside top bars', () => {
    render(
      <I18nProvider>
        <FloatingNavCircle ariaLabel="Scroll down">V</FloatingNavCircle>
      </I18nProvider>,
    );

    const btn = screen.getByRole('button', { name: 'Scroll down' });
    expect(btn.className).toContain('yuki-glass-island');
  });
});
