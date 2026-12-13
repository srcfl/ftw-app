/* The most a car's own charger takes, and on how many phases: the iPhone's
 * CarCharge. The plan holds to it when the house charger gives more. 0 and 0
 * is a car nobody has set, planned at the charger's power.
 */

import { power } from './car'

export interface CarCharge {
  maxW: number
  phases: number
}

export const CHARGE_UNSET: CarCharge = { maxW: 0, phases: 0 }

/**
 * What cars are sold with. The watts are whole amps at 230 V, so 11 kW is
 * the 16 A step and not the one below it. Some cars, VW's among them, take
 * 7.4 kW on two phases.
 */
export const CHARGES: readonly CarCharge[] = [
  { maxW: 3_680, phases: 1 },
  { maxW: 7_360, phases: 1 },
  { maxW: 7_360, phases: 2 },
  { maxW: 11_040, phases: 3 },
  { maxW: 22_080, phases: 3 },
]

const SOLD: Record<number, string> = { 3_680: '3.7', 7_360: '7.4', 11_040: '11', 22_080: '22' }
const PHASES: Record<number, string> = { 1: 'one phase', 2: 'two phases', 3: 'three phases' }

/** One choice as a select's value, and back. */
export const chargeKey = (c: CarCharge): string => `${c.maxW}/${c.phases}`

export function chargeOf(key: string): CarCharge {
  const [maxW, phases] = key.split('/')
  return { maxW: Number(maxW), phases: Number(phases) }
}

/** The choices for a car. One the box got elsewhere, such as from an assistant, keeps a row of its own. */
export function chargeChoices(current: CarCharge = CHARGE_UNSET): CarCharge[] {
  const all = [CHARGE_UNSET, ...CHARGES]
  return all.some((c) => chargeKey(c) === chargeKey(current)) ? all : [...all, { maxW: current.maxW, phases: current.phases }]
}

/** "11 kW, three phases", with the figure a car is sold with. */
export function chargeLabel(c: CarCharge): string {
  const kw = c.maxW > 0 ? (SOLD[c.maxW] ? `${SOLD[c.maxW]} kW` : power(c.maxW)) : null
  return [kw, PHASES[c.phases]].filter(Boolean).join(', ') || 'Not set'
}
