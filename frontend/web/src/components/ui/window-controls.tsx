import { useEffect, useState } from 'react';

/**
 * Minimalist Windows 11-proportioned frameless window controls rendered only when
 * the Tauri desktop shell disables native decorations (Windows). Zero DOM footprint
 * on macOS, Linux, or browser Web.
 */
export function DesktopWindowControls() {
  const controls =
    typeof window !== 'undefined' && window.yukiDesktop?.customWindowControls
      ? window.yukiDesktop.windowControls
      : null;

  const [maximized, setMaximized] = useState(false);

  useEffect(() => {
    if (!controls) return;
    let active = true;
    const sync = () => {
      void controls.isMaximized().then((val) => {
        if (active) setMaximized(val);
      });
    };
    sync();
    window.addEventListener('resize', sync);
    return () => {
      active = false;
      window.removeEventListener('resize', sync);
    };
  }, [controls]);

  if (!controls) return null;

  return (
    <div
      data-no-drag
      className="fixed top-0 right-0 z-50 flex h-[48px] items-stretch select-none"
      aria-label="Window controls"
    >
      <button
        type="button"
        onClick={() => void controls.minimize()}
        aria-label="Minimize"
        className="flex w-[46px] items-center justify-center border-0 bg-transparent text-[var(--text-secondary)] transition-colors hover:bg-[var(--fill-subtle)] hover:text-[var(--text-primary)]"
      >
        <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden="true">
          <path d="M1 5.5h8" stroke="currentColor" strokeWidth="1.15" strokeLinecap="round" />
        </svg>
      </button>

      <button
        type="button"
        onClick={() => {
          void controls.toggleMaximize().then(() => controls.isMaximized()).then(setMaximized);
        }}
        aria-label={maximized ? 'Restore' : 'Maximize'}
        className="flex w-[46px] items-center justify-center border-0 bg-transparent text-[var(--text-secondary)] transition-colors hover:bg-[var(--fill-subtle)] hover:text-[var(--text-primary)]"
      >
        {maximized ? (
          <svg width="10" height="10" viewBox="0 0 10 10" fill="none" aria-hidden="true">
            <path
              d="M3 3V1.5h5.5V7H7"
              stroke="currentColor"
              strokeWidth="1.1"
              strokeLinejoin="round"
            />
            <rect
              x="1.5"
              y="3"
              width="5.5"
              height="5.5"
              rx="0.8"
              stroke="currentColor"
              strokeWidth="1.1"
            />
          </svg>
        ) : (
          <svg width="10" height="10" viewBox="0 0 10 10" fill="none" aria-hidden="true">
            <rect
              x="1.5"
              y="1.5"
              width="7"
              height="7"
              rx="1"
              stroke="currentColor"
              strokeWidth="1.1"
            />
          </svg>
        )}
      </button>

      <button
        type="button"
        onClick={() => void controls.close()}
        aria-label="Close"
        className="flex w-[46px] items-center justify-center border-0 bg-transparent text-[var(--text-secondary)] transition-colors hover:bg-[#E81123] hover:text-white"
      >
        <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden="true">
          <path
            d="M1.5 1.5l7 7M8.5 1.5l-7 7"
            stroke="currentColor"
            strokeWidth="1.15"
            strokeLinecap="round"
          />
        </svg>
      </button>
    </div>
  );
}
