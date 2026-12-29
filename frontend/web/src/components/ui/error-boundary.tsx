import { Component, type ErrorInfo, type ReactNode } from 'react';
import { translate } from '@yuki/core';

interface Props {
  children: ReactNode;
}

interface State {
  hasError: boolean;
}

export class ErrorBoundary extends Component<Props, State> {
  state: State = { hasError: false };

  static getDerivedStateFromError(): State {
    return { hasError: true };
  }

  componentDidCatch(error: Error, info: ErrorInfo): void {
    console.error('Yuki Web error boundary:', error, info);
  }

  render() {
    if (this.state.hasError) {
      return (
        <main className="flex min-h-dvh flex-col items-center justify-center gap-4 bg-[var(--canvas-base)] px-6 text-center">
          <h1 className="text-[16px] font-bold text-[var(--text-primary)]">
            {translate('error.requestFailed')}
          </h1>
          <button
            type="button"
            onClick={() => window.location.reload()}
            className="yuki-pressable h-[44px] rounded-[14px] border-0 bg-[var(--accent-fill)] px-6 text-[13.5px] font-semibold text-white"
          >
            {translate('error.reload')}
          </button>
        </main>
      );
    }
    return this.props.children;
  }
}
