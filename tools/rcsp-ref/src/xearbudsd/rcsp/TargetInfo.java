package xearbudsd.rcsp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Decoded {@code CMD_GET_TARGET_INFO} (0x02) response data.
 *
 * <p>This is the cheapest useful round trip on the wire: one 13-byte request, and the reply
 * carries the model identity, firmware version and battery levels. Attributes that this class
 * does not understand are kept in {@link #unknownTypes} instead of aborting the parse.
 */
public final class TargetInfo {

    public String name;
    public int versionCode = -1;
    public byte[] versionBytes = new byte[0];
    public int subVersionCode = -1;
    public int batteryCount = -1;
    public int[] batteryLevels = new int[0];
    public int vendorId = -1;
    public int productId = -1;
    public int protocolMtu = -1;
    public int mandatoryUpgrade = -1;
    public int ubootVersionCode = -1;
    public int codecType = -1;
    public int powerMode = -1;
    public int functionKey = -1;
    public int hotWord = -1;
    public int charset = -1;
    public int colorType = -1;
    public int spatialAudio = -1;
    public int virtualSurround = -1;
    public int bulkDataSupportedCase = -1;
    public int bulkDataInterval = -1;
    public final List<Integer> unknownTypes = new ArrayList<>();

    public static TargetInfo parse(byte[] data) {
        TargetInfo info = new TargetInfo();
        for (Tlv tlv : Tlv.parse(data)) {
            switch (tlv.type) {
                case Rcsp.ATTR_NAME:
                    info.name = new String(tlv.value, java.nio.charset.Charset.forName("UTF-8"));
                    break;
                case Rcsp.ATTR_VERSION:
                    info.versionBytes = tlv.value;
                    if (tlv.value.length >= 2) {
                        info.versionCode = Hex.u16(tlv.value, 0);
                    }
                    if (tlv.value.length >= 4) {
                        info.subVersionCode = Hex.u16(tlv.value, 2);
                    }
                    break;
                case Rcsp.ATTR_BATTERY_COUNT:
                    info.batteryCount = tlv.intValue();
                    break;
                case Rcsp.ATTR_VID_PID:
                    if (tlv.value.length == 4) {
                        info.vendorId = Hex.u16(tlv.value, 0);
                        info.productId = Hex.u16(tlv.value, 2);
                    }
                    break;
                case Rcsp.ATTR_PROTOCOL_MTU:
                    if (tlv.value.length >= 2) {
                        info.protocolMtu = Hex.u16(tlv.value, 0);
                    }
                    break;
                case Rcsp.ATTR_MANDATORY_UPGRADE:
                    info.mandatoryUpgrade = tlv.intValue();
                    break;
                case Rcsp.ATTR_UBOOT_VERSION:
                    if (tlv.value.length >= 2) {
                        info.ubootVersionCode = Hex.u16(tlv.value, 0);
                    }
                    break;
                case Rcsp.ATTR_BATTERY_LEVELS:
                    info.batteryLevels = new int[tlv.value.length];
                    for (int i = 0; i < tlv.value.length; i++) {
                        info.batteryLevels[i] = tlv.value[i] & 0xFF;
                    }
                    break;
                case Rcsp.ATTR_CODEC_TYPE:
                    info.codecType = tlv.intValue();
                    break;
                case Rcsp.ATTR_POWER_MODE:
                    info.powerMode = tlv.intValue();
                    break;
                case Rcsp.ATTR_FUNCTION_KEY:
                    info.functionKey = tlv.intValue();
                    break;
                case Rcsp.ATTR_HOT_WORD:
                    info.hotWord = tlv.intValue();
                    break;
                case Rcsp.ATTR_CHARSET:
                    info.charset = tlv.intValue();
                    break;
                case Rcsp.ATTR_COLOR_TYPE:
                    info.colorType = tlv.intValue();
                    break;
                case Rcsp.ATTR_SPATIAL_AUDIO:
                    info.spatialAudio = tlv.intValue();
                    break;
                case Rcsp.ATTR_VIRTUAL_SURROUND:
                    info.virtualSurround = tlv.intValue();
                    break;
                case Rcsp.ATTR_BULK_DATA_RECV:
                    if (tlv.value.length >= 2) {
                        info.bulkDataSupportedCase = tlv.value[0] & 0xFF;
                        info.bulkDataInterval = tlv.value[1] & 0xFF;
                    }
                    break;
                default:
                    info.unknownTypes.add(tlv.type);
                    break;
            }
        }
        if (info.batteryCount < 0) {
            info.batteryCount = info.batteryLevels.length;
        }
        return info;
    }

    /** Battery levels padded/truncated to the advertised unit count. */
    public int[] batteries() {
        int count = batteryCount > 0 ? batteryCount : batteryLevels.length;
        int[] out = new int[count];
        System.arraycopy(batteryLevels, 0, out, 0, Math.min(count, batteryLevels.length));
        return out;
    }

    public boolean hasIdentity() {
        return vendorId >= 0 && productId >= 0;
    }

    @Override
    public String toString() {
        return "TargetInfo{name=" + name
                + ", version=" + versionCode + "(" + Hex.toHex(versionBytes) + ")"
                + ", vid=" + vendorId
                + ", pid=" + productId
                + ", batteryCount=" + batteryCount
                + ", levels=" + Arrays.toString(batteryLevels)
                + ", unknown=" + unknownTypes + "}";
    }
}
