Co-created with Qwen 3.8 and GPT 6.2 Astra

# xearbudsd — Xiaomi Earbuds Daemon

Fast-Pair-style popups, battery and control for **Xiaomi / Redmi / POCO earbuds on non-Xiaomi Android
phones**, driven by Xiaomi's private Bluetooth protocol instead of Google Fast Pair.

Target setup: Xiaomi Buds 3 + any AOSP-derived ROM with root via **SukiSU** (KernelSU/Magisk fork) and
LSPosed. No Google services required, no HyperOS required.

---

## Run the Android preview

With JDK 17, Android SDK platform 35, build-tools 35.0.0 and `zip` installed, set
`ANDROID_HOME` and run `app/build.sh`. Install `app/build/xearbudsd-debug.apk` and tap
**Start listening** on Android 12+. Grant display-over-other-apps permission for the
discovery half-sheet, or use the notification fallback. The service merges the Xiaomi
BLE beacon and model record by address. It can show the half-sheet before pairing;
**Pair** then starts Android Bluetooth bonding. Once pairing initiated from this card
completes, the service makes one bounded RCSP battery query for Buds 3 over RFCOMM
and displays any returned levels. The query has not yet been verified on hardware.

This is the offline, single-phone discovery and pairing flow modeled on
[Fast Pair](https://developers.google.com/nearby/fast-pair/specifications/introduction).
Opening the case is not yet a distinct trigger. Account sync, cross-device pairing,
audio switching, find-my-earbuds and controls are not implemented.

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

* **No public reverse of this protocol existed; now there is one — ours.** Nobody had published the byte
  layout of the `0x038F` manufacturer data that makes HyperOS show the card, and the open-source modules
  that touch this area (`MiConnectFilter`) work *above* the radio — they filter already-formed Activities
  and notifications — so they reveal hooks and process names, not the wire format. As of 2026-12-03 the
  wire format is recovered from static analysis of the official app and documented in
  [docs/captures/2026-12-03-rcsp-framing.md](docs/captures/2026-12-03-rcsp-framing.md).
* **The control protocol is recovered end to end.** It is called **RCSP**
  (`com.xiaomi.aivsbluetoothsdk.protocol.rcsp`, 152 classes) and its framing is
  `FE DC B8 | flags | opCode | paramLen(BE16) | payload | EF` — no CRC, resynchronisation by scanning for
  the magic, one 4096-byte carry buffer, and the same framer on RFCOMM and GATT. Battery is a two-byte
  round trip (`0x02 GET_TARGET_INFO`, mask `-1`, attribute 7); the device pushes ANC/wear/battery changes
  unprompted on `0x0E REPORT_DEVICE_STATUS`; settings ride `0xF2`–`0xF4` as `CommonConfig` TLVs, where ANC
  is config type 11 and gestures 83. Crucially, `convert2Vendor2717Command` knows only four product IDs and
  returns null for ours — **Xiaomi Buds 3 speaks plain native RCSP**, no vendor translator. Tables, opcode
  map and 33 config IDs: [docs/captures/2026-12-03-rcsp-framing.md](docs/captures/2026-12-03-rcsp-framing.md).
* **The trigger and the model identity are known.** BLE company ID `0x038F` =
  *Xiaomi Inc.* (verified against the SIG Assigned Numbers). That is the reliable discriminator for
  "this advertisement came from a Xiaomi audio device".
  **Update 2026-12-03 — the model payload is decoded.** The model identity is a `(vid, pid)` pair carried
  in the *scan response*: `vid 10007 = 0x2717` (which nRF Connect misreports as unallocated company ID
  `0x1727`) and `pid 20523 = 0x502B` for Xiaomi Buds 3. The `0x038F` advertisement carries the *host's*
  address reversed inside it, so it is an ownership beacon playing the same role as Fast Pair's Account Key
  Filter. A 26-model `(vid, pid)` index with per-model capability sets is extracted from the official app's
  own database — model recognition needs no name table and no cloud call. Details:
  [docs/captures/2026-12-03-identity-transport.md](docs/captures/2026-12-03-identity-transport.md).
* **The battery plumbing is known on both sides.** On the wire, levels arrive one byte per unit
  (`GetTargetInfo` attribute 2 = count, attribute 7 = levels, plus the `0x0E` push). HyperOS then writes
  them straight into the Bluetooth stack via `AdapterService.storeDeviceBattery(mac, "<left,right,case>")`,
  each value two hex bytes; the single-value rendering follows `getLeAudioBatteryLevel` (min of L/R, round
  up to tens). Both halves matter: we render our own UI, and the same field feeds system Settings.
* **The official companion app is the Rosetta stone, and it has already paid out.**
  [`com.mi.earphone`](https://play.google.com/store/apps/details?id=com.mi.earphone) ("Xiaomi Earbuds")
  runs on ordinary Android phones and implements the private protocol end to end. Reading *its* code gave
  us the protocol without touching MIUI system apps at all — and without a single captured packet.
  **Transport: both, deliberately.** The buds are `[ DUAL ]` and stream audio over BR/EDR, so control
  prefers RFCOMM, dialled in a fixed order: `0000FD2D-…-00805f9b34fb` (`UUID_SPP_MIUI`, built at runtime
  from `SERVICE_UUID = 64813`, which is why an earlier capture misattributed it to nRF Connect), then
  `00001101-…-008584d01810` (`UUID_SPP_XIAOAI`), then plain SPP. GATT is a co-equal second transport, not
  a guess: service `0000AF00`, write `AF05`, notify `AF06` (Anbei variants `AF07`/`AF08`). One framer serves both.
* **`targetApp` dissolves the host-side route entirely.** RCSP packets carry the sender's role in bits 0–2:
  `0` XiaoAI, `1` `com.xiaomi.bluetooth` (the MIUI card), `2` wearable, `3` `com.milink.service`,
  `4` `com.mi.earphone`, `5` finddevice, `7` all. The HyperOS popup and the official app are **peers on one
  protocol**, separated by three bits. `xearbudsd` takes role 4 and is a well-formed participant without
  injecting into anything — which is why the FiilPods-style "forge markers, feed HyperOS UI" approach was
  never needed here, let alone blocked.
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
                      │  link         RCSP over SPP, dial order:     │
                      │                FD2D → …008584d01810 → SPP,   │
                      │                GATT AF00/AF05/AF06 co-equal, │
                      │                silence-probe + auto-demote   │
                      │      │                                       │
                      │      ▼                                       │
                      │  codec        RCSP frame ⇄ semantic events   │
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
   nothing comes back. Try candidate UUIDs in order — and for RCSP the order is not a guess, it is
   `0xFD2D` → `00001101-…-008584d01810` → plain SPP, taken from the app's own connect thread.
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
9. **RCSP has no checksum, so validate lengths, not integrity.** A frame is `FE DC B8 … EF` with a
   big-endian `paramLen` and nothing else protecting it. Check the magic, the declared length and the
   terminator; on a bad terminator advance **one byte** and rescan — that is what the official app does,
   and it is what makes a false magic inside a payload survivable. Keep a carry buffer across reads: one
   RFCOMM read can hold several frames, and one frame can straddle two reads.
10. **Skip unknown TLV types; never stop on them.** The official `ReportDeviceStatus` walker returns
    on an unrecognised type, and `GetTargetInfo` logs and carries on — asymmetric behaviour, neither
    of which we should inherit. A firmware that adds one attribute would silently break battery
    reporting. Walk the record using its length byte, keep what we understand, record what we do not.
    The reference codec (`tools/rcsp-ref/`) does this and the self test covers it.

## Roadmap

| step | deliverable | effort |
|---|---|---|
| 0 | Repo skeleton: daemon service, scan for `0x038F`, registry keyed on `(vid, pid)`, logs | 1–2 d |
| 1 | **Smoke test, one frame.** Send `0x02 GET_TARGET_INFO` with mask `-1` over SPP `0xFD2D`, dump the raw TLVs. **13 bytes out** (`FE DC B8 C4 02 00 05 01 FF FF FF FF EF` — `C4` is command + reply-expected + targetApp 4). It proves the framing, resolves the auth question (§5 of the RCSP capture), and yields firmware version + `(vid, pid)` + battery count in one shot | 1 d |
| 2 | Codec: the framer/deframer (carry buffer, one-byte resync, no CRC) + `GetTargetInfo`/`ReportDeviceStatus` TLV walkers that **skip** unknown types → L/R/case battery, then the `0x0E` push stream. **Reference implementation already landed:** [`tools/rcsp-ref/`](tools/rcsp-ref/) — 61 self-test assertions, zero dependencies | 2–3 d |
| 3 | T0 popup: case-open card / island, notification, widget, QS tile | 3–5 d |
| 4 | Settings plane: `0xF3`/`0xF2` `CommonConfig` — ANC type 11, gestures type 83, wear detection, EQ 55 — gated by the per-model `func_list` from the cloud table | 1–2 w |
| 5 | Link robustness: the three-UUID dial order, GATT `AF00`/`AF05`/`AF06` as co-equal transport, multipoint, reconnect, Doze/vendor-optimisation survival | 1 w |
| 6 | T1 injector (optional polish): `storeDeviceBattery` into system Settings, silent bond, suppress the stock dialog | 1 w |
| 7 | Beyond Buds 3: models that *do* need a vendor translator (`0x05D6` JieLi, `0x5A2D` ZiMi, and the four `0x2717` products `convert2Vendor2717Command` knows) | ongoing |

**Traffic capture is demoted.** It was step 1 and the project's only real blocker; the RCSP reverse took
that role. It survives as a *fallback* for the six items listed in §7 of the RCSP capture — mainly the
`xmOpCode` sub-table under `0x01` and the ANC state/level split — and the snoop caveat below still applies
if we ever do it: this ROM's btsnooz caps ACL payloads at 7 bytes, so flip
`persist.bluetooth.btsnoopdefaultmode` or sniff externally.

Steps 0–4 are now engineering, not research. What remains genuinely unknown is narrow: the `xmOpCode`
sub-table under `0x01 CMD_DATA`, whether Buds 3 demands the auth handshake, the ANC state/level split
inside config type 11, and the advertising cadence per link state. Everything else in this roadmap is
buildable from the tables in `docs/captures/`.

## Repository layout

```
xearbudsd/
├── README.md            ← you are here
├── docs/
│   ├── RESEARCH.md      ← reverse-engineering dossier: MIUI quick connect, Fast Pair spec, sources, plan
│   └── captures/        ← dated, byte-level findings from real devices (the evidence base)
│       ├── 2026-12-03-xiaomi-buds3-adv.md      ← advertisement + scan response, parsed AD structures
│       ├── 2026-12-03-identity-transport.md    ← (vid, pid) identity, ownership beacon, RFCOMM, 26-model index
│       └── 2026-12-03-rcsp-framing.md          ← THE PROTOCOL: frame layout, opcodes, TLVs, config IDs
└── tools/
    └── rcsp-ref/        ← dependency-free Java 8 codec: framer, deframer, TLV walkers, registry, self test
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
