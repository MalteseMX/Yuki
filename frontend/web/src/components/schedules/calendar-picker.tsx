import {
  formatCalendarMonth,
  formatWeekday,
  toDateKey,
  WEEKDAYS_MONDAY_FIRST,
} from '@yuki/core';
import { useMemo, useState } from 'react';
import { AppIcon } from '@/components/ui/app-icon.tsx';
import { useAppTranslation } from '@/stores/i18n-context.tsx';

const MONTH_DAYS = Array.from({ length: 31 }, (_, i) => i + 1);

function startOfDay(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate());
}

interface CalendarMonthPickerProps {
  selectedDate: Date;
  onSelectDate: (date: Date) => void;
  minDate?: Date;
  markedDateKeys?: ReadonlySet<string>;
  onMonthChange?: (year: number, monthIndex: number) => void;
}

/**
 * 1:1 Web mirror of frontend/app/src/components/schedules/calendar-picker.tsx
 */
export function CalendarMonthPicker({
  selectedDate,
  onSelectDate,
  minDate,
  markedDateKeys,
  onMonthChange,
}: CalendarMonthPickerProps) {
  const { t, locale } = useAppTranslation();
  const [viewYear, setViewYear] = useState(selectedDate.getFullYear());
  const [viewMonth, setViewMonth] = useState(selectedDate.getMonth());
  const selectedKey = toDateKey(selectedDate);
  const [prevSelectedKey, setPrevSelectedKey] = useState(selectedKey);

  if (prevSelectedKey !== selectedKey) {
    setPrevSelectedKey(selectedKey);
    const sy = selectedDate.getFullYear();
    const sm = selectedDate.getMonth();
    if (sy !== viewYear || sm !== viewMonth) {
      setViewYear(sy);
      setViewMonth(sm);
    }
  }

  const [today] = useState(() => startOfDay(new Date()));
  const todayKey = toDateKey(today);
  const minDayMs = minDate ? startOfDay(minDate).getTime() : null;

  const cells = useMemo(() => {
    const firstDay = new Date(viewYear, viewMonth, 1);
    const leadingBlanks = (firstDay.getDay() + 6) % 7;
    const daysInMonth = new Date(viewYear, viewMonth + 1, 0).getDate();

    const list: (Date | null)[] = [];
    for (let i = 0; i < leadingBlanks; i += 1) list.push(null);
    for (let d = 1; d <= daysInMonth; d += 1) list.push(new Date(viewYear, viewMonth, d));
    while (list.length % 7 !== 0) list.push(null);
    return list;
  }, [viewYear, viewMonth]);

  const goPrevMonth = () => {
    const nextYear = viewMonth === 0 ? viewYear - 1 : viewYear;
    const nextMonth = viewMonth === 0 ? 11 : viewMonth - 1;
    setViewYear(nextYear);
    setViewMonth(nextMonth);
    onMonthChange?.(nextYear, nextMonth);
  };

  const goNextMonth = () => {
    const nextYear = viewMonth === 11 ? viewYear + 1 : viewYear;
    const nextMonth = viewMonth === 11 ? 0 : viewMonth + 1;
    setViewYear(nextYear);
    setViewMonth(nextMonth);
    onMonthChange?.(nextYear, nextMonth);
  };

  const goToday = () => {
    setViewYear(today.getFullYear());
    setViewMonth(today.getMonth());
    onMonthChange?.(today.getFullYear(), today.getMonth());
    onSelectDate(today);
  };

  const isViewingCurrentMonth =
    viewYear === today.getFullYear() && viewMonth === today.getMonth();

  return (
    <div className="flex flex-col gap-2">
      {/* Month switcher header */}
      <div className="mb-0.5 flex items-center justify-between">
        <span className="tabular-nums text-[14px] font-bold text-[var(--text-primary)]">
          {formatCalendarMonth(viewYear, viewMonth, locale)}
        </span>

        <div className="flex items-center gap-2">
          {!isViewingCurrentMonth || selectedKey !== todayKey ? (
            <button
              type="button"
              onClick={goToday}
              className="yuki-pressable flex h-[28px] items-center justify-center rounded-full border-0 px-2.5 text-[11.5px] font-semibold"
              style={{
                backgroundColor: 'var(--accent-soft)',
                color: 'var(--accent)',
              }}
            >
              {t('calendar.today')}
            </button>
          ) : null}

          <button
            type="button"
            onClick={goPrevMonth}
            aria-label={t('calendar.previousMonth')}
            className="yuki-pressable yuki-touch-target flex size-[34px] items-center justify-center rounded-full border-0"
            style={{ backgroundColor: 'var(--fill-secondary)' }}
          >
            <AppIcon name="back" size={16} color="var(--text-primary)" />
          </button>

          <button
            type="button"
            onClick={goNextMonth}
            aria-label={t('calendar.nextMonth')}
            className="yuki-pressable yuki-touch-target flex size-[34px] items-center justify-center rounded-full border-0"
            style={{ backgroundColor: 'var(--fill-secondary)' }}
          >
            <AppIcon name="chevron-right" size={16} color="var(--text-primary)" />
          </button>
        </div>
      </div>

      {/* Weekday headers */}
      <div className="grid grid-cols-7">
        {WEEKDAYS_MONDAY_FIRST.map((day) => (
          <div key={day} className="flex items-center justify-center py-0.5">
            <span className="text-[11.5px] font-semibold text-[var(--text-tertiary)]">
              {formatWeekday(day, true, locale)}
            </span>
          </div>
        ))}
      </div>

      {/* Date cells */}
      <div className="grid grid-cols-7">
        {cells.map((cellDate, idx) => {
          if (!cellDate) {
            return <div key={`blank-${idx}`} className="py-[3px]" />;
          }
          const key = toDateKey(cellDate);
          const isSelected = key === selectedKey;
          const isToday = key === todayKey;
          const isDisabled = minDayMs !== null && cellDate.getTime() < minDayMs;
          const hasMark = markedDateKeys?.has(key) ?? false;

          return (
            <div key={key} className="flex items-center justify-center py-[3px]">
              <button
                type="button"
                disabled={isDisabled}
                aria-pressed={isSelected}
                aria-current={isToday ? 'date' : undefined}
                onClick={() => onSelectDate(cellDate)}
                className="relative flex size-[38px] items-center justify-center rounded-full border-0 bg-transparent p-0 disabled:cursor-not-allowed"
                style={{
                  backgroundColor: isSelected
                    ? 'var(--accent-fill)'
                    : isToday
                      ? 'var(--accent-soft)'
                      : 'transparent',
                }}
              >
                <span
                  className="tabular-nums text-[13px]"
                  style={{
                    color: isSelected
                      ? '#FFFFFF'
                      : isToday
                        ? 'var(--accent)'
                        : 'var(--text-primary)',
                    fontWeight: isSelected || isToday ? 700 : 500,
                    opacity: isDisabled ? 0.25 : 1,
                  }}
                >
                  {cellDate.getDate()}
                </span>
                {hasMark ? (
                  <span
                    className="absolute bottom-1 size-1 rounded-full"
                    style={{
                      backgroundColor: isSelected ? '#FFFFFF' : 'var(--accent)',
                      opacity: isDisabled ? 0.3 : 1,
                    }}
                  />
                ) : null}
              </button>
            </div>
          );
        })}
      </div>
    </div>
  );
}

interface MonthDayGridPickerProps {
  selectedDay: number;
  onSelectDay: (day: number) => void;
}

export function MonthDayGridPicker({ selectedDay, onSelectDay }: MonthDayGridPickerProps) {
  const { t } = useAppTranslation();
  return (
    <div className="flex flex-col gap-2">
      <p className="text-[12px] font-semibold text-[var(--text-secondary)]">
        {t('calendar.monthlyDay', { day: selectedDay })}
      </p>
      <div className="grid grid-cols-7">
        {MONTH_DAYS.map((day) => {
          const active = day === selectedDay;
          return (
            <div key={day} className="flex items-center justify-center py-[3px]">
              <button
                type="button"
                aria-pressed={active}
                onClick={() => onSelectDay(day)}
                className="yuki-pressable tabular-nums flex size-[36px] items-center justify-center rounded-full border-0 text-[12.5px]"
                style={{
                  backgroundColor: active ? 'var(--accent-fill)' : 'var(--fill-secondary)',
                  color: active ? '#FFFFFF' : 'var(--text-primary)',
                  fontWeight: active ? 700 : 500,
                }}
              >
                {day}
              </button>
            </div>
          );
        })}
      </div>
    </div>
  );
}
