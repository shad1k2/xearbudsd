package xearbudsd.rcsp;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Offline model registry keyed on the {@code (vid, pid)} pair from the BLE scan response.
 *
 * <p>Never key on the advertised name: the Xiaomi advertisement on this family carries no Local
 * Name at all. The pair is also the canonical identity the device reports in GetTargetInfo
 * attribute 3, so the same key works before and after the link is up.
 *
 * <p>26 rows, transcribed from the app's own synced device database. {@code pattern} is not
 * unique (two models share {@code o77g}), which is exactly why this registry is keyed on the
 * numeric pair.
 */
public final class ModelRegistry {

    public static final int XIAOMI_VID = 10007; // 0x2717

    private static final List<Model> MODELS;

    static {
        List<Model> models = new ArrayList<>();
        models.add(new Model("k75g", "Xiaomi Buds 3", 10007, 20523, 9979));
        models.add(new Model("L76g", "Redmi Buds 4 Pro", 23117, 59919, 9444));
        models.add(new Model("L77g", "Redmi Buds 4", 10007, 20535, 9445));
        models.add(new Model("k73a", "Xiaomi Buds 3T Pro", 10007, 20525, 9980));
        models.add(new Model("l71g", "Xiaomi Buds 4 Pro", 10007, 20539, 9883));
        models.add(new Model("k75s", "Xiaomi Buds 3 Star Wars", 10007, 20570, 11520));
        models.add(new Model("m79arg", "Redmi Buds 4 Active", 10007, 20575, 12244));
        models.add(new Model("n77g", "Redmi Buds 5", 10007, 20597, 15517));
        models.add(new Model("n76g", "Redmi Buds 5 Pro", 10007, 20589, 14805));
        models.add(new Model("n75g", "Xiaomi Buds 5", 10007, 20610, 17347));
        models.add(new Model("n79g", "Redmi Buds 6 Active", 10007, 20617, 17719));
        models.add(new Model("n79ag", "Redmi Buds 6 Lite", 10007, 20619, 17721));
        models.add(new Model("n74ag", "Xiaomi OpenWear Stereo", 10007, 20608, 17128));
        models.add(new Model("n79bg", "Redmi Buds 6 Play", 10007, 20635, 19804));
        models.add(new Model("o77g", "Redmi Buds 6", 10007, 20640, 20732));
        models.add(new Model("o77g", "Xiaomi Buds 5 Pro Wi-Fi", 10007, 20652, 21039));
        models.add(new Model("o71btg", "Xiaomi Buds 5 Pro", 10007, 20660, 22768));
        models.add(new Model("o76g", "Redmi Buds 6 Pro", 10007, 20638, 20831));
        models.add(new Model("p76g", "REDMI Buds 8 Pro", 10007, 20709, 26914));
        models.add(new Model("p79g", "REDMI Buds 8 Active", 10007, 20706, 27032));
        models.add(new Model("o74g", "Xiaomi OpenWear Stereo Pro", 10007, 20695, 25844));
        models.add(new Model("P75", "Xiaomi Buds 6", 10007, 20715, 28252));
        models.add(new Model("o70cg", "REDMI Headphones Neo", 10007, 20720, 33104));
        models.add(new Model(null, "REDMI Buds 8 Lite", 10007, 20719, 28424));
        models.add(new Model(null, "Xiaomi Clip", 10007, 20700, 39002));
        models.add(new Model(null, "REDMI Buds 8", 10007, 20723, 30153));
        MODELS = Collections.unmodifiableList(models);
    }

    private ModelRegistry() {
    }

    public static List<Model> all() {
        return MODELS;
    }

    public static Model find(int vendorId, int productId) {
        for (Model model : MODELS) {
            if (model.matches(vendorId, productId)) {
                return model;
            }
        }
        return null;
    }

    /** The Xiaomi Buds 3 row this project was built against. */
    public static Model buds3() {
        return find(XIAOMI_VID, 0x502B);
    }

    /**
     * Whether this product needs the 0xF1 vendor translator. Buds 3 (0x502B) does not: the app's
     * {@code convert2Vendor2717Command} knows only 13503, 20506, 20508 and 20512.
     */
    public static boolean needsVendorTranslator(int vendorId, int productId) {
        if (vendorId == 1494) { // 0x05D6 JieLi family
            return true;
        }
        if (vendorId == 23117) { // 0x5A2D ZiMi family
            return true;
        }
        if (vendorId == XIAOMI_VID) {
            return productId == 13503
                    || productId == 20506
                    || productId == 20508
                    || productId == 20512;
        }
        return false;
    }
}
