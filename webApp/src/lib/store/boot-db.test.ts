// @vitest-environment jsdom
import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { IDBFactory } from 'fake-indexeddb'
import 'fake-indexeddb/auto'
import { db, resetDbForTests } from './db'

/* The launch probe must never build the database, and must never hold it.
 *
 * index.html opens 'ftw' without asking for a version before the bundle
 * parses, to paint the last readings in the first frame. If that open CREATES
 * the database — which it does when none exists — it creates it empty, and an
 * app opening the same version afterwards gets no upgrade callback and
 * therefore creates no object stores. Every read and write is then broken for
 * the life of the install, and the user meets a pairing screen for a house
 * they already paired.
 *
 * If the probe keeps its connection open, any later upgrade of the database
 * waits for the browser to collect that connection, and every read in the
 * app waits with it.
 *
 * These tests run the real script from index.html and the real db(), in the
 * order a launch does. fake-indexeddb never collects a connection, so one the
 * probe leaves open blocks the upgrade for good.
 */

const SITE = 'site-1'
const inline = (() => {
  const html = readFileSync(resolve(__dirname, '../../../index.html'), 'utf8')
  const found = html.match(/<script>([\s\S]*?)<\/script>/)
  if (!found?.[1]) throw new Error('inline script not found in index.html')
  return found[1]
})()

function bootProbe(): Promise<unknown> {
  const w = window as unknown as { __ftwBoot?: Promise<unknown> | undefined }
  w.__ftwBoot = undefined
  new Function(inline).call(window)
  if (!w.__ftwBoot) throw new Error('the probe did not start')
  return w.__ftwBoot
}

function createEmptyV1(): Promise<void> {
  return new Promise((done) => {
    const req = indexedDB.open('ftw', 1)
    req.onsuccess = () => {
      req.result.close()
      done()
    }
  })
}

/** Opens of one database run in order, so this sees what the probe left. */
function databaseExists(): Promise<boolean> {
  return new Promise((done) => {
    const req = indexedDB.open('ftw')
    req.onerror = () => done(false)
    req.onupgradeneeded = () => req.transaction!.abort()
    req.onsuccess = () => {
      req.result.close()
      done(true)
    }
  })
}

/** Opens 'ftw' at a version above the app's, as the next schema change will. */
function upgradeTo(version: number): Promise<void> {
  return new Promise((done, fail) => {
    const req = indexedDB.open('ftw', version)
    req.onerror = () => fail(req.error)
    req.onsuccess = () => {
      req.result.close()
      done()
    }
  })
}

function within<T>(ms: number, p: Promise<T>): Promise<T | 'blocked'> {
  return Promise.race([p, new Promise<'blocked'>((r) => setTimeout(() => r('blocked'), ms))])
}

beforeEach(() => {
  vi.stubGlobal('indexedDB', new IDBFactory())
  const stored: Record<string, string> = { 'ftw.site': SITE }
  vi.stubGlobal('localStorage', { getItem: (k: string) => stored[k] ?? null, setItem() {}, removeItem() {} })
  vi.spyOn(console, 'warn').mockImplementation(() => {})
  resetDbForTests()
})

// Each test gets its own factory, so a connection left open dies with it.
afterEach(() => {
  resetDbForTests()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

describe('the launch probe and the app database', () => {
  it('leaves no database behind when there is none, so the app builds the schema', async () => {
    expect(await bootProbe()).toBeNull()
    expect(await databaseExists(), 'the probe created the database').toBe(false)

    const app = await within(1000, db())
    if (app === 'blocked') throw new Error('the app could not open its database')
    expect([...app.objectStoreNames]).toContain('snapshot')
  })

  it('reads the snapshot from the current schema on a warm launch', async () => {
    const app = await db()
    await app.put('snapshot', {
      siteId: SITE,
      savedAtMs: 1,
      uptimeMs: 2,
      fields: {},
      sources: {},
      dispatchBlockedBy: [],
      dict: {},
      controlRev: 0,
    })
    app.close()
    resetDbForTests()

    expect(await bootProbe()).toMatchObject({ siteId: SITE })
  })

  it('lets the app repair an empty version 1 database after the probe', async () => {
    await createEmptyV1()

    expect(await bootProbe()).toBeNull()

    const app = await within(1000, db())
    expect(app, 'the probe kept the database open').not.toBe('blocked')
  })

  it('lets a later schema upgrade run after a warm launch', async () => {
    ;(await db()).close()
    resetDbForTests()

    await bootProbe()

    expect(await within(1000, upgradeTo(3)), 'the probe kept the database open').toBeUndefined()
  })
})
