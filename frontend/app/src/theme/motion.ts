import type { WithSpringConfig } from 'react-native-reanimated';

/** 果冻按压/回弹：轻微 Q 弹过冲，用于按钮、Bento 卡片、胶囊切换 */
export const SPRING_JELLY_PRESS: WithSpringConfig = {
  damping: 12,
  stiffness: 320,
  mass: 0.75,
};

/** 岛屿形变展开：灵动干脆、柔和过冲，用于顶部灵动岛与玻璃浮层 */
export const SPRING_ISLAND_MORPH: WithSpringConfig = {
  damping: 16,
  stiffness: 260,
  mass: 0.9,
};

/** 原子短气泡入场：轻快弹入 */
export const SPRING_BUBBLE_POP: WithSpringConfig = {
  damping: 14,
  stiffness: 280,
  mass: 0.7,
};

/** 按压瞬间果冻形变（快速压扁） */
export const SPRING_JELLY_SQUISH: WithSpringConfig = {
  damping: 18,
  stiffness: 420,
  mass: 0.6,
};

/** 滚轮磁吸刻度回弹 */
export const SPRING_WHEEL: WithSpringConfig = {
  damping: 22,
  stiffness: 280,
  mass: 0.72,
};
