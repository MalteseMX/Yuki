import * as Clipboard from 'expo-clipboard';
import { useCallback, useEffect, useRef, useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import Animated, { useAnimatedStyle } from 'react-native-reanimated';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { JellyPressable } from '@/components/glass/jelly-pressable';
import { LiquidGlassSurface } from '@/components/glass/liquid-glass-surface';
import { AppIcon } from '@/components/ui/app-icon';
import { AppText as Text, AppTextInput } from '@/components/ui/app-text';
import { useIme } from '@/components/ui/ime-provider';
import { hapticLongPress, hapticTap, hapticToggle } from '@/lib/haptics';
import { useAppTranslation } from '@/lib/i18n/provider';
import { concentric, PALETTES, Radii } from '@/theme/tokens';
import {
  buildKeySymEvents,
  consumeLatchedModifiers,
  INITIAL_MODIFIER_STATES,
  longPressStickyModifier,
  resolveCommittedText,
  tapStickyModifier,
  XK,
  type KeyEventStep,
  type ModifierStates,
  type StickyModifier,
} from './keysym';

const HUD = PALETTES.dark;

const IME_SENTINEL = '\u200B';
const DOUBLE_TAP_WINDOW_MS = 380;

export interface StickyKeyboardBarProps {
  visible: boolean;
  imeFocused: boolean;
  onImeFocusedChange: (focused: boolean) => void;
  onSendKeySteps: (steps: KeyEventStep[]) => void;
  onInjectText: (text: string) => void;
  onClose?: () => void;
}

interface ActionKeyDef {
  id: string;
  label: string;
  keysym: number;
}

const FN_ROW_KEYS: ActionKeyDef[] = [
  { id: 'f1', label: 'F1', keysym: XK.F1 },
  { id: 'f2', label: 'F2', keysym: XK.F2 },
  { id: 'f3', label: 'F3', keysym: XK.F3 },
  { id: 'f4', label: 'F4', keysym: XK.F4 },
  { id: 'f5', label: 'F5', keysym: XK.F5 },
  { id: 'f6', label: 'F6', keysym: XK.F6 },
  { id: 'f7', label: 'F7', keysym: XK.F7 },
  { id: 'f8', label: 'F8', keysym: XK.F8 },
  { id: 'f9', label: 'F9', keysym: XK.F9 },
  { id: 'f10', label: 'F10', keysym: XK.F10 },
  { id: 'f11', label: 'F11', keysym: XK.F11 },
  { id: 'f12', label: 'F12', keysym: XK.F12 },
  { id: 'home', label: 'HOME', keysym: XK.Home },
  { id: 'end', label: 'END', keysym: XK.End },
  { id: 'pgup', label: 'PGUP', keysym: XK.PageUp },
  { id: 'pgdn', label: 'PGDN', keysym: XK.PageDown },
  { id: 'del', label: 'DEL', keysym: XK.Delete },
  { id: 'ins', label: 'INS', keysym: XK.Insert },
];

export function StickyKeyboardBar({
  visible,
  imeFocused,
  onImeFocusedChange,
  onSendKeySteps,
  onInjectText,
}: StickyKeyboardBarProps) {
  const { t } = useAppTranslation();
  const insets = useSafeAreaInsets();
  const { height: imeHeight } = useIme();

  const [modifiers, setModifiers] = useState<ModifierStates>(INITIAL_MODIFIER_STATES);
  const [extraRowOpen, setExtraRowOpen] = useState(false);
  const [bridgeValue, setBridgeValue] = useState(IME_SENTINEL);

  const modifiersRef = useRef<ModifierStates>(INITIAL_MODIFIER_STATES);
  const lastTapAtRef = useRef<Partial<Record<StickyModifier, number>>>({});
  const inputRef = useRef<{ focus: () => void; blur: () => void } | null>(null);

  const updateModifiers = useCallback((next: ModifierStates) => {
    modifiersRef.current = next;
    setModifiers(next);
  }, []);

  useEffect(() => {
    if (!visible) {
      inputRef.current?.blur();
      return;
    }
    if (imeFocused) {
      const timer = setTimeout(() => {
        inputRef.current?.focus();
      }, 40);
      return () => clearTimeout(timer);
    }
    inputRef.current?.blur();
  }, [visible, imeFocused]);

  const sendSpecialKey = useCallback(
    (keysym: number) => {
      hapticTap();
      const { events, shouldConsumeLatched } = buildKeySymEvents(keysym, modifiersRef.current);
      if (events.length > 0) {
        onSendKeySteps(events);
      }
      if (shouldConsumeLatched) {
        updateModifiers(consumeLatchedModifiers(modifiersRef.current));
      }
    },
    [onSendKeySteps, updateModifiers],
  );

  const handleModifierPress = useCallback(
    (mod: StickyModifier) => {
      const now = Date.now();
      const prevTap = lastTapAtRef.current[mod] ?? 0;
      const isDoubleTap = now - prevTap <= DOUBLE_TAP_WINDOW_MS;
      lastTapAtRef.current[mod] = now;

      const next = tapStickyModifier(modifiersRef.current, mod, isDoubleTap);
      hapticToggle(next[mod] !== 'off');
      updateModifiers(next);
    },
    [updateModifiers],
  );

  const handleModifierLongPress = useCallback(
    (mod: StickyModifier) => {
      hapticLongPress();
      const next = longPressStickyModifier(modifiersRef.current, mod);
      updateModifiers(next);
    },
    [updateModifiers],
  );

  const handleBridgeChangeText = useCallback(
    (nextText: string) => {
      // Backspace deleted the sentinel character
      if (nextText.length === 0) {
        sendSpecialKey(XK.BackSpace);
        setBridgeValue(IME_SENTINEL);
        return;
      }

      // Extract inserted text cleanly regardless of cursor position around sentinel
      const cleaned = nextText.replaceAll(IME_SENTINEL, '');
      setBridgeValue(IME_SENTINEL);
      if (!cleaned) return;

      const resolved = resolveCommittedText(cleaned, modifiersRef.current);
      if (resolved.kind === 'keys') {
        if (resolved.events.length > 0) {
          onSendKeySteps(resolved.events);
        }
      } else {
        onInjectText(resolved.text);
      }

      if (resolved.shouldConsumeLatched) {
        updateModifiers(consumeLatchedModifiers(modifiersRef.current));
      }
    },
    [onInjectText, onSendKeySteps, sendSpecialKey, updateModifiers],
  );

  const handlePasteClipboard = useCallback(async () => {
    hapticTap();
    try {
      const text = await Clipboard.getStringAsync();
      if (text) {
        onInjectText(text);
      }
    } catch {
      // ignore clipboard read errors
    }
  }, [onInjectText]);

  const dockStyle = useAnimatedStyle(() => {
    const kb = imeHeight.get();
    const bottom = kb > 0 ? kb + 6 : Math.max(insets.bottom, 10) + 6;
    return {
      bottom,
    };
  });

  if (!visible) return null;

  const showFnRow = extraRowOpen || modifiers.fn !== 'off';

  const renderStickyChip = (mod: StickyModifier, label: string) => {
    const state = modifiers[mod];
    const isLatched = state === 'latched';
    const isLocked = state === 'locked';
    const bg = isLocked ? HUD.accent : isLatched ? HUD.accentSoft : HUD.fillSubtle;
    const textColor = isLocked ? '#FFFFFF' : isLatched ? HUD.accent : HUD.text;

    return (
      <JellyPressable
        key={mod}
        compact
        onPress={() => handleModifierPress(mod)}
        onLongPress={() => handleModifierLongPress(mod)}
        accessibilityRole="button"
        accessibilityState={{ selected: state !== 'off' }}
        accessibilityLabel={`${label} ${state}`}
        style={[styles.keyChip, styles.modChip, { backgroundColor: bg }]}
      >
        <Text style={[styles.keyText, { color: textColor }]}>{label}</Text>
        {isLocked ? <View style={styles.lockDot} /> : null}
      </JellyPressable>
    );
  };

  const renderActionChip = (keyId: string, label: string, keysym: number, wide = false) => (
    <JellyPressable
      key={keyId}
      compact
      onPress={() => sendSpecialKey(keysym)}
      accessibilityRole="button"
      accessibilityLabel={label}
      style={[styles.keyChip, wide && styles.modChip, { backgroundColor: HUD.fillSubtle }]}
    >
      <Text style={[styles.keyText, { color: HUD.text }]}>{label}</Text>
    </JellyPressable>
  );

  return (
    <Animated.View style={[styles.dockWrapper, dockStyle]} pointerEvents="box-none">
      {/* Hidden IME bridge receiving system soft keyboard & Chinese/Emoji compositions */}
      <AppTextInput
        ref={inputRef as never}
        value={bridgeValue}
        onChangeText={handleBridgeChangeText}
        onSubmitEditing={() => sendSpecialKey(XK.Return)}
        onBlur={() => onImeFocusedChange(false)}
        onFocus={() => onImeFocusedChange(true)}
        autoCorrect={false}
        autoCapitalize="none"
        spellCheck={false}
        blurOnSubmit={false}
        returnKeyType="send"
        style={styles.hiddenBridge}
      />

      <LiquidGlassSurface
        variant="island"
        tone="dark"
        floating
        radius={Radii.card}
        contentStyle={styles.barSurface}
      >
        {showFnRow ? (
          <ScrollView
            horizontal
            showsHorizontalScrollIndicator={false}
            keyboardShouldPersistTaps="always"
            contentContainerStyle={styles.rowContent}
          >
            <JellyPressable
              compact
              onPress={handlePasteClipboard}
              accessibilityRole="button"
              accessibilityLabel={t('desktop.pasteClipboard')}
              style={[styles.keyChip, styles.modChip, { backgroundColor: HUD.accentSoft }]}
            >
              <AppIcon name="copy" size={13} color={HUD.accent} />
              <Text style={[styles.keyText, { color: HUD.accent }]}>
                {t('desktop.paste')}
              </Text>
            </JellyPressable>
            {FN_ROW_KEYS.map((item) => renderActionChip(item.id, item.label, item.keysym))}
          </ScrollView>
        ) : null}

        <ScrollView
          horizontal
          showsHorizontalScrollIndicator={false}
          keyboardShouldPersistTaps="always"
          contentContainerStyle={styles.rowContent}
        >
          {renderActionChip('esc', 'ESC', XK.Escape, true)}
          {renderActionChip('tab', 'TAB', XK.Tab, true)}
          {renderStickyChip('ctrl', 'CTRL')}
          {renderStickyChip('alt', 'ALT')}
          {renderStickyChip('shift', 'SHIFT')}
          {renderStickyChip('meta', 'SUPER')}
          {renderStickyChip('fn', 'FN')}
          {renderActionChip('left', '←', XK.Left)}
          {renderActionChip('up', '↑', XK.Up)}
          {renderActionChip('down', '↓', XK.Down)}
          {renderActionChip('right', '→', XK.Right)}
          {renderActionChip('bs', '⌫', XK.BackSpace)}
          {renderActionChip('ret', '⏎', XK.Return)}
          <JellyPressable
            compact
            onPress={() => {
              hapticTap();
              setExtraRowOpen((prev) => !prev);
            }}
            accessibilityRole="button"
            accessibilityLabel={t('desktop.moreKeys')}
            style={[
              styles.keyChip,
              { backgroundColor: showFnRow ? HUD.accentSoft : HUD.fillSubtle },
            ]}
          >
            <Text
              style={[
                styles.keyText,
                { color: showFnRow ? HUD.accent : HUD.textSecondary },
              ]}
            >
              {showFnRow ? 'F1–12 ▾' : 'F1–12 ▴'}
            </Text>
          </JellyPressable>
          <JellyPressable
            compact
            onPress={() => {
              hapticTap();
              if (imeFocused) {
                inputRef.current?.blur();
                onImeFocusedChange(false);
              } else {
                onImeFocusedChange(true);
                inputRef.current?.focus();
              }
            }}
            accessibilityRole="button"
            accessibilityLabel={t('desktop.toggleIme')}
            style={[
              styles.keyChip,
              styles.modChip,
              { backgroundColor: imeFocused ? HUD.accent : HUD.fillSubtle },
            ]}
          >
            <AppIcon
              name="keyboard"
              size={15}
              color={imeFocused ? '#FFFFFF' : HUD.text}
            />
          </JellyPressable>
        </ScrollView>
      </LiquidGlassSurface>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  dockWrapper: {
    position: 'absolute',
    left: 10,
    right: 10,
    zIndex: 30,
  },
  hiddenBridge: {
    position: 'absolute',
    width: 1,
    height: 1,
    opacity: 0.01,
    left: -1000,
    top: 0,
  },
  barSurface: {
    paddingVertical: 8,
    paddingHorizontal: 8,
    gap: 6,
  },
  rowContent: {
    flexDirection: 'row',
    alignItems: 'center',
    gap: 6,
  },
  keyChip: {
    minWidth: 36,
    height: 34,
    paddingHorizontal: 9,
    borderRadius: concentric(Radii.card, 8),
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'center',
    gap: 4,
  },
  modChip: {
    minWidth: 46,
    paddingHorizontal: 10,
  },
  keyText: {
    fontWeight: '700',
    fontSize: 12,
    lineHeight: 16,
    letterSpacing: 0.2,
  },
  lockDot: {
    width: 5,
    height: 5,
    borderRadius: 3,
    backgroundColor: '#FFFFFF',
  },
});
