#!/usr/bin/env python3
"""Send an uploaded build to App Review as the App Store version.

    appstore-submit.py <version> <build>

Run after release.sh, with the same App Store Connect key (ASC_KEY_ID,
ASC_ISSUER_ID, ASC_KEY_PATH) and the same helpers (testflight-pilot.py). It
waits until Apple has processed the build, finds or creates the iOS App
Store version <version> (it must be editable), attaches the build, sets it to
release itself once approved, writes What's New in every language the
version has from store/whats-new/ at the repository's root, and submits it
for review. A language with no text stops it before anything is written. A
version already waiting for review with this build counts as done.
"""

import importlib.util
import re
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
_spec = importlib.util.spec_from_file_location("testflight_pilot", HERE / "testflight-pilot.py")
pilot = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(pilot)
call, fail, one = pilot.call, pilot.fail, pilot.one

WHATS_NEW = HERE.parent.parent / "store" / "whats-new"
# appVersionState values in which the version, its build and texts can change.
EDITABLE = ("PREPARE_FOR_SUBMISSION", "DEVELOPER_REJECTED", "REJECTED", "METADATA_REJECTED", "INVALID_BINARY")
IN_REVIEW = ("WAITING_FOR_REVIEW", "IN_REVIEW")
# reviewSubmission states that may still take items.
OPEN_SUBMISSION = ("READY_FOR_REVIEW",)


def whats_new(locale):
    """store/whats-new's text for a store locale: the exact file (en-US.txt),
    else one of the same language (sv takes sv-SE.txt, en-GB en-US.txt)."""
    exact = WHATS_NEW / f"{locale}.txt"
    if exact.is_file():
        return exact
    language = locale.split("-")[0].lower()
    return next((f for f in sorted(WHATS_NEW.glob("*.txt")) if f.stem.split("-")[0].lower() == language), None)


def state_of(version):
    attributes = version["attributes"]
    return attributes.get("appVersionState") or attributes.get("appStoreState")


def find_or_create_version(app_id, version):
    rows = call("GET", f"/apps/{app_id}/appStoreVersions", query={
        "filter[platform]": "IOS", "limit": "200",
        "fields[appStoreVersions]": "versionString,appVersionState,appStoreState,platform",
    })["data"]
    mine = [r for r in rows if r["attributes"]["versionString"] == version]
    if mine:
        return one(mine, f"App Store version {version}")
    other = [r for r in rows if state_of(r) in EDITABLE]
    if other:
        o = other[0]
        fail(f"App Store Connect already has version {o['attributes']['versionString']} in {state_of(o)}, and only one "
             f"version can be edited at a time. Set MARKETING_VERSION to it, or remove it in App Store Connect.")
    created = call("POST", "/appStoreVersions", {"data": {
        "type": "appStoreVersions",
        "attributes": {"platform": "IOS", "versionString": version, "releaseType": "MANUAL"},
        "relationships": {"app": {"data": {"type": "apps", "id": app_id}}}}})["data"]
    print(f"Created App Store version {version}")
    return created


def attached_build(version_id):
    data = call("GET", f"/appStoreVersions/{version_id}/relationships/build")["data"]
    return data["id"] if data else None


def submit(app_id, version_id):
    """Add the version to an open review submission, or a new one, and submit it."""
    open_ = call("GET", "/reviewSubmissions", query={
        "filter[app]": app_id, "filter[platform]": "IOS", "filter[state]": ",".join(OPEN_SUBMISSION)})["data"]
    if open_:
        submission = open_[0]
        print(f"Using the open review submission {submission['id']}")
    else:
        submission = call("POST", "/reviewSubmissions", {"data": {
            "type": "reviewSubmissions",
            "attributes": {"platform": "IOS"},
            "relationships": {"app": {"data": {"type": "apps", "id": app_id}}}}})["data"]
    items = call("GET", f"/reviewSubmissions/{submission['id']}/items", query={"include": "appStoreVersion"})["data"]
    def item_version(item):
        rel = (item.get("relationships") or {}).get("appStoreVersion") or {}
        return (rel.get("data") or {}).get("id")

    if version_id not in {item_version(i) for i in items}:
        call("POST", "/reviewSubmissionItems", {"data": {
            "type": "reviewSubmissionItems",
            "relationships": {
                "reviewSubmission": {"data": {"type": "reviewSubmissions", "id": submission["id"]}},
                "appStoreVersion": {"data": {"type": "appStoreVersions", "id": version_id}}}}})
    done = call("PATCH", f"/reviewSubmissions/{submission['id']}", {"data": {
        "type": "reviewSubmissions", "id": submission["id"], "attributes": {"submitted": True}}})["data"]
    return done["attributes"].get("state")


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    version, build = sys.argv[1:3]
    if not re.fullmatch(r"[0-9]+(\.[0-9]+){0,2}", version) or not re.fullmatch(r"[0-9]+(\.[0-9]+)?", build):
        fail(f"'{version}' ({build}) is not a version and build App Store Connect uses.")

    app_id = one(call("GET", "/apps", query={"filter[bundleId]": pilot.BUNDLE_ID})["data"], f"app {pilot.BUNDLE_ID}")["id"]
    build_id = pilot.processed_build(app_id, version, build)

    v = find_or_create_version(app_id, version)
    version_id, state = v["id"], state_of(v)
    if state in IN_REVIEW and attached_build(version_id) == build_id:
        print(f"App Store {version} ({build}) is already {state}; nothing to do.")
        return
    if state not in EDITABLE:
        fail(f"App Store version {version} is {state}, so it cannot take build {build}. "
             f"{'Cancel the review in App Store Connect first.' if state in IN_REVIEW else 'Raise MARKETING_VERSION for a new version.'}")

    # Every language's text before any write, so a gap changes nothing.
    localizations = call("GET", f"/appStoreVersions/{version_id}/appStoreVersionLocalizations", query={"limit": "200"})["data"]
    if not localizations:
        fail(f"App Store version {version} has no languages to write What's New in.")
    texts = {}
    for loc in localizations:
        locale = loc["attributes"]["locale"]
        source = whats_new(locale)
        if source is None:
            fail(f"No What's New for the App Store's {locale}: add store/whats-new/{locale}.txt "
                 f"or one of the same language.")
        texts[loc["id"]] = (locale, source.name, source.read_text().strip())

    call("PATCH", f"/appStoreVersions/{version_id}/relationships/build", {"data": {"type": "builds", "id": build_id}})
    call("PATCH", f"/appStoreVersions/{version_id}", {"data": {
        "type": "appStoreVersions", "id": version_id, "attributes": {"releaseType": "MANUAL"}}})
    print(f"App Store {version}: build {build}, released by hand once approved (App Store Connect, Release This Version)")

    for loc_id, (locale, name, text) in texts.items():
        call("PATCH", f"/appStoreVersionLocalizations/{loc_id}", {"data": {
            "type": "appStoreVersionLocalizations", "id": loc_id, "attributes": {"whatsNew": text}}})
        print(f"What's New, {locale}: from store/whats-new/{name}")

    print(f"Submitted for App Review: {submit(app_id, version_id)}")


if __name__ == "__main__":
    main()
