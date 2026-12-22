/* Whether a launch carries a pairing link.
 *
 * A pairing link is /p#v3.… (ENROLLMENT_PATH in ./enrollment). A browser
 * that already has the app gets the shell at /p from its service worker,
 * with the address as it was. A browser that does not, as on the first
 * visit, is sent on to / by the site and keeps the fragment, so the same
 * link arrives as /#v3.… (srcfl/ftw-app#362). Both are the link: the first
 * visit is exactly when somebody opens one.
 *
 * At / only a fragment shaped like a pairing link is taken. A tab's address
 * is "#/…" and never begins "#v<digit>.", so nothing else is mistaken for
 * one; whether the link is good is still the pairing screen's to say.
 *
 * No imports: the shell reads this on the way to the first frame.
 */

/** The path a pairing link names. The same as ENROLLMENT_PATH. */
export const PAIRING_PATH = '/p'

const LINK_SHAPED = /^#v\d+\./

/**
 * The fragment to hand the pairing screen, or null when this launch is not
 * a pairing link. At /p it is whatever the address carries, as before.
 */
export function launchFragment(pathname: string, hash: string): string | null {
  if (pathname === PAIRING_PATH) return hash
  return pathname === '/' && LINK_SHAPED.test(hash) ? hash : null
}
