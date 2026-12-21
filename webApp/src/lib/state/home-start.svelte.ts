/* What a home's owner has left to do before FTW shows and runs it: add its
 * devices, then turn on the plan. Pairing ends at the home, also for a new
 * box, which has no device yet. The app adds no device: the home says where
 * they are added, on the box's own page or by an assistant, and shows the
 * home once the box reads one.
 *
 * The box says both (srcfl/ftw): `GET /api/drivers` names each device it
 * reads, `GET /api/devices` each one it has ever known, and
 * `/api/setup/plan` whether a plan waits to be turned on. Only an owner can
 * turn the plan on, so only an owner is asked for either. The rules are the
 * iPhone app's (`HomeStartModel.swift`).
 */

import { CAP_API_PASSTHROUGH } from '$lib/protocol/contract'
import { callBox } from './box-api'
import { PlanSetup, at, list, lookTick, type Tick } from './plan-setup.svelte'
import type { SiteStore } from './site.svelte'

/** The words of the home's ask and of its rows in Settings. */
export const START_WORDS = {
  /** The home, in the flow's place while it has no device. */
  addYourDevices: 'Add your devices',
  showsOnceItReads: 'FTW shows your home once it reads your inverter, battery, meter or charger.',
  whereAdded: "Add them on the box's page, on your home Wi-Fi, or ask your AI assistant.",
  /** The home's button, and the row in Settings. */
  openBoxPage: "Open the box's page",
  assistant: 'Ask your AI assistant',
  /** Under the home's rows in Settings. */
  newDevices: "New devices are added on the box's page, on your home Wi-Fi.",
  /** The row in Settings while a battery waits for its plan. */
  turnOnPlan: 'Turn on the plan',
} as const

/**
 * The box's own page: what it serves on the home network, where a home's
 * devices are added and its settings kept. The app opens it and never reads
 * it. A box answers by this name on its home network; the browser keeps no
 * other address for it.
 */
const BOX_PAGE = 'http://ftw.local:8080'

/**
 * The box's guide from its first step (srcfl/ftw, `web/setup.js`), for a
 * home with no device yet: the home, its devices, its prices, then Start.
 */
export const BOX_SETUP_PAGE = `${BOX_PAGE}/setup`

/**
 * The guide's devices step, for a home that has been through the guide and
 * has a new device. The box's own Settings open it the same way.
 */
export const BOX_DEVICES_PAGE = `${BOX_PAGE}/setup?step=3`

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
   * This browser is an owner's, in a real home: Settings says where a new
   * device is added. The simulated home has no site id. The home says it
   * too while `addsDevices`.
   */
  get pointsToBoxPage(): boolean {
    const site = this.site
    return site.siteId !== null && site.canConfigure && site.session.caps.has(CAP_API_PASSTHROUGH)
  }

  /**
   * The home has no device to show: its owner is told where to add the
   * first. Only an owner's browser, in a real home, ever learns the count.
   */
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
    if (!this.pointsToBoxPage) {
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
