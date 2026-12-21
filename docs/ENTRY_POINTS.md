# Inbound droidcommand-AI companion entry points

This is the inbound direction: a fleet app starts
`ai.droidcommand.action.COMPANION_ASSIST` (or, for Victorious File Manager,
`ai.droidcommand.action.CODE_ASSIST` in PR #255) and this app owns the
model, keys, and network.

Contract (COMPANION_ASSIST v1):

- Exported Activity, `DEFAULT` category, `startActivityForResult`.
- Request extra `ai.droidcommand.extra.REQUEST_JSON`: `v`, `task`
  (`assist`, `pair` or `models`), `prompt` (max 60 000 chars; required for
  `assist`), optional `context`, `instruction`, `capability`,
  `destructive`, `pairing` (see `docs/PASSWORD_PAIRING.md`).
- Result extra `ai.droidcommand.extra.RESULT_JSON` with `RESULT_OK`:
  `{v:1, ok:true, text}` or `{v:1, ok:false, error}`.
- `RESULT_CANCELED` on deny, missing/mismatched caller, excluded app,
  pending-refused cert (unless a password-pairing TOFU link already
  exists, or pairing is ON and the owner confirms), or bad input.
- Consent is a real Allow/Deny tap. The model is never called before
  Allow. Never auto-approves. Never runs tools or `remote.command`.
- A `destructive: true` flag is **confirmation_required** (the Allow
  tap). It does not execute a destructive action.
- External control stays OFF by default. This path does not turn on
  outbound fleet command.

### Models contract (still v1, all additions optional)

Same transport as above: action `ai.droidcommand.action.COMPANION_ASSIST`,
request extra `ai.droidcommand.extra.REQUEST_JSON`, result extra
`ai.droidcommand.extra.RESULT_JSON`. Same caller package + cert gate, same
Allow/Deny tap, text only, one request per `startActivityForResult`.
Callers that never use the new parts are unchanged.

1. **List models** — request `{"v":1,"task":"models"}` (no prompt). Reply
   `{"v":1,"ok":true,"models":[{"id","label","provider"}],"default_id":"..."}`.
   - Built from what is configured: each imported on-device model, and each
     cloud provider that has a key stored (one model per provider: the one the
     owner picked, else the catalog suggestion).
   - Ids: `local:<importedModelId>` and `<providerId>:<model>`
     (e.g. `openai:gpt-4o-mini`). Treat ids as opaque; match them exactly.
   - `provider` is `local` or the provider id. Keys, endpoints and tokens are
     never included.
   - `default_id` is the model a request with no `model` would use. It is
     omitted when that model is not in the list (no key stored) or when the
     owner's routed inference policy decides.
2. **Pick a model** — an `assist` request may add `"model":"<id>"`.
   - Omitted (or JSON null): the existing default path runs, unchanged.
   - Not in the list (including `""`):
     `{"v":1,"ok":false,"error":"unknown_model","models_hint":"call task models"}`.
     There is no fallback to another model.
   - Under a routed inference policy a named model is refused with
     `{"v":1,"ok":false,"error":"model_selection_disabled_by_policy"}` so the
     policy is never bypassed.
3. **Which model answered** — a successful `assist` reply may include
   `"model_used":"<id>"` (omitted under a routed policy).

Caller identity is `getCallingPackage()` / `getCallingActivity()`.
Package **and** signing cert are checked with
`NodeSignatureGuard` / `NodeSignatureVerifier` against
`KnownNodeSigningCatalog` / `KnownFleet`. There is **no second cert
list**. Missing identity, unknown package, excluded app, undocumented
or unenforced cert, and cert mismatch all fail closed.

Code: `core-security.InboundEntryPointCatalog` /
`CompanionAssist`. Android shell:
`CompanionAssistActivity`.

Depends on PR #255 (File-Manager CODE_ASSIST) only as the pattern.
This catalogue generalizes that PR's caller allow-list
(`callerIdentities("code-assist")`) so #255 can rebase onto it.

[Certain] JVM-tested. [Certain] no Android SDK / device / emulator in
the session that wrote this. [Likely] the Activity would behave like
CODE_ASSIST on a device once Allow is tapped.

## Included (14)

rootforge-os, VictorGPS, and Victorious Keyboard are **later additions
— Victorious to confirm**.

| App | Package id | Cert status | Capability |
|---|---|---|---|
| VictorSuite | `com.termux` (live default; pending `com.victorious.suite` is not an inbound caller) | **enforced** (debug + VictorSuite-own release from `KnownNodeSigningCatalog`) | `companion.assist.victorsuite` |
| VictorSMS | `com.victorious.sms` | **pending-refused** — debug SHA-256 is documented but unenforced (`VICTOR_SMS_DEBUG_SHA256_UNENFORCED`); inbound must not use it | `companion.assist.victorsms` |
| VictorCam | `com.victorious.cam` | **pending-refused** — no catalogued fingerprint | `companion.assist.victorcam` |
| VictorTrade | `com.victorious.trade` | **pending-refused** — no public repo and no KnownFleet row. Package id is Victorious-specified in the inbound-entry-points request **[Guessing]** | `companion.assist.victortrade` |
| VictorTaskbar | `com.victorious.taskbar` | **pending-refused** — no catalogued fingerprint (README-only scaffold) | `companion.assist.victortaskbar` |
| VictorLaunch | `com.victorious.launch` | **enforced** (`VICTOR_LAUNCH_DEBUG_SHA256`) | `companion.assist.victorlaunch` |
| Victorious Browser | `com.victorious.browser` | **enforced** (`VICTORIOUS_BROWSER_DEBUG_SHA256`) | `companion.assist.browser` |
| Victorious Mesh | `com.victorious.mesh` | **enforced** (debug + own release) | `companion.assist.mesh` |
| VictorMango | `com.victorious.mango` | **pending-refused** — fleet-manifest `pinnedCertSha256` is empty | `companion.assist.victormango` |
| VictorSpoof | `com.victorious.spoof` | **pending-refused** — KnownFleet certs TBD | `companion.assist.victorspoof` |
| rootforge-os | `ai.rootforge.os.debug` **enforced**; `ai.rootforge.os` **pending-refused** (no release pin) | mixed — see packages | `companion.assist.rootforge` |
| VictorGPS | `com.victorious.gps` | **pending-refused** — debug keystore exists in their repo; SHA-256 is **not** catalogued here and was not invented | `companion.assist.victorgps` |
| Victorious Keyboard | `com.victorious.keyboard` / `.debug` | **enforced** (`KEYBOARD_DEBUG_SHA256`). `.bench` is not a caller | `companion.assist.keyboard` |
| VictorBots | `com.victorious.bots` | **pending-refused** until the owner pairs the installed signer | `companion.assist.victorbots` |

### Connect VictorBots

Install VictorBots and a DroidCommand build that includes this catalogue entry on the same device.
In DroidCommand Settings, open **Password pairing**, save a password and enable **Allow password pairing**.
Send a chat request from VictorBots. In DroidCommand, verify the caller is VictorBots, enter the pairing password
and tap **Allow**. Subsequent requests still require **Allow**. A changed signer requires revoking and re-pairing
the install. DroidCommand uses its configured chat model and returns text.

Keyboard never forwards typed text or keystrokes. VictorSpoof assist
never places a call. No inbound path runs wipe / power-off / lock /
flash / bootloader.

## Excluded (must not be controllable by droidcommand-AI)

| App | Package id | Reason |
|---|---|---|
| VictoryPed | `com.victorious.victoryped` | Social / pedigree. Private. fleet-manifest ROADMAP class SOCIAL. Not a remote-control fleet member. |
| VictorLink64 | `org.victoriousframework.victorlink64` | Game emulator. fleet-manifest `NOT_IN_FLEET_REMOTE`. Explicitly out of the fleet index. |
| MatchVictorious | `com.victorious.match` | Dating import hub. fleet-manifest ROADMAP class SOCIAL. |
| VictorOps Zombies | `com.victorious.zombie` | Game. fleet-manifest `NOT_IN_FLEET_REMOTE`. |

`InboundEntryPointTest` refuses all four even when a cert is supplied.

Hub `<queries>` names every included inbound package (Fleet-screen
rows plus cam / trade / taskbar / mango / gps / bots). The four excluded
packages are **not** listed. Inbound callers do not need our
`<queries>` to start `COMPANION_ASSIST`; the entries exist so
Android 11+ PackageManager can see those packages if the hub later
probes them. This is not a second inbound allow-list.

## Pattern row (outside the 14 COMPANION_ASSIST callers)

| App | Package id | Cert status | Capability |
|---|---|---|---|
| Victorious File Manager CODE_ASSIST (PR #255) | `ai.victorious.filemanager` / `.debug` | inbound **enforced** via `FILE_MANAGER_DEBUG_UNSTABLE_CI_SECRETS`; outbound Messenger stays fail-open | `code-assist` |

## TODOs (do not invent fingerprints)

- VictorSMS: enforce `VICTOR_SMS_DEBUG_SHA256_UNENFORCED` only after the scaffold merges; then pin RELEASE.
- VictorCam: pin debug + release in `KnownNodeSigningCatalog` when Victorious publishes them.
- VictorTrade: confirm `applicationId` from a public repo; then pin debug + release.
- VictorTaskbar: pin debug + release when an APK ships.
- VictorMango: pin debug + release (`apps.yml` pin list is empty).
- VictorSpoof: pin debug + release (KnownFleet list is empty).
- rootforge-os: pin `ai.rootforge.os` RELEASE. Debug is already catalogued.
- VictorGPS: catalog the debug SHA-256 from their committed keystore (do not invent); then pin RELEASE.
- Keyboard: pin RELEASE. `.bench` stays off the inbound list.
- VictorSuite: pin `com.victorious.suite` after PR #51 merges. Live inbound stays `com.termux`.
- VictorLaunch / Browser: pin own-key RELEASE when published.
- File-Manager CODE_ASSIST (#255): pin RELEASE when one exists.

## Honesty

- [Certain] package ids for every included app except VictorTrade were
  read from `KnownFleet` and/or the app's own `applicationId` /
  fleet-manifest ROADMAP.
- [Guessing] VictorTrade `com.victorious.trade` — named in the request;
  no public `Victorious93` repo and no KnownFleet row on 2026-10-28.
- [Certain] no signing cert was invented. Unenforced / undocumented
  certs fail closed.
- [Certain] no device or emulator ran this Activity.
