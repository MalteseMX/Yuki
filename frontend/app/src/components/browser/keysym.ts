export type StickyModifier = 'ctrl' | 'alt' | 'shift' | 'meta' | 'fn';
export type StickyState = 'off' | 'latched' | 'locked';
export type ModifierStates = Record<StickyModifier, StickyState>;

export const INITIAL_MODIFIER_STATES: ModifierStates = {
  ctrl: 'off',
  alt: 'off',
  shift: 'off',
  meta: 'off',
  fn: 'off',
};

export const XK = {
  BackSpace: 0xff08,
  Tab: 0xff09,
  Return: 0xff0d,
  Escape: 0xff1b,
  Insert: 0xff63,
  Delete: 0xffff,
  Home: 0xff50,
  Left: 0xff51,
  Up: 0xff52,
  Right: 0xff53,
  Down: 0xff54,
  PageUp: 0xff55,
  PageDown: 0xff56,
  End: 0xff57,
  F1: 0xffbe,
  F2: 0xffbf,
  F3: 0xffc0,
  F4: 0xffc1,
  F5: 0xffc2,
  F6: 0xffc3,
  F7: 0xffc4,
  F8: 0xffc5,
  F9: 0xffc6,
  F10: 0xffc7,
  F11: 0xffc8,
  F12: 0xffc9,
  Shift_L: 0xffe1,
  Control_L: 0xffe3,
  Alt_L: 0xffe9,
  Super_L: 0xffeb,
} as const;

const MODIFIER_KEYSYMS: Record<Exclude<StickyModifier, 'fn'>, number> = {
  ctrl: XK.Control_L,
  alt: XK.Alt_L,
  shift: XK.Shift_L,
  meta: XK.Super_L,
};

const MODIFIER_ORDER: Exclude<StickyModifier, 'fn'>[] = ['ctrl', 'alt', 'meta', 'shift'];

const FN_CHAR_MAP: Record<string, number> = {
  '1': XK.F1,
  '2': XK.F2,
  '3': XK.F3,
  '4': XK.F4,
  '5': XK.F5,
  '6': XK.F6,
  '7': XK.F7,
  '8': XK.F8,
  '9': XK.F9,
  '0': XK.F10,
  '-': XK.F11,
  '=': XK.F12,
};

const FN_SPECIAL_MAP: Record<number, number> = {
  [XK.BackSpace]: XK.Delete,
  [XK.Left]: XK.Home,
  [XK.Right]: XK.End,
  [XK.Up]: XK.PageUp,
  [XK.Down]: XK.PageDown,
};

export interface KeyEventStep {
  keysym: number;
  down: boolean;
}

export type ResolvedInputAction =
  | { kind: 'keys'; events: KeyEventStep[]; shouldConsumeLatched: boolean }
  | { kind: 'inject_text'; text: string; shouldConsumeLatched: boolean };

/**
 * Termux-style 3-state sticky modifier tap transition:
 * - off -> latched (auto-releases after next key)
 * - latched + quick double tap (<= 380ms) -> locked (stays held until tapped again)
 * - latched + slow tap -> off
 * - locked -> off
 */
export function tapStickyModifier(
  states: ModifierStates,
  mod: StickyModifier,
  isDoubleTap: boolean,
): ModifierStates {
  const cur = states[mod];
  let next: StickyState;
  if (cur === 'off') {
    next = 'latched';
  } else if (cur === 'latched') {
    next = isDoubleTap ? 'locked' : 'off';
  } else {
    next = 'off';
  }
  return { ...states, [mod]: next };
}

/**
 * Long press directly toggles a sticky modifier between locked and off.
 */
export function longPressStickyModifier(
  states: ModifierStates,
  mod: StickyModifier,
): ModifierStates {
  const next: StickyState = states[mod] === 'locked' ? 'off' : 'locked';
  return { ...states, [mod]: next };
}

/**
 * Releases all latched (one-shot) modifiers while keeping locked modifiers active.
 */
export function consumeLatchedModifiers(states: ModifierStates): ModifierStates {
  let changed = false;
  const next = { ...states };
  for (const key of Object.keys(next) as StickyModifier[]) {
    if (next[key] === 'latched') {
      next[key] = 'off';
      changed = true;
    }
  }
  return changed ? next : states;
}

export function hasAnyActiveModifier(states: ModifierStates): boolean {
  return (
    states.ctrl !== 'off' ||
    states.alt !== 'off' ||
    states.shift !== 'off' ||
    states.meta !== 'off' ||
    states.fn !== 'off'
  );
}

function activeHardwareModifiers(states: ModifierStates): number[] {
  const list: number[] = [];
  for (const mod of MODIFIER_ORDER) {
    if (states[mod] !== 'off') {
      list.push(MODIFIER_KEYSYMS[mod]);
    }
  }
  return list;
}

/**
 * Builds the exact RFB key-down / key-up sequence for a special X11 KeySym
 * wrapped by any currently active sticky modifiers (and FN remapping).
 */
export function buildKeySymEvents(
  rawKeysym: number,
  states: ModifierStates,
): { events: KeyEventStep[]; shouldConsumeLatched: boolean } {
  const effectiveKeysym =
    states.fn !== 'off' && FN_SPECIAL_MAP[rawKeysym] !== undefined
      ? FN_SPECIAL_MAP[rawKeysym]
      : rawKeysym;

  const mods = activeHardwareModifiers(states);
  const events: KeyEventStep[] = [];
  for (const m of mods) {
    events.push({ keysym: m, down: true });
  }
  events.push({ keysym: effectiveKeysym, down: true });
  events.push({ keysym: effectiveKeysym, down: false });
  for (let i = mods.length - 1; i >= 0; i -= 1) {
    events.push({ keysym: mods[i], down: false });
  }
  return {
    events,
    shouldConsumeLatched: hasAnyActiveModifier(states),
  };
}

/**
 * Resolves committed text from the mobile IME bridge:
 * - Single ASCII char with CTRL/ALT/META/FN/SHIFT active -> RFB KeySym chord.
 * - Pure ASCII string with no modifiers -> fast RFB KeySym sequence.
 * - Any non-ASCII (Chinese, Japanese, Emoji) -> lossless UTF-8 inject_text over /ws/control.
 */
export function resolveCommittedText(
  text: string,
  states: ModifierStates,
): ResolvedInputAction {
  if (!text) {
    return { kind: 'keys', events: [], shouldConsumeLatched: false };
  }

  const hasChordMod =
    states.ctrl !== 'off' ||
    states.alt !== 'off' ||
    states.meta !== 'off' ||
    states.fn !== 'off';

  // Single-character input (typical soft keyboard keypress)
  if (text.length === 1) {
    const ch = text;
    const code = ch.charCodeAt(0);

    if (ch === '\n' || ch === '\r') {
      const res = buildKeySymEvents(XK.Return, states);
      return { kind: 'keys', ...res };
    }
    if (ch === '\t') {
      const res = buildKeySymEvents(XK.Tab, states);
      return { kind: 'keys', ...res };
    }

    if (states.fn !== 'off' && FN_CHAR_MAP[ch] !== undefined) {
      const res = buildKeySymEvents(FN_CHAR_MAP[ch], states);
      return { kind: 'keys', ...res };
    }

    if (code >= 0x20 && code <= 0x7e) {
      // If user held Shift sticky key and typed lowercase letter, uppercase the keysym too
      // so X11 receives both Shift_L and uppercase KeySym reliably.
      const effectiveCode =
        states.shift !== 'off' && code >= 0x61 && code <= 0x7a ? code - 32 : code;
      const res = buildKeySymEvents(effectiveCode, states);
      return { kind: 'keys', ...res };
    }
  }

  // Multi-character pure ASCII with no chord modifiers: send as RFB keysyms directly
  if (!hasChordMod && /^[\x20-\x7e\n\r\t]+$/.test(text)) {
    const events: KeyEventStep[] = [];
    for (let i = 0; i < text.length; i += 1) {
      const ch = text[i];
      const ks = ch === '\n' || ch === '\r' ? XK.Return : ch === '\t' ? XK.Tab : ch.charCodeAt(0);
      events.push({ keysym: ks, down: true }, { keysym: ks, down: false });
    }
    return { kind: 'keys', events, shouldConsumeLatched: states.shift === 'latched' };
  }

  // Non-ASCII (CJK, Emoji, accented Unicode) -> lossless UTF-8 clipboard+paste via /ws/control
  return {
    kind: 'inject_text',
    text,
    shouldConsumeLatched: hasAnyActiveModifier(states),
  };
}
