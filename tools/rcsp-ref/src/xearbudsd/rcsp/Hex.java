package xearbudsd.rcsp;

/** Small hex helpers, so the reference implementation has no dependencies. */
public final class Hex {

    private static final char[] DIGITS = "0123456789ABCDEF".toCharArray();

    private Hex() {
    }

    public static String toHex(byte[] bytes) {
        if (bytes == null) {
            return "(null)";
        }
        StringBuilder sb = new StringBuilder(bytes.length * 3);
        for (int i = 0; i < bytes.length; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            int v = bytes[i] & 0xFF;
            sb.append(DIGITS[v >>> 4]).append(DIGITS[v & 0x0F]);
        }
        return sb.toString();
    }

    public static byte[] parse(String text) {
        if (text == null) {
            return new byte[0];
        }
        StringBuilder clean = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ' ' || c == ':' || c == '-' || c == ',' || c == '\n' || c == '\t') {
                continue;
            }
            clean.append(c);
        }
        if ((clean.length() & 1) != 0) {
            throw new IllegalArgumentException("odd number of hex digits");
        }
        byte[] out = new byte[clean.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(clean.charAt(i * 2), 16);
            int lo = Character.digit(clean.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException("not hex at byte " + i);
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    public static int u8(byte b) {
        return b & 0xFF;
    }

    public static int u16(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    public static byte[] be16(int value) {
        return new byte[]{(byte) ((value >>> 8) & 0xFF), (byte) (value & 0xFF)};
    }
}
