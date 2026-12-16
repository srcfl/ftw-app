#!/usr/bin/env python3
"""Release an app bundle on Google Play's production track.

    play-upload.py <app-release.aab> <versionCode>

Run after play-release.sh, with uv: uv run --with pyjwt --with cryptography.
The service account's JSON key is FTW_PLAY_SERVICE_ACCOUNT, or else
~/.ftw/deploy/play-service-account.json (mode 600). In one edit it reads the
languages of the store listing, uploads the bundle, puts it on production
for everyone (status completed) with What's New in every listed language
from store/whats-new/ at the repository's root, and commits. A language
with no text stops it before the upload. If Play allows only drafts (the app
was never published) it stops and says so; it never makes a draft.
"""

import json
import os
import stat
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

import jwt

PACKAGE = "energy.ftw.app"
TRACK = "production"
API = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PACKAGE}"
UPLOAD = f"https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/{PACKAGE}"
SCOPE = "https://www.googleapis.com/auth/androidpublisher"
WHATS_NEW = Path(__file__).resolve().parent.parent.parent / "store" / "whats-new"
LIMIT = 500


def fail(message):
    print(f"play-upload: {message}", file=sys.stderr)
    sys.exit(1)


def service_account():
    path = Path(os.environ.get("FTW_PLAY_SERVICE_ACCOUNT") or Path.home() / ".ftw/deploy/play-service-account.json")
    if not path.is_file():
        fail(f"no service account key at {path} (docs/deploy.md).")
    if path.stat().st_mode & (stat.S_IRWXG | stat.S_IRWXO):
        fail(f"{path} can be read by others; chmod 600 it.")
    try:
        account = json.loads(path.read_text())
        return account["client_email"], account["private_key"], account.get("token_uri") or "https://oauth2.googleapis.com/token"
    except (ValueError, KeyError) as e:
        fail(f"{path} is not a service account key ({e.__class__.__name__}).")


def access_token():
    email, key, token_uri = service_account()
    now = int(time.time())
    assertion = jwt.encode({"iss": email, "scope": SCOPE, "aud": token_uri, "iat": now, "exp": now + 3600},
                           key, algorithm="RS256")
    body = urllib.parse.urlencode({"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
                                   "assertion": assertion}).encode()
    try:
        with urllib.request.urlopen(urllib.request.Request(token_uri, data=body, method="POST"), timeout=60) as r:
            return json.loads(r.read())["access_token"]
    except urllib.error.HTTPError as e:
        fail(f"Google refused the service account ({email}): HTTP {e.code} {e.read().decode(errors='replace')}")


def draft_only(detail):
    text = detail.lower()
    return "draft app" in text or ("draft" in text and "only" in text and "status" in text)


class Play:
    def __init__(self):
        self.token = access_token()
        self.edit = None

    def call(self, method, url, body=None, raw=None, content_type=None, timeout=60):
        """One API call. A busy or unreachable API is tried three more times."""
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
        for attempt in range(4):
            req = urllib.request.Request(url, data=data, method=method)
            req.add_header("Authorization", "Bearer " + self.token)
            if data is not None:
                req.add_header("Content-Type", content_type or "application/json")
            try:
                with urllib.request.urlopen(req, timeout=timeout) as r:
                    out = r.read()
                return json.loads(out) if out else None
            except urllib.error.HTTPError as e:
                detail = e.read().decode(errors="replace")
                if (e.code == 429 or e.code >= 500) and attempt < 3:
                    time.sleep(10 * 2 ** attempt)
                    continue
                self.abandon()
                if draft_only(detail):
                    fail("Google Play allows only draft releases for this app: it has never been published. "
                         "Publish the first release in Play Console; this script does not make drafts.")
                fail(f"{method} {url.split('?')[0]}: HTTP {e.code}\n{detail}")
            except (urllib.error.URLError, TimeoutError) as e:
                if attempt < 3:
                    time.sleep(10 * 2 ** attempt)
                    continue
                self.abandon()
                fail(f"{method} {url.split('?')[0]}: {e}")

    def abandon(self):
        """Drop an open edit so nothing half-done waits in Play Console."""
        edit, self.edit = self.edit, None
        if edit:
            try:
                req = urllib.request.Request(f"{API}/edits/{edit}", method="DELETE")
                req.add_header("Authorization", "Bearer " + self.token)
                urllib.request.urlopen(req, timeout=30).close()
            except (urllib.error.URLError, TimeoutError):
                pass


def whats_new(language):
    """store/whats-new's text for a Play language: the exact file (en-US.txt),
    else one of the same language (en-GB takes en-US.txt)."""
    exact = WHATS_NEW / f"{language}.txt"
    if exact.is_file():
        return exact
    base = language.split("-")[0].lower()
    return next((f for f in sorted(WHATS_NEW.glob("*.txt")) if f.stem.split("-")[0].lower() == base), None)


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    aab, code = Path(sys.argv[1]), sys.argv[2]
    if not aab.is_file() or aab.suffix != ".aab":
        fail(f"{aab} is not an app bundle.")
    if not code.isdigit():
        fail(f"versionCode '{code}' is not a number.")

    play = Play()
    play.edit = play.call("POST", f"{API}/edits", {})["id"]
    edits = f"{API}/edits/{play.edit}"

    languages = [entry["language"] for entry in (play.call("GET", f"{edits}/listings") or {}).get("listings", [])]
    if not languages:
        play.abandon()
        fail("the Play store listing has no languages to write What's New in.")
    notes = []
    for language in sorted(languages):
        source = whats_new(language)
        if source is None:
            play.abandon()
            fail(f"no What's New for Play's {language}: add store/whats-new/{language}.txt or one of the same language.")
        text = source.read_text().strip()
        if not text or len(text) > LIMIT:
            play.abandon()
            fail(f"store/whats-new/{source.name} must hold 1 to {LIMIT} characters (scripts/check-whats-new.sh).")
        notes.append({"language": language, "text": text})
        print(f"What's New, {language}: from store/whats-new/{source.name}")

    print(f"Uploading {aab.name} ({aab.stat().st_size} bytes)")
    uploaded = play.call("POST", f"{UPLOAD}/edits/{play.edit}/bundles?uploadType=media",
                         raw=aab.read_bytes(), content_type="application/octet-stream", timeout=600)
    if str(uploaded.get("versionCode")) != code:
        play.abandon()
        fail(f"Play read versionCode {uploaded.get('versionCode')} from the bundle, not {code}.")
    print(f"Uploaded versionCode {code}, SHA-256 {uploaded.get('sha256', '?')}")

    play.call("PUT", f"{edits}/tracks/{TRACK}", {"track": TRACK, "releases": [{
        "versionCodes": [code], "status": "completed", "releaseNotes": notes}]})
    play.call("POST", f"{edits}:commit")
    play.edit = None
    print(f"Released versionCode {code} on {TRACK} for everyone, once Google's review passes.")


if __name__ == "__main__":
    main()
