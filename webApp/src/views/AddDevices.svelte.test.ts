/* A paired home with no device yet, as a new box's is: Now says where the
 * first is added, in the flow's place: on the box's own page, or by an
 * assistant. The app adds none. The shell says when (an owner, and a box
 * that reads and has known nothing); Now only draws. */

import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render } from '@testing-library/svelte'
import { LoopbackCarrier } from '$lib/carrier/loopback'
import { SimBox } from '$lib/sim/box'
import { BOX_SETUP_PAGE, START_WORDS as W } from '$lib/state/home-start.svelte'
import { SiteStore } from '$lib/state/site.svelte'
import AddDevices from './AddDevices.svelte'
import { ASSISTANT_URL } from './HelpGroup.svelte'
import Now from './Now.svelte'

const at = (id: string) => document.querySelector<HTMLElement>(`[data-testid="${id}"]`)

describe('a home with no device yet', () => {
  afterEach(() => {
    cleanup()
    document.body.replaceChildren()
  })

  it('says what FTW needs and where it is given, and adds nothing itself', () => {
    render(AddDevices)
    expect(document.body.textContent).toContain(W.addYourDevices)
    expect(document.body.textContent).toContain(W.showsOnceItReads)
    expect(document.body.textContent).toContain(W.whereAdded)
    // Two ways out of the app, and no button of its own.
    expect(document.querySelectorAll('button')).toHaveLength(0)
    const ways = [...document.querySelectorAll('a')]
    expect(ways.map((a) => a.textContent?.trim())).toEqual([W.openBoxPage, W.assistant])
    expect(ways.map((a) => a.getAttribute('href'))).toEqual([BOX_SETUP_PAGE, ASSISTANT_URL])
    // Beside the app, so the home is still there to see the first device.
    expect(ways.every((a) => a.getAttribute('target') === '_blank' && a.getAttribute('rel') === 'noopener noreferrer')).toBe(true)
    // The box's guide, from its first step.
    expect(at('start-page')?.getAttribute('href')).toBe('http://ftw.local:8080/setup')
  })

  it('stands in the flow\'s place on Now while the shell asks for it, and not otherwise', async () => {
    const site = new SiteStore('test')
    site.connect(new LoopbackCarrier(new SimBox({ now: () => Date.now() }), { latencyMs: 0 }))
    await vi.waitFor(() => expect(site.session.phase).toBe('streaming'))

    const asked = render(Now, { props: { site, addsDevices: true } })
    await vi.waitFor(() => expect(at('start-devices')).not.toBeNull())
    expect(document.querySelector('.now')).toBeNull()
    expect(at('start-page')).not.toBeNull()
    expect(at('start-assistant')).not.toBeNull()
    asked.unmount()
    document.body.replaceChildren()

    render(Now, { props: { site } })
    await new Promise((r) => setTimeout(r, 20))
    expect(at('start-devices')).toBeNull()
  })
})
