/* A home's devices: the box looks for devices on the home's network, and
 * the owner adds the ones it recognises, one at a time: Add, Add, Done.
 *
 * The box does the work (srcfl/ftw, `/api/discovery`): it scans, names what
 * a driver recognises and hands over the driver block it would save. This
 * app reads that block back to the box to try it (`/api/drivers/test`),
 * shows what it read, and adds it (`/api/devices/add`). A device the look
 * does not know is named by hand, inside the same page: this app asks the
 * box for the catalog its own page uses (`/api/drivers/catalog`) and sends
 * back a Modbus block built the way the box's discovery does. It keeps no
 * driver list of its own. The rules and the words are the iPhone app's
 * (`DeviceSetupModel.swift`).
 */

import type { ApiMethod } from '$lib/protocol/messages'
import { BoxApiError, callBox } from './box-api'
import { PlanSetup, at, list, lookTick, number, text, words, type Tick } from './plan-setup.svelte'
import type { SiteStore } from './site.svelte'

/** The words of the page that the model does not say itself. */
export const DEVICE_WORDS = {
  /** The home, in the flow's place while it has no device. */
  addYourDevices: 'Add your devices',
  showsOnceItReads: 'FTW shows your home once it reads your inverter, battery, meter or charger.',
  /** The home's button, the row in Settings, and the page's way to the list. */
  addDevice: 'Add a device',
  /** The row in Settings while a battery waits for its plan. */
  turnOnPlan: 'Turn on the plan',

  title: 'Your devices',
  looking: 'Looking for devices on your network…',
  lookingTakes: 'This can take up to a minute.',
  addByHand: 'Add a device by hand',
  later: 'Set up later',

  /** Over the device on offer: "1 of 3". */
  count: (index: number, of: number) => `${index} of ${of}`,
  found: 'Found on your network',
  /** A device named by hand, and the form's first field. */
  address: 'Address on the home network',
  measuresHome: 'Measures the whole home',
  measuresHomeHint: 'The meter where the home meets the grid.',
  add: 'Add',
  trying: 'Trying…',
  adding: 'Adding…',
  skip: 'Skip',
  back: 'Back',

  setUp: 'Your home is set up.',
  noneFound: 'No devices found',
  noneFoundBody: 'The box looked on your home network and did not recognise an inverter, a meter or a charger.',
  noneAdded: 'No devices added',
  noneAddedBody: 'You left them out for now. Add them any time under Settings, Add a device.',
  added: 'Added',
  skipped: 'Skipped',
  already: 'Already set up',
  moreAnswered: (count: number) => `${count} more answered that FTW does not know yet.`,
  lookAgain: 'Look again',
  goHome: 'Go to my home',
  tryAgain: 'Try again',

  whichDevice: 'Which device is it?',
  search: 'Search',
  oneMoment: 'One moment…',
  noList: 'Your box has no list of devices to add by hand.',
  assistant: 'Ask your AI assistant',
  hybrid: 'Inverter and battery',
  notRecognised: 'Not recognised yet',
  readsOnly: 'FTW reads this device. It does not steer it yet.',
  port: 'Port',
  portHint: 'Usually 502.',
  portHintHuawei: 'Usually 502. If it does not answer, try 6607.',
  usePort: (port: number) => `Use port ${port}`,
  unit: 'Unit ID',
  unitHint: 'Usually 1.',
  addressPlaceholder: '192.168.1.50',
  portPlaceholder: '502',
  unitPlaceholder: '1',
} as const

export type Phase =
  /** Asking the box to look. */
  | 'starting'
  /** The box is looking; a minute or so. */
  | 'looking'
  /** One device on offer: `current`. */
  | 'offering'
  /** Trying the device on offer before it is added. */
  | 'trying'
  /** Adding it. */
  | 'adding'
  /** Leaving it out. */
  | 'skipping'
  /** Nothing more to offer. */
  | 'done'
  /** The owner is adding a device the scan did not recognise. */
  | 'choosing'
  /** The box could not look, with `message` saying why. */
  | 'failed'

/** A device the box recognised, or one the owner named by hand. */
export interface Offer {
  /** `ip:port`. A device left out and then named by hand has it twice. */
  readonly id: string
  readonly name: string
  readonly maker: string | null
  readonly model: string | null
  readonly address: string
  /** What it reads: meter, pv, battery, ev... */
  readonly reads: readonly string[]
  /** The name it is set up under already, when it is. */
  readonly configured: string | null
  /** The driver block, read back to the box as it is. */
  readonly driver: unknown
  /** The owner picked it from the catalog. The scan did not. */
  readonly byHand: boolean
  /** The catalog id, when `byHand`, so a miss can say what to check. */
  readonly handID: string | null
  /** It can measure the whole home: a meter. */
  readonly canMeasureHome: boolean
}

/** A Modbus device the scan saw and no driver recognised. */
export interface UnknownDevice {
  /** `ip:port`. */
  readonly id: string
  readonly ip: string
  readonly port: number
}

/** One Modbus driver from the box's catalog, as the owner picks it. */
export interface DriverChoice {
  /** The driver's path, which no two have. */
  readonly id: string
  /** The catalog id: `huawei`, `solis`. */
  readonly catalogID: string
  readonly name: string
  readonly maker: string | null
  /** What the box's page says to turn on, when it says something. */
  readonly setupHint: string | null
  readonly reads: readonly string[]
  readonly path: string
  /** Inverter and battery, the ones a home is set up around. */
  readonly hybrid: boolean
  /** FTW reads it and does not steer it. */
  readonly readsOnly: boolean
  readonly version: string
  readonly unit: number
  readonly defaultPort: number
  readonly mqtt: boolean
  readonly savedName: string
}

/** What to tell the owner about the device they picked. */
export interface HandNote {
  readonly lines: readonly string[]
  /** A second port worth one tap, when this device is known to use one. */
  readonly otherPort: number | null
}

/** How an offer ended. */
export type Outcome = { readonly kind: 'added'; readonly reading: string | null } | { readonly kind: 'skipped' }

const DISCOVERY = '/api/discovery'
const NO_ADDRESS = 'Enter an address on the home network, such as 192.168.1.50.'

/** A refusal that passes by itself: no answer yet, or busy. */
function passing(error: unknown): boolean {
  return (
    error instanceof BoxApiError &&
    (error.code === 'E_NO_ANSWER' || error.code === 'E_UNAVAILABLE' || error.status === 503)
  )
}

export class DeviceSetup {
  /** How many times the box is asked how its look goes, at `LOOK_TICK_MS`. */
  static readonly lookTicks = 150
  /** How many times a box that does not answer yet is asked to start. */
  static readonly startTries = 20
  /** What to say of an Add that did not go through. */
  static readonly words = words

  phase = $state<Phase>('starting')
  /** The devices to add, in the order the box found them. */
  offers = $state.raw<Offer[]>([])
  index = $state(0)
  /** How each offer ended, by its id. */
  outcomes = $state.raw<Record<string, Outcome>>({})
  /** Devices set up before this look, which are not offered again. */
  alreadySetUp = $state.raw<Offer[]>([])
  /** Modbus devices the scan saw and no driver recognised. */
  unknown = $state.raw<UnknownDevice[]>([])

  /** Modbus drivers the box can add by hand. */
  catalog = $state.raw<DriverChoice[]>([])
  /** The catalog is on its way. */
  catalogLoading = $state(false)
  /** The driver the owner picked, while they fill in where it is. */
  chosen = $state.raw<DriverChoice | null>(null)
  /** The address they are typing: set it with `editAddress`. A scanned device can fill it in. */
  address = $state('')
  /** The Modbus port, as typed. Empty until a driver or a scan sets it. */
  portText = $state('')
  /** The Modbus unit ID, as typed. */
  unitText = $state('')
  /** The box's own page, always with a port, only ever a home address. */
  readonly page: string
  /** What follows the devices: turning on the plan, where there is one to turn on. */
  readonly plan: PlanSetup
  /** The home has a device that measures it whole. */
  homeMeasured = $state(false)
  /** The device on offer measures the whole home: on for the first meter while the home has none. */
  measuresHome = $state(false)
  /** What went wrong, in a sentence. */
  message = $state<string | null>(null)
  /** What the device on offer read when it was tried. */
  reading = $state<string | null>(null)
  /**
   * This run's look has given its answer. The list by hand is there at
   * once, beside a look that still runs and after one that failed: until
   * the look has answered, Back from the list looks again.
   */
  lookEnded = $state(false)

  #tick: Tick
  /** A port the scan reported for the address now in the field. 0 when the owner typed the address. */
  #pinnedPort = 0
  /**
   * Counts the looks, so that one left for the list and started again does
   * not go on asking beside the new one. Closing the page counts as well.
   */
  #looks = 0
  /**
   * Where the box reads a device now, as `host:port`. A device named by
   * hand at one of these is said to be there already: many inverters and
   * loggers take one caller at a time, so a try would hang on the one FTW
   * holds and end in words about the box, not the device.
   */
  #readNow = new Set<string>()

  /**
   * `pageHint` is the box address kept at pairing, such as `10.0.0.2:8080`.
   * A hint that is not on the home network is ignored.
   */
  constructor(
    readonly site: SiteStore,
    tick: Tick = lookTick,
    pageHint: string | null = null
  ) {
    this.#tick = tick
    this.page = DeviceSetup.page(pageHint)
    this.plan = new PlanSetup(site, tick)
  }

  /** How many devices answered that no driver recognised. */
  get unrecognised(): number {
    return this.unknown.length
  }

  /** Back, from the list, returns to a look that has no answer yet. */
  get backLooksAgain(): boolean {
    return this.phase === 'choosing' && this.chosen === null && !this.lookEnded
  }

  /** The scan recognised nothing, so the owner is not done until they add one or leave. */
  get nothingKnown(): boolean {
    return this.offers.length === 0 && this.alreadySetUp.length === 0 && this.added.length === 0
  }

  get current(): Offer | null {
    return this.offers[this.index] ?? null
  }

  /** The offers added, in order. */
  get added(): Offer[] {
    return this.offers.filter((offer) => this.outcomes[offer.id]?.kind === 'added')
  }

  /** The end, with devices found and every one left out by the owner. */
  get leftAllOut(): boolean {
    return this.phase === 'done' && this.offers.length > 0 && this.added.length === 0 && this.alreadySetUp.length === 0
  }

  /**
   * Asks the box to look, and waits for what it finds. Right after pairing
   * the link to the box may still be coming up: a box that does not answer
   * yet is asked again for a while.
   */
  async start(): Promise<void> {
    this.phase = 'starting'
    this.message = null
    this.chosen = null
    this.lookEnded = false
    const mine = ++this.#looks
    for (let tries = 0; ; ) {
      try {
        await this.#call('POST', DISCOVERY)
        // The owner may have gone to the list by hand meanwhile.
        if (!this.#still(mine, 'starting')) return
        break
      } catch (err) {
        if (passing(err) && tries < DeviceSetup.startTries) {
          tries += 1
          await this.#tick()
          if (!this.#still(mine, 'starting')) return
          continue
        }
        if (!this.#still(mine, 'starting')) return
        this.#fail(err, "Your box can't look for devices yet.")
        return
      }
    }
    this.phase = 'looking'
    for (let asked = 0; asked < DeviceSetup.lookTicks; asked++) {
      await this.#tick()
      if (!this.#still(mine, 'looking')) return
      let look: unknown
      try {
        look = await this.#call('GET', DISCOVERY)
      } catch {
        // A box that drops out a moment is asked again.
        continue
      }
      if (!this.#still(mine, 'looking')) return
      const state = at(look, 'state')
      if (state === 'done') {
        await this.#take(look)
        return
      }
      if (state === 'failed') {
        this.phase = 'failed'
        this.message = 'Your box could not look at the network. Try again.'
        return
      }
    }
    this.phase = 'failed'
    this.message = 'Your box took too long to look. Try again.'
  }

  /**
   * The page is closed: a look or a wait for the list that still runs asks
   * the box no more. The iPhone's page cancels its task; a browser has no
   * task to cancel.
   */
  stop(): void {
    this.#looks += 1
  }

  /** Tries the device on offer and adds it once it reads. */
  async add(): Promise<void> {
    const offer = this.current
    if (!offer || this.phase !== 'offering') return
    this.message = null
    this.phase = 'trying'
    let tried: unknown
    try {
      tried = await this.#call('POST', '/api/drivers/test', offer.driver)
    } catch (err) {
      this.phase = 'offering'
      this.message = words(err)
      return
    }
    if (at(tried, 'ok') !== true) {
      this.phase = 'offering'
      this.message = noAnswer(offer)
      return
    }
    const read = DeviceSetup.reading(tried)
    this.reading = read
    this.phase = 'adding'
    try {
      await this.#call('POST', '/api/devices/add', { driver: offer.driver, site_meter: this.measuresHome })
    } catch (err) {
      // Set up meanwhile, by this phone or another: it is there.
      if (!(err instanceof BoxApiError && err.status === 409)) {
        this.phase = 'offering'
        this.message = words(err)
        return
      }
    }
    if (this.measuresHome) this.homeMeasured = true
    await this.#goOn(offer, { kind: 'added', reading: read })
  }

  /** Leaves the device on offer out. */
  async skip(): Promise<void> {
    const offer = this.current
    if (!offer || this.phase !== 'offering') return
    this.message = null
    this.phase = 'skipping'
    await this.#goOn(offer, { kind: 'skipped' })
  }

  /**
   * Asks the box for its catalog and opens the form. Huawei and Solis come
   * first. It is there at once, beside a look that still runs and after one
   * that failed: nobody waits for a look to name a device they know. The
   * look is left then, and Back from the list looks again. A new box
   * restarts once right after it is paired, to take the home's time zone:
   * a box that does not answer yet is asked again for a while, as a look
   * asks it.
   */
  async beginManual(): Promise<void> {
    if (!['starting', 'looking', 'failed', 'done', 'choosing'].includes(this.phase)) return
    this.phase = 'choosing'
    this.message = null
    this.chosen = null
    const first = this.unknown[0]
    if (this.address === '' && first) this.use(first)
    if (this.catalog.length > 0 || this.catalogLoading) {
      if (!this.catalogLoading) await this.#loadReadNow()
      return
    }
    this.catalogLoading = true
    const open = this.#looks
    try {
      for (let tries = 0; ; ) {
        try {
          this.catalog = DeviceSetup.readCatalog(await this.#call('GET', '/api/drivers/catalog'))
          await this.#loadReadNow()
          return
        } catch (err) {
          if (!(passing(err) && tries < DeviceSetup.startTries)) {
            this.message = words(err)
            return
          }
          tries += 1
          await this.#tick()
          if (open !== this.#looks || this.phase !== 'choosing' || this.chosen !== null) return
        }
      }
    } finally {
      this.catalogLoading = false
    }
  }

  /** Puts a scanned address into the form, and the port the scan saw. */
  use(device: UnknownDevice): void {
    this.address = device.ip
    this.#pinnedPort = device.port
    this.portText = String(device.port)
  }

  /** The owner is typing the address. A scanned address keeps its port. */
  editAddress(raw: string): void {
    this.address = raw
    const trimmed = raw.trim()
    const found = this.unknown.find((device) => device.ip === trimmed)
    if (found) {
      this.#pinnedPort = found.port
      this.portText = String(found.port)
    } else {
      this.#pinnedPort = 0
    }
  }

  /** The driver to try. Its port and unit fill the fields, unless the scan already named a port. */
  pick(choice: DriverChoice): void {
    this.chosen = choice
    this.message = null
    this.portText = String(this.#pinnedPort > 0 ? this.#pinnedPort : choice.defaultPort)
    this.unitText = String(choice.unit)
  }

  /** One tap to the other port a device is known to answer on. */
  usePort(port: number): void {
    this.portText = String(port)
    this.#pinnedPort = 0
  }

  /** The catalog, filtered and ordered: the hybrids an electrician asks for, then the rest. */
  matching(query: string): DriverChoice[] {
    const q = folded(query.trim())
    return this.catalog
      .filter(
        (choice) =>
          q === '' ||
          folded(choice.name).includes(q) ||
          folded(choice.maker ?? '').includes(q) ||
          folded(choice.catalogID).includes(q)
      )
      .sort((a, b) => rank(a) - rank(b) || a.name.localeCompare(b.name, 'en', { sensitivity: 'accent' }))
  }

  /** What to say about the device on the form. */
  note(choice: DriverChoice): HandNote {
    return DeviceSetup.note(choice.catalogID)
  }

  /** Back one step: from a try to the form, from the form to the list, from the list to the summary. */
  back(): void {
    this.message = null
    this.reading = null
    const offer = this.current
    if (this.phase === 'offering' && offer?.byHand && this.outcomes[offer.id] === undefined) {
      this.offers = this.offers.filter((other) => !(other.id === offer.id && other.byHand))
      this.index = this.offers.length
      this.phase = 'choosing'
      return
    }
    if (this.phase !== 'choosing') return
    if (this.chosen !== null) this.chosen = null
    else this.phase = 'done'
  }

  /** Builds the device and puts it on offer. Add then tries it. */
  confirmManual(): boolean {
    const choice = this.chosen
    if (!choice || (this.phase !== 'choosing' && this.phase !== 'offering')) return false
    const parsed = DeviceSetup.homeAddress(this.address)
    if (!parsed) {
      this.message = NO_ADDRESS
      return false
    }
    if (parsed.port !== null) this.portText = String(parsed.port)
    const port = parsed.port ?? whole(this.portText.trim()) ?? (this.#pinnedPort > 0 ? this.#pinnedPort : choice.defaultPort)
    if (port < 1 || port > 65535) {
      this.message = 'Port is a whole number from 1 to 65535. 502 is usual.'
      return false
    }
    const unit = whole(this.unitText.trim()) ?? choice.unit
    if (unit < 0 || unit > 247) {
      this.message = 'Unit ID is a whole number from 0 to 247. 1 is usual.'
      return false
    }
    // A device FTW reads already is not tried again: it is there.
    const place = `${parsed.host}:${port}`
    const there = (offer: Offer) => offer.id === place
    if (this.#readNow.has(place) || this.alreadySetUp.some(there) || this.added.some(there)) {
      this.message = 'FTW already reads a device at this address.'
      return false
    }
    this.message = null
    const offer = offerOf({
      id: place,
      name: choice.name,
      maker: choice.maker,
      model: null,
      address: parsed.host,
      reads: choice.reads,
      configured: null,
      driver: DeviceSetup.driverBlock(choice, parsed.host, port, unit),
      byHand: true,
      handID: choice.catalogID,
    })
    this.offers = [...this.offers.filter((other) => !(other.byHand && this.outcomes[other.id] === undefined)), offer]
    this.index = this.offers.length - 1
    this.measuresHome = !this.homeMeasured && offer.canMeasureHome
    this.reading = null
    this.phase = 'offering'
    return true
  }

  // What the box says, read.

  /** What a tried device read, in a few words: its first reading. */
  static reading(tried: unknown): string | null {
    for (const reading of list(at(tried, 'readings')) ?? []) {
      const watts = number(at(reading, 'raw_w')) ?? number(at(reading, 'smoothed_w'))
      if (watts === null) continue
      const kw = Math.abs(watts) / 1000
      return `${what(text(at(reading, 'type')))} ${kw.toFixed(kw < 10 ? 1 : 0)} kW`
    }
    return null
  }

  /**
   * A model's name as its maker prints it. A driver that read only a type
   * code hands over "0x0E0E": a register's value, not a name, and not for
   * an owner to read.
   */
  static modelName(raw: string | null | undefined): string | null {
    if (!raw || /^0[xX][0-9A-Fa-f]+$/.test(raw)) return null
    return raw
  }

  /** `host:port` of an endpoint such as `modbus://192.168.1.50:502`. */
  static placeOfEndpoint(endpoint: string): string | null {
    const cut = endpoint.indexOf('://')
    if (cut < 0) return null
    const rest = endpoint.slice(cut + 3).split('/')[0] ?? ''
    return rest === '' ? null : rest.replaceAll('[', '').replaceAll(']', '').toLowerCase()
  }

  /** The box's page. `hint` is what pairing stored. Anything that is not on the home network becomes `http://ftw.local:8080`. */
  static page(hint: string | null | undefined): string {
    const fallback = 'http://ftw.local:8080'
    let raw = (hint ?? '').trim()
    if (raw === '' || raw.includes('@')) return fallback
    const lower = raw.toLowerCase()
    if (lower.startsWith('http://')) raw = raw.slice(7)
    else if (lower.startsWith('https://')) raw = raw.slice(8)
    else if (lower.includes('://')) return fallback
    const cut = raw.search(/[/?#]/)
    if (cut >= 0) raw = raw.slice(0, cut)
    const parsed = hostPort(raw)
    if (!parsed || !localName(parsed.host) || parsed.port < 1 || parsed.port > 65535) return fallback
    return `http://${parsed.host.includes(':') ? `[${parsed.host}]` : parsed.host}:${parsed.port}`
  }

  /** An address the box will accept for a device: a private or link-local IP, and a port if one was typed after it. */
  static homeAddress(raw: string): { host: string; port: number | null } | null {
    let typed = raw.trim()
    if (typed === '' || /\s/.test(typed)) return null
    let written: number | null = null
    if (typed.startsWith('[')) {
      const end = typed.indexOf(']')
      if (end < 0) return null
      const host = withoutZone(typed.slice(1, end))
      const rest = typed.slice(end + 1)
      if (rest !== '') {
        const port = rest.startsWith(':') ? whole(rest.slice(1)) : null
        if (port === null || port < 1 || port > 65535) return null
        written = port
      }
      return isDeviceIP(host) ? { host: host.toLowerCase(), port: written } : null
    }
    const colon = typed.lastIndexOf(':')
    if (colon >= 0 && typed.indexOf(':') === colon) {
      const tail = typed.slice(colon + 1)
      const port = /^\d+$/.test(tail) ? Number(tail) : 0
      if (port >= 1 && port <= 65535) {
        written = port
        typed = typed.slice(0, colon)
      }
    }
    return isDeviceIP(typed) ? { host: canonical(typed), port: written } : null
  }

  /** Modbus drivers from `GET /api/drivers/catalog`, Huawei and Solis first when the list is sorted later. */
  static readCatalog(reply: unknown): DriverChoice[] {
    const seen = new Set<string>()
    const out: DriverChoice[] = []
    for (const entry of list(at(reply, 'entries')) ?? []) {
      const protocols = texts(at(entry, 'protocols'))
      if (!protocols.includes('modbus')) continue
      const path = text(at(entry, 'path')) ?? ''
      if (path === '' || seen.has(path)) continue
      seen.add(path)
      const catalogID = said(at(entry, 'id')) ?? (text(at(entry, 'filename')) ?? '').replace(/\.lua$/, '')
      const defaults = at(entry, 'connection_defaults')
      const reads = texts(at(entry, 'capabilities'))
      out.push({
        id: path,
        catalogID,
        name: said(at(entry, 'name')) ?? (catalogID === '' ? 'device' : catalogID),
        maker: said(at(entry, 'manufacturer')),
        setupHint: tailored(catalogID) ? null : said(at(entry, 'setup_hint')),
        reads,
        path,
        hybrid: reads.includes('pv') && reads.includes('battery'),
        readsOnly: at(entry, 'read_only') === true,
        version: text(at(entry, 'version')) ?? '',
        unit: wholeValue(at(defaults, 'unit_id')) ?? 1,
        defaultPort: wholeValue(at(defaults, 'port')) ?? 502,
        mqtt: protocols.includes('mqtt'),
        savedName: catalogID === '' ? 'device' : catalogID,
      })
    }
    return out
  }

  /** The Modbus block `POST /api/devices/add` accepts, built as the box's discovery builds one. */
  static driverBlock(choice: DriverChoice, host: string, port: number, unit: number): Record<string, unknown> {
    const capabilities: Record<string, unknown> = { modbus: { host, port, unit_id: unit } }
    if (choice.mqtt) capabilities['mqtt'] = { host, port: 1883 }
    const block: Record<string, unknown> = { name: choice.savedName, lua: choice.path, capabilities }
    if (choice.catalogID === 'goodwe' && versionAtLeast(choice.version, '1.0.2')) {
      block['config'] = { profile: 'community-v1' }
    }
    if (choice.readsOnly && choice.reads.includes('battery')) block['battery_telemetry_only'] = true
    return block
  }

  /** Huawei and Solis get the words an electrician needs. Everyone else gets the short form. */
  static note(catalogID: string): HandNote {
    switch (catalogID) {
      case 'huawei':
        return {
          lines: [
            'Huawei SUN2000 and its LUNA2000 battery are read through the Smart Dongle on the home Wi-Fi.',
            'In the FusionSolar app, open the dongle and set Modbus TCP to Enable (unrestricted).',
            "The address is the dongle's address on the home Wi-Fi.",
            'Port 502 is usual. If it does not answer, try 6607. Unit ID is 1.',
          ],
          otherPort: 6607,
        }
      case 'solis':
      case 'solis_string':
        return {
          lines: [
            'A Solis inverter is read through its Wi-Fi or LAN logger, plugged into the inverter.',
            "Connect the logger's network cable to the router. It answers on port 502. Unit ID is 1.",
          ],
          otherPort: null,
        }
      default:
        return {
          lines: [
            'The address is the device on the home network. Port 502 and unit ID 1 are usual. Modbus TCP has to be on at the device.',
          ],
          otherPort: null,
        }
    }
  }

  // The steps between.

  /** This look is still the one that runs, and the page is where it left it. */
  #still(mine: number, phase: Phase): boolean {
    return mine === this.#looks && this.phase === phase
  }

  #call(method: ApiMethod, path: string, body?: unknown): Promise<unknown> {
    return callBox<unknown>(this.site, { method, path, ...(body === undefined ? {} : { body }) })
  }

  /** What the box answers, or undefined when it does not. */
  async #ask(path: string): Promise<unknown> {
    try {
      return await this.#call('GET', path)
    } catch {
      return undefined
    }
  }

  async #take(look: unknown): Promise<void> {
    this.lookEnded = true
    this.homeMeasured = at(look, 'site_meter') === true
    const fresh: Offer[] = []
    const before: Offer[] = []
    const seen: UnknownDevice[] = []
    for (const device of list(at(look, 'devices')) ?? []) {
      const suggestion = at(device, 'suggestion')
      const driver = at(suggestion, 'driver')
      const ip = text(at(device, 'ip')) ?? ''
      if (suggestion === undefined || driver === undefined) {
        if (at(device, 'protocol') === 'modbus' && ip !== '') {
          const port = Math.trunc(number(at(device, 'port')) ?? 502) || 502
          seen.push({ id: `${ip}:${port}`, ip, port })
        }
        continue
      }
      const offer = offerOf({
        id: `${ip}:${Math.trunc(number(at(device, 'port')) ?? 0)}`,
        name: text(at(suggestion, 'name')) ?? 'A device',
        maker: text(at(suggestion, 'manufacturer')),
        model: DeviceSetup.modelName(text(at(suggestion, 'model'))),
        address: ip,
        reads: texts(at(suggestion, 'capabilities')),
        configured: text(at(suggestion, 'configured')),
        driver,
      })
      if (offer.configured === null) fresh.push(offer)
      else before.push(offer)
    }
    this.offers = fresh
    this.alreadySetUp = before
    this.unknown = seen
    this.index = 0
    this.outcomes = {}
    if (fresh.length === 0) {
      await this.plan.load()
      // The owner opened the list by hand meanwhile: it stays open.
      if (this.phase !== 'looking') return
    }
    this.#show()
  }

  /** The device on offer is done with: the next one, or the end. */
  async #goOn(offer: Offer, outcome: Outcome): Promise<void> {
    if (this.index + 1 === this.offers.length) await this.plan.load()
    this.outcomes = { ...this.outcomes, [offer.id]: outcome }
    if (outcome.kind === 'added') this.#know(offer.address)
    this.index += 1
    this.#show()
  }

  /** The next offer, or the end. */
  #show(): void {
    this.reading = null
    const current = this.current
    if (!current) {
      this.phase = 'done'
      return
    }
    this.measuresHome = !this.homeMeasured && current.canMeasureHome
    this.phase = 'offering'
  }

  #fail(error: unknown, unknown: string): void {
    this.phase = 'failed'
    if (error instanceof BoxApiError && (error.status === 404 || error.code === 'E_UNKNOWN_OP')) {
      this.message = unknown
    } else {
      this.message = error instanceof BoxApiError ? error.help : "That didn't work. Try again."
    }
  }

  /**
   * Asks the box where it reads a device now: each device it has known
   * (`GET /api/devices`) whose driver still runs (`GET /api/drivers`). A
   * box that cannot say leaves what was known as it is.
   */
  async #loadReadNow(): Promise<void> {
    const running = Object.keys(record(await this.#ask('/api/drivers')) ?? {})
    if (running.length === 0) return
    const known = list(at(await this.#ask('/api/devices'), 'devices'))
    if (!known) return
    const places = new Set<string>()
    for (const device of known) {
      const name = text(at(device, 'driver_name'))
      if (name === null || !running.includes(name)) continue
      const place = DeviceSetup.placeOfEndpoint(text(at(device, 'endpoint')) ?? '')
      if (place !== null) places.add(place)
    }
    this.#readNow = places
  }

  /**
   * A device was added at `address`: it no longer counts among those that
   * answered and were not known, and the next one's form starts without it.
   */
  #know(address: string): void {
    this.unknown = this.unknown.filter((device) => device.ip !== address)
    if (DeviceSetup.homeAddress(this.address)?.host !== address) return
    this.address = ''
    this.#pinnedPort = 0
  }
}

function offerOf(
  offer: Omit<Offer, 'byHand' | 'handID' | 'canMeasureHome'> & { byHand?: boolean; handID?: string | null }
): Offer {
  return { byHand: false, handID: null, ...offer, canMeasureHome: offer.reads.includes('meter') }
}

/** A plain object the box answered, or null. */
function record(json: unknown): Record<string, unknown> | null {
  return json !== null && typeof json === 'object' && !Array.isArray(json) ? (json as Record<string, unknown>) : null
}

/** The strings of a list the box answered. */
function texts(json: unknown): string[] {
  return (list(json) ?? []).filter((item): item is string => typeof item === 'string')
}

/** A string that says something. */
function said(json: unknown): string | null {
  return text(json) || null
}

/** A whole number as typed: digits, with a sign at most. */
function whole(typed: string): number | null {
  if (!/^[+-]?\d+$/.test(typed)) return null
  const n = Number(typed)
  return Number.isSafeInteger(n) ? n : null
}

/** A whole number the box sent, as a number or in a string. */
function wholeValue(json: unknown): number | null {
  const n = number(json)
  if (n !== null && Number.isInteger(n)) return n
  return whole(text(json) ?? '')
}

/** Without case and accents, as a search reads a name. */
function folded(name: string): string {
  return name.normalize('NFD').replace(/\p{M}/gu, '').toLowerCase()
}

function what(type: string | null): string {
  switch (type) {
    case 'pv':
      return 'Solar'
    case 'meter':
      return 'Grid'
    case 'battery':
      return 'Battery'
    case 'ev':
      return 'Charger'
    default:
      return 'Power'
  }
}

function tailored(catalogID: string): boolean {
  return catalogID === 'huawei' || catalogID === 'solis' || catalogID === 'solis_string'
}

/** Huawei and Solis first, then other inverter-and-battery devices, then the rest. */
function rank(choice: DriverChoice): number {
  if (tailored(choice.catalogID)) return 0
  return choice.hybrid ? 1 : 2
}

function noAnswer(offer: Offer): string {
  if (offer.byHand && offer.handID === 'huawei') {
    return `The Huawei dongle at ${offer.address} did not answer. In the FusionSolar app, set Modbus TCP on the dongle to Enable (unrestricted). Try port 502, then 6607. Unit ID is 1.`
  }
  if (offer.byHand && (offer.handID === 'solis' || offer.handID === 'solis_string')) {
    return `The Solis logger at ${offer.address} did not answer. Plug its network cable into the router and check that the logger is on. Port 502, unit ID 1.`
  }
  return `${offer.name} at ${offer.address} did not answer. Check that it is on and that Modbus TCP is turned on, then try again.`
}

function withoutZone(host: string): string {
  const zone = host.indexOf('%')
  return zone < 0 ? host : host.slice(0, zone)
}

function hostPort(raw: string): { host: string; port: number } | null {
  if (raw.startsWith('[')) {
    const end = raw.indexOf(']')
    if (end < 0) return null
    const host = withoutZone(raw.slice(1, end)).toLowerCase()
    const rest = raw.slice(end + 1)
    if (rest === '') return { host, port: 8080 }
    const port = rest.startsWith(':') ? whole(rest.slice(1)) : null
    return port === null ? null : { host, port }
  }
  const colon = raw.lastIndexOf(':')
  if (colon >= 0 && raw.indexOf(':') === colon && /^\d*$/.test(raw.slice(colon + 1))) {
    const host = raw.slice(0, colon)
    const port = whole(raw.slice(colon + 1))
    return port === null || host === '' ? null : { host: host.toLowerCase(), port }
  }
  const host = withoutZone(raw)
  return host === '' ? null : { host: host.toLowerCase(), port: 8080 }
}

/** A name the browser may open: the home's own names, and a private or link-local address. */
function localName(host: string): boolean {
  return (
    host === 'localhost' ||
    host.endsWith('.local') ||
    host.endsWith('.localhost') ||
    host.endsWith('.home.arpa') ||
    isDeviceIP(host)
  )
}

/** A private, loopback or link-local address. A name is not one: the box refuses it. */
function isDeviceIP(host: string): boolean {
  const v4 = ipv4(host)
  if (v4) {
    const [a = 0, b = 0] = v4
    return a === 10 || a === 127 || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168) || (a === 169 && b === 254)
  }
  const v6 = ipv6(withoutZone(host))
  if (!v6) return false
  const first = v6[0] ?? 0
  const loopback = v6.every((group, i) => group === (i === 7 ? 1 : 0))
  return loopback || (first & 0xfe00) === 0xfc00 || (first & 0xffc0) === 0xfe80
}

function canonical(host: string): string {
  return ipv4(host)?.join('.') ?? withoutZone(host.toLowerCase())
}

/** Four decimal octets, 0 to 255, without a leading zero. */
function ipv4(host: string): number[] | null {
  const parts = host.split('.')
  if (parts.length !== 4) return null
  const out: number[] = []
  for (const part of parts) {
    if (!/^(0|[1-9]\d{0,2})$/.test(part) || Number(part) > 255) return null
    out.push(Number(part))
  }
  return out
}

/** The eight groups of an IPv6 address: hex groups, one `::` at most, a dotted IPv4 tail. */
function ipv6(host: string): number[] | null {
  const gap = host.indexOf('::')
  if (gap < 0) {
    const all = groups(host, true)
    return all?.length === 8 ? all : null
  }
  if (host.indexOf('::', gap + 1) >= 0) return null
  const head = groups(host.slice(0, gap), false)
  const tail = groups(host.slice(gap + 2), true)
  if (!head || !tail || head.length + tail.length > 7) return null
  return [...head, ...new Array<number>(8 - head.length - tail.length).fill(0), ...tail]
}

function groups(part: string, v4Last: boolean): number[] | null {
  if (part === '') return []
  const out: number[] = []
  const all = part.split(':')
  for (const [i, group] of all.entries()) {
    if (/^[0-9a-fA-F]{1,4}$/.test(group)) {
      out.push(parseInt(group, 16))
      continue
    }
    const v4 = v4Last && i === all.length - 1 ? ipv4(group) : null
    if (!v4) return null
    const [a = 0, b = 0, c = 0, d = 0] = v4
    out.push((a << 8) | b, (c << 8) | d)
  }
  return out
}

/** The first three numbers of a version, compared with the catalog's Goodwe rule. */
function versionAtLeast(version: string, minimum: string): boolean {
  const three = (s: string): number[] | null => {
    const parts = s.split('.').filter((part) => part !== '')
    if (parts.length < 3) return null
    const out: number[] = []
    for (const part of parts.slice(0, 3)) {
      const digits = /^\d+/.exec(part)?.[0]
      if (digits === undefined) return null
      out.push(Number(digits))
    }
    return out
  }
  const got = three(version)
  const want = three(minimum)
  if (!got || !want) return false
  for (let i = 0; i < 3; i++) {
    const g = got[i] ?? 0
    const w = want[i] ?? 0
    if (g !== w) return g > w
  }
  return true
}
