# pihome-android

Android client for [pihome-hub](https://github.com/DGPRoman/pihome-hub), the HTTP control
plane for a Raspberry Pi wired to relay-switched circuits.

It is the phone's counterpart to [pihome-hub-web](https://github.com/DGPRoman/pihome-hub-web):
the relays, what the sensors last reported, whether the hub can still reach its devices, and
the rules wiring them together — plus what a browser cannot offer, a Quick Settings tile, a
home-screen widget and launcher shortcuts. Kotlin and Jetpack Compose.

> **Status: shows and switches the house, and lets an admin invite people.** A phone joins a
> hub by opening an invitation, or an admin logs in with a password. The app then shows the
> relays as switches, what each sensor last reported and how long ago, whether the hub can
> reach its devices, and the automation rules, read every ten seconds while the screen is
> open, and an operator can tell the automation to leave a light alone. An admin adds people and hands them an invitation as a QR code or a link. A Quick
> Settings tile switches one relay without opening the app, a long press on the app's icon
> offers All lights, All off and one shortcut per relay, and a home-screen widget shows the
> relays with their switches and what the sensors last reported. Where the hub keeps a plan of
> the house, the app shows it, and an operator draws it. Releases are signed APKs; see
> [Installing](#installing).

## Installing

Each [release](https://github.com/DGPRoman/pihome-android/releases) has the app as
`pihome-<version>.apk`, and its SHA-256 beside it in `pihome-<version>.apk.sha256` and in the
release notes.

1. On the phone, open the latest release and download the APK. Android asks, once, to allow
   the browser to install apps.
2. To check the download first, compare its SHA-256 with the release's: on a computer, with
   both files in one folder, `sha256sum -c pihome-<version>.apk.sha256` says `OK`.
3. Open the APK to install it. A later release installs over an earlier one, and the phone
   stays connected.

Every release is signed with the same key, and Android installs an update only from the key the
app was installed with, so an APK from anywhere else cannot replace this one without the app
being removed first. The certificate's SHA-256 is in each release's notes;
`apksigner verify --print-certs pihome-<version>.apk` shows the one an APK carries.

A hub can also offer the APK on its join page, to a phone opening an invitation without the app:
see [The Android app](https://github.com/DGPRoman/pihome-hub#the-android-app) in the hub's README.

**Updating.** A hub keeps the latest release, fetching each one as it comes out. When the hub
has a newer version than the phone, the house screen says so, with an **Update** button: the
app downloads the APK from the hub, checks it against the SHA-256 the hub gives, and hands it
to Android, which asks before installing it (and, the first time, asks to allow this app to
install apps). A debug build offers no updates, since it is signed with another key.

## Design notes

**Two modules, split by what they need.** `:hub-client` is plain Kotlin with no Android in
it: everything that talks to the hub, tested on the JVM in seconds. `:app` is everything
Android. The client still runs inside the app, so it is compiled against the Java 17 API,
and the app's lint reads it too, against the app's own minimum Android version.

**Android 9 and later, built for Android 17.** `minSdk` 28, `targetSdk` 37.

**The same failures as the web client.** The hub client sorts every failure into the web
client's kinds — offline, timed out, refused, not the hub, and so on — so the two say the
same thing about the same fault. Reads are asked again at most twice; a write is sent once.
A POST is marked so that OkHttp cannot quietly repeat it either, because each of the hub's
POSTs, from a login to an invitation being redeemed, must not happen twice. Redirects are
never followed: the hub never sends one, so one is something else answering, such as a
captive portal.

**Checked against the hub itself.** Recorded replies prove the client matches what its
author believed the hub says. A second suite runs the same client against a real hub —
installed from its lockfile, on loopback, with throwaway keys and the mock relay backend —
through one journey: logging in, switching relays, a sensor reading firing a rule, an admin
inviting a second phone in, changing its role, disabling and deleting it. Pull requests run
it against a pinned hub commit, and once a week it runs against the hub's `main`, to notice
the two drifting apart.

**Plain `http://` only at home.** A hub on the home network is usually reached without TLS,
so Android's own block on it is lifted, and the client takes its place: it allows plain
`http://` only while every address the name resolves to is private — loopback,
RFC 1918, `100.64.0.0/10`, link-local or IPv6 unique local — checked as it connects, so a
name that starts resolving elsewhere is refused. Anything else needs `https://`.

**An invitation opens the app from the phone's camera.** An admin shows an invitation as a QR
code holding the hub's own `/join#…` link. Scanned with the phone's camera, it opens the hub's
join page, which on Android hands the invitation to this app as a `pihome://join?…` link, or
offers the app for download from the hub when it is not installed yet. Nothing goes through a
store or a third party, and the app itself has no scanner, no camera permission and no Google
Play services. An `https` App Link would skip the browser, but Android verifies those against
a public domain, which a hub at home does not have. A link can also be pasted.

**An invitation is spent once, so it is sent once.** The hub spends an
invitation on its first use, refused or not, so the app names the hub and waits for Join,
never sends one twice, and tells a refusal, an invitation that ran out and a reply that never
came apart. Before an invitation or a password is sent anywhere, the address has to answer
the hub's health check, so a typing mistake or a Wi-Fi sign-in page gets neither.

**Asking for the local network only when it is needed.** From Android 17 an app needs
permission to reach devices on the network the phone is on, and a connection made without
it hangs rather than fails. The app looks up where the hub is before it connects, explains
and asks only for an address on the local network, and when the answer was no, says so with
a way to the settings rather than reporting the hub as switched off.

**The session is checked as the app comes into view.** Each time, the app asks the hub who
the session belongs to: a refusal ends it at once, and a new role or a later expiry is kept.
Asked from the home network, that is also what renews the session. Signing out forgets the
session on the phone first and then ends it on the hub, so it never waits for a hub that is
out of reach.

**Nothing leaves the phone.** Cloud backups and device-to-device transfers are off. A new
phone joins with an invitation of its own rather than inheriting another's session. No Google
library is in the app to send anything either, and a test fails if a dependency brings one.

**One secret, encrypted by the Keystore.** The session token is stored in DataStore encrypted
with AES-GCM under a key that lives in the Android Keystore and cannot be read out of it, with
the hub's address bound to it. A token that no longer decrypts — the Keystore lost its key,
or the file was tampered with — means signed out, not a crash.

**Signed in or not is decided above the screens.** Being signed out and being signed in each
have their own back stack, and the session gate chooses between them. Losing the session
takes every signed-in screen away at once, with whatever it was polling, so nothing keeps
asking the hub with a session it has refused: the hub counts each refusal against the phone's
address.

**A switch moves when it is pressed, and only the hub moves it back.** A press shows at once
and is undone if the hub refuses it — but only while the switch still shows that press, so
an answer that arrives late cannot undo something newer. When the answer is lost rather than
a refusal, the switch stays where it was pressed and says it is not sure, because the circuit
may well have switched. A read of the relays that began before a press, or ends during one,
is dropped, so a poll can never put a switch back. Every press ends with a read of its own.

**Automation can be told to leave a light alone, and the light says so.** Each relay shows
whether the hub's rules may switch it, from the `automatic` field the hub sends with every
relay, and an operator turns that off and back on beside the switch, with
`PUT /v1/relays/{id}/automatic`. Turning it off switches the light off on the hub as well and
lasts until somebody turns it back on, with no timer, so the app asks first and says that the
light goes off; turning it back on switches nothing, and is not asked. Until then the relay is
marked beside its name, so that nobody forgets it. It is a press like the switch's: shown at
once, put back on a refusal, in doubt when the answer is lost. A viewer sees the state with
the button unavailable, and a hub too old to send the field shows nothing of it.

**Polling costs nothing when nobody is looking.** The house is read every ten seconds while
its screen is in view and not at all otherwise. The relays are read first, on their own,
because the hub counts a refused session against the phone's address: an ended session
costs one refusal, not four. A failed read leaves the last answer on screen, under a note
saying it is the last one the hub gave.

**The house as a plan, where one is drawn.** The hub keeps a plan of the house: areas in
whole cells of a grid, and relays and sensors at points on it. Where the plan has something on
it, the house screen offers it in place of the list, chosen per hub and kept on the phone; a
hub with no plan, or too old to keep one, shows the list and offers nothing else. A relay on
the plan is its own switch, at least 48dp to a finger and held for its settings, and says its
state and any timer to a screen reader as its card does. Markers that would sit on each other
are drawn apart without being moved on the plan. Whatever the plan does not place is under
it as cards, with devices and rules as in the list, so the plan never does less than the
list. A sensor pulses only for motion that arrives while the plan is open. The plan is laid
out from the top left in either layout direction: a picture of the house is not mirrored.

**The plan is drawn by hand, and saved whole.** An admin or an operator draws areas on the
grid: a tap chooses one, a drag moves it or, by its corner, resizes it, a whole cell at a
time. Every move is also a button and a screen reader action, and every change can be
undone. Relays and sensors come from a tray under the plan, tapped onto it or held and
dragged there, and go to the middle of a cell; dragged off the plan, they go back. Places of
ones the hub no longer reports are kept until somebody takes them off, which is offered only
once both lists were read. The grid grows or shrinks at its right and bottom, a column or a
row at a time, and never past an area or a place. The draft lives in the editor's memory: it
survives turning the phone, not the app being closed. A save names the revision it was drawn
over; when somebody else saved since, the editor asks whose plan stays. When the answer to a
save is lost, the plan is read back and compared rather than sent again.

**Every reading has its own age.** A sensor's "last seen" moves with any reading, so it cannot
say whether a particular one is current. Each reading is judged by its own time against the
sensor's window, and one that has no time is neither current nor stale.

**An invitation is shown once, and held only while it is.** The token the hub issues is kept in
the people screen's memory: not in the saved screen state, not on disk, and gone with the
screen. Leaving does not withdraw it, and the screen says so. The QR code is drawn on the
phone, and the link is copied marked sensitive, so Android's clipboard preview hides it. The
hub does not say when an invitation is used; the account just stops listing it. So the list
is read while the screen is open, and the invitation is marked used only by a read sent after
it was issued and answered before it ran out, which is how the web client tells used from
expired.

**A tile acts only for somebody who could act in the app.** The Quick Settings tile switches one
relay, chosen in the app. On a locked phone it asks for the phone to be unlocked first, so
whoever picks up somebody else's phone cannot open the gate with it. With no session, a
viewer's account, or no leave to reach the home network, it says so and a tap opens the app;
it sends nothing it knows would be refused or would hang. Each request gets six seconds, a
switch with no answer in that time says it is not sure, and a refused session ends it for the
whole app, as on any screen. A switch still under way when the shade closes finishes, and the
tile shows how it ended.

**A shortcut says what came of it.** A long press on the app's icon offers All lights, All off
and one shortcut per relay, which switches it to the state it is not in. All lights switches its
relays off if any of them is on, and on if all are off, writing only those not already that
way; which relays it means is chosen in the app, per hub, and until one is left out it means
every relay, those the hub gains later included. The per-relay list follows the relays each
time the app reads them, and is emptied on signing out; a viewer is offered none. A
shortcut opens a small window that says what it is doing and what the hub answered, and closes
by itself only when it worked, later for somebody who has asked Android for more time to read.
The rules are the tile's: with no session, a viewer's account or no leave to reach the network
it opens the app instead. The window is not exported, so nothing but this app and the launcher
on its behalf can start it.

**A widget gives times, not ages.** The home-screen widget shows each relay as a switch with
its state in words, and a line for each sensor. It reads the hub when it is placed, when its
refresh is tapped, and every fifteen minutes once there is a network; nothing in the background
asks more often, because the battery would pay for it. In between it takes in what the rest of
the app hears: the house screen's reads, and the switches made from the tile and the shortcuts.
Nothing redraws it as the minutes pass, so "2 minutes ago" would still be on the screen an hour
later; it says "at 14:05" instead, which stays true. The rules are the tile's, and signing out
takes the house off it.

**One product with the web client.** Colours come from the web client's design tokens, light
or dark as the system is set, and not from the wallpaper. The strings are in English and
Ukrainian, and Android lets the language be chosen for this app alone.

## Development

Android Studio (Quail 3 or later), or a JDK 17+ with an Android SDK that has platform 37 —
point `ANDROID_HOME` at it, or let Android Studio write `local.properties`.

```bash
./gradlew spotlessApply                          # format
./gradlew spotlessCheck lint test assembleDebug  # what CI checks
./gradlew installDebug                           # onto a connected phone or emulator
scripts/contract-test.sh                         # against a real hub, see below
```

The tests run on the JVM: plain unit tests, and Compose UI tests on Robolectric, so neither
CI nor a contributor needs an emulator. Lint treats warnings as errors. Commit messages
follow Conventional Commits, checked by a hook shared with the sibling repositories — see
[CONTRIBUTING.md](CONTRIBUTING.md).

The contract tests need a checkout of [pihome-hub](https://github.com/DGPRoman/pihome-hub)
beside this one, or `PIHOME_HUB_DIR` pointing at one, and Python 3.11 or later. The script
installs the hub into a virtualenv under `build/`, starts a hub of its own on a free loopback
port, runs `:hub-client:contractTest` and stops it again; nothing is read from the hub
checkout's `.env` or database.

### Releasing

A tag `vMAJOR.MINOR.PATCH` on `main` runs [release.yml](.github/workflows/release.yml): the
checks every pull request gets, a release build shrunk by R8 and signed, and a GitHub release
with the APK and its SHA-256. The version code comes from the tag, 1.2.3 being 1002003, so each
release installs over the one before it.

Merging is usually all it takes. On every push to `main`,
[auto-release.yml](.github/workflows/auto-release.yml) reads the commits since the last tag
([next-version.sh](.github/scripts/next-version.sh)): a breaking change raises the major version,
`feat` the minor, `fix` or `perf` the patch. It then tags that version and starts release.yml on
it. Anything else, docs, CI, tests, refactors and dependency bumps, waits for the next release
that has one of those. To release anyway, push a tag by hand:

```bash
git tag -a v1.0.0 -m "pihome 1.0.0" && git push origin v1.0.0
```

The signing key is in two places only: an offline backup, and the secrets of the `release`
environment, which only `v*` tags can use. It is a PKCS12 keystore holding one key under the
alias `pihome`, made once:

```bash
keytool -genkeypair -keystore pihome-release.p12 -storetype PKCS12 -alias pihome \
    -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=pihome"
base64 -w 0 pihome-release.p12 | gh secret set RELEASE_KEYSTORE --env release
gh secret set RELEASE_KEYSTORE_PASSWORD --env release
```

Without that key no release can update the app already on a phone: it would have to be removed,
and the phone joined to the hub again.

## Project layout

```
app/                           the Android application
├── build.gradle.kts           SDK levels, lint policy, dependencies, signing, the version from a tag
├── proguard-rules.pro         R8 rules of the app's own; the libraries bring theirs
└── src/
    ├── main/
    │   ├── AndroidManifest.xml
    │   ├── kotlin/io/github/dgproman/pihome/
    │   │   ├── AppGraph.kt        everything the app is made of, wired by hand
    │   │   ├── Hubs.kt            where a hub client comes from, one HTTP client for all
    │   │   ├── MainActivity.kt    the one activity
    │   │   ├── connect/           joining, logging in, invitations arriving, the local network
    │   │   ├── house/             the house as the hub reports it: polling, presses, ages
    │   │   ├── people/            accounts and invitations, for an admin, and the QR code
    │   │   ├── plan/              where things go on the house plan, as plain arithmetic, and the draft being drawn
    │   │   ├── quick/             the tile and the launcher shortcuts, and what they share with the widget
    │   │   ├── session/           the encrypted session, and the gate above the screens
    │   │   ├── widget/            the home-screen widget: what it keeps, says and draws, and its refresh
    │   │   └── ui/
    │   │       ├── PihomeApp.kt   signed out or in, each with its own back stack
    │   │       ├── connect/       what the connecting screens share
    │   │       ├── house/         relays, sensors, devices and rules on screen
    │   │       ├── people/        accounts, adding a person, and the invitation on screen
    │   │       ├── plan/          the house plan on screen: areas and markers, the editor's canvas and tray
    │   │       ├── screens/       one file per screen
    │   │       └── theme/         colours from the web client's tokens
    │   └── res/                   strings in two languages, icons, backup rules
    └── test/                      Robolectric and Compose tests
hub-client/                    plain Kotlin: everything that talks to the hub
└── src/
    ├── main/kotlin/io/github/dgproman/pihome/hub/
    │   ├── Hub.kt             every call the app makes, as an interface
    │   ├── HubClient.kt       the same over HTTP, one call per route
    │   ├── Transport.kt       timeouts, headers, status codes, sent-once writes
    │   ├── HubAddress.kt      what may be typed in as a hub, and the http rule
    │   ├── HomeNetwork.kt     which addresses count as home, and need the permission
    │   ├── InvitationLink.kt  /join#token links, and the pihome://join links the join page sends
    │   └── Session.kt, House.kt, Plan.kt, Accounts.kt   what the hub answers
    ├── test/                  against recorded replies
    └── contractTest/          against a running hub, and the house it is started with
scripts/contract-test.sh       starts that hub and runs them
gradle/libs.versions.toml      every dependency version, exact
.githooks/commit-msg           the commit rule
```

## Roadmap

| Phase | Scope                                                       | Issue       | Status      |
| ----- | ----------------------------------------------------------- | ----------- | ----------- |
| 1     | Build, checks and CI                                        | #1          | ✅ done      |
| 2     | Hub client, tested against recorded replies and a real hub  | #2, #3      | ✅ done      |
| 3     | App shell: theme, navigation, session storage               | #4          | ✅ done      |
| 4     | Connecting: invitation, password, local-network permission  | #5          | ✅ done      |
| 5     | The house: relays, sensors, devices, rules                  | #6          | ✅ done      |
| 6     | People and invitations, for an admin                        | #7          | ✅ done      |
| 7     | Quick Settings tile, home-screen widget, launcher shortcuts | #8, #9, #10 | ✅ done      |
| 8     | Signed releases                                             | #11         | ✅ done      |
| 9     | The house as a plan, and drawing it                         |             | ✅ done      |

## License

[MIT](LICENSE)
