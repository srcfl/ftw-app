/* A home's first setup over a whole session: the app's own models against
 * the simulated box, through the same door a real box has. What the models
 * do with each answer is tested with the models; this is that the walk
 * holds together end to end, and that each route asks for what Core asks:
 * looking needs an owner and no passkey, trying, adding and turning on the
 * plan need the passkey step. */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { LoopbackCarrier } from '$lib/carrier/loopback'
import { stepUp } from '$lib/identity/stepup'
import { ROLE_VIEWER } from '$lib/protocol/messages'
import { DeviceSetup } from '$lib/state/device-setup.svelte'
import { HomeStart } from '$lib/state/home-start.svelte'
import { PlanSetup } from '$lib/state/plan-setup.svelte'
import { SiteStore } from '$lib/state/site.svelte'
import { SimBox } from './box'

vi.mock('$lib/identity/stepup', async (importOriginal) => {
  const real = await importOriginal<typeof import('$lib/identity/stepup')>()
  return { ...real, stepUp: vi.fn(async () => 'done') }
})

/** A home on a simulated box whose clock the test moves: each tick is three seconds. */
async function home(opts: { newBox?: boolean; role?: string } = {}) {
  let clock = Date.UTC(2026, 11, 21, 12)
  const box = new SimBox({ now: () => clock, ...opts } as ConstructorParameters<typeof SimBox>[0])
  const site = new SiteStore('test')
  await site.start('sim-0001')
  site.connect(new LoopbackCarrier(box, { latencyMs: 0 }))
  await vi.waitFor(() => expect(site.session.phase).toBe('streaming'))
  const tick = async () => {
    clock += 3_000
  }
  return { site, tick }
}

describe('a first setup, over a session', () => {
  beforeEach(() => vi.mocked(stepUp).mockClear())
  afterEach(() => vi.restoreAllMocks())

  it('walks from a box that reads nothing to a home with its devices and its plan', async () => {
    const { site, tick } = await home({ newBox: true })
    const start = new HomeStart(site, tick)
    await start.load()
    expect(start.offersDevices).toBe(true)
    expect(start.addsDevices).toBe(true)
    expect(start.turnsOnPlan).toBe(false)

    const setup = new DeviceSetup(site, tick)
    await setup.start()
    expect(setup.phase).toBe('offering')
    expect(setup.offers.map((offer) => offer.name)).toEqual(['Grid meter', 'Hybrid inverter', 'EV charger'])
    expect(setup.unknown.map((device) => device.ip)).toEqual(['192.168.1.30'])
    // Looking took an owner and no passkey.
    expect(stepUp).not.toHaveBeenCalled()

    await setup.add()
    expect(setup.outcomes[setup.offers[0]!.id]?.kind).toBe('added')
    expect(stepUp).toHaveBeenCalled()

    // The hybrid does not answer at first: it stays on offer, with why.
    await setup.add()
    expect(setup.phase).toBe('offering')
    expect(setup.current?.name).toBe('Hybrid inverter')
    expect(setup.message).not.toBeNull()
    await setup.add()
    expect(setup.outcomes[setup.offers[1]!.id]?.kind).toBe('added')

    await setup.skip()
    expect(setup.phase).toBe('done')
    expect(setup.added.map((offer) => offer.name)).toEqual(['Grid meter', 'Hybrid inverter'])
    // The hybrid's battery is one FTW can control: the plan is offered.
    expect(setup.plan.offered).toBe(true)

    await start.load()
    expect(start.devices).toBe(2)
    expect(start.addsDevices).toBe(false)
    expect(start.turnsOnPlan).toBe(true)

    const plan = start.plan
    plan.area = plan.areas.flat().find((area) => area.code === 'SE4') ?? null
    plan.fuse = PlanSetup.fuses.flat().find((fuse) => fuse.amps === 20 && fuse.phases === 3) ?? null
    plan.batteries[0]!.size = '9.6'
    expect(plan.ready).toBe(true)
    await plan.turnOn()
    expect(plan.message).toBeNull()
    expect(plan.isOn).toBe(true)
    expect(start.turnsOnPlan).toBe(false)
  })

  it('names by hand a device the look does not know, and will not try one the box already reads', async () => {
    const { site, tick } = await home({ newBox: true })
    const setup = new DeviceSetup(site, tick)
    await setup.beginManual()
    expect(setup.catalog.map((choice) => choice.catalogID).sort()).toEqual(['huawei', 'solis', 'sungrow'])

    setup.pick(setup.catalog.find((choice) => choice.catalogID === 'solis')!)
    setup.editAddress('192.168.1.60')
    expect(setup.confirmManual()).toBe(true)
    await setup.add()
    expect(setup.added.map((offer) => offer.address)).toEqual(['192.168.1.60'])

    // The same address again: the box reads it now.
    await setup.beginManual()
    setup.pick(setup.catalog.find((choice) => choice.catalogID === 'solis')!)
    setup.editAddress('192.168.1.60')
    expect(setup.confirmManual()).toBe(false)
    expect(setup.message).toBe('FTW already reads a device at this address.')
  })

  it('asks nothing of a home that has its devices and its plan', async () => {
    const { site, tick } = await home()
    const start = new HomeStart(site, tick)
    await start.load()
    expect(start.devices).toBe(2)
    expect(start.addsDevices).toBe(false)
    expect(start.turnsOnPlan).toBe(false)
  })

  it('offers a phone that may only look nothing to add', async () => {
    const { site, tick } = await home({ newBox: true, role: ROLE_VIEWER })
    const start = new HomeStart(site, tick)
    await start.load()
    expect(start.offersDevices).toBe(false)
    expect(start.addsDevices).toBe(false)
  })
})
