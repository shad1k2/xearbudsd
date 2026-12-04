package xearbudsd.rcsp;

/**
 * RCSP protocol constants.
 *
 * <p>Everything here is transcribed from publicly documented behaviour of the official
 * companion app and from the byte-level notes in docs/captures/2026-12-03-rcsp-framing.md.
 * No code was copied from the app; these are names and numbers only.
 */
public final class Rcsp {

    private Rcsp() {
    }

    // ---- framing ---------------------------------------------------------

    /** Frame magic: FE DC B8. Signed constants in the app are -2, -36, -70. */
    public static final int MAGIC_0 = 0xFE;
    public static final int MAGIC_1 = 0xDC;
    public static final int MAGIC_2 = 0xB8;

    /** Last byte of every frame. There is no checksum anywhere. */
    public static final int TERMINATOR = 0xEF;

    /** Total frame size minus payload: magic(3) + flags(1) + op(1) + len(2) + terminator(1). */
    public static final int OVERHEAD = 8;

    /** Largest frame the official deframer will assemble. */
    public static final int MAX_FRAME = 4096;

    /** Advertised protocol MTUs (not enforced by the framer). */
    public static final int DEFAULT_PROTOCOL_MTU = 512;
    public static final int OTA_PROTOCOL_MTU = 516;

    /** Official send timeout, milliseconds. */
    public static final int DEFAULT_SEND_CMD_TIMEOUT_MS = 2000;

    // ---- flags -----------------------------------------------------------

    /** bit7: 1 = command (host to device), 0 = response. */
    public static final int FLAG_COMMAND = 0x80;

    /** bit6: 1 = sender expects a response. GET-style commands set it. */
    public static final int FLAG_RESPONSE_EXPECTED = 0x40;

    /** bits0-2: targetApp, the sender's role. */
    public static final int TARGET_APP_MASK = 0x07;

    // ---- targetApp roles -------------------------------------------------

    public static final int TARGET_APP_XIAOAI = 0;
    public static final int TARGET_APP_MIUI = 1;      // com.xiaomi.bluetooth
    public static final int TARGET_APP_WEARABLE = 2;  // com.xiaomi.wearable
    public static final int TARGET_APP_MIAOXIANG = 3; // com.milink.service
    public static final int TARGET_APP_EARPHONE = 4;  // com.mi.earphone
    public static final int TARGET_APP_FIND_DEVICE = 5;
    public static final int TARGET_APP_ALL = 7;

    /** Package name that the official app maps onto each role. */
    public static String targetAppName(int role) {
        switch (role) {
            case TARGET_APP_XIAOAI:
                return "xiaoai";
            case TARGET_APP_MIUI:
                return "com.xiaomi.bluetooth";
            case TARGET_APP_WEARABLE:
                return "com.xiaomi.wearable";
            case TARGET_APP_MIAOXIANG:
                return "com.milink.service";
            case TARGET_APP_EARPHONE:
                return "com.mi.earphone";
            case TARGET_APP_FIND_DEVICE:
                return "com.xiaomi.finddevice";
            case TARGET_APP_ALL:
                return "*";
            default:
                return "unknown(" + role + ")";
        }
    }

    // ---- opcodes ---------------------------------------------------------

    public static final int CMD_DATA = 0x01;
    public static final int CMD_GET_TARGET_INFO = 0x02;
    public static final int CMD_REBOOT_DEVICE = 0x03;
    public static final int CMD_NOTIFY_DEVICE_APP_INFO = 0x04;
    public static final int CMD_SETTINGS_COMMUNICATION_MTU = 0x05;
    public static final int CMD_DISCONNECT_CLASSIC_BLUETOOTH = 0x06;
    public static final int CMD_F2A_EDR_STATUS = 0x07;
    public static final int CMD_SET_TARGET_INFO = 0x08;
    public static final int CMD_GET_DEVICE_RUN_INFO = 0x09;
    public static final int CMD_NOTIFY_COMMUNICATION_WAY = 0x0A;
    public static final int CMD_WAKEUP_CLASSIC_BLUETOOTH = 0x0B;
    public static final int CMD_NOTIFY_PHONE_VIRTUAL_ADDR = 0x0C;
    public static final int CMD_NOTIFY_F2A_BT_OP = 0x0D;
    public static final int CMD_REPORT_DEVICE_STATUS = 0x0E;
    public static final int CMD_NOTIFY_DEVICE_UNBOUND = 0x0F;
    public static final int CMD_NOTIFY_A2F_STATUS = 0x10;
    public static final int CMD_FIND_DEVICE_CMD = 0x42;
    public static final int CMD_ASR_REQUEST = 0x30;
    public static final int CMD_ASR_RESULT = 0x31;
    public static final int CMD_TTS_REQUEST = 0x32;
    public static final int CMD_TTS_RESULT = 0x33;
    public static final int CMD_NLP_REQUEST = 0x34;
    public static final int CMD_NLP_RESULT = 0x35;
    public static final int CMD_AUTH_CHECK = 0x50;
    public static final int CMD_AUTH_SEND_CALC_RESULT = 0x51;
    public static final int CMD_START_SPEECH = 0xD0;
    public static final int CMD_STOP_SPEECH = 0xD1;
    public static final int CMD_CANCEL_SPEECH = 0xD2;
    public static final int CMD_LONG_HOLD_SPEECH = 0xD3;
    public static final int CMD_LOG_UPLOAD_ENTER = 0xC1;
    public static final int CMD_LOG_UPLOAD_PROCESS = 0xC2;
    public static final int CMD_LOG_UPLOAD_EXIT = 0xC3;
    public static final int CMD_LOG_UPLOAD_ROLE_SWITCH = 0xC4;
    public static final int CMD_OTA_FILE_INFO_OFFSET = 0xE1;
    public static final int CMD_OTA_INQUIRE = 0xE2;
    public static final int CMD_OTA_ENTER_UPDATE = 0xE3;
    public static final int CMD_OTA_EXIT_UPDATE = 0xE4;
    public static final int CMD_OTA_SEND_BLOCK = 0xE5;
    public static final int CMD_OTA_GET_REFRESH_STATUS = 0xE6;
    public static final int CMD_OTA_NOTIFY_UBOOT = 0xE7;
    public static final int CMD_LAUNCH_BULK_DATA = 0xE8;
    public static final int CMD_VENDOR_JIELI_S18 = 0xF0;
    public static final int CMD_VENDOR_EXTEND = 0xF1;
    public static final int CMD_SET_DEVICE_CONFIG = 0xF2;
    public static final int CMD_GET_DEVICE_CONFIG = 0xF3;
    public static final int CMD_NOTIFY_DEVICE_CONFIG = 0xF4;
    public static final int CMD_BLOB_MESSAGE = 0xFA;
    public static final int CMD_BLOB_CHUNK_DATA = 0xFB;

    public static String opCodeName(int opCode) {
        switch (opCode) {
            case CMD_DATA:
                return "CMD_DATA";
            case CMD_GET_TARGET_INFO:
                return "CMD_GET_TARGET_INFO";
            case CMD_SET_TARGET_INFO:
                return "CMD_SET_TARGET_INFO";
            case CMD_REPORT_DEVICE_STATUS:
                return "CMD_REPORT_DEVICE_STATUS";
            case CMD_AUTH_CHECK:
                return "CMD_AUTH_CHECK";
            case CMD_AUTH_SEND_CALC_RESULT:
                return "CMD_AUTH_SEND_CALC_RESULT";
            case CMD_VENDOR_EXTEND:
                return "CMD_VENDOR_EXTEND";
            case CMD_SET_DEVICE_CONFIG:
                return "CMD_SET_DEVICE_CONFIG";
            case CMD_GET_DEVICE_CONFIG:
                return "CMD_GET_DEVICE_CONFIG";
            case CMD_NOTIFY_DEVICE_CONFIG:
                return "CMD_NOTIFY_DEVICE_CONFIG";
            default:
                return String.format("0x%02X", opCode);
        }
    }

    // ---- response status -------------------------------------------------

    public static final int STATUS_SUCCESS = 0;
    public static final int STATUS_FAIL = 1;
    public static final int STATUS_UNKNOWN_CMD = 2;
    public static final int STATUS_BUSY = 3;
    public static final int STATUS_NO_RESOURCE = 4;
    public static final int STATUS_CRC_ERROR = 5;
    public static final int STATUS_ALL_DATA_CRC_ERROR = 6;
    public static final int STATUS_PARAMETER_ERROR = 7;
    public static final int STATUS_RESPONSE_DATA_OVER_LIMIT = 8;
    public static final int STATUS_DEVICE_NOT_SUPPORT = 9;
    public static final int STATUS_PARTIAL_OPERATE_FAILED = 10;

    public static String statusName(int status) {
        switch (status) {
            case STATUS_SUCCESS:
                return "SUCCESS";
            case STATUS_FAIL:
                return "FAIL";
            case STATUS_UNKNOWN_CMD:
                return "UNKNOWN_CMD";
            case STATUS_BUSY:
                return "BUSY";
            case STATUS_NO_RESOURCE:
                return "NO_RESOURCE";
            case STATUS_CRC_ERROR:
                return "CRC_ERROR";
            case STATUS_ALL_DATA_CRC_ERROR:
                return "ALL_DATA_CRC_ERROR";
            case STATUS_PARAMETER_ERROR:
                return "PARAMETER_ERROR";
            case STATUS_RESPONSE_DATA_OVER_LIMIT:
                return "RESPONSE_DATA_OVER_LIMIT";
            case STATUS_DEVICE_NOT_SUPPORT:
                return "DEVICE_NOT_SUPPORT";
            case STATUS_PARTIAL_OPERATE_FAILED:
                return "PARTIAL_OPERATE_FAILED";
            default:
                return "status(" + status + ")";
        }
    }

    // ---- GetTargetInfo attributes (TLV type of 0x02 responses) -----------

    public static final int ATTR_NAME = 0;
    public static final int ATTR_VERSION = 1;
    public static final int ATTR_BATTERY_COUNT = 2;
    public static final int ATTR_VID_PID = 3;
    public static final int ATTR_PROTOCOL_MTU = 4;
    public static final int ATTR_MANDATORY_UPGRADE = 5;
    public static final int ATTR_UBOOT_VERSION = 6;
    public static final int ATTR_BATTERY_LEVELS = 7;
    public static final int ATTR_CODEC_TYPE = 8;
    public static final int ATTR_POWER_MODE = 9;
    public static final int ATTR_FUNCTION_KEY = 10;
    public static final int ATTR_HOT_WORD = 11;
    public static final int ATTR_CHARSET = 12;
    public static final int ATTR_COLOR_TYPE = 13;
    public static final int ATTR_SPATIAL_AUDIO = 14;
    public static final int ATTR_VIRTUAL_SURROUND = 15;
    public static final int ATTR_BULK_DATA_RECV = 16;

    /** Mask value that asks for every attribute. */
    public static final int MASK_ALL = 0xFFFFFFFF;

    // ---- ReportDeviceStatus types (TLV type of 0x0E pushes) --------------

    public static final int STATUS_TYPE_BATTERY = 0;
    public static final int STATUS_TYPE_TWS = 1;
    public static final int STATUS_TYPE_LOCAL_RECORD = 2;
    public static final int STATUS_TYPE_ANC = 4;
    public static final int STATUS_TYPE_VOICE = 5;
    public static final int STATUS_TYPE_MUSIC_VIDEO = 6;

    // ---- CommonConfig / settings plane (0xF2, 0xF3, 0xF4) -----------------

    public static final int CFG_AUTO_ANSWER_PHONE = 3;
    public static final int CFG_FIT = 5;
    public static final int CFG_SOUND_EFFECT = 7;
    /** [ancState:1][ancLevel:1] */
    public static final int CFG_NOISE_LEVEL = 11;
    public static final int CFG_SPATIAL_AUDIO = 29;
    public static final int CFG_VIRTUAL_SURROUND = 36;
    /** [autoNoise:1] */
    public static final int CFG_AUTO_NOISE = 37;
    public static final int CFG_SN = 39;
    public static final int CFG_TIME = 40;
    public static final int CFG_ADAPTIVE_SENSE = 41;
    public static final int CFG_LOW_LATENCY = 47;
    public static final int CFG_SPECIAL = 52;
    public static final int CFG_SCENE_RENDERING = 54;
    public static final int CFG_CUSTOM_EQ = 55;
    public static final int CFG_DONGLE_STATUS = 56;
    public static final int CFG_NOTIFY_SOUND = 58;
    public static final int CFG_PERSONALIZED_NR = 59;
    public static final int CFG_EAR_CANAL_FIT = 60;
    public static final int CFG_EAR_CANAL_DETECTION = 62;
    public static final int CFG_ADAPTIVE_VOLUME = 72;
    public static final int CFG_BLUETOOTH_INFO = 74;
    public static final int CFG_APP_COUNTRY = 76;
    public static final int CFG_DONGLE_MODE = 77;
    public static final int CFG_PERSONAL_SPATIAL_AUDIO = 79;
    /** triples of [setType:1][gestureValue:1] */
    public static final int CFG_CLICK_SET = 83;
    public static final int CFG_SWIM_POOL = 84;
    public static final int CFG_RESTRICTED = 93;
    public static final int CFG_COMMUTING_IMMERSE = 103;
    public static final int CFG_EARBOX_SOUND_LIST = 114;
    public static final int CFG_EARBOX_SOUND = 115;
    public static final int CFG_EARBOX_SOUND_SETTING = 116;
    public static final int CFG_TRANSLATE_SETTINGS = 120;
    public static final int CFG_NOTIFICATION_VOLUME = 161;

    // ---- auth ------------------------------------------------------------

    public static final int AUTH_STAGE_NONE = 0;
    public static final int AUTH_STAGE_TARGET = 1;
    public static final int AUTH_STAGE_SELF = 2;
    public static final int AUTH_STAGE_OK = 3;
    public static final int AUTH_VERSION = 1;
    public static final int AUTH_RANDOM_FACTOR_LEN = 16;

    /** The hard-coded device-side resource the target stage compares against. */
    public static final byte[] AUTH_TARGET_RESOURCE = {
            0x02, 0x70, 0x61, 0x73, 0x73
    };
}
