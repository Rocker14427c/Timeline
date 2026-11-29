package com.timeline24.tracker;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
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

/**
 * Companion screen: modern, compact view of the tracker — matching the widget's design
 * language (glowing icons, filled progress bars, live countdown).
 *
 * <p>Shows: today's tasks with live progress, a streak chip, the live widget preview and
 * a single entry point to customisation. No refresh button (the widget auto-refreshes in
 * realtime), no battery button (handled once in onboarding).
 */
public class MainActivity extends Activity {

  public static final String EXTRA_PREVIEW = "preview";
  public static final String EXTRA_SELECT = "select";
  public static final String EXTRA_TICK = "tick";

  private LinearLayout cardsHost;
  private TextView streakChip;
  private TextView statusLine;
  private FrameLayout widgetFrame;
  private TextView previewNote;
  private int previewMode = -1;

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
    updateStreakChip(o.state);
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
              .append(Fmt.remaining(TrackerEngine.remainingOf(s, plan, s.active))).append(".");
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

  private State synthetic(int mode) {
    Plan shipped = Plan.shipped();
    State s = new State();
    long now = System.currentTimeMillis();
    java.util.TimeZone tz = java.util.TimeZone.getDefault();
    TrackerEngine.freshInstall(s, shipped, now, tz);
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
    scroll.setBackgroundColor(0xFF0F1419);
    scroll.setFillViewport(true);

    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    int pad = dp(16);
    root.setPadding(pad, pad, pad, pad);
    scroll.addView(root);
    setContentView(scroll);

    // Header: app mark + title.
    LinearLayout header = new LinearLayout(this);
    header.setOrientation(LinearLayout.HORIZONTAL);
    header.setGravity(Gravity.CENTER_VERTICAL);
    header.setPadding(0, 0, 0, dp(12));

    TextView mark = new TextView(this);
    mark.setText("24H");
    mark.setTextColor(0xFF36B779);
    mark.setTextSize(24);
    mark.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    header.addView(mark);

    TextView title = new TextView(this);
    title.setText("Today");
    title.setTextColor(0xFFF1F5F9);
    title.setTextSize(18);
    title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    title.setPadding(dp(8), 0, 0, 0);
    header.addView(title);
    root.addView(header);

    // Live status line.
    statusLine = new TextView(this);
    statusLine.setTextColor(0xFF94A3B8);
    statusLine.setTextSize(13);
    statusLine.setPadding(0, dp(2), 0, dp(12));
    root.addView(statusLine);

    // Streak chip.
    streakChip = new TextView(this);
    streakChip.setTextColor(0xFFF5B942);
    streakChip.setTextSize(12);
    streakChip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    streakChip.setPadding(dp(10), dp(6), dp(10), dp(6));
    GradientDrawable chipBg = new GradientDrawable();
    chipBg.setCornerRadius(dp(14));
    chipBg.setColor(0x1AF5B942);
    streakChip.setBackground(chipBg);
    streakChip.setVisibility(View.GONE);
    root.addView(streakChip, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    // Task cards (compact).
    TextView cardsLabel = new TextView(this);
    cardsLabel.setText("TASKS TODAY");
    cardsLabel.setTextColor(0xFF64748B);
    cardsLabel.setTextSize(10);
    cardsLabel.setPadding(0, dp(10), 0, dp(6));
    root.addView(cardsLabel);

    cardsHost = new LinearLayout(this);
    cardsHost.setOrientation(LinearLayout.VERTICAL);
    root.addView(cardsHost);

    // Widget preview (compact height).
    TextView previewLabel = new TextView(this);
    previewLabel.setText("HOME SCREEN WIDGET (LIVE)");
    previewLabel.setTextColor(0xFF64748B);
    previewLabel.setTextSize(10);
    previewLabel.setPadding(0, dp(14), 0, dp(6));
    root.addView(previewLabel);

    widgetFrame = new FrameLayout(this);
    root.addView(widgetFrame, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, dp(200)));

    previewNote = new TextView(this);
    previewNote.setText("Synthetic preview — one of the widget's designed states.");
    previewNote.setTextColor(0xFF64748B);
    previewNote.setTextSize(11);
    previewNote.setPadding(0, dp(4), 0, 0);
    previewNote.setVisibility(View.GONE);
    root.addView(previewNote);

    // Action buttons (compact, at bottom).
    LinearLayout actions = new LinearLayout(this);
    actions.setOrientation(LinearLayout.HORIZONTAL);
    actions.setPadding(0, dp(12), 0, 0);
    root.addView(actions);

    Button customise = new Button(this);
    customise.setText("✎  Customise tasks, budgets & day start");
    customise.setAllCaps(false);
    customise.setTextSize(13);
    customise.setTextColor(0xFF151923);
    customise.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF36B779));
    customise.setPadding(dp(10), dp(10), dp(10), dp(10));
    customise.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        startActivity(new Intent(MainActivity.this, CustomiseActivity.class));
      }
    });
    actions.addView(customise, new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

    Button addWidget = new Button(this);
    addWidget.setText("Add widget to home screen");
    addWidget.setAllCaps(false);
    addWidget.setTextSize(13);
    addWidget.setTextColor(0xFFE2E8F0);
    addWidget.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF232B3B));
    addWidget.setPadding(dp(10), dp(10), dp(10), dp(10));
    addWidget.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { addWidget(); }
    });
    LinearLayout.LayoutParams awp = new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    awp.leftMargin = dp(10);
    actions.addView(addWidget, awp);

    // Compact help.
    TextView help = new TextView(this);
    help.setText(
        "• Tap a task icon in the widget to start it · the ring glows while active · the header counts down live\n"
            + "• When a task hits its limit, the next task takes over · when “Other” is spent, the day ends (User Left)\n"
            + "• Every day resets at your day-start time · long-press home screen → Widgets → 24H Tracker to add it");
    help.setTextColor(0xFF8A94AB);
    help.setTextSize(11);
    help.setLineSpacing(dp(2), 1.1f);
    help.setPadding(0, dp(12), 0, dp(4));
    root.addView(help);
  }

  /** Rebuilds the streak chip from the current state. */
  private void updateStreakChip(State s) {
    if (s.streak >= 3) {
      streakChip.setText("🔥  " + s.streak + "-day streak — keep it going!");
      streakChip.setVisibility(View.VISIBLE);
    } else {
      streakChip.setVisibility(View.GONE);
    }
  }

  /** Rebuilds today's task cards from the settled state (compact, matching widget style). */
  private void buildCards(State s, Plan plan) {
    cardsHost.removeAllViews();
    int pad = dp(12);
    for (int i = 0; i < plan.count(); i++) {
      int color = WidgetRenderer.colorFor(plan.style[i]);

      LinearLayout card = new LinearLayout(this);
      card.setOrientation(LinearLayout.VERTICAL);
      GradientDrawable bg = new GradientDrawable();
      bg.setCornerRadius(dp(12));
      bg.setColor(0x14FFFFFF);
      card.setBackground(bg);
      card.setPadding(pad, dp(8), pad, dp(8));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
      lp.topMargin = dp(6);
      cardsHost.addView(card, lp);

      // Top line: icon + name + active pill + split info.
      LinearLayout top = new LinearLayout(this);
      top.setOrientation(LinearLayout.HORIZONTAL);
      top.setGravity(Gravity.CENTER_VERTICAL);

      // Colored glowing icon circle.
      ImageButton iconBtn = new ImageButton(this);
      iconBtn.setImageResource(WidgetRenderer.iconRes(this, plan.icon[i]));
      iconBtn.setBackground(roundColor(color & 0x33FFFFFF, dp(14)));
      iconBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
      iconBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
      top.addView(iconBtn, new LinearLayout.LayoutParams(dp(34), dp(34)));

      TextView name = new TextView(this);
      name.setText(plan.name[i]);
      name.setTextSize(14);
      name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
      name.setTextColor(TrackerEngine.isActive(s, i) ? color : 0xFFF1F5F9);
      LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0,
          LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
      nlp.leftMargin = dp(8);
      top.addView(name, nlp);

      if (TrackerEngine.isActive(s, i)) {
        TextView pill = new TextView(this);
        pill.setText("ACTIVE");
        pill.setTextSize(8);
        pill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pill.setTextColor(color);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(dp(6));
        pillBg.setColor(color & 0x33FFFFFF);
        pill.setBackground(pillBg);
        pill.setPadding(dp(6), dp(2), dp(6), dp(2));
        top.addView(pill, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
      }
      card.addView(top);

      // Split-part indicator.
      TrackerEngine.SplitInfo si = TrackerEngine.splitInfo(s, plan, i);
      if (si.split) {
        TextView segs = new TextView(this);
        segs.setText(WidgetRenderer.splitSegments(s, plan, i));
        segs.setTextSize(8);
        segs.setTextColor(0xFF8A94AB);
        segs.setPadding(0, dp(3), 0, 0);
        card.addView(segs);
      }

      // Progress bar (compact).
      ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
      bar.setMax(1000);
      bar.setProgress(TrackerEngine.progressOf(s, plan, i));
      GradientDrawable track = new GradientDrawable();
      track.setCornerRadius(dp(2));
      track.setColor(0x14FFFFFF);
      GradientDrawable fill = new GradientDrawable();
      fill.setCornerRadius(dp(2));
      fill.setColor(color);
      LayerDrawable layers = new LayerDrawable(new android.graphics.drawable.Drawable[]{track,
          new ClipDrawable(fill, Gravity.LEFT, ClipDrawable.HORIZONTAL)});
      layers.setId(0, android.R.id.background);
      layers.setId(1, android.R.id.progress);
      bar.setProgressDrawable(layers);
      bar.setLayoutParams(new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.MATCH_PARENT, dp(4)));
      LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.MATCH_PARENT, dp(4));
      blp.topMargin = dp(6);
      card.addView(bar, blp);

      // Times line (compact).
      TextView times = new TextView(this);
      String used = Fmt.used(s.consumed[i], plan.limit[i]);
      String left;
      if (TrackerEngine.isComplete(s, plan, i)) {
        left = "Completed";
      } else {
        left = Fmt.hm(TrackerEngine.remainingOf(s, plan, i)) + " left";
      }
      times.setText(used + "  ·  " + left);
      times.setTextSize(11);
      times.setTextColor(0xFF8A94AB);
      LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
      tlp.topMargin = dp(4);
      card.addView(times, tlp);
    }
  }

  private GradientDrawable roundColor(int color, int radius) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(color);
    return g;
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

  private int dp(int v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }
}
