package com.timeline24.tracker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.InputType;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.DailyRecord;
import com.timeline24.tracker.core.RoutineEngine.DayTask;
import com.timeline24.tracker.core.RoutineEngine.Operation;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Segment;
import com.timeline24.tracker.core.RoutineEngine.Task;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Single-activity shell with four screens (Today / Customize / History / Settings).
 *
 * <p>Phase 3 rebuild: every control is functional (Phase 0 audit rows), scroll positions
 * survive tab switches and refreshes, task names wrap to two lines without moving the
 * counters, all text scales (sp) and all touch targets are 48 dp.
 */
public class MainActivity extends Activity {

  private Handler handler;
  private Data data;
  private String tab = "today";
  private boolean resumed;
  private LinearLayout content;
  private ScrollView scroller;
  private LinearLayout navRow;
  private final Runnable ticker = new Runnable() {
    @Override public void run() {
      if (!resumed || data == null) return;
      updateLiveReadout();
      handler.postDelayed(this, 1_000L);
    }
  };

  private static final int REQ_EXPORT_JSON = 501;
  private static final int REQ_EXPORT_CSV = 502;
  private static final int REQ_IMPORT_JSON = 503;

  // One-tap switch undo (Today).
  private String undoTaskId;
  private long undoAtMs;

  // History screen state.
  private String historyRange = "full"; // day | week | month | full
  private long expandedDay = -1L;

  // Live hero references for the 1-second countdown.
  private TextView heroName;
  private TextView heroCountdown;
  private TextView heroStatus;
  private ProgressBar heroProgress;
  private TextView heroSummary;
  private LinearLayout heroAvatarSlot;

  private final SparseArray<Integer> scrollMemory = new SparseArray<Integer>();

  @Override protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    requestWindowFeature(Window.FEATURE_NO_TITLE);
    applySystemBars();
    handler = new Handler(getMainLooper());
    buildShell();
    handleIntent(getIntent());
    refresh(true);
  }

  @Override protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    handleIntent(intent);
    renderTab();
  }

  /** Launcher shortcut: "Customize" deep-links to the Customize tab. */
  private void handleIntent(Intent intent) {
    if (intent != null && "com.timeline24.tracker.CUSTOMIZE".equals(intent.getAction())) {
      tab = "customize";
    }
  }

  private void applySystemBars() {
    try {
      Window window = getWindow();
      window.setStatusBarColor(Ui.color(this, R.color.bg_base));
      window.setNavigationBarColor(Ui.color(this, R.color.bg_base));
      View decor = window.getDecorView();
      int flags = decor.getSystemUiVisibility();
      boolean light = (getResources().getConfiguration().uiMode
          & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
          != android.content.res.Configuration.UI_MODE_NIGHT_YES;
      if (light) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
      else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
      decor.setSystemUiVisibility(flags);
    } catch (Throwable ignored) { }
  }

  // ------------------------------------------------------------------ shell

  private void buildShell() {
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(Ui.color(this, R.color.bg_base));

    // Top bar: product name + screen name.
    LinearLayout top = new LinearLayout(this);
    top.setOrientation(LinearLayout.HORIZONTAL);
    top.setGravity(Gravity.CENTER_VERTICAL);
    top.setPadding(Ui.px(this, 16), Ui.px(this, 12), Ui.px(this, 8), Ui.px(this, 4));
    TextView brand = Ui.text(this, "24H Activity Tracker", 16, Ui.color(this, R.color.text_primary));
    Ui.bold(brand);
    top.addView(brand, new LinearLayout.LayoutParams(0, -2, 1f));
    root.addView(top);

    scroller = new ScrollView(this);
    scroller.setVerticalScrollBarEnabled(false);
    LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(-1, 0, 1f);
    root.addView(scroller, scrollLp);

    content = new LinearLayout(this);
    content.setOrientation(LinearLayout.VERTICAL);
    content.setPadding(Ui.px(this, 16), Ui.px(this, 8), Ui.px(this, 16), Ui.px(this, 16));
    scroller.addView(content, new ViewGroup.LayoutParams(-1, -2));

    root.addView(buildNav());
    setContentView(root);
  }

  private LinearLayout buildNav() {
    navRow = new LinearLayout(this);
    navRow.setOrientation(LinearLayout.HORIZONTAL);
    navRow.setBackgroundColor(Ui.color(this, R.color.surface));
    navRow.setPadding(Ui.px(this, 6), Ui.px(this, 6), Ui.px(this, 6), Ui.px(this, 8));
    final String[] ids = { "today", "customize", "history", "settings" };
    final String[] labels = { "Today", "Customize", "History", "Settings" };
    final int[] icons = { R.drawable.ic_clock, R.drawable.ic_edit, R.drawable.ic_history,
        R.drawable.ic_chart };
    for (int i = 0; i < ids.length; i++) {
      final String id = ids[i];
      LinearLayout item = new LinearLayout(this);
      item.setOrientation(LinearLayout.VERTICAL);
      item.setGravity(Gravity.CENTER);
      item.setMinimumHeight(Ui.px(this, 52));
      item.setBackground(Ui.rounded(
          Ui.color(this, id.equals(tab) ? R.color.chip_bg_active : R.color.surface),
          Ui.px(this, 12)));
      ImageView icon = new ImageView(this);
      icon.setImageResource(icons[i]);
      icon.setColorFilter(Ui.color(this,
          id.equals(tab) ? R.color.text_primary : R.color.text_muted));
      item.addView(icon, new LinearLayout.LayoutParams(Ui.px(this, 22), Ui.px(this, 22)));
      TextView label = Ui.text(this, labels[i], 11,
          Ui.color(this, id.equals(tab) ? R.color.text_primary : R.color.text_muted));
      label.setGravity(Gravity.CENTER);
      item.addView(label);
      item.setContentDescription(labels[i] + " tab");
      item.setOnClickListener(new View.OnClickListener() {
        @Override public void onClick(View v) {
          tab = id;
          renderTab();
        }
      });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
      lp.setMargins(Ui.px(this, 2), 0, Ui.px(this, 2), 0);
      navRow.addView(item, lp);
    }
    return navRow;
  }

  private void updateNavSelection() {
    for (int i = 0; i < navRow.getChildCount(); i++) {
      View item = navRow.getChildAt(i);
      boolean selected = i == tabIndex();
      item.setBackground(Ui.rounded(
          Ui.color(this, selected ? R.color.chip_bg_active : R.color.surface),
          Ui.px(this, 12)));
      if (item instanceof ViewGroup && ((ViewGroup) item).getChildCount() == 2) {
        View icon = ((ViewGroup) item).getChildAt(0);
        View label = ((ViewGroup) item).getChildAt(1);
        if (icon instanceof ImageView) ((ImageView) icon).setColorFilter(Ui.color(this,
            selected ? R.color.text_primary : R.color.text_muted));
        if (label instanceof TextView) ((TextView) label).setTextColor(Ui.color(this,
            selected ? R.color.text_primary : R.color.text_muted));
      }
    }
  }

  private int tabIndex() {
    if ("today".equals(tab)) return 0;
    if ("customize".equals(tab)) return 1;
    if ("history".equals(tab)) return 2;
    return 3;
  }

  // ------------------------------------------------------------------ data flow

  private void refresh(final boolean first) {
    Tracker.syncAndRender(this, false, new Tracker.Listener() {
      @Override public void onData(final Tracker.SyncOutcome outcome) {
        handler.post(new Runnable() {
          @Override public void run() {
            if (outcome == null) return;
            data = outcome.data;
            if (outcome.quarantined) showQuarantineNotice();
            renderTab();
            if (first) showOnboardingIfNeeded();
            if (resumed) {
              handler.removeCallbacks(ticker);
              handler.postDelayed(ticker, 1_000L);
            }
          }
        });
      }
    });
  }

  private Tracker.Listener applyListener() {
    return new Tracker.Listener() {
      @Override public void onData(final Tracker.SyncOutcome outcome) {
        handler.post(new Runnable() {
          @Override public void run() {
            if (outcome == null) { refresh(false); return; }
            data = outcome.data;
            if (outcome.operation != null && outcome.operation.message != null) {
              toast(outcome.operation.message, outcome.operation.ok);
            }
            if (outcome.quarantined) showQuarantineNotice();
            renderTab();
            if (resumed) {
              handler.removeCallbacks(ticker);
              handler.postDelayed(ticker, 1_000L);
            }
          }
        });
      }
    };
  }

  private void toast(String message, boolean ok) {
    Toast.makeText(this, message, ok ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
  }

  private void showQuarantineNotice() {
    SharedPreferences prefs = getSharedPreferences("app_preferences", MODE_PRIVATE);
    if (prefs.getBoolean("quarantine_notice_shown", false)) return;
    prefs.edit().putBoolean("quarantine_notice_shown", true).apply();
    new AlertDialog.Builder(this).setTitle("Some saved data could not be read")
        .setMessage("A damaged tracker record was kept safe in the app's private files "
            + "(quarantined) instead of being overwritten. Your most recent readable record "
            + "is in use. If something looks wrong, export a backup from Settings and contact "
            + "support with the quarantined file.")
        .setPositiveButton("Got it", null).show();
  }

  @Override protected void onResume() {
    super.onResume();
    resumed = true;
    refresh(false);
  }

  @Override protected void onPause() {
    resumed = false;
    handler.removeCallbacks(ticker);
    super.onPause();
  }

  // ------------------------------------------------------------------ rendering

  private void renderTab() {
    if (content == null) return;
    rememberScroll();
    content.removeAllViews();
    updateNavSelection();
    if (data == null) {
      content.addView(Ui.secondary(this, "Loading your tracker…"));
      return;
    }
    if ("today".equals(tab)) renderToday();
    else if ("customize".equals(tab)) renderCustomize();
    else if ("history".equals(tab)) renderHistory();
    else renderSettings();
    restoreScroll();
    if (resumed) {
      handler.removeCallbacks(ticker);
      handler.postDelayed(ticker, 1_000L);
    }
  }

  private void rememberScroll() {
    if (scroller != null) scrollMemory.put(tabIndex(), scroller.getScrollY());
  }

  private void restoreScroll() {
    final int y = scrollMemory.get(tabIndex(), 0);
    if (y > 0) {
      scroller.post(new Runnable() { @Override public void run() { scroller.scrollTo(0, y); } });
    }
  }

  // ================================================================== Today

  private void renderToday() {
    Task active = data.state.activeId == null ? null : data.schedule.find(data.state.activeId);

    // Status banner (over-budget / recovery holes / day over).
    LinearLayout bannerSlot = new LinearLayout(this);
    bannerSlot.setOrientation(LinearLayout.VERTICAL);
    content.addView(bannerSlot);
    renderBanner(bannerSlot);

    // Hero card.
    LinearLayout hero = Ui.card(this);
    LinearLayout heroTop = new LinearLayout(this);
    heroTop.setOrientation(LinearLayout.HORIZONTAL);
    heroTop.setGravity(Gravity.CENTER_VERTICAL);
    heroAvatarSlot = new LinearLayout(this);
    heroTop.addView(heroAvatarSlot, new LinearLayout.LayoutParams(-2, -2));
    LinearLayout names = new LinearLayout(this);
    names.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams namesLp = new LinearLayout.LayoutParams(0, -2, 1f);
    namesLp.setMarginStart(Ui.px(this, 12));
    heroTop.addView(names, namesLp);
    heroName = Ui.text(this, "", 20, Ui.color(this, R.color.text_primary));
    heroName.setMaxLines(2);
    heroName.setEllipsize(null);
    Ui.bold(heroName);
    names.addView(heroName, new LinearLayout.LayoutParams(-1, -2));
    heroStatus = Ui.caption(this, "");
    names.addView(heroStatus);
    hero.addView(heroTop);

    heroCountdown = Ui.text(this, "", 34, Ui.color(this, R.color.text_primary));
    Ui.bold(heroCountdown);
    LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(-1, -2);
    countLp.topMargin = Ui.px(this, 12);
    hero.addView(heroCountdown, countLp);

    heroProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    heroProgress.setMax(1000);
    heroProgress.setProgressDrawable(Ui.progressDrawable(this,
        Ui.color(this, R.color.walk), Ui.color(this, R.color.bar_track)));
    LinearLayout.LayoutParams progressLp = new LinearLayout.LayoutParams(-1, Ui.px(this, 10));
    progressLp.topMargin = Ui.px(this, 12);
    hero.addView(heroProgress, progressLp);

    heroSummary = Ui.secondary(this, "");
    LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(-1, -2);
    sumLp.topMargin = Ui.px(this, 10);
    hero.addView(heroSummary, sumLp);
    content.addView(hero);
    bindHero(active);

    // Undo bar for one-tap switches.
    if (undoTaskId != null && System.currentTimeMillis() - undoAtMs < 15_000L) {
      LinearLayout undo = new LinearLayout(this);
      undo.setOrientation(LinearLayout.HORIZONTAL);
      undo.setGravity(Gravity.CENTER_VERTICAL);
      undo.setBackground(Ui.rounded(Ui.color(this, R.color.chip_bg), Ui.px(this, 12)));
      int pad = Ui.px(this, 12);
      undo.setPadding(pad, pad, pad, pad);
      final String prev = undoTaskId;
      TextView msg = Ui.body(this, "Switched activity");
      undo.addView(msg, new LinearLayout.LayoutParams(0, -2, 1f));
      Button undoBtn = Ui.tonal(this, "Undo");
      undoBtn.setContentDescription("Undo the last activity switch");
      undoBtn.setOnClickListener(new View.OnClickListener() {
        @Override public void onClick(View v) {
          undoTaskId = null;
          Tracker.onSelect(MainActivity.this, prev, applyListener());
        }
      });
      undo.addView(undoBtn);
      LinearLayout.LayoutParams undoLp = new LinearLayout.LayoutParams(-1, -2);
      undoLp.bottomMargin = Ui.px(this, 12);
      content.addView(undo, undoLp);
    }

    // Recovery entry (unresolved gap).
    if (data.state.phase == Phase.USER_LEFT) {
      Button recover = Ui.primary(this, "Recover missed time");
      recover.setContentDescription("Recover time lost while the app was closed");
      recover.setOnClickListener(new View.OnClickListener() {
        @Override public void onClick(View v) { showRecoveryDialog(); }
      });
      LinearLayout.LayoutParams recLp = new LinearLayout.LayoutParams(-1, -2);
      recLp.bottomMargin = Ui.px(this, 12);
      content.addView(recover, recLp);
    }

    // One-tap switch list.
    content.addView(sectionTitle("Your activities — tap to switch"));
    for (final Task task : data.schedule.tasks) {
      content.addView(todayTaskRow(task, active));
    }

    // Day summary card (consumption per activity).
    content.addView(sectionTitle("Where today's time went"));
    content.addView(daySummaryCard());

    // Widget preview (a real, working replica of the home-screen widget).
    content.addView(sectionTitle("Home-screen widget preview"));
    content.addView(widgetPreviewCard());
  }

  private void bindHero(Task active) {
    if (heroName == null) return;
    if (data.state.phase == Phase.WAITING && active == null) {
      heroName.setText("Getting ready");
      heroStatus.setText("No activity selected");
      heroCountdown.setText("—");
      heroProgress.setProgress(0);
      heroSummary.setText("Tap an activity below to start tracking.");
      return;
    }
    if (active != null) {
      heroName.setText(active.name);
      heroAvatarSlot.removeAllViews();
      heroAvatarSlot.addView(Ui.avatar(this, active, 44));
    }
    String status;
    if (data.state.phase == Phase.COMPLETED) status = "Day complete";
    else if (data.state.phase == Phase.USER_LEFT) status = "Tracking paused";
    else if (active != null && RoutineEngine.isComplete(data, active.id)) status = "Over budget";
    else status = "Tracking";
    heroStatus.setText(status);

    long remaining = 0L;
    String countdownLabel;
    if (active != null && active.isSplit() && active.automaticTransitions) {
      remaining = RoutineEngine.nextTransitionRemainingMs(data);
      countdownLabel = " until next part";
    } else if (active != null) {
      remaining = Math.max(0L, RoutineEngine.remainingMs(data, active.id));
      countdownLabel = RoutineEngine.isComplete(data, active.id) ? " over budget" : " remaining";
    } else {
      countdownLabel = "";
    }
    heroCountdown.setText(data.state.phase == Phase.COMPLETED && active == null
        ? "Done" : Fmt.countdown(remaining) + countdownLabel);

    if (active != null) {
      long budget = RoutineEngine.budgetMs(data, active.id);
      long used = data.state.consumed(active.id);
      heroProgress.setProgress(budget <= 0 ? 0 : (int) Math.min(1000, used * 1000 / budget));
      heroProgress.setProgressDrawable(Ui.progressDrawable(this,
          Ui.taskColor(this, active), Ui.color(this, R.color.bar_track)));
    }
    long trackedTotal = 0L;
    for (Task task : data.schedule.tasks) trackedTotal += data.state.consumed(task.id);
    int complete = 0;
    for (Task task : data.schedule.tasks) if (RoutineEngine.isComplete(data, task.id)) complete++;
    heroSummary.setText(Fmt.hm(trackedTotal) + " tracked today · " + complete + " of "
        + data.schedule.tasks.size() + " complete");
  }

  private void updateLiveReadout() {
    if (data == null || heroCountdown == null) return;
    Task active = data.state.activeId == null ? null : data.schedule.find(data.state.activeId);
    bindHero(active);
  }

  private void renderBanner(LinearLayout slot) {
    slot.removeAllViews();
    if (data.state.phase == Phase.USER_LEFT) {
      slot.addView(Ui.banner(this,
          "Time was lost while the app could not run. Recover it above to keep the record honest.",
          Ui.color(this, R.color.banner_warn_bg), Ui.color(this, R.color.banner_warn_text)));
    } else if (data.state.phase == Phase.COMPLETED) {
      slot.addView(Ui.banner(this, "Day complete — every activity reached its budget.",
          Ui.color(this, R.color.banner_ok_bg), Ui.color(this, R.color.banner_ok_text)));
    } else if (data.state.activeId != null && RoutineEngine.isComplete(data, data.state.activeId)
        && data.state.phase == Phase.TRACKING) {
      Task active = data.schedule.find(data.state.activeId);
      if (active != null && !active.id.equals(data.schedule.otherId)) {
        slot.addView(Ui.banner(this, "Today's plan is finished — time is flowing to the fallback.",
          Ui.color(this, R.color.banner_info_bg), Ui.color(this, R.color.banner_info_text)));
      } else {
        slot.addView(Ui.banner(this, "Day over budget — the fallback activity is full. "
            + "Switch or recover to resolve.",
          Ui.color(this, R.color.banner_danger_bg), Ui.color(this, R.color.banner_danger_text)));
      }
    }
  }

  private TextView sectionTitle(String label) {
    TextView t = Ui.text(this, label, 13, Ui.color(this, R.color.text_secondary));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.topMargin = Ui.px(this, 8);
    lp.bottomMargin = Ui.px(this, 8);
    t.setLayoutParams(lp);
    return t;
  }

  private View todayTaskRow(final Task task, Task active) {
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    boolean isActive = active != null && active.id.equals(task.id);
    row.setBackground(Ui.rounded(Ui.color(this,
        isActive ? R.color.surface_active : R.color.surface), Ui.px(this, 16)));
    int pad = Ui.px(this, 10);
    row.setPadding(pad, pad, pad, pad);
    row.setMinimumHeight(Ui.px(this, 64));

    row.addView(Ui.avatar(this, task, 40), new LinearLayout.LayoutParams(-2, -2));

    LinearLayout texts = new LinearLayout(this);
    texts.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, -2, 1f);
    textLp.setMarginStart(Ui.px(this, 12));
    textLp.setMarginEnd(Ui.px(this, 8));
    TextView name = Ui.body(this, task.name);
    name.setMaxLines(2);
    texts.addView(name, new LinearLayout.LayoutParams(-1, -2));
    long used = data.state.consumed(task.id);
    long budget = RoutineEngine.budgetMs(data, task.id);
    TextView detail = Ui.caption(this, Fmt.used(used, budget)
        + (RoutineEngine.isComplete(data, task.id) ? " · complete" : ""));
    texts.addView(detail);
    row.addView(texts, textLp);

    TextView counter = Ui.text(this, Fmt.hm(used), 14, Ui.color(this, R.color.text_primary));
    counter.setGravity(Gravity.END);
    counter.setMinWidth(Ui.px(this, 64));
    Ui.bold(counter);
    row.addView(counter, new LinearLayout.LayoutParams(-2, -2));

    row.setContentDescription("Switch to " + task.name);
    row.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        if (data.state.phase != Phase.TRACKING
            || !task.id.equals(data.state.activeId)) {
          undoTaskId = data.state.activeId;
          undoAtMs = System.currentTimeMillis();
          Tracker.onSelect(MainActivity.this, task.id, applyListener());
        }
      }
    });
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = Ui.px(this, 8);
    row.setLayoutParams(lp);
    return row;
  }

  private View daySummaryCard() {
    LinearLayout card = Ui.card(this);
    for (final Task task : data.schedule.tasks) {
      LinearLayout line = new LinearLayout(this);
      line.setOrientation(LinearLayout.HORIZONTAL);
      line.setGravity(Gravity.CENTER_VERTICAL);
      LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(-1, -2);
      lineLp.topMargin = Ui.px(this, 6);
      line.setLayoutParams(lineLp);
      View dot = new View(this);
      dot.setBackground(Ui.circle(Ui.taskColor(this, task)));
      LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(Ui.px(this, 10), Ui.px(this, 10));
      dotLp.setMarginEnd(Ui.px(this, 8));
      line.addView(dot, dotLp);
      TextView name = Ui.secondary(this, task.name);
      name.setMaxLines(1);
      line.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
      long used = data.state.consumed(task.id);
      TextView value = Ui.body(this, Fmt.hm(used));
      value.setGravity(Gravity.END);
      line.addView(value);
      card.addView(line);
    }
    TextView note = Ui.caption(this, "Gaps left by lost device time appear in History as "
        + "untracked time — they are never invented.");
    LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
    noteLp.topMargin = Ui.px(this, 10);
    card.addView(note, noteLp);
    return card;
  }

  private View widgetPreviewCard() {
    LinearLayout card = Ui.card(this);
    card.setPadding(Ui.px(this, 8), Ui.px(this, 8), Ui.px(this, 8), Ui.px(this, 8));
    try {
      FrameLayout previewHost = new FrameLayout(this);
      android.widget.RemoteViews views = WidgetRenderer.build(this, data, true);
      View rendered = views.apply(this, previewHost);
      previewHost.addView(rendered, new FrameLayout.LayoutParams(-1, Ui.px(this, 360)));
      card.addView(previewHost, new LinearLayout.LayoutParams(-1, -2));
      LinearLayout rowHost = findHost((ViewGroup) rendered);
      if (rowHost != null) {
        for (final Task task : data.schedule.tasks) {
          View row = WidgetService.buildRow(this, data, task).apply(this, rowHost);
          rowHost.addView(row);
          row.setContentDescription("Preview: switch to " + task.name);
          row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
              if (data.state.phase != Phase.TRACKING
                  || RoutineEngine.isComplete(data, task.id)) return;
              undoTaskId = data.state.activeId;
              undoAtMs = System.currentTimeMillis();
              Tracker.onSelect(MainActivity.this, task.id, applyListener());
            }
          });
        }
      }
      TextView note = Ui.caption(this, "This is the live widget — tapping rows switches "
          + "activities exactly like the home-screen widget.");
      LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(-1, -2);
      noteLp.topMargin = Ui.px(this, 8);
      card.addView(note, noteLp);
    } catch (Throwable t) {
      card.addView(Ui.secondary(this, "Widget preview unavailable in this environment."));
    }
    return card;
  }

  private LinearLayout findHost(ViewGroup group) {
    for (int i = 0; i < group.getChildCount(); i++) {
      View child = group.getChildAt(i);
      if (child.getId() == R.id.preview_row_host && child instanceof LinearLayout) {
        return (LinearLayout) child;
      }
      if (child instanceof ViewGroup) {
        LinearLayout deep = findHost((ViewGroup) child);
        if (deep != null) return deep;
      }
    }
    return null;
  }

  // ================================================================== Customize

  private void renderCustomize() {
    content.addView(sectionTitle("Activities"));
    long allocated = 0L;
    for (Task task : data.schedule.tasks) allocated += task.durationMinutes;
    TextView allocation = Ui.caption(this,
        "Daily allocation: 24 h · " + allocated + "/1,440 min planned");
    LinearLayout.LayoutParams allocLp = new LinearLayout.LayoutParams(-1, -2);
    allocLp.bottomMargin = Ui.px(this, 8);
    content.addView(allocation, allocLp);
    for (final Task task : data.schedule.tasks) {
      content.addView(customizeTaskCard(task));
    }

    Button add = Ui.primary(this, "Add activity");
    add.setContentDescription("Add a new activity");
    add.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showTaskEditor(null); }
    });
    LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-1, -2);
    addLp.bottomMargin = Ui.px(this, 16);
    content.addView(add, addLp);

    content.addView(sectionTitle("Presets"));
    LinearLayout presets = new LinearLayout(this);
    presets.setOrientation(LinearLayout.HORIZONTAL);
    Button savePreset = Ui.tonal(this, "Save preset");
    savePreset.setContentDescription("Save the current schedule as a preset");
    savePreset.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showSavePresetDialog(); }
    });
    presets.addView(savePreset, new LinearLayout.LayoutParams(0, -2, 1f));
    Button loadPreset = Ui.tonal(this, "Load preset");
    loadPreset.setContentDescription("Load a saved schedule preset");
    loadPreset.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showLoadPresetDialog(); }
    });
    LinearLayout.LayoutParams loadLp = new LinearLayout.LayoutParams(0, -2, 1f);
    loadLp.setMarginStart(Ui.px(this, 8));
    presets.addView(loadPreset, loadLp);
    content.addView(presets);

    if (!data.archived.isEmpty()) {
      content.addView(sectionTitle("Archived"));
      Button restore = Ui.tonal(this, "Restore an archived activity (" + data.archived.size() + ")");
      restore.setContentDescription("Restore an archived activity");
      restore.setOnClickListener(new View.OnClickListener() {
        @Override public void onClick(View v) { showRestoreArchiveDialog(); }
      });
      content.addView(restore);
    }
  }

  private View customizeTaskCard(final Task task) {
    LinearLayout card = Ui.card(this);
    LinearLayout head = new LinearLayout(this);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    head.addView(Ui.avatar(this, task, 40), new LinearLayout.LayoutParams(-2, -2));

    LinearLayout texts = new LinearLayout(this);
    texts.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(0, -2, 1f);
    textLp.setMarginStart(Ui.px(this, 12));
    textLp.setMarginEnd(Ui.px(this, 8));
    TextView name = Ui.body(this, task.name);
    name.setMaxLines(2);
    texts.addView(name, new LinearLayout.LayoutParams(-1, -2));
    StringBuilder meta = new StringBuilder(Fmt.hm(RoutineEngine.budgetMs(data, task.id)));
    if (task.isSplit()) {
      meta.append(" · ").append(task.partsMinutes.length).append(" parts");
      if (task.intervalMinutes > 0) meta.append(" · ").append(task.intervalMinutes).append("m breaks");
      if (task.automaticTransitions) meta.append(" · auto");
    }
    texts.addView(Ui.caption(this, meta.toString()));
    head.addView(texts, textLp);
    card.addView(head);

    LinearLayout actions = new LinearLayout(this);
    actions.setOrientation(LinearLayout.HORIZONTAL);
    actions.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-1, -2);
    actLp.topMargin = Ui.px(this, 10);
    actions.setLayoutParams(actLp);

    Button edit = Ui.tonal(this, "Edit");
    edit.setContentDescription("Edit " + task.name);
    edit.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showTaskEditor(task); }
    });
    actions.addView(edit, new LinearLayout.LayoutParams(0, -2, 1f));

    Button split = Ui.tonal(this, task.isSplit() ? "Splits" : "Split");
    split.setContentDescription("Configure split parts for " + task.name);
    split.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showSplitDialog(task); }
    });
    LinearLayout.LayoutParams splitLp = new LinearLayout.LayoutParams(0, -2, 1f);
    splitLp.setMarginStart(Ui.px(this, 6));
    actions.addView(split, splitLp);

    ImageView up = Ui.iconButton(this, R.drawable.ic_arrow_up, "Move " + task.name + " up",
        new View.OnClickListener() {
      @Override public void onClick(View v) { Tracker.reorderTask(MainActivity.this, task.id, -1, applyListener()); }
    });
    ImageView down = Ui.iconButton(this, R.drawable.ic_arrow_down, "Move " + task.name + " down",
        new View.OnClickListener() {
      @Override public void onClick(View v) { Tracker.reorderTask(MainActivity.this, task.id, 1, applyListener()); }
    });
    LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(-2, -2);
    iconLp.setMarginStart(Ui.px(this, 6));
    actions.addView(up, iconLp);
    actions.addView(down, new LinearLayout.LayoutParams(-2, -2));

    Button more = Ui.tonal(this, "⋯");
    more.setContentDescription("More actions for " + task.name);
    more.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showTaskActionsDialog(task); }
    });
    LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(-2, -2);
    moreLp.setMarginStart(Ui.px(this, 6));
    actions.addView(more, moreLp);

    card.addView(actions);
    return card;
  }

  private void showTaskActionsDialog(final Task task) {
    final String[] actions = { "Duplicate", "Archive", "Delete" };
    new AlertDialog.Builder(this).setTitle(task.name).setItems(actions,
        new DialogInterface.OnClickListener() {
      @Override public void onClick(DialogInterface dialog, int which) {
        if (which == 0) {
          Tracker.duplicateTask(MainActivity.this, task.id, applyListener());
        } else if (which == 1) {
          showArchiveDialog(task);
        } else {
          showDeleteDialog(task);
        }
      }
    }).show();
  }

  private void showArchiveDialog(final Task task) {
    final List<String> ids = new ArrayList<String>();
    final List<String> names = new ArrayList<String>();
    recipientChoices(ids, names, task.id);
    final android.widget.Spinner spinner = spinnerOf(names);
    LinearLayout body = dialogBody("Where should " + task.name + "'s recorded time go?", spinner);
    new AlertDialog.Builder(this).setTitle("Archive " + task.name)
        .setView(body)
        .setPositiveButton("Archive", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            Tracker.archiveTask(MainActivity.this, task.id,
                ids.get(Math.max(0, spinner.getSelectedItemPosition())), applyListener());
          }
        }).setNegativeButton("Cancel", null).show();
  }

  private void showDeleteDialog(final Task task) {
    final List<String> ids = new ArrayList<String>();
    final List<String> names = new ArrayList<String>();
    recipientChoices(ids, names, task.id);
    final android.widget.Spinner spinner = spinnerOf(names);
    LinearLayout body = dialogBody("Deleting " + task.name + " removes it everywhere. Its recorded "
        + "time moves to the activity you choose here.", spinner);
    new AlertDialog.Builder(this).setTitle("Delete " + task.name)
        .setView(body)
        .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            Tracker.deleteTask(MainActivity.this, task.id,
                ids.get(Math.max(0, spinner.getSelectedItemPosition())), applyListener());
          }
        }).setNegativeButton("Cancel", null).show();
  }

  private void recipientChoices(List<String> ids, List<String> names, String excludeId) {
    for (Task task : data.schedule.tasks) {
      if (task.id.equals(excludeId)) continue;
      ids.add(task.id);
      names.add(task.name);
    }
  }

  private android.widget.Spinner spinnerOf(List<String> names) {
    android.widget.Spinner spinner = new android.widget.Spinner(this);
    android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<String>(this,
        android.R.layout.simple_spinner_dropdown_item, names);
    spinner.setAdapter(adapter);
    return spinner;
  }

  private LinearLayout dialogBody(String message, View extra) {
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Ui.px(this, 20);
    body.setPadding(pad, Ui.px(this, 8), pad, 0);
    TextView msg = Ui.secondary(this, message);
    msg.setPadding(0, 0, 0, Ui.px(this, 12));
    body.addView(msg);
    if (extra != null) body.addView(extra);
    return body;
  }

  // ------------------------------------------------------ task editor

  private void showTaskEditor(final Task editing) {
    final boolean adding = editing == null;
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Ui.px(this, 20);
    body.setPadding(pad, Ui.px(this, 8), pad, 0);

    final EditText name = new EditText(this);
    name.setHint("Activity name");
    name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
    name.setMaxLines(2);
    if (!adding) name.setText(editing.name);
    body.addView(name);

    // Duration: hours + minutes.
    LinearLayout durationRow = new LinearLayout(this);
    durationRow.setOrientation(LinearLayout.HORIZONTAL);
    durationRow.setGravity(Gravity.CENTER_VERTICAL);
    TextView durationLabel = Ui.body(this, "Daily target");
    durationRow.addView(durationLabel, new LinearLayout.LayoutParams(0, -2, 1f));
    final EditText hours = numericField(adding ? "15" : String.valueOf(editing.durationMinutes / 60));
    hours.setContentDescription("Hours");
    durationRow.addView(hours, new LinearLayout.LayoutParams(Ui.px(this, 56), -2));
    durationRow.addView(Ui.secondary(this, "h"), new LinearLayout.LayoutParams(-2, -2));
    final EditText minutes = numericField(adding ? "0" : String.valueOf(editing.durationMinutes % 60));
    minutes.setContentDescription("Minutes");
    LinearLayout.LayoutParams minLp = new LinearLayout.LayoutParams(Ui.px(this, 56), -2);
    minLp.setMarginStart(Ui.px(this, 8));
    durationRow.addView(minutes, minLp);
    durationRow.addView(Ui.secondary(this, "m"));
    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(-1, -2);
    rowLp.topMargin = Ui.px(this, 12);
    body.addView(durationRow, rowLp);

    // Live duration preview (audit row 20).
    final TextView durationPreview = Ui.caption(this, "Daily target: "
        + (adding ? 900 : editing.durationMinutes) + " minutes");
    LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, -2);
    previewLp.topMargin = Ui.px(this, 4);
    body.addView(durationPreview, previewLp);
    android.text.TextWatcher durationWatch = new android.text.TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
      @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
      @Override public void afterTextChanged(android.text.Editable s) {
        durationPreview.setText("Daily target: " + parsedDuration(hours, minutes) + " minutes");
      }
    };
    hours.addTextChangedListener(durationWatch);
    minutes.addTextChangedListener(durationWatch);

    // Icon + colour pickers.
    final String[] iconKey = { adding ? "star" : editing.iconKey };
    if (iconKey[0] == null) iconKey[0] = legacyKey(editing);
    final int[] color = { adding ? 0 : editing.color };
    LinearLayout appearance = new LinearLayout(this);
    appearance.setOrientation(LinearLayout.HORIZONTAL);
    appearance.setGravity(Gravity.CENTER_VERTICAL);
    final FrameLayout avatarPreview = new FrameLayout(this);
    refreshAppearancePreview(avatarPreview, editing, iconKey[0], color[0]);
    appearance.addView(avatarPreview, new LinearLayout.LayoutParams(Ui.px(this, 48), Ui.px(this, 48)));
    Button pickIcon = Ui.tonal(this, "Icon");
    pickIcon.setContentDescription("Choose an icon");
    pickIcon.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        showIconPicker(iconKey[0], new Picked() {
          @Override public void picked(String key) {
            iconKey[0] = key;
            refreshAppearancePreview(avatarPreview, editing, iconKey[0], color[0]);
          }
        });
      }
    });
    LinearLayout.LayoutParams pickLp = new LinearLayout.LayoutParams(0, -2, 1f);
    pickLp.setMarginStart(Ui.px(this, 12));
    appearance.addView(pickIcon, pickLp);
    Button pickColor = Ui.tonal(this, "Colour");
    pickColor.setContentDescription("Choose a colour");
    pickColor.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        showColorPicker(color[0], new PickedColor() {
          @Override public void picked(int c) {
            color[0] = c;
            refreshAppearancePreview(avatarPreview, editing, iconKey[0], color[0]);
          }
        });
      }
    });
    LinearLayout.LayoutParams colorLp = new LinearLayout.LayoutParams(0, -2, 1f);
    colorLp.setMarginStart(Ui.px(this, 8));
    appearance.addView(pickColor, colorLp);
    LinearLayout.LayoutParams appLp = new LinearLayout.LayoutParams(-1, -2);
    appLp.topMargin = Ui.px(this, 12);
    body.addView(appearance, appLp);

    // Time counterparty: where moved/surplus minutes go (audit row 19).
    final List<String> recipientIds = new ArrayList<String>();
    final List<String> recipientNames = new ArrayList<String>();
    recipientChoices(recipientIds, recipientNames, adding ? null : editing.id);
    int defaultRecipient = Math.max(0, recipientIds.indexOf(data.schedule.otherId));
    final android.widget.Spinner recipient = spinnerOf(recipientNames);
    recipient.setSelection(defaultRecipient);
    LinearLayout recipientRow = new LinearLayout(this);
    recipientRow.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams recipLp = new LinearLayout.LayoutParams(-1, -2);
    recipLp.topMargin = Ui.px(this, 12);
    recipientRow.addView(Ui.caption(this, "Time adjustments go to"));
    recipientRow.addView(recipient);
    body.addView(recipientRow, recipLp);

    // The Other fallback absorbs time (defined role).
    if (!adding) {
      TextView role = Ui.caption(this, editing.id.equals(data.schedule.otherId)
          ? "This is the fallback activity: it absorbs untracked time and the rest of the day."
          : "Fallback time and transitions can move this activity's minutes to another one.");
      LinearLayout.LayoutParams roleLp = new LinearLayout.LayoutParams(-1, -2);
      roleLp.topMargin = Ui.px(this, 12);
      body.addView(role, roleLp);
    }

    new AlertDialog.Builder(this)
        .setTitle(adding ? "Add activity" : "Edit activity")
        .setView(body)
        .setPositiveButton(adding ? "Add" : "Save", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            String taskName = name.getText().toString().trim();
            int total = parsedDuration(hours, minutes);
            if (taskName.isEmpty()) { toast("Give the activity a name.", false); return; }
            if (total <= 0) { toast("Duration must be at least one minute.", false); return; }
            int recipientIndex = Math.max(0, recipient.getSelectedItemPosition());
            String donor = recipientIds.isEmpty() ? data.schedule.otherId
                : recipientIds.get(Math.min(recipientIndex, recipientIds.size() - 1));
            if (adding) {
              Tracker.addTaskFull(MainActivity.this, taskName, legacyIcon(iconKey[0]), total,
                  donor, iconKey[0], color[0], applyListener());
            } else {
              Tracker.editTaskFull(MainActivity.this, editing.id, taskName,
                  legacyIcon(iconKey[0]), total, donor, iconKey[0], color[0], applyListener());
            }
          }
        })
        .setNegativeButton("Cancel", null)
        .show();
  }

  private String legacyKey(Task task) {
    if (task == null) return "star";
    switch (Math.max(0, Math.min(4, task.icon))) {
      case 0: return "walk";
      case 1: return "book";
      case 2: return "food";
      case 3: return "moon";
      default: return "dots";
    }
  }

  private int legacyIcon(String key) {
    if ("walk".equals(key)) return 0;
    if ("book".equals(key)) return 1;
    if ("food".equals(key)) return 2;
    if ("moon".equals(key)) return 3;
    return 4;
  }

  private void refreshAppearancePreview(FrameLayout host, Task editing, String iconKey, int color) {
    host.removeAllViews();
    Task ghost = editing == null ? new Task("preview", "Preview", 4, 60) : editing.copy();
    ghost.iconKey = iconKey;
    ghost.color = color;
    host.addView(Ui.avatar(this, ghost, 48));
  }

  private interface Picked { void picked(String key); }
  private interface PickedColor { void picked(int color); }

  private void showIconPicker(String current, final Picked picked) {
    final String[] keys = Ui.ICON_KEYS;
    final String[] labels = new String[keys.length];
    for (int i = 0; i < keys.length; i++) labels[i] = keys[i];
    new AlertDialog.Builder(this).setTitle("Choose an icon")
        .setItems(labels, new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            picked.picked(keys[which]);
          }
        }).show();
  }

  private void showColorPicker(int current, final PickedColor picked) {
    final int[] palette = Ui.PALETTE;
    LinearLayout grid = new LinearLayout(this);
    grid.setOrientation(LinearLayout.VERTICAL);
    int pad = Ui.px(this, 16);
    grid.setPadding(pad, pad, pad, pad);
    LinearLayout row = null;
    for (int i = 0; i < palette.length; i++) {
      if (i % 6 == 0) {
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        grid.addView(row, new LinearLayout.LayoutParams(-1, -2));
      }
      final int color = palette[i];
      View swatch = new View(this);
      swatch.setBackground(Ui.circle(color));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.px(this, 44), Ui.px(this, 44));
      lp.setMargins(Ui.px(this, 6), Ui.px(this, 6), Ui.px(this, 6), Ui.px(this, 6));
      swatch.setLayoutParams(lp);
      swatch.setContentDescription("Colour " + Integer.toHexString(color));
      swatch.setTag(color);
      row.addView(swatch);
    }
    final AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Choose a colour")
        .setView(grid)
        .setNegativeButton("Close", null).create();
    for (int i = 0; i < grid.getChildCount(); i++) {
      LinearLayout r = (LinearLayout) grid.getChildAt(i);
      for (int j = 0; j < r.getChildCount(); j++) {
        r.getChildAt(j).setOnClickListener(new View.OnClickListener() {
          @Override public void onClick(View v) {
            picked.picked((Integer) v.getTag());
            dialog.dismiss();
          }
        });
      }
    }
    dialog.show();
  }

  private EditText numericField(String value) {
    EditText field = new EditText(this);
    field.setInputType(InputType.TYPE_CLASS_NUMBER);
    field.setText(value);
    field.setGravity(Gravity.CENTER);
    return field;
  }

  private int parsedDuration(EditText hours, EditText minutes) {
    int h = parseInt(hours.getText().toString(), 0);
    int m = parseInt(minutes.getText().toString(), 0);
    return h * 60 + m;
  }

  private static int parseInt(String value, int fallback) {
    try { return Integer.parseInt(value.trim()); }
    catch (Exception e) { return fallback; }
  }

  // ------------------------------------------------------ split editor

  private void showSplitDialog(final Task task) {
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Ui.px(this, 20);
    body.setPadding(pad, Ui.px(this, 8), pad, 0);

    TextView help = Ui.secondary(this, "Parts are active minutes separated by commas. "
        + "Breaks (other time) can run automatically between parts.");
    body.addView(help);

    final EditText parts = new EditText(this);
    parts.setHint("30, 60, 30");
    parts.setInputType(InputType.TYPE_CLASS_TEXT);
    StringBuilder initial = new StringBuilder();
    if (task.isSplit()) {
      for (int i = 0; i < task.partsMinutes.length; i++) {
        if (i > 0) initial.append(", ");
        initial.append(task.partsMinutes[i]);
      }
    } else initial.append(task.durationMinutes);
    parts.setText(initial.toString());
    LinearLayout.LayoutParams partsLp = new LinearLayout.LayoutParams(-1, -2);
    partsLp.topMargin = Ui.px(this, 12);
    body.addView(parts, partsLp);

    LinearLayout intervalRow = new LinearLayout(this);
    intervalRow.setOrientation(LinearLayout.HORIZONTAL);
    intervalRow.setGravity(Gravity.CENTER_VERTICAL);
    intervalRow.addView(Ui.body(this, "Break between parts (minutes)"),
        new LinearLayout.LayoutParams(0, -2, 1f));
    final EditText interval = numericField(String.valueOf(Math.max(0, task.intervalMinutes)));
    intervalRow.addView(interval, new LinearLayout.LayoutParams(Ui.px(this, 64), -2));
    LinearLayout.LayoutParams intervalLp = new LinearLayout.LayoutParams(-1, -2);
    intervalLp.topMargin = Ui.px(this, 12);
    body.addView(intervalRow, intervalLp);

    final CheckBox automatic = new CheckBox(this);
    automatic.setText("Switch parts automatically");
    automatic.setChecked(task.automaticTransitions);
    LinearLayout.LayoutParams autoLp = new LinearLayout.LayoutParams(-1, -2);
    autoLp.topMargin = Ui.px(this, 8);
    body.addView(automatic, autoLp);

    final TextView preview = Ui.caption(this, "");
    LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, -2);
    previewLp.topMargin = Ui.px(this, 8);
    body.addView(preview, previewLp);

    // Live split preview (audit row 25).
    android.text.TextWatcher splitWatch = new android.text.TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
      @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
      @Override public void afterTextChanged(android.text.Editable s) {
        int[] values = parseParts(parts.getText().toString());
        int total = 0;
        for (int v : values) total += v;
        int gap = parseInt(interval.getText().toString(), 0);
        preview.setText("Total: " + total + " min across " + Math.max(1, values.length)
            + " part(s)" + (gap > 0 ? " · " + gap + " min breaks" : ""));
        preview.setTextColor(Ui.color(MainActivity.this,
            total == task.durationMinutes ? R.color.text_tertiary : R.color.danger));
      }
    };
    parts.addTextChangedListener(splitWatch);
    interval.addTextChangedListener(splitWatch);
    parts.setText(initial.toString()); // trigger the preview

    final android.app.AlertDialog dialog = new AlertDialog.Builder(this)
        .setTitle("Split " + task.name)
        .setView(body)
        .setNeutralButton(task.isSplit() ? "Remove split" : "", null)
        .setPositiveButton("Save split", null)
        .create();
    dialog.setOnShowListener(new DialogInterface.OnShowListener() {
      @Override public void onShow(DialogInterface ignored) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
          @Override public void onClick(View v) {
            int[] values = parseParts(parts.getText().toString());
            int gap = parseInt(interval.getText().toString(), 0);
            Tracker.configureSplit(MainActivity.this, task.id, values, gap,
                automatic.isChecked(), new Tracker.Listener() {
              @Override public void onData(final Tracker.SyncOutcome outcome) {
                handler.post(new Runnable() {
                  @Override public void run() {
                    if (outcome != null && outcome.operation != null && !outcome.operation.ok) {
                      data = outcome.data;
                      preview.setText(outcome.operation.message);
                      preview.setTextColor(Ui.color(MainActivity.this, R.color.danger));
                      return;
                    }
                    dialog.dismiss();
                    applyListener().onData(outcome);
                  }
                });
              }
            });
          }
        });
        if (task.isSplit()) {
          dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
              Tracker.clearSplit(MainActivity.this, task.id, applyListener());
              dialog.dismiss();
            }
          });
        } else {
          dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setVisibility(View.GONE);
        }
      }
    });
    dialog.show();
  }

  private int[] parseParts(String raw) {
    String[] pieces = raw.split(",");
    List<Integer> values = new ArrayList<Integer>();
    for (String piece : pieces) {
      int v = parseInt(piece, -1);
      if (v > 0) values.add(v);
    }
    int[] result = new int[values.size()];
    for (int i = 0; i < result.length; i++) result[i] = values.get(i);
    return result;
  }

  // ------------------------------------------------------ presets + archive restore

  private void showSavePresetDialog() {
    final EditText input = new EditText(this);
    input.setHint("Preset name");
    input.setInputType(InputType.TYPE_CLASS_TEXT);
    new AlertDialog.Builder(this).setTitle("Save schedule preset")
        .setView(dialogBody("Presets keep a schedule you can return to later.", input))
        .setPositiveButton("Save", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            String name = input.getText().toString().trim();
            if (!name.isEmpty()) Tracker.savePreset(MainActivity.this, name, applyListener());
          }
        }).setNegativeButton("Cancel", null).show();
  }

  private void showLoadPresetDialog() {
    if (data.presets.isEmpty()) {
      toast("No presets saved yet.", true);
      return;
    }
    final String[] names = new String[data.presets.size()];
    for (int i = 0; i < names.length; i++) names[i] = data.presets.get(i).name;
    new AlertDialog.Builder(this).setTitle("Load a preset")
        .setItems(names, new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            Tracker.loadPreset(MainActivity.this, names[which], applyListener());
          }
        }).show();
  }

  private void showRestoreArchiveDialog() {
    final String[] names = new String[data.archived.size()];
    for (int i = 0; i < names.length; i++) names[i] = data.archived.get(i).name;
    new AlertDialog.Builder(this).setTitle("Restore an archived activity")
        .setItems(names, new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            Task archived = data.archived.get(which);
            Tracker.restoreArchived(MainActivity.this, archived.id, applyListener());
          }
        }).show();
  }

  // ================================================================== History

  private void renderHistory() {
    // Streak card.
    LinearLayout streakCard = Ui.card(this);
    int streak = RoutineEngine.visibleStreak(data.history, TimeZone.getDefault(),
        System.currentTimeMillis());
    TextView streakTitle = Ui.text(this, streak > 0 ? streak + "-day streak" : "No streak yet",
        22, Ui.color(this, R.color.text_primary));
    Ui.bold(streakTitle);
    streakCard.addView(streakTitle);
    streakCard.addView(Ui.secondary(this, "Days with everything complete, counting back from "
        + "today."));
    content.addView(streakCard);

    // Range chips (default: Full history).
    HorizontalScrollView chipsScroll = new HorizontalScrollView(this);
    chipsScroll.setHorizontalScrollBarEnabled(false);
    LinearLayout chips = new LinearLayout(this);
    chips.setOrientation(LinearLayout.HORIZONTAL);
    String[][] ranges = { { "day", "Day" }, { "week", "Week" }, { "month", "Month" },
        { "full", "Full history" } };
    for (String[] range : ranges) {
      final String id = range[0];
      TextView chip = Ui.chip(this, range[1], id.equals(historyRange));
      chip.setContentDescription("History range: " + range[1]);
      chip.setOnClickListener(new View.OnClickListener() {
        @Override public void onClick(View v) {
          historyRange = id;
          expandedDay = -1L;
          renderTab();
        }
      });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
      lp.setMarginEnd(Ui.px(this, 6));
      chips.addView(chip, lp);
    }
    chipsScroll.addView(chips);
    LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(-1, -2);
    chipLp.bottomMargin = Ui.px(this, 12);
    content.addView(chipsScroll, chipLp);

    List<DailyRecord> rows = filteredHistory();
    if (rows.isEmpty()) {
      content.addView(Ui.secondary(this, "No recorded days yet in this range."));
      return;
    }
    // Recovery entry point on History as well (audit row 29).
    if (data.state.phase == Phase.USER_LEFT) {
      Button recover = Ui.primary(this, "Recover interrupted time");
      recover.setContentDescription("Recover time lost while the app was closed");
      recover.setOnClickListener(new View.OnClickListener() {
        @Override public void onClick(View v) { showRecoveryDialog(); }
      });
      LinearLayout.LayoutParams recLp = new LinearLayout.LayoutParams(-1, -2);
      recLp.bottomMargin = Ui.px(this, 12);
      content.addView(recover, recLp);
    }
    for (int i = rows.size() - 1; i >= 0; i--) {
      content.addView(historyRow(rows.get(i)));
    }
  }

  private List<DailyRecord> filteredHistory() {
    long now = System.currentTimeMillis();
    long cutoff = 0L;
    if ("day".equals(historyRange)) cutoff = now - 26L * 3_600_000L;
    else if ("week".equals(historyRange)) cutoff = now - 7L * 24L * 3_600_000L;
    else if ("month".equals(historyRange)) cutoff = now - 31L * 24L * 3_600_000L;
    List<DailyRecord> result = new ArrayList<DailyRecord>();
    for (DailyRecord row : data.history) {
      if (cutoff == 0L || row.dayStart >= cutoff) result.add(row);
    }
    return result;
  }

  private View historyRow(final DailyRecord row) {
    LinearLayout card = Ui.card(this);
    card.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        expandedDay = expandedDay == row.dayStart ? -1L : row.dayStart;
        renderTab();
      }
    });
    LinearLayout head = new LinearLayout(this);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);

    LinearLayout texts = new LinearLayout(this);
    texts.setOrientation(LinearLayout.VERTICAL);
    TextView date = Ui.body(this, formatDate(row.dayStart));
    date.setMaxLines(1);
    texts.addView(date, new LinearLayout.LayoutParams(-1, -2));
    long tracked = 0L;
    for (DayTask t : row.tasks) tracked += t.actualMs;
    texts.addView(Ui.caption(this, Fmt.hm(tracked) + " tracked · " + row.completionPercent
        + "% complete" + (row.userLeft ? " · had a gap" : "")));
    head.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
    TextView expand = Ui.secondary(this, expandedDay == row.dayStart ? "▾" : "▸");
    expand.setMinWidth(Ui.px(this, 32));
    expand.setGravity(Gravity.CENTER);
    head.addView(expand);
    card.addView(head);

    if (expandedDay == row.dayStart) {
      card.addView(Ui.divider(this));
      if (row.segments == null || row.segments.isEmpty()) {
        card.addView(Ui.caption(this, "Recorded before the timeline upgrade — totals only."));
      } else {
        for (int i = 0; i < row.segments.size(); i++) {
          card.addView(segmentRow(row, i));
        }
      }
    }
    return card;
  }

  private View segmentRow(final DailyRecord row, final int index) {
    final Segment segment = row.segments.get(index);
    LinearLayout line = new LinearLayout(this);
    line.setOrientation(LinearLayout.HORIZONTAL);
    line.setGravity(Gravity.CENTER_VERTICAL);
    line.setMinimumHeight(Ui.px(this, 48));
    LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(-1, -2);
    lineLp.topMargin = Ui.px(this, 6);
    line.setLayoutParams(lineLp);

    View dot = new View(this);
    Task task = segment.activityId == null ? null : data.schedule.find(segment.activityId);
    int color = task != null ? Ui.taskColor(this, task)
        : Ui.color(this, R.color.text_muted);
    dot.setBackground(Ui.circle(color));
    LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(Ui.px(this, 12), Ui.px(this, 12));
    dotLp.setMarginEnd(Ui.px(this, 10));
    line.addView(dot, dotLp);

    LinearLayout texts = new LinearLayout(this);
    texts.setOrientation(LinearLayout.VERTICAL);
    TextView label = Ui.body(this, task != null ? task.name : "Untracked time");
    label.setMaxLines(2);
    texts.addView(label, new LinearLayout.LayoutParams(-1, -2));
    texts.addView(Ui.caption(this, formatTime(segment.startMs) + " – " + formatTime(segment.endMs)
        + " · " + Fmt.hm(segment.lengthMs())));
    line.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

    line.setContentDescription("Edit segment " + (task != null ? task.name : "untracked"));
    line.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showSegmentActions(row, index); }
    });
    return line;
  }

  private void showSegmentActions(final DailyRecord row, final int index) {
    final Segment segment = row.segments.get(index);
    boolean isToday = !data.history.isEmpty()
        && data.history.get(data.history.size() - 1) == row
        && row.dayStart == data.state.dayStart;
    if (!isToday) {
      Task task = segment.activityId == null ? null : data.schedule.find(segment.activityId);
      new AlertDialog.Builder(this)
          .setTitle(formatTime(segment.startMs) + " – " + formatTime(segment.endMs))
          .setMessage((task != null ? task.name : "Untracked time") + " · "
              + Fmt.hm(segment.lengthMs()) + "\n\nOlder days are read-only records. "
              + "Editing is available for the current day.")
          .setPositiveButton("OK", null).show();
      return;
    }
    List<String> actions = new ArrayList<String>();
    actions.add("Change activity");
    actions.add("Split");
    actions.add("Delete (keep as untracked)");
    final String[] items = actions.toArray(new String[0]);
    new AlertDialog.Builder(this)
        .setTitle(formatTime(segment.startMs) + " – " + formatTime(segment.endMs))
        .setItems(items, new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            if (which == 0) showSegmentEditDialog(index);
            else if (which == 1) showSegmentSplitDialog(index);
            else {
              new AlertDialog.Builder(MainActivity.this)
                  .setTitle("Delete this segment?")
                  .setMessage("Its span stays in the record as untracked time — nothing is "
                      + "invented and nothing overlaps.")
                  .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d2, int w) {
                      Tracker.deleteSegment(MainActivity.this, index, applyListener());
                    }
                  }).setNegativeButton("Cancel", null).show();
            }
          }
        }).show();
  }

  private void showSegmentEditDialog(final int index) {
    final List<String> ids = new ArrayList<String>();
    final List<String> names = new ArrayList<String>();
    ids.add(""); // untracked
    names.add("Untracked time");
    for (Task task : data.schedule.tasks) {
      ids.add(task.id);
      names.add(task.name);
    }
    final android.widget.Spinner spinner = spinnerOf(names);
    new AlertDialog.Builder(this).setTitle("Change activity")
        .setView(dialogBody("This time will be re-attributed; the span itself does not move.",
            spinner))
        .setPositiveButton("Save", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            String id = ids.get(Math.max(0, spinner.getSelectedItemPosition()));
            Tracker.editSegment(MainActivity.this, index, id.isEmpty() ? null : id,
                applyListener());
          }
        }).setNegativeButton("Cancel", null).show();
  }

  private void showSegmentSplitDialog(final int index) {
    if (index >= data.state.segments.size()) return;
    Segment segment = data.state.segments.get(index);
    final long span = segment.lengthMs();
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Ui.px(this, 20);
    body.setPadding(pad, Ui.px(this, 8), pad, 0);
    body.addView(Ui.secondary(this, "Split at: " + formatTime(segment.startMs) + " – "
        + formatTime(segment.endMs)));
    final SeekBar seek = new SeekBar(this);
    seek.setMax((int) Math.max(1, span / 60_000L - 1));
    seek.setProgress(seek.getMax() / 2);
    body.addView(seek);
    final List<String> ids = new ArrayList<String>();
    final List<String> names = new ArrayList<String>();
    ids.add("");
    names.add("Untracked time");
    for (Task task : data.schedule.tasks) {
      ids.add(task.id);
      names.add(task.name);
    }
    final android.widget.Spinner left = spinnerOf(names);
    final android.widget.Spinner right = spinnerOf(names);
    body.addView(Ui.caption(this, "Left part"));
    body.addView(left);
    body.addView(Ui.caption(this, "Right part"));
    body.addView(right);
    new AlertDialog.Builder(this).setTitle("Split segment")
        .setView(body)
        .setPositiveButton("Split", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            long at = 0L;
            if (index < data.state.segments.size()) {
              at = data.state.segments.get(index).startMs
                  + Math.max(1, seek.getProgress()) * 60_000L;
            }
            String leftId = ids.get(Math.max(0, left.getSelectedItemPosition()));
            String rightId = ids.get(Math.max(0, right.getSelectedItemPosition()));
            Tracker.splitSegment(MainActivity.this, index, at,
                leftId.isEmpty() ? null : leftId, rightId.isEmpty() ? null : rightId,
                applyListener());
          }
        }).setNegativeButton("Cancel", null).show();
  }

  // ================================================================== Settings

  private void renderSettings() {
    content.addView(sectionTitle("Tracking"));

    // Day mode (both options work; this is the visible surface of the engine choice).
    LinearLayout modeCard = Ui.card(this);
    modeCard.addView(Ui.title(this, "Day mode"));
    modeCard.addView(Ui.secondary(this,
        data.settings.dayMode == RoutineEngine.MODE_FLEXIBLE_LOG
            ? "Flexible log — time stays on your current activity; targets never force a switch."
            : "Strict budget — budgets cap each activity's daily time; the app switches when "
                + "one runs out."));
    LinearLayout modeRow = new LinearLayout(this);
    modeRow.setOrientation(LinearLayout.HORIZONTAL);
    modeRow.setGravity(Gravity.CENTER_VERTICAL);
    modeRow.setPadding(0, Ui.px(this, 10), 0, 0);
    Button strict = Ui.tonal(this, "Strict budget");
    strict.setContentDescription("Switch to Strict budget mode");
    strict.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        Tracker.setDayMode(MainActivity.this, RoutineEngine.MODE_STRICT_BUDGET, applyListener());
      }
    });
    modeRow.addView(strict, new LinearLayout.LayoutParams(0, -2, 1f));
    Button flexible = Ui.tonal(this, "Flexible log");
    flexible.setContentDescription("Switch to Flexible log mode");
    LinearLayout.LayoutParams flexLp = new LinearLayout.LayoutParams(0, -2, 1f);
    flexLp.setMarginStart(Ui.px(this, 8));
    modeRow.addView(flexible, flexLp);
    flexible.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        Tracker.setDayMode(MainActivity.this, RoutineEngine.MODE_FLEXIBLE_LOG, applyListener());
      }
    });
    modeCard.addView(modeRow);
    content.addView(modeCard);

    content.addView(settingsRow("Day starts at", formatMinutes(data.settings.dayStartMinutes),
        "Choose when your tracking day begins.", new View.OnClickListener() {
      @Override public void onClick(View v) { showDayStartDialog(); }
    }));

    String firstActivity = data.settings.firstActivityId == null ? "First activity"
        : "First activity: " + nameOf(data.settings.firstActivityId);
    content.addView(settingsRow("First activity", "",
        "Which activity receives time first after install.",
        new View.OnClickListener() {
      @Override public void onClick(View v) { showFirstActivityDialog(); }
    }));

    content.addView(settingsRow("History retention", retentionLabel(),
        "How long recorded days are kept.", new View.OnClickListener() {
      @Override public void onClick(View v) { showRetentionDialog(); }
    }));

    content.addView(sectionTitle("Notifications and battery"));

    // Opt-in daily summary notification.
    final SharedPreferences prefs = getSharedPreferences("app_preferences", MODE_PRIVATE);
    final boolean notify = prefs.getBoolean("notify_daily", false);
    LinearLayout notifyCard = Ui.card(this);
    LinearLayout notifyRow = new LinearLayout(this);
    notifyRow.setOrientation(LinearLayout.HORIZONTAL);
    notifyRow.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout notifyTexts = new LinearLayout(this);
    notifyTexts.setOrientation(LinearLayout.VERTICAL);
    notifyTexts.addView(Ui.body(this, "Daily summary notification"), new LinearLayout.LayoutParams(-1, -2));
    notifyTexts.addView(Ui.caption(this, notify ? "On — posted when your day closes."
        : "Off — nothing is ever posted without this switch."), new LinearLayout.LayoutParams(-1, -2));
    notifyRow.addView(notifyTexts, new LinearLayout.LayoutParams(0, -2, 1f));
    final CheckBox toggle = new CheckBox(this);
    toggle.setChecked(notify);
    toggle.setContentDescription("Toggle the daily summary notification");
    toggle.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        boolean on = toggle.isChecked();
        if (on && android.os.Build.VERSION.SDK_INT >= 33
            && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
          requestPermissions(new String[] { "android.permission.POST_NOTIFICATIONS" }, 55);
        }
        prefs.edit().putBoolean("notify_daily", on).apply();
        toast(on ? "Daily summary notification on." : "Daily summary notification off.", true);
        renderTab();
      }
    });
    notifyRow.addView(toggle);
    notifyCard.addView(notifyRow);
    content.addView(notifyCard);

    content.addView(settingsRow("Battery optimization", "",
        "Android may defer background work; this opens the standard exemption screen.",
        new View.OnClickListener() {
      @Override public void onClick(View v) { showBatteryOptimizationPrompt(); }
    }));

    content.addView(sectionTitle("Timeline data"));
    content.addView(settingsRow("Export timeline (JSON)", "",
        "Full backup: schedule, settings, segments, history.", new View.OnClickListener() {
      @Override public void onClick(View v) { exportJson(); }
    }));
    content.addView(settingsRow("Export timeline (CSV)", "",
        "Spreadsheet-friendly segments: date, activity, start, end, minutes.",
        new View.OnClickListener() {
      @Override public void onClick(View v) { exportCsv(); }
    }));
    content.addView(settingsRow("Import timeline (JSON)", "",
        "Replaces the current record after verification.", new View.OnClickListener() {
      @Override public void onClick(View v) { importJson(); }
    }));

    content.addView(sectionTitle("About"));
    content.addView(settingsRow("Reset to defaults", "",
        "Restores the original schedule and clears today's customizations.",
        new View.OnClickListener() {
      @Override public void onClick(View v) {
        new AlertDialog.Builder(MainActivity.this).setTitle("Reset to defaults?")
            .setMessage("Your history is kept. The schedule returns to the original five "
                + "activities with default targets.")
            .setPositiveButton("Reset", new DialogInterface.OnClickListener() {
              @Override public void onClick(DialogInterface dialog, int which) {
                Tracker.restoreDefaults(MainActivity.this, applyListener());
              }
            }).setNegativeButton("Cancel", null).show();
      }
    }));
    content.addView(settingsRow("How the tracker works", "",
        "Timing, settlement, budgets and the timeline record.", new View.OnClickListener() {
      @Override public void onClick(View v) { showHelpDialog(); }
    }));
    content.addView(settingsRow("About 24H Tracker", "",
        "Version, storage, and design notes.", new View.OnClickListener() {
      @Override public void onClick(View v) { showAboutDialog(); }
    }));
    content.addView(settingsRow("Privacy policy", "",
        "This app has no network code and collects nothing.", new View.OnClickListener() {
      @Override public void onClick(View v) { showPrivacyDialog(); }
    }));
    TextView version = Ui.caption(this, "24H Activity Tracker 1.5 · local-only storage");
    LinearLayout.LayoutParams versionLp = new LinearLayout.LayoutParams(-1, -2);
    versionLp.topMargin = Ui.px(this, 16);
    content.addView(version, versionLp);
  }

  private View settingsRow(final String title, String value, String subtitle,
      View.OnClickListener click) {
    LinearLayout row = Ui.card(this);
    row.setClickable(true);
    row.setOnClickListener(click);
    row.setContentDescription(title);
    LinearLayout head = new LinearLayout(this);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    TextView titleView = Ui.body(this, title);
    titleView.setMaxLines(2);
    head.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1f));
    TextView valueView = Ui.secondary(this, value);
    valueView.setGravity(Gravity.END);
    head.addView(valueView, new LinearLayout.LayoutParams(-2, -2));
    row.addView(head);
    if (subtitle != null && !subtitle.isEmpty()) {
      TextView sub = Ui.caption(this, subtitle);
      LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(-1, -2);
      subLp.topMargin = Ui.px(this, 4);
      row.addView(sub, subLp);
    }
    return row;
  }

  private String nameOf(String id) {
    Task task = id == null ? null : data.schedule.find(id);
    return task == null ? "—" : task.name;
  }

  private String retentionLabel() {
    int days = data.settings.retentionDays;
    return days == 0 ? "Forever" : days + " days";
  }

  private void showDayStartDialog() {
    final int[] hour = { data.settings.dayStartMinutes / 60 };
    final int[] minute = { data.settings.dayStartMinutes % 60 };
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Ui.px(this, 20);
    body.setPadding(pad, Ui.px(this, 8), pad, 0);
    final TextView preview = Ui.text(this, formatMinutes(hour[0] * 60 + minute[0]), 28,
        Ui.color(this, R.color.text_primary));
    preview.setGravity(Gravity.CENTER);
    body.addView(preview);
    SeekBar hourSeek = new SeekBar(this);
    hourSeek.setMax(23);
    hourSeek.setProgress(hour[0]);
    hourSeek.setContentDescription("Hour of day start");
    body.addView(Ui.caption(this, "Hour"));
    body.addView(hourSeek);
    SeekBar minuteSeek = new SeekBar(this);
    minuteSeek.setMax(59);
    minuteSeek.setProgress(minute[0]);
    minuteSeek.setContentDescription("Minute of day start");
    body.addView(Ui.caption(this, "Minute"));
    body.addView(minuteSeek);
    SeekBar.OnSeekBarChangeListener listener = new SeekBar.OnSeekBarChangeListener() {
      @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
        if (seekBar.getContentDescription() != null
            && seekBar.getContentDescription().toString().startsWith("Hour")) hour[0] = progress;
        else minute[0] = progress;
        preview.setText(formatMinutes(hour[0] * 60 + minute[0]));
      }
      @Override public void onStartTrackingTouch(SeekBar seekBar) { }
      @Override public void onStopTrackingTouch(SeekBar seekBar) { }
    };
    hourSeek.setOnSeekBarChangeListener(listener);
    minuteSeek.setOnSeekBarChangeListener(listener);
    new AlertDialog.Builder(this).setTitle("Day start")
        .setView(body)
        .setPositiveButton("Save", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            Tracker.setDayStartMinutes(MainActivity.this, hour[0] * 60 + minute[0], applyListener());
          }
        }).setNegativeButton("Cancel", null).show();
  }

  private void showFirstActivityDialog() {
    final List<String> ids = new ArrayList<String>();
    final List<String> names = new ArrayList<String>();
    for (Task task : data.schedule.tasks) {
      if (task.id.equals(data.schedule.otherId)) continue;
      ids.add(task.id);
      names.add(task.name);
    }
    new AlertDialog.Builder(this).setTitle("First activity")
        .setItems(names.toArray(new String[0]), new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            Tracker.setFirstActivity(MainActivity.this, ids.get(which), applyListener());
          }
        }).show();
  }

  private void showRetentionDialog() {
    final String[] labels = { "30 days", "90 days", "365 days", "Forever" };
    final int[] values = { 30, 90, 365, 0 };
    new AlertDialog.Builder(this).setTitle("History retention")
        .setItems(labels, new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            Tracker.setRetentionDays(MainActivity.this, values[which], applyListener());
          }
        }).show();
  }

  private void showBatteryOptimizationPrompt() {
    new AlertDialog.Builder(this).setTitle("Battery optimization")
        .setMessage("Background refreshes may be deferred by Android or your launcher to save "
            + "battery. Countdowns stay accurate because they use timestamps. If you want "
            + "fresher rows, you can exempt this app from battery optimization.")
        .setNeutralButton("Open settings", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            try {
              Intent intent = new Intent(
                  android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
              intent.setData(Uri.parse("package:" + getPackageName()));
              startActivity(intent);
            } catch (Throwable t) {
              try {
                startActivity(new Intent(
                    android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
              } catch (Throwable ignored) {
                toast("Could not open the battery settings screen.", false);
              }
            }
          }
        }).setNegativeButton("Not now", null).show();
  }

  private void showPrivacyDialog() {
    new AlertDialog.Builder(this).setTitle("Privacy")
        .setMessage("This app has no network code and collects nothing: no analytics, no ads, "
            + "no subscriptions, no remote services. Your timeline is stored only on this "
            + "device (and in files you explicitly export).")
        .setPositiveButton("OK", null).show();
  }

  private void showHelpDialog() {
    new AlertDialog.Builder(this).setTitle("How the tracker works")
        .setMessage("Time is measured from timestamps, not ticks: the app settles missed time "
            + "exactly whenever it wakes.\n\n"
            + "Strict budget mode caps each activity at its daily target and switches when a "
            + "budget runs out. Flexible log mode keeps time on whatever you are doing.\n\n"
            + "The widget rows are tappable and share one record with the app. Gaps left by "
            + "lost device time appear as untracked time — recoverable, never invented.\n\n"
            + "Alarms fire only at real boundaries (task transitions, day start) plus a "
            + "15-minute safety refresh; the countdown itself needs no wake-ups.")
        .setPositiveButton("OK", null).show();
  }

  private void showAboutDialog() {
    new AlertDialog.Builder(this).setTitle("About 24H Tracker")
        .setMessage("Version 1.5 (schema 3 storage).\n\n"
            + "Everything is stored locally in one atomic JSON file with a rolling backup and "
            + "quarantine for damaged data. Export writes JSON or CSV to a location you choose.\n\n"
            + "Design notes and the full interaction audit live in the project documentation.")
        .setPositiveButton("OK", null).show();
  }

  // ------------------------------------------------------ export / import (SAF)

  private void exportJson() {
    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType("application/json");
    intent.putExtra(Intent.EXTRA_TITLE, "timeline-backup.json");
    try { startActivityForResult(intent, REQ_EXPORT_JSON); }
    catch (Throwable t) { toast("No document provider available.", false); }
  }

  private void exportCsv() {
    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType("text/csv");
    intent.putExtra(Intent.EXTRA_TITLE, "timeline.csv");
    try { startActivityForResult(intent, REQ_EXPORT_CSV); }
    catch (Throwable t) { toast("No document provider available.", false); }
  }

  private void importJson() {
    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    intent.setType("application/json");
    try { startActivityForResult(intent, REQ_IMPORT_JSON); }
    catch (Throwable t) { toast("No document provider available.", false); }
  }

  @Override protected void onActivityResult(int requestCode, int resultCode, Intent resultData) {
    super.onActivityResult(requestCode, resultCode, resultData);
    if (resultCode != RESULT_OK || resultData == null || resultData.getData() == null) return;
    final Uri uri = resultData.getData();
    if (requestCode == REQ_EXPORT_JSON) {
      writeUri(uri, RoutineCodec.encode(data), "Backup exported.");
    } else if (requestCode == REQ_EXPORT_CSV) {
      writeUri(uri, buildCsv(), "Timeline exported.");
    } else if (requestCode == REQ_IMPORT_JSON) {
      new AlertDialog.Builder(this).setTitle("Import timeline?")
          .setMessage("This replaces your current record. A backup of the current state is "
              + "kept automatically. Continue?")
          .setPositiveButton("Import", new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface dialog, int which) { readImport(uri); }
          }).setNegativeButton("Cancel", null).show();
    }
  }

  private void writeUri(final Uri uri, final String text, final String success) {
    Tracker.io(new Runnable() {
      @Override public void run() {
        try {
          OutputStream stream = getContentResolver().openOutputStream(uri);
          stream.write(text.getBytes("UTF-8"));
          stream.close();
          handler.post(new Runnable() {
            @Override public void run() { toast(success, true); }
          });
        } catch (Throwable t) {
          handler.post(new Runnable() {
            @Override public void run() { toast("Could not write the file.", false); }
          });
        }
      }
    });
  }

  private void readImport(final Uri uri) {
    Tracker.io(new Runnable() {
      @Override public void run() {
        try {
          InputStream stream = getContentResolver().openInputStream(uri);
          BufferedReader reader = new BufferedReader(new InputStreamReader(stream, "UTF-8"));
          StringBuilder text = new StringBuilder();
          String line;
          while ((line = reader.readLine()) != null) text.append(line).append('\n');
          reader.close();
          final Data imported = RoutineCodec.decode(text.toString());
          handler.post(new Runnable() {
            @Override public void run() {
              if (imported == null) {
                toast("That file is not a readable timeline backup.", false);
                return;
              }
              Tracker.replaceAll(MainActivity.this, imported, applyListener());
            }
          });
        } catch (Throwable t) {
          handler.post(new Runnable() {
            @Override public void run() { toast("Could not read the file.", false); }
          });
        }
      }
    });
  }

  private String buildCsv() {
    SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US);
    iso.setTimeZone(TimeZone.getDefault());
    StringBuilder csv = new StringBuilder("date,activity,start,end,minutes\n");
    for (DailyRecord row : data.history) {
      String day = formatDate(row.dayStart);
      if (row.segments == null) {
        for (DayTask t : row.tasks) {
          csv.append(csvCell(day)).append(',')
              .append(csvCell(t.name)).append(",,,").append(t.actualMs / 60_000L).append('\n');
        }
        continue;
      }
      for (Segment segment : row.segments) {
        Task task = segment.activityId == null ? null : data.schedule.find(segment.activityId);
        String name = task != null ? task.name
            : archivedName(segment.activityId);
        csv.append(csvCell(day)).append(',')
            .append(csvCell(name)).append(',')
            .append(csvCell(iso.format(new java.util.Date(segment.startMs)))).append(',')
            .append(csvCell(iso.format(new java.util.Date(segment.endMs)))).append(',')
            .append(segment.lengthMs() / 60_000L).append('\n');
      }
    }
    return csv.toString();
  }

  private String csvCell(String value) {
    String safe = value == null ? "" : value.replace("\"", "\"\"");
    return "\"" + safe + "\"";
  }

  /** Resolves names of archived tasks for historical records. */
  private String archivedName(String id) {
    if (id == null) return "Untracked";
    for (Task archived : data.archived) if (id.equals(archived.id)) return archived.name;
    return id;
  }

  // ------------------------------------------------------ onboarding

  private void showOnboardingIfNeeded() {
    if (data == null) return;
    SharedPreferences prefs = getSharedPreferences("app_preferences", MODE_PRIVATE);
    if (prefs.getBoolean("onboarding_done", false)) return;
    prefs.edit().putBoolean("onboarding_done", true).apply();
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Ui.px(this, 20);
    body.setPadding(pad, Ui.px(this, 8), pad, 0);
    body.addView(Ui.body(this, "Welcome. The widget and the app share one record; everything "
        + "runs locally and nothing leaves your phone."));
    body.addView(Ui.caption(this, "Your day has already started tracking — install time was "
        + "charged to the fallback activity so nothing is missing."));
    new AlertDialog.Builder(this).setTitle("24H Activity Tracker")
        .setView(body)
        .setPositiveButton("Start", null)
        .setNeutralButton("Choose day mode", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            tab = "settings";
            renderTab();
          }
        }).show();
  }

  // ------------------------------------------------------ recovery

  private void showRecoveryDialog() {
    final List<String> taskIds = new ArrayList<String>();
    final List<String> taskNames = new ArrayList<String>();
    for (Task task : data.schedule.tasks) {
      taskIds.add(task.id);
      taskNames.add(task.name);
    }
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    int pad = Ui.px(this, 20);
    body.setPadding(pad, Ui.px(this, 8), pad, 0);
    body.addView(Ui.secondary(this, "How many minutes were missed, and where should they go?"));

    LinearLayout minutesRow = new LinearLayout(this);
    minutesRow.setOrientation(LinearLayout.HORIZONTAL);
    minutesRow.setGravity(Gravity.CENTER_VERTICAL);
    minutesRow.addView(Ui.body(this, "Minutes"), new LinearLayout.LayoutParams(0, -2, 1f));
    final EditText missed = numericField("0");
    missed.setContentDescription("Missed minutes");
    minutesRow.addView(missed, new LinearLayout.LayoutParams(Ui.px(this, 72), -2));
    LinearLayout.LayoutParams minutesLp = new LinearLayout.LayoutParams(-1, -2);
    minutesLp.topMargin = Ui.px(this, 8);
    body.addView(minutesRow, minutesLp);

    body.addView(Ui.caption(this, "Target activity"));
    final android.widget.Spinner target = spinnerOf(taskNames);
    body.addView(target);

    body.addView(Ui.caption(this, "Take time from (donors)"));
    final List<CheckBox> donorChecks = new ArrayList<CheckBox>();
    for (String name : taskNames) {
      CheckBox check = new CheckBox(this);
      check.setText(name);
      donorChecks.add(check);
      body.addView(check);
    }

    final TextView preview = Ui.caption(this, "");
    body.addView(preview);

    final android.app.AlertDialog dialog = new AlertDialog.Builder(this)
        .setTitle("Recover missed time")
        .setView(body)
        .setPositiveButton("Recover", null)
        .setNegativeButton("Cancel", null)
        .create();
    dialog.setOnShowListener(new DialogInterface.OnShowListener() {
      @Override public void onShow(DialogInterface ignored) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
          @Override public void onClick(View v) {
            int index = target.getSelectedItemPosition();
            if (index < 0 || index >= taskIds.size()) return;
            List<String> donors = new ArrayList<String>();
            for (int i = 0; i < donorChecks.size(); i++) {
              if (donorChecks.get(i).isChecked()) donors.add(taskIds.get(i));
            }
            Tracker.recover(MainActivity.this, taskIds.get(index),
                parseInt(missed.getText().toString(), 0), donors, new Tracker.Listener() {
              @Override public void onData(final Tracker.SyncOutcome outcome) {
                handler.post(new Runnable() {
                  @Override public void run() {
                    if (outcome != null && outcome.operation != null && !outcome.operation.ok) {
                      data = outcome.data;
                      preview.setText(outcome.operation.message);
                      preview.setTextColor(Ui.color(MainActivity.this, R.color.danger));
                      return;
                    }
                    dialog.dismiss();
                    applyListener().onData(outcome);
                  }
                });
              }
            });
          }
        });
      }
    });
    dialog.show();
  }

  // ------------------------------------------------------ formatting

  private String formatDate(long millis) {
    SimpleDateFormat format = new SimpleDateFormat("EEE, MMM d, yyyy", Locale.getDefault());
    return format.format(new java.util.Date(millis));
  }

  private String formatTime(long millis) {
    SimpleDateFormat format = new SimpleDateFormat("HH:mm", Locale.getDefault());
    return format.format(new java.util.Date(millis));
  }

  private String formatMinutes(int minutes) {
    return String.format(Locale.US, "%02d:%02d", minutes / 60, minutes % 60);
  }
}
