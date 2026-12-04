Co-created with Qwen 3.8

# Capture 2026-12-03 (3) — RCSP: the wire format is fully recovered

This closes the last blocker. The control protocol has a name: **RCSP** (Xiaomi's own
`com.xiaomi.aivsbluetoothsdk.protocol.rcsp.*`, 152 classes). Everything below came from a static read of
`com.mi.earphone` v1.39.0i — `jadx` decompile of `base.apk` (10 909 classes, 232 partial failures, good
enough), plus the app's own SQLite and `dumpsys`. No traffic capture was needed, no Xiaomi system APK, no
copied code: this document is tables and byte layouts only.

Carries over from [2026-12-03-identity-transport.md](2026-12-03-identity-transport.md): identity is
`(vid, pid) = (0x2717, 0x502B)` for Xiaomi Buds 3, transport is BR/EDR RFCOMM, the `0x038F` advertisement
is an ownership beacon.

---

## 1. Frame layout

Established from the encoder (`f7/f.java: E()`) and the decoder (`G()`), which agree byte for byte.

```
offset  len  field                notes
------  ---  -------------------  -------------------------------------------------
0        3   magic                FE DC B8        (constants -2, -36, -70 signed)
3        1   flags                bit7 = 1 command / 0 response
                                  bit6 = 1 "a response is expected"
                                  bits0-2 = targetApp (0..7)
4        1   opCode               see §2
5        2   paramLen             big-endian uint16, length of the payload only
7        N   payload              N = paramLen
7+N      1   terminator           EF
```

Total frame length = `paramLen + 8`. There is **no CRC and no checksum** — the terminator is a bare
`0xEF`, and the deframer resynchronises by scanning for the magic. All multi-byte integers in the payload
are big-endian (`int2byte2`, `intToBigBytes`, `bytesToInt` are all MSB-first; the one little-endian helper,
`intToBytes`, is not used on this path).

Payload internals, by direction:

| direction | bytes 0..k of payload |
|---|---|
| command | `[opCodeSn:1]` then, if `opCode == 0x01`, `[xmOpCode:1]`, then the parameter block |
| response | `[status:1]` then `[opCodeSn:1]` (or `[xmOpCode:1]` when `opCode == 0x01`), then the response block |

`opCodeSn` is a sequence number echoed by the response — that is how a request is correlated, since there
is no transaction ID field. `status == 0` means success (`STATUS_SUCCESS`), and the full status table is in
§4.

**Flag byte, checked against the encoder.** `f7/f.java` builds it as
`(type == 1 ? 0x80 : 0) | (hasResponse == 1 ? 0x40 : 0) | targetApp`, and for every
`CommandWithParamAndResponse` it sets `hasResponse = 1` (line 2113). So `GET_TARGET_INFO` leaves the host
with `flags = 0xC4`, not `0x84`: command + reply expected + role 4. A frame without the reply bit is only
valid for fire-and-forget packets. This matters for the smoke test byte string.

### Streaming / deframing

`z(ByteBuffer, byte[])` is the framer. Behaviour worth copying exactly:

* a 4096-byte carry buffer holds a partial frame between reads;
* search for `FE DC B8`, then read `paramLen` at `magic+5`;
* if `magic+5+paramLen` exceeds the buffer → keep the bytes from the magic onward, wait for more;
* if the byte at `magic+7+paramLen` is not `0xEF` → advance **one byte** and rescan (not to the next
  magic — a false `FE DC B8` inside a payload is handled by walking);
* frames are concatenated freely inside one RFCOMM read, and one frame may span several reads;
* the receive thread reads into `byte[4096]` and sleeps 30 ms when `read()` returns ≤ 0.

`DEFAULT_PROTOCOL_MTU = 512`, `OTA_PROTOCOL_MTU = 516`, `DEFAULT_SEND_CMD_TIMEOUT = 2000 ms`,
`CONNECT_TIMEOUT = 60000 ms`, `FIXED_PARAM_LEN = 5`.

## 2. Opcode table

From `com.xiaomi.aivsbluetoothsdk.constant.Command` (48 constants, values verbatim).

| opCode | name | what it does |
|---|---|---|
| `0x01` | `CMD_DATA` | generic data carrier; the only opcode that uses `xmOpCode` as a sub-opcode |
| `0x02` | `CMD_GET_TARGET_INFO` | **the query we need first** — device info TLV, incl. battery and `(vid, pid)` |
| `0x03` | `CMD_REBOOT_DEVICE` | |
| `0x04` | `CMD_NOTIFY_DEVICE_APP_INFO` | |
| `0x05` | `CMD_SETTINGS_COMMUNICATION_MTU` | deprecated param class, 2-byte MTU |
| `0x06` | `CMD_DISCONNECT_CLASSIC_BLUETOOTH` | |
| `0x07` | `CMD_F2A_EDR_STATUS` | |
| `0x08` | `CMD_SET_TARGET_INFO` | raw byte param |
| `0x09` | `CMD_GET_DEVICE_RUN_INFO` | |
| `0x0A` | `CMD_NOTIFY_COMMUNICATION_WAY` | tells the buds which transport/link the host picked |
| `0x0B` | `CMD_WAKEUP_CLASSIC_BLUETOOTH` | |
| `0x0C` | `CMD_NOTIFY_PHONE_VIRTUAL_ADDR` | hands the host address to the device — see §6 |
| `0x0D` | `CMD_NOTIFY_F2A_BT_OP` | |
| `0x0E` | `CMD_REPORT_DEVICE_STATUS` | **device-initiated push**: battery, ANC, wear, media |
| `0x0F` | `CMD_NOTIFY_DEVICE_UNBOUND` | |
| `0x10` | `CMD_NOTIFY_A2F_STATUS` | |
| `0x42` | `CMD_FIND_DEVICE_CMD` | find-my-earbuds |
| `0x30`, `0x31` | `CMD_ASR_REQUEST`, `CMD_ASR_RESULT` | voice recognition |
| `0x32`, `0x33` | `CMD_TTS_REQUEST`, `CMD_TTS_RESULT` | text-to-speech |
| `0x34`, `0x35` | `CMD_NLP_REQUEST`, `CMD_NLP_RESULT` | natural-language processing |
| `0x50`, `0x51` | `CMD_AUTH_CHECK`, `CMD_AUTH_SEND_CALC_RESULT` | §5 |
| `0xD0`–`0xD3` | `CMD_START/STOP/CANCEL_SPEECH`, `CMD_LONG_HOLD_SPEECH` | |
| `0xC1`–`0xC4` | log-upload enter/process/exit/role-switch | |
| `0xE1`–`0xE7` | OTA: file-offset, inquire, enter/exit update, send block, refresh-status, uboot | |
| `0xE8` | `CMD_LAUNCH_BULK_DATA_TRANSMISSION` | |
| `0xF0` | `CMD_VENDOR_JIELI_S18` | third-party escape hatch |
| `0xF1` | `CMD_VENDOR_EXTEND` | **the vendor namespace carrier**, §3 |
| `0xF2`, `0xF3`, `0xF4` | `CMD_SET_DEVICE_CONFIG`, `CMD_GET_DEVICE_CONFIG`, `CMD_NOTIFY_DEVICE_CONFIG` | **the settings plane**, §4 |
| `0xFA`, `0xFB` | `CMD_BLOB_MESSAGE`, `CMD_BLOB_CHUNK_DATA` | blob transfer |

## 3. `0xF1` vendor extension — and why Buds 3 does not need it

Payload of an extended packet:

```
[opCodeSn:1][vendorID:2 BE][productID:2 BE][customOpCode:1][vendor data…]
```

`VendorCommonParam.getParamData()` emits exactly `[vendorID:2][productID:2][customOp:1]` = 5 bytes, matching
`FIXED_PARAM_LEN`. Dispatch is by `vendorID`, then by `productID`:

| `vendorID` | hex | translator | products routed to a foreign command space |
|---|---|---|---|
| 1494 | `0x05D6` | `convert2Vendor05D6Command` | JieLi family |
| 10007 | `0x2717` | `convert2Vendor2717Command` | `0x34BF` (13503, JieLi Anbei), `20506/20508/20512` (OneMore Air2s) |
| 23117 | `0x5A2D` | `convert2ZiMiCommand` | ZiMi `NZBT01/B508/B608/WBS02/TW100/TW101` |
| other | — | log `invalid vendorID`, fall back to generic RCSP | |

**Key consequence, established:** `convert2Vendor2717Command` knows only four product IDs and *logs
`invalid productID` and returns null* for anything else — including our `pid 0x502B`. So Xiaomi Buds 3 is
not in any third-party translation table: it speaks **plain native RCSP** (`0x02`/`0x08`/`0x0E`/`0xF2`–
`0xF4`). The `0x2717` vendor path exists only for Xiaomi-branded buds whose silicon is someone else's
(JieLi, Bestechnic/ZiMi, 1MORE). This is the single most useful fact in the whole capture: the daemon's
first target needs no vendor codec at all.

## 4. The two TLV dialects and the settings plane

Everything structured rides the same 8-bit-length TLV:

```
[len:1][type:1][value: len-1]      // len counts the type byte; record is 1+len bytes
```

Both `parseTargetInfo` and `parseDeviceStatus` walk records of that shape with the same offset
arithmetic, but they differ on unknown types: `parseTargetInfo` logs and continues, while
`parseDeviceStatus` returns and abandons the rest of the buffer. The reference decoder
(`tools/rcsp-ref/`) continues in both cases and records the unknown type — a forward-compatible
firmware must not be able to hide battery behind a new attribute.

### `GetTargetInfo` attributes (`ATTR_*`, response of `0x02`)

Requested via a 4-byte big-endian *mask* param. Observed mask values: `-1` (`0xFFFFFFFF`, "everything",
used by every settings/battery screen), `2` (USB path), `65536` (OTA config).

| attr | meaning | value decoding |
|---|---|---|
| 0 | name | UTF-8 string |
| 1 | firmware version | ≥2 bytes: `code` BE16, then 2×2 bytes rendered as 4 nibble-pairs (version *name*) |
| **2** | **battery unit count** | 1 byte — how many levels to expect in attr 7 |
| **3** | **`(vid, pid)`** | 4 bytes: `vid` BE16, `pid` BE16 — the canonical identity, same pair as the scan response |
| 4 | protocol MTU | parsed as a no-op in this build (known-good gap) |
| 5 | mandatory-upgrade flag | 1 byte |
| 6 | uboot version | 2 bytes BE, or an ASCII name |
| **7** | **per-unit battery levels** | 1 byte each, in unit order (L, R, case — count from attr 2) |
| 8 | codec type | 1 byte |
| 9 | power mode | 1 byte |
| 10 | function key | 1 byte |
| 11 | hot word | 1 byte |
| 12 | charset | 0 UTF-8, 1 UTF-16, 2 Unicode, 3 GB2312 |
| 13 | colour type | maps to `icon_static[].color` in the cloud table |
| 14 | spatial audio | 1 byte |
| 15 | virtual surround | 1 byte |
| 16 | bulk-data receive | 2 bytes: supported case, device req/response interval |

**Battery is a two-byte round trip**: `0x02` with mask `-1`, read attr 2 for the count and attr 7 for the
levels. No pairing, no auth, no cloud call. That is roadmap step 2's first deliverable, already fully
specified.

### `ReportDeviceStatus` types (`0x0E`, device-initiated)

| type | meaning | value |
|---|---|---|
| 0 | multi battery | 1 byte per unit — the *push* counterpart of target attr 7 |
| 1 | TWS status | 1 byte, connected/disconnected → which bud is the master |
| 2 | local recording | 1 byte |
| 4 | **ANC status** | 1 byte |
| 5 | voice type + status | byte array |
| 6 | music/video type + status | byte array |

Unknown types terminate the parse loop with `Get Not Support ATTR type` — so a forward-compatible decoder
must **skip, not stop**. This is the event stream the popup wants: the buds push battery/ANC/wear changes
without being polled.

### Settings plane: `CommonConfig` (`0xF2`/`0xF3`/`0xF4`)

```
normal:  [len:1][type:2 BE][value: len-2]
extended (len byte == 0xFF):
         [FF][type:2 BE == 52][innerLen:2 BE][value: innerLen+2]   record = innerLen + 5 bytes
```

`PREFIX_LEN = 3`, `TYPE_LEN = 2`, `SPEC_TYPE = 52`, `SPEC_FIX_LEN = -1`. Records are concatenated; the
parser walks until the buffer is exhausted and tolerates `0xFF`-prefixed specials mid-stream.

`type` here is the **config ID**, and the app has 33 concrete `DeviceConfig*` subclasses. Verbatim table:

| config ID | class | value bytes |
|---|---|---|
| 3 | `DeviceConfigAutoAnswerPhone` | |
| 5 | `DeviceConfigFit` | |
| 7 | `DeviceConfigSoundEffect` | |
| **11** | **`DeviceConfigNoiseLevel`** | **`[ancState:1][ancLevel:1]`** |
| 29 | `DeviceConfigSpatialAudio` | |
| 36 | `DeviceConfigVirtualSurround` | |
| 37 | `DeviceConfigAutoNoise` | `[autoNoise:1]` |
| 39 | `DeviceConfigSN` | |
| 40 | `DeviceConfigTime` | |
| 41 | `DeviceConfigAdaptiveSense` | |
| 47 | `DeviceConfigLowLatency` | |
| 52 | *(the `SPEC_TYPE` special, long values)* | |
| 54 | `DeviceConfigSceneRendering` | |
| 55 | `DeviceConfigCustomEq` | |
| 56 | `DeviceConfigDongleStatus` | |
| 58 | `DeviceConfigNotifySound` | |
| 59 | `DeviceConfigPersonalizedNoiseReduction` | |
| 60 | `DeviceConfigEarCanalFit` | |
| 62 | `DeviceConfigEarCanalDetectionExist` | |
| 72 | `DeviceConfigAdaptiveVolume` | |
| 74 | `DeviceConfigBluetoothInfo` | |
| 76 | `DeviceConfigAppCountry` | |
| 77 | `DeviceConfigDongleMode` | |
| 79 | `DeviceConfigPersonalSpatialAudio` | |
| 83 | `DeviceConfigClickSet` | triples of `[setType:1][gestureValue:1]` (once/double/long-press) |
| 84 | `DeviceConfigSwimPool` | |
| 93 | `DeviceConfigRestricted` | |
| 103 | `DeviceConfigCommutingImmerse` | |
| 114/115/116 | `DeviceConfigEarBoxSoundList` / `EarBoxSound` / `EarBoxSoundSetting` | |
| 120 | `DeviceConfigTranslateSettings` | |
| 161 | `DeviceConfigNotificationVolume` | |
| — | `DeviceConfigWearDetection` | `[subCmd:1][subValue:1]`, `SUBCMD_WEAR_DETECTION = 0`, `SUBCMD_VOICE_CONTROL = 1`; no literal ID in the class (comes from the cloud `func_list`) |

So **ANC is `GetDeviceConfig`/`SetDeviceConfig` with config type 11**, and gestures are config type 83. The
cloud `func_list` `noise_ctrl: [1,2,3]` from the previous capture is the *legal value set* for type 11's
`ancLevel`, and `click_action` slots are type 83's `gestureValue`s. That closes open question 5 of
[identity-transport](2026-12-03-identity-transport.md): `func_id` is **not** a wire opcode — the mapping is
`func_id` (cloud) → `DeviceConfig*` class → config type (wire).

## 5. Auth: present in code, off by default for Xiaomi devices

* `IS_AUTH_WITH_COMMAND_DEFAULT = false`, but `USE_AUTHENTICATION_ALGORITHM = true` and `VERSION_AUTH = 1`.
* The auth handshake is two opcodes: `0x50 AUTH_CHECK` (param `[version:1][randomFactor:16]`) and
  `0x51 AUTH_SEND_CALC_RESULT`. Stages `TARGET = 1`, `SELF = 2`, `OK = 3`, persisted per device in
  `OtherDeviceInfo.authStage` (default 0).
* On SPP connect, the app checks the stage: already `OK` → straight to work; otherwise
  `-startAuthSppDevice- process begin`.
* `BluetoothAuth` carries a hard-coded 5-byte resource `{02, 70 61 73 73}` (`"..pass"`), and the target
  stage succeeds only when the device's `AuthCheck` result equals it byte-for-byte.

Reading: auth gates *third-party* devices (the `OtherDeviceInfo`/`OtherChannelCommandCallback` machinery
around it), not Xiaomi's own RCSP buds — consistent with `IS_AUTH_WITH_COMMAND_DEFAULT = false`. **This is
the one claim here marked "inferred, must be verified on the wire"**: if Buds 3 do demand it, the daemon
needs that same 5-byte resource, which is a device-side secret rather than a host-side key, so it is
reproducible. Cheap test: send `0x02` with mask `-1` and read the response `status`.

## 6. Corrections to the previous capture

1. **`0xFD2D` is Xiaomi's, not Nordic's.** `BluetoothConstant.SERVICE_UUID = 64813 = 0xFD2D`, and
   `UUID_SPP_MIUI` is assembled at runtime as `"0000" + intToHexString(64813) + "-0000-1000-8000-00805f9b34fb"`.
   My earlier literal-string grep therefore missed it and I wrongly attributed the socket to
   `no.nordicsemi.android.mcp`. The RFCOMM dial order is now known exactly:

   ```
   1. 0000FD2D-0000-1000-8000-00805f9b34fb   UUID_SPP_MIUI      (HyperOS system SPP)
   2. 00001101-0000-1000-8000-008584d01810   UUID_SPP_XIAOAI    (XiaoAI/voice-assistant SPP)
   3. 00001101-0000-1000-8000-00805f9b34fb   UUID_SPP           (plain SPP)
   ```

   Each is tried with `createRfcommSocketToServiceRecord()` + blocking `connect()`; first success wins,
   three failures → `TRACK_EDR_SPP_CONNECT_FAILED`. The dumpsys evidence from the previous capture
   (SCN 30, MTU 990 on `0xFD2D`) is therefore *supporting*, not contradicting: that was Xiaomi's channel
   all along.
2. **GATT is a real second transport, not a fallback guess.** `UUID_SERVICE = 0000AF00`,
   `UUID_WRITE = 0000AF05`, `UUID_NOTIFICATION = 0000AF06`; Anbei variants `AF07`/`AF08`.
   `BLE_BOUND_WAY = true`. Same RCSP framing on both — the framer is transport-agnostic, which is why the
   daemon can share one codec between SPP and GATT.
3. **`targetApp` is a routing field, and it explains the HyperOS popup.** Roles:
   `XIAOAI = 0`, `MIUI = 1` (`com.xiaomi.bluetooth`), `WEARABLE = 2` (`com.xiaomi.wearable`),
   `MIAOXIANG = 3` (`com.milink.service`), `EARPHONE_APP = 4` (`com.mi.earphone`),
   `FIND_DEVICE = 5` (`com.xiaomi.finddevice`), `ALL_DEVICE = 7`. Packets carry the sender's role in bits
   0–2 and a receiver validates via `isValidTarget(packageName)`. **So the MIUI quick-connect card and the
   official app are peers on one protocol**, distinguished only by three bits. `xearbudsd` takes
   `targetApp = 4` and is a well-formed participant without touching any Xiaomi process — which dissolves
   the whole "host-side patch" route recorded in RESEARCH.md.
4. **Classic-discovery filter strings**: `SCAN_FILTER_DATA_MIUI = "XM"`, `SCAN_FILTER_DATA_XIAOAI =
   "XMSMART"` — for name/UUID based BR/EDR inquiry, separate from the BLE `0x038F` beacon.
5. `SCAN_TYPE_FLAG_VID_AND_PID = 3` coincides with target attr 3, confirming `(vid, pid)` is the identity
   the stack queries, exactly as the scan-response decode predicted.

## 7. Remaining unknowns

Much shorter now, and none of them gate the architecture:

1. **`xmOpCode` sub-table under `0x01 CMD_DATA`.** The only opcode with a second-level selector; its value
   set is not enumerated in the constants and must come from the wire or from the `*Cmd` classes that set
   it.
2. **Whether Buds 3 requires the §5 auth handshake.** One packet answers it.
3. **Which of the three SPP UUIDs Buds 3 actually answers on**, and whether the answer depends on link
   state. Predicted: `0xFD2D` first, since the dumpsys socket already exists on this device.
4. **ANC value semantics** — `ancState` vs `ancLevel` for `[1,2,3]`: which byte carries mode and which
   carries intensity. The `noise_ctrl` list shape suggests state+level split, but the mapping is inference.
5. **Advertising cadence and the pairing-mode payload** — unchanged from
   [identity-transport §6–7](2026-12-03-identity-transport.md); still needs a sniffer or a second phone.
6. **`0x0C NOTIFY_PHONE_VIRTUAL_ADDR` param layout** — the likely writer of the host address that shows up
   reversed in the `0x038F` beacon. If that link holds, the ownership beacon becomes *writable*, which
   matters for multi-host/multipoint behaviour.

## 8. What this unblocks

Roadmap step 1 (traffic capture) is **no longer a prerequisite**. Steps 2–4 can be implemented and
unit-tested against this table today:

* scanner: offload filter on `0x038F`, software merge of the scan response, registry keyed on `(vid, pid)`;
* link: dial `0xFD2D` → `…008584d01810` → `…00805f9b34fb`, plus GATT `AF00/AF05/AF06` on the same framer;
* codec: `FE DC B8 | flags | opCode | paramLen BE | payload | EF`, TLV walker that skips unknown types;
* first feature: connect → `0x02` mask `-1` → attr 2 + attr 7 → L/R/case battery; then subscribe to
  `0x0E` for pushes;
* second feature: `0xF3`/`0xF2` with config type 11 → ANC, type 83 → gestures.

Verification order: a single `0x02`/mask `-1` frame is the smallest possible experiment —
`FE DC B8 C4 02 00 05 01 FF FF FF FF EF`, **13 bytes** out (8 header + 1 sequence byte + 4 mask).
Either a `status 0` response with TLVs comes back or the auth question (§5) answers itself.

A runnable version of exactly that byte string, plus the deframer and both TLV walkers, is in
[`tools/rcsp-ref/`](../../tools/rcsp-ref/). Its self test asserts the frame byte for byte, so the
package on the wire cannot drift from this table without turning red.
