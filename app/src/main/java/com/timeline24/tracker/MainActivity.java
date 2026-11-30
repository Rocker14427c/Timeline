package com.timeline24.tracker;

import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.Plan;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.State;

/**
 * Companion screen: modern, compact view of the tracker — matching modern.png.
 *
 * <p>Green header with app mark and settings, compact task list with glowing icons,
 * streak chip, and one big "Add Widget to Home Screen" button at the bottom. No refresh
 * button (auto-refreshes live), no battery button (handled once in onboarding).
 */
public class MainActivity extends Activity {

  public static final String EXTRA_SELECT = "select";
  public static final String EXTRA_TICK = "tick";

  private LinearLayout cardsHost;
  private TextView streakChip;
  private TextView statusLine;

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
    if (i.hasExtra(EXTRA_SELECT)) {
      Tracker.onSelect(this, i.getIntExtra(EXTRA_SELECT, -1));
    }
  }

  @Override
  protected void onResume() {
    super.onResume();
    refresh();
  }

  private void refresh() {
    // Opening the app also re-arms automatic updates and refreshes any existing widget.
    Tracker.SyncOutcome o = Tracker.syncAndRender(this, false);
    Plan plan = Tracker.loadPlan(this);
    buildCards(o.state, plan);
    updateStreakChip(o.state);
    statusLine.setText(describe(o.state, plan));
  }

  private String describe(State s, Plan plan) {
    StringBuilder b = new StringBuilder();
    switch (s.phase) {
      case WAITING:
        b.append("Tracking starts at the next local boundary (")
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

  // ------------------------------------------------------------------ UI

  private void buildUi() {
    FrameLayout root = new FrameLayout(this);
    root.setBackgroundColor(0xFF0F1419);
    int pad = dp(8);
    root.setPadding(pad, pad, pad, pad);

    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    FrameLayout.LayoutParams scrollParams = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT);
    scrollParams.gravity = Gravity.TOP;
    // Keep the scroll viewport above the pinned action button so the last card/help line
    // can never disappear underneath it on short screens.
    scrollParams.bottomMargin = dp(64);
    root.addView(scroll, scrollParams);

    LinearLayout scrollContent = new LinearLayout(this);
    scrollContent.setOrientation(LinearLayout.VERTICAL);
    scroll.addView(scrollContent);

    // ---- Green header: app mark + title + settings gear ----
    LinearLayout header = new LinearLayout(this);
    header.setOrientation(LinearLayout.HORIZONTAL);
    header.setGravity(Gravity.CENTER_VERTICAL);
    GradientDrawable headerBg = new GradientDrawable();
    headerBg.setCornerRadius(dp(16));
    headerBg.setColor(0x1A36B779);
    header.setBackground(headerBg);
    header.setPadding(dp(8), dp(8), dp(8), dp(8));

    TextView mark = new TextView(this);
    mark.setText("24H");
    mark.setTextColor(0xFF36B779);
    mark.setTextSize(18);
    mark.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    header.addView(mark);

    TextView title = new TextView(this);
    title.setText("24-Hour Tracker");
    title.setTextColor(0xFFF1F5F9);
    title.setTextSize(14);
    title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    title.setPadding(dp(10), 0, 0, 0);
    header.addView(title);

    View headerSpacer = new View(this);
    header.addView(headerSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

    // Settings gear (opens customisation).
    ImageButton settings = new ImageButton(this);
    settings.setImageResource(R.drawable.ic_settings);
    settings.setContentDescription("Customise tasks");
    settings.setBackground(null);
    settings.setPadding(dp(4), dp(4), dp(4), dp(4));
    settings.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        startActivity(new Intent(MainActivity.this, CustomiseActivity.class));
      }
    });
    header.addView(settings, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    scrollContent.addView(header);

    // Live status line.
    statusLine = new TextView(this);
    statusLine.setTextColor(0xFF94A3B8);
    statusLine.setTextSize(13);
    statusLine.setPadding(0, dp(2), 0, dp(6));
    scrollContent.addView(statusLine);

    // Streak chip.
    streakChip = new TextView(this);
    streakChip.setTextColor(0xFFF5B942);
    streakChip.setTextSize(12);
    streakChip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    streakChip.setPadding(dp(8), dp(4), dp(8), dp(4));
    GradientDrawable chipBg = new GradientDrawable();
    chipBg.setCornerRadius(dp(14));
    chipBg.setColor(0x1AF5B942);
    streakChip.setBackground(chipBg);
    streakChip.setVisibility(View.GONE);
    scrollContent.addView(streakChip, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    // ---- Tasks list ----
    TextView cardsLabel = new TextView(this);
    cardsLabel.setText("TASKS TODAY");
    cardsLabel.setTextColor(0xFF64748B);
    cardsLabel.setTextSize(10);
    cardsLabel.setPadding(0, dp(8), 0, dp(4));
    scrollContent.addView(cardsLabel);

    cardsHost = new LinearLayout(this);
    cardsHost.setOrientation(LinearLayout.VERTICAL);
    scrollContent.addView(cardsHost);

    // ---- One big action button at bottom ----
    Button addWidget = new Button(this);
    addWidget.setText("+  Add Widget to Home Screen");
    addWidget.setAllCaps(false);
    addWidget.setSingleLine(true);
    addWidget.setEllipsize(android.text.TextUtils.TruncateAt.END);
    addWidget.setTextSize(15);
    addWidget.setTextColor(0xFF151923);
    addWidget.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF36B779));
    addWidget.setPadding(dp(12), dp(12), dp(12), dp(12));
    FrameLayout.LayoutParams awp = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    awp.gravity = Gravity.BOTTOM;
    awp.topMargin = dp(8);
    awp.bottomMargin = dp(8);
    root.addView(addWidget, awp);
    addWidget.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { addWidget(); }
    });

    // ---- Compact help ----
    TextView help = new TextView(this);
    help.setText(
        "• Tap a task icon in the widget to start it · the ring glows while active · the header counts down live\n"
            + "• When a task hits its limit, the next task takes over · when “Other” is spent, the day ends (User Left)\n"
            + "• Every day resets at your day-start time · long-press home screen → Widgets → 24H Tracker to add it");
    help.setTextColor(0xFF8A94AB);
    help.setTextSize(10);
    help.setLineSpacing(dp(2), 1.1f);
    help.setPadding(0, dp(8), 0, dp(2));
    scrollContent.addView(help);
    setContentView(root);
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

  /** Rebuilds today's task cards from the settled state (compact, glowing icons). */
  private void buildCards(State s, Plan plan) {
    cardsHost.removeAllViews();
    int pad = dp(12);
    for (int i = 0; i < plan.count(); i++) {
      int color = WidgetRenderer.colorFor(plan.style[i]);

      LinearLayout card = new LinearLayout(this);
      card.setOrientation(LinearLayout.HORIZONTAL);
      card.setGravity(Gravity.CENTER_VERTICAL);
      GradientDrawable bg = new GradientDrawable();
      bg.setCornerRadius(dp(14));
      bg.setColor(0x14FFFFFF);
      card.setBackground(bg);
      card.setPadding(pad, dp(6), pad, dp(6));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
      lp.topMargin = dp(4);
      cardsHost.addView(card, lp);

      // Circular task icon with the same coloured surface and active glow as the widget.
      boolean active = TrackerEngine.isActive(s, i);
      boolean complete = TrackerEngine.isComplete(s, plan, i);
      boolean locked = s.phase != Phase.TRACKING;
      FrameLayout iconWrap = new FrameLayout(this);
      iconWrap.setClipChildren(false);
      iconWrap.setClipToPadding(false);
      if (active) {
        ImageView glow = new ImageView(this);
        glow.setBackgroundResource(styleDrawable(plan.style[i], "_glow"));
        iconWrap.addView(glow, new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));
      }
      ImageView icon = new ImageView(this);
      icon.setBackgroundResource(locked ? R.drawable.icbg_locked
          : complete ? styleDrawable(plan.style[i], "_done")
          : styleDrawable(plan.style[i], ""));
      icon.setImageResource(WidgetRenderer.iconRes(this, plan.icon[i]));
      icon.setImageAlpha(locked ? 110 : complete ? 150 : 255);
      icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
      icon.setPadding(dp(9), dp(9), dp(9), dp(9));
      icon.setContentDescription(plan.name[i]);
      iconWrap.addView(icon, new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER));
      card.addView(iconWrap, new LinearLayout.LayoutParams(dp(44), dp(44)));

      // Name + active pill + split info.
      LinearLayout mid = new LinearLayout(this);
      mid.setOrientation(LinearLayout.VERTICAL);
      LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0,
          ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
      mlp.leftMargin = dp(12);
      mid.setLayoutParams(mlp);

      LinearLayout nameLine = new LinearLayout(this);
      nameLine.setOrientation(LinearLayout.HORIZONTAL);
      nameLine.setGravity(Gravity.CENTER_VERTICAL);
      nameLine.setLayoutParams(new LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

      TextView name = new TextView(this);
      name.setText(plan.name[i]);
      name.setTextSize(15);
      name.setSingleLine(true);
      name.setEllipsize(android.text.TextUtils.TruncateAt.END);
      name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
      name.setTextColor(TrackerEngine.isActive(s, i) ? color : 0xFFF1F5F9);
      nameLine.addView(name, new LinearLayout.LayoutParams(
          0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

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
        nameLine.addView(pill, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
      }
      mid.addView(nameLine);

      // Split-part segments.
      TrackerEngine.SplitInfo si = TrackerEngine.splitInfo(s, plan, i);
      if (si.split) {
        TextView segs = new TextView(this);
        segs.setText(WidgetRenderer.splitSegments(s, plan, i));
        segs.setTextSize(9);
        segs.setTypeface(Typeface.MONOSPACE);
        segs.setTextColor(color);
        segs.setPadding(0, dp(3), 0, 0);
        mid.addView(segs, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
      }
      card.addView(mid);

      // Progress bar (compact, fills with task colour).
      ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
      bar.setMax(1000);
      bar.setProgress(TrackerEngine.progressOf(s, plan, i));
      GradientDrawable track = new GradientDrawable();
      track.setCornerRadius(dp(2));
      track.setColor(0x14FFFFFF);
      GradientDrawable fill = new GradientDrawable();
      fill.setCornerRadius(dp(2));
      fill.setColor(color);
      android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(
          new android.graphics.drawable.Drawable[]{track,
              new android.graphics.drawable.ClipDrawable(fill, Gravity.LEFT,
                  android.graphics.drawable.ClipDrawable.HORIZONTAL)});
      layers.setId(0, android.R.id.background);
      layers.setId(1, android.R.id.progress);
      bar.setProgressDrawable(layers);
      LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
          LinearLayout.LayoutParams.MATCH_PARENT, dp(4));
      blp.topMargin = dp(6);
      mid.addView(bar, blp);

      // Times line.
      TextView times = new TextView(this);
      String used = Fmt.used(s.consumed[i], plan.limit[i]);
      String left;
      if (TrackerEngine.isComplete(s, plan, i)) {
        left = "Completed";
      } else {
        left = Fmt.hm(TrackerEngine.remainingOf(s, plan, i)) + " left";
      }
      times.setText(used + "  ·  " + left);
      times.setTextSize(10);
      times.setSingleLine(true);
      times.setEllipsize(android.text.TextUtils.TruncateAt.END);
      times.setTextColor(0xFF8A94AB);
      LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
      tlp.topMargin = dp(4);
      mid.addView(times, tlp);
    }
  }

  private int styleDrawable(String style, String suffix) {
    String key = (style == null || style.trim().isEmpty()) ? "other" : style;
    int id = getResources().getIdentifier("icbg_" + key + suffix, "drawable", getPackageName());
    if (id == 0) {
      id = getResources().getIdentifier("icbg_other" + suffix, "drawable", getPackageName());
    }
    return id;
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
