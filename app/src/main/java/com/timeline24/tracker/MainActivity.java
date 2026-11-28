package com.timeline24.tracker;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.drawable.ClipDrawable;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RemoteViews;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.State;

import java.util.TimeZone;

/**
 * Companion screen: mirrors the real widget layout by applying the actual RemoteViews,
 * offers tap simulation (same code path as the widget) and live status. It also
 * re-settles and re-arms everything on open, which doubles as a manual recovery entry.
 */
public class MainActivity extends Activity {

  public static final String EXTRA_PREVIEW = "preview"; // 0 waiting, 1 tracking, 2 user left
  public static final String EXTRA_SELECT = "select";   // select activity by index
  public static final String EXTRA_TICK = "tick";       // run a settle now

  private LinearLayout cardsHost;
  private TextView statusLine;
  private FrameLayout widgetFrame;
  private TextView previewNote;
  private Button alarmButton;
  private int previewMode = -1; // -1 = show the real state

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    buildUi();
    consumeIntent(getIntent());
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    consumeIntent(intent);
  }

  private void consumeIntent(Intent i) {
    if (i == null) return;
    if (i.hasExtra(EXTRA_TICK)) {
      Tracker.tick(this);
    }
    if (i.hasExtra(EXTRA_PREVIEW)) {
      previewMode = i.getIntExtra(EXTRA_PREVIEW, -1);
    }
    if (i.hasExtra(EXTRA_SELECT)) {
      previewMode = -1;
      Tracker.onSelect(this, i.getIntExtra(EXTRA_SELECT, -1));
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    refresh();
  }

  private void refresh() {
    Tracker.SyncOutcome o = Tracker.sync(this, false);

    State show = (previewMode >= 0) ? synthetic(previewMode) : o.state;
    RemoteViews rv = WidgetRenderer.build(this, show, true);
    View rendered = rv.apply(this, widgetFrame);
    widgetFrame.removeAllViews();
    widgetFrame.addView(rendered);

    // Apply the real list-row RemoteViews inline (the on-device list binds via WidgetService).
    if (rendered instanceof ViewGroup) {
      LinearLayout host = findHost((ViewGroup) rendered);
      if (host != null) {
        for (int i = 0; i < TrackerEngine.COUNT; i++) {
          host.addView(WidgetService.buildRow(this, show, i).apply(this, host));
        }
      }
    }

    previewNote.setVisibility(previewMode >= 0 ? View.VISIBLE : View.GONE);

    buildCards(o.state);
    statusLine.setText(describe(o.state));

    boolean exactOk = Build.VERSION.SDK_INT < 31
        || ((android.app.AlarmManager) getSystemService(ALARM_SERVICE)).canScheduleExactAlarms();
    alarmButton.setText(exactOk ? "Exact alarms ✓" : "Enable exact alarms");
  }

  private LinearLayout findHost(ViewGroup parent) {
    for (int i = 0; i < parent.getChildCount(); i++) {
      View ch = parent.getChildAt(i);
      if (ch.getId() == R.id.preview_row_host && ch instanceof LinearLayout) {
        return (LinearLayout) ch;
      }
      if (ch instanceof ViewGroup) {
        LinearLayout found = findHost((ViewGroup) ch);
        if (found != null) return found;
      }
    }
    return null;
  }

  private String describe(State s) {
    StringBuilder b = new StringBuilder();
    switch (s.phase) {
      case WAITING:
        b.append("First run: tracking starts at the next local midnight (")
            .append(Fmt.countdown(s.nextMidnight - System.currentTimeMillis())).append(").");
        break;
      case TRACKING:
        b.append(TrackerEngine.NAMES[s.active]).append(" is running · ")
            .append(Fmt.remaining(TrackerEngine.remainingOf(s, s.active))).append('.');
        break;
      default:
        b.append("User Left ❌ — the 24-hour budget is spent; everything resets at 00:00.");
    }
    return b.toString();
  }

  /** Synthetic states so the designed widget states can be inspected on demand. */
  private State synthetic(int mode) {
    State s = new State();
    long now = System.currentTimeMillis();
    TimeZone tz = TimeZone.getDefault();
    TrackerEngine.freshInstall(s, now, tz); // WAITING
    if (mode == 1) {
      s.phase = Phase.TRACKING;
      s.active = TrackerEngine.STUDY;
      s.dayStart = TrackerEngine.startOfToday(now, tz);
      s.nextMidnight = TrackerEngine.nextMidnight(now, tz);
      s.lastSettleWall = now;
      s.consumed[TrackerEngine.WALK] = 12 * 60_000L;
      s.consumed[TrackerEngine.STUDY] = 5 * 3_600_000L + 20 * 60_000L;
      s.consumed[TrackerEngine.EAT] = 3 * 60_000L;
      s.consumed[TrackerEngine.SLEEP] = 1 * 3_600_000L + 10 * 60_000L;
      s.consumed[TrackerEngine.OTHER] = 22 * 60_000L;
    } else if (mode == 2) {
      s.phase = Phase.USER_LEFT;
      s.active = -1;
      s.dayStart = TrackerEngine.startOfToday(now, tz);
      s.nextMidnight = TrackerEngine.nextMidnight(now, tz);
      s.lastSettleWall = now;
      s.consumed[TrackerEngine.WALK] = TrackerEngine.LIMITS[TrackerEngine.WALK];
      s.consumed[TrackerEngine.STUDY] = TrackerEngine.LIMITS[TrackerEngine.STUDY];
      s.consumed[TrackerEngine.EAT] = TrackerEngine.LIMITS[TrackerEngine.EAT];
      s.consumed[TrackerEngine.SLEEP] = TrackerEngine.LIMITS[TrackerEngine.SLEEP];
      s.consumed[TrackerEngine.OTHER] = TrackerEngine.LIMITS[TrackerEngine.OTHER];
    }
    return s;
  }

  // ------------------------------------------------------------------ UI

  private void buildUi() {
    ScrollView scroll = new ScrollView(this);
    scroll.setBackgroundColor(0xFF151923);
    scroll.setFillViewport(true);

    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    int pad = dp(20);
    root.setPadding(pad, dp(24), pad, dp(24));
    scroll.addView(root);
    setContentView(scroll);

    TextView title = new TextView(this);
    title.setText("24-Hour Activity Tracker");
    title.setTextColor(0xFFF1F5F9);
    title.setTextSize(22);
    title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    root.addView(title);

    TextView subtitle = new TextView(this);
    subtitle.setText("Fully offline home-screen widget · Walk, Study, Eat, Sleep, Other");
    subtitle.setTextColor(0xFF94A3B8);
    subtitle.setTextSize(12);
    subtitle.setPadding(0, dp(4), 0, 0);
    root.addView(subtitle);

    TextView previewLabel = new TextView(this);
    previewLabel.setText("WIDGET (LIVE RENDER)");
    previewLabel.setTextColor(0xFF64748B);
    previewLabel.setTextSize(10);
    previewLabel.setLetterSpacing(0.15f);
    previewLabel.setPadding(0, dp(20), 0, dp(8));
    root.addView(previewLabel);

    widgetFrame = new FrameLayout(this);
    root.addView(widgetFrame);

    previewNote = new TextView(this);
    previewNote.setText("↑ Synthetic preview — this is one of the widget's designed states.");
    previewNote.setTextColor(0xFF64748B);
    previewNote.setTextSize(11);
    previewNote.setPadding(0, dp(6), 0, 0);
    previewNote.setVisibility(View.GONE);
    root.addView(previewNote);

    statusLine = new TextView(this);
    statusLine.setTextColor(0xFF94A3B8);
    statusLine.setTextSize(13);
    statusLine.setPadding(0, dp(16), 0, 0);
    root.addView(statusLine);

    cardsHost = new LinearLayout(this);
    cardsHost.setOrientation(LinearLayout.VERTICAL);
    root.addView(cardsHost);

    TextView tapLabel = new TextView(this);
    tapLabel.setText("SIMULATE WIDGET TAPS");
    tapLabel.setTextColor(0xFF64748B);
    tapLabel.setTextSize(10);
    tapLabel.setLetterSpacing(0.15f);
    tapLabel.setPadding(0, dp(20), 0, dp(8));
    root.addView(tapLabel);

    LinearLayout taps = new LinearLayout(this);
    taps.setOrientation(LinearLayout.HORIZONTAL);
    for (int i = 0; i < TrackerEngine.COUNT; i++) {
      Button b = new Button(this);
      b.setText(TrackerEngine.NAMES[i]);
      b.setTextColor(WidgetRenderer.COLOR[i]);
      b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF232B3B));
      b.setAllCaps(false);
      b.setTextSize(11);
      b.setPadding(dp(6), 0, dp(6), 0);
      final int idx = i;
      b.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View v) {
          previewMode = -1;
          Tracker.onSelect(MainActivity.this, idx);
          refresh();
        }
      });
      taps.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    }
    root.addView(taps);

    LinearLayout buttons = new LinearLayout(this);
    buttons.setOrientation(LinearLayout.HORIZONTAL);
    buttons.setPadding(0, dp(12), 0, 0);
    root.addView(buttons);

    Button add = styledButton("Add widget to home screen");
    add.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View v) {
        addWidget();
      }
    });
    buttons.addView(add, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

    Button refresh = styledButton("Refresh");
    refresh.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View v) {
        previewMode = -1;
        Tracker.syncAndRender(MainActivity.this, false);
        refresh();
      }
    });
    buttons.addView(refresh, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

    alarmButton = styledButton("Exact alarms");
    alarmButton.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View v) {
        handleAlarmButton();
      }
    });
    buttons.addView(alarmButton, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

    Button battery = styledButton("Battery ✓");
    battery.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View v) {
        handleBatteryButton();
      }
    });
    buttons.addView(battery, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

    TextView help = new TextView(this);
    help.setText("How it works\n"
        + "• Long-press your home screen → Widgets → 24H Tracker → drag the 4×4 widget out.\n"
        + "• Tap a circular icon to make that activity run; its ring glows while active.\n"
        + "• When a timer hits its daily limit, Other takes over automatically.\n"
        + "• When Other hits 2h, the day ends: User Left ❌ until 00:00.\n"
        + "• Every day resets at 00:00 and starts with Sleep. Reboots never lose time.");
    help.setTextColor(0xFF8A94AB);
    help.setTextSize(12);
    help.setPadding(0, dp(16), 0, 0);
    help.setLineSpacing(dp(3), 1f);
    root.addView(help);
  }

  private void handleAlarmButton() {
    if (Build.VERSION.SDK_INT >= 31) {
      android.app.AlarmManager am = (android.app.AlarmManager) getSystemService(ALARM_SERVICE);
      if (!am.canScheduleExactAlarms()) {
        try {
          startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
              Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
          Toast.makeText(this, "Open Settings → Apps → 24H Tracker → Alarms & reminders",
              Toast.LENGTH_LONG).show();
        }
        return;
      }
    }
    Toast.makeText(this, "Exact alarms are enabled ✓", Toast.LENGTH_SHORT).show();
  }

  /** Asks the system to exempt the tracker from battery optimization (OEM kills). */
  private void handleBatteryButton() {
    try {
      android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
      if (Build.VERSION.SDK_INT >= 23 && pm.isIgnoringBatteryOptimizations(getPackageName())) {
        Toast.makeText(this, "Already exempt from battery optimization ✓", Toast.LENGTH_SHORT).show();
        return;
      }
      Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
          Uri.parse("package:" + getPackageName()));
      startActivity(i);
    } catch (Exception e) {
      Toast.makeText(this,
          "Open Settings → Apps → 24H Tracker → Battery → Unrestricted for best reliability.",
          Toast.LENGTH_LONG).show();
    }
  }

  private Button styledButton(String text) {
    Button b = new Button(this);
    b.setText(text);
    b.setAllCaps(false);
    b.setTextSize(12);
    b.setTextColor(0xFFE2E8F0);
    b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF232B3B));
    b.setPadding(dp(4), 0, dp(4), 0);
    return b;
  }

  private void addWidget() {
    try {
      AppWidgetManager am = AppWidgetManager.getInstance(this);
      boolean ok = am.requestPinAppWidget(new ComponentName(this, MainWidgetProvider.class), null, null);
      if (!ok) throw new IllegalStateException("launcher refused pin request");
    } catch (Exception e) {
      Toast.makeText(this,
          "Long-press the home screen → Widgets → 24H Tracker, then drag it out.",
          Toast.LENGTH_LONG).show();
    }
  }

  private void buildCards(State s) {
    cardsHost.removeAllViews();
    int pad = dp(16);
    for (int i = 0; i < TrackerEngine.COUNT; i++) {
      LinearLayout card = new LinearLayout(this);
      card.setOrientation(LinearLayout.VERTICAL);
      GradientDrawable bg = new GradientDrawable();
      bg.setCornerRadius(dp(14));
      bg.setColor(0x0DFFFFFF);
      card.setBackground(bg);
      card.setPadding(pad, dp(10), pad, dp(10));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
      lp.topMargin = dp(8);
      cardsHost.addView(card, lp);

      LinearLayout line = new LinearLayout(this);
      line.setOrientation(LinearLayout.HORIZONTAL);
      line.setGravity(Gravity.CENTER_VERTICAL);

      TextView name = new TextView(this);
      name.setText(TrackerEngine.NAMES[i]);
      name.setTextSize(14);
      name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
      name.setTextColor(TrackerEngine.isActive(s, i) ? WidgetRenderer.COLOR[i] : 0xFFF1F5F9);
      line.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

      TextView status = new TextView(this);
      if (s.phase != Phase.TRACKING) {
        status.setText("Locked");
        status.setTextColor(0xFF5A6478);
      } else if (TrackerEngine.isComplete(s, i)) {
        status.setText("Completed ✓");
        status.setTextColor(WidgetRenderer.COLOR[i]);
      } else {
        status.setText(Fmt.remaining(TrackerEngine.remainingOf(s, i)));
        status.setTextColor(0xFF8A94AB);
      }
      status.setTextSize(12);
      line.addView(status, new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
      card.addView(line);

      ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
      bar.setMax(1000);
      bar.setProgress(TrackerEngine.progressOf(s, i));
      bar.setLayoutParams(new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.MATCH_PARENT, dp(6)));
      GradientDrawable track = new GradientDrawable();
      track.setCornerRadius(dp(3));
      track.setColor(0x14FFFFFF);
      GradientDrawable fill = new GradientDrawable();
      fill.setCornerRadius(dp(3));
      fill.setColor(WidgetRenderer.COLOR[i]);
      LayerDrawable layers = new LayerDrawable(new android.graphics.drawable.Drawable[]{track,
          new ClipDrawable(fill, Gravity.LEFT, ClipDrawable.HORIZONTAL)});
      layers.setId(0, android.R.id.background);
      layers.setId(1, android.R.id.progress);
      bar.setProgressDrawable(layers);
      LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.MATCH_PARENT, dp(6));
      blp.topMargin = dp(8);
      card.addView(bar, blp);

      TextView times = new TextView(this);
      times.setText(Fmt.used(s.consumed[i], TrackerEngine.LIMITS[i]) + "  ·  "
          + Fmt.hm(TrackerEngine.remainingOf(s, i)) + " left");
      times.setTextSize(11);
      times.setTextColor(0xFF8A94AB);
      LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
      tlp.topMargin = dp(6);
      card.addView(times, tlp);
    }
  }

  private int dp(int v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }
}
