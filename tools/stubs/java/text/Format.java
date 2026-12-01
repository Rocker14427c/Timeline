package java.text;
public abstract class Format {
    public StringBuffer format(Object obj, StringBuffer toAppendTo, FieldPosition pos) { return toAppendTo; }
    public final String format(Object obj) { return format(obj, new StringBuffer(), new FieldPosition(0)).toString(); }
    public abstract Object parseObject(String source) throws ParseException;
}
