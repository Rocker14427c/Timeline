package java.text;
public abstract class DateFormat extends Format {
    public void setTimeZone(java.util.TimeZone zone) {}
    public java.util.TimeZone getTimeZone() { return java.util.TimeZone.getDefault(); }
    public final String format(java.util.Date date) {
        return format((Object) date, new StringBuffer(), new FieldPosition(0)).toString();
    }
    public java.util.Date parse(String source) throws ParseException { return new java.util.Date(); }
    public static final int ERA = 0;
    public static final int YEAR = 1;
    public static final int MONTH = 2;
    public static final int DATE = 3;
    public static final int HOUR_OF_DAY = 11;
    public static final int MINUTE = 12;
}
