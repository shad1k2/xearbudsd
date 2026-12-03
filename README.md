> Co-created with Qwen 3.8

# xearbudsd — Xiaomi Earbuds Daemon

Fast-Pair-style popups, battery and control for **Xiaomi / Redmi / POCO earbuds on non-Xiaomi Android
phones**, driven by Xiaomi's private Bluetooth protocol instead of Google Fast Pair.

Target setup: Xiaomi Buds 3 + any AOSP-derived ROM with root via **SukiSU** (KernelSU/Magisk fork) and
LSPosed. No Google services required, no HyperOS required.

---

## Why this exists

Xiaomi ships two mutually exclusive pairing experiences:

| path | where it lives | works on a non-Xiaomi phone? |
|---|---|---|
| **Google Fast Pair** (open spec, `0xFE2C`) | `com.google.android.gms.nearby` — the Seeker is **not** in AOSP | only if the model is registered with Google *and* GMS is present |
| **Xiaomi quick connect / 妙享快连** (private, company ID `0x038F`) | `com.xiaomi.mi_connect_service`, `com.miui.connectionshare`, `com.milink.service` | no — these are HyperOS/MIUI system apps |

So a Xiaomi Buds 3 on, say, LineageOS or Pixel Experience gets **neither**: no lid-open card, no
left/right/case battery, no ANC toggle from the notification shade. The earbuds pair as a plain A2DP
device and that's it.

`xearbudsd` closes that gap with a background daemon that speaks the private protocol itself and renders
the popup locally.

## What is and isn't known

Being blunt about the state of the art, because it defines the work:

* **No public reverse of the MIUI quick-connect payload exists.** Nobody has published the byte layout of
  the `0x038F` manufacturer data that makes HyperOS show the card. The open-source modules that touch this
  area (`MiConnectFilter`) work *above* the radio — they filter already-formed Activities and notifications —
  so they reveal hooks and process names, not the wire format.
* **The trigger and the model identity are known; the control framing is not.** BLE company ID `0x038F` =
  *Xiaomi Inc.* (verified against the SIG Assigned Numbers). That is the reliable discriminator for
  "this advertisement came from a Xiaomi audio device".
  **Update 2026-12-03 — the model payload is decoded.** The model identity is a `(vid, pid)` pair carried
  in the *scan response*: `vid 10007 = 0x2717` (which nRF Connect misreports as unallocated company ID
  `0x1727`) and `pid 20523 = 0x502B` for Xiaomi Buds 3. The `0x038F` advertisement carries the *host's*
  address reversed inside it, so it is an ownership beacon playing the same role as Fast Pair's Account Key
  Filter. A 26-model `(vid, pid)` index with per-model capability sets is extracted from the official app's
  own database — model recognition needs no name table and no cloud call. Details:
  [docs/captures/2026-12-03-identity-transport.md](docs/captures/2026-12-03-identity-transport.md).
* **The battery plumbing is known.** HyperOS writes earbud battery straight into the Bluetooth stack via
  `AdapterService.storeDeviceBattery(mac, "<left,right,case>")`, each value two hex bytes; the single-value
  rendering follows `getLeAudioBatteryLevel` (min of L/R, round up to tens). Useful even though we render our
  own UI, because the same field feeds system Settings.
* **The official companion app is the Rosetta stone.** [`com.mi.earphone`](https://play.google.com/store/apps/details?id=com.mi.earphone)
  ("Xiaomi Earbuds") runs on ordinary Android phones and implements the private protocol end to end.
  Capturing *its* traffic gives us the protocol without touching MIUI system apps at all. This is the
  shortest path and it is the one `xearbudsd` takes. **Transport settled 2026-12-03:** the buds are
  `[ DUAL ]` with an ACL BR/EDR link and no LE link while audio streams, so control runs over
  **RFCOMM**, not GATT — the app dials it by UUID and its DEX contains
  `00001101-0000-1000-8000-008584d01810` alongside the standard SPP UUID.
* **Model + firmware database is already collected.** [MiBudsM8](https://github.com/BurgerZ/MiBudsM8)
  holds firmware blobs and model identifiers (`k71g`, `l71c`, `n75c`, `o71c`, `p76c`, `q74ucn`, …) for the
  whole Redmi/Xiaomi/POCO buds line, plus the OTA container format. We use it as a reference for model IDs
  and frame shapes — we do **not** vendor its binaries into this repo (they are Xiaomi's property).
* **A whole-app template exists.** [LibreBuds](https://github.com/librebuds/librebuds) does exactly this job
  for HUAWEI FreeBuds, rootless: case-open card, top-of-screen island, L/R/case battery, noise control,
  gestures, EQ, widgets, QS tile, presence rules, association store. Its package layout maps almost 1:1 onto
  what `xearbudsd` needs. Read it before writing ours.

Full findings, sources and dead ends: **[docs/RESEARCH.md](docs/RESEARCH.md)**.

## Architecture

```
                      ┌──────────────────────────────────────────────┐
                      │  xearbudsd daemon (privileged app / service) │
                      │                                              │
 BLE adv + scan resp ►│  scanner      offload filter on 0x038F;      │
 (ScanCallback)       │                software-merge scan response; │
                      │                registry key = (vid, pid)     │
                      │      │                                       │
                      │      ▼                                       │
                      │  matcher      (vid, pid) → pattern/func_list │
                      │                26 models, offline, no cloud  │
                      │      │                                       │
                      │      ▼                                       │
                      │  link         RFCOMM dialled by UUID:        │
                      │                …008584d01810 first candidate,│
                      │                BLE GATT fallback,            │
                      │                silence-probe + auto-demote   │
                      │      │                                       │
                      │      ▼                                       │
                      │  codec        frame ⇄ semantic events        │
                      │      │            (battery L/R/case, ANC,    │
                      │      │             wear, eq, latency, …)     │
                      │      ▼                                       │
                      │  policy       debounce, per-device rules,    │
                      │                "case opened" edge detector   │
                      │      │                                       │
                      └──────┼───────────────────────────────────────┘
                             │
             ┌───────────────┼───────────────────┬─────────────────────┐
             ▼               ▼                   ▼                     ▼
      popup renderer   notification/widget   optional LSPosed      debug page
      overlay card /   persistent battery,   injector (only if     raw TX/RX,
      island, own UI   media-style card      host is HyperOS)      export, redact
```

Two privilege tiers, deliberately decoupled so the useful thing works without root:

| tier | component | buys | costs |
|---|---|---|---|
| **T0 — rootless** | normal app + foreground service | scan, connect, private protocol, our own popup/island/widget/QS tile. This *is* the Fast-Pair experience | overlay permission needed for the card; background scanning must survive Doze + vendor battery optimisation |
| **T1 — SukiSU/LSPosed** | injector into `com.android.bluetooth` / Settings / SystemUI | feed `storeDeviceBattery` so **system** Settings shows L/R/case; silent `createBond()`/`setPin` via `BLUETOOTH_PRIVILEGED`; kill the stock pairing dialog; native-looking card | ties us to an Android/ROM version; hidden-method drift on every upgrade |

Ship T0 first. T1 is polish, and every T1 hook is optional and fail-open.

## Design rules borrowed from people who already hit these walls

These come out of the FiilPods/OppoPods/HuaweiPods and MiConnectFilter write-ups and are cheap to obey
up front, expensive to rediscover:

1. **`createRfcommSocketToServiceRecord()` success means nothing.** It only allocates an object — no SDP, no
   link. Call `connect()`, then run a ~3.5 s silence probe with a real command, and demote to BLE GATT if
   nothing comes back. Try candidate UUIDs in order.
2. **Connection-state callbacks fire only on transitions.** If the daemon starts *after* the buds are already
   connected, `handleConnectionStateChanged` never arrives. Re-enumerate connected devices actively at
   0 / 1.5 / 5 s after start, with 2–3 reflection fallbacks (e.g. `A2dpService.sA2dpService` is gone on
   Android 17 → `AdapterService.getA2dpService()`).
3. **Identify by `(vid, pid)`, never by name; treat the address as a hint only.** Measured on Buds 3: the
   record carries **no Local Name at all**, so name matching is impossible for this family; the address is
   *public* (bit 47 = 0) and does not rotate, but that is per-model luck, not a contract. Key the registry
   and the association store on the `(vid, pid)` pair from the scan response, keep the MAC as a fast-path
   cache key, and stay ready for RPA on models that do rotate.
4. **The advertisement alone is not enough — always merge the scan response.** `0x038F` (advertisement)
   proves "Xiaomi audio" and carries the ownership beacon; the model lives in the `0x2717` block (scan
   response). A hardware-offload filter must therefore match `0x038F` only, and a software scan must do a
   `SCAN_RESPONSE`-inclusive read before the model is known. Never put `0x2717` in an offload filter: it is
   not in the advertisement, so such a filter would match nothing.
5. **SELinux will eat your config.** Bluetooth-domain processes cannot read `/data/local/tmp`. Deliver config
   by broadcast + ContentProvider + pull-at-startup, cache in the host's private dir, push changes live, and
   do not poll on a timer (battery).
6. **Cross-process UI must use framework widgets.** Injected into someone else's process, Compose/Miuix
   resources and ClassLoaders are invisible → `LinearLayout`/`TextView`/`Switch` only. Mount idempotently via
   `View.generateViewId()` + `findViewById` (not `findViewWithTag`), and guard listener echo.
7. **Fail open.** Any exception, any unrecognised device, any undecodable frame → do nothing. A companion
   daemon that crashes the BT stack is worse than no daemon.
8. **Rate limits are real.** Fast Pair providers lock out after 10 failed key-based pairing attempts for
   5 minutes. Assume the private protocol has similar counters and never brute-force on a timer.

## Roadmap

| step | deliverable | effort |
|---|---|---|
| 0 | Repo skeleton: daemon service, scan for `0x038F`, device registry, logs | 1–2 d |
| 1 | Capture `com.mi.earphone` traffic — **needs full-mode snoop**: this ROM's btsnooz caps ACL payloads at 7 bytes, so flip `persist.bluetooth.btsnoopdefaultmode` or sniff externally | 2–4 d |
| 2 | Frame decoder for battery L/R/case + model ID — **model half done**: `(vid, pid)` from the scan response resolves 26 models offline, no cloud call | 3–5 d |
| 3 | T0 popup: case-open card / island, notification, widget, QS tile | 3–5 d |
| 4 | Control surface: ANC modes, wear detection, gestures, EQ, latency — per `earType` capability matrix | 1–2 w |
| 5 | Link robustness: SPP⇄GATT demotion, multipoint, reconnect, Doze/vendor-optimisation survival | 1 w |
| 6 | T1 injector: `storeDeviceBattery` into system Settings, silent bond, optional HyperOS card takeover | 1 w |
| 7 | Beyond Buds 3: Redmi Buds / POCO / Xiaomi Buds 3 Pro / 3T Pro families | ongoing |

Steps 0–3 already produce a noticeably better experience than stock. Of everything after that, only the
RFCOMM command framing (step 1 → step 2's remaining half) is genuinely unknown; the rest is engineering.

## Repository layout

```
xearbudsd/
├── README.md            ← you are here
├── docs/
│   ├── RESEARCH.md      ← reverse-engineering dossier: MIUI quick connect, Fast Pair spec, sources, plan
│   └── captures/        ← dated, byte-level findings from real devices (the evidence base)
│       ├── 2026-12-03-xiaomi-buds3-adv.md      ← advertisement + scan response, parsed AD structures
│       └── 2026-12-03-identity-transport.md    ← (vid, pid) identity, ownership beacon, RFCOMM, 26-model index
└── (daemon sources land here as the project grows)
```

Raw dumps (HCI snoop logs, APK copies, app databases, screenshots) are deliberately **not** committed —
they contain the owner's BD_ADDR and account artefacts. Only derived tables and prose go into `git`;
`.gitignore` keeps `docs/captures/raw/` out for that reason.

## Related projects

Not ours, but the ones to read:

* [LibreBuds](https://github.com/librebuds/librebuds) — HUAWEI FreeBuds companion, rootless, popup + island. Closest architectural sibling.
* [MiBudsM8](https://github.com/BurgerZ/MiBudsM8) — Xiaomi/Redmi/POCO buds model DB, firmwares, OTA format.
* [FiilPods](https://github.com/FNKG9527/FiilPods) / [OppoPods](https://github.com/1812z/OppoPods) / [HuaweiPods](https://github.com/Nshpiter/HuaweiPods) — LSPosed injection into HyperOS for native earbud cards; the hook-infrastructure reference.
* [MiConnectFilter](https://github.com/Wang2035/MiConnectFilter) — filters the 妙享快连 popup; source of the process names, `0x038F` marker and hook points.
* [smaeul/fhn-beacon-tools](https://github.com/smaeul/fhn-beacon-tools) — the only readable open-source Fast Pair **Seeker** (crypto half).
* [BreakMi (CHES 2022)](https://hexhive.epfl.ch/publications/files/22CHES.pdf) — methodology for reversing Xiaomi's proprietary BLE protocols: snoop + mitmproxy + spoofed peripherals.
* [Google Fast Pair spec](https://developers.google.com/nearby/fast-pair/specifications/introduction) — the reference UX and the crypto we may mirror.
* [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) — long-running precedent for community-owned wearable protocols.

## Legal & safety

* Research and personal-use project. Not affiliated with, endorsed by or sponsored by Xiaomi.
* Reverse-engineered protocol knowledge only — this repo must never contain decompiled Xiaomi code,
  Xiaomi firmware blobs, or extracted assets. Model IDs and frame tables are facts; keep them that way.
* Root, Zygisk/LSPosed and system partition edits can brick a device. Every T1 hook is optional and
  fail-open by design, but you run it at your own risk.
* Interacting with a device over Bluetooth can brick *the earbuds* if you send malformed OTA/flash frames.
  OTA/write paths stay behind an explicit opt-in flag, off by default.
* License not yet chosen. Recommendation: **GPL-3.0-or-later**, matching LibreBuds/FiilPods, since the
  design borrows structure from GPL-3.0 projects.
