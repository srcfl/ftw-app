/* One command from the car page, tap to outcome, from the iPhone's
 * CarTextTests (the receipt), CarFlowTests (what MEASURED means) and
 * ChargeControlsTests (the speed, the home battery and the solar switch). */

import { describe, expect, it } from 'vitest'
import { toLoadpoint, type WireLoadpoint } from './ev'
import { receiptLine } from './receipt-log'
import {
  batteryHint,
  boostRefusal,
  boostStopped,
  chargeTimes,
  carRefusal,
  durationText,
  endsNote,
  failure,
  holdChoice,
  leftS,
  measuresAsk,
  refusal,
  reserveStep,
  runningNote,
  speedText,
  startNote,
  stepReceipt,
  stepText,
  stepTone,
  surplusRefusal,
  tapSends,
  timeText,
  type Step,
} from './car-command'
import type { CmdResult } from '$lib/protocol/messages'
import { CommandError } from '$lib/protocol/session'

const lp = (w: WireLoadpoint) => toLoadpoint({ id: 'a', ...w })
const rejected = (code: string, args: Record<string, unknown> = {}): CmdResult => ({ cmdId: 'c', state: 'rejected', error: { code, args } })

describe('the receipt follows the ack and the result', () => {
  it('walks a level from sending to what the box did', () => {
    const sending: Step = { ask: { kind: 'level', pct: 40 }, acked: false, measured: false, result: null }
    expect(stepTone(sending)).toBe('working')
    expect(stepText(sending, null)).toBe('Sending 40 % to FTW…')
    expect(receiptLine(stepReceipt(sending, null))).toBe('SENT ▸ ACCEPTED ▸ CONFIRMED')

    const received = { ...sending, acked: true }
    expect(stepText(received, null)).toBe('FTW received 40 %.')

    const done: Step = { ...received, result: { kind: 'applied', observed: 0.4 } }
    expect(stepTone(done)).toBe('done')
    expect(stepText(done, null)).toBe('FTW now plans from 40 %.')
    expect(stepReceipt(done, null).confirmed).toBe(true)

    const superseded: Step = { ...received, result: { kind: 'superseded', observed: 0.45 } }
    expect(stepTone(superseded)).toBe('warning')
    expect(stepText(superseded, null)).toBe('FTW kept 45 %. A newer level came first.')
  })

  it('says a refusal in the last slot, and a command that never arrived', () => {
    const unconfirmed: Step = { ask: { kind: 'chargeNow' }, acked: true, measured: false, result: { kind: 'unconfirmed', note: null } }
    expect(stepTone(unconfirmed)).toBe('warning')
    expect(stepText(unconfirmed, null)).toBe('FTW received it but has not confirmed the result yet.')

    const why = refusal(rejected('E_UNAVAILABLE', { reason: 'unplugged' }))
    expect(why).toBe('Plug the car in first. FTW takes a level only while the car is plugged in.')
    const refused: Step = { ask: { kind: 'level', pct: 40 }, acked: true, measured: false, result: { kind: 'refused', why } }
    expect(stepTone(refused)).toBe('failed')
    expect(stepText(refused, null)).toBe(why)
    const log = stepReceipt(refused, null)
    expect(receiptLine(log)).toBe('SENT ▸ ACCEPTED ▸ REFUSED')
    expect(log.refused).toBe(why)

    const lost: Step = { ask: { kind: 'chargeNow' }, acked: false, measured: false, result: { kind: 'refused', why: failure(new CommandError('E_NO_ACK', '')) } }
    expect(stepText(lost, null)).toBe('Did not reach FTW. Try again.')
    expect(stepReceipt(lost, null).accepted).toBe(false)
    expect(failure(new Error('no carrier'))).toBe('Not connected to FTW right now. Try again when the connection is back.')
  })

  it('counts Charge now done when the box holds it, and lets the charger say whether the car takes it', () => {
    const started: Step = { ask: { kind: 'chargeNow' }, acked: true, measured: false, result: { kind: 'applied', observed: 11_000 } }
    expect(stepText(started, null)).toBe('FTW started charging. Waiting for the car to draw power.')
    const drawing = lp({ plugged_in: true, manual_active: true, manual_charge_w: 11000, current_power_w: 11000, manual: { state: 'charging' } })
    expect(stepText(started, drawing)).toBe('Charging at 11 kW. The plan waits until you go back to it.')
    const refusing = lp({ plugged_in: true, manual_active: true, manual_charge_w: 11000, manual: { state: 'not_drawing' } })
    expect(stepText(started, refusing)).toBe("The car is not taking power. Check the car's charge limit.")
    const back: Step = { ask: { kind: 'resume' }, acked: true, measured: false, result: { kind: 'applied', observed: 0 } }
    expect(stepText(back, null)).toBe('Back to the plan. FTW decides when to charge.')
    const paused: Step = { ask: { kind: 'pause' }, acked: true, measured: false, result: { kind: 'applied', observed: 0 } }
    expect(stepText(paused, null)).toBe('Paused. The car will not charge until you choose.')
  })

  it('lights MEASURED on what was asked: drawing, still, or the plan’s own', () => {
    expect(measuresAsk({ kind: 'chargeNow' }, 7_400, false)).toBe(true)
    expect(measuresAsk({ kind: 'chargeNow' }, 42, false)).toBe(false)
    expect(measuresAsk({ kind: 'pause' }, 0, true)).toBe(true)
    expect(measuresAsk({ kind: 'pause' }, 7_400, false)).toBe(false)
    expect(measuresAsk({ kind: 'resume' }, 0, false)).toBe(true)
    expect(measuresAsk({ kind: 'resume' }, 11_000, true)).toBe(true)
    expect(measuresAsk({ kind: 'resume' }, 0, true)).toBe(false)
    expect(measuresAsk({ kind: 'level', pct: 60 }, 7_400, true)).toBe(false)
    const first: Step = { ask: { kind: 'chargeNow' }, acked: true, measured: false, result: { kind: 'superseded', observed: null } }
    expect(stepReceipt(first, null).refused).toBe('Something else changed charging first. Try again.')
  })
})

describe('the bar', () => {
  it('marks the box’s choice, none while it waits for one', () => {
    expect(holdChoice(lp({ plugged_in: true }))).toBe('plan')
    expect(holdChoice(lp({ plugged_in: true, manual_active: true, manual_charge_w: 7000 }))).toBe('chargeNow')
    expect(holdChoice(lp({ plugged_in: true, manual_active: true, manual_charge_w: 0 }))).toBe('pause')
    expect(holdChoice(lp({ plugged_in: true, manual_restore_unconfirmed: true }))).toBeNull()
  })

  it('sends nothing for the chosen one, except Charge now while the car draws nothing', () => {
    const holding = lp({ plugged_in: true, manual_active: true, manual_charge_w: 7000, current_power_w: 7000 })
    expect(tapSends('chargeNow', holding)).toBe(false)
    expect(tapSends('pause', holding)).toBe(true)
    const still = lp({ plugged_in: true, manual_active: true, manual_charge_w: 7000, current_power_w: 0 })
    expect(tapSends('chargeNow', still)).toBe(true)
    expect(tapSends('plan', lp({ plugged_in: true }))).toBe(false)
  })
})

describe('the charging controls', () => {
  const charger = lp({ min_charge_w: 4_140, max_charge_w: 11_000, phases: 3, voltage_v: 230 })

  it('says the speed, the time and why', () => {
    expect(speedText(charger, 10)).toBe('10 A · 6.9 kW')
    expect(durationText(1_800)).toBe('30 min')
    expect(durationText(14_400)).toBe('4 h')
    for (const reason of ['cancelled', 'expired', 'vehicle_unplugged', 'ev_target_reached', 'departure_reached', 'surplus_only',
      'site_safety_block', 'loadpoint_driver_unavailable', 'battery_unavailable', 'battery_reserve_reached',
      'battery_hold', 'core_mode', 'fuse_safety_block', 'import_limit_block', 'restart_lease_invalid']) {
      expect(boostStopped(reason), reason).not.toBeNull()
    }
    expect(boostStopped('new_reason')).toBeNull()
  })

  it('says why a boost was refused, and steps the reserve by five', () => {
    const refused = (reason?: string) => boostRefusal(rejected('E_UNAVAILABLE', { op: 'loadpoint.boost', ...(reason ? { reason } : {}) }))
    expect(refused('battery_reserve_reached')).toBe('The home battery is too low: it is at or under what it keeps.')
    expect(refused('core_mode')).toBe("The home's mode does not let the battery charge the car.")
    expect(refused('vehicle_unplugged')).toBe('The car is not plugged in.')
    expect(refused('something_new')).toBe('The home battery cannot charge the car right now.')
    expect(refused()).toBe('The home battery cannot charge the car right now.')
    expect(boostRefusal(rejected('E_UNKNOWN_OP', { arg: 'lease' }))).toBe('FTW refused that time and level. Try others.')
    expect(reserveStep(30, true)).toBe(35)
    expect(reserveStep(30, false)).toBe(25)
    expect(reserveStep(95, true)).toBe(95)
    expect(reserveStep(5, false)).toBe(5)
  })

  it('rests the battery while only spare solar is on, else says why it stopped last unless the owner or the time did', () => {
    const stopped = (reason: string) => batteryHint(lp({ plugged_in: true, battery_boost: { active: false, stop_reason: reason } }), false)
    expect(batteryHint(lp({ plugged_in: true }), true)).toEqual({ text: 'Turn off Only spare solar to use the home battery.', blocks: true })
    expect(stopped('battery_reserve_reached')).toEqual({ text: 'Last time it stopped because the home battery reached what it keeps.', blocks: false })
    expect(stopped('expired')).toBeNull()
    expect(stopped('cancelled')).toBeNull()
    expect(batteryHint(lp({ plugged_in: true }), false)).toBeNull()
  })

  it('offers the times the box takes, and none from a box that takes none', () => {
    expect(chargeTimes(lp({ plugged_in: true }))).toEqual([])
    expect(chargeTimes(lp({ plugged_in: true, manual_max_hold_s: 14_400 }))).toEqual([1_800, 3_600, 7_200, 14_400])
    expect(chargeTimes(lp({ plugged_in: true, manual_max_hold_s: 3_600 }))).toEqual([1_800, 3_600])
  })

  it('says before Start what it will do, and while it runs what ends by itself', () => {
    const at = (h: number, m = 0) => Date.UTC(2026, 6, 15, h, m)
    const start = (durationS: number | null, reservePct: number | null) => startNote({ amps: 16, durationS, reservePct }, at(18, 30), 'UTC')
    expect(start(null, null)).toBe('Runs until you go back to the plan or unplug.')
    expect(start(3_600, 30)).toBe('Back to the plan at 19:30.')
    expect(start(null, 30)).toBe('Runs until you go back to the plan or unplug. The home battery helps for 4\u00A0h at the most.')

    const held = (w: object) => lp({ plugged_in: true, manual_active: true, manual_charge_w: 7_000, current_power_w: 7_000, manual_max_hold_s: 14_400, ...w })
    const timed = held({ manual: { state: 'charging', expires_at_ms: at(19, 30) } })
    const help = (ms: number) => ({ battery_boost: { active: true, expires_at_ms: ms, min_battery_soc: 0.3 } })
    expect(timeText(timed, null, 'UTC')).toBe('Until 19:30')
    expect(timeText(held({}), 3_600, 'UTC')).toBe('Until I stop it')
    expect(timeText(lp({ plugged_in: true }), 3_600, 'UTC')).toBe('1\u00A0h')
    expect(endsNote(timed, 'UTC')).toBe('Back to the plan at 19:30.')
    expect(endsNote(held({ manual: { expires_at_ms: at(19, 30) }, ...help(at(19, 30) + 2_000) }), 'UTC')).toBe('Back to the plan at 19:30. The home battery helps until then.')
    expect(endsNote(held(help(at(22, 30))), 'UTC')).toBe('The home battery helps until 22:30.')
    expect(endsNote(held({}), 'UTC')).toBeNull()
    expect(runningNote(held({}), 'UTC')).toBe('Runs until you go back to the plan or unplug.')

    // A command that keeps the time sends what is left of it.
    expect(leftS(timed, at(19))).toBe(1_800)
    expect(leftS(timed, at(20))).toBe(1)
    expect(leftS(held({}), at(19))).toBeNull()
  })

  it('keeps the earlier solar choice when the box could not, and says a refused car op', () => {
    expect(surplusRefusal(rejected('E_UNAVAILABLE', { op: 'loadpoint.surplus_only.set' }))).toBe('Not saved. Your earlier choice stands. Try again.')
    expect(carRefusal(rejected('E_PRECONDITION', { reason: 'elsewhere' }))).toBe('That car is on another charger.')
    expect(carRefusal(rejected('E_NOT_FOUND', { reason: 'car' }))).toBe('FTW no longer has this car.')
    expect(carRefusal(rejected('E_UNAVAILABLE', { subsystem: 'cars' }))).toBe('Your box does not keep cars yet. It may need an update.')
  })
})
