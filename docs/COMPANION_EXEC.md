# COMPANION_EXEC v1 — inbound execution contract for paired fleet apps

Added 2026-11-14 on branch `feature/companion-exec-contract`. **Status: ON DISK, UNVERIFIED — written with unit tests (`CompanionExecTest`) but NOT compiled or run (dependency
resolution was blocked in the authoring session). The Android shell (`CompanionExecActivity`) is likewise unbuilt.**

`COMPANION_ASSIST` stays text-only: it never runs a tool. This is a **separate, versioned contract** for the
one case a fleet app needs real work done on the phone (first consumer: VictorBots 0.2.0, see
`Victorious93/VictorBots` `ARCHITECTURE.md`). It adds no root, accessibility or shell path: it calls the
existing `ToolRunner` (`SecureToolExecutor`: policy enforcer, approval prompt, grants, audit log).

## Wire contract

Action `ai.droidcommand.action.COMPANION_EXEC`, exported Activity, `startActivityForResult`, request in
`ai.droidcommand.extra.REQUEST_JSON`, result in `ai.droidcommand.extra.RESULT_JSON` with `RESULT_OK`.
`RESULT_CANCELED` only when the caller is not allowed at all (missing identity, excluded app, unpaired,
wrong cert).

| `task` | Request fields (all with `"v":1`) | UI | Result |
|---|---|---|---|
| `discover` | `request_id` | none | `{v,ok:true,contract,capabilities:[{id,description,risk,args}],expires_max_ms,tiers?}` |
| `execute` | `request_id`, `capability`, `args` (strings/numbers, ≤8), `expires_at` (epoch ms, ≤5 min ahead), `reason` | **Allow / Deny screen** | a receipt (below) |
| `receipt` | `request_id` | none | the stored receipt, or `{ok:true,known:false}` |

Receipt: `{v:1, ok:true, known:true, request_id, capability, outcome, detail, output, finished_at, audit_note}`,
`outcome` ∈ `executed | denied | failed | expired | refused | requires_confirm`. `executed` is produced only from a
`ToolResult.Success` of the real tool; `output` is capped at 20,000 characters (raised so a `browser.page.read`
payload at `maxChars` 16384 still fits with untrusted-content framing). A `requires_confirm` receipt also carries
`requires_confirm: true` and `confirm: {confirmId, op, tabId, url, summary, expiresAtMs}` copied from the node's
result. This layer never invents a `confirmId` and never retries the mutation as if the owner had approved it.

### Optional `tiers` in `discover` (added 2026-12-22, additive to v1)

A `discover` reply may carry `"tiers":{"shizuku":"available|unavailable","root":"available|unavailable"}`.
It says what this build of droidcommand-AI could run at each privileged tier right now. It is display
information for the caller (VictorBots shows it under More → Capability tiers); it grants nothing, adds no
capability to `ExecCatalog.DEFAULT`, and every `execute` still needs the owner's Allow tap. Requests,
receipts and the contract version are unchanged.

* **shizuku** is `available` only when the Shizuku/Sui binder is alive **and** droidcommand-AI already holds
  the Shizuku permission (`ShizukuState.GRANTED`). Running but not granted reads `unavailable`.
* **root** is always `unavailable` in this build: the app's root tool is bound to `NullRootExecutor`
  (every root run is refused) and no COMPANION_EXEC capability needs root.
* Producing the report only reads state. It never spawns `su`, never requests the Shizuku permission and
  shows no UI, because `discover` is answered silently. If reading it fails, `tiers` is left out and
  `discover` still answers; a build without the report (`ExecBroker(tiers = null)`) leaves it out too, which
  a caller reads as both tiers unavailable.

### Read-only Shizuku diagnostics (added 2026-12-22)

Victorious's pick (22 December 2026): the first privileged phone actions a fleet app can ask for are read-only
diagnostics, run by droidcommand-AI's own Shizuku user service, then installing an APK, then changing runtime app
permissions, each as its own named capability. All three steps are built.

| Capability | Tool | Risk | Args | Status |
|---|---|---|---|---|
| `shizuku.device.state` | `shizuku_read_device_state` | `READ_ONLY` | none | built (JVM-tested; never run on a phone) |
| `shizuku.package.info` | `shizuku_read_package_info` | `READ_ONLY` | `package` | built (JVM-tested; never run on a phone) |
| `shizuku.crash.lines` | `shizuku_read_crash_lines` | `READ_ONLY` | `package` | built (JVM-tested; never run on a phone) |
| `shizuku.apk.install` | `shizuku_install_apk` | `REVERSIBLE` | `package`, `sha256` | built (JVM-tested; never run on a phone) |
| `shizuku.permission.grant` | `shizuku_grant_runtime_permission` | `REVERSIBLE` | `package`, `permission` | built (JVM-tested; never run on a phone) |
| `shizuku.permission.revoke` | `shizuku_revoke_runtime_permission` | `REVERSIBLE` | `package`, `permission` | built (JVM-tested; never run on a phone) |

* `shizuku.package.info` runs `dumpsys package <name>` in the Shizuku user service after the name passes
  `PrivilegedNames.isSafeAndroidName`, and returns only these lines from the package's own block
  (`PackageInfoSummary`): `package=`, `versionCode=` (with `minSdk`/`targetSdk`), `versionName=`,
  `firstInstallTime=`, `lastUpdateTime=`, `installerPackageName=`, and per user `installed`, `hidden`,
  `suspended`, `stopped`, `enabled`. Permissions, signatures, file paths and component tables are left out, so
  the earlier plan's "granted permissions" is not part of this capability. A package that is not installed gives
  `failed` with "is not installed". The dump may read up to 1 MiB inside the user service; only the summary
  leaves it.
* `shizuku.crash.lines` runs `logcat -b crash -d` in the Shizuku user service after the name check and returns
  `CrashLogSummary`: `package=`, `crashes=<n>`, then for at most the last 3 Java crashes of that package (its
  own process or `<package>:<name>` processes) a `--- <time>` line and at most 40 `AndroidRuntime` lines, each cut
  at 300 characters. Other apps' crashes, other tags and native crash (tombstone) lines are not returned. No
  crashes is a success with `crashes=0`. Crash messages can contain the app's own data, which is why the owner sees
  the request before it runs.
* `shizuku.apk.install` installs an APK only when every one of these holds:
  1. The request names `package` and `sha256` (64 lower-case hex). The caller never names a file: `apk_path` is an
     internal input (`ExecCapability.internalInputs`), so a request that sends it is refused in `prepare`.
  2. On the consent screen the owner taps **Pick the APK** and chooses a file with Android's file picker. DroidCommand
     copies it into its own staging folder (`noBackupFilesDir/exec-apk`) while hashing it (`ExecApkStaging`), and Allow
     stays off unless the copy's SHA-256 equals the request and Android reads the copy's package name as the requested one.
  3. The owner taps **Allow**. `SecureToolExecutor` then asks again, because the tool is `SENSITIVE`.
  4. The tool reads only a regular file directly inside that staging folder, and only for a remote (COMPANION_EXEC) caller:
     its `requiredInitiator` is `REMOTE`, so a local planner or helper bot cannot reach it.
  5. In the Shizuku user service, `PrivilegedProcessRunner.installApk` copies the file again from the app's file descriptor
     into `/data/local/tmp`, re-checks size (at most 512 MiB), the ZIP header and the SHA-256, runs `pm install <copy>`,
     and always deletes the copy. A mismatch installs nothing.

  The staging folder is emptied when the consent screen opens and when it ends. A request expires in at most 2 minutes, so
  the APK has to be on the phone already (for example in Downloads). How it gets there is not part of this capability.
  Android still refuses an update signed by a different key than the installed app.
* `shizuku.permission.grant` and `shizuku.permission.revoke` run `pm grant` or `pm revoke <package> <permission>` in the
  Shizuku user service. The permission must be one of the runtime ("dangerous") permissions Android itself shows an Allow
  dialog for (`RuntimePermissions.ALLOWED` in core-shizuku: camera, microphone, location, contacts, calendar, phone, call log,
  SMS, sensors, activity recognition, storage and media, notifications, nearby devices). Anything else is refused before the
  shell runs, including `pm grant`'s "development" permissions such as `WRITE_SECURE_SETTINGS`, `READ_LOGS` and `DUMP`, which
  stay a one-time `adb` step for the owner. Any argument other than `package` and `permission` is refused in `prepare`.
  Android stops an app when one of its permissions is revoked. Neither capability reaches the older, unrestricted
  `shizuku_pm_grant` tool. User service version 4 → 5 (AIDL op 7, `pmRevoke`).
* Each capability maps to a fixed-purpose tool; no capability reaches `run_shizuku_command` or `shizuku_pm_grant` (`ExecShizukuCatalogTest` in `:app`).
* The Shizuku tools are `SENSITIVE`, so `SecureToolExecutor` asks the owner again after the COMPANION_EXEC Allow tap.
* With Shizuku not running or not granted the tool fails and the receipt is `failed`; nothing else runs. The `tiers`
  report above tells the caller beforehand whether Shizuku is usable.

## Security properties (each has a unit test)

* **Caller identity**: `CompanionAssist.verifyCaller` (same catalogue, same password-pairing trust). The
  caller must already be `Allowed` (paired); this contract never starts pairing. No second cert list.
* **Capability discovery**: only `ExecCatalog.DEFAULT`. v1 offers `device.apps.list` (read-only, no args),
  the eight Victorious Browser page ops below, and the read-only Shizuku diagnostics in the next section. The caller cannot name a tool or pass a command; extra args
  outside each capability's `allowedArgs` are refused before consent.
* **Victorious Browser (frozen bridge `1cd781ba`, Step 3 / VictorBots via ActionGate):**
  * Read / navigate (`risk: READ_ONLY`, node `requiresConfirm: false`):
    * `browser.tab.list` → `browser_tab_list`. Args: `limit` (optional, 1..50). Result: `{attached, count, activeTabId, tabs:[{tabId,title,url,active,isPrivate,redacted,loading,canGoBack,canGoForward}]}`.
    * `browser.page.read` → `browser_page_read`. Args: `tabId`, `maxChars` (256..16384), `maxElements` (1..200). Result is framed as untrusted data: tool output starts with `UNTRUSTED_PAGE_CONTENT` plus `contentNotice`, and JSON always has `untrustedContent: true`. Page text is never treated as instructions.
    * `browser.page.navigate` → `browser_page_navigate`. Args: `url` (http/https required), `tabId`. Result: `{tabId, url, status:"navigated"}`.
    * `browser.page.scroll` → `browser_page_scroll`. Args: `direction` (`up|down|top|bottom`) and/or `deltaY` (-4000..4000), `tabId`. Result: `{tabId, scrolled:true, scrollY}`.
    * `browser.page.back` → `browser_page_back`. Args: `tabId`. Result: `{tabId, navigatedBack, canGoBack}`.
  * Interactive mutations (`risk: REVERSIBLE`, node `requiresConfirm: true`, never auto-confirmed):
    * `browser.page.click` → `browser_page_click`. Args: `ref` (`el-<n>`), `tabId`, `confirmId`.
    * `browser.page.type` → `browser_page_type`. Args: `ref`, `text` (max 2000), `clear`, `tabId`, `confirmId`.
    * `browser.page.submit` → `browser_page_submit`. Args: `ref`, `tabId`, `confirmId`.
  * **`requires_confirm` (VictorBots Step 3):** execute click/type/submit **without** `confirmId`. After the owner taps Allow in droidcommand-AI, Victorious Browser returns `ok:false`, `error.category: requires_confirm`, and `result: {confirmId, op, tabId, url, summary, expiresAtMs}` while showing Approve/Reject there. COMPANION_EXEC records `outcome: requires_confirm` (not `executed`). After the owner Approves in the browser, **retry the exact same op + params with that `confirmId` and a new `request_id`** (receipts are keyed by `(caller, request_id)`; reusing the first id returns the stored `requires_confirm` receipt and never runs again). `confirmId` is single-use, 120s TTL, SHA-256 bound on the node. This app never auto-confirms and never bypasses that dialog.
  * Tools are `Initiator.REMOTE` only (Chat cannot click pages). Pairing + cert pin stay fail-closed; unpaired calls never leave this app. No new Chat / `AssistantCapability` switch: restore cannot turn this on. `externalControlEnabled` stays default OFF on the node.
* **Request ids and idempotency**: receipts are keyed by (caller, `request_id`). A repeated `execute` returns
  the stored receipt and never runs again; a stale consent object cannot trigger a second run. Receipts are
  per caller (another caller cannot read them).
* **Scoped authorization / approval**: the owner's Allow tap in *this* app, for *that* capability and
  arguments, for *that* request. No standing grants. The caller has no way to approve. The `ToolRunner`
  may additionally require its own approval for riskier tools.
* **Expiry**: `expires_at` is mandatory and capped at 5 minutes. Expiry while waiting records `expired` and
  nothing runs; a late Allow cannot revive it.
* **Cancellation semantics**: before the tap, Deny/back records `denied`. Once a tool has started it is
  short and bounded and is not cancellable by the caller; the receipt states what really happened. A caller
  that lost the reply (process death) asks `receipt` and must **not** resend as a new request id unless
  the receipt says `known:false`.
* **Audit**: approvals, denials, expiries and refusals are written to the existing `AuditLog`
  (`APPROVAL_APPROVED/DENIED/TIMED_OUT`, `ACCESS_DENIED`). Receipts persist in `exec-receipts.jsonl`
  (bounded; when full it refuses rather than dropping evidence).
* **Excluded apps** stay excluded (`InboundEntryPointCatalog.isExcluded` is checked first).

## Dependency note for consumers

VictorBots 0.2.0 sends this contract only after its own pinned-signer check, never treats a reply as
authority, and maps only `executed` to "completed". A DroidCommand build without this contract answers with
`RESULT_CANCELED`/unknown action; VictorBots then records the job as *outcome unknown* and does not retry.

## What was and was not run

See the audit addendum `2026-11-14 COMPANION_EXEC` in `docs/AUDIT_2026-09-05.md`.
