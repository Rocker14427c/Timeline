package com.timeline24.tracker.ui;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.content.res.ColorStateList;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.timeline24.tracker.BuildConfig;
import com.timeline24.tracker.R;
import com.timeline24.tracker.Tracker;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Operation;

/**
 * Settings: appearance, time and day, notifications, widget and tile, data and support.
 *
 * <p>A row is an icon, a title, an optional one- or two-line summary <em>under</em> the title, and
 * a trailing slot that holds only a short current value plus a chevron. Every change is written to
 * {@link Prefs} (or, for the day boundary, through {@link Tracker} so the engine re-anchors today)
 * before the screen repaints, and every row that looks tappable is tappable.
 */
public final class SettingsScreen extends Screen {

  private Row languageValue;
  private Row themeValue;
  private Row accentValue;
  private Row formatValue;
  private Row weekValue;
  private Row boundaryValue;
  private Row quietValue;
  private Row widgetThemeValue;
  private Row notificationRow;
  private Row versionValue;
  private Row batteryValue;

  public SettingsScreen(Host host) {
    super(host);
  }

  @Override
  protected void build(LinearLayout root) {
    Activity c = activity();
    Ds ds = ds();

    add(root, ds.title(c, s(R.string.settings_title)));
    addGap(root, Ds.S4);

    // ------------------------------------------------------------ appearance
    add(root, section(s(R.string.appearance_title)));
    LinearLayout appearance = card();
    themeValue = valueRow(appearance, R.drawable.ic_theme, s(R.string.theme_title), null,
        themeLabel(Prefs.theme(c)), new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            chooseTheme();
          }
        });
    appearance.addView(ds().divider(activity()), Widgets.fill());
    accentValue = valueRow(appearance, R.drawable.ic_palette, s(R.string.accent_title),
        s(R.string.accent_summary), accentLabel(), new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            chooseAccent();
          }
        });
    appearance.addView(ds().divider(activity()), Widgets.fill());
    // Was a row with no listener at all: it looked like a setting, read "English and Hindi are
    // bundled", and did nothing when tapped. The override now exists and is applied in
    // MainActivity.attachBaseContext, so the whole catalogue switches.
    languageValue = valueRow(appearance, R.drawable.ic_globe, s(R.string.language_title),
        s(R.string.language_summary), languageLabel(), new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            chooseLanguage();
          }
        });
    appearance.addView(ds.divider(c), Widgets.fill());
    // Haptics is how the app feels, so it lives with appearance rather than in a section of its own
    // holding a single switch.
    appearance.addView(Widgets.switchRow(c, ds, s(R.string.haptics_title),
        s(R.string.haptics_summary), Prefs.haptics(c),
        new CompoundButton.OnCheckedChangeListener() {
          @Override
          public void onCheckedChanged(CompoundButton button, boolean checked) {
            Prefs.setHaptics(activity(), checked);
            if (checked) host.haptic(button);
          }
        }), Widgets.fill());
    add(root, appearance);
    addGap(root, Ds.S5);

    // ------------------------------------------------------------ time
    add(root, section(s(R.string.time_title)));
    LinearLayout time = card();
    formatValue = valueRow(time, R.drawable.ic_clock, s(R.string.time_format_title), null,
        formatLabel(), new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            chooseTimeFormat();
          }
        });
    time.addView(ds().divider(activity()), Widgets.fill());
    weekValue = valueRow(time, R.drawable.ic_calendar, s(R.string.week_start_title), null,
        weekLabel(), new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            chooseWeekStart();
          }
        });
    time.addView(ds().divider(activity()), Widgets.fill());
    boundaryValue = valueRow(time, R.drawable.ic_moon, s(R.string.day_boundary_title),
        null, boundaryLabel(), new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            chooseDayBoundary();
          }
        });
    add(root, time);
    addGap(root, Ds.S5);

    // ------------------------------------------------------------ notifications
    add(root, section(s(R.string.notifications_title)));
    LinearLayout notifications = card();
    notifications.addView(Widgets.switchRow(c, ds, s(R.string.notifications_enabled),
        s(R.string.notifications_enabled_summary), Prefs.notifications(c),
        new CompoundButton.OnCheckedChangeListener() {
          @Override
          public void onCheckedChanged(CompoundButton button, boolean checked) {
            Prefs.setNotifications(activity(), checked);
            if (checked) {
              Notifier.ensureChannels(activity());
              if (!Notifier.permissionGranted(activity())) requestNotificationPermission();
            } else {
              Notifier.cancelAll(activity());
            }
            host.refresh();
          }
        }), Widgets.fill());
    notifications.addView(Widgets.switchRow(c, ds, s(R.string.notifications_summary_day),
        s(R.string.notifications_summary_day_summary), Prefs.summaryNotifications(c),
        new CompoundButton.OnCheckedChangeListener() {
          @Override
          public void onCheckedChanged(CompoundButton button, boolean checked) {
            Prefs.setSummaryNotifications(activity(), checked);
          }
        }), Widgets.fill());
    notifications.addView(ds.divider(c), Widgets.fill());
    quietValue = valueRow(notifications, R.drawable.ic_quiet, s(R.string.quiet_hours_title),
        null, quietLabel(), new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            showQuietHours();
          }
        });
    add(root, notifications);
    addGap(root, Ds.S5);

    // ------------------------------------------------------------ widget
    add(root, section(s(R.string.widget_title_settings)));
    LinearLayout widget = card();
    widgetThemeValue = valueRow(widget, R.drawable.ic_widgets, s(R.string.widget_theme_title),
        null, widgetThemeLabel(), new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            chooseWidgetTheme();
          }
        });
    widget.addView(ds.divider(c), Widgets.fill());
    widget.addView(Widgets.switchRow(c, ds, s(R.string.widget_compact_title),
        s(R.string.widget_compact_summary), Prefs.widgetCompact(c),
        new CompoundButton.OnCheckedChangeListener() {
          @Override
          public void onCheckedChanged(CompoundButton button, boolean checked) {
            Prefs.setWidgetCompact(activity(), checked);
            Tracker.push(activity(), host.data());
          }
        }), Widgets.fill());
    widget.addView(ds.divider(c), Widgets.fill());
    // Not a setting: an app cannot add its own quick-settings tile, so this row explains the one
    // instead of pretending to be a control. Tapping it used to repeat its own hint as a toast.
    row(widget, R.drawable.ic_tune, s(R.string.tile_label), s(R.string.tile_switch_hint), null);
    add(root, widget);
    addGap(root, Ds.S5);

    // ------------------------------------------------------------ data
    add(root, section(s(R.string.data_title)));
    LinearLayout data = card();
    row(data, R.drawable.ic_export, s(R.string.export_json), backupLabel(),
        new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            Backup.exportJson(activity());
          }
        });
    data.addView(ds.divider(c), Widgets.fill());
    row(data, R.drawable.ic_chart, s(R.string.export_csv), s(R.string.history_retention),
        new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            Backup.exportCsv(activity());
          }
        });
    data.addView(ds.divider(c), Widgets.fill());
    row(data, R.drawable.ic_import, s(R.string.import_backup), s(R.string.import_warning),
        new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            Backup.importJson(activity());
          }
        });
    data.addView(ds.divider(c), Widgets.fill());
    TextView privacy = ds.text(c, s(R.string.export_summary), Ds.TEXT_EYEBROW, ds.textMuted, false);
    LinearLayout.LayoutParams privacyParams = Widgets.fill();
    privacyParams.topMargin = ds.dp(Ds.S3);
    data.addView(privacy, privacyParams);
    add(root, data);
    addGap(root, Ds.S5);

    // ------------------------------------------------------------ support
    add(root, section(s(R.string.support_title)));
    LinearLayout support = card();
    batteryValue = valueRow(support, R.drawable.ic_battery, s(R.string.battery_title),
        s(R.string.battery_summary), batteryLabel(), new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            requestBatteryExemption();
          }
        });
    support.addView(ds.divider(c), Widgets.fill());
    notificationRow = valueRow(support, R.drawable.ic_bell,
        s(R.string.notification_permission_title), s(R.string.notification_permission_row),
        s(R.string.permission_not_granted), new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            requestNotificationPermission();
          }
        });
    support.addView(ds.divider(c), Widgets.fill());
    row(support, R.drawable.ic_info, s(R.string.help_title), s(R.string.help_summary),
        new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            showHelp();
          }
        });
    support.addView(ds.divider(c), Widgets.fill());
    row(support, R.drawable.ic_lock, s(R.string.privacy_title), s(R.string.privacy_summary),
        new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            showPrivacy();
          }
        });
    support.addView(ds.divider(c), Widgets.fill());
    versionValue = valueRow(support, R.drawable.ic_badge, s(R.string.about_title), null,
        s(R.string.version_line, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE), null);
    // Undocumented on purpose: a long press audits the screen that is showing against the same four
    // rules CI runs over a hierarchy dump, so a layout problem can be reported from a real device in
    // a real configuration. No permission, no network - it only reads views already on screen.
    versionValue.line.setLongClickable(true);
    versionValue.line.setOnLongClickListener(new View.OnLongClickListener() {
      @Override
      public boolean onLongClick(View view) {
        LayoutCheck.show(activity());
        return true;
      }
    });
    add(root, support);
  }

  // ------------------------------------------------------------------ bind

  @Override
  public void bind(Data data, long now) {
    Activity c = activity();
    themeValue.value.setText(themeLabel(Prefs.theme(c)));
    accentValue.value.setText(accentLabel());
    formatValue.value.setText(formatLabel());
    weekValue.value.setText(weekLabel());
    quietValue.value.setText(quietLabel());
    widgetThemeValue.value.setText(widgetThemeLabel());
    batteryValue.value.setText(batteryLabel());
    boundaryValue.value.setText(boundaryLabel());
    versionValue.value.setText(s(R.string.version_line, BuildConfig.VERSION_NAME,
        BuildConfig.VERSION_CODE));
    if (!Notifier.permissionGranted(c)) {
      notificationRow.line.setVisibility(View.VISIBLE);
      notificationRow.value.setText(s(R.string.permission_not_granted));
    } else if (Prefs.notifications(c) && !Notifier.canPost(c)) {
      // Permission granted, but the user turned the app off in system settings.
      notificationRow.line.setVisibility(View.VISIBLE);
      notificationRow.value.setText(s(R.string.permission_blocked));
    } else {
      notificationRow.line.setVisibility(View.GONE);
    }
    languageValue.value.setText(languageLabel());
  }

  // ------------------------------------------------------------------ rows

  private TextView section(String label) {
    return Widgets.sectionHeader(activity(), ds(), label);
  }

  private LinearLayout card() {
    return Widgets.card(activity(), ds());
  }

  /** A settings row plus its trailing value view, so a row can be updated or hidden as a whole. */
  private static final class Row {
    final LinearLayout line;
    /** Null for a row that carries no short value; the summary lives inside {@code line}. */
    final TextView value;

    Row(LinearLayout line, TextView value) {
      this.line = line;
      this.value = value;
    }
  }

  /**
   * A row that only explains itself. The prose goes under the title, where a reader looks for it,
   * and the trailing slot holds nothing but a chevron.
   */
  private Row row(LinearLayout parent, int iconRes, String title, String summary,
      View.OnClickListener listener) {
    return buildRow(parent, iconRes, title, summary, null, listener);
  }

  /**
   * A row whose trailing slot holds a short current value - a theme name, a time, a date - which
   * {@link #bind} keeps up to date.
   *
   * <p>Long prose must never be passed as {@code value}. v1.3.51 put every row's explanation in the
   * trailing slot: the title column, which carries the weight, was squeezed to a sliver while the
   * unweighted trailing text wrapped to three or four lines, so each row grew to several times its
   * content and the setting's own name was the smallest thing on it.
   */
  private Row valueRow(LinearLayout parent, int iconRes, String title, String summary, String value,
      View.OnClickListener listener) {
    return buildRow(parent, iconRes, title, summary, value, listener);
  }

  private Row buildRow(LinearLayout parent, int iconRes, String title, String summary, String value,
      View.OnClickListener listener) {
    Activity c = activity();
    Ds ds = ds();
    TextView valueView = null;
    View trailing = null;
    if (value != null) {
      valueView = ds.text(c, value, Ds.TEXT_LABEL, ds.textSecondary, true);
      trailing = valueView;
    }
    if (listener != null) {
      ImageView chevron = new ImageView(c);
      chevron.setImageResource(R.drawable.ic_chevron);
      chevron.setImageTintList(ColorStateList.valueOf(ds.textMuted));
      chevron.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
      // Decorative: the row itself carries the title and the value to TalkBack.
      chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      if (trailing == null) {
        trailing = chevron;
      } else {
        LinearLayout holder = new LinearLayout(c);
        holder.setOrientation(LinearLayout.HORIZONTAL);
        holder.setGravity(Gravity.CENTER_VERTICAL);
        holder.addView(trailing, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(ds.dp(18),
            ds.dp(18));
        chevronParams.leftMargin = ds.dp(Ds.S2);
        holder.addView(chevron, chevronParams);
        trailing = holder;
      }
    }
    LinearLayout line = Widgets.settingRow(c, ds, iconRes, title, summary, trailing);
    line.setMinimumHeight(ds.dp(56));
    if (listener != null) {
      line.setBackground(ds.touch(Ds.RADIUS_CHIP, 0));
      line.setClickable(true);
      line.setFocusable(true);
      line.setOnClickListener(listener);
      line.setContentDescription(summary == null || summary.length() == 0 ? title
          : title + ", " + summary);
    }
    parent.addView(line, Widgets.fill());
    return new Row(line, valueView);
  }

  private void showMessage(String message) {
    host.showMessage(message);
  }

  // ------------------------------------------------------------------ labels

  private String themeLabel(int theme) {
    switch (theme) {
      case Prefs.THEME_LIGHT: return s(R.string.theme_light);
      case Prefs.THEME_AMOLED: return s(R.string.theme_amoled);
      case Prefs.THEME_SYSTEM: return s(R.string.theme_system);
      case Prefs.THEME_DARK:
      default: return s(R.string.theme_dark);
    }
  }

  /**
   * The language row shows each language in its own script on purpose: a user who cannot read the
   * current one can still find theirs.
   */
  private String languageLabel() {
    String code = Prefs.language(activity());
    if ("en".equals(code)) return "English";
    if ("hi".equals(code)) return "\u0939\u093f\u0928\u094d\u0926\u0940";
    return s(R.string.language_system);
  }

  private String accentLabel() {
    int index = Prefs.accentIndex(activity());
    if (index <= 0) return s(R.string.color_auto);
    String[] names = activity().getResources().getStringArray(R.array.swatch_names);
    return index < names.length ? names[index] : s(R.string.accent_summary);
  }

  private String formatLabel() {
    Boolean explicit = Prefs.use24HourFormat(activity());
    if (explicit == null) return s(R.string.theme_system);
    return explicit.booleanValue() ? s(R.string.time_format_24) : s(R.string.time_format_12);
  }

  private String weekLabel() {
    switch (Prefs.weekStart(activity())) {
      case Prefs.WEEK_START_MONDAY: return s(R.string.week_start_monday);
      case Prefs.WEEK_START_SATURDAY: return s(R.string.week_start_saturday);
      case Prefs.WEEK_START_SUNDAY:
      default: return s(R.string.week_start_sunday);
    }
  }

  private String boundaryLabel() {
    Data data = host.data();
    int hour = data == null ? Prefs.dayStartHour(activity()) : data.dayStartHour;
    return s(R.string.day_boundary_picker_at, TimeFmt.hourLabel(activity(), hour));
  }

  private String quietLabel() {
    Activity c = activity();
    int start = Prefs.quietStart(c);
    if (start == Prefs.QUIET_OFF) return s(R.string.quiet_hours_off);
    return s(R.string.quiet_hours_summary, TimeFmt.hourLabel(c, start),
        TimeFmt.hourLabel(c, Prefs.quietEnd(c)));
  }

  private String widgetThemeLabel() {
    switch (Prefs.widgetThemeMode(activity())) {
      case Prefs.WIDGET_THEME_DARK: return s(R.string.widget_theme_dark);
      case Prefs.WIDGET_THEME_LIGHT: return s(R.string.widget_theme_light);
      case Prefs.WIDGET_THEME_AUTO:
      default: return s(R.string.widget_theme_auto);
    }
  }

  private String backupLabel() {
    long at = Prefs.lastBackupAt(activity());
    // Short: this is the row's summary line. Where a backup goes and what it contains is the
    // footnote at the bottom of the card, written once instead of repeated on every row.
    if (at <= 0L) return s(R.string.backup_never);
    return TimeFmt.dateFull(activity(), at) + " · " + TimeFmt.clock(activity(), at);
  }

  /** Short state for the row's trailing slot; the explanation is the row's summary line. */
  private String batteryLabel() {
    if (Build.VERSION.SDK_INT < 23) return s(R.string.permission_not_granted);
    try {
      android.os.PowerManager power =
          (android.os.PowerManager) activity().getSystemService(Activity.POWER_SERVICE);
      if (power != null && power.isIgnoringBatteryOptimizations(activity().getPackageName())) {
        return s(R.string.permission_granted);
      }
    } catch (Throwable ignored) {
      // A platform without the query keeps offering the row.
    }
    return s(R.string.permission_not_granted);
  }

  // ------------------------------------------------------------------ pickers

  private void chooseTheme() {
    final String[] options = { s(R.string.theme_system), s(R.string.theme_dark),
        s(R.string.theme_light), s(R.string.theme_amoled) };
    Pickers.choose(activity(), s(R.string.theme_title), options, null, Prefs.theme(activity()),
        new Pickers.IntListener() {
          @Override
          public void onPick(int value) {
            Prefs.setTheme(activity(), value);
            // A theme change has to re-resolve every colour, so the activity restarts itself.
            activity().recreate();
          }
        });
  }

  private void chooseLanguage() {
    final String[] codes = { Lang.SYSTEM, "en", "hi" };
    String[] options = { s(R.string.language_system), "English",
        "\u0939\u093f\u0928\u094d\u0926\u0940" };
    String[] summaries = { s(R.string.language_summary), null, null };
    String stored = Prefs.language(activity());
    int current = 0;
    for (int i = 0; i < codes.length; i++) {
      if (codes[i].equals(stored)) current = i;
    }
    Pickers.choose(activity(), s(R.string.language_title), options, summaries, current,
        new Pickers.IntListener() {
          @Override
          public void onPick(int value) {
            Prefs.setLanguage(activity(), codes[value]);
            // Every string on screen has to be re-resolved, so the activity restarts itself exactly
            // as it already does for a theme change.
            activity().recreate();
          }
        });
  }

  private void chooseAccent() {
    Pickers.colorPicker(activity(), ds(), Prefs.accentIndex(activity()),
        new Pickers.IntListener() {
          @Override
          public void onPick(int value) {
            Prefs.setAccentIndex(activity(), value);
            activity().recreate();
          }
        });
  }

  private void chooseTimeFormat() {
    Boolean explicit = Prefs.use24HourFormat(activity());
    int current = explicit == null ? 0 : (explicit.booleanValue() ? 2 : 1);
    String[] options = { s(R.string.theme_system), s(R.string.time_format_12),
        s(R.string.time_format_24) };
    // Was language_summary, so the 12/24-hour picker explained that "English and Hindi are
    // bundled" underneath its own System default option.
    String[] summaries = { s(R.string.time_format_summary), null, null };
    Pickers.choose(activity(), s(R.string.time_format_title), options, summaries, current,
        new Pickers.IntListener() {
          @Override
          public void onPick(int value) {
            if (value == 0) Prefs.clearTimeFormat(activity());
            else Prefs.set24HourFormat(activity(), value == 2);
            host.refresh();
          }
        });
  }

  private void chooseWeekStart() {
    final int[] days = { Prefs.WEEK_START_SUNDAY, Prefs.WEEK_START_MONDAY,
        Prefs.WEEK_START_SATURDAY };
    String[] options = { s(R.string.week_start_sunday), s(R.string.week_start_monday),
        s(R.string.week_start_saturday) };
    int current = 0;
    for (int i = 0; i < days.length; i++) {
      if (days[i] == Prefs.weekStart(activity())) current = i;
    }
    Pickers.choose(activity(), s(R.string.week_start_title), options, null, current,
        new Pickers.IntListener() {
          @Override
          public void onPick(int value) {
            Prefs.setWeekStart(activity(), days[value]);
            host.refresh();
          }
        });
  }

  private void chooseDayBoundary() {
    Data data = host.data();
    final int current = data == null ? Prefs.dayStartHour(activity()) : data.dayStartHour;
    LinearLayout body = new LinearLayout(activity());
    body.setOrientation(LinearLayout.VERTICAL);
    body.addView(ds().text(activity(), s(R.string.day_boundary_warning), Ds.TEXT_LABEL,
        ds().textSecondary, false), Widgets.fill());
    Sheet.show(activity(), s(R.string.day_boundary_title), body, s(R.string.ok),
        new Sheet.Action() {
          @Override
          public void run() {
            Pickers.dayBoundaryPicker(activity(), ds(), current, new Pickers.IntListener() {
              @Override
              public void onPick(int value) {
                Operation operation = Tracker.setDayStartHour(activity(), value);
                host.showOperation(operation);
                if (operation.ok) {
                  Prefs.setDayStartHour(activity(), value);
                  host.refresh();
                }
              }
            });
          }
        });
  }

  private void chooseWidgetTheme() {
    final int[] modes = { Prefs.WIDGET_THEME_AUTO, Prefs.WIDGET_THEME_DARK,
        Prefs.WIDGET_THEME_LIGHT };
    String[] options = { s(R.string.widget_theme_auto), s(R.string.widget_theme_dark),
        s(R.string.widget_theme_light) };
    int current = 0;
    for (int i = 0; i < modes.length; i++) {
      if (modes[i] == Prefs.widgetThemeMode(activity())) current = i;
    }
    Pickers.choose(activity(), s(R.string.widget_theme_title), options, null, current,
        new Pickers.IntListener() {
          @Override
          public void onPick(int value) {
            Prefs.setWidgetThemeMode(activity(), modes[value]);
            Tracker.push(activity(), host.data());
            host.refresh();
          }
        });
  }

  /** Quiet hours wrap past midnight, so both ends are plain hours with an off switch. */
  private void showQuietHours() {
    final Activity c = activity();
    final Ds ds = ds();
    final int[] start = { Prefs.quietStart(c) };
    final int[] end = { Prefs.quietEnd(c) };
    if (start[0] == Prefs.QUIET_OFF) start[0] = 22;
    if (end[0] == Prefs.QUIET_OFF) end[0] = 7;

    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    final boolean[] enabled = { Prefs.quietStart(c) != Prefs.QUIET_OFF };
    body.addView(Widgets.switchRow(c, ds, s(R.string.quiet_hours_title), null, enabled[0],
        new CompoundButton.OnCheckedChangeListener() {
          @Override
          public void onCheckedChanged(CompoundButton button, boolean checked) {
            enabled[0] = checked;
          }
        }), Widgets.fill());

    final Stepper startStepper = new Stepper(c, ds, 0, 23, 1, start[0], "",
        s(R.string.quiet_hours_title));
    body.addView(Widgets.labeled(c, ds, s(R.string.quiet_hours_title), startStepper),
        Widgets.fill());
    final Stepper endStepper = new Stepper(c, ds, 0, 23, 1, end[0], "", s(R.string.quiet_hours_title));
    LinearLayout.LayoutParams endParams = Widgets.fill();
    endParams.topMargin = ds.dp(Ds.S4);
    body.addView(Widgets.labeled(c, ds, s(R.string.quiet_hours_title), endStepper), endParams);

    final TextView preview = ds.text(c, "", Ds.TEXT_LABEL, ds.textSecondary, false);
    LinearLayout.LayoutParams previewParams = Widgets.fill();
    previewParams.topMargin = ds.dp(Ds.S4);
    body.addView(preview, previewParams);
    Runnable repaint = new Runnable() {
      @Override
      public void run() {
        preview.setText(TimeFmt.hourLabel(c, startStepper.getValue()) + " → "
            + TimeFmt.hourLabel(c, endStepper.getValue()));
      }
    };
    startStepper.setListener(new Stepper.Listener() {
      @Override
      public void onChange(int value) {
        preview.setText(TimeFmt.hourLabel(c, value) + " → "
            + TimeFmt.hourLabel(c, endStepper.getValue()));
      }
    });
    endStepper.setListener(new Stepper.Listener() {
      @Override
      public void onChange(int value) {
        preview.setText(TimeFmt.hourLabel(c, startStepper.getValue()) + " → "
            + TimeFmt.hourLabel(c, value));
      }
    });
    repaint.run();

    Sheet.show(c, s(R.string.quiet_hours_title), body, s(R.string.save), new Sheet.Action() {
      @Override
      public void run() {
        if (enabled[0]) {
          Prefs.setQuietHours(c, startStepper.getValue(), endStepper.getValue());
        } else {
          Prefs.setQuietHours(c, Prefs.QUIET_OFF, Prefs.QUIET_OFF);
        }
        host.refresh();
      }
    });
  }

  // ------------------------------------------------------------------ system

  private void requestNotificationPermission() {
    Activity c = activity();
    Notifier.ensureChannels(c);
    if (Notifier.permissionGranted(c)) {
      host.showMessage(s(R.string.notifications_enabled_summary));
      return;
    }
    if (Build.VERSION.SDK_INT >= 33 && !Prefs.notificationAsked(c)) {
      Prefs.setNotificationAsked(c);
      c.requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" },
          Notifier.PERMISSION_REQUEST);
      return;
    }
    // Android shows the system dialog once or twice and then answers the request with an immediate
    // denial, so asking again does literally nothing - which is how this row came to look broken.
    // From here the only way in is the system's own notification settings.
    showNotificationBlocked();
  }

  private void showNotificationBlocked() {
    Sheet.show(activity(), s(R.string.notification_permission_title),
        ds().text(activity(), s(R.string.notif_permission_denied), Ds.TEXT_LABEL,
            ds().textSecondary, false),
        s(R.string.open_settings), new Sheet.Action() {
          @Override
          public void run() {
            openNotificationSettings();
          }
        }, s(R.string.cancel), null);
  }

  private void openNotificationSettings() {
    Activity c = activity();
    try {
      c.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
          .putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName()));
      return;
    } catch (Throwable ignored) {
      // A trimmed platform: fall back to the app's own details page.
    }
    try {
      c.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
          Uri.parse("package:" + c.getPackageName())));
    } catch (Throwable alsoIgnored) {
      host.showMessage(s(R.string.notif_permission_denied));
    }
  }

  /**
   * The one-time battery shortcut. Declining is fully supported: settlement is timestamp-derived,
   * so the tracker keeps working without an exemption.
   */
  private void requestBatteryExemption() {
    Activity c = activity();
    Prefs.setBatteryAsked(c);
    if (Build.VERSION.SDK_INT < 23) {
      host.showMessage(s(R.string.battery_manual));
      return;
    }
    try {
      android.os.PowerManager power =
          (android.os.PowerManager) c.getSystemService(Activity.POWER_SERVICE);
      if (power != null && power.isIgnoringBatteryOptimizations(c.getPackageName())) {
        host.showMessage(s(R.string.battery_granted));
        return;
      }
      Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
          Uri.parse("package:" + c.getPackageName()));
      c.startActivity(intent);
    } catch (Throwable ignored) {
      host.showMessage(s(R.string.battery_manual));
    }
  }

  private void showHelp() {
    Activity c = activity();
    Ds ds = ds();
    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    body.addView(ds.text(c, s(R.string.help_body), Ds.TEXT_BODY_SMALL, ds.textPrimary, false),
        Widgets.fill());
    Sheet.show(c, s(R.string.help_title), body, s(R.string.close), null);
  }

  private void showPrivacy() {
    Activity c = activity();
    Ds ds = ds();
    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    body.addView(ds.text(c, s(R.string.privacy_body), Ds.TEXT_BODY_SMALL, ds.textPrimary, false),
        Widgets.fill());
    TextView budget = ds.text(c, s(R.string.budget_header, RoutineEngine.DAY_MINUTES),
        Ds.TEXT_LABEL, ds.textSecondary, true);
    LinearLayout.LayoutParams budgetParams = Widgets.fill();
    budgetParams.topMargin = ds.dp(Ds.S4);
    body.addView(budget, budgetParams);
    Sheet.show(c, s(R.string.privacy_title), body, s(R.string.close), null);
  }
}
