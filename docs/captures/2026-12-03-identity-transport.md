> Co-created with Qwen 3.8

# Capture 2026-12-03 (2) — model identity, transport, capability table

Obtained without any external tooling, from root on the test phone itself: `dumpsys bluetooth_manager`,
the official app's own SQLite database, a parsed HCI snoop log, and a static string survey of the app's
DEX. Phone: Nothing Phone (3a) Pro (`A059P`), Android 17, build `C5.0-261106-1007`, MTK, SukiSU/KernelSU.
App: `com.mi.earphone` v1.39.0i (versionCode 139000), installed for the buds' own use.

This document closes open questions 1, 2 and 4 from
[2026-12-03-xiaomi-buds3-adv.md](2026-12-03-xiaomi-buds3-adv.md) and corrects one claim made there.

> **Superseded in part.** The next capture,
> [2026-12-03-rcsp-framing.md](2026-12-03-rcsp-framing.md), recovers the wire format by static analysis of
> the same app and overturns three things written here: (a) `0xFD2D` **is** Xiaomi's — it is
> `UUID_SPP_MIUI`, assembled at runtime from `SERVICE_UUID = 64813`, so a literal-string grep could not
> find it and I wrongly handed it to nRF Connect; (b) control is not "RFCOMM, not GATT" — both transports
> exist and carry one framer (`AF00`/`AF05`/`AF06` on the GATT side); (c) `func_id` is not an unresolved
> cloud-only identifier, it maps onto `CommonConfig` types on the settings plane. §1 (the `(vid, pid)`
> identity), §2 (the ownership beacon) and §5 (the 26-model index) stand unchanged.

---

## 1. The model identifier is a `(vid, pid)` pair, and it lives in the scan response

The app's `device` table row for the paired buds:

| column | value |
|---|---|
| `showName` | Xiaomi Buds 3 |
| `address` | `14:0A:29:13:53:29` |
| `vid` | **10007** |
| `pid` | **20523** |
| `model` | `miwear.headphone.k75g` |
| `pattern` | `k75g` |
| `pdid` | 9979 |
| `extraInfo` | `{"conn_channel":1,"conn_type":2,"default_color":1,"headphone_type":0,"miuiQuickLinkVersion":1,"ota_type":1,"sale_model":"M2111E1"}` |

Arithmetic that resolves the previous capture's central mystery:

* `10007 = 0x2717`. The scan-response block that nRF Connect labelled "Manufacturer data, company ID
  `0x1727`, Reserved ID" is `FF 27 17 …` — i.e. **Xiaomi's own `vid` written big-endian into the
  company-ID slot**. The SIG list really has nothing at `0x1727`; the device is not announcing a company
  ID at all.
* `20523 = 0x502B`. The bytes `50 2B` appear in the same block.

So the scan response decomposes as:

```
0D  FF   27 17   08   03   02   50 2B   29 13 53 29   00
len type  vid(BE)      ·    ·    pid(BE)  BD_ADDR[2..5]  ·
```

`29 13 53 29` is BD_ADDR[2..5] verbatim — the "strong hypothesis" in the previous document is now
**established**. The remaining `08 03 02 … 00` prefix/suffix are still unassigned (hypothesis: length,
subtype and a trailing flags byte).

**Consequences, all architectural:**

1. The advertisement *cannot* carry the model — it is full at 31 bytes and holds no `pid`. Model
   resolution therefore requires the scan response, so the daemon must always request
   `CALLBACK_TYPE_ALL_MATCHERS` with `reportDelay(0)` and must never rely on advertisement-only data.
2. Any hardware-offload filter must key on `0x038F` (advertisement) and the model match happens in
   software afterwards. A filter on `0x2717` would evaluate against the advertisement and match nothing.
3. `vid` doubles as a **command-space selector**. The app's DEX contains
   `THIRD_PARTY_VENDOR_ID_2717`, `-convert2Vendor2717Command- invalid productID:`,
   `-convert2Vendor05D6Command- invalid productID:` and `-convert2ZiMiCommand- invalid productID:` —
   i.e. one generic command layer with per-vendor translators. Expect the wire framing to differ by
   `vid`, not by model name. This is the FIIL "several incompatible command spaces" pattern, confirmed
   present in Xiaomi's own app.

## 2. The advertisement embeds the host address — it is an ownership beacon

Host BD_ADDR on this phone is `XX:XX:XX:FE:C8:4E` (prefix withheld). The `0x038F` payload is:

```
16   01   09   86 4E 9E 9E 37 4E C8 FE   0A 14 29 29 53 13   39   01 02 03 04 05 06
len  ver  f1=9 └────── 9-byte field ─────┘ └─ addr permute ─┘  ?    6-byte tail
```

* **Established:** bytes 8–10 (`4E C8 FE`) are the host address's last three octets reversed. A 3-byte
  exact match is 2⁻²⁴ — not coincidence. The `0x038F` beacon therefore names *the phone it belongs to*.
* **Established:** bytes 11–16 (`0A 14 29 29 53 13`) are a permutation of the buds' own BD_ADDR — the
  multisets are identical (`0A 13 14 29 29 53`). Byte 17 (`39`) = BD_ADDR[5] + 0x10 — candidate sibling
  bud address, still a hypothesis.
* **Established:** byte 1 (`01`) equals `extraInfo.miuiQuickLinkVersion` = 1 for this model.
* **Established:** byte 0 (`0x16` = 22) is the length of everything after it (24 − 2 = 22), so the block
  is `[len][version][fields…]`.
* **Established:** byte 2 (`09`) is the length of the following 9-byte field.
* Unexplained: the 9-byte field's entropy (`86 4E 9E 9E 37` + the host tail) and the `01 02 03 04 05 06`
  tail. Candidates: derived ownership token + reserved/template bytes.

**Reading:** functionally this is Xiaomi's equivalent of Fast Pair's *Account Key Filter* — a compact
"this device is owned by that host" beacon, which is why HyperOS can raise a card for a bonded device
without any pairing exchange.

**Falsifiable prediction (cheap, one capture):** in pairing mode, before any host owns the buds, the
host-derived bytes must be absent or zeroed and the payload shorter. If it stays identical, the
ownership reading is wrong.

## 3. Transport is BR/EDR RFCOMM, not GATT

* `dumpsys`: the buds are `[ DUAL ]`, `ACL BR/EDR:Y LE:N`, BR/EDR encrypted (keySize 16). No LE link
  exists while audio is streaming → control cannot be GATT.
* Cached BR/EDR UUIDs: `0x110B` (A2DP), `0x110E` (AVRCP), `0x111E` (HFP), plus the placeholder
  `66666666-6666-6666-6666-666666666666`.
* Socket events in the same dump: RFCOMM `STATE_CONNECTED` on **SCN 30, MTU 990** for
  `0000fd2d-0000-1000-8000-00805f9b34fb`; also attempts on `00001101-0000-1000-8000-008584d01810` and the
  standard `00001101-0000-1000-8000-00805f9b34fb`.
* **Caution, established — RETRACTED below.** `0xFD2D` is *not* Xiaomi's channel. It does not appear
  anywhere in the app's DEX, and the device's interacting-packages list contains `no.nordicsemi.android.mcp`
  (nRF Connect) — that socket was the user's own experiment. What the app *does* contain literally is
  `00001101-0000-1000-8000-00805f9b34fb`, `00001101-0000-1000-8000-008584d01810`,
  `00000000-0000-1000-8000-00805F9B34FB` and the log format `===>createRfcommSocket uuid:`, so the app
  opens RFCOMM by UUID and the **`…008584d01810` SPP variant is the prime candidate for Xiaomi's control
  channel** (it is non-standard, and it is in the app).
  > **Wrong. Kept here because the mistake is instructive.** `0xFD2D` *is* Xiaomi's, and it is the *first*
  > UUID the app dials: `BluetoothConstant.SERVICE_UUID = 64813 = 0xFD2D` with
  > `UUID_SPP_MIUI = "0000" + intToHexString(SERVICE_UUID) + "-0000-1000-8000-00805f9b34fb"`. Because the
  > constant is composed at runtime from an integer, a literal string grep over the DEX cannot possibly
  > find it — absence from that grep was never evidence. The dumpsys socket (SCN 30, MTU 990) was
  > supporting evidence all along and I read it backwards. Lesson for the whole effort: **search for the
  > numbers and for the builder functions, not only for formatted literals.** Full correction, including
  > the real dial order, in [rcsp-framing §6](2026-12-03-rcsp-framing.md).
* `extraInfo.conn_channel = 1`, `conn_type = 2` — enum values, mapping unknown.

## 4. Capability set for `k75g` (Xiaomi Buds 3)

`device_config.func_list` for this model, verbatim, with reading:

| `group_id` | `func_id` | `extra_data` | reading |
|---|---|---|---|
| 1 | 1001 | `{}` | unknown |
| 1 | 1004 | `{"tws_gear":[0,1]}` | TWS / mono selection |
| 1 | 1006 | `{"tws_gear":[1,0,2,4]}` | second TWS-valued control |
| 3 | 3002 | `{}` | unknown |
| 3 | 3003 | `{"icon":[white,black urls]}` | per-colour artwork |
| 3 | 3004 | `{}` | unknown |
| 4 | 4003 | `{"click_action":[0,6],"noise_ctrl":[1,2,3],"awaken_voice":true}` | **noise control (3 modes) + gesture slot + voice assistant** |
| 4 | 4004 | `{"click_action":[3,4]}` | gesture slot |
| 4 | 4005 | `{"click_action":[2,5]}` | gesture slot |

`group_id` behaves like a category (1 = device/TWS, 3 = identity/artwork, 4 = controls). `noise_ctrl`
`[1,2,3]` is the ANC/transparent/off triple the popup wants first. `click_action` lists are the legal
assignments per gesture slot — exactly the table a settings UI needs, and it arrived from the cloud, not
from the device.

**Do not assume `func_id` is a wire opcode.** It is the cloud capability identifier; the mapping onto
RFCOMM commands is still the open part.

## 5. Model index — the numeric `(vid, pid)` table

26 rows synced into the app. `android_ver` is the minimum app version that knows the model.

| `pattern` | name | `vid` | `pid` | `pid` hex | `pdid` | min app |
|---|---|---|---|---|---|---|
| k75g | Xiaomi Buds 3 | 10007 | 20523 | 0x502B | 9979 | — |
| L76g | Redmi Buds 4 Pro | 23117 | 59919 | 0xEA0F | 9444 | — |
| L77g | Redmi Buds 4 | 10007 | 20535 | 0x5037 | 9445 | — |
| k73a | Xiaomi Buds 3T Pro | 10007 | 20525 | 0x502D | 9980 | — |
| l71g | Xiaomi Buds 4 Pro | 10007 | 20539 | 0x503B | 9883 | — |
| k75s | Xiaomi Buds 3 Star Wars | 10007 | 20570 | 0x505A | 11520 | — |
| m79arg | Redmi Buds 4 Active | 10007 | 20575 | 0x505F | 12244 | — |
| n77g | Redmi Buds 5 | 10007 | 20597 | 0x5075 | 15517 | 1.16.0 |
| n76g | Redmi Buds 5 Pro | 10007 | 20589 | 0x506D | 14805 | 1.16.0 |
| n75g | Xiaomi Buds 5 | 10007 | 20610 | 0x5082 | 17347 | 1.20.0 |
| n79g | Redmi Buds 6 Active | 10007 | 20617 | 0x5089 | 17719 | 1.19.0 |
| n79ag | Redmi Buds 6 Lite | 10007 | 20619 | 0x508B | 17721 | — |
| n74ag | Xiaomi OpenWear Stereo | 10007 | 20608 | 0x5080 | 17128 | — |
| n79bg | Redmi Buds 6 Play | 10007 | 20635 | 0x509B | 19804 | — |
| o77g | Redmi Buds 6 | 10007 | 20640 | 0x50A0 | 20732 | 1.23.0 |
| o77g | Xiaomi Buds 5 Pro Wi-Fi | 10007 | 20652 | 0x50AC | 21039 | 1.25.0 |
| o71btg | Xiaomi Buds 5 Pro | 10007 | 20660 | 0x50B4 | 22768 | 1.25.0 |
| o76g | Redmi Buds 6 Pro | 10007 | 20638 | 0x509E | 20831 | 1.24.0 |
| p76g | REDMI Buds 8 Pro | 10007 | 20709 | 0x50E5 | 26914 | — |
| p79g | REDMI Buds 8 Active | 10007 | 20706 | 0x50E2 | 27032 | — |
| o74g | Xiaomi OpenWear Stereo Pro | 10007 | 20695 | 0x50D7 | 25844 | 1.29.0 |
| P75 | Xiaomi Buds 6 | 10007 | 20715 | 0x50EB | 28252 | 1.31.0 |
| o70cg | REDMI Headphones Neo | 10007 | 20720 | 0x50F0 | 33104 | 1.33.0 |
| — | REDMI Buds 8 Lite | 10007 | 20719 | 0x50EF | 28424 | 1.31.0 |
| — | Xiaomi Clip | 10007 | 20700 | 0x50DC | 39002 | — |
| — | REDMI Buds 8 | 10007 | 20723 | 0x50F3 | 30153 | — |

Observations:

* `vid` is **10007 for everything except Redmi Buds 4 Pro (23117 = 0x5A2D)** — so `vid` separates command
  spaces, not brands. One translator covers the whole catalogue.
* `pid` values are dense in the 0x50xx band → a 16-bit product counter inside one vendor namespace, and a
  natural key for the daemon's model table (far more robust than name matching, which this device cannot
  even support: no Local Name in the record).
* Two rows share `pattern = o77g` with different `pid`s → `pattern` is not unique; key the registry on
  `(vid, pid)`.
* `usb_model` is null for all 26 → the protocol is not reachable over USB; wireless only.

## 6. HCI snoop on this ROM is truncated — correction to the capture plan

The log at `/data/misc/bluetooth/logs/btsnooz_hci.log` is Android's **compressed btsnooz** variant, and
the filtering is on:

```
persist.bluetooth.btsnoopdefaultmode = disabled
bluetooth.INIT_gd_hal_snoop_logger_filtering = true
bluetooth.INIT_gd_hal_snoop_logger_socket    = true
```

Parsed with a 60-line btsnoop reader: 1747 records, **312 truncated** (`included_length <
original_length`), and *every* ACL record is capped at 15 captured bytes against originals up to 46 —
i.e. HCI header (4) + L2CAP header (4) + 7 payload bytes. Enough to see a CRLF-terminated `AT+…`-shaped
exchange, useless for protocol content.

**Action:** to read the private protocol over RFCOMM, either set the snoop mode to `full` and restart the
Bluetooth stack (drops audio for a few seconds), or sniff externally. Recording this here because the
roadmap assumed "HCI snoop is free".

### Second correction to the previous capture

The 16:34–16:45 window contains **zero** `0x038F` reports. The only LE advertiser in it is a *neighbour's*
Fast Pair device: service data `0xFE2C`, payload `00 00 34 FF FF FF`, Tx power −5, **empty scan
response**, random address that rotates mid-window (`ea:b5:92:cd:2b:62` → `ff:04:92:cd:2b:62`, low four
octets unchanged).

So the earlier claim "the buds beacon continuously while bonded and connected, therefore there is no
narrow capture window" is **not supported** by this data. Two non-exclusive explanations, both plausible
and both needing a test:

1. **Offload filter shape.** The system's own scan for the buds is registered as
   `SCAN_MODE_LOW_POWER`, `CALLBACK_TYPE_FIRST_MATCH|LOST`, `MATCH_MODE_AGGRESSIVE`, `NUM_MATCHES_FEW`,
   `Filter: [ DeviceAddress=14:0A:29:13:53:29 ]` — a reconnect tracker that reports a match once, not a
   stream. The advertisements may still fly through the air while the host simply isn't told about them.
2. **The beacon really stops** once A2DP is streaming.

That also means the "100 ms" reading in nRF Connect was most likely the *scan* period rather than the advertising
interval. Treat the advertising cadence as **unknown** until re-measured with a passive sniffer or a
second phone running software scan.

This reopens the Doze/timing question that the previous document declared closed, and it strengthens the
recommendation: the daemon needs **both** an offload `FIRST_MATCH|LOST` tracker keyed on `0x038F` for
presence and a software scan for the payload, exactly the LibreBuds `beacon/` split.

## 7. What is still unknown

> **Answered since.** Items 1, 2 and 5 below are resolved by
> [2026-12-03-rcsp-framing.md](2026-12-03-rcsp-framing.md), written the same day by decompiling the app
> instead of capturing it: the framing is RCSP (`FE DC B8 | flags | opCode | paramLen BE | payload | 11`),
> the dial order is `0xFD2D` → `…008584d01810` → plain SPP, and `func_id` maps to `CommonConfig` types on
> the `0xF2`–`0xF4` settings plane. Items 3 and 4 remain open — they need radio observation, not code.

Ranked by how much of the design each one gates:

1. ~~**The RFCOMM command framing** — the only real blocker left.~~ Resolved without a snoop, by static
   analysis of `com.xiaomi.aivsbluetoothsdk.protocol.rcsp.*`.
2. ~~**Which UUID the app actually dials.**~~ Resolved: three, in a fixed order, and `0xFD2D` is first —
   see the retraction in §3.
3. **State-dependence of the `0x038F` payload** (pairing mode vs owned-by-host), per §2's prediction.
4. **Advertising cadence and connectability per state**, per §6.
5. ~~**`func_id` → wire opcode mapping.**~~ Resolved, and the premise was wrong: `func_id` is not an opcode
   at all. Kept as a method note: static reading of the app's command-conversion classes was indeed the
   cheapest step, and it beat a sniffer we could not have run cleanly. Findings stayed in tables, never as
   copied code.
