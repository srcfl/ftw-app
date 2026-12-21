import { describe, expect, it } from 'vitest'
import { buildEnrollmentUrl, ENROLLMENT_PATH } from './enrollment'
import { launchFragment, PAIRING_PATH } from './launch'

// A pairing link opened in a browser that has never had the app is sent on
// from /p to / by the site, with its fragment (srcfl/ftw-app#362). The link
// has to be offered there too: a first visit is when somebody opens one.

const link = new URL(
  buildEnrollmentUrl({
    home: 'fjzyr67buzpyncqmjliwgezvde',
    boxStaticPublic: new Uint8Array(32).fill(8),
    pairingCode: new Uint8Array(16).fill(4),
    rendezvousSecret: new Uint8Array(32).fill(5),
    lanHint: '',
  })
)

describe('launchFragment', () => {
  it('names the same path as the links the box makes', () => {
    expect(PAIRING_PATH).toBe(ENROLLMENT_PATH)
    expect(link.pathname).toBe(PAIRING_PATH)
  })

  it('takes whatever the address carries at /p, as before', () => {
    expect(launchFragment('/p', link.hash)).toBe(link.hash)
    expect(launchFragment('/p', '#not-a-link')).toBe('#not-a-link')
    expect(launchFragment('/p', '')).toBe('')
  })

  it('takes a pairing link that the site sent on to /', () => {
    expect(link.hash.startsWith('#v3.')).toBe(true)
    expect(launchFragment('/', link.hash)).toBe(link.hash)
    // An older link, and one from a box newer than this app: the pairing
    // screen says what is wrong with it, so it must get there.
    expect(launchFragment('/', '#v2.a.b.c.d')).toBe('#v2.a.b.c.d')
    expect(launchFragment('/', '#v4.a.b.c.d.e.f')).toBe('#v4.a.b.c.d.e.f')
  })

  it('takes no tab, page or empty address at / for a link', () => {
    for (const hash of ['', '#', '#/', '#/plan', '#/settings', '#/settings/devices', '#/node/solar', '#/price?today', '#/now?charger=carport', '#v', '#v3', '#version.1', '#/v3.x']) {
      expect(launchFragment('/', hash), hash).toBeNull()
    }
  })

  it('takes nothing anywhere else', () => {
    expect(launchFragment('/a', link.hash)).toBeNull()
    expect(launchFragment('/p/', link.hash)).toBeNull()
    expect(launchFragment('/index.html', link.hash)).toBeNull()
  })
})
