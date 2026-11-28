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
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RemoteViews;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.Plan;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.State;

import java.util.TimeZone;

/**
 * Companion screen: mirrors the real widget layout by applying the actual RemoteViews,
 * offers tap simulation (same code path as the widget), live status and the entry point to
 * the customisation screen. It also re-settles and re-arms everything on open, which doubles
 * as a manual recovery entry.
 */
public class MainActivity extends Activity {

  public static final String EXTRA_PREVIEW = "preview"; // 0 waiting, 1 tracking, 2 user left
  public static final String EXTRA_SELECT = "select";   // select activity by index
  public static final String EXTRA_TICK = "tick";       // run a settle now

  private LinearLayout cardsHost;
  private LinearLayout tapsHost;
  private TextView statusLine;
  private FrameLayout widgetFrame;
  private TextView previewNote;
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

    boolean synthetic = previewMode >= 0;
    Plan plan = synthetic ? Plan.shipped() : Tracker.loadPlan(this);
    State show = synthetic ? synthetic(previewMode) : o.state;
    RemoteViews rv = WidgetRenderer.build(this, show, plan, true);
    View rendered = rv.apply(this, widgetFrame);
    widgetFrame.removeAllViews();
    widgetFrame.addView(rendered);

    // Apply the real list-row RemoteViews inline (the on-device list binds via WidgetService).
    if (rendered instanceof ViewGroup) {
      LinearLayout host = findHost((ViewGroup) rendered);
      if (host != null) {
        for (int i = 0; i < plan.count(); i++) {
          host.addView(WidgetService.buildRow(this, show, plan, i).apply(this, host));
        }
      }
    }

    previewNote.setVisibility(previewMode >= 0 ? View.VISIBLE : View.GONE);

    buildCards(o.state, plan);
    if (tapsHost != null) {
      buildTapRow(tapsHost);
    }
    statusLine.setText(describe(o.state, plan));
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

  private String describe(State s, Plan plan) {
    StringBuilder b = new StringBuilder();
    switch (s.phase) {
      case WAITING:
        b.append("First run: tracking starts at the next local boundary (")
            .append(Fmt.countdown(s.nextMidnight - System.currentTimeMillis())).append(").");
        break;
      case TRACKING:
        if (s.active >= 0 && s.active < plan.count()) {
          b.append(plan.name[s.active]).append(" is running · ")
              .append(Fmt.remaining(TrackerEngine.remainingOf(s, plan, s.active))).append('.');
        } else {
          b.append("Tracking active.");
        }
        break;
      default:
        b.append("User Left ❌ — the 24-hour budget is spent; everything resets at ")
            .append(Fmt.minuteOfDay(plan.boundaryMinute)).append('.');
    }
    return b.toString();
  }

  /** Synthetic states so the designed widget states can be inspected on demand. */
  private State synthetic(int mode) {
    Plan shipped = Plan.shipped();
    State s = new State();
    long now = System.currentTimeMillis();
    TimeZone tz = TimeZone.getDefault();
    TrackerEngine.freshInstall(s, shipped, now, tz); // WAITING
    if (mode == 1) {
      s.phase = Phase.TRACKING;
      s.active = shipped.indexOf("study");
      s.dayStart = TrackerEngine.startOfToday(shipped, now, tz);
      s.nextMidnight = TrackerEngine.nextBoundary(shipped, now, tz);
      s.lastSettleWall = now;
      s.consumed[shipped.indexOf("walk")] = 12 * 60_000L;
      s.consumed[shipped.indexOf("study")] = 5 * 3_600_000L + 20 * 60_000L;
      s.consumed[shipped.indexOf("eat")] = 3 * 60_000L;
      s.consumed[shipped.indexOf("sleep")] = 1 * 3_600_000L + 10 * 60_000L;
      s.consumed[shipped.indexOf("other")] = 22 * 60_000L;
    } else if (mode == 2) {
      s.phase = Phase.USER_LEFT;
      s.active = -1;
      s.dayStart = TrackerEngine.startOfToday(shipped, now, tz);
      s.nextMidnight = TrackerEngine.nextBoundary(shipped, now, tz);
      s.lastSettleWall = now;
      for (int i = 0; i < shipped.count(); i++) {
        s.consumed[i] = shipped.limit[i];
      }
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
    subtitle.setText("Fully offline home-screen widget · your tasks, your 24 hours");
    subtitle.setTextColor(0xFF94A3B8);
    subtitle.setTextSize(12);
    subtitle.setPadding(0, dp(4), 0, 0);
    root.addView(subtitle);

    // Customise entry point — the headline feature for your own timetable.
    Button customise = styledButton("✎  Customise tasks, budgets & day start");
    customise.setTextColor(0xFF151923);
    customise.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF36B779));
    customise.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        startActivity(new Intent(MainActivity.this, CustomiseActivity.class));
      }
    });
    LinearLayout.LayoutParams ccp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
    ccp.topMargin = dp(14);
    root.addView(customise, ccp);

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

    HorizontalScrollView tapScroll = new HorizontalScrollView(this);
    tapScroll.setHorizontalScrollBarEnabled(false);
    tapsHost = new LinearLayout(this);
    tapsHost.setOrientation(LinearLayout.HORIZONTAL);
    tapScroll.addView(tapsHost);
    root.addView(tapScroll);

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

    Button refreshBtn = styledButton("Refresh");
    refreshBtn.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View v) {
        previewMode = -1;
        Tracker.syncAndRender(MainActivity.this, false);
        refresh();
      }
    });
    buttons.addView(refreshBtn, new LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

    Button battery = styledButton("Battery ✓");
    battery.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View v) {
        handleBatteryButton();
      }
    });
    buttons.addView(battery, new LinearLayout.LayoutParams(
        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

    TextView help = new TextView(this);
    help.setText("How it works\n"
        + "• Long-press your home screen → Widgets → 24H Tracker → drag the 4×4 widget out.\n"
        + "• Tap a circular icon to make that task run; its ring glows while active.\n"
        + "• The header shows a live countdown; tap it (or the ↻ glyph) to refresh the\n"
        + "   widget instantly. Everything also refreshes on system time every minute.\n"
        + "• When a timer hits its limit, Other takes over automatically.\n"
        + "• When Other's budget is spent, the day ends: User Left ❌ until the next day.\n"
        + "• Every day resets at your day-start time and begins with Sleep. Reboots never lose time.\n"
        + "• ✎ Customise tasks, budgets, icons, colours, names and the day start —\n"
        + "   every edit keeps the 24 h budget constant. “Shipped defaults” restores the\n"
        + "   5 shipped tasks and 00:00 start exactly as shipped.\n"
        + "• No alarm permission is needed or used — tracking follows the system clock.");
    help.setTextColor(0xFF8A94AB);
    help.setTextSize(12);
    help.setPadding(0, dp(16), 0, 0);
    help.setLineSpacing(dp(3), 1f);
    root.addView(help);
  }

  /** Rebuilds the tap-simulation row from the current plan (called after any change). */
  private void buildTapRow(LinearLayout taps) {
    taps.removeAllViews();
    Plan plan = Tracker.loadPlan(this);
    for (int i = 0; i < plan.count(); i++) {
      Button b = new Button(this);
      b.setText(plan.name[i]);
      b.setTextColor(WidgetRenderer.colorFor(plan.style[i]));
      b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF232B3B));
      b.setAllCaps(false);
      b.setTextSize(11);
      b.setPadding(dp(10), 0, dp(10), 0);
      final int idx = i;
      b.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View v) {
          previewMode = -1;
          Tracker.onSelect(MainActivity.this, idx);
          refresh();
        }
      });
      LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
      bp.rightMargin = dp(6);
      taps.addView(b, bp);
    }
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

  private void buildCards(State s, Plan plan) {
    cardsHost.removeAllViews();
    int pad = dp(16);
    for (int i = 0; i < plan.count(); i++) {
      int color = WidgetRenderer.colorFor(plan.style[i]);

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
      name.setText(plan.name[i]);
      name.setTextSize(14);
      name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
      name.setTextColor(TrackerEngine.isActive(s, i) ? color : 0xFFF1F5F9);
      line.addView(name, new LinearLayout.LayoutParams(
          0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

      TextView status = new TextView(this);
      if (s.phase != Phase.TRACKING) {
        status.setText("Locked");
        status.setTextColor(0xFF5A6478);
      } else if (TrackerEngine.isComplete(s, plan, i)) {
        status.setText("Completed ✓");
        status.setTextColor(color);
      } else {
        status.setText(Fmt.remaining(TrackerEngine.remainingOf(s, plan, i)));
        status.setTextColor(0xFF8A94AB);
      }
      status.setTextSize(12);
      line.addView(status, new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
      card.addView(line);

      ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
      bar.setMax(1000);
      bar.setProgress(TrackerEngine.progressOf(s, plan, i));
      bar.setLayoutParams(new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.MATCH_PARENT, dp(6)));
      GradientDrawable track = new GradientDrawable();
      track.setCornerRadius(dp(3));
      track.setColor(0x14FFFFFF);
      GradientDrawable fill = new GradientDrawable();
      fill.setCornerRadius(dp(3));
      fill.setColor(color);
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
      times.setText(Fmt.used(s.consumed[i], plan.limit[i]) + "  ·  "
          + Fmt.hm(TrackerEngine.remainingOf(s, plan, i)) + " left");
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
