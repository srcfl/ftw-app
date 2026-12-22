/* A home's first setup, pretended: the routes a new box answers while its
 * devices are added and its owner turns on the plan. For testing that walk
 * over a whole session, with no hardware.
 *
 * `fresh` is a box nobody has set up: it reads nothing until a device is
 * added on it, as its own page or an assistant adds one (`POST
 * /api/devices/add`). The app adds none, so nothing here stands in for the
 * box's look or its list of drivers. Otherwise the home is set up, as the
 * simulated home is: the hybrid and the charger are read, and the plan is
 * on.
 */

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

/** The devices of the simulated home, by the name each is added under. */
const FOUND: Known[] = [
  { driver: 'meter', name: 'Grid meter', maker: 'Eastron', model: 'SDM630', host: '192.168.1.21', reads: ['meter'] },
  { driver: 'hybrid', name: 'Hybrid inverter', maker: 'Sungrow', model: 'SH10RT', host: '192.168.1.20', reads: ['meter', 'pv', 'battery'] },
  { driver: 'garo', name: 'EV charger', maker: 'Garo', model: null, host: '192.168.1.23', reads: ['ev'] },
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
}
