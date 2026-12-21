/* "Turn on the plan": the end of a home's first setup, when the box has a
 * battery it can control. Until then the box only measures.
 *
 * The owner gives what no device can say: the price area, the main fuse and
 * how much the battery holds. The box does the rest (srcfl/ftw,
 * `/api/setup/plan`): it saves them, waits for its meter, turns control on
 * and restarts. This app asks how it goes. The rules and the words are the
 * iPhone app's (`PlanSetupModel.swift`).
 */

import { BoxApiError, callBox } from './box-api'
import type { SiteStore } from './site.svelte'

/** The words of the page that the model does not say itself. */
export const PLAN_WORDS = {
  title: 'Turn on the plan',
  body: 'FTW charges your battery when power is cheap and uses it when power costs more.',
  area: 'Price area',
  fuse: 'Main fuse',
  /** The row of a home with one battery, which has nothing to tell apart. */
  battery: 'Battery',
  kWh: 'kWh',
  sizePlaceholder: '0',
  /** A row with no answer yet. */
  choose: 'Choose',
  contract: 'Your network contract says which fuse you have. FTW never sells from the battery unless you allow it.',
  /** In the contract's place while the plan is turned on. */
  saving: 'The box saves this and restarts. It takes about half a minute.',
  turnOn: 'Turn on the plan',
  turningOn: 'Turning on…',
  later: 'Later',
} as const

const PLAN = '/api/setup/plan'

/** How often the box is asked how a look or a plan goes. */
export const LOOK_TICK_MS = 2_000

/** The wait between two asks. A test passes one that does not wait. */
export type Tick = () => Promise<void>

export const lookTick: Tick = () => new Promise((done) => setTimeout(done, LOOK_TICK_MS))

/** A field of what the box answered, or undefined where there is none. */
export function at(json: unknown, key: string): unknown {
  return json !== null && typeof json === 'object' && !Array.isArray(json)
    ? (json as Record<string, unknown>)[key]
    : undefined
}

export function text(json: unknown): string | null {
  return typeof json === 'string' ? json : null
}

export function number(json: unknown): number | null {
  return typeof json === 'number' && Number.isFinite(json) ? json : null
}

export function list(json: unknown): unknown[] | null {
  return Array.isArray(json) ? json : null
}

/**
 * What to say of a write that did not go through. A refused passkey step
 * that comes without a sentence is no fault and has none: what was on
 * screen stays, and the button asks again.
 */
export function words(error: unknown): string | null {
  const help = error instanceof BoxApiError ? error.help : ''
  if (error instanceof BoxApiError && error.code === 'E_NEEDS_STEP_UP' && help === '') return null
  return help === '' ? "That didn't work. Try again." : help
}

/** A price area; `code` is empty for a home outside them all. */
export interface Area {
  readonly code: string
  readonly country: string
  readonly place: string
  /** "SE3 · Stockholm", or "Finland" where the country is one area. */
  readonly label: string
}

export function areaOf(code: string, country: string, place: string): Area {
  const label = code === '' ? 'Not in the list' : place === '' ? country : `${code} · ${place}`
  return { code, country, place, label }
}

/** A main fuse as the network contract names it. */
export interface Fuse {
  readonly amps: number
  readonly phases: number
  readonly label: string
}

export function fuseOf(amps: number, phases: number): Fuse {
  return { amps, phases, label: phases === 3 ? `${amps} A, 3 phases` : `${amps} A, 1 phase` }
}

/** A battery FTW can control. `size` is what the owner typed, in kWh. */
export interface Battery {
  readonly id: string
  readonly name: string
  size: string
}

/** A battery's size in Wh, when it is a number a home can have. */
function wh(battery: Battery): number | null {
  const typed = battery.size.trim().replaceAll(',', '.')
  if (!/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(typed)) return null
  const size = Number(typed) * 1_000
  return size >= 500 && size <= 1_000_000 ? size : null
}

/** The browser's country in English, which comes first among the price areas. */
function browserCountry(): string {
  try {
    for (const tag of navigator.languages) {
      const region = new Intl.Locale(tag).region
      if (region) return new Intl.DisplayNames(['en-GB'], { type: 'region' }).of(region) ?? ''
    }
  } catch {
    // A browser that cannot say has no country, and no area comes first.
  }
  return ''
}

export class PlanSetup {
  /** The fuses homes have, by phases. */
  static readonly fuses: readonly (readonly Fuse[])[] = [3, 1].map((phases) =>
    [16, 20, 25, 35, 50, 63].map((amps) => fuseOf(amps, phases))
  )
  /** The meter's 90 s, a restart and some air, at `LOOK_TICK_MS`. */
  static readonly ticks = 90

  /** The home has something to plan, and its plan is not on. */
  offered = $state(false)
  turningOn = $state(false)
  isOn = $state(false)
  /** What went wrong, in a sentence. */
  message = $state<string | null>(null)

  /** The areas of the browser's country, then every other. */
  areas = $state.raw<Area[][]>([])
  area = $state.raw<Area | null>(null)
  fuse = $state.raw<Fuse | null>(null)
  batteries = $state<Battery[]>([])

  #tick: Tick
  #country: string

  /** `country` is the browser's, which comes first among the price areas. */
  constructor(
    readonly site: SiteStore,
    tick: Tick = lookTick,
    country: string | null = null
  ) {
    this.#tick = tick
    this.#country = country ?? browserCountry()
  }

  /** Every answer is given. */
  get ready(): boolean {
    return (
      this.area !== null &&
      this.fuse !== null &&
      this.batteries.length > 0 &&
      this.batteries.every((battery) => wh(battery) !== null)
    )
  }

  /**
   * Asks the box whether there is a plan to turn on. A box that cannot say
   * has none to offer at first, and the setup ends as it did before. Asked
   * again, the newest answer counts: a plan turned on elsewhere is no longer
   * offered. A box that does not answer leaves the offer as it was.
   */
  async load(): Promise<void> {
    const now = await this.#ask(PLAN)
    if (now === undefined) return
    const found = list(at(now, 'devices')) ?? []
    const state = text(at(now, 'state'))
    if ((state !== 'off' && state !== 'failed') || at(now, 'site_meter') !== true || found.length === 0) {
      this.offered = false
      return
    }
    const zones = await this.#ask('/api/prices/zones')
    if (zones === undefined) return
    const all = (list(at(zones, 'zones')) ?? []).map((zone) => {
      const name = (text(at(zone, 'name')) ?? '').split(' — ')
      return areaOf(text(at(zone, 'code')) ?? '', text(at(zone, 'country')) ?? '', name[1] ?? '')
    })
    const home = all.filter((area) => area.country === this.#country)
    const others = [...all.filter((area) => area.country !== this.#country), areaOf('', '', '')]
    this.areas = [home, others].filter((group) => group.length > 0)
    // What an earlier try saved is not asked again. A country that is one
    // area is chosen; of several, the owner chooses.
    const saved = text(at(now, 'price_zone'))
    this.area = all.find((area) => area.code === saved) ?? (home.length === 1 ? home[0]! : null)
    const amps = number(at(now, 'fuse_a'))
    if (amps !== null && amps > 0) this.fuse = fuseOf(Math.trunc(amps), Math.trunc(number(at(now, 'phases')) ?? 3))
    this.batteries = found.map((device) => {
      const kWh = (number(at(device, 'capacity_wh')) ?? 0) / 1_000
      return { id: text(at(device, 'driver')) ?? '', name: text(at(device, 'name')) ?? '', size: kWh > 0 ? String(kWh) : '' }
    })
    this.offered = true
  }

  /** Gives the box the answers and waits until the plan is on. */
  async turnOn(): Promise<void> {
    const area = this.area
    const fuse = this.fuse
    if (!this.ready || this.turningOn || !area || !fuse) return
    this.message = null
    this.turningOn = true
    try {
      try {
        await callBox<unknown>(this.site, {
          method: 'POST',
          path: PLAN,
          body: {
            price_zone: area.code,
            fuse_a: fuse.amps,
            phases: fuse.phases,
            batteries: Object.fromEntries(this.batteries.map((battery) => [battery.id, wh(battery) ?? 0])),
            confirmed: true,
          },
        })
      } catch (err) {
        this.message = words(err)
        return
      }
      for (let asked = 0; asked < PlanSetup.ticks; asked++) {
        await this.#tick()
        // The box restarts on the way, so one that does not answer is asked
        // again.
        const state = at(await this.#ask(PLAN), 'state')
        if (state === 'on') {
          this.isOn = true
          return
        }
        if (state === 'failed') {
          this.message = 'The box could not read your meter, so it only measures for now. Try again.'
          return
        }
      }
      this.message = 'Your box took too long. Try again.'
    } finally {
      this.turningOn = false
    }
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
