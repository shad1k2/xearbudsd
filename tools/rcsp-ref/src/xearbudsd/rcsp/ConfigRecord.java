package xearbudsd.rcsp;

import java.util.ArrayList;
import java.util.List;

/**
 * One record of the {@code CommonConfig} settings plane, carried by
 * {@code CMD_SET_DEVICE_CONFIG} (0xF2), {@code CMD_GET_DEVICE_CONFIG} (0xF3) and
 * {@code CMD_NOTIFY_DEVICE_CONFIG} (0xF4).
 *
 * <p>Normal record:
 *
 * <pre>
 * [len:1][type:2 BE][value: len-2]           record size = len + 1
 * </pre>
 *
 * <p>Special record, only when the first byte is {@code 0xFF} and the type is 52:
 *
 * <pre>
 * [FF][type:2 == 52][innerLen:2 BE][value: innerLen]   record size = innerLen + 5
 * </pre>
 *
 * <p>{@link #value} never includes the length or type bytes; for a special record it excludes
 * the two-byte {@code innerLen} as well, so callers can treat both shapes the same way.
 */
public final class ConfigRecord {

    public final int type;
    public final byte[] value;
    public final boolean special;

    public ConfigRecord(int type, byte[] value, boolean special) {
        this.type = type;
        this.value = value;
        this.special = special;
    }

    public static ConfigRecord of(int type, byte[] value) {
        return new ConfigRecord(type, value, type == Rcsp.CFG_SPECIAL);
    }

    /** Encode one normal record. Special (52) values are encoded with the extended header. */
    public byte[] encode() {
        if (type == Rcsp.CFG_SPECIAL) {
            byte[] out = new byte[value.length + 5];
            out[0] = (byte) 0xFF;
            out[1] = (byte) ((type >>> 8) & 0xFF);
            out[2] = (byte) (type & 0xFF);
            out[3] = (byte) ((value.length >>> 8) & 0xFF);
            out[4] = (byte) (value.length & 0xFF);
            System.arraycopy(value, 0, out, 5, value.length);
            return out;
        }
        int len = value.length + 2;
        if (len > 0xFF) {
            throw new IllegalArgumentException("config value too long: " + value.length);
        }
        byte[] out = new byte[len + 1];
        out[0] = (byte) len;
        out[1] = (byte) ((type >>> 8) & 0xFF);
        out[2] = (byte) (type & 0xFF);
        System.arraycopy(value, 0, out, 3, value.length);
        return out;
    }

    public static List<ConfigRecord> parseList(byte[] data) {
        List<ConfigRecord> out = new ArrayList<>();
        if (data == null) {
            return out;
        }
        int offset = 0;
        while (offset < data.length) {
            int len = data[offset] & 0xFF;
            if (len == 0xFF) {
                if (offset + 5 > data.length) {
                    break;
                }
                int type = Hex.u16(data, offset + 1);
                int innerLen = Hex.u16(data, offset + 3);
                int total = innerLen + 5;
                if (type != Rcsp.CFG_SPECIAL || offset + total > data.length) {
                    // Unknown 0xFF-prefixed shape: resync by one byte instead of looping forever.
                    offset++;
                    continue;
                }
                byte[] value = new byte[innerLen];
                System.arraycopy(data, offset + 5, value, 0, innerLen);
                out.add(new ConfigRecord(type, value, true));
                offset += total;
            } else {
                if (offset + 3 > data.length) {
                    break;
                }
                if (len < 2) {
                    break;
                }
                int type = Hex.u16(data, offset + 1);
                int total = len + 1;
                if (offset + total > data.length) {
                    break;
                }
                byte[] value = new byte[len - 2];
                System.arraycopy(data, offset + 3, value, 0, value.length);
                out.add(new ConfigRecord(type, value, false));
                offset += total;
            }
        }
        return out;
    }

    public static byte[] encodeList(List<ConfigRecord> records) {
        int size = 0;
        for (ConfigRecord record : records) {
            size += record.encode().length;
        }
        byte[] out = new byte[size];
        int offset = 0;
        for (ConfigRecord record : records) {
            byte[] raw = record.encode();
            System.arraycopy(raw, 0, out, offset, raw.length);
            offset += raw.length;
        }
        return out;
    }

    @Override
    public String toString() {
        return "ConfigRecord{type=" + type + (special ? " special" : "")
                + ", value=[" + Hex.toHex(value) + "]}";
    }
}
