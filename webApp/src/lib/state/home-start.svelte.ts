/* What a home's owner has left to do before FTW shows and runs it: add its
 * devices, then turn on the plan. Pairing ends at the home, also for a new
 * box, which has no device yet: the home asks for them, and Settings has the
 * same one way in whenever a device is new.
 *
 * The box says both (srcfl/ftw): `GET /api/drivers` names each device it
 * reads, `GET /api/devices` each one it has ever known, and
 * `/api/setup/plan` whether a plan waits to be turned on. Only an owner can
 * add a device or turn the plan on, so only an owner is offered either. The
 * rules are the iPhone app's (`HomeStartModel.swift`).
 */

import { CAP_API_PASSTHROUGH } from '$lib/protocol/contract'
import { callBox } from './box-api'
import { PlanSetup, at, list, lookTick, type Tick } from './plan-setup.svelte'
import type { SiteStore } from './site.svelte'

export class HomeStart {
  /**
   * How many devices the home has: those the box reads, or failing any,
   * those it has known. Null until the box has said.
   */
  devices = $state<number | null>(null)
  /** Turning on the plan, where there is one to turn on. */
  readonly plan: PlanSetup

  constructor(
    readonly site: SiteStore,
    tick: Tick = lookTick
  ) {
    this.plan = new PlanSetup(site, tick)
  }

  /**
   * This browser may add a device to this home: an owner's, and a real
   * home. The simulated home has no site id. Settings offers it on this
   * alone; the home also needs `addsDevices`.
   */
  get offersDevices(): boolean {
    const site = this.site
    return site.siteId !== null && site.canConfigure && site.session.caps.has(CAP_API_PASSTHROUGH)
  }

  /** The home has no device to show: the owner adds the first. */
  get addsDevices(): boolean {
    return this.devices === 0
  }

  /** The home's battery waits for its plan. */
  get turnsOnPlan(): boolean {
    return (this.devices ?? 0) > 0 && this.plan.offered && !this.plan.isOn
  }

  /**
   * Asks the box what it reads, and whether a plan waits. A box that does
   * not answer leaves what is known as it is: the home never asks for
   * devices on a guess.
   */
  async load(): Promise<void> {
    if (!this.offersDevices) {
      this.devices = null
      return
    }
    const read = await this.#ask('/api/drivers')
    if (read === null || typeof read !== 'object' || Array.isArray(read)) return
    const reads = Object.keys(read).length
    let known = reads
    if (known === 0) {
      // A driver that did not start is not among those the box reads, yet
      // its device is the home's. The box remembers each device it has
      // known: the home asks only when it has none of those either.
      const seen = list(at(await this.#ask('/api/devices'), 'devices'))
      if (!seen) return
      known = seen.length
    }
    this.devices = known
    if (reads > 0) await this.plan.load()
  }

  /** What the box answers, or undefined when it does not. */
  async #ask(path: string): Promise<unknown> {
    try {
      return await callBox<unknown>(this.site, { method: 'GET', path })
    } catch {
      return undefined
    }
  }
}

const homes = new WeakMap<SiteStore, HomeStart>()

/** What this home's store has left to do, made on first use: the home and Settings read one. */
export function homeStart(site: SiteStore): HomeStart {
  let start = homes.get(site)
  if (!start) {
    start = new HomeStart(site)
    homes.set(site, start)
  }
  return start
}
