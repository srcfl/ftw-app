# Production deploy

One workflow, [`.github/workflows/deploy.yml`](../.github/workflows/deploy.yml),
ships main's head from the office Mac mini (runner labels `self-hosted`,
`macOS`, `mac-mini`, account `builder`). It reads no GitHub secret: every key
and password lives in that account.

## Run it

**Actions → Deploy → Run workflow**, branch `main`, and tick one or more of
`ios`, `android`, `webapp`. Nothing else starts it. Before you run it:

- Set `MARKETING_VERSION` in `appleApp/FTW.xcconfig` when the version
  changes. Both apps ship it as their version name. Google Play stands at
  0.5.0 today; the next Android release from here is 1.2, like the iPhone.
- Write `store/whats-new/<locale>.txt`, the store's What's New, in the same
  pull request. One text per language serves both stores, so it names no
  platform ("Face ID", "iPhone", "Android"…) and holds at most 500
  characters. `scripts/check-whats-new.sh` checks this, and the deploy runs
  it first. A store language without its own file takes the file of the
  same language (`en-GB` takes `en-US.txt`); with neither, the deploy stops
  before it writes anything.

## Dry run

Tick **`dry_run`** as well to rehearse the deploy without shipping anything,
for example after a change on the Mac mini. The run is named
"Deploy (dry run, nothing shipped)" and its summary says DRY RUN. The same
gates apply (`access`, `main`'s head, an admin, the `production`
environment), and for each ticked platform:

| Tick | Runs | Skipped |
|---|---|---|
| `ios` | Preflight, `release.sh` with `FTW_SIGNING=distribution FTW_EXPORT_ONLY=1`: `swift test`, archive, and a signed `.ipa` exported on the Mac mini (signer, profiles and `aps-environment` checked) | Upload to App Store Connect, TestFlight `Pilot`, `appstore-submit.py` |
| `android` | Preflight, `play-release.sh`: `./gradlew verify` and the release AAB signed with the upload key (`ftw-upload`) | `play-upload.py` |
| `webapp` | Preflight, `npm ci`, `npm run verify`, `npx wrangler deploy --dry-run` with no Cloudflare credentials loaded | `npx wrangler deploy` |

The preflight still checks every file in the table below, the upload
credentials too, so a dry run that passes says a real deploy would find
them. Unticked, the default, the deploy runs exactly as described below.

## Go live

Both stores review every release. The iPhone app then waits in App Store
Connect as "Pending Developer Release" until somebody chooses **Release This
Version**. Google Play waits only with **Publishing overview → Managed
publishing** on; then **Publish changes** lets it out. A release that needs a
newer FTW goes live after that FTW is published.

## Who may run it

A member of the GitHub organization `srcfl` with admin
on this repository. The first job (`access`,
[`.github/scripts/deploy-access.sh`](../.github/scripts/deploy-access.sh))
checks it for whoever started and whoever re-ran the run, and stops the run
unless it is on `main`, at main's head, with a platform ticked. The job's
token reads the role; membership follows from not being one of the
repository's outside collaborators (anyone else with write on a srcfl
repository is a member). With the optional org token on the Mac mini it
asks srcfl directly. Any API error stops the run.
`DEPLOY_ACCESS_SELFTEST=1 .github/scripts/deploy-access.sh` tests the
rules offline. The platform
jobs run in the `production` environment, which accepts `main` alone.

## What each platform does

| Tick | Steps |
|---|---|
| `ios` | `appleApp/scripts/release.sh` with `FTW_SIGNING=distribution`: `swift test`, archive and export signed by hand with the Apple Distribution certificate and the `ftw-appstore-*` profiles (no Apple Development certificate, no `-allowProvisioningUpdates`), upload, then the build to TestFlight's `Pilot` group ([RELEASING.md](../appleApp/RELEASING.md)). Then `appleApp/scripts/appstore-submit.py`: waits for processing, finds or makes the App Store version for `MARKETING_VERSION` (it must be editable), attaches the build, sets it to wait for our release once approved, writes What's New in every language the version has, and submits it for App Review. |
| `android` | `androidApp/scripts/play-release.sh`: `./gradlew verify`, then `:app:bundleRelease`, an AAB signed with the upload key, `versionName` = `MARKETING_VERSION`, `versionCode` from the UTC time (as `release.sh`). It refuses a bundle not signed by the upload key and prints its SHA-256. Then `androidApp/scripts/play-upload.py`: one Play edit that uploads the bundle and releases it on `production` to everyone (`completed`) with What's New in every listing language. A Play app that allows only drafts stops it. With Managed publishing on in Play Console the approved release waits for us; with it off it goes live by itself. |
| `webapp` | In `webApp/`: `npm ci`, `npm run verify`, `npx wrangler deploy` (worker `ftw-webapp`, [`webApp/wrangler.jsonc`](../webApp/wrangler.jsonc)). Stats and research are not deployed ([web-deployment.md](web-deployment.md)). |

Each job first checks the files below
([`deploy-preflight.sh`](../.github/scripts/deploy-preflight.sh)) and stops
with the missing one named.

## On the Mac mini

In the `builder` account. "Private" means mode 600: only the owner may read
it. `FTW_DEPLOY_HOME` defaults to `~/.ftw/deploy`.

| Path or item | What | Used by |
|---|---|---|
| `~/.ftw/deploy/github-org-read.token` (private), **optional** | Fine-grained GitHub token, owner `srcfl`, organization permission **Members: read** and nothing else. Without it the outside-collaborator rule applies | access |
| `~/.appstoreconnect/ftw.env` | `ASC_KEY_ID=RZ6SNUNYBN` and `ASC_ISSUER_ID=…` | ios |
| `~/.appstoreconnect/private_keys/AuthKey_RZ6SNUNYBN.p8` (private) | App Store Connect API key, Admin | ios |
| `~/Library/Keychains/mini-signing.keychain-db` | `Apple Distribution: Sourceful Labs AB (L66M368PZ6)` with its private key | ios |
| `~/Library/Developer/Xcode/UserData/Provisioning Profiles/` | Six App Store profiles named `ftw-appstore-<bundle id>`: `energy.ftw.app`, `.widgets`, `.notify`, `.boxwifi`, `.watchkitapp`, `.watchkitapp.widgets`. From 1.2 the app and `.boxwifi` need Wi-Fi Infrastructure in theirs, and `.boxwifi` Accessory Transport Extension too | ios |
| `~/mini-signing/kc.pass` (private) | That keychain's password | ios |
| Xcode in `/Applications`, `uv` in `/opt/homebrew/bin` | The newest Xcode is used | ios, android |
| `~/.ftw/android/ftw-android-upload.p12` (`FTW_ANDROID_UPLOAD_KEYSTORE`) | Play upload key, PKCS12, alias `ftw-upload` | android |
| Login Keychain item, service `ftw-android-upload-signing`, or `~/.ftw/android/ftw-android-upload.pass` (private) | The upload key's password | android |
| `~/.ftw/deploy/play-service-account.json` (private, `FTW_PLAY_SERVICE_ACCOUNT`) | Google Cloud service account key, with release rights for `energy.ftw.app` in Play Console | android |
| `~/Library/Java/JavaVirtualMachines/temurin-21.jdk`, `~/Library/Android/sdk` (platform `android-37.0`) | JDK 21 and the Android SDK | android |
| `~/.ftw/deploy/cloudflare.env` (private) | `CLOUDFLARE_API_TOKEN=…` (Workers Scripts: Edit) and `CLOUDFLARE_ACCOUNT_ID=…` | webapp |

The iOS job adds `mini-signing.keychain-db` to the keychain search list and
unlocks it for the job alone, then puts the list and its lock settings back
and locks it, even when the job fails
([`signing-keychain.sh`](../.github/scripts/signing-keychain.sh)). It never
makes a certificate. To check the signing without uploading, run on the Mac
mini, in a clean checkout of main with the keychain open:
`FTW_SIGNING=distribution FTW_EXPORT_ONLY=1 appleApp/scripts/release.sh`. It
prints the .ipa's path, each bundle's signer and profile, and the app's
`aps-environment`, which must be `production`.
