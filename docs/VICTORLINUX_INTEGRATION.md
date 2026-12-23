# VictorLinux integration and Victor Mode (PLANNED)

Status: **PLANNED / UNVERIFIED**. Nothing here is implemented, bound, or run on a device.

## Goal

Let DroidCommand AI (DCA) act as the phone-side controller for VictorLinux, a Jarvis-style assistant on the desktop. The assistant is **opt-in**. It is never always active.

## Fleet class

- Class: `HOST_PROCESS_TOOL` (a program on a computer, reached as a tool through `SecureToolExecutor`).
- No AIDL. No `DependencyGuard`. No shared signing key.
- Uninstalling DCA must not affect VictorLinux, and the reverse.
- Add a `KnownFleet` row and a `victorlinux_status` stub (PLANNED). Update the `list-fleet` count test, `FleetDashboardRowsTest`, and the manual text when the row lands.

## Victor Mode

- A settings switch named **Victor Mode**.
- **Off by default.** A settings restore forces it off.
- When off: no VictorLinux traffic, no listening, no background work.
- Sub-modes when on: push-to-talk or typed only (default), and optional wake word (separate switch, off by default).
- Always-visible state: a Fleet -> VictorLinux card shows connection, mic state, and a Stop button.

## Pairing

- One-time code or QR, per-device keys, revocable.
- LAN or Victorious Mesh only. Never exposed to the internet.
- Pairing is explicit and needs a confirm tap, like other EXTERNAL_NODE pairing.

## Typed tools and policy

Every remote action is a typed tool routed through `SecureToolExecutor`, fail-closed.

| Tier | Examples | Policy |
|---|---|---|
| Read | status, now playing, build state | allow |
| Act | launch app, media control, notifications | require approval |
| Destructive | delete files, package removal, sudo, shell | deny by default |

All calls go to the audit log. The model never gets raw root shell access.

## Reuse

- Voice fast path for simple desktop commands without calling the LLM.
- Event triggers (for example, charger plugged in -> ask VictorLinux for a briefing).
- PC-hosted models: VictorLinux's local model can serve DCA under the inference policy.
- Forge: trigger builds on the Linux machine.

## Phases

1. `KnownFleet` row, `victorlinux_status` stub, tests (JVM only).
2. Victor Mode switch and pairing flow.
3. Typed tool set with policy rules and audit.
4. VictorLinux-side daemon (separate repo).
5. Device run. Until then everything stays UNVERIFIED.
