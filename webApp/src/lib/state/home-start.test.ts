/* Pairing ends at the home. What is left of its setup, the home asks for:
 * its devices, then its plan. The iPhone's HomeStartTests, against a box
 * that answers by hand. */

import { describe, expect, it } from 'vitest'
import { CAP_API_PASSTHROUGH } from '$lib/protocol/contract'
import type { ApiReq } from '$lib/protocol/messages'
import { HomeStart, homeStart } from './home-start.svelte'
import type { SiteStore } from './site.svelte'

const noTick = async () => {}

/**
 * A box that says which devices it reads, which it has known, and whether a
 * plan waits. Null is a box that does not answer.
 */
function startBox(drivers: string | null) {
  const box = {
    drivers,
    known: '{"devices":[]}' as string | null,
    plan: '{"state":"on","site_meter":true,"devices":[]}' as string | null,
    asked: [] as string[],
    /** What the store says of this browser and this home. */
    siteId: 'home' as string | null,
    owner: true,
    caps: new Set([CAP_API_PASSTHROUGH]),
  }
  const answers = (path: string): string | null | undefined => {
    switch (path) {
      case '/api/drivers':
        return box.drivers
      case '/api/devices':
        return box.known
      case '/api/setup/plan':
        return box.plan
      case '/api/prices/zones':
        return '{"zones":[{"code":"SE3","country":"Sweden","name":"Sweden — Stockholm"}]}'
      default:
        return undefined
    }
  }
  const site = {
    get siteId() {
      return box.siteId
    },
    get canConfigure() {
      return box.owner
    },
    session: {
      get caps() {
        return box.caps
      },
      phase: 'streaming',
    },
    api: async (req: ApiReq) => {
      box.asked.push(`${req.method} ${req.path}`)
      const answer = answers(req.path)
      if (answer === null) throw new Error('no answer')
      return { status: 200, headers: {}, body: new TextEncoder().encode(answer ?? '') }
    },
  } as unknown as SiteStore
  return { box, site }
}

const WAITING =
  '{"state":"off","site_meter":true,"price_zone":"","fuse_a":0,"phases":3,"devices":[{"driver":"solis","name":"Solis hybrid","capacity_wh":0}]}'

describe('what a home has left to do', () => {
  it('aHomeWithoutDevicesAsksForThem', async () => {
    const { box, site } = startBox('{}')
    const start = new HomeStart(site, noTick)
    expect(!start.addsDevices && !start.turnsOnPlan).toBe(true)
    await start.load()
    expect(start.addsDevices).toBe(true)
    expect(start.turnsOnPlan).toBe(false)
    // No device, no plan to ask about.
    expect(box.asked).toEqual(['GET /api/drivers', 'GET /api/devices'])

    box.drivers = '{"solis":{"Status":0,"TickCount":12}}'
    await start.load()
    expect(start.addsDevices).toBe(false)
    expect(start.devices).toBe(1)
  })

  it('aBatteryThatWaitsForItsPlanIsOffered', async () => {
    const { box, site } = startBox('{"solis":{"Status":0},"meter":{"Status":0}}')
    box.plan = WAITING
    const start = new HomeStart(site, noTick)
    await start.load()
    expect(start.devices).toBe(2)
    expect(start.turnsOnPlan).toBe(true)
    expect(start.plan.batteries.map((battery) => battery.name)).toEqual(['Solis hybrid'])

    // A box that does not answer for a moment leaves the offer as it was.
    box.plan = null
    await start.load()
    expect(start.turnsOnPlan).toBe(true)

    // Turned on, from here or from the box's own page: no longer offered.
    box.plan = '{"state":"on","site_meter":true,"devices":[{"driver":"solis","name":"Solis hybrid","capacity_wh":9600}]}'
    await start.load()
    expect(start.turnsOnPlan).toBe(false)
    expect(start.plan.offered).toBe(false)
  })

  /**
   * A driver that did not start is not among those the box reads, yet the
   * home has its device: the box remembers each one it has known, and such
   * a home is not asked for devices.
   */
  it('aDriverThatDidNotStartIsStillADevice', async () => {
    const { box, site } = startBox('{}')
    box.known = '{"devices":[{"device_id":"a1","driver_name":"solis","make":"Ginlong Solis"}]}'
    const start = new HomeStart(site, noTick)
    await start.load()
    expect(start.addsDevices).toBe(false)
    expect(start.devices).toBe(1)
    // The plan is asked about for devices the box reads, not for these.
    expect(box.asked).toEqual(['GET /api/drivers', 'GET /api/devices'])
    expect(start.turnsOnPlan).toBe(false)

    // A box that reads none and cannot say what it has known says nothing.
    const quiet = startBox('{}')
    quiet.box.known = null
    const unknown = new HomeStart(quiet.site, noTick)
    await unknown.load()
    expect(unknown.devices === null && !unknown.addsDevices).toBe(true)
  })

  /**
   * A box that does not answer leaves what is known as it is, and one that
   * never answered is not taken to be empty.
   */
  it('aBoxThatDoesNotAnswerIsNotTakenToBeEmpty', async () => {
    const { box, site } = startBox(null)
    const start = new HomeStart(site, noTick)
    await start.load()
    expect(start.devices === null && !start.addsDevices).toBe(true)

    box.drivers = '{}'
    await start.load()
    expect(start.addsDevices).toBe(true)
    box.drivers = null
    await start.load()
    expect(start.addsDevices).toBe(true)
    // An answer that is no list of devices says nothing either.
    box.drivers = '[]'
    await start.load()
    expect(start.addsDevices).toBe(true)
    box.drivers = '["solis"]'
    await start.load()
    expect(start.devices).toBe(0)
  })

  it('onlyAnOwnerIsAsked', async () => {
    const { box, site } = startBox('{}')
    box.owner = false
    const start = new HomeStart(site, noTick)
    await start.load()
    expect(box.asked).toEqual([])
    expect(!start.addsDevices && !start.pointsToBoxPage).toBe(true)
    box.owner = true
    await start.load()
    expect(start.addsDevices && start.pointsToBoxPage).toBe(true)
    box.owner = false
    await start.load()
    expect(!start.addsDevices && !start.pointsToBoxPage).toBe(true)
  })

  /**
   * The iPhone's rule for who is an owner here: not the simulated home,
   * which has no site id, and only through a box that carries its own API.
   */
  it('theSimulatedHomeAndABoxWithoutItsApiAreNotAsked', async () => {
    const demo = startBox('{}')
    demo.box.siteId = null
    const simulated = new HomeStart(demo.site, noTick)
    await simulated.load()
    expect(demo.box.asked).toEqual([])
    expect(!simulated.addsDevices && !simulated.pointsToBoxPage).toBe(true)

    const old = startBox('{}')
    old.box.caps = new Set()
    const without = new HomeStart(old.site, noTick)
    await without.load()
    expect(old.box.asked).toEqual([])
    expect(!without.addsDevices && !without.pointsToBoxPage).toBe(true)
  })

  it('theHomeAndSettingsReadOne', () => {
    const { site } = startBox('{}')
    expect(homeStart(site)).toBe(homeStart(site))
    expect(homeStart(startBox('{}').site)).not.toBe(homeStart(site))
  })
})
