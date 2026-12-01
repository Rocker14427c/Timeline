package java.time;
import java.io.Serializable;
public abstract class ZoneId implements Serializable {
    public abstract String getId();
    public static ZoneId systemDefault() { return null; }
    public static ZoneId of(String zoneId) { return null; }
    public boolean equals(Object obj) { return super.equals(obj); }
    public int hashCode() { return 0; }
    public String toString() { return ""; }
}
