/* The device setup: the box looks, each device is added or left out, and a
 * device the look does not know is named by hand. The iPhone's
 * DeviceSetupTests, against a box that answers by hand. Where the iPhone's
 * test builds a refusal without a sentence, this box refuses on the wire
 * and box-api gives the sentence, as it does for a view. */

import { beforeEach, describe, expect, it, vi } from 'vitest'
import { stepUp, stepUpHelp } from '$lib/identity/stepup'
import { CAP_API_PASSTHROUGH } from '$lib/protocol/contract'
import type { ApiReq } from '$lib/protocol/messages'
import { ApiError } from '$lib/protocol/session'
import { BoxApiError } from './box-api'
import { DEVICE_WORDS, DeviceSetup } from './device-setup.svelte'
import type { SiteStore } from './site.svelte'

// The passkey step, answered by the test. Its sentences stay the real ones.
vi.mock('$lib/identity/stepup', async (importOriginal) => {
  const real = await importOriginal<typeof import('$lib/identity/stepup')>()
  return { ...real, stepUp: vi.fn(async () => 'done'), stepUpHelp: vi.fn(real.stepUpHelp) }
})

const noTick = async () => {}

/** How the box takes an Add: a status it answers with, no answer, or a passkey first. */
type Refusal = number | 'no answer' | 'passkey'

/** A box that answers the device setup as a test says. */
function scriptedBox(looks: unknown[], tests: unknown[] = []) {
  const calls: { method: string; path: string; body: unknown; stepUp: boolean }[] = []
  const box = {
    /** The status a box too old to look answers with. */
    startError: null as number | null,
    catalog: undefined as unknown,
    /** The first starts that find no box yet. */
    startFailures: 0,
    /** Before those: starts that find a box still starting (503) or busy. */
    startRefusals: [] as (503 | 'busy')[],
    /** The first asks for the catalog that find no box yet. */
    catalogFailures: 0,
    /** What the box reads now and has known. Undefined is a box that does not say. */
    drivers: undefined as unknown,
    devices: undefined as unknown,
    addError: null as Refusal | null,
    /** Something that happens while the box is asked for `path`, before it answers. */
    meanwhile: null as { path: string; act: () => Promise<void> } | null,
    calls,
    get asked() {
      return calls.map((call) => `${call.method} ${call.path}`)
    },
    get adds() {
      return calls.filter((call) => call.path === '/api/devices/add').map((call) => call.body as Record<string, any>)
    },
  }
  const answer = (value: unknown, status = 200) => ({
    status,
    headers: {},
    body: value === undefined ? new Uint8Array() : new TextEncoder().encode(JSON.stringify(value)),
  })
  const noAnswer = () => new Error('no answer')
  const site = {
    siteId: 'home',
    canConfigure: true,
    session: { caps: new Set([CAP_API_PASSTHROUGH]), phase: 'streaming' },
    api: async (req: ApiReq) => {
      const body = req.body ? JSON.parse(new TextDecoder().decode(req.body)) : undefined
      calls.push({ method: req.method, path: req.path, body, stepUp: req.stepUp === true })
      if (box.meanwhile?.path === req.path) {
        const { act } = box.meanwhile
        box.meanwhile = null
        await act()
      }
      switch (req.path) {
        case '/api/discovery':
          if (req.method !== 'POST') return answer(looks.length > 1 ? looks.shift() : looks[0])
          if (box.startError !== null) return answer({ error: 'not found' }, box.startError)
          if (box.startRefusals.length > 0) {
            if (box.startRefusals.shift() === 503) return answer({ error: 'starting' }, 503)
            throw new ApiError({ code: 'E_UNAVAILABLE', retryable: true, args: { reason: 'busy' } })
          }
          if (box.startFailures > 0) {
            box.startFailures -= 1
            throw noAnswer()
          }
          return answer({ state: 'scanning' })
        case '/api/drivers/test':
          return answer(tests.length > 1 ? tests.shift() : tests[0])
        case '/api/devices/add':
          if (box.addError === 'no answer') throw noAnswer()
          if (box.addError === 'passkey' && !req.stepUp) {
            throw new ApiError({ code: 'E_NEEDS_STEP_UP', retryable: false, args: {} })
          }
          if (typeof box.addError === 'number') return answer({ error: 'refused' }, box.addError)
          return answer({ status: 'ok' })
        case '/api/drivers':
          return answer(box.drivers)
        case '/api/devices':
          return answer(box.devices)
        case '/api/drivers/catalog':
          if (box.catalogFailures > 0) {
            box.catalogFailures -= 1
            throw noAnswer()
          }
          return answer(box.catalog)
        default:
          return answer(undefined)
      }
    },
  } as unknown as SiteStore
  return { box, site }
}

/** Something done once, at a moment a test picks: a tap at a look's first tick. */
function once() {
  const tap = {
    act: null as (() => Promise<void>) | null,
    run: async () => {
      const now = tap.act
      tap.act = null
      await now?.()
    },
  }
  return tap
}

const SCANNING = { state: 'scanning' }

function device(ip: string, name: string, reads: string[], configured?: string) {
  const suggestion: Record<string, unknown> = {
    name,
    manufacturer: 'Maker',
    capabilities: reads,
    driver: { name: name.toLowerCase(), lua: `${name.toLowerCase()}.lua` },
  }
  if (configured) suggestion['configured'] = configured
  return { ip, port: 502, protocol: 'modbus', suggestion }
}

const FOUND = {
  state: 'done',
  site_meter: false,
  devices: [
    device('192.168.1.21', 'Meter', ['meter']),
    device('192.168.1.20', 'Inverter', ['meter', 'pv', 'battery']),
    device('192.168.1.22', 'Old', ['pv'], 'old'),
    { ip: '192.168.1.30', port: 502, protocol: 'modbus' },
    { ip: '192.168.1.40', port: 80, protocol: 'http' },
  ],
}

const NOTHING = { state: 'done', site_meter: false, devices: [] }

function tried(ok: boolean, type = 'meter', watts = -600) {
  return { ok, readings: [{ type, raw_w: watts }] }
}

function entry(id: string, name: string, protocols: string[], reads: string[], readOnly = false, version = '1.0.0') {
  return {
    id,
    name,
    manufacturer: name,
    path: `drivers/${id}.lua`,
    filename: `${id}.lua`,
    protocols,
    capabilities: reads,
    read_only: readOnly,
    version,
    connection_defaults: { port: 502, unit_id: 1 },
    setup_hint: 'Ask your installer.',
  }
}

const CATALOG = {
  entries: [
    entry('solis', 'Solis hybrid inverter', ['modbus'], ['meter', 'pv', 'battery']),
    entry('huawei', 'Huawei SUN2000 Hybrid Inverter', ['modbus'], ['meter', 'pv', 'battery'], true, '2.2.2'),
    entry('goodwe', 'GoodWe hybrid', ['modbus'], ['pv', 'battery'], false, '1.0.2'),
    entry('cloud', 'Cloud', ['http'], ['pv']),
    entry('meter', 'Grid meter', ['modbus'], ['meter']),
  ],
}

const names = (offers: readonly { name: string }[]) => offers.map((offer) => offer.name)

describe('the device setup', () => {
  beforeEach(() => {
    vi.mocked(stepUp).mockReset().mockResolvedValue('done')
  })

  it('theBoxLooksAndEachDeviceIsAddedOrLeftOut', async () => {
    const { box, site } = scriptedBox([SCANNING, SCANNING, FOUND], [tried(true)])
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    expect(setup.phase).toBe('offering')
    expect(names(setup.offers)).toEqual(['Meter', 'Inverter'])
    expect(setup.alreadySetUp.map((offer) => offer.configured)).toEqual(['old'])
    expect(setup.unrecognised).toBe(1)
    // The first meter measures the whole home, until one does.
    expect(setup.current?.name).toBe('Meter')
    expect(setup.measuresHome).toBe(true)

    await setup.add()
    expect(box.asked.slice(-2)).toEqual(['POST /api/drivers/test', 'POST /api/devices/add'])
    expect(box.adds[0]?.['site_meter']).toBe(true)
    expect(box.adds[0]?.['driver']?.lua).toBe('meter.lua')
    expect(setup.outcomes['192.168.1.21:502']).toEqual({ kind: 'added', reading: 'Grid 0.6 kW' })
    expect(setup.current?.name).toBe('Inverter')
    expect(setup.measuresHome).toBe(false)

    await setup.skip()
    expect(setup.phase).toBe('done')
    expect(names(setup.added)).toEqual(['Meter'])
    expect(setup.outcomes['192.168.1.20:502']).toEqual({ kind: 'skipped' })
  })

  it('aTypeCodeIsNotAModelName', () => {
    expect(DeviceSetup.modelName('SH10RT')).toBe('SH10RT')
    expect(DeviceSetup.modelName('0x0E0E')).toBeNull()
    expect(DeviceSetup.modelName('0X1f')).toBeNull()
    expect(DeviceSetup.modelName('')).toBeNull()
    expect(DeviceSetup.modelName(null)).toBeNull()
    expect(DeviceSetup.modelName('0x')).toBe('0x')
  })

  /**
   * A refused passkey step that comes without a sentence is no fault: the
   * device stays on offer with nothing said, and Add asks again. Any other
   * refusal has words.
   */
  it('aDismissedFaceIDSaysNothingAndTheDeviceStaysOnOffer', async () => {
    const { box, site } = scriptedBox([FOUND], [tried(true), tried(true)])
    box.addError = 'passkey'
    vi.mocked(stepUp).mockResolvedValueOnce('declined')
    vi.mocked(stepUpHelp).mockReturnValueOnce('')
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    await setup.add()
    expect(setup.phase).toBe('offering')
    expect(setup.message).toBeNull()
    expect(setup.added).toEqual([])
    box.addError = 'no answer'
    await setup.add()
    // The sentence is box-api's: it hands over none that is empty.
    expect(setup.message).toBe("Your box didn't answer. Still trying.")
    box.addError = null
    await setup.add()
    expect(setup.added.length).toBe(1)
    expect(setup.message).toBeNull()

    // The rule itself, with the refusals the iPhone's test builds by hand.
    expect(DeviceSetup.words(new BoxApiError('E_NEEDS_STEP_UP', ''))).toBeNull()
    expect(DeviceSetup.words(new BoxApiError('E_NO_ANSWER', ''))).toBe("That didn't work. Try again.")
  })

  /**
   * In a browser a dismissed passkey prompt has a sentence, the one every
   * page shows for it. The device stays on offer, and Add asks again.
   */
  it('aDismissedPasskeySaysWhatItNeedsAndAddAsksAgain', async () => {
    const { box, site } = scriptedBox([FOUND], [tried(true), tried(true)])
    box.addError = 'passkey'
    vi.mocked(stepUp).mockResolvedValueOnce('declined')
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    await setup.add()
    expect(setup.phase).toBe('offering')
    expect(setup.message).toBe('That needs your face or fingerprint. Try again when you are ready.')
    expect(setup.added).toEqual([])

    await setup.add()
    expect(names(setup.added)).toEqual(['Meter'])
    expect(setup.message).toBeNull()
    // Sent again once the passkey step had run, and only then with its word.
    expect(box.calls.filter((call) => call.path === '/api/devices/add').map((call) => call.stepUp)).toEqual([
      false,
      false,
      true,
    ])
  })

  /** Devices found and every one left out is not "no devices found". */
  it('devicesAllLeftOutAreNotNoneFound', async () => {
    const fresh = {
      state: 'done',
      site_meter: false,
      devices: [device('192.168.1.21', 'Meter', ['meter']), device('192.168.1.20', 'Inverter', ['pv'])],
    }
    const setup = new DeviceSetup(scriptedBox([fresh]).site, noTick)
    await setup.start()
    expect(setup.leftAllOut).toBe(false)
    while (setup.phase === 'offering') await setup.skip()
    expect(setup.phase).toBe('done')
    expect(setup.leftAllOut).toBe(true)
    expect(setup.offers.length).toBeGreaterThan(0)

    const none = new DeviceSetup(scriptedBox([{ state: 'done', devices: [] }]).site, noTick)
    await none.start()
    expect(none.phase).toBe('done')
    expect(none.leftAllOut).toBe(false)
  })

  it('aDeviceThatDoesNotAnswerIsNotAdded', async () => {
    const { box, site } = scriptedBox([FOUND], [tried(false), tried(true, 'pv', 2400)])
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    await setup.add()
    expect(setup.phase).toBe('offering')
    expect(setup.current?.name).toBe('Meter')
    expect(setup.message).toContain('192.168.1.21')
    expect(box.adds).toEqual([])
    // Tried again, it answers.
    await setup.add()
    expect(setup.outcomes['192.168.1.21:502']).toEqual({ kind: 'added', reading: 'Solar 2.4 kW' })
    expect(setup.message).toBeNull()
  })

  it('aDeviceSetUpMeanwhileCountsAsAdded', async () => {
    const { box, site } = scriptedBox([FOUND], [tried(true)])
    box.addError = 409
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    await setup.add()
    expect(setup.current?.name).toBe('Inverter')
    expect(names(setup.added)).toEqual(['Meter'])
  })

  it('anAddTheBoxRefusesStaysOnOffer', async () => {
    const { box, site } = scriptedBox([FOUND], [tried(true)])
    box.addError = 400
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    await setup.add()
    expect(setup.phase).toBe('offering')
    expect(setup.current?.name).toBe('Meter')
    expect(setup.message).toBe("Your box couldn't do that.")
    expect(setup.outcomes).toEqual({})
  })

  it('aBoxThatDoesNotAnswerYetIsAskedAgain', async () => {
    const { box, site } = scriptedBox([FOUND], [tried(true)])
    box.startFailures = 3
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    expect(setup.phase).toBe('offering')
    expect(box.asked.slice(0, 4)).toEqual(Array(4).fill('POST /api/discovery'))
  })

  /** A box that is starting or busy passes by itself, as one that does not answer; any other refusal ends the look. */
  it('aBoxThatIsStartingOrBusyIsAskedAgain', async () => {
    const { box, site } = scriptedBox([FOUND])
    box.startRefusals = [503, 'busy']
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    expect(setup.phase).toBe('offering')
    expect(box.asked.slice(0, 3)).toEqual(Array(3).fill('POST /api/discovery'))

    const refusing = scriptedBox([FOUND])
    refusing.box.startError = 500
    const refused = new DeviceSetup(refusing.site, noTick)
    await refused.start()
    expect(refused.phase).toBe('failed')
    expect(refused.message).toBe('Something went wrong on your box. Nothing has changed.')
    expect(refusing.box.asked).toEqual(['POST /api/discovery'])

    // One that stays away is said so, after the tries a start has.
    const away = scriptedBox([FOUND])
    away.box.startFailures = DeviceSetup.startTries + 1
    const waiting = new DeviceSetup(away.site, noTick)
    await waiting.start()
    expect(waiting.phase).toBe('failed')
    expect(waiting.message).toBe("Your box didn't answer. Still trying.")
    expect(away.box.asked.length).toBe(DeviceSetup.startTries + 1)
  })

  it('aBoxTooOldToLookSaysWhereElse', async () => {
    const { box, site } = scriptedBox([])
    box.startError = 404
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    expect(setup.phase).toBe('failed')
    expect(setup.message).toBe("Your box can't look for devices yet.")
    expect(setup.page).toBe('http://ftw.local:8080')
  })

  it('aLookThatFailsOrNeverEndsSaysSo', async () => {
    const setup = new DeviceSetup(scriptedBox([SCANNING, { state: 'failed' }]).site, noTick)
    await setup.start()
    expect(setup.phase).toBe('failed')
    expect(setup.message).toBe('Your box could not look at the network. Try again.')

    const endless = scriptedBox([SCANNING])
    const waiting = new DeviceSetup(endless.site, noTick)
    await waiting.start()
    expect(waiting.phase).toBe('failed')
    expect(waiting.message).toBe('Your box took too long to look. Try again.')
    expect(endless.box.asked.length).toBe(1 + DeviceSetup.lookTicks)
  })

  it('nothingFoundIsDoneAtOnce', async () => {
    const setup = new DeviceSetup(scriptedBox([{ state: 'done', devices: [] }]).site, noTick)
    await setup.start()
    expect(setup.phase).toBe('done')
    expect(setup.offers).toEqual([])
    expect(setup.nothingKnown).toBe(true)
  })

  /** The scan saw a Solis it does not know. The owner picks Huawei or Solis, with the port the dongle actually uses. */
  it('aDeviceTheScanDoesNotKnowCanBeAddedByHand', async () => {
    const seen = { state: 'done', devices: [{ ip: '192.168.1.50', port: 502, protocol: 'modbus' }] }
    const { box, site } = scriptedBox([seen], [tried(false), tried(true, 'battery', -800)])
    box.catalog = CATALOG
    const setup = new DeviceSetup(site, noTick, '10.0.0.2:8080')
    await setup.start()
    expect(setup.nothingKnown).toBe(true)
    expect(setup.unrecognised).toBe(1)
    expect(setup.page).toBe('http://10.0.0.2:8080')
    await setup.beginManual()
    expect(setup.phase).toBe('choosing')
    expect(setup.matching('').map((choice) => choice.catalogID)).toEqual(['huawei', 'solis', 'goodwe', 'meter'])
    expect(setup.matching('Huawei').map((choice) => choice.catalogID)).toEqual(['huawei'])
    // The look has answered: Back from the list returns to what it found.
    expect(setup.backLooksAgain).toBe(false)
    expect(setup.address).toBe('192.168.1.50')
    const huawei = setup.catalog.find((choice) => choice.catalogID === 'huawei')!
    setup.pick(huawei)
    expect(setup.portText).toBe('502')
    expect(setup.unitText).toBe('1')
    expect(setup.note(huawei).otherPort).toBe(6607)
    expect(setup.note(huawei).lines.some((line) => line.includes('FusionSolar'))).toBe(true)
    setup.editAddress('8.8.8.8')
    expect(setup.confirmManual()).toBe(false)
    expect(setup.message).toBe('Enter an address on the home network, such as 192.168.1.50.')
    setup.editAddress('192.168.1.50')
    setup.usePort(6607)
    expect(setup.confirmManual()).toBe(true)
    await setup.add()
    expect(setup.message).toContain('FusionSolar')
    expect(setup.message).toContain('6607')
    await setup.add()
    expect(names(setup.added)).toEqual(['Huawei SUN2000 Hybrid Inverter'])
    // Added, it is known: nothing is left that FTW does not know, and the
    // next device's form starts empty.
    expect(setup.unrecognised).toBe(0)
    expect(setup.address).toBe('')
    expect(box.adds[0]?.['driver']).toEqual({
      name: 'huawei',
      lua: 'drivers/huawei.lua',
      capabilities: { modbus: { host: '192.168.1.50', port: 6607, unit_id: 1 } },
      battery_telemetry_only: true,
    })
  })

  /**
   * By hand is there at once: an owner who knows the device does not wait
   * for the look. The look is left, the box gives its list, and Back from
   * the list looks again, to the look's own end.
   */
  it('byHandIsThereWhileTheBoxLooks', async () => {
    const { box, site } = scriptedBox([FOUND], [tried(true)])
    box.catalog = CATALOG
    const tap = once()
    const setup = new DeviceSetup(site, tap.run)
    // The owner taps it at the look's first tick.
    tap.act = () => setup.beginManual()
    await setup.start()
    expect(setup.phase).toBe('choosing')
    expect(setup.catalog.length).toBeGreaterThan(0)
    expect(setup.backLooksAgain).toBe(true)
    // The look was left: the box was never asked what it had found.
    expect(box.asked).toEqual(['POST /api/discovery', 'GET /api/drivers/catalog', 'GET /api/drivers'])

    await setup.start()
    expect(setup.phase).toBe('offering')
    expect(setup.lookEnded && !setup.backLooksAgain).toBe(true)
  })

  /**
   * A device FTW reads already is not tried again when it is named by hand:
   * many take one caller at a time, and the try would hang on the one FTW
   * holds. It is said to be there. One whose driver no longer runs, and
   * another port at the same address, are tried as any other.
   */
  it('aDeviceTheBoxAlreadyReadsIsNotTriedAgain', async () => {
    const nothing = { state: 'done', site_meter: true, devices: [] }
    const { box, site } = scriptedBox([nothing], [tried(true, 'battery', -800)])
    box.catalog = CATALOG
    box.drivers = { solis: {} }
    box.devices = {
      devices: [
        { driver_name: 'solis', endpoint: 'modbus://192.168.1.65:502' },
        { driver_name: 'gone', endpoint: 'modbus://192.168.1.70:502' },
      ],
    }
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    await setup.beginManual()
    const huawei = setup.catalog.find((choice) => choice.catalogID === 'huawei')!
    setup.pick(huawei)
    setup.editAddress('192.168.1.65')
    setup.usePort(502)
    expect(setup.confirmManual()).toBe(false)
    expect(setup.message).toBe('FTW already reads a device at this address.')
    expect(setup.phase).toBe('choosing')
    expect(box.asked).not.toContain('POST /api/drivers/test')

    // The device whose driver is gone is no longer read: it is tried.
    setup.editAddress('192.168.1.70')
    expect(setup.confirmManual()).toBe(true)
    setup.back()
    // Another port at the first address is another device.
    setup.pick(huawei)
    setup.editAddress('192.168.1.65')
    setup.usePort(6607)
    expect(setup.confirmManual()).toBe(true)
    expect(setup.message).toBeNull()
    expect(DeviceSetup.placeOfEndpoint('modbus://[FE80::1]:502')).toBe('fe80::1:502')
    expect(DeviceSetup.placeOfEndpoint('192.168.1.65')).toBeNull()
  })

  /** A device added on this page, by the look or by hand, is there as well. */
  it('aDeviceAddedHereIsNotNamedAgainByHand', async () => {
    const { box, site } = scriptedBox([FOUND], [tried(true)])
    box.catalog = CATALOG
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    await setup.add()
    await setup.skip()
    await setup.beginManual()
    setup.pick(setup.catalog.find((choice) => choice.catalogID === 'solis')!)
    for (const [address, why] of [
      ['192.168.1.21', 'added a moment ago'],
      ['192.168.1.22', 'set up before this look'],
    ] as const) {
      setup.editAddress(address)
      expect(setup.confirmManual(), why).toBe(false)
      expect(setup.message, why).toBe('FTW already reads a device at this address.')
    }
    // The one left out is not read: it can be named by hand.
    setup.editAddress('192.168.1.20')
    expect(setup.confirmManual()).toBe(true)
  })

  /**
   * The look ends with nothing new while the owner opens the list: the list
   * stays open, and Back from it shows what the look found.
   */
  it('theListOpenedAsTheLookEndsStaysOpen', async () => {
    const { box, site } = scriptedBox([NOTHING])
    box.catalog = CATALOG
    const setup = new DeviceSetup(site, noTick)
    // The owner taps it while the look's end asks whether a plan waits.
    box.meanwhile = { path: '/api/setup/plan', act: () => setup.beginManual() }
    await setup.start()
    expect(setup.phase).toBe('choosing')
    expect(setup.catalog.length).toBeGreaterThan(0)
    expect(setup.lookEnded && !setup.backLooksAgain).toBe(true)
    setup.back()
    expect(setup.phase === 'done' && setup.nothingKnown).toBe(true)
  })

  /** A look that failed still has the list by hand, and Back from it tries the look again. */
  it('aLookThatFailedStillHasTheListByHand', async () => {
    const { box, site } = scriptedBox([{ state: 'failed' }])
    box.catalog = CATALOG
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    expect(setup.phase).toBe('failed')
    await setup.beginManual()
    expect(setup.phase === 'choosing' && setup.message === null).toBe(true)
    expect(setup.catalog.length).toBeGreaterThan(0)
    expect(setup.backLooksAgain).toBe(true)
  })

  /**
   * A new box restarts once right after it is paired. An owner whose look
   * found nothing and who then opens the list waits for it, and gets it:
   * the box is asked again until it answers. One that stays away is said so.
   */
  it('aBoxOnItsWayBackIsAskedAgainForItsList', async () => {
    const { box, site } = scriptedBox([NOTHING])
    box.catalog = CATALOG
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    expect(setup.phase === 'done' && setup.nothingKnown).toBe(true)
    box.catalogFailures = 3
    await setup.beginManual()
    expect(setup.phase).toBe('choosing')
    expect(box.asked.filter((ask) => ask === 'GET /api/drivers/catalog').length).toBe(4)
    expect(setup.catalog.length).toBeGreaterThan(0)
    expect(setup.message).toBeNull()
    expect(setup.catalogLoading).toBe(false)

    const away = scriptedBox([NOTHING])
    away.box.catalog = CATALOG
    const waiting = new DeviceSetup(away.site, noTick)
    await waiting.start()
    away.box.catalogFailures = DeviceSetup.startTries + 1
    await waiting.beginManual()
    expect(waiting.catalog).toEqual([])
    // box-api's sentence for a box that did not answer.
    expect(waiting.message).toBe("Your box didn't answer. Still trying.")
    // Asked again, it is there.
    await waiting.beginManual()
    expect(waiting.catalog.length).toBeGreaterThan(0)
  })

  it('theBoxPageIsAHomeAddressWithItsPort', () => {
    expect(DeviceSetup.page(null)).toBe('http://ftw.local:8080')
    expect(DeviceSetup.page('')).toBe('http://ftw.local:8080')
    expect(DeviceSetup.page('ftw.local')).toBe('http://ftw.local:8080')
    expect(DeviceSetup.page('http://FTW.Local:8080/')).toBe('http://ftw.local:8080')
    expect(DeviceSetup.page('10.0.0.2:8080')).toBe('http://10.0.0.2:8080')
    expect(DeviceSetup.page('10.1.2.3')).toBe('http://10.1.2.3:8080')
    expect(DeviceSetup.page('8.8.8.8')).toBe('http://ftw.local:8080')
    expect(DeviceSetup.page('https://example.com')).toBe('http://ftw.local:8080')
    expect(DeviceSetup.page('evil.com:8080')).toBe('http://ftw.local:8080')
    expect(DeviceSetup.homeAddress('192.168.1.50')?.host).toBe('192.168.1.50')
    expect(DeviceSetup.homeAddress('192.168.1.50:6607')?.port).toBe(6607)
    expect(DeviceSetup.homeAddress('10.0.0.2')?.host).toBe('10.0.0.2')
    expect(DeviceSetup.homeAddress('172.16.0.1')?.host).toBe('172.16.0.1')
    expect(DeviceSetup.homeAddress('169.254.1.1')?.host).toBe('169.254.1.1')
    expect(DeviceSetup.homeAddress('8.8.8.8')).toBeNull()
    expect(DeviceSetup.homeAddress('ftw.local')).toBeNull()
    expect(DeviceSetup.homeAddress('10.00.0.1')).toBeNull()
  })

  /** The iPhone reads an address with its system's parser; this app reads it itself. */
  it('anAddressInIPv6IsReadAsTheIPhoneReadsIt', () => {
    expect(DeviceSetup.homeAddress('[fe80::1%eth0]:502')).toEqual({ host: 'fe80::1', port: 502 })
    expect(DeviceSetup.homeAddress('FD00::12')).toEqual({ host: 'fd00::12', port: null })
    expect(DeviceSetup.homeAddress('::1')).toEqual({ host: '::1', port: null })
    expect(DeviceSetup.homeAddress('fe80:0:0:0:0:0:0:1')?.host).toBe('fe80:0:0:0:0:0:0:1')
    for (const refused of ['2001:db8::1', '::ffff:8.8.8.8', 'fe80::1::2', 'fe80:::1', 'fe80::12345', 'fe80::g', '[fe80::1', '1:2:3']) {
      expect(DeviceSetup.homeAddress(refused), refused).toBeNull()
    }
    expect(DeviceSetup.page('[fe80::1]')).toBe('http://[fe80::1]:8080')
    expect(DeviceSetup.page('fd00::2')).toBe('http://[fd00::2]:8080')
    expect(DeviceSetup.page('user@10.0.0.2')).toBe('http://ftw.local:8080')
    expect(DeviceSetup.page('ftp://10.0.0.2')).toBe('http://ftw.local:8080')
    expect(DeviceSetup.page('10.0.0.2:70000')).toBe('http://ftw.local:8080')
  })

  /** The block the box saves, built as its own discovery builds one. */
  it('theDriverBlockIsBuiltAsTheBoxBuildsOne', () => {
    const catalog = DeviceSetup.readCatalog({
      entries: [
        ...CATALOG.entries,
        // The same driver twice, one without an id, and one that also speaks MQTT.
        entry('solis', 'Solis again', ['modbus'], ['pv']),
        {
          ...entry('', '', ['modbus', 'mqtt'], ['pv']),
          path: 'drivers/plain.lua',
          filename: 'plain.lua',
          connection_defaults: { port: '1502', unit_id: 3.5 },
        },
      ],
    })
    expect(catalog.map((choice) => choice.catalogID)).toEqual(['solis', 'huawei', 'goodwe', 'meter', 'plain'])
    const [solis, huawei, goodwe, , plain] = catalog
    // Huawei and Solis have their own words, so the box's hint is left out.
    expect([solis?.setupHint, huawei?.setupHint, goodwe?.setupHint]).toEqual([null, null, 'Ask your installer.'])
    expect([solis?.hybrid, huawei?.readsOnly, solis?.readsOnly]).toEqual([true, true, false])
    expect(plain).toMatchObject({ name: 'plain', maker: null, savedName: 'plain', defaultPort: 1502, unit: 1, mqtt: true })
    expect(DeviceSetup.driverBlock(goodwe!, '192.168.1.60', 502, 247)).toEqual({
      name: 'goodwe',
      lua: 'drivers/goodwe.lua',
      capabilities: { modbus: { host: '192.168.1.60', port: 502, unit_id: 247 } },
      config: { profile: 'community-v1' },
    })
    expect(DeviceSetup.driverBlock(plain!, '10.0.0.9', 1502, 1)).toEqual({
      name: 'plain',
      lua: 'drivers/plain.lua',
      capabilities: { modbus: { host: '10.0.0.9', port: 1502, unit_id: 1 }, mqtt: { host: '10.0.0.9', port: 1883 } },
    })
    // GoodWe's profile comes with the driver version that has it.
    const config = (version: string) => DeviceSetup.driverBlock({ ...goodwe!, version }, '10.0.0.9', 502, 1)['config']
    expect(['1.0.1', '1.1', 'x.y.z', ''].map(config)).toEqual([undefined, undefined, undefined, undefined])
    expect(['1.0.2', '1.0.10', '2.0.0-beta'].map(config)).toEqual(Array(3).fill({ profile: 'community-v1' }))
  })

  /** What the form refuses, each with its sentence, and a port typed after the address. */
  it('theFormSaysWhatIsWrongWithIt', async () => {
    const { box, site } = scriptedBox([NOTHING])
    box.catalog = CATALOG
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    expect(setup.confirmManual(), 'no driver picked').toBe(false)
    await setup.beginManual()
    setup.pick(setup.catalog.find((choice) => choice.catalogID === 'meter')!)
    setup.editAddress('192.168.1.50')
    setup.portText = '70000'
    expect(setup.confirmManual()).toBe(false)
    expect(setup.message).toBe('Port is a whole number from 1 to 65535. 502 is usual.')
    setup.portText = '502'
    setup.unitText = '248'
    expect(setup.confirmManual()).toBe(false)
    expect(setup.message).toBe('Unit ID is a whole number from 0 to 247. 1 is usual.')
    // A port typed after the address is the port, and the field shows it.
    setup.unitText = ''
    setup.editAddress(' 192.168.1.50:1502 ')
    expect(setup.confirmManual()).toBe(true)
    expect(setup.portText).toBe('1502')
    expect(setup.current).toMatchObject({ id: '192.168.1.50:1502', address: '192.168.1.50', byHand: true })
    // The only meter of a home without one measures it whole.
    expect(setup.measuresHome).toBe(true)
    // Back from the try returns to the form, and the device is not kept.
    setup.back()
    expect(setup.phase === 'choosing' && setup.chosen !== null).toBe(true)
    expect(setup.offers).toEqual([])
    setup.back()
    expect(setup.chosen).toBeNull()
    setup.back()
    expect(setup.phase).toBe('done')
  })

  /** A scanned address brings the port the scan saw, until the owner types another address. */
  it('aScannedAddressKeepsItsPort', async () => {
    const seen = {
      state: 'done',
      devices: [
        { ip: '192.168.1.50', port: 1502, protocol: 'modbus' },
        { ip: '192.168.1.51', port: 0, protocol: 'modbus' },
      ],
    }
    const { box, site } = scriptedBox([seen])
    box.catalog = CATALOG
    const setup = new DeviceSetup(site, noTick)
    await setup.start()
    expect(setup.unknown).toEqual([
      { id: '192.168.1.50:1502', ip: '192.168.1.50', port: 1502 },
      { id: '192.168.1.51:502', ip: '192.168.1.51', port: 502 },
    ])
    await setup.beginManual()
    const meter = setup.catalog.find((choice) => choice.catalogID === 'meter')!
    setup.pick(meter)
    expect([setup.address, setup.portText]).toEqual(['192.168.1.50', '1502'])
    setup.editAddress('192.168.1.99')
    setup.pick(meter)
    expect(setup.portText).toBe('502')
    setup.use(setup.unknown[1]!)
    expect([setup.address, setup.portText]).toEqual(['192.168.1.51', '502'])
    setup.editAddress('192.168.1.50')
    expect(setup.portText).toBe('1502')
  })

  /**
   * The page is closed while the box looks, or while the list is waited
   * for: the box is asked no more. Opened again, it looks again.
   */
  it('aClosedPageStopsAsking', async () => {
    const { box, site } = scriptedBox([SCANNING])
    const tap = once()
    const setup = new DeviceSetup(site, tap.run)
    tap.act = async () => setup.stop()
    await setup.start()
    expect(box.asked).toEqual(['POST /api/discovery'])

    const away = scriptedBox([NOTHING])
    away.box.catalog = CATALOG
    away.box.catalogFailures = 5
    const waiting = new DeviceSetup(away.site, tap.run)
    tap.act = async () => waiting.stop()
    await waiting.beginManual()
    expect(away.box.asked).toEqual(['GET /api/drivers/catalog'])
    expect(waiting.catalogLoading).toBe(false)

    const reopened = new DeviceSetup(scriptedBox([FOUND]).site, noTick)
    reopened.stop()
    await reopened.start()
    expect(reopened.phase).toBe('offering')
  })

  it('readsWhatATriedDeviceRead', () => {
    expect(DeviceSetup.reading(tried(true, 'ev', 11_000))).toBe('Charger 11 kW')
    expect(DeviceSetup.reading(tried(true, 'battery', -9_949))).toBe('Battery 9.9 kW')
    expect(DeviceSetup.reading({ readings: [{ type: 'pv' }, { type: 'heat', smoothed_w: 40 }] })).toBe('Power 0.0 kW')
    expect(DeviceSetup.reading({ ok: true })).toBeNull()
  })
})

describe('the words', () => {
  it("are the iPhone app's", () => {
    expect(DEVICE_WORDS.addYourDevices).toBe('Add your devices')
    expect(DEVICE_WORDS.showsOnceItReads).toBe('FTW shows your home once it reads your inverter, battery, meter or charger.')
    expect(DEVICE_WORDS.addDevice).toBe('Add a device')
    expect(DEVICE_WORDS.addByHand).toBe('Add a device by hand')
    expect(DEVICE_WORDS.turnOnPlan).toBe('Turn on the plan')
    expect(DEVICE_WORDS.title).toBe('Your devices')
    expect(DEVICE_WORDS.looking).toBe('Looking for devices on your network…')
    expect(DEVICE_WORDS.later).toBe('Set up later')
    expect([DEVICE_WORDS.add, DEVICE_WORDS.skip, DEVICE_WORDS.back]).toEqual(['Add', 'Skip', 'Back'])
    expect([DEVICE_WORDS.tryAgain, DEVICE_WORDS.lookAgain, DEVICE_WORDS.goHome]).toEqual(['Try again', 'Look again', 'Go to my home'])
    expect(DEVICE_WORDS.whichDevice).toBe('Which device is it?')
    expect(DEVICE_WORDS.count(1, 3)).toBe('1 of 3')
    expect(DEVICE_WORDS.moreAnswered(2)).toBe('2 more answered that FTW does not know yet.')
    expect(DEVICE_WORDS.usePort(6607)).toBe('Use port 6607')
    expect(DEVICE_WORDS.noneAddedBody).toBe('You left them out for now. Add them any time under Settings, Add a device.')
  })
})
