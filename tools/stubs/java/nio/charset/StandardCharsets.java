package java.nio.charset;
/** Signature-only stub for the offline compiler; the real JRE provides the implementation. */
public final class StandardCharsets {
    private StandardCharsets() {}
    public static final Charset UTF_8 = new Charset() { public String name() { return "UTF-8"; } };
}
