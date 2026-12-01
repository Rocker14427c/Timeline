// Compile-time API stub (JetBrains mockJDK-1.8 ships no java.text package).
// Never used at runtime: tests run on a full JDK whose java.text is authoritative.
package java.text;
public class ParseException extends Exception {
    public ParseException(String s, int errorOffset) { super(s); }
    public int getErrorOffset() { return 0; }
}
