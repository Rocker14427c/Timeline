package java.text;
public class SimpleDateFormat extends DateFormat {
    public SimpleDateFormat() {}
    public SimpleDateFormat(String pattern) {}
    public SimpleDateFormat(String pattern, java.util.Locale locale) {}
    public StringBuffer format(Object obj, StringBuffer toAppendTo, FieldPosition pos) { return toAppendTo; }
    public java.util.Date parse(String source) throws ParseException { return new java.util.Date(); }
    public Object parseObject(String source) throws ParseException { return parse(source); }
}
