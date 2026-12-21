/* A paired home with no device yet, as a new box's is: Now asks for the
 * first in the flow's place, with one way to give it. The shell says when
 * (an owner, and a box that reads and has known nothing); Now only draws. */

import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render } from '@testing-library/svelte'
import { LoopbackCarrier } from '$lib/carrier/loopback'
import { SimBox } from '$lib/sim/box'
import { DEVICE_WORDS as W } from '$lib/state/device-setup.svelte'
import { SiteStore } from '$lib/state/site.svelte'
import AddDevices from './AddDevices.svelte'
import Now from './Now.svelte'

const at = (id: string) => document.querySelector<HTMLElement>(`[data-testid="${id}"]`)

describe('a home with no device yet', () => {
  afterEach(() => {
    cleanup()
    document.body.replaceChildren()
  })

  it('says what FTW needs, and its one button adds a device', () => {
    const add = vi.fn()
    render(AddDevices, { props: { add } })
    expect(document.body.textContent).toContain(W.addYourDevices)
    expect(document.body.textContent).toContain(W.showsOnceItReads)
    expect([...document.querySelectorAll('button')].map((b) => b.textContent?.trim())).toEqual([W.addDevice])
    at('start-add')!.click()
    expect(add).toHaveBeenCalledOnce()
  })

  it('stands in the flow\'s place on Now while the shell asks for it, and not otherwise', async () => {
    const site = new SiteStore('test')
    site.connect(new LoopbackCarrier(new SimBox({ now: () => Date.now() }), { latencyMs: 0 }))
    await vi.waitFor(() => expect(site.session.phase).toBe('streaming'))

    const add = vi.fn()
    const asked = render(Now, { props: { site, addDevices: add } })
    await vi.waitFor(() => expect(at('start-devices')).not.toBeNull())
    expect(document.querySelector('.now')).toBeNull()
    at('start-add')!.click()
    expect(add).toHaveBeenCalledOnce()
    asked.unmount()
    document.body.replaceChildren()

    render(Now, { props: { site } })
    await new Promise((r) => setTimeout(r, 20))
    expect(at('start-devices')).toBeNull()
  })
})
