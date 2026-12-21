/* Turning on the plan: three answers and one button, after the devices, in
 * a home with a battery FTW can control. The iPhone's PlanSetupTests,
 * against a box that answers by hand. */

import { beforeEach, describe, expect, it, vi } from 'vitest'
import { stepUp, stepUpHelp } from '$lib/identity/stepup'
import { CAP_API_PASSTHROUGH } from '$lib/protocol/contract'
import type { ApiReq } from '$lib/protocol/messages'
import { ApiError } from '$lib/protocol/session'
import { DeviceSetup } from './device-setup.svelte'
import { PLAN_WORDS, PlanSetup, fuseOf } from './plan-setup.svelte'
import type { SiteStore } from './site.svelte'

// The passkey step, answered by the test. Its sentences stay the real ones.
vi.mock('$lib/identity/stepup', async (importOriginal) => {
  const real = await importOriginal<typeof import('$lib/identity/stepup')>()
  return { ...real, stepUp: vi.fn(async () => 'done'), stepUpHelp: vi.fn(real.stepUpHelp) }
})

const noTick = async () => {}

const OFF =
  '{"state":"off","site_meter":true,"price_zone":"","fuse_a":0,"phases":3,"devices":[{"driver":"sungrow","name":"Sungrow SH","capacity_wh":0}]}'
const ZONES =
  '{"zones":[{"code":"FI","country":"Finland","name":"Finland"},{"code":"NO1","country":"Norway","name":"Norway — Oslo"},' +
  '{"code":"SE3","country":"Sweden","name":"Sweden — Stockholm"},{"code":"SE4","country":"Sweden","name":"Sweden — Malmö"}]}'

/**
 * A box with one battery, whose plan goes through `states` once it was
 * asked to turn it on. Null: the box is restarting and does not answer.
 */
function planBox(plan = OFF, states: (string | null)[] = ['working', null, 'on']) {
  const box = {
    looks: '{"state":"done","site_meter":false,"devices":[]}',
    /** The box wants the passkey step before it takes the answers. */
    passkey: false,
    sent: undefined as Record<string, unknown> | undefined,
  }
  const answer = (json: string) => ({ status: 200, headers: {}, body: new TextEncoder().encode(json) })
  const site = {
    siteId: 'home',
    canConfigure: true,
    session: { caps: new Set([CAP_API_PASSTHROUGH]), phase: 'streaming' },
    api: async (req: ApiReq) => {
      switch (req.path) {
        case '/api/prices/zones':
          return answer(ZONES)
        case '/api/discovery':
          return answer(box.looks)
        case '/api/drivers/test':
          return answer('{"ok":true}')
        case '/api/setup/plan': {
          if (req.method === 'POST') {
            if (box.passkey && !req.stepUp) throw new ApiError({ code: 'E_NEEDS_STEP_UP', retryable: false, args: {} })
            box.sent = JSON.parse(new TextDecoder().decode(req.body!))
            return answer('')
          }
          if (box.sent === undefined) return answer(plan)
          const state = states.length > 1 ? states.shift() : states[0]
          if (state == null) throw new Error('no answer')
          return answer(JSON.stringify({ state }))
        }
        default:
          return answer('')
      }
    },
  } as unknown as SiteStore
  return { box, site }
}

async function loaded(site: SiteStore, country = 'Finland'): Promise<PlanSetup> {
  const plan = new PlanSetup(site, noTick, country)
  await plan.load()
  return plan
}

describe('turning on the plan', () => {
  beforeEach(() => {
    vi.mocked(stepUp).mockReset().mockResolvedValue('done')
  })

  it('threeAnswersTurnOnThePlan', async () => {
    const { box, site } = planBox()
    const plan = await loaded(site, 'Sweden')
    expect(plan.offered).toBe(true)
    expect(plan.areas.map((group) => group.map((area) => area.label))).toEqual([
      ['SE3 · Stockholm', 'SE4 · Malmö'],
      ['Finland', 'NO1 · Oslo', 'Not in the list'],
    ])
    expect(fuseOf(20, 3).label).toBe('20 A, 3 phases')
    // Of several areas the owner chooses, and nothing is guessed.
    expect(plan.area === null && plan.fuse === null && !plan.ready).toBe(true)
    plan.area = plan.areas[0]![0]!
    plan.fuse = fuseOf(20, 3)
    expect(plan.ready).toBe(false)
    plan.batteries[0]!.size = '9,6'
    expect(plan.ready).toBe(true)

    // The box restarts on the way and does not answer for a while.
    await plan.turnOn()
    expect(plan.isOn && plan.message === null).toBe(true)
    expect(box.sent).toEqual({
      price_zone: 'SE3',
      fuse_a: 20,
      phases: 3,
      batteries: { sungrow: 9_600 },
      confirmed: true,
    })
  })

  it('aBatterysSizeIsANumberAHomeCanHave', async () => {
    const plan = await loaded(planBox().site)
    // A country that is one area is chosen.
    expect(plan.area?.code).toBe('FI')
    plan.fuse = fuseOf(25, 3)
    for (const [typed, good] of [
      ['', false],
      ['0', false],
      ['9600', false],
      ['x', false],
      ['0.5', true],
      [' 10 ', true],
      ['9.6', true],
    ] as const) {
      plan.batteries[0]!.size = typed
      expect(plan.ready, typed).toBe(good)
    }
  })

  it('aMeterThatDoesNotAnswerIsSaidAndCanBeTriedAgain', async () => {
    const plan = await loaded(planBox(OFF, ['working', 'failed', 'on']).site)
    plan.fuse = fuseOf(25, 3)
    plan.batteries[0]!.size = '10'
    await plan.turnOn()
    expect(!plan.isOn && !plan.turningOn).toBe(true)
    expect(plan.message).toBe('The box could not read your meter, so it only measures for now. Try again.')
    await plan.turnOn()
    expect(plan.isOn && plan.message === null).toBe(true)
  })

  /** A refused passkey step that comes without a sentence is no fault; the button asks again. */
  it('aDismissedFaceIDSaysNothing', async () => {
    const { box, site } = planBox()
    box.passkey = true
    vi.mocked(stepUp).mockResolvedValueOnce('declined')
    vi.mocked(stepUpHelp).mockReturnValueOnce('')
    const plan = await loaded(site)
    plan.fuse = fuseOf(25, 3)
    plan.batteries[0]!.size = '10'
    await plan.turnOn()
    expect(plan.message === null && !plan.turningOn && plan.ready).toBe(true)
  })

  /**
   * In a browser a dismissed passkey prompt has a sentence, the one every
   * page shows for it. Nothing was sent, and the button asks again.
   */
  it('aDismissedPasskeySaysWhatItNeedsAndTheButtonAsksAgain', async () => {
    const { box, site } = planBox()
    box.passkey = true
    vi.mocked(stepUp).mockResolvedValueOnce('declined')
    const plan = await loaded(site)
    plan.fuse = fuseOf(25, 3)
    plan.batteries[0]!.size = '10'
    await plan.turnOn()
    expect(plan.message).toBe('That needs your face or fingerprint. Try again when you are ready.')
    expect(!plan.isOn && !plan.turningOn && plan.ready).toBe(true)
    expect(box.sent).toBeUndefined()

    await plan.turnOn()
    expect(plan.isOn && plan.message === null).toBe(true)
    expect(box.sent?.['batteries']).toEqual({ sungrow: 10_000 })
  })

  it('nothingToControlIsNothingToAsk', async () => {
    for (const answer of [
      '{"state":"off","site_meter":true,"devices":[]}',
      OFF.replace('"site_meter":true', '"site_meter":false'),
      OFF.replace('"off"', '"on"'),
      '{}',
    ]) {
      expect((await loaded(planBox(answer).site)).offered, answer).toBe(false)
    }
  })

  /** What an earlier try saved is there again. */
  it('theAnswersOfAnEarlierTryAreKept', async () => {
    const plan = await loaded(
      planBox(
        '{"state":"failed","site_meter":true,"price_zone":"SE4","fuse_a":16,"phases":1,"devices":[{"driver":"a","name":"A","capacity_wh":9600},{"driver":"b","name":"B","capacity_wh":10000}]}'
      ).site,
      'Sweden'
    )
    expect(plan.area?.code === 'SE4').toBe(true)
    expect(plan.fuse).toEqual(fuseOf(16, 1))
    expect(plan.batteries.map((battery) => battery.size)).toEqual(['9.6', '10'])
    expect(plan.ready).toBe(true)
  })

  /**
   * The plan follows the last device, added or left out, and a look that
   * found nothing new.
   */
  it('thePlanIsAskedOnceTheDevicesAreDone', async () => {
    const { box, site } = planBox()
    box.looks =
      '{"state":"done","site_meter":false,"devices":[{"ip":"192.168.1.20","port":502,"protocol":"modbus","suggestion":{"name":"Inverter","capabilities":["meter","battery"],"driver":{"name":"i"}}}]}'
    for (const add of [true, false]) {
      const setup = new DeviceSetup(site, noTick)
      await setup.start()
      expect(setup.phase === 'offering' && !setup.plan.offered).toBe(true)
      await (add ? setup.add() : setup.skip())
      expect(setup.phase === 'done' && setup.plan.offered).toBe(true)
    }
    box.looks = '{"state":"done","site_meter":true,"devices":[]}'
    const again = new DeviceSetup(site, noTick)
    await again.start()
    expect(again.phase === 'done' && again.plan.offered).toBe(true)
  })

  /** The fuses homes have, three phases first, as the page lists them. */
  it('theFusesAreTheOnesHomesHave', () => {
    expect(PlanSetup.fuses.map((group) => group.map((fuse) => fuse.label))).toEqual([
      ['16 A, 3 phases', '20 A, 3 phases', '25 A, 3 phases', '35 A, 3 phases', '50 A, 3 phases', '63 A, 3 phases'],
      ['16 A, 1 phase', '20 A, 1 phase', '25 A, 1 phase', '35 A, 1 phase', '50 A, 1 phase', '63 A, 1 phase'],
    ])
  })

  /** Nothing is sent before every answer is given, and a box that stays away after it took them is said so. */
  it('aBoxThatTakesTooLongIsSaidSo', async () => {
    const { box, site } = planBox(OFF, [null])
    const plan = await loaded(site)
    plan.fuse = fuseOf(25, 3)
    await plan.turnOn()
    expect(box.sent, 'a battery without a size is not ready').toBeUndefined()
    plan.batteries[0]!.size = '10'
    await plan.turnOn()
    expect(plan.message).toBe('Your box took too long. Try again.')
    expect(!plan.isOn && !plan.turningOn).toBe(true)
  })
})

describe('the words', () => {
  it("are the iPhone app's", () => {
    expect(PLAN_WORDS.title).toBe('Turn on the plan')
    expect(PLAN_WORDS.body).toBe('FTW charges your battery when power is cheap and uses it when power costs more.')
    expect([PLAN_WORDS.area, PLAN_WORDS.fuse, PLAN_WORDS.battery, PLAN_WORDS.choose]).toEqual([
      'Price area',
      'Main fuse',
      'Battery',
      'Choose',
    ])
    expect(PLAN_WORDS.contract).toBe(
      'Your network contract says which fuse you have. FTW never sells from the battery unless you allow it.'
    )
    expect(PLAN_WORDS.saving).toBe('The box saves this and restarts. It takes about half a minute.')
    expect([PLAN_WORDS.turnOn, PLAN_WORDS.turningOn, PLAN_WORDS.later]).toEqual(['Turn on the plan', 'Turning on…', 'Later'])
  })
})
