# FTW native apps licensing

This version uses GNU AGPL v3 only, with two narrow additional permissions in
[LICENSE](LICENSE): the Energyplan combination permission and the app store
distribution permission. [NOTICE](NOTICE) preserves prior Apache
rights and attribution. Third-party files retain their own licenses.

## Use and redistribution

You may inspect, run, modify and sell the AGPL-covered software. When you
convey a covered work, provide its Corresponding Source under the AGPL.
When you modify it and let users interact with it remotely over a network,
offer those users that version's Corresponding Source at no charge as section
13 requires. A separate program does not become AGPL merely by sharing a
distribution or communicating over an API; the actual combination matters.
These paragraphs explain the license; LICENSE contains the binding terms.

Sourceful Labs AB may also offer the apps on other terms, for example to a
partner who wants its own app without the AGPL's conditions. Those terms
cover the code Sourceful holds the rights to: its own, and the contributions
of those who signed the earlier contributor agreement in
[licenses/CLA-1.0.md](licenses/CLA-1.0.md). Any other outside contribution
comes under the license of the files it changes, and Sourceful offers it
under that license alone. Such a contract must identify the software
and rights covered. It does not replace third-party licenses or change
earlier grants.

## Energyplan

Energyplan's proprietary binaries have a separate license. The permission in
LICENSE allows the specified combination without requiring Energyplan source;
it does not license the binary or extend that exception to other closed code.
The binary license bundled with the exact worker governs its use. New workers
under the Energyplan Home Use Binary License allow private household use with
FTW and free, noncommercial redistribution for that use. Commercial use,
bundling, resale and services require a separate Sourceful license. Earlier
workers keep their earlier grants. None of these restrictions apply to FTW's
AGPL-covered code when used without those restricted binaries.

## Source for a distributed version

The source repository is https://github.com/srcfl/ftw-app.
Use the running build's commit or release tag, not the moving default branch,
to obtain matching source. Download an archive from that revision's Code menu,
or clone the repository and check out the revision. Include build and install
scripts, dependency lockfiles, license notices and any required installation
information. FTW Core's driver pin identifies its separately supplied driver
source and that snapshot's license; the bundled driver scripts are also source
code. An older pinned snapshot retains its earlier license.

Distributors must publish all their changes and any additional source needed
to meet the license, keep the source available for the required period, and
update source links to their own matching source. An upstream link alone is
not a source offer for a modified fork or an uncommitted build. For consumer
devices, meet AGPL section 6's Installation Information requirements where
they apply. Publishing source does not require publishing user data, secrets
or Energyplan source covered by the combination permission.

The Android asset bundle and iOS resources include LICENSE, NOTICE and
LICENSING.md from this source tree.

## Native builds and stores

For a clean official build, set `FTW_SOURCE_REVISION` to the full published
commit; both release scripts do. This pins the in-app source and license
links in About FTW. Without it the build asks Git, and a tree with changes,
or no Git at all, is a local build whose links go to the repository. An
extracted source archive builds without Git; pass its published revision to
retain the exact links. Forks must change these links to their own
corresponding source (`Origin.sourceURL` and `Origin.SOURCE_URL`).

App stores attach their own terms to each copy. The app store distribution
permission in LICENSE lets you convey FTW through a store such as the App
Store, TestFlight or Google Play despite those terms. Offer the exact
version's Corresponding Source outside the store, make the license and the
source offer reachable in the app, and add no restrictions of your own.
Recipients must be able to build that source and install it on their own
device with the platform's standard developer tools; your signing keys and
store accounts stay yours.

The same permission lets the Android build ship the platform's own client
libraries that its services need, such as Google Play services and googleid
for passkeys, under their own terms; THIRD-PARTY-NOTICES.txt names them.
Their source is not part of the Corresponding Source.

The permission covers code whose rights holders granted it. Every
contribution to this repository comes with it, as CONTRIBUTING.md says.
Third-party code keeps its own terms, so check that each dependency allows
store distribution before you add it.

## License history

From 10 November to 7 December 2026 new builds used the Sourceful FTW
Client License (licenses/PRIOR-CLIENT-LICENSE.txt), apart from a few hours
under the AGPL on 5 December. Sourceful holds the rights to the code added
in that time, its own or under licenses/CLA-1.0.md, and offers it under the
AGPL terms
above as well; see NOTICE. The frozen archive
https://github.com/srcfl/ftw-app-source-archive keeps the history up to
`965c3b6644de9c91ffc9762ad91cad5cc856a9bd` with its original notices. This
repository has the same history and everything since.
