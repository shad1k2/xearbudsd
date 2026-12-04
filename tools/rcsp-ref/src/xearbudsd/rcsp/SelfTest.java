package xearbudsd.rcsp;

import java.util.Arrays;
import java.util.List;

/**
 * Dependency-free self test for the reference codec.
 *
 * <p>Run with {@code tools/rcsp-ref/build.sh}. Exits non-zero on the first failed group, so it
 * can be wired into CI unchanged.
 */
public final class SelfTest {

    private static int checks;
    private static int failures;

    public static void main(String[] args) {
        goldenFrame();
        parseGoldenFrame();
        responseAndTargetInfo();
        tlvRoundTrip();
        deframerConcatenated();
        deframerByteByByte();
        deframerFalseMagicInPayload();
        deframerBadTerminator();
        registry();
        commonConfig();
        deviceStatus();
        smokeTestFrame();

        System.out.println();
        System.out.println(checks + " checks, " + failures + " failure(s)");
        if (failures > 0) {
            System.exit(1);
        }
    }

    // ---- frame -----------------------------------------------------------

    private static void goldenFrame() {
        section("golden GET_TARGET_INFO frame");
        byte[] frame = Frame.getTargetInfo(Rcsp.TARGET_APP_EARPHONE, 1).encode();
        eq("length", 13, frame.length);
        eq("bytes", "FE DC B8 C4 02 00 05 01 FF FF FF FF EF", Hex.toHex(frame));

        // Same request without the reply-expected bit: proves which bit is which.
        byte[] noReply = Frame.command(Rcsp.CMD_GET_TARGET_INFO, Rcsp.TARGET_APP_EARPHONE,
                false, 1, new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}).encode();
        eq("flags without reply bit", 0x84, Hex.u8(noReply[3]));
        eq("flags with reply bit", 0xC4, Hex.u8(frame[3]));
    }

    private static void parseGoldenFrame() {
        section("parse golden frame");
        Frame frame = Frame.parse(Hex.parse("FE DC B8 C4 02 00 05 01 FF FF FF FF EF"));
        check("parsed", frame != null, "null");
        if (frame == null) {
            return;
        }
        eq("type", Frame.TYPE_COMMAND, frame.type);
        eq("opCode", Rcsp.CMD_GET_TARGET_INFO, frame.opCode);
        eq("targetApp", Rcsp.TARGET_APP_EARPHONE, frame.targetApp);
        eq("hasResponse", true, frame.hasResponse);
        eq("sn", 1, frame.sn);
        eq("data", "FF FF FF FF", Hex.toHex(frame.data));
        check("truncated rejected", Frame.parse(Arrays.copyOf(frame.encode(), 12)) == null, "accepted");
        byte[] bad = frame.encode();
        bad[bad.length - 1] = 0x00;
        check("bad terminator rejected", Frame.parse(bad) == null, "accepted");
    }

    private static void responseAndTargetInfo() {
        section("GetTargetInfo response -> battery + identity");
        byte[] data = concat(
                Tlv.record(Rcsp.ATTR_BATTERY_COUNT, new byte[]{0x03}),
                Tlv.record(Rcsp.ATTR_BATTERY_LEVELS, new byte[]{0x5A, 0x5B, 0x5C}),
                Tlv.record(Rcsp.ATTR_VID_PID, new byte[]{0x27, 0x17, 0x50, 0x2B}),
                Tlv.record(Rcsp.ATTR_NAME, "Xiaomi Buds 3".getBytes(java.nio.charset.Charset.forName("UTF-8"))),
                Tlv.record(99, new byte[]{(byte) 0xAA, (byte) 0xBB})); // unknown, must be skipped

        Frame response = Frame.response(Rcsp.CMD_GET_TARGET_INFO, Rcsp.TARGET_APP_EARPHONE, 0, 1, data);
        byte[] wire = response.encode();
        eq("wire flags", 0x04, Hex.u8(wire[3]));
        eq("wire paramLen", 2 + data.length, Hex.u16(wire, 5));
        eq("wire terminator", 0xEF, Hex.u8(wire[wire.length - 1]));

        Frame parsed = Frame.parse(wire);
        check("parsed", parsed != null, "null");
        if (parsed == null) {
            return;
        }
        check("status success", parsed.isSuccess(), "status=" + parsed.status);
        eq("sn echoed", 1, parsed.sn);

        TargetInfo info = TargetInfo.parse(parsed.data);
        eq("battery count", 3, info.batteryCount);
        eq("battery levels", "[90, 91, 92]", Arrays.toString(info.batteries()));
        eq("vid", 10007, info.vendorId);
        eq("pid", 20523, info.productId);
        eq("name", "Xiaomi Buds 3", info.name);
        eq("unknown types", "[99]", info.unknownTypes.toString());

        Model model = ModelRegistry.find(info.vendorId, info.productId);
        check("registry resolves identity", model != null, "null");
        if (model != null) {
            eq("model name", "Xiaomi Buds 3", model.name);
            eq("no vendor translator", false,
                    ModelRegistry.needsVendorTranslator(info.vendorId, info.productId));
        }
    }

    private static void tlvRoundTrip() {
        section("TLV round trip");
        byte[] raw = Tlv.record(Rcsp.ATTR_BATTERY_LEVELS, new byte[]{1, 2, 3});
        eq("bytes", "04 07 01 02 03", Hex.toHex(raw));
        List<Tlv> tlvs = Tlv.parse(raw);
        eq("count", 1, tlvs.size());
        eq("type", Rcsp.ATTR_BATTERY_LEVELS, tlvs.get(0).type);
        eq("value", "01 02 03", Hex.toHex(tlvs.get(0).value));
    }

    // ---- deframer --------------------------------------------------------

    private static void deframerConcatenated() {
        section("deframer: two frames in one read");
        Frame a = Frame.getTargetInfo(Rcsp.TARGET_APP_EARPHONE, 1);
        Frame b = Frame.getTargetInfo(Rcsp.TARGET_APP_EARPHONE, 2);
        byte[] both = concat(a.encode(), b.encode());
        List<Frame> frames = new Deframer().feed(both);
        eq("frames", 2, frames.size());
        eq("first sn", 1, frames.get(0).sn);
        eq("second sn", 2, frames.get(1).sn);
    }

    private static void deframerByteByByte() {
        section("deframer: one byte per read");
        Frame a = Frame.getTargetInfo(Rcsp.TARGET_APP_EARPHONE, 1);
        Frame b = Frame.response(Rcsp.CMD_GET_TARGET_INFO, Rcsp.TARGET_APP_EARPHONE, 0, 1,
                Tlv.record(Rcsp.ATTR_BATTERY_LEVELS, new byte[]{50, 60}));
        byte[] both = concat(a.encode(), b.encode());
        Deframer deframer = new Deframer();
        int count = 0;
        for (byte value : both) {
            count += deframer.feed(new byte[]{value}).size();
        }
        eq("frames", 2, count);
    }

    private static void deframerFalseMagicInPayload() {
        section("deframer: false magic inside a payload");
        byte[] payload = new byte[]{0x01, (byte) 0xFE, (byte) 0xDC, (byte) 0xB8, 0x02};
        Frame carrier = Frame.command(Rcsp.CMD_SET_TARGET_INFO, Rcsp.TARGET_APP_EARPHONE,
                false, 1, payload);
        byte[] joined = concat(Hex.parse("00 11 22"), carrier.encode(),
                Frame.getTargetInfo(Rcsp.TARGET_APP_EARPHONE, 2).encode());
        List<Frame> frames = new Deframer().feed(joined);
        eq("frames", 2, frames.size());
        eq("carrier data intact", Hex.toHex(payload), Hex.toHex(frames.get(0).data));
        eq("framed sn", 2, frames.get(1).sn);
    }

    private static void deframerBadTerminator() {
        section("deframer: bad terminator resyncs by one byte");
        byte[] broken = Frame.getTargetInfo(Rcsp.TARGET_APP_EARPHONE, 1).encode();
        broken[broken.length - 1] = 0x00; // terminator 0x11 -> 0x00
        byte[] joined = concat(broken, Frame.getTargetInfo(Rcsp.TARGET_APP_EARPHONE, 2).encode());
        Deframer deframer = new Deframer();
        List<Frame> frames = deframer.feed(joined);
        eq("frames", 1, frames.size());
        eq("only the valid one survives", 2, frames.get(0).sn);
        check("bytes were dropped", deframer.droppedBytes() > 0, "dropped=" + deframer.droppedBytes());
    }

    // ---- registry / settings --------------------------------------------

    private static void registry() {
        section("registry");
        eq("row count", 26, ModelRegistry.all().size());
        Model buds3 = ModelRegistry.buds3();
        check("buds3 present", buds3 != null, "null");
        if (buds3 != null) {
            eq("pattern", "k75g", buds3.pattern);
            eq("pdid", 9979, buds3.pdid);
        }
        eq("duplicate pattern resolves by pid", "Xiaomi Buds 5 Pro Wi-Fi",
                ModelRegistry.find(10007, 20652).name);
        eq("unknown is null", null, ModelRegistry.find(10007, 0x1234));
        eq("JieLi needs translator", true, ModelRegistry.needsVendorTranslator(1494, 1));
        eq("OneMore needs translator", true, ModelRegistry.needsVendorTranslator(10007, 20506));
        eq("Buds 3 does not", false, ModelRegistry.needsVendorTranslator(10007, 20523));
    }

    private static void commonConfig() {
        section("CommonConfig plane");
        ConfigRecord anc = ConfigRecord.of(Rcsp.CFG_NOISE_LEVEL, new byte[]{0x02, 0x01});
        ConfigRecord eq = ConfigRecord.of(Rcsp.CFG_CUSTOM_EQ, new byte[]{1, 2, 3, 4});
        ConfigRecord special = ConfigRecord.of(Rcsp.CFG_SPECIAL, new byte[]{9, 8, 7});
        byte[] raw = ConfigRecord.encodeList(Arrays.asList(anc, eq, special));

        eq("ANC record", "04 00 0B 02 01",
                Hex.toHex(Arrays.copyOfRange(raw, 0, 5)));
        List<ConfigRecord> parsed = ConfigRecord.parseList(raw);
        eq("records", 3, parsed.size());
        eq("ANC type", Rcsp.CFG_NOISE_LEVEL, parsed.get(0).type);
        eq("ANC value", "02 01", Hex.toHex(parsed.get(0).value));
        eq("extended type", Rcsp.CFG_SPECIAL, parsed.get(2).type);
        eq("extended value", "09 08 07", Hex.toHex(parsed.get(2).value));
        check("extended flagged", parsed.get(2).special, "not flagged");
    }

    private static void deviceStatus() {
        section("ReportDeviceStatus plane");
        byte[] data = concat(
                Tlv.record(Rcsp.STATUS_TYPE_BATTERY, new byte[]{0x5A, 0x5B}),
                Tlv.record(Rcsp.STATUS_TYPE_ANC, new byte[]{0x01}),
                Tlv.record(99, new byte[]{0x07})); // must not hide the next record
        DeviceStatus status = DeviceStatus.parse(data);
        eq("battery", "[90, 91]", Arrays.toString(status.batteryLevels));
        eq("anc", 1, status.ancStatus);
        eq("unknown", "[99]", status.unknownTypes.toString());
    }

    private static void smokeTestFrame() {
        section("smoke test payload");
        byte[] frame = Frame.getTargetInfo(Rcsp.TARGET_APP_EARPHONE, 1).encode();
        System.out.println("  send over SPP 0xFD2D: " + Hex.toHex(frame));
        System.out.println("  expect a 0x02 response, status 0, TLVs: attr 3 (vid,pid),"
                + " attr 2 (count), attr 7 (levels)");
    }

    // ---- helpers ---------------------------------------------------------

    private static void section(String name) {
        System.out.println("-- " + name);
    }

    private static void eq(String name, Object expected, Object actual) {
        boolean ok;
        if (expected instanceof byte[] && actual instanceof byte[]) {
            ok = Arrays.equals((byte[]) expected, (byte[]) actual);
        } else if (expected instanceof int[] && actual instanceof int[]) {
            ok = Arrays.equals((int[]) expected, (int[]) actual);
        } else {
            ok = expected == null ? actual == null : expected.equals(actual);
        }
        check(name, ok, "expected " + expected + ", got " + actual);
    }

    private static void check(String name, boolean ok, String detail) {
        checks++;
        if (ok) {
            System.out.println("   ok   " + name);
        } else {
            failures++;
            System.out.println("   FAIL " + name + " (" + detail + ")");
        }
    }

    private static byte[] concat(byte[]... parts) {
        int size = 0;
        for (byte[] part : parts) {
            size += part.length;
        }
        byte[] out = new byte[size];
        int offset = 0;
        for (byte[] part : parts) {
            System.arraycopy(part, 0, out, offset, part.length);
            offset += part.length;
        }
        return out;
    }
}
