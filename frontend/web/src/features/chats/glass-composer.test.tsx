import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { GlassComposer } from '@/features/chats/glass-composer.tsx';
import { I18nProvider } from '@/stores/i18n-context.tsx';

function renderComposer(onSend = vi.fn().mockResolvedValue(undefined)) {
  return {
    onSend,
    ...render(
      <I18nProvider>
        <GlassComposer onSend={onSend} onOpenSchedules={vi.fn()} />
      </I18nProvider>,
    ),
  };
}

describe('GlassComposer', () => {
  it('submits on Enter when not composing IME', async () => {
    const { onSend } = renderComposer();
    const textarea = screen.getByRole('textbox');
    fireEvent.change(textarea, { target: { value: 'hello yuki' } });
    fireEvent.keyDown(textarea, { key: 'Enter', isComposing: false });
    await waitFor(() => {
      expect(onSend).toHaveBeenCalledWith('hello yuki', [{ type: 'text', text: 'hello yuki' }], undefined);
    });
  });

  it('does NOT submit on Enter during CJK IME composition (keyCode 229)', () => {
    const { onSend } = renderComposer();
    const textarea = screen.getByRole('textbox');
    fireEvent.change(textarea, { target: { value: '你好' } });
    fireEvent.keyDown(textarea, { key: 'Enter', keyCode: 229 });
    expect(onSend).not.toHaveBeenCalled();
  });
});
