Co-created with Qwen 3.8

# `rcsp-ref` — dependency-free RCSP reference codec

The smallest honest implementation of the protocol described in
[`docs/captures/2026-12-03-rcsp-framing.md`](../../docs/captures/2026-12-03-rcsp-framing.md).
It is plain Java 8, has no Android imports and no dependencies, and is meant to be copied into the
daemon module once the app skeleton exists.

Everything here is derived from the documented byte layout. No decompiled Xiaomi code was copied;
the classes below are new code that follows the tables.

## What it covers

| file | purpose |
|---|---|
| `Rcsp.java` | constants: magic, terminator, flags, 48 opcodes, statuses, TLV attribute IDs, 33 config IDs, auth stages |
| `Frame.java` | one frame, encode and decode, command/response payload shapes, `GET_TARGET_INFO` helper |
| `Deframer.java` | carry buffer, one-byte resync, concatenated and split frames, false magic inside a payload |
| `Tlv.java` | 8-bit TLV walker and builder shared by both TLV dialects |
| `TargetInfo.java` | `0x02` response: name, firmware, `(vid, pid)`, battery count and levels |
| `DeviceStatus.java` | `0x0E` push: battery, TWS, ANC, voice, music; unknown types are recorded, not fatal |
| `ConfigRecord.java` | `CommonConfig` plane for `0xF2`/`0xF3`/`0xF4`, including the `0xFF`/type-52 extended form |
| `Model.java`, `ModelRegistry.java` | the 26-row `(vid, pid)` index, offline, no cloud call |

## Build and run

```sh
tools/rcsp-ref/build.sh
```

The script only needs a JDK. If `javac` is not on `PATH`, point at one:

```sh
JAVAC=/path/to/jdk/bin/javac JAVA=/path/to/jdk/bin/java tools/rcsp-ref/build.sh
```

The self test asserts exact bytes, so a passing run is a real check, not a smoke test.

## The first packet

`GetTargetInfo` is a `CommandWithParamAndResponse`, and the official encoder sets
`hasResponse = 1` for that class (`f7/f.java`). With `targetApp = 4` (`com.mi.earphone`) and mask
`-1`, the frame is:

```
FE DC B8 C4 02 00 05 01 FF FF FF FF EF
```

* `C4` = `0x80` (command) | `0x40` (response expected) | `0x04` (earphone role)
* `02` = `CMD_GET_TARGET_INFO`
* `0005` = payload length: `sn(1) + mask(4)`
* `01` = sequence number
* `FFFFFFFF` = mask "all attributes"
* `EF` = terminator

That is **13 bytes**, not 12: the earlier note counted the header plus the mask and forgot the
mandatory sequence byte. The self test asserts both the 13-byte frame and the `0x84` variant without
the reply bit, so the distinction cannot silently regress.

## Corrections folded in while writing this

Writing executable code caught four places where prose was loose:

1. **`hasResponse` is set for `GET_TARGET_INFO`.** `f7/f.java:2113` sets it for every
   `CommandWithParamAndResponse`; only packet type 0 clears it. The real frame therefore carries
   `C4`, not `84`.
2. **Opcode values were cross-checked against `Command.java`, not only against the capture prose.**
   The prose had TTS and NLP swapped and put `CMD_FIND_DEVICE_CMD` at `0x22`. The source says TTS is
   `0x32/0x33`, NLP is `0x34/0x35`, and find-device is `0x42`. `CMD_LAUNCH_BULK_DATA_TRANSMISSION`
   is `0xE8`, not `0xE9`.
3. **Unknown-type handling is not symmetric in the official app.** `parseDeviceStatus` returns on
   an unknown type; `parseTargetInfo` logs and continues. Neither is a contract to copy: both
   walkers here continue and record the type.
4. **`ConfigRecord` exposes value without the framing bytes.** For the type-52 extended form the
   app keeps `innerLen` inside `mValue`; this implementation removes it, so callers see the same
   thing for normal and extended records.

## Deliberately not implemented

* `0x01 CMD_DATA` sub-opcodes: the `xmOpCode` table is still unknown.
* Auth (`0x50`/`0x51`): constants and the 5-byte target resource are here, but the handshake is not
  performed. Whether Buds 3 needs it is the one open wire question.
* ANC state/level semantics inside config type 11: the codec carries the two bytes unchanged.

Those are the same four items listed as remaining unknowns in the capture, and none of them blocks
battery or identity.
