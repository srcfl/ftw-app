/* A home's first setup, pretended: the routes a new box answers while its
 * owner adds devices and turns on the plan. For looking at that walk in a
 * browser and for testing it over a whole session, with no hardware. The
 * iPhone's PretendSetupBox, in the box's own words.
 *
 * `fresh` is a box nobody has set up: it reads nothing, and its look finds a
 * grid meter, a hybrid inverter, a charger and one address no driver knows.
 * The meter and the charger answer at once; the hybrid on the second try.
 * Otherwise the home is set up, as the simulated home is: the hybrid and
 * the charger are read, the plan is on, and a look finds the meter new.
 */

const LOOK_MS = 2_500
const PLAN_MS = 4_000

interface Known {
  /** The driver's name, which is its key in `GET /api/drivers`. */
  driver: string
  name: string
  maker: string
  model: string | null
  host: string
  reads: string[]
}

const FOUND: Known[] = [
  { driver: 'meter', name: 'Grid meter', maker: 'Eastron', model: 'SDM630', host: '192.168.1.21', reads: ['meter'] },
  { driver: 'hybrid', name: 'Hybrid inverter', maker: 'Sungrow', model: 'SH10RT', host: '192.168.1.20', reads: ['meter', 'pv', 'battery'] },
  { driver: 'garo', name: 'EV charger', maker: 'Garo', model: null, host: '192.168.1.23', reads: ['ev'] },
]

const CATALOG = [
  { id: 'huawei', name: 'Huawei SUN2000 Hybrid Inverter', maker: 'Huawei', readOnly: true, hint: 'Ask your installer to set Modbus TCP to Enable (unrestricted) on the Smart Dongle.' },
  { id: 'solis', name: 'Solis hybrid inverter', maker: 'Ginlong Solis', readOnly: false, hint: 'Fit an S2-WL-ST Wi-Fi/LAN logger and note its address.' },
  { id: 'sungrow', name: 'Sungrow hybrid inverter', maker: 'Sungrow', readOnly: false, hint: null },
]

const ZONES = [
  ['FI', 'Finland', 'Finland'],
  ['NO1', 'Norway', 'Norway — Oslo'],
  ['SE3', 'Sweden', 'Sweden — Stockholm'],
  ['SE4', 'Sweden', 'Sweden — Malmö'],
]

/** What the pretend box answers: a status and a JSON body. */
export interface SetupAnswer {
  status: number
  value: unknown
}

export class SimSetup {
  #now: () => number
  #looked: number | null = null
  #hybridTries = 0
  #added: Known[] = []
  #turnedOn: number | null = null

  constructor(now: () => number, fresh: boolean) {
    this.#now = now
    if (!fresh) {
      this.#added = FOUND.filter((device) => device.driver !== 'meter')
      this.#turnedOn = now() - PLAN_MS
    }
  }

  /** The answer on a setup route, or null when `route` is not one. */
  answer(route: string, body: Record<string, unknown>): SetupAnswer | null {
    const ok = (value: unknown): SetupAnswer => ({ status: 200, value })
    switch (route) {
      case 'GET /api/drivers':
        return ok(Object.fromEntries(this.#added.map((device) => [device.driver, { name: device.name }])))
      case 'GET /api/devices':
        return ok({
          devices: this.#added.map((device) => ({
            driver_name: device.driver,
            make: device.maker,
            endpoint: `modbus://${device.host}:502`,
          })),
        })
      case 'POST /api/discovery':
        this.#looked = this.#now()
        return ok({ state: 'scanning' })
      case 'GET /api/discovery':
        if (this.#looked === null || this.#now() - this.#looked < LOOK_MS) return ok({ state: 'scanning' })
        return ok({
          state: 'done',
          site_meter: false,
          devices: [
            ...FOUND.map((device) => this.#seen(device)),
            { ip: '192.168.1.30', port: 502, protocol: 'modbus' },
          ],
        })
      case 'POST /api/drivers/test': {
        const name = String(body['name'] ?? '')
        if (name === 'hybrid' && ++this.#hybridTries === 1) return ok({ ok: false })
        const [type, watts] = name === 'garo' ? ['ev', 0] : name === 'meter' ? ['meter', -640] : ['pv', 3_420]
        return ok({ ok: true, readings: [{ type, raw_w: watts }] })
      }
      case 'GET /api/drivers/catalog':
        return ok({ entries: CATALOG.map((entry) => catalogEntry(entry)) })
      case 'POST /api/devices/add': {
        const driver = (body['driver'] ?? {}) as Record<string, unknown>
        const name = String(driver['name'] ?? 'device')
        if (this.#added.some((device) => device.driver === name)) return { status: 409, value: { error: 'already set up' } }
        const config = (driver['config'] ?? {}) as Record<string, unknown>
        this.#added.push(
          FOUND.find((device) => device.driver === name) ?? {
            driver: name,
            name,
            maker: name,
            model: null,
            host: String(config['host'] ?? driver['host'] ?? '192.168.1.60'),
            reads: ['meter', 'pv', 'battery'],
          }
        )
        return ok({ status: 'ok' })
      }
      case 'POST /api/setup/plan':
        this.#turnedOn = this.#now()
        return ok({})
      case 'GET /api/setup/plan': {
        const since = this.#turnedOn === null ? null : this.#now() - this.#turnedOn
        // The hybrid is the one FTW can control.
        const battery = this.#added.find((device) => device.reads.includes('battery'))
        return ok({
          state: since === null ? 'off' : since < PLAN_MS ? 'working' : 'on',
          site_meter: true,
          price_zone: '',
          fuse_a: 0,
          phases: 3,
          devices: battery ? [{ driver: battery.driver, name: battery.name, capacity_wh: 0 }] : [],
        })
      }
      case 'GET /api/prices/zones':
        return ok({ zones: ZONES.map(([code, country, name]) => ({ code, country, name })) })
      default:
        return null
    }
  }

  /** A device as the look reports it: what to add it as, and under which name it is set up already. */
  #seen(device: Known): Record<string, unknown> {
    const configured = this.#added.some((added) => added.driver === device.driver)
    return {
      ip: device.host,
      port: 502,
      protocol: 'modbus',
      suggestion: {
        name: device.name,
        manufacturer: device.maker,
        ...(device.model ? { model: device.model } : {}),
        capabilities: device.reads,
        ...(configured ? { configured: device.driver } : {}),
        driver: { name: device.driver, lua: `${device.driver}.lua` },
      },
    }
  }
}

function catalogEntry(entry: (typeof CATALOG)[number]): Record<string, unknown> {
  return {
    id: entry.id,
    name: entry.name,
    manufacturer: entry.maker,
    path: `drivers/${entry.id}.lua`,
    filename: `${entry.id}.lua`,
    protocols: ['modbus'],
    capabilities: ['meter', 'pv', 'battery'],
    read_only: entry.readOnly,
    version: '2.2.2',
    connection_defaults: { port: 502, unit_id: 1 },
    ...(entry.hint ? { setup_hint: entry.hint } : {}),
  }
}
