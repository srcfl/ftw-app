/* The car page over a real wire: a Session, a SimBox with its car on the
 * cable, the clock held inside the simulated evening. What the iPhone's car
 * view shows, and each command with its receipt. */

import { afterEach, describe, expect, it, vi } from 'vitest'
import { render } from '@testing-library/svelte'
import Car from './Car.svelte'
import { SiteStore } from '$lib/state/site.svelte'
import { LoopbackCarrier } from '$lib/carrier/loopback'
import { SimBox } from '$lib/sim/box'
import { SIM_ZOE, twoCars, type SimCar } from '$lib/sim/cars'
import { OP_CAR_GOAL_SET, OP_LOADPOINT_BOOST, OP_LOADPOINT_HOLD, OP_LOADPOINT_SOC_SET, OP_SESSION_CAR_SET } from '$lib/protocol/messages'

vi.mock('$lib/identity/stepup', () => ({
  stepUp: vi.fn(async () => 'done'),
  stepUpHelp: () => 'Your passkey did not answer. Nothing was changed.',
}))

const CHARGING_EVENING = Date.UTC(2026, 6, 15, 18, 30, 0)

// jsdom has no ResizeObserver, and the car's timeline measures its own box.
// Nothing here needs it to fire: the chart's size is not what is tested.
globalThis.ResizeObserver ??= class {
  observe() {}
  unobserve() {}
  disconnect() {}
} as unknown as typeof ResizeObserver

async function open(cars?: SimCar[], hash = ''): Promise<{ site: SiteStore; box: SimBox }> {
  history.replaceState(null, '', `/${hash}`)
  const box = new SimBox({ now: () => Date.now(), ...(cars ? { cars } : {}) })
  const site = new SiteStore('test')
  site.connect(new LoopbackCarrier(box, { latencyMs: 5 }))
  for (let i = 0; i < 100 && site.session.phase !== 'streaming'; i++) await vi.advanceTimersByTimeAsync(10)
  render(Car, { props: { site } })
  for (let i = 0; i < 100 && !document.querySelector('[data-testid="car-goal"], [data-testid="car-which"]'); i++) {
    box.tick(50)
    await vi.advanceTimersByTimeAsync(50)
  }
  return { site, box }
}

const text = (sel: string) => document.querySelector(sel)?.textContent?.replace(/\s+/g, ' ').trim() ?? ''
const button = (name: RegExp) => [...document.querySelectorAll('button')].find((b) => name.test(b.textContent ?? '') || name.test(b.getAttribute('aria-label') ?? ''))!

describe('the car page', () => {
  afterEach(() => {
    document.body.replaceChildren()
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  it('shows the level in a ring, the goal, and the bar with the plan chosen', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(CHARGING_EVENING)
    const { site } = await open()

    expect(text('[data-testid="car-level"]')).toBe('≈ 42 %')
    expect(text('[data-testid="car-origin"]')).toBe('estimated')
    expect(text('[data-testid="car-goal"]')).toMatch(/^\d+ % by \d\d:\d\d /)
    expect(document.body.textContent).toContain('Charging at 7.')
    // The bar: one three-way control, the box's choice in ink.
    expect(button(/^\s*Plan\s*$/).getAttribute('aria-pressed')).toBe('true')
    expect(button(/Charge now/).getAttribute('aria-pressed')).toBe('false')
    // Speed, time and the battery's help wait in Charge now's own sheet.
    const all = document.body.textContent ?? ''
    expect(document.querySelector('[data-testid="car-speed"]')).toBeNull()
    expect(all).not.toContain('Home battery')
    expect(all).not.toMatch(/Pause charging|Charging current|house battery|Solar timing/)
    site.destroy()
  })

  it('asks how full a plugged-in car is under its ring, until the answer has its receipt', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(CHARGING_EVENING)
    // One car nothing on the box reads: its level is the box's guess.
    const silent = { ...twoCars(Date.now())[1]!, socPermille: 200, socSource: 'assumed', readAtMs: null }
    const { site, box } = await open([silent])
    const ask = () => document.querySelector('[aria-label="How full is the car?"]')!
    const charging = () => document.querySelector('section[aria-label="Charging"]')!
    const asksFirst = () => !!(ask().compareDocumentPosition(charging()) & Node.DOCUMENT_POSITION_FOLLOWING)
    const run = async (ms: number) => {
      for (let t = 0; t < ms; t += 250) {
        box.tick(250)
        await vi.advanceTimersByTimeAsync(250)
      }
    }
    expect(asksFirst()).toBe(true)

    button(/^\s*60/).click()
    await run(1_000)
    expect(text('[data-testid="car-level"]')).toContain('60')
    // The receipt stands where the tap was, then the question moves down.
    expect(asksFirst()).toBe(true)
    await run(20_000)
    expect(asksFirst()).toBe(false)
    site.destroy()
  })

  it('sends a level at once and lights its receipt', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(CHARGING_EVENING)
    const { site } = await open()
    const sent = vi.spyOn(site, 'command')

    button(/^\s*60\s%\s*$/).click()
    await vi.advanceTimersByTimeAsync(10)
    expect(sent.mock.calls[0]?.[0]).toBe(OP_LOADPOINT_SOC_SET)
    expect(document.querySelector('.log')?.getAttribute('aria-label')).toBe('SENT ▸ ACCEPTED ▸ CONFIRMED')
    await vi.advanceTimersByTimeAsync(1_000)
    expect(document.querySelector('[data-slot="confirmed"]')?.getAttribute('data-state')).toBe('lit')
    expect(document.body.textContent).toMatch(/FTW now plans from 60\s%\./)
    site.destroy()
  })

  /** The sheet, opened from the bar, with the box kept ticking for a while. */
  async function run(box: SimBox, ms: number) {
    for (let t = 0; t < ms; t += 50) {
      box.tick(50)
      await vi.advanceTimersByTimeAsync(50)
    }
  }
  const el = <T extends HTMLElement>(id: string) => document.querySelector<T>(`[data-testid="${id}"]`)

  it('asks for speed, time and the battery in one sheet, and Start starts the car', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(CHARGING_EVENING)
    const { site, box } = await open()
    const sent = vi.spyOn(site, 'command')

    button(/Charge now/).click()
    await vi.advanceTimersByTimeAsync(10)
    // The tap opens the sheet; nothing starts before Start.
    expect(sent).not.toHaveBeenCalled()
    const sheet = el('charge-sheet')!
    expect(text('[data-testid="car-speed"]')).toBe('16 A · 11 kW')
    expect(sheet.textContent).toContain('Runs until you go back to the plan or unplug.')

    const time = el<HTMLSelectElement>('charge-time')!
    expect([...time.options].map((o) => o.textContent)).toEqual(['Until I stop it', '30\u00A0min', '1\u00A0h', '2\u00A0h', '4\u00A0h'])
    time.value = '3600'
    time.dispatchEvent(new Event('change', { bubbles: true }))
    el<HTMLInputElement>('car-battery')!.click()
    await vi.advanceTimersByTimeAsync(10)
    expect(sheet.textContent).toContain('Keep at least')
    expect(sheet.textContent).toMatch(/Back to the plan at \d\d:\d\d\./)
    expect(sent).not.toHaveBeenCalled()

    el('charge-start')!.click()
    await run(box, 2_000)
    expect(el('charge-sheet')).toBeNull()
    expect(sent.mock.calls.map(([op, args]) => [op, args])).toEqual([
      [OP_LOADPOINT_HOLD, { id: 'carport', power_w: 11_000, hold_s: 3_600, phase_mode: '3p' }],
      [OP_LOADPOINT_BOOST, { id: 'carport', duration_s: 3_600, min_battery_soc_pct: 30 }],
    ])
    expect(button(/Charge now/).getAttribute('aria-pressed')).toBe('true')
    expect(document.body.textContent).toMatch(/CONFIRMED/)
    expect(text('.bar .hint')).toMatch(/^Back to the plan at \d\d:\d\d\. The home battery helps until then\.$/)

    // Open again while it runs: the same rows, and the way back.
    button(/Charge now/).click()
    await vi.advanceTimersByTimeAsync(10)
    expect(el<HTMLSelectElement>('charge-time')!.selectedOptions[0]!.textContent).toMatch(/^Until \d\d:\d\d$/)
    expect(el<HTMLInputElement>('car-battery')!.checked).toBe(true)
    expect(el('charge-start')).toBeNull()
    sent.mockClear()
    el('charge-back')!.click()
    await run(box, 2_000)
    expect(sent.mock.calls.map(([op]) => op)).toEqual([OP_LOADPOINT_HOLD, OP_LOADPOINT_BOOST])
    expect(button(/^\s*Plan\s*$/).getAttribute('aria-pressed')).toBe('true')
    site.destroy()
  })

  it('opens on Charge now from the older panel\u2019s door, once', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(CHARGING_EVENING)
    const { site } = await open(undefined, '#/car?charger=carport&charge=now')
    expect(el('charge-sheet')).not.toBeNull()
    expect(location.hash).toBe('#/car?charger=carport')
    ;(el('charge-sheet')!.querySelector('.close') as HTMLButtonElement).click()
    await vi.advanceTimersByTimeAsync(2_000)
    expect(el('charge-sheet')).toBeNull()
    site.destroy()
  })

  it('opens the goal from the goal row and saves it with one Save', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(CHARGING_EVENING)
    const { site } = await open()
    const api = vi.spyOn(site, 'api')

    ;(document.querySelector('[data-testid="car-goal"]')!.closest('button') as HTMLButtonElement).click()
    await vi.advanceTimersByTimeAsync(10)
    const sheet = document.querySelector('[role="dialog"][aria-label="Goal"]')!
    expect(sheet).not.toBeNull()
    // Nothing goes to the box before Save.
    ;[...sheet.querySelectorAll('button')].find((b) => /Weekends/.test(b.textContent ?? ''))!.click()
    await vi.advanceTimersByTimeAsync(10)
    expect(api.mock.calls.some(([req]) => req.method === 'PUT')).toBe(false)
    expect(sheet.textContent).toMatch(/on weekends/)

    ;[...sheet.querySelectorAll('button')].find((b) => /^\s*Save\s*$/.test(b.textContent ?? ''))!.click()
    await vi.advanceTimersByTimeAsync(1_000)
    const put = api.mock.calls.find(([req]) => req.method === 'PUT')![0]
    expect(JSON.parse(new TextDecoder().decode(put.body!))).toMatchObject({ recurring: true, days: 0b1100000 })
    expect(document.querySelector('[role="dialog"][aria-label="Goal"]')).toBeNull()
    expect(text('[data-testid="car-goal"]')).toMatch(/on weekends$/)
    site.destroy()
  })

  it('with two cars, the name is a menu of them, and a car that is away is one tap from its goal', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(CHARGING_EVENING)
    const { site } = await open(twoCars(Date.now()))

    expect(text('[data-testid="car-name"]')).toBe('Model Y')
    expect(text('[data-testid="car-level"]')).toBe('72 %')
    expect(text('[data-testid="car-origin"]')).toBe('from the car · just now')
    // The car on the one timeline, under the goal.
    expect(document.querySelector('[aria-label="Plan"] [role="slider"]')).not.toBeNull()

    ;(document.querySelector('[data-testid="car-name"]') as HTMLButtonElement).click()
    await vi.advanceTimersByTimeAsync(10)
    const items = [...document.querySelectorAll('[role="menuitemradio"]')]
    expect(items.map((b) => b.textContent?.trim())).toEqual(['Model Y', 'Zoe'])
    expect(items.map((b) => b.getAttribute('aria-checked'))).toEqual(['true', 'false'])
    ;(items[1] as HTMLButtonElement).click()
    await vi.advanceTimersByTimeAsync(10)

    expect(text('[data-testid="car-name"]')).toBe('Zoe')
    expect(location.hash).toBe(`#/car?car=${SIM_ZOE}`)
    expect(document.body.textContent).toContain('Not plugged in')
    // Away, so no timeline and no bar: its goal and its level are what it has.
    expect(document.querySelector('[aria-label="Plan"] [role="slider"]')).toBeNull()
    const sent = vi.spyOn(site, 'command')
    button(/^\s*Use 80/).click()
    await vi.advanceTimersByTimeAsync(1_000)
    expect(sent.mock.calls[0]?.[0]).toBe(OP_CAR_GOAL_SET)
    expect(sent.mock.calls[0]?.[1]).toMatchObject({ id: SIM_ZOE, target: 0.8, ready_by_min: 420 })
    expect(text('[data-testid="car-goal"]')).toBe('80 % by 07:00 on weekdays')
    site.destroy()
  })

  it('asks "Which car?" for a plug-in the box cannot name, and one tap names it', async () => {
    vi.useFakeTimers()
    vi.setSystemTime(CHARGING_EVENING)
    const { site } = await open(twoCars(Date.now()).map((c) => ({ ...c, sources: [] })), '#/car?charger=carport')

    const which = document.querySelector('[data-testid="car-which"]')!
    expect(which.textContent).toContain('Which car is on Easee?')
    expect([...which.querySelectorAll('button')].map((b) => b.textContent?.trim())).toEqual(['Model Y', 'Zoe', 'None of these'])
    expect(text('[data-testid="car-level"]')).toBe('—')

    const sent = vi.spyOn(site, 'command')
    ;[...which.querySelectorAll('button')].find((b) => /Model Y/.test(b.textContent ?? ''))!.click()
    await vi.advanceTimersByTimeAsync(10)
    expect(sent.mock.calls[0]?.[0]).toBe(OP_SESSION_CAR_SET)
    await vi.advanceTimersByTimeAsync(1_000)
    // The car named, on its own page, with the tap's receipt under the charger.
    expect(document.querySelector('[data-testid="car-which"]')).toBeNull()
    expect(text('[data-testid="car-name"]')).toBe('Model Y')
    expect(document.body.textContent).toContain('FTW now plans for Model Y.')
    expect(document.querySelector('.named .log')?.getAttribute('aria-label')).toBe('SENT ▸ ACCEPTED ▸ CONFIRMED')
    site.destroy()
  })
})
