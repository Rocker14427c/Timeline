package com.timeline24.tracker.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Export and import through the Storage Access Framework.
 *
 * <p>The app has no INTERNET permission and holds no storage permission: the user picks the
 * destination and the source with the system picker, and this class only writes to or reads from
 * the URI it is handed. Reads are capped so a hostile or corrupt file cannot exhaust memory.
 */
public final class Backup {

  public static final int REQUEST_EXPORT_JSON = 5101;
  public static final int REQUEST_EXPORT_CSV = 5102;
  public static final int REQUEST_IMPORT_JSON = 5103;

  private static final String TYPE_JSON = "application/json";
  private static final String TYPE_CSV = "text/csv";
  /** A real backup is a few tens of kilobytes; 8 MB is generous and still safe to hold. */
  private static final int MAX_BYTES = 8 * 1024 * 1024;

  private Backup() {}

  public static void exportJson(Activity activity) {
    create(activity, REQUEST_EXPORT_JSON, TYPE_JSON, fileName(activity, "json"));
  }

  public static void exportCsv(Activity activity) {
    create(activity, REQUEST_EXPORT_CSV, TYPE_CSV, fileName(activity, "csv"));
  }

  public static void importJson(Activity activity) {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    // Some file providers label a .json backup as octet-stream or plain text.
    intent.setType("*/*");
    intent.putExtra(Intent.EXTRA_MIME_TYPES,
        new String[] { TYPE_JSON, "text/plain", "application/octet-stream" });
    try {
      activity.startActivityForResult(intent, REQUEST_IMPORT_JSON);
    } catch (Throwable ignored) {
      // No document provider on this device: reported by the caller through the snack.
    }
  }

  private static void create(Activity activity, int requestCode, String type, String name) {
    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType(type);
    intent.putExtra(Intent.EXTRA_TITLE, name);
    try {
      activity.startActivityForResult(intent, requestCode);
    } catch (Throwable ignored) {
      // Handled by the caller: the export simply does not start.
    }
  }

  /** A sortable, local-time file name such as {@code 24h-tracker-20260212-2145.json}. */
  public static String fileName(Context c, String extension) {
    SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US);
    format.setTimeZone(Prefs.timeZone());
    return "24h-tracker-" + format.format(new Date(System.currentTimeMillis())) + "." + extension;
  }

  /** Writes UTF-8 text to a picker-chosen URI. True only when everything was flushed. */
  public static boolean write(Context c, Uri uri, String content) {
    if (uri == null || content == null) return false;
    OutputStream out = null;
    try {
      out = c.getContentResolver().openOutputStream(uri, "wt");
      if (out == null) return false;
      out.write(content.getBytes("UTF-8"));
      out.flush();
      return true;
    } catch (Throwable ignored) {
      return false;
    } finally {
      close(out);
    }
  }

  /** Reads a picker-chosen URI as UTF-8 text, or null when it is unreadable or too large. */
  public static String read(Context c, Uri uri) {
    if (uri == null) return null;
    InputStream in = null;
    try {
      in = c.getContentResolver().openInputStream(uri);
      if (in == null) return null;
      ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
      byte[] buffer = new byte[8192];
      int total = 0;
      int read;
      while ((read = in.read(buffer)) > 0) {
        total += read;
        if (total > MAX_BYTES) return null;
        out.write(buffer, 0, read);
      }
      return new String(out.toByteArray(), "UTF-8");
    } catch (Throwable ignored) {
      return null;
    } finally {
      close(in);
    }
  }

  private static void close(java.io.Closeable closeable) {
    if (closeable == null) return;
    try {
      closeable.close();
    } catch (Throwable ignored) {
      // Nothing useful to do while cleaning up.
    }
  }
}
