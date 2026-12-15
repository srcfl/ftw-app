import { describe, expect, it } from 'vitest'
import { CHARGE_UNSET, chargeChoices, chargeKey, chargeLabel, chargeOf } from './car-charge'

describe("the most a car charges at", () => {
  it('offers what cars are sold with, in whole amps, with nothing chosen first', () => {
    expect(chargeChoices().map((c) => [chargeLabel(c).replace(/ /g, ' '), c.maxW])).toEqual([
      ['Not set', 0],
      ['3.7 kW, one phase', 3_680],
      ['7.4 kW, one phase', 7_360],
      ['7.4 kW, two phases', 7_360],
      ['11 kW, three phases', 11_040],
      ['22 kW, three phases', 22_080],
    ])
    for (const c of chargeChoices().slice(1)) expect(c.maxW % (230 * c.phases)).toBe(0)
  })

  it('keeps a value the box got elsewhere as a choice of its own', () => {
    const own = { maxW: 6_600, phases: 1 }
    expect(chargeChoices(own)).toHaveLength(7)
    expect(chargeLabel(chargeChoices(own).at(-1)!).replace(/ /g, ' ')).toBe('6.6 kW, one phase')
    expect(chargeChoices({ maxW: 7_360, phases: 2 })).toHaveLength(6)
  })

  it('reads a choice back from its key', () => {
    for (const c of chargeChoices()) expect(chargeOf(chargeKey(c))).toEqual(c)
    expect(chargeOf(chargeKey(CHARGE_UNSET))).toEqual(CHARGE_UNSET)
  })
})
