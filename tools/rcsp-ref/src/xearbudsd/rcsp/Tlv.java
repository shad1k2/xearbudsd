package xearbudsd.rcsp;

import java.util.ArrayList;
import java.util.List;

/**
 * RCSP 8-bit TLV record:
 *
 * <pre>
 * [len:1][type:1][value: len-1]
 * </pre>
 *
 * <p>{@code len} counts the type byte, so the record occupies {@code len + 1} bytes. The official
 * app walks records until the buffer is exhausted; here an unknown type is simply kept and left
 * for the caller to ignore. A malformed record stops the walk — there is no length to trust past
 * that point.
 */
public final class Tlv {

    public final int type;
    public final byte[] value;
    /** Offset of the record's first byte in the source buffer. */
    public final int offset;

    public Tlv(int type, byte[] value, int offset) {
        this.type = type;
        this.value = value;
        this.offset = offset;
    }

    public int valueLength() {
        return value.length;
    }

    public int intValue() {
        return value.length == 0 ? 0 : value[0] & 0xFF;
    }

    public static List<Tlv> parse(byte[] data) {
        List<Tlv> out = new ArrayList<>();
        if (data == null) {
            return out;
        }
        int offset = 0;
        while (offset + 2 <= data.length) {
            int len = data[offset] & 0xFF;
            if (len == 0) {
                break;
            }
            int valueLen = len - 1;
            if (valueLen <= 0 || offset + 2 + valueLen > data.length) {
                break;
            }
            int type = data[offset + 1] & 0xFF;
            byte[] value = new byte[valueLen];
            System.arraycopy(data, offset + 2, value, 0, valueLen);
            out.add(new Tlv(type, value, offset));
            offset += len + 1;
        }
        return out;
    }

    /** Build one record: {@code [len][type][value]}. */
    public static byte[] record(int type, byte[] value) {
        int len = value.length + 1;
        if (len > 0xFF) {
            throw new IllegalArgumentException("TLV value too long: " + value.length);
        }
        byte[] out = new byte[len + 1];
        out[0] = (byte) len;
        out[1] = (byte) type;
        System.arraycopy(value, 0, out, 2, value.length);
        return out;
    }

    @Override
    public String toString() {
        return "Tlv{type=" + type + ", value=[" + Hex.toHex(value) + "]}";
    }
}
