package xearbudsd.rcsp;

import java.io.ByteArrayOutputStream;

/**
 * One RCSP frame.
 *
 * <pre>
 * FE DC B8 | flags | opCode | paramLen(BE16) | payload | EF
 * </pre>
 *
 * <p>Payload layout depends on direction:
 *
 * <pre>
 * command:  [sn:1][xmOpCode:1 if opCode == 0x01][params]
 * response: [status:1][sn:1 or xmOpCode:1 if opCode == 0x01][data]
 * </pre>
 *
 * <p>{@link #data} always holds only the part after those fixed bytes. Encoding and decoding
 * live together so a round trip is trivially checkable.
 */
public final class Frame {

    public static final int TYPE_RESPONSE = 0;
    public static final int TYPE_COMMAND = 1;

    public final int type;
    public final boolean hasResponse;
    public final int targetApp;
    public final int opCode;
    public final int sn;
    /** Only meaningful for responses. */
    public final int status;
    /** Only meaningful when {@link #opCode} == {@link Rcsp#CMD_DATA}. */
    public final int xmOpCode;
    public final byte[] data;

    private Frame(int type, boolean hasResponse, int targetApp, int opCode,
                  int sn, int status, int xmOpCode, byte[] data) {
        this.type = type;
        this.hasResponse = hasResponse;
        this.targetApp = targetApp;
        this.opCode = opCode;
        this.sn = sn;
        this.status = status;
        this.xmOpCode = xmOpCode;
        this.data = data == null ? new byte[0] : data;
    }

    public static Frame command(int opCode, int targetApp, boolean hasResponse,
                                int sn, byte[] data) {
        return new Frame(TYPE_COMMAND, hasResponse, targetApp & Rcsp.TARGET_APP_MASK,
                opCode, sn, -1, -1, data);
    }

    public static Frame response(int opCode, int targetApp, int status, int sn, byte[] data) {
        return new Frame(TYPE_RESPONSE, false, targetApp & Rcsp.TARGET_APP_MASK,
                opCode, sn, status, -1, data);
    }

    /**
     * The first real packet: GET_TARGET_INFO with mask {@code -1}, addressed from the
     * com.mi.earphone role. Thirteen bytes on the wire.
     */
    public static Frame getTargetInfo(int targetApp, int sn) {
        return command(Rcsp.CMD_GET_TARGET_INFO, targetApp, true, sn,
                new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
    }

    public boolean isCommand() {
        return type == TYPE_COMMAND;
    }

    public boolean isSuccess() {
        return type == TYPE_RESPONSE && status == Rcsp.STATUS_SUCCESS;
    }

    public byte[] encode() {
        int flags = (type == TYPE_COMMAND ? Rcsp.FLAG_COMMAND : 0)
                | (hasResponse ? Rcsp.FLAG_RESPONSE_EXPECTED : 0)
                | (targetApp & Rcsp.TARGET_APP_MASK);

        boolean extended = opCode == Rcsp.CMD_DATA;
        int payloadLen;
        if (type == TYPE_COMMAND) {
            payloadLen = 1 + (extended ? 1 : 0) + data.length;
        } else {
            payloadLen = 2 + data.length;
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(payloadLen + Rcsp.OVERHEAD);
        out.write(Rcsp.MAGIC_0);
        out.write(Rcsp.MAGIC_1);
        out.write(Rcsp.MAGIC_2);
        out.write(flags);
        out.write(opCode);
        out.write((payloadLen >>> 8) & 0xFF);
        out.write(payloadLen & 0xFF);

        if (type == TYPE_COMMAND) {
            out.write(sn & 0xFF);
            if (extended) {
                out.write(xmOpCode < 0 ? 0 : xmOpCode & 0xFF);
            }
        } else {
            out.write(status & 0xFF);
            out.write((extended ? (xmOpCode < 0 ? 0 : xmOpCode) : sn) & 0xFF);
        }
        out.write(data, 0, data.length);
        out.write(Rcsp.TERMINATOR);
        return out.toByteArray();
    }

    /**
     * Parse a complete frame, magic included. Returns {@code null} for anything that fails a
     * structural check: wrong magic, wrong declared length, wrong terminator, too short.
     */
    public static Frame parse(byte[] frame) {
        if (frame == null || frame.length < Rcsp.OVERHEAD) {
            return null;
        }
        if (u8(frame[0]) != Rcsp.MAGIC_0
                || u8(frame[1]) != Rcsp.MAGIC_1
                || u8(frame[2]) != Rcsp.MAGIC_2) {
            return null;
        }
        int flags = u8(frame[3]);
        int opCode = u8(frame[4]);
        int paramLen = Hex.u16(frame, 5);
        if (frame.length != paramLen + Rcsp.OVERHEAD) {
            return null;
        }
        if (u8(frame[frame.length - 1]) != Rcsp.TERMINATOR) {
            return null;
        }

        int type = (flags & Rcsp.FLAG_COMMAND) != 0 ? TYPE_COMMAND : TYPE_RESPONSE;
        boolean hasResponse = (flags & Rcsp.FLAG_RESPONSE_EXPECTED) != 0;
        int targetApp = flags & Rcsp.TARGET_APP_MASK;
        boolean extended = opCode == Rcsp.CMD_DATA;

        int payload = 7;
        int sn = -1;
        int status = -1;
        int xmOpCode = -1;
        int dataStart;

        if (type == TYPE_COMMAND) {
            if (paramLen < 1) {
                return null;
            }
            sn = u8(frame[payload]);
            if (extended) {
                if (paramLen < 2) {
                    return null;
                }
                xmOpCode = u8(frame[payload + 1]);
                dataStart = payload + 2;
            } else {
                dataStart = payload + 1;
            }
        } else {
            if (paramLen < 2) {
                return null;
            }
            status = u8(frame[payload]);
            if (extended) {
                xmOpCode = u8(frame[payload + 1]);
            } else {
                sn = u8(frame[payload + 1]);
            }
            dataStart = payload + 2;
        }

        int dataLen = payload + paramLen - dataStart;
        if (dataLen < 0) {
            return null;
        }
        byte[] data = new byte[dataLen];
        System.arraycopy(frame, dataStart, data, 0, dataLen);

        return new Frame(type, hasResponse, targetApp, opCode, sn, status, xmOpCode, data);
    }

    private static int u8(byte b) {
        return b & 0xFF;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(isCommand() ? "CMD " : "RSP ")
                .append(Rcsp.opCodeName(opCode))
                .append(" targetApp=").append(targetApp)
                .append(" sn=").append(sn);
        if (isCommand()) {
            sb.append(hasResponse ? " reply-expected" : " no-reply");
        } else {
            sb.append(" status=").append(Rcsp.statusName(status));
        }
        if (opCode == Rcsp.CMD_DATA) {
            sb.append(" xmOpCode=").append(xmOpCode);
        }
        sb.append(" data=[").append(Hex.toHex(data)).append(']');
        return sb.toString();
    }
}
