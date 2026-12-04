package xearbudsd.rcsp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Decoded {@code CMD_REPORT_DEVICE_STATUS} (0x0E) data — the device-initiated push stream.
 *
 * <p>The official parser returns on the first unknown type (see
 * {@code f7/f.java}, {@code parseDeviceStatus}); this one records it and keeps walking. A
 * firmware that adds one status type must not be allowed to hide battery updates behind it.
 */
public final class DeviceStatus {

    /** Type 0: one byte per unit, same order as GetTargetInfo attribute 7. */
    public int[] batteryLevels = new int[0];
    /** Type 1: which bud is the current master. */
    public int twsStatus = -1;
    /** Type 2. */
    public int localRecord = -1;
    /** Type 4: single ANC byte. */
    public int ancStatus = -1;
    /** Type 5. */
    public int[] voiceTypeStatus = new int[0];
    /** Type 6. */
    public int[] musicVideoTypeStatus = new int[0];
    public final List<Integer> unknownTypes = new ArrayList<>();

    public static DeviceStatus parse(byte[] data) {
        DeviceStatus status = new DeviceStatus();
        for (Tlv tlv : Tlv.parse(data)) {
            switch (tlv.type) {
                case Rcsp.STATUS_TYPE_BATTERY:
                    status.batteryLevels = toInts(tlv.value);
                    break;
                case Rcsp.STATUS_TYPE_TWS:
                    status.twsStatus = tlv.intValue();
                    break;
                case Rcsp.STATUS_TYPE_LOCAL_RECORD:
                    status.localRecord = tlv.intValue();
                    break;
                case Rcsp.STATUS_TYPE_ANC:
                    status.ancStatus = tlv.intValue();
                    break;
                case Rcsp.STATUS_TYPE_VOICE:
                    status.voiceTypeStatus = toInts(tlv.value);
                    break;
                case Rcsp.STATUS_TYPE_MUSIC_VIDEO:
                    status.musicVideoTypeStatus = toInts(tlv.value);
                    break;
                default:
                    status.unknownTypes.add(tlv.type);
                    break;
            }
        }
        return status;
    }

    private static int[] toInts(byte[] value) {
        int[] out = new int[value.length];
        for (int i = 0; i < value.length; i++) {
            out[i] = value[i] & 0xFF;
        }
        return out;
    }

    @Override
    public String toString() {
        return "DeviceStatus{battery=" + Arrays.toString(batteryLevels)
                + ", tws=" + twsStatus
                + ", anc=" + ancStatus
                + ", unknown=" + unknownTypes + "}";
    }
}
