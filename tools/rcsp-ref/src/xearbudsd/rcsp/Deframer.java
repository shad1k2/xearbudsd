package xearbudsd.rcsp;

import java.util.ArrayList;
import java.util.List;

/**
 * Streaming RCSP deframer.
 *
 * <p>Behaviour intentionally mirrors the official receiver:
 *
 * <ul>
 *   <li>a carry buffer survives between reads — one read may hold several frames, one frame may
 *       span several reads;</li>
 *   <li>frames are located by scanning for {@code FE DC B8};</li>
 *   <li>a malformed frame (bad terminator, oversized length) is skipped by advancing <b>one
 *       byte</b>, not by jumping to the next magic — that is what makes a false magic inside a
 *       payload survivable;</li>
 *   <li>nothing is checksummed, so only structure is validated.</li>
 * </ul>
 *
 * <p>Not thread-safe: feed it from the single reader thread, as the app does.
 */
public final class Deframer {

    private byte[] buffer = new byte[1024];
    private int length;
    private long droppedBytes;

    /** Feed one chunk and return every frame that became complete. */
    public List<Frame> feed(byte[] chunk) {
        List<Frame> out = new ArrayList<>();
        if (chunk != null) {
            feed(chunk, 0, chunk.length, out);
        }
        return out;
    }

    public void feed(byte[] chunk, int offset, int count, List<Frame> out) {
        if (chunk == null || count <= 0) {
            return;
        }
        ensureCapacity(length + count);
        System.arraycopy(chunk, offset, buffer, length, count);
        length += count;
        drain(out);
    }

    public void reset() {
        length = 0;
        droppedBytes = 0;
    }

    /** Bytes discarded while resynchronising; useful as a health signal. */
    public long droppedBytes() {
        return droppedBytes;
    }

    private void drain(List<Frame> out) {
        int scan = 0;
        while (true) {
            int magic = indexOfMagic(scan);
            if (magic < 0) {
                // No magic. Keep at most two trailing bytes: they may be a split magic prefix.
                scan = Math.max(scan, length - 2);
                break;
            }
            if (length - magic < 7) {
                // Magic found but the length field is not here yet.
                scan = magic;
                break;
            }
            int paramLen = Hex.u16(buffer, magic + 5);
            int total = paramLen + Rcsp.OVERHEAD;
            if (total > Rcsp.MAX_FRAME || total < Rcsp.OVERHEAD) {
                scan = magic + 1;
                droppedBytes++;
                continue;
            }
            if (length - magic < total) {
                // Declared frame is not complete yet.
                scan = magic;
                break;
            }
            if ((buffer[magic + total - 1] & 0xFF) != Rcsp.TERMINATOR) {
                // Bad terminator: one-byte resync, exactly like the app.
                scan = magic + 1;
                droppedBytes++;
                continue;
            }
            byte[] raw = new byte[total];
            System.arraycopy(buffer, magic, raw, 0, total);
            Frame frame = Frame.parse(raw);
            if (frame == null) {
                scan = magic + 1;
                droppedBytes++;
            } else {
                out.add(frame);
                scan = magic + total;
            }
        }
        if (scan > 0) {
            System.arraycopy(buffer, scan, buffer, 0, length - scan);
            length -= scan;
        }
    }

    private int indexOfMagic(int from) {
        for (int i = Math.max(0, from); i + 3 <= length; i++) {
            if ((buffer[i] & 0xFF) == Rcsp.MAGIC_0
                    && (buffer[i + 1] & 0xFF) == Rcsp.MAGIC_1
                    && (buffer[i + 2] & 0xFF) == Rcsp.MAGIC_2) {
                return i;
            }
        }
        return -1;
    }

    private void ensureCapacity(int needed) {
        if (needed <= buffer.length) {
            return;
        }
        int size = buffer.length;
        while (size < needed) {
            size <<= 1;
        }
        byte[] grown = new byte[size];
        System.arraycopy(buffer, 0, grown, 0, length);
        buffer = grown;
    }
}
