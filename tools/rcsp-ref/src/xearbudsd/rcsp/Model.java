package xearbudsd.rcsp;

/** One row of the model index: the {@code (vid, pid)} identity and its human name. */
public final class Model {

    public final String pattern;
    public final String name;
    public final int vendorId;
    public final int productId;
    public final int pdid;

    public Model(String pattern, String name, int vendorId, int productId, int pdid) {
        this.pattern = pattern;
        this.name = name;
        this.vendorId = vendorId;
        this.productId = productId;
        this.pdid = pdid;
    }

    public boolean matches(int vid, int pid) {
        return vendorId == vid && productId == pid;
    }

    @Override
    public String toString() {
        return name + " [" + (pattern == null ? "-" : pattern) + "]"
                + String.format(" vid=%d(0x%04X) pid=%d(0x%04X) pdid=%d",
                vendorId, vendorId, productId, productId, pdid);
    }
}
