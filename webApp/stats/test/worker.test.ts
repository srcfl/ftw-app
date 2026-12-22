import { applyD1Migrations, env as cloudflareEnv, reset, type D1Migration } from 'cloudflare:test'
import { exportJWK, generateKeyPair, SignJWT } from 'jose'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import worker from '../src/index.ts'
import { collectUsage, parseUsage, usageKeys } from '../src/usage.ts'
import { installationEstimate, parseFleet, collectFleet } from '../src/fleet.ts'
import { collectGitHub } from '../src/github.ts'
import { pruneStoredData, retentionCutoffs, utcDayCutoff } from '../src/retention.ts'
import { collectSiteTraffic } from '../src/site.ts'
import { dashboardData, publicFleet } from '../src/store.ts'
import type { AppEnv, FleetDimensions } from '../src/types.ts'

interface TestEnv extends AppEnv {
  TEST_MIGRATIONS: D1Migration[]
}

const env = cloudflareEnv as unknown as TestEnv

beforeEach(async () => {
  await reset()
  await applyD1Migrations(env.DB, env.TEST_MIGRATIONS)
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('project stats Worker', () => {
  it('serves a strict public shell and an empty source-backed response', async () => {
    const page = await worker.fetch(new Request('https://stats.ftw.energy/'), env)
    expect(page.status).toBe(200)
    expect(page.headers.get('content-security-policy')).toContain("default-src 'none'")
    expect(page.headers.get('x-frame-options')).toBe('DENY')
    const html = await page.text()
    expect(html).toContain('FTW development and energy.')
    expect(html).toContain('Project at a glance')
    expect(html).toContain('What this page covers')
    expect(html).toContain('Daily counts stay hidden while the public sample is small.')

    const response = await worker.fetch(new Request('https://stats.ftw.energy/api/public'), env)
    const data = await response.json<Record<string, any>>()
    expect(response.status).toBe(200)
    expect(data.mode).toBe('public')
    expect(data.github.repositories).toEqual([])
    expect(data.fleet).toMatchObject({
      state: 'empty',
      reports_30d: null,
      minimum: 5,
      observed: { ftw_versions: [], drivers: [] },
    })
  })

  it('fails the private view closed without a verified Access token', async () => {
    const api = await worker.fetch(new Request('https://stats.ftw.energy/api/admin'), env)
    const page = await worker.fetch(new Request('https://stats.ftw.energy/admin'), env)
    expect(api.status).toBe(403)
    expect(page.status).toBe(403)
  })

  it('names pending repositories and excludes removed repositories from current totals and history', async () => {
    const now = new Date().toISOString()
    await env.DB.batch(['ftw', 'ftwdb'].flatMap((repo) => [
      env.DB.prepare(`INSERT INTO github_snapshots
        (repo, captured_hour, captured_at, stars, forks, watchers, open_prs, draft_prs,
         dependency_prs, open_issues, merged_prs_30d, closed_issues_30d, contributors)
        VALUES (?, ?, ?, 7, 0, 0, 0, 0, 0, 0, 0, 0, 0)`).bind(repo, now, now),
      env.DB.prepare(`INSERT INTO github_traffic_daily
        (repo, date, views, unique_visitors, clones, unique_cloners, observed_at)
        VALUES (?, ?, 9, 0, 0, 0, ?)`).bind(repo, now.slice(0, 10), now),
    ]))
    const data = await dashboardData({ ...env, GITHUB_REPOS: 'ftw,ftw-cloud,ftw-app' }, false) as Record<string, any>
    expect(data.coverage.repositories).toEqual(['ftw', 'ftw-cloud', 'ftw-app'])
    expect(data.coverage.pending_repositories).toEqual(['ftw-cloud', 'ftw-app'])
    expect(data.coverage.cloud.state).toBe('pending')
    expect(data.coverage.fleet.source).toBe('relay.ftw.energy')
    expect(data.github.totals.stars).toBe(7)
    expect(data.github.totals.views_14d).toBe(9)
    expect(JSON.stringify(data.github)).not.toContain('ftwdb')
  })

  it('opens the private API only after checking the Access signature, issuer and audience', async () => {
    const { privateKey, publicKey } = await generateKeyPair('RS256', { extractable: true })
    const publicJwk = await exportJWK(publicKey)
    const token = await new SignJWT({ type: 'app', email: 'operator@ftw.energy' })
      .setProtectedHeader({ alg: 'RS256', kid: 'test-key' })
      .setIssuer('https://test.cloudflareaccess.com')
      .setAudience('test-audience')
      .setIssuedAt()
      .setExpirationTime('5m')
      .sign(privateKey)
    vi.stubGlobal('fetch', async (input: RequestInfo | URL) => {
      const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input : input.url)
      expect(url.href).toBe('https://test.cloudflareaccess.com/cdn-cgi/access/certs')
      return githubResponse({ keys: [{ ...publicJwk, alg: 'RS256', use: 'sig', kid: 'test-key' }] })
    })

    const response = await worker.fetch(
      new Request('https://stats.ftw.energy/api/admin', {
        headers: { 'cf-access-jwt-assertion': token },
      }),
      env
    )
    const data = await response.json<Record<string, unknown>>()
    expect(response.status).toBe(200)
    expect(data['mode']).toBe('private')
    expect(data).toHaveProperty('cloud_ops')
    expect(data).toHaveProperty('collectors')
  })

  it('no longer takes relay reports', async () => {
    const response = await worker.fetch(
      new Request('https://stats.ftw.energy/api/ingest/relay', { method: 'POST', body: '{}' }),
      env
    )
    expect(response.status).toBe(404)
    expect(await env.DB.prepare('SELECT COUNT(*) AS count FROM fleet_daily').first('count')).toBe(0)
  })

  it('withholds a small archived fleet', async () => {
    const now = new Date()
    await archiveFleetDay(now, 1)

    const publicResponse = await worker.fetch(new Request('https://stats.ftw.energy/api/public'), env)
    const data = await publicResponse.json<Record<string, any>>()
    expect(data.fleet).toMatchObject({ state: 'withheld', reports_30d: null, minimum: 5 })
    expect(data.fleet.observed).toEqual({ ftw_versions: [], drivers: [] })
    expect(data.fleet.dimensions).toEqual({})
    expect(JSON.stringify(data.fleet)).not.toContain('v1.16.1-beta.22')
    expect(JSON.stringify(data.fleet)).not.toContain('easee_cloud')
    expect(JSON.stringify(data.fleet)).not.toContain('SE3')
    expect(JSON.stringify(data.fleet)).not.toContain('5-15')
    expect(JSON.stringify(data.fleet)).not.toContain('0-1m')
    expect(data.freshness.fleet).toBe(now.toISOString())
  })

  it('shows only version and driver labels whose own count reaches the minimum', async () => {
    const now = new Date()
    await archiveFleetDay(now, 20, {
      channels: { beta: 4, unknown: 16 },
      ftw_versions: { 'common-version': 15, 'rare-version': 4, 'other-version': 1 },
      drivers: { easee_cloud: 15, solis: 4, modbus: 1 },
    })

    const response = await worker.fetch(new Request('https://stats.ftw.energy/api/public'), env)
    const data = await response.json<Record<string, any>>()
    expect(data.fleet.reports_30d).toBe(20)
    expect(data.fleet.days[0].reports).toBe(20)
    expect(data.fleet.dimensions.channels).toEqual({ unknown: 16 })
    expect(data.fleet.dimensions.ftw_versions).toEqual({ 'common-version': 15 })
    expect(data.fleet.dimensions.drivers).toEqual({ easee_cloud: 15 })
    expect(data.fleet.observed).toEqual({
      ftw_versions: ['common-version'],
      drivers: ['easee_cloud'],
    })
    for (const label of ['rare-version', 'other-version', 'solis', 'modbus']) {
      expect(JSON.stringify(data.fleet)).not.toContain(label)
    }
  })

  it('counts driver labels that match inherited Object keys', async () => {
    const now = new Date()
    await archiveFleetDay(now, 20, {
      drivers: JSON.parse('{"__proto__":10,"constructor":10}') as Record<string, number>,
    })

    const response = await worker.fetch(new Request('https://stats.ftw.energy/api/public'), env)
    const data = await response.json<Record<string, any>>()

    expect(Object.prototype.hasOwnProperty.call(data.fleet.dimensions.drivers, '__proto__')).toBe(true)
    expect(Object.prototype.hasOwnProperty.call(data.fleet.dimensions.drivers, 'constructor')).toBe(true)
    expect(data.fleet.dimensions.drivers['__proto__']).toBe(10)
    expect(data.fleet.dimensions.drivers['constructor']).toBe(10)
    expect(data.fleet.observed.drivers).toEqual(['__proto__', 'constructor'])
  })

  it('uses exactly 30 UTC dates in the public fleet window at midday', () => {
    const nowMs = Date.parse('2026-08-16T12:00:00.000Z')
    expect(utcDayCutoff(nowMs, 30, true)).toBe('2026-07-18')
    const days = Array.from({ length: 31 }, (_, index) => {
      const date = new Date(Date.UTC(2026, 6, 17 + index)).toISOString().slice(0, 10)
      return {
        date,
        reports: 1,
        ftw_versions: {},
        channels: {},
        drivers: {},
        battery_kwh: {},
        price_zones: {},
        install_age: {},
        observed_at: `${date}T12:00:00.000Z`,
      }
    })

    const fleet = publicFleet(days, 1, nowMs) as Record<string, any>
    expect(fleet.reports_30d).toBe(30)
    expect(fleet.days).toHaveLength(30)
    expect(fleet.days[0].date).toBe('2026-07-18')
    expect(fleet.days.at(-1).date).toBe('2026-08-16')
  })

  it('deletes every stored series outside its declared retention window', async () => {
    const nowMs = Date.parse('2026-08-16T12:00:00.000Z')
    expect(retentionCutoffs(nowMs)).toEqual({
      githubSnapshots: '2026-05-18T12:00:00.000Z',
      githubTraffic: '2026-07-18',
      githubDiscovery: '2026-07-18',
      siteTraffic: '2026-08-09',
      relaySnapshots: '2026-05-18T12:00:00.000Z',
      fleetDaily: '2026-05-19',
      collectorRuns: '2026-05-18T12:00:00.000Z',
      cloudOps: '2026-05-18T12:00:00.000Z',
    })

    await env.DB.batch([
      ...['2026-05-17T12:00:00.000Z', '2026-05-18T12:00:00.000Z'].map((captured) =>
        env.DB
          .prepare(
            `INSERT INTO github_snapshots
              (repo, captured_hour, captured_at, stars, forks, watchers, open_prs, draft_prs,
               dependency_prs, open_issues, merged_prs_30d, closed_issues_30d, contributors)
             VALUES ('ftw', ?, ?, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)`
          )
          .bind(captured, captured)
      ),
      ...['2026-07-17', '2026-07-18'].map((date) =>
        env.DB
          .prepare(
            `INSERT INTO github_traffic_daily
              (repo, date, views, unique_visitors, clones, unique_cloners, observed_at)
             VALUES ('ftw', ?, 0, 0, 0, 0, ?)`
          )
          .bind(date, `${date}T12:00:00.000Z`)
      ),
      ...['2026-07-17', '2026-07-18'].map((date) =>
        env.DB
          .prepare(
            `INSERT INTO github_referrers (repo, date, referrer, visits, unique_visitors)
             VALUES ('ftw', ?, 'github.com', 0, 0)`
          )
          .bind(date)
      ),
      ...['2026-07-17', '2026-07-18'].map((date) =>
        env.DB
          .prepare(
            `INSERT INTO github_paths (repo, date, path, title, views, unique_visitors)
             VALUES ('ftw', ?, '/', 'FTW', 0, 0)`
          )
          .bind(date)
      ),
      ...['2026-08-08', '2026-08-09'].map((date) =>
        env.DB
          .prepare(
            `INSERT INTO site_traffic_daily
              (date, hostname, requests, visits, response_bytes, sample_interval, observed_at)
             VALUES (?, 'app.ftw.energy', 0, 0, 0, 1, ?)`
          )
          .bind(date, `${date}T12:00:00.000Z`)
      ),
      ...['2026-05-17T12:00:00.000Z', '2026-05-18T12:00:00.000Z'].map((observed) =>
        env.DB
          .prepare(
            `INSERT INTO relay_snapshots
              (observed_at, received_at, uptime_seconds, rooms, sockets, frames_routed, bytes_routed)
             VALUES (?, ?, 0, 0, 0, 0, 0)`
          )
          .bind(observed, observed)
      ),
      ...['2026-05-18', '2026-05-19'].map((date) =>
        env.DB
          .prepare(
            `INSERT INTO fleet_daily (date, reports, dimensions_json, observed_at)
             VALUES (?, 0, '{}', ?)`
          )
          .bind(date, `${date}T12:00:00.000Z`)
      ),
      ...['2026-05-17T12:00:00.000Z', '2026-05-18T12:00:00.000Z'].map((finished) =>
        env.DB
          .prepare(
            `INSERT INTO collector_runs (source, started_at, finished_at, ok, detail)
             VALUES (?, ?, ?, 1, 'test')`
          )
          .bind(`source:${finished}`, finished, finished)
      ),
      ...['2026-05-18T11:00:00.000Z', '2026-05-18T12:00:00.000Z'].map((hour) =>
        env.DB
          .prepare(
            `INSERT INTO cloud_ops_hours (shard, hour, seconds, starts, counters_json, gauges_json, latency_json, observed_at)
             VALUES ('s1', ?, 3600, 0, '{}', '{}', '{}', ?)`
          )
          .bind(hour, hour)
      ),
      env.DB.prepare(`INSERT INTO cloud_ops_days (id, observed_at, fleet_json, energy_json) VALUES (1, '2026-05-18T11:00:00.000Z', '[]', '[]')`),
      // The last row of the daily energy reports, which nothing writes now.
      env.DB.prepare(`INSERT INTO cloud_energy_view (id, observed_at, view_json) VALUES (1, '2026-05-18T11:00:00.000Z', '{}')`),
    ])

    await pruneStoredData(env.DB, nowMs)

    for (const table of [
      'github_snapshots',
      'github_traffic_daily',
      'github_referrers',
      'github_paths',
      'site_traffic_daily',
      'relay_snapshots',
      'fleet_daily',
      'collector_runs',
      'cloud_ops_hours',
    ]) {
      expect(await env.DB.prepare(`SELECT COUNT(*) AS count FROM ${table}`).first('count')).toBe(1)
    }
    expect(await env.DB.prepare('SELECT COUNT(*) AS count FROM cloud_ops_days').first('count')).toBe(0)
    expect(await env.DB.prepare('SELECT COUNT(*) AS count FROM cloud_energy_view').first('count')).toBe(0)
  })

  it('collects repository work and reach from bounded GitHub responses', async () => {
    const calls: string[] = []
    vi.stubGlobal('fetch', async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input : input.url)
      calls.push(url.pathname + url.search)
      const headers = new Headers(init?.headers)
      expect(headers.get('authorization')).toBe('Bearer github-test-token')

      if (url.pathname === '/repos/srcfl/ftw') {
        return githubResponse({
          stargazers_count: 14,
          forks_count: 9,
          subscribers_count: 2,
          pushed_at: '2026-08-14T11:00:00Z',
        })
      }
      if (url.pathname === '/repos/srcfl/ftw/pulls') {
        return githubResponse([
          { draft: true, user: { login: 'fredde', type: 'User' } },
          { draft: false, user: { login: 'dependabot[bot]', type: 'Bot' } },
        ])
      }
      if (url.pathname === '/repos/srcfl/ftw/issues') {
        return githubResponse([{ number: 1 }, { number: 2, pull_request: {} }])
      }
      if (url.pathname === '/repos/srcfl/ftw/contributors') {
        return githubResponse([{ login: 'fredde' }, { login: 'dependabot[bot]' }])
      }
      if (url.pathname === '/search/issues') {
        return githubResponse({ total_count: url.searchParams.get('q')?.includes('is:merged') ? 8 : 5 })
      }
      if (url.pathname === '/repos/srcfl/ftw/releases') {
        return githubResponse([
          { tag_name: 'v2.3.2', published_at: '2026-08-01T18:00:00Z', draft: false, prerelease: false },
          { tag_name: 'v1.16.1-beta.22', published_at: '2026-08-13T18:00:00Z', draft: false, prerelease: true },
          { tag_name: 'unpublished', published_at: '2026-08-14T18:00:00Z', draft: true },
        ])
      }
      return new Response(null, { status: 404 })
    })

    await collectGitHub(env, false, Date.UTC(2026, 7, 14, 12))
    const row = await env.DB.prepare('SELECT * FROM github_snapshots WHERE repo = ?')
      .bind('ftw')
      .first<Record<string, unknown>>()
    expect(row).toMatchObject({
      stars: 14,
      forks: 9,
      watchers: 2,
      open_prs: 2,
      draft_prs: 1,
      dependency_prs: 1,
      open_issues: 1,
      merged_prs_30d: 8,
      closed_issues_30d: 5,
      contributors: 2,
      latest_release: 'v1.16.1-beta.22',
    })
    expect(calls).toHaveLength(7)
  })

  it('collects 7 complete days of server-side site traffic without visitor ids', async () => {
    const now = new Date()
    now.setUTCHours(12, 0, 0, 0)
    const nowMs = now.getTime()
    const todayMs = Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate())
    const firstDay = new Date(todayMs - 7 * 86400000).toISOString().slice(0, 10)
    const lastDay = new Date(todayMs - 86400000).toISOString().slice(0, 10)
    const trafficWindows: Array<{ start: string; end: string }> = []
    vi.stubGlobal('fetch', async (input: RequestInfo | URL, init?: RequestInit) => {
      expect(String(input)).toBe('https://api.cloudflare.com/client/v4/graphql')
      const headers = new Headers(init?.headers)
      expect(headers.get('authorization')).toBe('Bearer cloudflare-analytics-test-token')
      const body = JSON.parse(String(init?.body)) as { query: string; variables: Record<string, string> }
      expect(body.variables.zoneTag).toBe('0123456789abcdef0123456789abcdef')
      expect(body.variables.hostname).toBe('app.ftw.energy')
      const start = body.variables.start!
      const end = body.variables.end!
      expect(Date.parse(end) - Date.parse(start)).toBe(86400000)
      trafficWindows.push({ start, end })
      expect(body.query.match(/httpRequestsAdaptiveGroups/g) ?? []).toHaveLength(1)
      expect(body.query).toContain('orderBy: [datetimeHour_ASC]')
      expect(body.query).toContain('clientRequestHTTPHost: $hostname')
      expect(body.query).toContain('dimensions { datetimeHour }')
      const index = Math.floor(
        (Date.parse(start) - Date.parse(`${firstDay}T00:00:00Z`)) / 86400000
      )
      const date = start.slice(0, 10)
      const traffic = [
        {
          count: 100 + index,
          avg: { sampleInterval: index === 6 ? 5 : 1 },
          sum: { visits: index + 1, edgeResponseBytes: 1000 * (index + 1) },
          dimensions: { datetimeHour: `${date}T12:00:00Z` },
        },
      ]
      return githubResponse({ data: { viewer: { zones: [{ traffic }] } }, errors: null })
    })

    await collectSiteTraffic(env, nowMs)

    expect(trafficWindows).toHaveLength(7)
    const starts = trafficWindows.map((window) => window.start).sort()
    expect(starts[0]).toBe(`${firstDay}T00:00:00Z`)
    expect(starts.at(-1)).toBe(`${lastDay}T00:00:00Z`)

    const rows = await env.DB.prepare(
      'SELECT date, requests, visits, response_bytes, sample_interval FROM site_traffic_daily ORDER BY date'
    ).all<Record<string, unknown>>()
    expect(rows.results).toHaveLength(7)
    expect(rows.results[0]).toMatchObject({ date: firstDay, requests: 100, visits: 1 })
    expect(rows.results.at(-1)).toMatchObject({
      date: lastDay,
      requests: 106,
      visits: 7,
      response_bytes: 7000,
      sample_interval: 5,
    })

    const response = await worker.fetch(new Request('https://stats.ftw.energy/api/public'), env)
    const data = await response.json<Record<string, any>>()
    expect(data.site).toMatchObject({
      state: 'visible',
      meaning: 'Cloudflare visits, not users or unique people',
      sampled: true,
      totals: { visits_7d: 28, requests_7d: 721, response_bytes_7d: 28000 },
    })
    expect(JSON.stringify(data.site)).not.toContain('visitor_id')
  })

  it('stores a safe cause when Cloudflare rejects an expensive GraphQL query', async () => {
    vi.stubGlobal('fetch', async () =>
      githubResponse({
        data: null,
        errors: [
          {
            message:
              'zone 0123456789abcdef0123456789abcdef cannot request a time range wider than 1d but your query time range spans 2w',
          },
        ],
      })
    )

    await expect(collectSiteTraffic(env, Date.UTC(2026, 7, 16, 12))).rejects.toMatchObject({
      name: 'CloudflareGraphQLError',
    })

    const run = await env.DB.prepare(
      'SELECT ok, detail FROM collector_runs WHERE source = ? ORDER BY finished_at DESC LIMIT 1'
    )
      .bind('site:ftw.energy')
      .first<{ ok: number; detail: string }>()
    expect(run).toEqual({ ok: 0, detail: 'graphql-query-limit' })
    expect(JSON.stringify(run)).not.toContain('0123456789abcdef0123456789abcdef')
  })

  it('retries site traffic on the hourly schedule', async () => {
    let siteCalls = 0
    vi.stubGlobal('fetch', async (input: RequestInfo | URL) => {
      const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input : input.url)
      if (url.hostname === 'cloud.ftw.energy' && url.pathname === '/v1/fleet/public') return Response.json(fleetView(Date.now()))
      if (url.hostname === 'cloud.ftw.energy') return Response.json(usageView(Date.now()))
      if (url.hostname === 'api.cloudflare.com') {
        siteCalls += 1
        return githubResponse({ data: { viewer: { zones: [{ traffic: [] }] } }, errors: null })
      }
      if (url.pathname === '/repos/srcfl/ftw') {
        return githubResponse({
          stargazers_count: 0,
          forks_count: 0,
          subscribers_count: 0,
          pushed_at: null,
        })
      }
      if (
        url.pathname === '/repos/srcfl/ftw/pulls' ||
        url.pathname === '/repos/srcfl/ftw/issues' ||
        url.pathname === '/repos/srcfl/ftw/contributors'
      ) {
        return githubResponse([])
      }
      if (url.pathname === '/search/issues') return githubResponse({ total_count: 0 })
      if (url.pathname === '/repos/srcfl/ftw/releases') return githubResponse([])
      return new Response(null, { status: 404 })
    })

    await worker.scheduled(
      { cron: '23 * * * *', scheduledTime: Date.UTC(2026, 7, 16, 9, 23), noRetry() {} },
      env
    )

    expect(siteCalls).toBe(7)
    expect(await env.DB.prepare('SELECT COUNT(*) AS count FROM site_traffic_daily').first('count')).toBe(7)
    const run = await env.DB.prepare(
      'SELECT ok, detail FROM collector_runs WHERE source = ? ORDER BY finished_at DESC LIMIT 1'
    )
      .bind('site:ftw.energy')
      .first<{ ok: number; detail: string }>()
    expect(run).toEqual({ ok: 1, detail: '7-day traffic window' })
  })
})

it('keeps six-repo snapshots, daily traffic and public Cloud feeds within separate 50-request budgets', async () => {
  const repos=['ftw','device-drivers','ftw-cloud','ftw-app','ftw-webapp','ftw-web']
  let requests=0
  vi.stubGlobal('fetch',async(input:RequestInfo|URL)=>{
    if(++requests>50) throw new Error('Too many subrequests.')
    const url=new URL(typeof input==='string'?input:input instanceof URL?input:input.url)
    if(url.hostname==='api.cloudflare.com') return Response.json({data:{viewer:{zones:[{traffic:[]}]}},errors:null})
    if(url.hostname==='cloud.ftw.energy') return url.pathname==='/v1/stats'
      ? new Response(null,{status:503,headers:{'FTW-Statistics-State':'disabled'}})
      : Response.json(fleetView(Date.now()))
    if(url.pathname==='/search/issues') return Response.json({total_count:0})
    if(url.pathname.endsWith('/traffic/views')) return Response.json({views:[]})
    if(url.pathname.endsWith('/traffic/clones')) return Response.json({clones:[]})
    if(url.pathname.includes('/traffic/')) return Response.json([])
    if(url.pathname==='/repos/srcfl/ftw/issues' && url.searchParams.get('page')==='1') return Response.json(Array.from({length:100},(_,number)=>({number})))
    if(url.pathname.split('/').length===4) return Response.json({stargazers_count:0,forks_count:0,subscribers_count:0,pushed_at:null})
    return Response.json([])
  })
  const all={...env,GITHUB_REPOS:repos.join(',')}
  for(const [cron,count] of [['3 * * * *',43],['23 * * * *',9],['17 0 * * *',24]] as const){
    requests=0
    await worker.scheduled({cron,scheduledTime:Date.now(),noRetry(){}},all)
    expect(requests).toBe(count)
  }
  const runs=await env.DB.prepare('SELECT source,ok FROM collector_runs').all<{source:string;ok:number}>()
  expect(runs.results).toHaveLength(16)
  expect(runs.results.every(r=>r.ok===1)).toBe(true)
})

/** One day of the archive the retired relay ingest route left in D1. */
async function archiveFleetDay(
  now: Date,
  reports: number,
  dimensions: Partial<FleetDimensions> = {}
): Promise<void> {
  const stored: FleetDimensions = {
    ftw_versions: { 'v1.16.1-beta.22': reports },
    channels: { beta: reports },
    drivers: { easee_cloud: reports },
    battery_kwh: { '5-15': reports },
    price_zones: { SE3: reports },
    install_age: { '0-1m': reports },
    ...dimensions,
  }
  await env.DB.prepare(
    'INSERT INTO fleet_daily (date, reports, dimensions_json, observed_at) VALUES (?, ?, ?, ?)'
  )
    .bind(now.toISOString().slice(0, 10), reports, JSON.stringify(stored), now.toISOString())
    .run()
}

function githubResponse(value: unknown): Response {
  return new Response(JSON.stringify(value), {
    headers: { 'content-type': 'application/json; charset=utf-8' },
  })
}

function usageView(now: number) {
  const end = Math.floor(now / 3600_000) * 3600_000
  return { schema: 'ftw.project-usage/1', observed_at: new Date(now).toISOString(), window_start: new Date(end-24*3600_000).toISOString(), window_end: new Date(end).toISOString(), minimum: 20,
    installations: {state:'visible',value:20,homes:20}, metrics:Object.fromEntries(usageKeys.map(k=>[k,{state:'visible',value:20000,homes:20}])) }
}
describe('Cloud usage cells', () => {
  it('shows policy review as a pause without inventing zero usage', async () => {
    const now = Date.now()
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, {status:503,headers:{'FTW-Statistics-State':'disabled'}})))
    await collectUsage(env, now)
    const data = await dashboardData(env, false, now)
    expect(data['usage']).toMatchObject({state:'paused'})
    expect(data['coverage']).toMatchObject({cloud:{state:'paused'}})
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM usage_snapshots').first('n')).toBe(0)
  })
  it('collects only validated public cells and exposes the saved source', async () => {
    const now=Date.UTC(2026,9,17,12,3), view=usageView(now)
    vi.stubGlobal('fetch',vi.fn().mockResolvedValue(Response.json(view)))
    await collectUsage(env,now)
    const data=await dashboardData(env,false,now)
    expect(data['usage']).toMatchObject({state:'connected',installations:{value:20}})
    expect(JSON.stringify(data['usage'])).not.toContain('statsId')
  })
  it('rejects small, stale or extra household fields without saving them', async () => {
    const now=Date.UTC(2026,9,17,12,3)
    const small=usageView(now);small.metrics['pv_rated_w']!.homes=19
    expect(()=>parseUsage(small,now)).toThrow()
    expect(()=>parseUsage({...usageView(now),home:'secret'},now)).toThrow()
    expect(()=>parseUsage(usageView(now-3*3600_000),now)).toThrow()
    vi.stubGlobal('fetch',vi.fn().mockResolvedValue(Response.json({...usageView(now),home:'secret'})))
    await expect(collectUsage(env,now)).rejects.toThrow()
    expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM usage_snapshots').first('n')).toBe(0)
  })
})

function fleetView(now: number) {
 const end=Math.floor(now/86400_000)*86400_000
 return {schema:'ftw.fleet-public/1',meaning:'reports, not unique boxes',minimum:10,observed_at:new Date(now).toISOString(),days:[22,20,23,22,22,26,21].map((reports,i)=>({date:new Date(end-(7-i)*86400_000).toISOString().slice(0,10),reports,ftw_versions:{},channels:{},drivers:{},battery_kwh:{},price_zones:{},install_age:{}}))}
}
describe('installation estimates',()=>{
 it('uses seven complete days and never adds overlapping sources or today',()=>{
  const now=Date.UTC(2026,9,17,13);const v=fleetView(now)
  expect(installationEstimate(v.days,now,v.observed_at,'cloud')).toMatchObject({state:'estimated',value:22,reports:156,window_start:'2026-10-10',window_end:'2026-10-16'})
  expect(installationEstimate(v.days.slice(1),now,v.observed_at,'cloud')).toMatchObject({state:'insufficient',value:null})
 })
 it('rejects small public cells and extra household fields before storage',()=>{
  const now=Date.UTC(2026,9,17,13);const v=fleetView(now)
  expect(parseFleet(v,now)).toEqual(v)
  v.days[0]!.drivers={privateDriver:1} as {}
  expect(()=>parseFleet(v,now)).toThrow()
  expect(()=>parseFleet({...fleetView(now),home:'secret'},now)).toThrow()
 })
 it('takes a Cloud group size of 5 and holds each day and label to it',()=>{
  const now=Date.UTC(2026,9,23,13);const v={...fleetView(now),minimum:5}
  v.days[0]!.reports=5;v.days[0]!.drivers={easee_cloud:5}
  expect(parseFleet(v,now)).toEqual(v)
  v.days[0]!.drivers={easee_cloud:4}
  expect(()=>parseFleet(v,now)).toThrow('small fleet label')
  v.days[0]!.drivers={};v.days[0]!.reports=4
  expect(()=>parseFleet(v,now)).toThrow('small fleet count')
  expect(parseFleet({...fleetView(now),minimum:1},now).minimum).toBe(1)
  expect(()=>parseFleet({...fleetView(now),minimum:3},now)).toThrow('invalid public fleet')
 })
 it('collects the safe Cloud feed independently of hourly energy approval',async()=>{
  const now=Date.UTC(2026,9,17,13)
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(Response.json(fleetView(now))))
  await collectFleet(env,now)
  const data=await dashboardData(env,false,now)
  expect(data['installation_estimate']).toMatchObject({value:22,source:'cloud.ftw.energy'})
  expect(data['coverage']).toMatchObject({fleet:{state:'connected'}})
  vi.stubGlobal('fetch',vi.fn().mockResolvedValue(new Response(null,{status:503,headers:{'FTW-Statistics-State':'disabled'}})))
  await expect(collectUsage(env,now)).resolves.toBeUndefined()
 })
})

describe('energy comes from the hourly reports alone',()=>{
 it('shows no daily energy report, not even one an earlier version stored',async()=>{
  const now=Date.UTC(2026,9,24,9)
  await env.DB.prepare('INSERT INTO cloud_energy_view (id,observed_at,view_json) VALUES (1,?,?)').bind(new Date(now).toISOString(),JSON.stringify({days:[{date:'2026-10-20',reports:7,pv_generation_kwh:84}]})).run()
  for (const priv of [false,true]) {
   const data=await dashboardData(env,priv,now) as Record<string,any>
   expect(data).not.toHaveProperty('energy_reports')
   expect(data['freshness']).not.toHaveProperty('cloud_energy')
   expect(JSON.stringify(data)).not.toContain('2026-10-20')
  }
  const html=await (await worker.fetch(new Request('https://stats.ftw.energy/'),env)).text()
  expect(html.toLowerCase()).not.toContain('energy report')
  for (const id of ['usage-generation','usage-grid','usage-battery-energy','usage-vehicle-energy']) expect(html).toContain(id)
 })
 it('never asks Cloud for the daily reports',async()=>{
  const asked:string[]=[]
  vi.stubGlobal('fetch',async(input:RequestInfo|URL)=>{
   const url=new URL(typeof input==='string'?input:input instanceof URL?input:input.url)
   if(url.hostname==='cloud.ftw.energy') asked.push(url.pathname)
   return new Response(null,{status:503})
  })
  await worker.scheduled({cron:'23 * * * *',scheduledTime:Date.UTC(2026,9,24,9,23),noRetry(){}},env).catch(()=>{})
  expect(asked).toContain('/v1/stats')
  expect(asked).not.toContain('/v1/energy/public')
 })
})

describe('Cloud collector redirects in the Workers runtime', () => {
  it.each([['usage', collectUsage], ['fleet', collectFleet]] as const)(
    '%s uses a valid edge Request and rejects a redirect without storing it',
    async (_name, collect) => {
      const send = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
        const request = new Request(input, init)
        expect(request.redirect).toBe('manual')
        return new Response(null, {status: 302, headers: {location: 'https://other.example/feed'}})
      })
      vi.stubGlobal('fetch', send)
      await expect(collect(env)).rejects.toThrow('unavailable')
      expect(send).toHaveBeenCalledTimes(1)
      expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM usage_snapshots').first('n')).toBe(0)
      expect(await env.DB.prepare('SELECT COUNT(*) AS n FROM cloud_fleet_view').first('n')).toBe(0)
    }
  )
})

it('counts every report when the minimum is one', () => {
  const now = Date.UTC(2026, 10, 8, 12)
  const date = new Date(now - 86_400_000).toISOString().slice(0, 10)
  const empty = { ftw_versions: {}, channels: {}, drivers: { 'sma_pv@1.1.1': 1 }, battery_kwh: { '12': 1 }, price_zones: { SE3: 1 }, install_age: {} }
  const view = publicFleet([{ date, reports: 1, ...empty } as never], 1, now) as { state: string; reports_30d: number; dimensions: { drivers: unknown } }
  expect(view.state).not.toBe('withheld')
  expect(view.reports_30d).toBe(1)
  expect(JSON.stringify(view.dimensions.drivers)).toContain('sma_pv@1.1.1')
})

