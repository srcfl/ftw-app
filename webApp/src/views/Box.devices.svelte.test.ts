/* Settings, for a home's owner: the one row that adds a device, and the
 * plan's row while a battery waits for its plan. As the iPhone's Settings.
 *
 * Both pages are tasks, not places: left for another tab they close, and
 * the home asks the box again what it still lacks. */

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import 'fake-indexeddb/auto'
import { cleanup, render } from '@testing-library/svelte'
import { CAP_API_PASSTHROUGH } from '$lib/protocol/contract'
import type { ApiReq } from '$lib/protocol/messages'
import { DEVICE_WORDS } from '$lib/state/device-setup.svelte'
import { PLAN_WORDS, PlanSetup } from '$lib/state/plan-setup.svelte'
import { SiteStore } from '$lib/state/site.svelte'
import Box from './Box.svelte'

/** What the home still lacks, as a test says. */
const start = vi.hoisted(() => ({
  offersDevices: true,
  turnsOnPlan: false,
  plan: null as unknown,
  load: null as unknown as () => Promise<void>,
}))
vi.mock('$lib/state/home-start.svelte', () => ({ homeStart: () => start }))

function stubStorage(): Storage {
  const map = new Map<string, string>()
  return {
    get length() {
      return map.size
    },
    clear: () => map.clear(),
    getItem: (k: string) => map.get(k) ?? null,
    key: (i: number) => [...map.keys()][i] ?? null,
    removeItem: (k: string) => void map.delete(k),
    setItem: (k: string, v: string) => void map.set(k, v),
  }
}

/** A plan the box has waiting, or none. */
async function planOf(waits: boolean): Promise<PlanSetup> {
  const answer = (value: unknown) => ({ status: 200, headers: {}, body: new TextEncoder().encode(JSON.stringify(value)) })
  const site = {
    siteId: 'home',
    canConfigure: true,
    session: { caps: new Set([CAP_API_PASSTHROUGH]), phase: 'streaming' },
    api: async (req: ApiReq) => {
      if (req.path === '/api/prices/zones') return answer({ zones: [{ code: 'SE4', country: 'Sweden', name: 'Sweden — Malmö' }] })
      if (req.path !== '/api/setup/plan') return answer({})
      return answer({
        state: waits ? 'off' : 'on',
        site_meter: true,
        price_zone: '',
        fuse_a: 0,
        phases: 3,
        devices: waits ? [{ driver: 'sungrow', name: 'Sungrow SH', capacity_wh: 0 }] : [],
      })
    },
  } as unknown as SiteStore
  const plan = new PlanSetup(site, async () => {}, 'Sweden')
  await plan.load()
  return plan
}

const at = (id: string) => document.querySelector<HTMLElement>(`[data-testid="${id}"]`)
const settle = () => new Promise((r) => setTimeout(r, 20))

async function go(hash: string): Promise<void> {
  location.hash = hash
  await settle()
}

function mounted() {
  history.replaceState(null, '', '/#/settings')
  render(Box, { props: { site: new SiteStore('test'), leave: async () => {} } })
}

describe('Settings, for a home\'s owner', () => {
  beforeEach(async () => {
    vi.stubGlobal('localStorage', stubStorage())
    start.offersDevices = true
    start.turnsOnPlan = false
    start.plan = await planOf(false)
    start.load = vi.fn(async () => {})
  })

  afterEach(() => {
    // Unmounted, not only removed: a Settings left standing would go on
    // hearing the address change.
    cleanup()
    document.body.replaceChildren()
    history.replaceState(null, '', '/')
    vi.unstubAllGlobals()
  })

  it('has one row that adds a device, and no plan row while no plan waits', async () => {
    mounted()
    await settle()
    const row = at('settings-devices') as HTMLAnchorElement
    expect(row.textContent).toContain(DEVICE_WORDS.addDevice)
    expect(row.getAttribute('href')).toBe('#/settings/devices')
    expect(at('settings-plan')).toBeNull()
    expect(document.body.textContent).not.toContain('Look for devices')
  })

  it('has the plan\'s row while a battery waits for its plan', async () => {
    start.turnsOnPlan = true
    start.plan = await planOf(true)
    mounted()
    await settle()
    const row = at('settings-plan') as HTMLAnchorElement
    expect(row.textContent).toContain(DEVICE_WORDS.turnOnPlan)
    expect(row.getAttribute('href')).toBe('#/settings/plan')

    await go('#/settings/plan')
    expect(at('plan-setup')).not.toBeNull()
    expect(document.body.textContent).toContain(PLAN_WORDS.body)
    // Later is the way back to the list.
    at('plan-later')!.click()
    await settle()
    expect(at('plan-setup')).toBeNull()
    expect(at('settings-devices')).not.toBeNull()
  })

  it('shows neither row to a phone that may only look, or in the simulated home', async () => {
    start.offersDevices = false
    start.turnsOnPlan = true
    mounted()
    await settle()
    expect(at('settings-devices')).toBeNull()
    expect(at('settings-plan')).toBeNull()
  })

  it('opens the devices\' page, closes it when it is left for another tab, and asks the box again', async () => {
    mounted()
    await go('#/settings/devices')
    expect(at('devices')).not.toBeNull()
    expect(start.load).not.toHaveBeenCalled()

    // To Now, as "Go to my home" and the tab bar both go.
    await go('')
    expect(start.load).toHaveBeenCalledOnce()

    // Back in Settings: its list, not a look left standing.
    await go('#/settings')
    expect(at('devices')).toBeNull()
    expect(at('settings-devices')).not.toBeNull()
  })

  it('keeps every other page open behind a look at Now, as before', async () => {
    mounted()
    await go('#/settings/about')
    await go('')
    await go('#/settings/about')
    expect(document.body.textContent).toContain('About FTW')
    expect(at('settings-devices')).toBeNull()
    expect(start.load).not.toHaveBeenCalled()
  })

  it('goes back to the list when the plan\'s page is opened and no plan waits', async () => {
    mounted()
    await go('#/settings/plan')
    await settle()
    expect(at('plan-setup')).toBeNull()
    expect(at('settings-devices')).not.toBeNull()
  })
})
