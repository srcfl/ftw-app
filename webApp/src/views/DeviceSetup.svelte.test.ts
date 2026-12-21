/* The page that adds a device, as the iPhone's DeviceSetupView: the box
 * looks, the owner adds what it finds, and a device it does not know is
 * named by hand inside the same page. By hand is there at once: nobody
 * waits for a look to name a device they know. The model's rules are tested
 * with the model; this is what the page offers and where its buttons lead. */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render } from '@testing-library/svelte'
import { CAP_API_PASSTHROUGH } from '$lib/protocol/contract'
import type { ApiReq } from '$lib/protocol/messages'
import { DEVICE_WORDS as W } from '$lib/state/device-setup.svelte'
import { LOOK_TICK_MS, PLAN_WORDS } from '$lib/state/plan-setup.svelte'
import type { SiteStore } from '$lib/state/site.svelte'
import DeviceSetup from './DeviceSetup.svelte'

vi.mock('$lib/identity/stepup', async (importOriginal) => {
  const real = await importOriginal<typeof import('$lib/identity/stepup')>()
  return { ...real, stepUp: vi.fn(async () => 'done') }
})

const SUNGROW = {
  ip: '192.168.1.20',
  port: 502,
  protocol: 'modbus',
  suggestion: {
    name: 'Hybrid inverter',
    manufacturer: 'Sungrow',
    model: 'SH10RT',
    capabilities: ['meter', 'pv', 'battery'],
    driver: { name: 'sungrow', lua: 'sungrow.lua' },
  },
}

const CATALOG = {
  entries: [
    {
      id: 'solis',
      name: 'Solis hybrid inverter',
      manufacturer: 'Ginlong Solis',
      path: 'drivers/solis.lua',
      filename: 'solis.lua',
      protocols: ['modbus'],
      capabilities: ['meter', 'pv', 'battery'],
      read_only: false,
      version: '2.2.2',
      connection_defaults: { port: 502, unit_id: 1 },
    },
  ],
}

/** A box that answers the page as a test says. */
function home(look: unknown) {
  const box = {
    look,
    /** The status the box answers a look with, when it cannot look. */
    cannotLook: null as number | null,
    plan: { state: 'off', devices: [] as unknown[] } as unknown,
    drivers: {} as unknown,
    devices: { devices: [] } as unknown,
    asked: [] as string[],
    sent: [] as { path: string; body: any }[],
  }
  const answer = (value: unknown, status = 200) => ({
    status,
    headers: {},
    body: new TextEncoder().encode(JSON.stringify(value)),
  })
  const site = {
    siteId: 'home',
    canConfigure: true,
    session: { caps: new Set([CAP_API_PASSTHROUGH]), phase: 'streaming' },
    api: async (req: ApiReq) => {
      box.asked.push(`${req.method} ${req.path}`)
      if (req.body) box.sent.push({ path: req.path, body: JSON.parse(new TextDecoder().decode(req.body)) })
      switch (req.path) {
        case '/api/discovery':
          if (req.method !== 'POST') return answer(box.look)
          return box.cannotLook === null ? answer({ state: 'scanning' }) : answer({ error: 'not found' }, box.cannotLook)
        case '/api/drivers/test':
          return answer({ ok: true, readings: [{ type: 'pv', raw_w: 3_420 }] })
        case '/api/devices/add':
          return answer({ status: 'ok' })
        case '/api/drivers/catalog':
          return answer(CATALOG)
        case '/api/drivers':
          return answer(box.drivers)
        case '/api/devices':
          return answer(box.devices)
        case '/api/setup/plan':
          return answer(box.plan)
        case '/api/prices/zones':
          return answer({ zones: [{ code: 'SE4', country: 'Sweden', name: 'Sweden — Malmö' }] })
        default:
          return answer({})
      }
    },
  } as unknown as SiteStore
  return { box, site }
}

const said = () => (document.body.textContent ?? '').replace(/\s+/g, ' ')
const at = (id: string) => document.querySelector<HTMLElement>(`[data-testid="${id}"]`)
/** Let what was asked for answer, and `ms` of the look's clock pass. */
const pass = (ms = 0) => vi.advanceTimersByTimeAsync(ms)

async function tap(id: string): Promise<void> {
  const button = at(id)
  expect(button, id).not.toBeNull()
  button!.click()
  await pass()
}

async function type(id: string, text: string): Promise<void> {
  const input = at(id) as HTMLInputElement
  input.value = text
  input.dispatchEvent(new Event('input', { bubbles: true }))
  await pass()
}

function open(site: SiteStore) {
  const back = vi.fn()
  const done = vi.fn()
  render(DeviceSetup, { props: { site, back, done } })
  return { back, done }
}

describe('the page that adds a device', () => {
  beforeEach(() => vi.useFakeTimers())
  afterEach(() => {
    cleanup()
    document.body.replaceChildren()
    vi.useRealTimers()
  })

  it('looks at once, and adds what the box finds', async () => {
    const { box, site } = home({ state: 'done', site_meter: false, devices: [SUNGROW] })
    const { done } = open(site)
    await pass()
    expect(said()).toContain(W.looking)
    expect(box.asked).toEqual(['POST /api/discovery'])

    await pass(LOOK_TICK_MS)
    expect(said()).toContain('1 of 1')
    expect(said()).toContain('Hybrid inverter')
    expect(said()).toContain('Sungrow · SH10RT')
    expect(said()).toContain(W.found)
    expect(said()).toContain(W.measuresHome)

    await tap('devices-add')
    expect(box.asked).toContain('POST /api/drivers/test')
    expect(box.asked).toContain('POST /api/devices/add')
    expect(said()).toContain(W.setUp)
    expect(said()).toContain(W.added)

    await tap('devices-done')
    expect(done).toHaveBeenCalledOnce()
  })

  it('has the list by hand while the box still looks, and Back looks again', async () => {
    const { box, site } = home({ state: 'scanning' })
    open(site)
    await pass()
    expect(at('devices-looking')).not.toBeNull()

    await tap('devices-addByHand')
    expect(said()).toContain(W.whichDevice)
    expect(at('devices-driver-solis')).not.toBeNull()
    expect(at('devices-looking')).toBeNull()

    await tap('devices-back')
    expect(at('devices-looking')).not.toBeNull()
    expect(box.asked.filter((call) => call === 'POST /api/discovery')).toHaveLength(2)
  })

  it('names a device by hand: its address, port and unit, then Add tries it', async () => {
    const { box, site } = home({ state: 'scanning' })
    open(site)
    await pass()
    await tap('devices-addByHand')
    await tap('devices-driver-solis')
    expect(said()).toContain('Solis hybrid inverter')
    expect((at('devices-add') as HTMLButtonElement).disabled).toBe(true)

    await type('devices-address', '192.168.1.60')
    await type('devices-port', '5502')
    expect((at('devices-add') as HTMLButtonElement).disabled).toBe(false)
    await tap('devices-add')

    const tried = box.sent.find((call) => call.path === '/api/drivers/test')
    expect(JSON.stringify(tried?.body)).toContain('192.168.1.60')
    expect(JSON.stringify(tried?.body)).toContain('5502')
    expect(box.asked).toContain('POST /api/devices/add')
  })

  it('says so when the box already reads a device at that address, and tries nothing', async () => {
    const { box, site } = home({ state: 'scanning' })
    box.drivers = { solis: {} }
    box.devices = { devices: [{ driver_name: 'solis', make: 'Solis', endpoint: 'modbus://192.168.1.60:502' }] }
    open(site)
    await pass()
    await tap('devices-addByHand')
    await tap('devices-driver-solis')
    await type('devices-address', '192.168.1.60')
    await tap('devices-add')

    expect(at('devices-problem')?.textContent).toContain('FTW already reads a device at this address.')
    expect(box.asked).not.toContain('POST /api/drivers/test')
    expect(box.asked).not.toContain('POST /api/devices/add')
  })

  it('offers every way on when the box cannot look', async () => {
    const { box, site } = home({ state: 'scanning' })
    box.cannotLook = 404
    open(site)
    await pass()

    expect(at('devices-problem')).not.toBeNull()
    expect(at('devices-again')).not.toBeNull()
    expect(at('devices-assistant')?.getAttribute('href')).toBe('https://ftw.energy/start#assistant')
    await tap('devices-addByHand')
    expect(said()).toContain(W.whichDevice)
  })

  it('says what a look found nothing means, with by hand first', async () => {
    const { site } = home({ state: 'done', site_meter: false, devices: [] })
    open(site)
    await pass()
    await pass(LOOK_TICK_MS)

    expect(said()).toContain(W.noneFound)
    const actions = ['devices-addByHand', 'devices-assistant', 'devices-lookAgain', 'devices-done']
    expect(actions.map((id) => at(id) !== null)).toEqual([true, true, true, true])
  })

  it('goes on to the plan when the home has a battery FTW can control', async () => {
    const { box, site } = home({ state: 'done', site_meter: false, devices: [SUNGROW] })
    box.plan = {
      state: 'off',
      site_meter: true,
      price_zone: '',
      fuse_a: 0,
      phases: 3,
      devices: [{ driver: 'sungrow', name: 'Sungrow SH', capacity_wh: 0 }],
    }
    const { done } = open(site)
    await pass()
    await pass(LOOK_TICK_MS)
    await tap('devices-add')

    expect(said()).toContain(PLAN_WORDS.body)
    expect(document.querySelector('header h1, header h2, header')?.textContent).toContain(PLAN_WORDS.title)
    expect((at('plan-turnOn') as HTMLButtonElement).disabled).toBe(true)
    await tap('plan-later')
    expect(done).toHaveBeenCalledOnce()
  })

  it('stops asking the box when the page closes', async () => {
    const { box, site } = home({ state: 'scanning' })
    const page = render(DeviceSetup, { props: { site, back: () => {}, done: () => {} } })
    await pass()
    await pass(LOOK_TICK_MS)
    const asked = box.asked.length
    page.unmount()
    await pass(LOOK_TICK_MS * 5)
    expect(box.asked.length).toBe(asked)
  })
})
