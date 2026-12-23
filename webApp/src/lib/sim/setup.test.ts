/* A home's first setup over a whole session: the app's own models against
 * the simulated box, through the same door a real box has. What the models
 * do with each answer is tested with the models; this is that the walk
 * holds together end to end: the home asks while its box reads nothing, a
 * device added on the box, outside the app, ends the asking, and the plan
 * is turned on with the passkey step. */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { LoopbackCarrier } from '$lib/carrier/loopback'
import { stepUp } from '$lib/identity/stepup'
import { ROLE_VIEWER } from '$lib/protocol/messages'
import { callBox } from '$lib/state/box-api'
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

/**
 * A device added on the box, as its own page or an assistant adds one. The
 * app has no way to: the test reaches the box's own route, and forgets the
 * passkey step that took.
 */
async function addedOnTheBox(site: SiteStore, driver: string): Promise<void> {
  await callBox(site, { method: 'POST', path: '/api/devices/add', body: { driver: { name: driver } } })
  vi.mocked(stepUp).mockClear()
}

describe('a first setup, over a session', () => {
  beforeEach(() => vi.mocked(stepUp).mockClear())
  afterEach(() => vi.restoreAllMocks())

  it('walks from a box that reads nothing to a home with its devices and its plan', async () => {
    const { site, tick } = await home({ newBox: true })
    const start = new HomeStart(site, tick)
    await start.load()
    expect(start.pointsToBoxPage).toBe(true)
    expect(start.addsDevices).toBe(true)
    expect(start.turnsOnPlan).toBe(false)
    // Asking took an owner and no passkey.
    expect(stepUp).not.toHaveBeenCalled()

    // Asked again, with nothing added: the home still asks.
    await start.load()
    expect(start.addsDevices).toBe(true)

    // A meter is added on the box. The home asks no more, and has no plan
    // to turn on: a meter has no battery.
    await addedOnTheBox(site, 'meter')
    await start.load()
    expect(start.devices).toBe(1)
    expect(start.addsDevices).toBe(false)
    expect(start.turnsOnPlan).toBe(false)

    // The hybrid's battery is one FTW can control: the plan is offered.
    await addedOnTheBox(site, 'hybrid')
    await start.load()
    expect(start.devices).toBe(2)
    expect(start.turnsOnPlan).toBe(true)
    expect(stepUp).not.toHaveBeenCalled()

    const plan = start.plan
    plan.area = plan.areas.flat().find((area) => area.code === 'SE4') ?? null
    plan.fuse = PlanSetup.fuses.flat().find((fuse) => fuse.amps === 20 && fuse.phases === 3) ?? null
    plan.batteries[0]!.size = '9.6'
    expect(plan.ready).toBe(true)
    await plan.turnOn()
    expect(plan.message).toBeNull()
    expect(plan.isOn).toBe(true)
    expect(start.turnsOnPlan).toBe(false)
    // Turning on the plan took the passkey step.
    expect(stepUp).toHaveBeenCalled()
  })

  it('asks nothing of a home that has its devices and its plan', async () => {
    const { site, tick } = await home()
    const start = new HomeStart(site, tick)
    await start.load()
    expect(start.devices).toBe(2)
    expect(start.addsDevices).toBe(false)
    expect(start.turnsOnPlan).toBe(false)
  })

  it('tells a phone that may only look nothing about adding devices', async () => {
    const { site, tick } = await home({ newBox: true, role: ROLE_VIEWER })
    const start = new HomeStart(site, tick)
    await start.load()
    expect(start.pointsToBoxPage).toBe(false)
    expect(start.addsDevices).toBe(false)
  })
})
