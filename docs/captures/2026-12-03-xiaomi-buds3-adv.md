> Co-created with Qwen 3.8

# Capture 2026-12-03 — Xiaomi Buds 3, LE advertisement + scan response

Source: nRF Connect for Mobile (RU locale), SCANER tab, no filter, device BONDED, RSSI −44 dBm,
reported interval 100 ms. RAW string supplied by the device owner. Redacted: nothing sensitive beyond a
single BD_ADDR, which is the owner's own hardware.

> **Superseded in part.** Follow-up capture
> [2026-12-03-identity-transport.md](2026-12-03-identity-transport.md) resolves open questions 1, 2 and 4
> below and corrects two claims made here: the `0x1727` block is *not* a company ID at all (it is Xiaomi's
> `vid = 10007 = 0x2717` written big-endian, next to `pid = 20523 = 0x502B`), and the "beacons
> continuously while bonded" reading of the 100 ms figure is unsupported — the snoop window shows zero
> `0x038F` reports because the system's own scan for this device is a `FIRST_MATCH|LOST` offload tracker.
> Where this document says "hypothesis", that one says "established".

## Raw

```
02 01 1A 1B FF 8F 03 16 01 09 86 4E 9E 9E 37 4E C8 FE 0A 14 29 29 53 13 39 01 02 03 04 05 06
0D FF 27 17 08 03 02 50 2B 29 13 53 29 00
```

45 bytes total.

## Packet boundary — established, not guessed

Legacy (non-extended) advertising data is capped at **31 bytes**. Splitting by AD-structure lengths:

| structure | bytes | length field | consumed | cumulative |
|---|---|---|---|---|
| Flags | 0–2 | `02` | 3 | 3 |
| Manufacturer Specific Data (`0x038F`) | 3–30 | `1B` = 27 | 28 | **31** |
| Manufacturer Specific Data (`0x1727`) | 31–44 | `0D` = 13 | 14 | 45 |

The first two structures fill the legacy advertisement to **exactly** 31 bytes. Therefore:

* **Facts:** `0x038F` block is in the *advertisement*; `0x1727` block is in the *scan response*.
  nRF Connect merges both into one list, which is why the earlier GATT-only view looked empty and why the
  payload appeared to exceed the 31-byte limit.
* **Consequence 1 — the advertisement has zero free space.** The device cannot add any field to the
  advertisement without evicting something. So no per-state detail (battery, ANC, wear) can ride in the
  advertisement; it must come from the scan response or, more likely, from a connection. The scanner's job
  is therefore narrow: detect, don't decode.
* **Consequence 2 — hardware filters must key on `0x038F` only.** Android merges scan response into the
  `ScanRecord` in software, but an offload/HW filter is evaluated by the controller against the
  advertisement payload. A filter on `0x1727` risks silently matching nothing while a software filter on
  the same bytes works — the worst class of bug, because it reproduces on one chipset and not another.
  `0x038F` is in the advertisement, so it is the correct and the only HW-safe key.

## Decoded fields

| off | bytes | field | status |
|---|---|---|---|
| 1–2 | `01 1A` | AD type Flags = `0x1A`: LE **General Discoverable**, BR/EDR **supported** (bit2 clear), simultaneous LE+BR/EDR for controller and host | established; matches the GUI's "CLASSIC and LE" |
| 5–6 | `8F 03` | company ID `0x038F` = **Xiaomi Inc.** (little-endian) | established |
| 7 | `16` | tag / opcode candidate (=22) | hypothesis |
| 8 | `01` | version or subtype | hypothesis |
| 9 | `09` | length of next field (=9) | hypothesis, but see the arithmetic below |
| 10–18 | `86 4E 9E 9E 37 4E C8 FE 0A` | 9 high-entropy bytes — candidate stable identifier / key material | hypothesis |
| 19–24 | `14 29 29 53 13 39` | 6 address-shaped bytes — candidate identity/address field | hypothesis |
| 25–30 | `01 02 03 04 05 06` | monotonic-looking sequence — candidate counter | hypothesis |
| 33–34 | `27 17` | company ID `0x1727`, **unallocated** in the SIG list (nRF Connect prints "Reserved ID") | established that it is unallocated |
| 35–44 | `08 03 02 50 2B 29 13 53 29 00` | 10-byte payload, scan response | structure unknown |

The 3+9+6+6 decomposition of the 24-byte `0x038F` payload is the leading shape because it accounts for all
24 bytes with no remainder: `16`(tag) `01`(ver) `09`(len) + 9 + 6 + 6 = 24. Competing reading: `16` as a
length covering the following 22 bytes, which leaves byte 30 (`06`) orphaned — less likely, hence the
ordering above.

## Address observations

Observed BD_ADDR: `14:0A:29:13:53:29`.

* **Established:** bit 47 of `0x14` is 0 → this is a **public** device address, not a random one. So in this
  state the device is not rotating its LE address, and it is advertising with General Discoverable flags
  *while bonded and connected*, at 100 ms. Two consequences: (a) the daemon's device registry can key on the
  MAC without IRK resolution for this device; (b) there is no narrow "lid-open" capture window — the beacon
  is continuous, which removes the Doze/timing problem that would otherwise dominate the design.
* **Hypothesis (strong, cheap to test):** bytes 40–43 of the record (`29 13 53 29`) are BD_ADDR[2..5]
  verbatim and in order. A 4-byte exact match is not plausibly random, so the scan-response payload embeds
  part of the identity address. This mirrors Fast Pair, which carries the provider's identity address inside
  the key-based-pairing payload for exactly the same reason.
* **Hypothesis (weak):** bytes 19–24 (`14 29 29 53 13 39`) share 5 of 6 bytes with the BD_ADDR as a
  multiset (`0A` ↔ `39` being the only difference), i.e. a scrambled address field — possibly the *second*
  bud's address, since TWS pairs commonly derive the sibling address by a small offset (`29`→`39` = +0x10).
  Do not build on this until a second capture distinguishes it.

## `0x1727` — why an unallocated company ID matters

Two manufacturer-data blocks with different company IDs in one record is legal. An unallocated ID is a
distinctive fingerprint: nothing else in the air will emit it. The plausible explanation is that the bud's
firmware is a two-layer stack — Xiaomi's application layer plus the silicon vendor's own beacon (BES,
JieLi, Airoha and similar ship SDK beacons under placeholder IDs) — and the scan response carries the
latter.

Test: capture other Xiaomi/Redmi models. If `0x1727` correlates with chipset rather than model, it is SDK
noise and should be ignored by the filter; if it appears only on Buds 3, it is a usable secondary
discriminator and possibly the field that selects artwork in HyperOS.

## Open questions, ranked by how much they change the design

1. **Is the 9-byte field (`10`–`18`) stable across packets?** Stable → it is the model/product identifier and
   becomes the filter's signature. Changing → it is a salt/rolling value, cannot be a signature, and the
   filter must fall back to tag + address field. *Cost: one more packet.*
2. **Is `01 02 03 04 05 06` a counter?** Compare two packets ~10 s apart (≈100 advertisements). Consistent
   delta → counter, useful for freshness/replay detection, useless as a signature. Identical → constant.
   *Cost: same capture as (1).*
3. **Does the payload change between states?** Capture closed lid / open lid / pairing mode / connected.
   A state-dependent field is the actual popup trigger, and finding it is the whole point of the exercise.
   *Cost: three captures.*
4. **Which transport carries control?** GATT showed only `0x1800`/`0x1801`, so expect RFCOMM/SPP.
   `adb shell sdptool browse 14:0A:29:13:53:29` and look for a non-standard 128-bit UUID beside the
   standard `00001101-0000-1000-8000-00805F9B34FB`. *Cost: one command, needs the device bonded.*

## Scanner contract implied by this capture

Concrete enough to implement now, before any further reversing:

```kotlin
// HW-offload-safe: keys on data that is provably in the advertisement
val filter = ScanFilter.Builder()
    .setManufacturerDataId(0x038F)          // company ID as Int, Android handles endianness
    .build()

val settings = ScanSettings.Builder()
    .setScanMode(SCAN_MODE_LOW_POWER)
    .setMatchMode(SCAN_MATCHMODE_AGGRESSIVE)
    .setCallbackType(SCAN_CALLBACK_TYPE_ALL_MATCHERS)   // device beacons continuously while bonded
    .build()
// reportDelay(0) — we need per-packet edges for "case opened" detection
```

Rules carried over from the module survey and reaffirmed here:

* Do **not** filter on `0x1727` (scan-response-only → unreliable under HW offload).
* Do **not** filter on name: the record carries **no** Complete Local Name (`N/A` in the GUI). Name-based
  recognition is unavailable for this device, which retires the "fuzzy name table" branch of the plan.
* Merge advertisement and scan response before parsing, and assert the 31-byte boundary rather than
  trusting the merged blob — the same trap that produced the "45-byte advertisement" reading.
* Fail open: an unexpected payload length must be logged and ignored, never crash the scanner.

## Reproducibility

Wireshark display filters for the equivalent `btsnoop_hci.log`:

```
btle.ad_structure.type == 0xff && btle.manufacturer_specific.company_id == 0x038f
btle.adv_data                          # advertisement only, excludes scan response
btle.scan_rsp                          # scan response only
```
