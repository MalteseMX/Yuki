import { fireEvent, render, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { GlassInput, GroupedInputRow, SegmentedPills } from './glass-input.tsx';

describe('GlassInput & GroupedInputRow accessibility', () => {
  it('programmatically binds <label> to <input> via htmlFor/id', () => {
    render(
      <>
        <GroupedInputRow label="Account" value="" onChangeText={() => undefined} />
        <GlassInput label="Nickname" value="" onChangeText={() => undefined} />
      </>,
    );
    expect(screen.getByLabelText('Account').tagName).toBe('INPUT');
    expect(screen.getByLabelText('Nickname').tagName).toBe('INPUT');
  });

  it('supports keyboard ArrowRight / ArrowLeft navigation on SegmentedPills', () => {
    const onChange = vi.fn();
    render(
      <SegmentedPills
        ariaLabel="Appearance"
        value="system"
        onChange={onChange}
        options={[
          { value: 'system', label: 'System' },
          { value: 'light', label: 'Light' },
          { value: 'dark', label: 'Dark' },
        ]}
      />,
    );
    const systemRadio = screen.getByRole('radio', { name: 'System' });
    fireEvent.keyDown(systemRadio, { key: 'ArrowRight' });
    expect(onChange).toHaveBeenCalledWith('light');
    fireEvent.keyDown(systemRadio, { key: 'ArrowLeft' });
    expect(onChange).toHaveBeenCalledWith('dark');
  });
});
