> Co-created with Qwen 3.8

# Research dossier — Xiaomi's private earbud protocol vs Google Fast Pair

Compiled 2026-12-03. Everything below comes from public sources: the Google Fast Pair specification,
AOSP/gitiles trees, published academic papers, and the source code of open-source LSPosed modules.
This is working documentation for `xearbudsd`, not a finished reference.

**Project goal (as scoped):** the phone is *not* a Xiaomi device — an AOSP-derived ROM with SukiSU root.
The earbuds are Xiaomi Buds 3, which have no Google Fast Pair on this phone and no MIUI quick-connect
either. So the daemon must reproduce the popup locally by speaking Xiaomi's private protocol, not by
patching HyperOS.

---

## 0. Headline conclusions

1. **There is no public reverse of the MIUI quick-connect payload.** No article, repo or talk documents
   the byte layout of the advertisement/handshake that makes HyperOS show its connection card. The
   assumption that "miuibluetooth protocol" has been cracked somewhere is wrong.
2. **What does exist is more useful than a write-up: two open-source LSPosed modules with source that
   already operate inside that machinery.** `MiConnectFilter` filters the popup; `FiilPods`/`OppoPods`/
   `HuaweiPods` inject foreign earbuds into the native HyperOS card. From them we get process names,
   hook points, the identifying vendor marker, the SELinux-safe config delivery pattern, and the exact
   framework method that carries earbud battery.
3. **The discriminator is known; the payload is not.** BLE company ID **`0x038F` = Xiaomi Inc.**
   (confirmed against the SIG Assigned Numbers list). Any Xiaomi audio device advertising
   manufacturer-specific data under `0x038F` is recognisable without understanding the bytes.
4. **Fast Pair is fully specified in the open, but its client half (Seeker) lives only in GMS.**
   There is no Fast Pair implementation in AOSP `packages/modules/Bluetooth` — verified by reading the
   source tree directly (see §2.5). Therefore "a background daemon that works like Fast Pair" on a
   non-GMS or non-Pixel phone necessarily means writing our own Seeker.
5. **Shortest path to the private protocol is not MIUI at all — it is `com.mi.earphone`.** The official
   "Xiaomi Earbuds" app runs on ordinary Android and implements the protocol end to end. Capturing its
   traffic yields the wire format without ever pulling a HyperOS system APK.
6. **A complete rootless template already exists for a different vendor:** LibreBuds does
   case-open popup + island + battery + ANC for HUAWEI FreeBuds with no root. Our T0 tier is that
   architecture with a Xiaomi codec swapped in.

---

## 1. What was found about MIUI / HyperOS quick connect

### 1.1 MiConnectFilter — the most direct trace

<https://github.com/Wang2035/MiConnectFilter> — Kotlin, libxposed API 101/102, KernelSU + LSPosed 2.x,
tested by its author on HyperOS 3 / Android 16 and HyperOS 4 / Android 17. Purpose: whitelist-filter the
Xiaomi earbud "妙享快连" (Mi Connect) discovery popup.

`src/scope.list` — the four processes that constitute the subsystem:

```
com.milink.service              # fused device centre + 超级岛 (system-side implementation)
com.xiaomi.bluetooth            # Xiaomi's layer over the Bluetooth stack
com.android.bluetooth           # the stack itself (Fluoride)
com.xiaomi.mi_connect_service   # <-- the Mi Connect / quick-connect service
```

The popup itself lives in **`com.miui.connectionshare`** — named as the module's hard target in
`MiConnectModule.kt`, which re-validates the package name at runtime so a mis-ticked scope cannot leak
into other apps.

Device identification, verbatim from `DeviceProbe.kt`:

```kotlin
// 小米 BLE 厂商 ID 0x038F，广播/附加信息里常以 8F03 / 038F 出现
if (s.contains("038F", true) || s.contains("8F03", true)) sawXiaomiVendor = true
...
val msd = record.manufacturerSpecificData
for (i in 0 until msd.size()) {
    if (msd.keyAt(i) == 0x038F) acc.sawXiaomiVendor = true
}
```

Note the little-endian doubling (`8F03` in raw bytes, `038F` as the integer) — a reminder that AD
manufacturer data carries the company ID little-endian while the protocol fields elsewhere are often
big-endian. Byte order is the single most common waste of reversing time.

Scenario markers the module uses to decide "this is a discovery card" (`POPUP_MARKERS` /
`DISCOVERY_MARKERS`):

```
fastconnect, fast_connect, fastpair, fast_pair, quickconnect, popup, popwindow,
discovery, discover, nearby, earphone, headset, buds, 妙享, 快连, 发现弹窗
```

Three interception layers — effectively a map of every entry point the popup has:

| layer | hook | purpose |
|---|---|---|
| 1 | `Context.startActivity` / `Activity.startActivity(ForResult)` | kill the popup Activity before it launches |
| 2 | `NotificationManager.notify` / `notifyAsUser` | drop one specific device-bearing notification, not a global block |
| 3 | `Activity.onCreate` + `WindowManager.addView` | fallback for PendingIntent paths and for popups that are windows/Dialogs rather than Activities |

Decision order from `FilterCore.kt` (worth copying as a policy shape): disabled → PASS; bypass window
active → ALLOW; device in the system bond table → **ALLOW always** (this is what protects lid-open
animations, ANC cards and cross-device流转 for the user's own buds); MAC whitelisted → ALLOW; discovery
context + recognised as Xiaomi earbud + unbonded + not whitelisted → BLOCK; anything uncertain → PASS.
The "uncertain ⇒ pass" bias is the right one for a system-process hook and we inherit it.

Two more facts that individually save days:

* **Battery is written straight into the stack.** `AdapterService.storeDeviceBattery(mac, "<left,right,case>")`
  — three values, each two hex bytes. The collapse into a single percentage matches
  `AdapterService.getLeAudioBatteryLevel`: min of left/right (0 treated as absent), rounded **up** to
  tens, capped at 100. So the Settings/centre card is fed by a method inside `com.android.bluetooth`,
  not by UI code.
* **SELinux blocks the Bluetooth domain from reading `/data/local/tmp`.** Config therefore travels by
  three redundant routes: file + direct broadcast (`ConfigBus`) + active pull at process start, cached in
  each host's private directory. Settings changes are pushed live by broadcast; a process that already
  holds its config stops polling (explicitly to save battery), so no restart is needed.

Build notes from its README: manual toolchain (`kotlinc` + `aapt2` + `d8` + `apksigner`, see `build.sh`),
core decision logic covered by JVM unit tests (`test/FilterCoreTest.kt`). Entry via
`src/java_init.list`, metadata in `src/module.prop`.

### 1.2 FiilPods / OppoPods / HuaweiPods — how a foreign device gets into Xiaomi's native UI

* <https://github.com/FNKG9527/FiilPods> — GPL-3.0, v4.0.0, HyperOS 2/3/4, `minSdk 35`, arm64-v8a.
  Docs worth reading in full: `docs/IMPLEMENTATION.md`, `docs/PROTOCOL_FIIL.md`, `docs/DEVICE_TEST.md`,
  `docs/RELEASE_v3.0.0.md`, plus the sibling protocol repo
  [fiil-headphone-protocol](https://github.com/FNKG9527/fiil-headphone-protocol) (CC-BY-SA-4.0).
* <https://github.com/1812z/OppoPods> (223★) and the active fork <https://github.com/Leaf-lsgtky/OppoPods>.
* <https://github.com/Nshpiter/HuaweiPods> (42★) — the hook-infrastructure template.
* <https://github.com/Art-Chen/HyperPods> — island multi-form and notification-channel strategy.

Architecture, one responsibility per process (from `docs/IMPLEMENTATION.md`):

| process | hook class | role |
|---|---|---|
| `com.android.bluetooth` | `BluetoothProcessHook` | holds RFCOMM/GATT, speaks the private protocol, broadcasts state. **Only this process legitimately owns `BluetoothAdapter` and the system `BLUETOOTH_CONNECT`** |
| `com.android.settings` | `SettingsHook` | injects the native card into Settings → Bluetooth → device |
| `com.xiaomi.bluetooth` | `MiBluetoothToastHook` | 超级岛 strong toast, focus notification |
| `com.milink.service` | `MiLinkServiceHook` | fused device-centre earbud card |

Their stated reason for the split is ours too: each UI surface lives in a different process, and
cross-process only broadcast or Binder reaches it. Keeping connection objects in the Bluetooth process is
forced by permission placement.

Entry point and config delivery:

```
META-INF/xposed/module.prop     minApiVersion=102  targetApiVersion=102  staticScope=true
META-INF/xposed/java_init.list  →  <pkg>.hook.HookEntry
assets/xposed_init              →  same, for older loaders
```

`HookEntry : XposedModule()`, `onPackageLoaded(param)` guarded by `param.isFirstPackage`, and
`getRemotePreferences(...)` to project the module's SharedPreferences into each injected process —
without that, a user toggle in the app is invisible to the Bluetooth process and the feature silently
never fires (a real defect they shipped in ≤ v2.1.0).

Protocol-shape lessons from FIIL (different vendor, same class of problem):

* Four incompatible command spaces coexist in one product line (GAIA 16-bit commands, Mate
  `cid`/`cmdId`, Airoha, and a `55 AA` state machine). Detection is by first frame plus a model table,
  with "send both and see who answers" as the tiebreaker. Expect the same fragmentation across Xiaomi
  Buds generations.
* A `seq` field is a rolling counter, not a constant — hard-matching `0x00` discarded 31 of 34 replies.
* Frame `type` distinguishes request/response/notification (`0x01`/`0x02`/`0x03`); accepting only
  requests throws away every device-initiated report, which is exactly where battery lives.
* GET and SET are different semantics, not symmetric; confusing them yields "command accepted, nothing
  happens".
* Some devices require an unlock handshake (`setUnlock`) as the first frame after connect, otherwise the
  earbud stays silent to all queries. A "connected but mute" symptom has this shape in at least two
  vendor families.

System-UI injection details:

* Strong toast via reflection: `context.getSystemService("statusbar")` →
  `setStatus(1, "strong_toast_action", bundle)`. `island_param` is a **separate** extras key from
  `param`; conflating them gives a toast with no island.
* Focus notification: standard `Notification`, channel importance immutable after creation → change the
  channel id when the config changes, never the importance.
* Device centre ANC sync needs a model write-back loop (`ancState` → `bluetoothAncState` →
  `miLinkAncState` by name-drift) plus a second `notifyPropertyChanged`, otherwise the control centre
  repaints from a stale field and the user must tap twice.
* Model/icon resolution in Xiaomi's UI: `BluetoothServiceClient.getHeadsetType`, the 6-digit Xiaomi
  model-code table (`vg/a.b(String)`), and the `packed-switch` icon mapping (`a0.smali`) — all cited
  with `file:line` in `docs/RELEASE_v3.0.0.md`. Three-route recognition: name keyword → MAC prefix
  (`B0:F1:A3` / `FF:F1:A3`) → known-address table, so a renamed device still resolves.

### 1.3 What is genuinely still unknown

The grammar of the `0x038F` payload that `mi_connect_service` / `connectionshare` use to open a quick-connect
session is **not published**. None of the above modules parse it: they operate strictly above the radio,
suppressing or feeding already-decoded Activities, notifications and framework fields. For `xearbudsd`
this leaves two distinct strategies:

* **Emulate the device side** — understand the protocol by capturing `com.mi.earphone`, then implement it
  in our daemon. This is the plan (§3, §4).
* **Emulate the host side** — the FiilPods trick: forge the identifying markers and feed the system's own
  methods, never learning the radio format. Only viable when a HyperOS host exists to feed. On a
  non-Xiaomi phone there is no host to feed, so this route is closed for us — which is precisely why the
  daemon must own the protocol.

---

## 2. Google Fast Pair — the UX bar and the crypto we may mirror

Specification: <https://developers.google.com/nearby/fast-pair/specifications/introduction>
Multi-byte fields are **big-endian** throughout the spec ("network byte order, most-significant octet
first") — explicitly *different* from Bluetooth SIG multi-byte fields such as the service UUID inside an
advertisement, which is little-endian. Compatibility starts at Bluetooth 4.2.

Section index (all live, worth bookmarking): `specifications/service/provider` (advertising),
`specifications/characteristics` (GATT), `specifications/service/gatt` (procedure),
`specifications/bledevice` (LE + LE Audio), `specifications/bledevicewithoutinternalchannel`,
`specifications/service/modelregistration`, `specifications/appendix/cryptotestcases`,
`specifications/extensions/{messagestream,batterynotification,personalizedname,retroactiveacctkey,mac,sass,hearablecontrols,fmdn}`,
`companion-apps`, `devicefeaturerequirement`.

### 2.1 Advertising (Provider side)

Service Data, AD type `0x16`, UUID **`0xFE2C`**.

* **Discoverable (pairing mode):** payload is `Model ID Data` = 3-byte `uint24` model ID. The BLE address
  **must not** be rotated. Interval ≤ 100 ms (10 Hz) so a low-power scan still catches it.
* **Not discoverable:** payload is `Account Data` = version/flags byte (`0x00`) followed by one or more
  `Account Key Data` fields. Each field: length+type byte (`0bLLLLTTTT`, `T=0000` show-UI / `T=0010`
  hide-UI, i.e. device not ready for subsequent pairing), the **Account Key Filter** (Bloom filter over
  the account keys), then a `Salt` field (`length=2`, `type=0001`, 2 bytes). Interval ≤ 250 ms (4 Hz).
  A provider with an empty account-key list must not advertise account data at all.
* **TLV extensions:** the same payload framing carries `FP Capability Map` (`type=1000`; bit `O` =
  factory-new/out-of-box, bit `S` = LE Audio Sharing support) and `FP Coordinated Set Info`
  (`type=1011`, length 6: set size, member type `0x00` left / `0x01` right, and a 4-byte
  `uint32` = first four bytes of `SHA-256(SIRK)`). Spec gives the worked example
  `SIRK = 0xe3b0c442…` → `SHA-256` → `0x2646036b`.

The account-data mechanism is the one worth stealing for our daemon: it is how a device says "I belong to
this account, connect without putting me in pairing mode", and it survives MAC rotation.

### 2.2 GATT characteristics (Fast Pair Service `0xFE2C`)

| name | UUID | properties | mandatory |
|---|---|---|---|
| Model ID | `FE2C1233-8366-4814-8EB0-01DE32100BEA` | read | yes |
| Key-based Pairing | `FE2C1234-…` | write + notify | yes |
| Passkey | `FE2C1235-…` | write + notify | yes |
| Account Key | `FE2C1236-…` | write | yes |
| Additional Data | `FE2C1237-…` | write + notify | conditional (personalized name, unless Device Action used) |
| Message Stream PSM | `FE2C1239-…` | read, **encrypted** | conditional (L2CAP CoC message stream) |
| Additional Passkey | `FE2C123A-…` | read + write + notify | conditional (MITM for extra components) |
| FP Device Action | `FE2C123B-…` | write + notify | conditional (providers without internal component channel) |

`Message Stream PSM` returns state (`0x00` unknown/retry, `0x01` ready, `0x02` unavailable) plus a
`uint16` PSM in `0x80`–`0xFF`; Fast Pair then holds an L2CAP credit-based channel for the stream.

### 2.3 Key-based pairing — the actual "magic"

1. Seeker subscribes to notify on `Key-based Pairing`, then writes a 16-byte encrypted request, optionally
   followed by a 64-byte public key (a point on `secp256r1`).
2. Provider: `ECDH(secp256r1, anti-spoofing private key × received public key)` → 256-bit AES key →
   `SHA-256` → first 128 bits = **Anti-Spoofing AES Key**. With no public key present, it tries each
   persisted **Account Key** instead.
3. AES-128, a single block, no IV, no cipher mode. Success = plaintext matches the raw-request shape
   (type `0x00`, flags, 48-bit provider address, optional 48-bit seeker address, trailing salt).
   Flags: bit1 = provider must initiate bonding to the enclosed BR/EDR address; bit2 = notify existing
   name; bit3 = retroactive account-key write; bit4 = seeker supports the BLE-device spec; bit5 = LE Audio.
4. Replay/brute-force defence: salts must be tracked and reused ones rejected (or, alternatively, force the
   next RPA rotation forward). Ten failures ⇒ reject all further requests; counter resets after 5 minutes,
   after power-on, or after a success. Derived key `K` is valid for 10 s, only on that LE link, only for
   Passkey/personalized-name writes on that link, and is dropped on disconnect.
5. Provider replies with a 16-byte ciphertext (raw = type `0x01`, or `0x02` extended with address count and
   LE-bonding preference, provider address(es), salt), delivered by notify.
6. Bonding then proceeds normally **but MITM is mandatory**: provider sets Device Capabilities to
   Display/YesNo and Authentication Requirements to MITM-Required, forcing Numeric Comparison
   (Android's Passkey Confirmation). A request arriving with NoInput/NoOutput must abort, to avoid
   falling back to Just Works.
7. On success the Seeker writes the account key (encrypted under `K`) to `Account Key`, which is what makes
   the device "belong to the account" and enables subsequent pairing on the user's other devices.

### 2.4 The hard gate nobody expects

> All Provider models **must be registered with Google** before they will work with Fast Pair.

Model ID and the anti-spoofing key pair are issued from the Nearby console. Requires a GCP project
(inactive for a few days after creation, flagged in the console), a device whose registered name contains
the OEM/brand *and* the product name (generic names are rejected), and approval submission. Without a
registered Model ID a real GFPS seeker will not show the card. For local experiments people use the test
IDs (`0x00000D`, `0x000035`, `0x000048`/`0x000049`, `0x0A0000` = anti-spoofing test) and the scraped real-ID
list at <https://github.com/DiamondRoPlayz/FastPair-Models>.

This gate is exactly why a Xiaomi Buds 3 that only implements the private protocol gets no card on a
non-Xiaomi phone: there is no registered Model ID to advertise, so no GMS-side Fast Pair path exists, and
the private path requires HyperOS.

### 2.5 There is no Seeker in AOSP

Verified by reading the tree, not by trusting blog posts.
`platform/packages/modules/Bluetooth` → `android/app/src/com/android/bluetooth/` (main) contains:

```
a2dp, a2dpsink, audio_util, avrcp, avrcpcontroller, bas, bass_client, btservice, content_profiles,
csip, gatt, hap, hearingaid, hfp, hfpclient, hid, le_audio, le_scan, map, mapclient, mcp, notification,
opp, pan, pbap, pbapclient, sap, sdp, tbs, telephony, util, vc
```

No `fastpair`. And `android/` itself is only
`BluetoothLegacyMigration, ChannelSoundingTestApp, apishim, app, leaudio, pandora`.
Probes of historical tags for a `fastpair` package returned 404 on every one tried:

```
modules/Bluetooth  android-12.0.0_r34 … android-16.0.0_r1   → 404
packages/apps/Bluetooth android-13.0.0_r60                  → 404
```

`BtHelper` (the mainline helper for device cards, battery, device details) is not Fast Pair either; it
consumes what the GMS seeker produces. Corroborating public reporting: Mishaal Rahman noted Google removed
the Fast Pair sources from AOSP (rationale: preventing uncertified OEM buds from riding the experience
without the "Made for Android" label), and Xiaomi went the other way — offloading Fast Pair scanning to
CHRE (Context Hub Runtime Environment) rather than shipping a seeker in AOSP
(<https://www.androidauthority.com/xiaomi-fast-pair-on-chre-3492633/>).

Consequence for us: **any** Fast-Pair-like behaviour on a non-Pixel, non-GMS phone is bespoke code. Which
is the whole premise of `xearbudsd`.

### 2.6 Open references, ranked by usefulness to us

| repo / doc | role | what it actually gives |
|---|---|---|
| [smaeul/fhn-beacon-tools](https://github.com/smaeul/fhn-beacon-tools) | **Seeker**, Python/bleak | the only readable open implementation of the seeker-side crypto: anti-spoofing key acquisition, key-based pairing, local EID tracking without any Google API call. Best starting point for §2.3 |
| [librebuds/librebuds](https://github.com/librebuds/librebuds) | **product template**, Kotlin | rootless companion: `beacon/` (scanner, case-openings, popup rules/times, dedup, scan marker), `popup/` (window, presenter, model, art, videos, island), `overlay/` (island host/rules/window, connection slot), `companion/` (association store, presence rules, detection), `bt/` (link, RFComm factory, coalesced reader, ACL tracker, audio profiles), `service/`, `state/`, widgets, QS tile. This is our T0 blueprint, package by package |
| [BurgerZ/MiBudsM8](https://github.com/BurgerZ/MiBudsM8) | **Xiaomi buds DB** | firmware blobs + `firmwares/all.json` model index + changelogs across `china/` and `global/` (`k71cn/g`, `k75`, `k76`, `k77scn`, `l71c/g`, `l76`, `m75acn`, `n74ac`, `n75c`, `n76cn`, `n77cn/ipc/scn`, `n79gcn`, `o70cc`, `o71btc/c`, `o73`, `o74cn`, `o76gcn`, `o77cn/sc`, `p75cn`, `p76c/sc`, `p77c`, `p79ac/c`, `q74cc/ucn`, `q77sc` …). Model IDs and OTA container shapes; assets are Xiaomi's property — reference only, never vendored |
| [nrfconnect/sdk-nrf](https://github.com/nrfconnect/sdk-nrf) → `doc/nrf/external_comp/bt_fast_pair` | **Provider**, Zephyr | working adv `0xFE2C` + GATT + account keys + message stream on nRF52840; also how to register a device in the console |
| [esp-cpp/espp](https://esp-cpp.github.io/espp/ble/gfps_service.html) | **Provider**, ESP32 | `GfpsService` for ESP-IDF |
| [BreakMi (CHES 2022)](https://hexhive.epfl.ch/publications/files/22CHES.pdf) | **methodology** | EPFL's reversal of Xiaomi's proprietary BLE pairing/auth/transport for trackers: HCI snoop + mitmproxy + purpose-built spoofed peripherals mirroring services/characteristics/advertising; documents Pairing v1/v2 (`Key = SHA256(TR_A ‖ R)`) and the ecosystem's weaknesses. The closest published playbook for our step 1 |
| [WhisperPair](https://whisperpair.eu/whisperpair.pdf), CVE-2025-36911, [DIY_WhisperPair](https://github.com/SpectrixDev/DIY_WhisperPair), [whisperpair-poc-tool](https://github.com/aalex954/whisperpair-poc-tool) | security | how pairing-mode bypass and key-based-pairing weaknesses present in real firmware — useful both as a threat model and as a probe of what a provider will accept |
| [Bluetooth-Devices/xiaomi-ble](https://github.com/Bluetooth-Devices/xiaomi-ble), [freenetwork/ble-in-xiaomi](https://github.com/freenetwork/ble-in-xiaomi), [ble_monitor MiBeacon](https://home-is-where-you-hang-your-hack.github.io/ble_monitor/MiBeacon_protocol) | Xiaomi BLE | MiBeacon on the same company ID `0x038F`, encryption/payload conventions, service UUIDs `FE80`/`FE95`; `ble-in-xiaomi` notes Xiaomi's three 16-bit UUIDs of which `FE95` dominates in practice |
| [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) + its [BT protocol RE wiki](https://codeberg.org/Freeyourgadget/Gadgetbridge/wiki/BT-Protocol-Reverse-Engineering) | process | the mature community workflow for exactly this task, including reading handle-level ATT traffic (e.g. Huami `0x0038`) |
| [FNKG9527/fiil-headphone-protocol](https://github.com/FNKG9527/fiil-headphone-protocol) | protocol-doc model | CC-BY-SA-4.0 write-up of frame formats, 190-command table, verified logs — the *shape* our `docs/PROTOCOL.md` should take |

---

## 3. Scoping decisions for this project

### 3.1 Which protocol, really

"miuibluetooth" as a single protocol does not exist. On the wire there are at least three distinct things,
and the daemon must decide which it is implementing:

| layer | evidence | reach |
|---|---|---|
| **A. Discovery advertisement** under company ID `0x038F` | confirmed by `MiConnectFilter`'s `DeviceProbe`; it is how HyperOS knows "Xiaomi earbud nearby" and when to raise the card | enough for the **popup trigger** alone |
| **B. Control protocol over RFCOMM/GATT** between `com.mi.earphone` and the buds | the app exists on plain Android and drives battery/ANC/EQ/find-my; MiBudsM8's firmware+OTA tooling proves a documented-enough command set exists | needed for **everything after the popup** |
| **C. Xiaomi cloud / account binding** (pairing v1/v2 in BreakMi: `Key = SHA256(TR_A ‖ R)`, `SHA1(pub_k)` posted to the backend) | BreakMi, CHES 2022, for the fitness line; the earbud line plausibly mirrors it | **out of scope** — requires Xiaomi account, network, and is the part we must not depend on |

Layer A gets us a card. Layer B gets us a *useful* card. Layer C is what makes the vendor experience
"magic" and is precisely what a community daemon should refuse to reimplement. The daemon's promise is
therefore: **local-only, no Xiaomi account, no cloud, works in airplane mode with Wi-Fi off.**

### 3.2 Why the host-side patch route is unavailable

On a Xiaomi phone the cheap trick is FiilPods': forge markers, call `storeDeviceBattery`, inject a card
into `com.android.settings`, raise the island through `com.xiaomi.bluetooth`. On an AOSP-derived ROM there
is no `mi_connect_service`, no `connectionshare`, no `milink`, no Miuiix blur/`strong_toast_action`
StatusBar contract. The only host process worth touching is `com.android.bluetooth` itself, and even there
the payoff is narrower: silent bonding (`BLUETOOTH_PRIVILEGED` → `setPin`/`setPairingConfirmation`),
suppressing the stock pairing dialog, and writing battery into the stack so **Settings** shows a level.
Everything user-visible must be drawn by us.

That inverts the usual priority: the popup renderer, presence rules and notification/widget layer are the
product; the LSPosed injector is optional garnish. LibreBuds is the proof that the rootless path is the
right one to build first — it delivers case-open card + island + battery + ANC + widgets + QS tile with no
root at all.

### 3.3 Buds 3 specifics to confirm early

Three things about the Buds 3 family that change the design if they hold, and that step 1 should settle
definitively:

1. **Does it advertise `0xFE2C` at all?** Consumer reports conflict — some listings claim "fast pairing",
   and Xiaomi's own support pages describe Google Fast Pair for *REDMI* buds. If Buds 3 does emit a
   registered Model ID, then on a GMS phone the stock seeker already works and our job shrinks to the
   control surface (ANC/EQ/gestures), not the popup. Check with nRF Connect before writing any decoder.
2. **Does it advertise `0x038F` manufacturer data, or is discovery purely by name/UUID?** If discovery is
   name-only (`Xiaomi Buds 3`, `XiaoMi Buds 3`, `Redmi Buds …` variants), the trigger must be a fuzzy
   name+OUI table like MiConnectFilter's three-route recognition, not a payload parser.
3. **Which transport carries control?** SPP/RFCOMM, BLE GATT, or both. FIIL's experience (two independent
   channels, identical framing, device-dependent which one is alive) and Xiaomi's own `FE95` habit for
   wearables suggest we should implement both and auto-demote from the start rather than picking one.

### 3.4 Failure modes to design against now

1. **SELinux** — Bluetooth-domain processes cannot read `/data/local/tmp`; deliver config by broadcast +
   ContentProvider + pull-at-start, cache in the host's private dir, push changes live, never poll.
2. **Background scan death** — Doze, vendor battery optimisation, and the app-standby bucket. Mitigate with
   a real foreground service type, `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, and (if the ROM has it) a
   low-power/HW-offload scan filter; Xiaomi's own answer to this problem is CHRE, which is the pattern to
   imitate where the HAL allows.
3. **RPA rotation** — an address-keyed device registry produces a duplicate popup every rotation. Resolve
   identity via IRK where possible, otherwise key on (resolved model + account-key equivalent + name), and
   persist an association store the way LibreBuds does.
4. **Lockout counters** — Fast Pair providers hard-lock after 10 failed key-based pairing attempts for
   5 minutes. Assume the private protocol has analogous throttling: no timed brute force, no retry storms,
   exponential backoff, and a hard cap per session.
5. **Bonding without MITM** — WhisperPair (CVE-2025-36911) is the cautionary tale. Whatever we do for
   silent bonding must not downgrade to Just Works; keep Numeric Comparison and treat NoInput/NoOutput as
   a reason to abort.
6. **Hidden-method drift** — `A2dpService.sA2dpService` is gone on Android 17 in favour of
   `AdapterService.getA2dpService()`. Every reflection in the T1 injector needs 2–3 named fallbacks and a
   version-keyed table, or the daemon silently stops working on the next OTA.
7. **Late start** — connection-state callbacks only fire on transitions, so enumerate connected devices
   proactively at 0 / 1.5 / 5 s after service start.
8. **Malformed writes** — a bad frame on an OTA/write path can brick earbud firmware. All write commands
   behind an explicit opt-in, OTA behind a separate one, and MiBudsM8's firmware format studied but never
   auto-applied.

---

## 4. Concrete capture plan (the only genuinely unknown part)

Order matters: each step is cheap and narrows the search space for the next.

### 4.1 Zero-cost checks first (half a day, no tooling)

* **nRF Connect** on the test phone, scan with the Buds 3 in the case, lid open, then in pairing mode.
  Record: does `0xFE2C` service data appear? does `0x038F` manufacturer data appear? exact advertised name
  strings per state (closed / open / pairing / connected)? interval and RSSI behaviour? This single
  observation decides whether §3.3 item 1 makes the popup redundant.
* **GATT enumeration:** full service/characteristic dump with nRF Connect, including descriptors. Look for
  `FE95`/`FE80`, anything `FF1x`-shaped (FIIL's GATT channels were `0000ff17`/`0000ff18`), and any notify
  characteristic that fires unprompted — that is usually where battery reports live.
* **SDP/RFCOMM:** which UUIDs does the device publish on BR/EDR? `00001101-…` (standard SPP) plus any
  custom one. `adb shell sdptool browse <MAC>` once bonded.

### 4.2 Capture the official app's traffic (2–4 days, highest value)

Install [`com.mi.earphone`](https://play.google.com/store/apps/details?id=com.mi.earphone) (Xiaomi Earbuds)
on the test phone; it already speaks the protocol on generic Android.

* **Over-the-air ground truth:** Developer options → *Bluetooth HCI snoop log* → `adb bugreport` →
  extract `btsnoop_hci.log` → Wireshark (`btatt`, `btle`, `rfcomm`). Useful filters:
  `btatt.uuid == 0xfe2c`, `btle.ad.man == 0x038f`, `btatt.attr_type == 0x2a29`, `rfcomm`. This is exactly
  the technique BreakMi §9.2 used, and the paper's caveat applies: snoop on some controllers omits
  advertising, so pair it with an external sniffer.
* **External sniffer for advertising:** nRF52840 dongle + *nRF Sniffer for 2.4 GHz/BLE* → Wireshark, or
  Ellisys/Frontline if available. Needed to see advertisements the phone's own controller hides, and to
  catch the case where the earbuds advertise something the app never connects to.
* **Dynamic instrumentation:** Frida on `com.mi.earphone`, dumping decision points rather than everything:
  * `BluetoothLeScanner.startScan(List<ScanFilter>, ScanSettings, ScanCallback)` → print the filters.
    **This is the single most valuable artifact**: the filter set is the vendor's own definition of what
    identifies the device (service-data mask, manufacturer-data prefix, name pattern). It removes all
    guessing about the trigger.
  * `ScanCallback.onScanResult` / `onBatchScanResults` → full `ScanRecord`: raw bytes, every
    manufacturer-specific entry, service data, tx power, name.
  * `BluetoothSocket.connect`, `InputStream.read`, `OutputStream.write` → RFCOMM frames with timestamps.
  * `BluetoothGatt.writeCharacteristic` / `onCharacteristicChanged` → GATT frames both directions.
  * `BluetoothDevice.createBond`, `setPin`, `setPairingConfirmation`, `BluetoothAdapter.getRemoteDevice`.
  * Any `Cipher.getInstance` / `Mac.doFinal` / key-derivation calls, to locate the crypto boundary and
    learn whether the protocol encrypts at all. BreakMi found Xiaomi's tracker traffic unencrypted at the
    application layer, leaning on link-layer security — worth confirming per product line, not assuming.
* **MitM the app-to-cloud leg only if needed** (mitmproxy, as in BreakMi §9.2) — but per §3.1, layer C is
  out of scope; treat cloud findings as context, not as a dependency.

### 4.3 Hypothesis → falsification loop (1–2 weeks)

Build a spoofed peripheral that mirrors what the app expects, then bisect the payload one field at a time.
This is BreakMi's "spoofed BLE peripherals that mirror services, characteristics and advertising" approach,
and it is the only way to get causality rather than correlation.

* Hardware: nRF52840 (Zephyr, using `bt_fast_pair` as scaffolding) or ESP32 (ESP-IDF, `espp`
  `GfpsService`). Both stacks are already open, so we write payload logic, not stack logic.
* Method: start from a captured genuine advertisement, mutate one byte/field per run, and observe whether
  the app (or a borrowed HyperOS device, for reference) still recognises it. Maintain a matrix of
  field → effect. Expect at minimum: a model/product identifier, a battery or state field, a salt/counter,
  and something that defeats replay.
* Cross-check against MiBudsM8: its model index (`k71g`, `l71c`, `n75c`, `o71c`, `p76c`, `q74ucn`, …) and
  OTA headers give candidate encodings for the model identifier, which is normally the field that selects
  artwork and capability set in the UI.

### 4.4 What to write down

* `docs/PROTOCOL.md` — frame tables in the style of `fiil-headphone-protocol`: field, offset, width,
  endianness, observed values, confidence, and *which capture* proved it. Explicitly list unconfirmed
  items (FiilPods keeps an "unconfirmed" section; that is the difference between documentation and
  folklore).
* `caps/` — redacted `btsnoop_hci.log` excerpts and Wireshark display filters, no personal MACs.
* `tools/frida/*.js` — the capture scripts, kept runnable so findings stay reproducible.
* A regression corpus of frames with a JVM-testable decoder, following MiConnectFilter's pattern of a
  pure-logic core with unit tests (`test/FilterCoreTest.kt`) separated from Android glue.

---

## 5. Sources

Xiaomi quick connect / HyperOS injection:
* <https://github.com/Wang2035/MiConnectFilter> — `src/scope.list`, `DeviceProbe.kt`, `FilterCore.kt`, `build.sh`
* <https://github.com/FNKG9527/FiilPods> — `docs/IMPLEMENTATION.md`, `docs/PROTOCOL_FIIL.md`, `docs/DEVICE_TEST.md`, `docs/RELEASE_v3.0.0.md`
* <https://github.com/FNKG9527/fiil-headphone-protocol> · <https://github.com/FNKG9527/fiil-pods-pc>
* <https://github.com/1812z/OppoPods> · <https://github.com/Leaf-lsgtky/OppoPods> · <https://github.com/Leaf-lsgtky/OPPOLeaConnect>
* <https://github.com/Nshpiter/HuaweiPods> · <https://github.com/Art-Chen/HyperPods>
* <https://github.com/libxposed/api> · <https://github.com/miuix-kotlin-multiplatform/miuix>
* <https://github.com/Xposed-Modules-Repo/io.github.wang2035.miconnectfilter>

Xiaomi earbuds ecosystem:
* <https://github.com/BurgerZ/MiBudsM8> — model/firmware database (assets remain Xiaomi's property)
* <https://play.google.com/store/apps/details?id=com.mi.earphone> — official "Xiaomi Earbuds" app
* <https://www.mi.com/global/support/article/KA-112729/> — Xiaomi's own Fast Pair description for REDMI Buds
* <https://github.com/Bluetooth-Devices/xiaomi-ble> · <https://github.com/freenetwork/ble-in-xiaomi>
* <https://home-is-where-you-hang-your-hack.github.io/ble_monitor/MiBeacon_protocol>
* <https://github.com/eschava/node-red-contrib-xiaomi-ble>

Fast Pair:
* <https://developers.google.com/nearby/fast-pair/specifications/introduction> — plus `service/provider`,
  `characteristics`, `service/gatt`, `bledevice`, `bledevicewithoutinternalchannel`,
  `service/modelregistration`, `appendix/cryptotestcases`, `extensions/*`
* <https://developers.google.com/nearby/fast-pair/companion-apps>
* <https://developers.google.com/nearby/fast-pair/fast-pair-certification-guideline>
* <https://developers.google.com/nearby/fast-pair/chipsets> · `fast-pair-faq` · `fast-pair-known-issues`
* <https://www.androidauthority.com/xiaomi-fast-pair-on-chre-3492633/> — CHRE-offloaded scanning

Reference implementations:
* <https://github.com/smaeul/fhn-beacon-tools> — `extract_anti_spoofing_key.py`, `fhn_provision.py`, `fhn_track.py`
* <https://github.com/librebuds/librebuds> · <https://github.com/librebuds/librebuds-windows>
* <https://github.com/nrfconnect/sdk-nrf> → `doc/nrf/external_comp/bt_fast_pair/core.rst`
* <https://esp-cpp.github.io/espp/ble/gfps_service.html>
* <https://github.com/DiamondRoPlayz/FastPair-Models>
* <https://codeberg.org/Freeyourgadget/Gadgetbridge>

Security literature / methodology:
* <https://hexhive.epfl.ch/publications/files/22CHES.pdf> — BreakMi, CHES 2022 (§3.1 pairing, §9 methodology)
* <https://whisperpair.eu/whisperpair.pdf> — Fast Pair security analysis; CVE-2025-36911
* <https://github.com/SpectrixDev/DIY_WhisperPair> · <https://github.com/aalex954/whisperpair-poc-tool>
* <https://arxiv.org/html/2108.07190v1> — "Happy MitM", Android Bluetooth pairing behaviour
* <https://codeberg.org/Freeyourgadget/Gadgetbridge/wiki/BT-Protocol-Reverse-Engineering>
* <https://dontvacuum.me/talks/DEFCON26/DEFCON26-Having_fun_with_IoT-Xiaomi.pdf>
* <https://reverse-engineering-ble-devices.readthedocs.io/en/latest/>
* <https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/Assigned_Numbers/out/en/Assigned_Numbers.pdf> — `0x038F` = Xiaomi Inc.

Android internals:
* <https://android.googlesource.com/platform/packages/modules/Bluetooth> — `android/app/src/com/android/bluetooth/*`
* <https://android.googlesource.com/platform/frameworks/base/+/kitkat-release/core/java/android/bluetooth/BluetoothAssignedNumbers.java>
* BtHelper mirrors (e.g. <https://github.com/ArrowOS/android_packages_modules_Bluetooth_android_BtHelper>)
  — card/battery/device-details helper; **not** Fast Pair
