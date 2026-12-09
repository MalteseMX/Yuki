import { MaterialCommunityIcons } from '@expo/vector-icons';
import { SymbolView, type SFSymbol } from 'expo-symbols';
import type { ComponentProps } from 'react';
import { Platform } from 'react-native';

type MCIName = ComponentProps<typeof MaterialCommunityIcons>['name'];

export type AppIconName =
  | 'chat'
  | 'chat-filled'
  | 'compass'
  | 'compass-filled'
  | 'person'
  | 'person-filled'
  | 'plus'
  | 'search'
  | 'back'
  | 'chevron-right'
  | 'send'
  | 'attach'
  | 'image'
  | 'camera'
  | 'document'
  | 'pin'
  | 'pin-filled'
  | 'clock'
  | 'clock-filled'
  | 'sparkles'
  | 'globe'
  | 'extension'
  | 'bell'
  | 'sun'
  | 'moon'
  | 'contrast'
  | 'trash'
  | 'edit'
  | 'check'
  | 'close'
  | 'stop'
  | 'refresh'
  | 'logout'
  | 'lock'
  | 'mail'
  | 'key'
  | 'brain'
  | 'more'
  | 'link'
  | 'reply'
  | 'copy'
  | 'chevron-down'
  | 'chevron-up'
  | 'code'
  | 'phone'
  | 'trending'
  | 'flame'
  | 'game'
  | 'film'
  | 'planet'
  | 'desktop'
  | 'cafe'
  | 'wallet'
  | 'eye'
  | 'eye-off'
  | 'share'
  | 'keyboard'
  | 'expand'
  | 'contract'
  | 'pause'
  | 'hand'
  | 'cursor'
  | 'rotate';

interface IconEntry {
  mci: MCIName;
  sf: SFSymbol;
  rotate?: string;
}

const ICON_MAP: Record<AppIconName, IconEntry> = {
  chat: { mci: 'chat-processing-outline', sf: 'bubble.left.and.bubble.right' },
  'chat-filled': { mci: 'chat-processing', sf: 'bubble.left.and.bubble.right.fill' },
  compass: { mci: 'compass-outline', sf: 'safari' },
  'compass-filled': { mci: 'compass', sf: 'safari.fill' },
  person: { mci: 'account-circle-outline', sf: 'person.crop.circle' },
  'person-filled': { mci: 'account-circle', sf: 'person.crop.circle.fill' },
  plus: { mci: 'plus', sf: 'plus' },
  search: { mci: 'magnify', sf: 'magnifyingglass' },
  back: { mci: 'chevron-left', sf: 'chevron.left' },
  'chevron-right': { mci: 'chevron-right', sf: 'chevron.right' },
  send: { mci: 'arrow-up', sf: 'arrow.up' },
  attach: { mci: 'plus-circle-outline', sf: 'plus.circle' },
  image: { mci: 'image-outline', sf: 'photo' },
  camera: { mci: 'camera-outline', sf: 'camera' },
  document: { mci: 'file-document-outline', sf: 'doc.text' },
  pin: { mci: 'pin-outline', sf: 'pin', rotate: '45deg' },
  'pin-filled': { mci: 'pin', sf: 'pin.fill', rotate: '45deg' },
  clock: { mci: 'clock-outline', sf: 'alarm' },
  'clock-filled': { mci: 'clock', sf: 'alarm.fill' },
  sparkles: { mci: 'creation-outline', sf: 'sparkles' },
  globe: { mci: 'web', sf: 'globe' },
  extension: { mci: 'puzzle-outline', sf: 'puzzlepiece.extension' },
  bell: { mci: 'bell-outline', sf: 'bell' },
  sun: { mci: 'white-balance-sunny', sf: 'sun.max' },
  moon: { mci: 'weather-night', sf: 'moon' },
  contrast: { mci: 'contrast-circle', sf: 'circle.lefthalf.filled' },
  trash: { mci: 'trash-can-outline', sf: 'trash' },
  edit: { mci: 'square-edit-outline', sf: 'pencil' },
  check: { mci: 'check', sf: 'checkmark' },
  close: { mci: 'close', sf: 'xmark' },
  stop: { mci: 'stop-circle', sf: 'stop.circle.fill' },
  refresh: { mci: 'refresh', sf: 'arrow.clockwise' },
  logout: { mci: 'logout', sf: 'rectangle.portrait.and.arrow.right' },
  lock: { mci: 'lock-outline', sf: 'lock' },
  mail: { mci: 'email-outline', sf: 'envelope' },
  key: { mci: 'key-outline', sf: 'key' },
  brain: { mci: 'lightbulb-outline', sf: 'brain.head.profile' },
  more: { mci: 'dots-horizontal', sf: 'ellipsis' },
  link: { mci: 'link-variant', sf: 'link' },
  reply: { mci: 'reply-outline', sf: 'arrowshape.turn.up.left' },
  copy: { mci: 'content-copy', sf: 'doc.on.doc' },
  'chevron-down': { mci: 'chevron-down', sf: 'chevron.down' },
  'chevron-up': { mci: 'chevron-up', sf: 'chevron.up' },
  code: { mci: 'code-tags', sf: 'chevron.left.forwardslash.chevron.right' },
  phone: { mci: 'cellphone', sf: 'iphone' },
  trending: { mci: 'trending-up', sf: 'chart.line.uptrend.xyaxis' },
  flame: { mci: 'fire', sf: 'flame' },
  game: { mci: 'gamepad-variant-outline', sf: 'gamecontroller' },
  film: { mci: 'filmstrip', sf: 'film' },
  planet: { mci: 'earth', sf: 'globe.asia.australia' },
  desktop: { mci: 'monitor', sf: 'display' },
  cafe: { mci: 'coffee-outline', sf: 'cup.and.saucer' },
  wallet: { mci: 'wallet-outline', sf: 'creditcard' },
  eye: { mci: 'eye-outline', sf: 'eye' },
  'eye-off': { mci: 'eye-off-outline', sf: 'eye.slash' },
  share: { mci: 'share-variant-outline', sf: 'square.and.arrow.up' },
  keyboard: { mci: 'keyboard-outline', sf: 'keyboard' },
  expand: { mci: 'arrow-expand', sf: 'arrow.up.left.and.arrow.down.right' },
  contract: { mci: 'arrow-collapse', sf: 'arrow.down.right.and.arrow.up.left' },
  pause: { mci: 'pause-circle-outline', sf: 'pause.circle' },
  hand: { mci: 'hand-back-left-outline', sf: 'hand.point.up.left' },
  cursor: { mci: 'cursor-default-outline', sf: 'cursorarrow' },
  rotate: { mci: 'screen-rotation', sf: 'rectangle.landscape.rotate' },
};

interface AppIconProps {
  name: AppIconName;
  size?: number;
  color: string;
}

export function AppIcon({ name, size = 20, color }: AppIconProps) {
  const entry = ICON_MAP[name];
  const rotateStyle = entry.rotate ? { transform: [{ rotate: entry.rotate }] } : undefined;
  const vectorIcon = (
    <MaterialCommunityIcons name={entry.mci} size={size} color={color} style={rotateStyle} />
  );

  if (Platform.OS === 'ios') {
    return (
      <SymbolView
        name={entry.sf}
        size={size}
        tintColor={color}
        resizeMode="scaleAspectFit"
        fallback={vectorIcon}
      />
    );
  }
  return vectorIcon;
}
