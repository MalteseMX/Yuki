import assert from 'node:assert/strict';
import test from 'node:test';
import {
  buildKeySymEvents,
  consumeLatchedModifiers,
  INITIAL_MODIFIER_STATES,
  longPressStickyModifier,
  resolveCommittedText,
  tapStickyModifier,
  XK,
} from '../src/components/desktop/keysym.ts';

test('Termux 3-state sticky modifier transitions: off -> latched -> locked -> off', () => {
  let state = INITIAL_MODIFIER_STATES;

  state = tapStickyModifier(state, 'ctrl', false);
  assert.equal(state.ctrl, 'latched');

  state = tapStickyModifier(state, 'ctrl', true);
  assert.equal(state.ctrl, 'locked');

  state = tapStickyModifier(state, 'shift', false);
  assert.equal(state.shift, 'latched');
  const consumed = consumeLatchedModifiers(state);
  assert.equal(consumed.ctrl, 'locked');
  assert.equal(consumed.shift, 'off');

  const released = tapStickyModifier(consumed, 'ctrl', false);
  assert.equal(released.ctrl, 'off');

  const lockedAlt = longPressStickyModifier(released, 'alt');
  assert.equal(lockedAlt.alt, 'locked');
  assert.equal(longPressStickyModifier(lockedAlt, 'alt').alt, 'off');
});

test('CTRL+C emits Control_L down, c down, c up, Control_L up and consumes latched', () => {
  const ctrlLatched = tapStickyModifier(INITIAL_MODIFIER_STATES, 'ctrl', false);
  const res = resolveCommittedText('c', ctrlLatched);
  assert.equal(res.kind, 'keys');
  assert.equal(res.shouldConsumeLatched, true);
  assert.deepEqual(res.events, [
    { keysym: XK.Control_L, down: true },
    { keysym: 'c'.charCodeAt(0), down: true },
    { keysym: 'c'.charCodeAt(0), down: false },
    { keysym: XK.Control_L, down: false },
  ]);
});

test('FN remaps number keys to F1-F12 and arrows/backspace to navigation keys', () => {
  const fnLatched = tapStickyModifier(INITIAL_MODIFIER_STATES, 'fn', false);

  const f5 = resolveCommittedText('5', fnLatched);
  assert.equal(f5.kind, 'keys');
  assert.deepEqual(f5.events, [
    { keysym: XK.F5, down: true },
    { keysym: XK.F5, down: false },
  ]);

  const f12 = resolveCommittedText('=', fnLatched);
  assert.equal(f12.kind, 'keys');
  assert.deepEqual(f12.events, [
    { keysym: XK.F12, down: true },
    { keysym: XK.F12, down: false },
  ]);

  const del = buildKeySymEvents(XK.BackSpace, fnLatched);
  assert.deepEqual(del.events, [
    { keysym: XK.Delete, down: true },
    { keysym: XK.Delete, down: false },
  ]);

  const home = buildKeySymEvents(XK.Left, fnLatched);
  assert.deepEqual(home.events, [
    { keysym: XK.Home, down: true },
    { keysym: XK.Home, down: false },
  ]);
});

test('Chinese and Emoji input route to lossless inject_text control channel', () => {
  const res = resolveCommittedText('你好 Yuki 🚀', INITIAL_MODIFIER_STATES);
  assert.equal(res.kind, 'inject_text');
  assert.equal(res.text, '你好 Yuki 🚀');
});
