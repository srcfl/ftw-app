/* "Turn on the plan", as the iPhone's PlanSetupView: three answers and one
 * button, in a home with a battery FTW can control. The button waits for
 * every answer; the answers go to the box as the owner gave them. */

import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render } from '@testing-library/svelte'
import { CAP_API_PASSTHROUGH } from '$lib/protocol/contract'
import type { ApiReq } from '$lib/protocol/messages'
import { PLAN_WORDS as W, PlanSetup } from '$lib/state/plan-setup.svelte'
import type { SiteStore } from '$lib/state/site.svelte'
import PlanSetupForm from './PlanSetup.svelte'

vi.mock('$lib/identity/stepup', async (importOriginal) => {
  const real = await importOriginal<typeof import('$lib/identity/stepup')>()
  return { ...real, stepUp: vi.fn(async () => 'done') }
})

const OFF = {
  state: 'off',
  site_meter: true,
  price_zone: '',
  fuse_a: 0,
  phases: 3,
  devices: [{ driver: 'sungrow', name: 'Sungrow SH', capacity_wh: 0 }],
}
const ZONES = {
  zones: [
    { code: 'FI', country: 'Finland', name: 'Finland' },
    { code: 'SE3', country: 'Sweden', name: 'Sweden — Stockholm' },
    { code: 'SE4', country: 'Sweden', name: 'Sweden — Malmö' },
  ],
}

/** A box with one battery, whose plan is on as soon as it is asked for. */
function home() {
  const box = { sent: undefined as Record<string, unknown> | undefined }
  const answer = (value: unknown) => ({ status: 200, headers: {}, body: new TextEncoder().encode(JSON.stringify(value)) })
  const site = {
    siteId: 'home',
    canConfigure: true,
    session: { caps: new Set([CAP_API_PASSTHROUGH]), phase: 'streaming' },
    api: async (req: ApiReq) => {
      if (req.path === '/api/prices/zones') return answer(ZONES)
      if (req.path !== '/api/setup/plan') return answer({})
      if (req.method === 'POST') {
        box.sent = JSON.parse(new TextDecoder().decode(req.body!))
        return answer({})
      }
      return answer(box.sent === undefined ? OFF : { state: 'on' })
    },
  } as unknown as SiteStore
  return { box, site }
}

const at = (id: string) => document.querySelector<HTMLElement>(`[data-testid="${id}"]`)
const settle = () => new Promise((r) => setTimeout(r, 0))

async function pick(id: string, title: RegExp): Promise<void> {
  const select = at(id) as HTMLSelectElement
  const option = [...select.options].find((o) => title.test(o.textContent ?? ''))
  expect(option, `${id}: ${title}`).toBeTruthy()
  select.value = option!.value
  select.dispatchEvent(new Event('change', { bubbles: true }))
  await settle()
}

describe('turning on the plan', () => {
  afterEach(() => {
    cleanup()
    document.body.replaceChildren()
  })

  it('waits for every answer, then sends them and is done when the plan is on', async () => {
    const { box, site } = home()
    const plan = new PlanSetup(site, async () => {}, 'Sweden')
    await plan.load()
    const done = vi.fn()
    render(PlanSetupForm, { props: { plan, done } })

    const turnOn = () => at('plan-turnOn') as HTMLButtonElement
    expect(document.body.textContent).toContain(W.body)
    expect(document.body.textContent).toContain(W.contract)
    // One battery has nothing to tell apart: its row is "Battery".
    expect(document.body.textContent).toContain(W.battery)
    expect(document.body.textContent).not.toContain('Sungrow SH')
    expect(turnOn().disabled).toBe(true)
    // No answer is chosen beforehand.
    expect((at('plan-area') as HTMLSelectElement).value).toBe('')
    expect((at('plan-fuse') as HTMLSelectElement).value).toBe('')

    await pick('plan-area', /SE4/)
    await pick('plan-fuse', /^20 A, 3 phases$/)
    expect(turnOn().disabled).toBe(true)

    const size = at('plan-size') as HTMLInputElement
    size.value = '9,6'
    size.dispatchEvent(new Event('input', { bubbles: true }))
    await settle()
    expect(turnOn().disabled).toBe(false)

    turnOn().click()
    await vi.waitFor(() => expect(done).toHaveBeenCalledOnce())
    expect(JSON.stringify(box.sent)).toContain('SE4')
    expect(JSON.stringify(box.sent)).toContain('9600')
  })

  it('lets the owner leave it for later', async () => {
    const { box, site } = home()
    const plan = new PlanSetup(site, async () => {}, 'Sweden')
    await plan.load()
    const done = vi.fn()
    render(PlanSetupForm, { props: { plan, done } })

    at('plan-later')!.click()
    expect(done).toHaveBeenCalledOnce()
    expect(box.sent).toBeUndefined()
  })
})
