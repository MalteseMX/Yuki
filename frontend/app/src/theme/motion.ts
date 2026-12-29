import type { WithSpringConfig } from 'react-native-reanimated';

/** Critically damped press feedback: crisp, tactile, zero rubber bounce */
export const SPRING_JELLY_PRESS: WithSpringConfig = {
  damping: 26,
  stiffness: 380,
  mass: 0.8,
};

/** Floating island & sheet morphing: smooth, settled without overshoot */
export const SPRING_ISLAND_MORPH: WithSpringConfig = {
  damping: 28,
  stiffness: 320,
  mass: 0.9,
};

/** New message bubble entrance: brief, light settle */
export const SPRING_BUBBLE_POP: WithSpringConfig = {
  damping: 24,
  stiffness: 340,
  mass: 0.75,
};

/** Press-in deceleration */
export const SPRING_JELLY_SQUISH: WithSpringConfig = {
  damping: 28,
  stiffness: 460,
  mass: 0.65,
};

/** Time picker wheel detent snap */
export const SPRING_WHEEL: WithSpringConfig = {
  damping: 26,
  stiffness: 300,
  mass: 0.75,
};
