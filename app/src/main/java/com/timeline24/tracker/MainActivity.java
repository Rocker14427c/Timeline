package com.timeline24.tracker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RemoteViews;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.DailyRecord;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.DayTask;
import com.timeline24.tracker.core.RoutineEngine.Operation;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Preset;
import com.timeline24.tracker.core.RoutineEngine.Task;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Polished, offline companion UI for the live widget and customizable daily routine. */
public class MainActivity extends Activity {
  private static final int BG = 0xFF111720;
  private static final int SURFACE = 0xFF1B2431;
  private static final int SURFACE_RAISED = 0xFF222D3D;
  private static final int ACCENT = 0xFFF5B942;
  private static final int PRIMARY = 0xFFF1F5F9;
  private static final int SECONDARY = 0xFF9AA8BC;
  private static final int MUTED = 0xFF65738A;
  private static final int GOOD = 0xFF65D39A;
  private static final int DANGER = 0xFFF0787F;
  private static final String[] ICON_LABELS = { "Footprints", "Book", "Meal", "Moon", "Dots" };
  private static final String[] ICON_GLYPHS = { "👣", "📖", "🍽", "☾", "•••" };

  private final Handler handler = new Handler(Looper.getMainLooper());
  private final ArrayList<ProgressBar> homeBars = new ArrayList<ProgressBar>();
  private final ArrayList<TextView> homeUsed = new ArrayList<TextView>();
  private final ArrayList<TextView> homeStates = new ArrayList<TextView>();
  private final ArrayList<String> homeBarIds = new ArrayList<String>();
  private FrameLayout screenHost;
  private LinearLayout navigation;
  private int selectedTab;
  private Data data;
  private TextView liveTask;
  private TextView liveCountdown;
  private TextView todaySummary;
  private TextView liveHint;
  private ProgressBar liveProgressBar;
  private boolean resumed;

  private final Runnable ticker = new Runnable() {
    @Override public void run() {
      if (!resumed || data == null) return;
      long now = System.currentTimeMillis();
      long untilMidnight = data.state.nextMidnight - now;
      if (untilMidnight <= 0L) {
        refresh(true);
        return;
      }
      long delay = Math.min(60_000L, untilMidnight);
      if (data.state.phase == Phase.TRACKING) {
        long left = RoutineEngine.liveRemainingMs(data, now);
        if (left <= 0L) {
          refresh(true);
          return;
        }
        delay = Math.min(delay, left);
      }
      if (selectedTab != 0) {
        // Keep history/customization in sync at midnight and at task transitions without
        // polling the UI every second while it is not visible.
        handler.postDelayed(this, Math.max(1_000L, delay));
        return;
      }
      if (data.state.phase == Phase.TRACKING || data.state.phase == Phase.WAITING) {
        updateLiveReadout();
        handler.postDelayed(this, 1_000L);
      } else {
        // User Left and completed states are static until their next local-day reset.
        handler.postDelayed(this, Math.max(1_000L, delay));
      }
    }
  };

  @Override protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    getWindow().setStatusBarColor(BG);
    getWindow().setNavigationBarColor(BG);
    buildShell();
    selectedTab = savedInstanceState == null ? 0 : savedInstanceState.getInt("tab", 0);
    refresh(false);
    showOnboardingIfNeeded();
  }

  @Override protected void onSaveInstanceState(Bundle out) {
    out.putInt("tab", selectedTab);
    super.onSaveInstanceState(out);
  }

  @Override protected void onResume() {
    super.onResume(); resumed = true; refresh(false);
    handler.removeCallbacks(ticker); handler.post(ticker);
  }

  @Override protected void onPause() {
    resumed = false; handler.removeCallbacks(ticker);
    super.onPause();
  }

  private void buildShell() {
    LinearLayout shell = new LinearLayout(this);
    shell.setOrientation(LinearLayout.VERTICAL);
    shell.setBackgroundColor(BG);
    screenHost = new FrameLayout(this);
    shell.addView(screenHost, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
    navigation = new LinearLayout(this);
    navigation.setGravity(Gravity.CENTER_VERTICAL);
    navigation.setPadding(dp(8), dp(7), dp(8), dp(7));
    navigation.setBackgroundColor(0xFF151C26);
    shell.addView(navigation, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, dp(64)));
    setContentView(shell);
    buildNavigation();
  }

  private void buildNavigation() {
    navigation.removeAllViews();
    final String[] labels = { "Today", "Customize", "History", "Settings" };
    for (int i = 0; i < labels.length; i++) {
      final int index = i;
      TextView item = new TextView(this);
      item.setText(labels[i]); item.setGravity(Gravity.CENTER);
      item.setTextSize(11); item.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
      item.setTextColor(selectedTab == i ? ACCENT : SECONDARY);
      item.setBackground(shape(selectedTab == i ? 0x202A3545 : 0x00000000, 16));
      item.setPadding(dp(4), dp(11), dp(4), dp(11));
      navigation.addView(item, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
      item.setOnClickListener(new View.OnClickListener() {
        @Override public void onClick(View view) { selectedTab = index; refresh(false); }
      });
    }
  }

  private void refresh(boolean fromDeadline) {
    Tracker.syncAndRender(this, false, new Tracker.Listener() {
      @Override public void onData(final Tracker.SyncOutcome outcome) {
        handler.post(new Runnable() {
          @Override public void run() {
            data = outcome.data;
            renderTab();
            buildNavigation();
            if (outcome.quarantined) showQuarantineNotice();
            if (resumed) {
              handler.removeCallbacks(ticker);
              handler.postDelayed(ticker, 1_000L);
            }
          }
        });
      }
    });
  }

  private void showQuarantineNotice() {
    if (getSharedPreferences("app_preferences", MODE_PRIVATE)
        .getBoolean("quarantine_notice_shown", false)) return;
    getSharedPreferences("app_preferences", MODE_PRIVATE).edit()
        .putBoolean("quarantine_notice_shown", true).apply();
    new AlertDialog.Builder(this).setTitle("Some saved data could not be read")
        .setMessage("A damaged tracker record was kept safe in the app's private files "
            + "(quarantined) instead of being overwritten. Your most recent readable record "
            + "is in use. If something looks wrong, export a backup from Settings and contact "
            + "support with the quarantined file.")
        .setPositiveButton("Got it", null).show();
  }

  private void renderTab() {
    if (data == null || screenHost == null) return;
    homeBars.clear(); homeUsed.clear(); homeStates.clear(); homeBarIds.clear();
    liveTask = null; liveCountdown = null; todaySummary = null; liveHint = null; liveProgressBar = null;
    screenHost.removeAllViews();
    ScrollView scroll = new ScrollView(this);
    scroll.setFillViewport(false); scroll.setClipToPadding(false);
    LinearLayout content = new LinearLayout(this);
    content.setOrientation(LinearLayout.VERTICAL);
    content.setPadding(dp(20), dp(22), dp(20), dp(28));
    scroll.addView(content);
    screenHost.addView(scroll, new FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    if (selectedTab == 0) renderHome(content);
    else if (selectedTab == 1) renderCustomize(content);
    else if (selectedTab == 2) renderHistory(content);
    else renderSettings(content);
  }

  // ---------------------------------------------------------------- Today

  private void renderHome(LinearLayout root) {
    TextView eyebrow = text("YOUR DAY, IN VIEW", 10, MUTED, true);
    eyebrow.setLetterSpacing(0.14f); root.addView(eyebrow);
    TextView title = text("A plan that moves with you", 22, PRIMARY, true);
    LinearLayout.LayoutParams titleLp = wrap(); titleLp.topMargin = dp(6); root.addView(title, titleLp);
    TextView subtitle = text("A flexible 24-hour routine, kept in sync with your widget.", 13, SECONDARY, false);
    LinearLayout.LayoutParams subLp = wrap(); subLp.topMargin = dp(5); root.addView(subtitle, subLp);

    addGap(root, 18);
    LinearLayout liveCard = card(); liveCard.setPadding(dp(18), dp(16), dp(18), dp(16)); root.addView(liveCard, matchWrap());
    TextView nowLabel = text("NOW TRACKING", 10, MUTED, true); nowLabel.setLetterSpacing(0.12f); liveCard.addView(nowLabel);
    LinearLayout liveLine = new LinearLayout(this); liveLine.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout.LayoutParams liveLineLp = matchWrap(); liveLineLp.topMargin = dp(11); liveCard.addView(liveLine, liveLineLp);
    TextView icon = text(activeGlyph(), 23, PRIMARY, false);
    liveLine.addView(icon, new LinearLayout.LayoutParams(dp(38), dp(38)));
    LinearLayout titleBlock = new LinearLayout(this); titleBlock.setOrientation(LinearLayout.VERTICAL);
    liveLine.addView(titleBlock, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    liveTask = text(activeName(), 18, PRIMARY, true); titleBlock.addView(liveTask);
    liveHint = text(statusHint(), 11, SECONDARY, false);
    LinearLayout.LayoutParams hintLp = wrap(); hintLp.topMargin = dp(2); titleBlock.addView(liveHint, hintLp);
    liveCountdown = text(activeCountdown(), 19, ACCENT, true);
    liveCountdown.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
    liveLine.addView(liveCountdown, new LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    TextView timeCaption = text(countdownCaption(), 10, SECONDARY, false);
    timeCaption.setGravity(Gravity.RIGHT);
    LinearLayout.LayoutParams captionLp = matchWrap(); captionLp.topMargin = dp(2); liveCard.addView(timeCaption, captionLp);

    ProgressBar activeBar = horizontalBar();
    activeBar.setMax(1000); activeBar.setProgress(activeProgress());
    activeBar.setProgressTintList(ColorStateList.valueOf(activeColor()));
    liveProgressBar = activeBar;
    LinearLayout.LayoutParams activeBarLp = matchWrap(); activeBarLp.topMargin = dp(14); liveCard.addView(activeBar, activeBarLp);

    LinearLayout statLine = new LinearLayout(this); statLine.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout.LayoutParams statLineLp = matchWrap(); statLineLp.topMargin = dp(9); liveCard.addView(statLine, statLineLp);
    TextView statLabel = text("TODAY'S TRACKED TIME", 9, MUTED, true); statLabel.setLetterSpacing(0.09f);
    statLine.addView(statLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    todaySummary = text(todaySummary(), 11, SECONDARY, true); statLine.addView(todaySummary);

    if (data.state.phase == Phase.USER_LEFT) {
      TextView recovery = action("Recover missed time", DANGER);
      LinearLayout.LayoutParams rlp = matchWrap(); rlp.topMargin = dp(12); liveCard.addView(recovery, rlp);
      recovery.setOnClickListener(new View.OnClickListener() {
        @Override public void onClick(View view) { showRecoveryDialog(); }
      });
    }

    addGap(root, 16);
    LinearLayout widgetHeading = new LinearLayout(this); widgetHeading.setGravity(Gravity.CENTER_VERTICAL);
    root.addView(widgetHeading, matchWrap());
    TextView widgetLabel = text("HOME SCREEN WIDGET", 10, MUTED, true); widgetLabel.setLetterSpacing(0.12f);
    widgetHeading.addView(widgetLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    TextView widgetNote = text("LIVE PREVIEW", 9, ACCENT, true); widgetHeading.addView(widgetNote);
    FrameLayout widgetFrame = new FrameLayout(this);
    LinearLayout.LayoutParams widgetLp = matchWrap(); widgetLp.topMargin = dp(8); root.addView(widgetFrame, widgetLp);
    renderWidgetPreview(widgetFrame);

    addGap(root, 18);
    addSectionHeader(root, "Your tasks", "Tap a task to switch while tracking.");
    for (Task task : data.schedule.tasks) addHomeTask(root, task);
    TextView customize = action("Customize your schedule", 0xFF2A3545);
    LinearLayout.LayoutParams customLp = matchWrap(); customLp.topMargin = dp(10); root.addView(customize, customLp);
    customize.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View view) { selectedTab = 1; refresh(false); }
    });
  }

  private void renderWidgetPreview(FrameLayout host) {
    try {
      RemoteViews remote = WidgetRenderer.build(this, data, true);
      View rendered = remote.apply(this, host);
      host.removeAllViews(); host.addView(rendered, new FrameLayout.LayoutParams(
          FrameLayout.LayoutParams.MATCH_PARENT, dp(360)));
      LinearLayout rowHost = findHost((ViewGroup) rendered);
      if (rowHost != null) {
        for (final Task task : data.schedule.tasks) {
          View row = WidgetService.buildRow(this, data, task).apply(this, rowHost);
          rowHost.addView(row);
          // Audit row 5: preview rows switch the active activity exactly like the widget.
          row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
              if (data == null || data.state.phase != Phase.TRACKING
                  || RoutineEngine.isComplete(data, task.id)) return;
              Tracker.onSelect(MainActivity.this, task.id, applyListener());
            }
          });
        }
      }
    } catch (Throwable t) {
      TextView fallback = text("Widget preview is unavailable right now.", 12, SECONDARY, false);
      host.removeAllViews(); host.addView(fallback);
    }
  }

  private LinearLayout findHost(ViewGroup parent) {
    for (int i = 0; i < parent.getChildCount(); i++) {
      View child = parent.getChildAt(i);
      if (child.getId() == R.id.preview_row_host && child instanceof LinearLayout) return (LinearLayout) child;
      if (child instanceof ViewGroup) {
        LinearLayout found = findHost((ViewGroup) child); if (found != null) return found;
      }
    }
    return null;
  }

  private void addHomeTask(LinearLayout root, final Task task) {
    LinearLayout row = card(); row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(dp(14), dp(11), dp(14), dp(10));
    LinearLayout.LayoutParams lp = matchWrap(); lp.topMargin = dp(7); root.addView(row, lp);
    TextView glyph = text(glyph(task.icon), 19, PRIMARY, false);
    row.addView(glyph, new LinearLayout.LayoutParams(dp(34), dp(30)));
    LinearLayout details = new LinearLayout(this); details.setOrientation(LinearLayout.VERTICAL);
    row.addView(details, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    LinearLayout labelLine = new LinearLayout(this); labelLine.setGravity(Gravity.CENTER_VERTICAL);
    details.addView(labelLine, matchWrap());
    TextView name = text(task.name, 13, RoutineEngine.isActive(data, task.id) ? activeColor(task) : PRIMARY, true);
    labelLine.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    String right = Fmt.used(liveConsumed(task.id), task.durationMinutes * RoutineEngine.MINUTE_MS);
    TextView allocation = text(right, 10, SECONDARY, false); labelLine.addView(allocation);
    homeUsed.add(allocation);
    ProgressBar bar = horizontalBar(); bar.setMax(1000); bar.setProgress(liveProgress(task.id));
    bar.setProgressTintList(ColorStateList.valueOf(activeColor(task)));
    LinearLayout.LayoutParams barLp = matchWrap(); barLp.topMargin = dp(7); details.addView(bar, barLp);
    homeBars.add(bar); homeBarIds.add(task.id);
    TextView stateLabel = text(taskState(task), 9, MUTED, false);
    LinearLayout.LayoutParams stateLp = wrap(); stateLp.topMargin = dp(4); details.addView(stateLabel, stateLp);
    homeStates.add(stateLabel);
    row.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View view) {
        if (data.state.phase != Phase.TRACKING || RoutineEngine.isComplete(data, task.id)) return;
        Tracker.onSelect(MainActivity.this, task.id, applyListener());
      }
    });
  }

  // ---------------------------------------------------------------- Customize

  private void renderCustomize(LinearLayout root) {
    addSectionHeader(root, "Customize your day", "The original v1.2 schedule is always one tap away.");
    LinearLayout budget = card(); budget.setPadding(dp(16), dp(14), dp(16), dp(14));
    LinearLayout.LayoutParams budgetLp = matchWrap(); budgetLp.topMargin = dp(14); root.addView(budget, budgetLp);
    LinearLayout budgetLine = new LinearLayout(this); budgetLine.setGravity(Gravity.CENTER_VERTICAL); budget.addView(budgetLine, matchWrap());
    TextView budgetTitle = text("Daily allocation", 13, PRIMARY, true);
    budgetLine.addView(budgetTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    TextView total = text("24 h · " + RoutineEngine.totalPlannedMinutes(data) + "/1,440 min", 11, ACCENT, true);
    budgetLine.addView(total);
    TextView explanation = text("Edits borrow from unelapsed time only. Completed time and the current timer are preserved.", 11, SECONDARY, false);
    LinearLayout.LayoutParams explanationLp = matchWrap(); explanationLp.topMargin = dp(7); budget.addView(explanation, explanationLp);

    for (int i = 0; i < data.schedule.tasks.size(); i++) addEditorTask(root, data.schedule.tasks.get(i), i);
    addGap(root, 14);
    TextView add = action("＋  Add task", ACCENT); add.setTextColor(0xFF202630);
    root.addView(add, matchWrap()); add.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View view) { showTaskEditor(null); }
    });
    LinearLayout presetRow = new LinearLayout(this); presetRow.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout.LayoutParams presetLp = matchWrap(); presetLp.topMargin = dp(9); root.addView(presetRow, presetLp);
    TextView save = action("Save preset", SURFACE_RAISED);
    TextView load = action("Load preset", SURFACE_RAISED);
    presetRow.addView(save, new LinearLayout.LayoutParams(0, dp(44), 1f));
    LinearLayout.LayoutParams loadLp = new LinearLayout.LayoutParams(0, dp(44), 1f); loadLp.leftMargin = dp(8);
    presetRow.addView(load, loadLp);
    save.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showSavePresetDialog(); } });
    load.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showLoadPresetDialog(); } });
    TextView defaults = action("Restore v1.2 defaults", 0x2AF5B942);
    LinearLayout.LayoutParams defLp = matchWrap(); defLp.topMargin = dp(9); root.addView(defaults, defLp);
    defaults.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { confirmRestoreDefaults(); } });
    TextView note = text("Restore changes the schedule, not your saved 14-day history or custom presets.", 10, MUTED, false);
    LinearLayout.LayoutParams noteLp = wrap(); noteLp.topMargin = dp(8); root.addView(note, noteLp);
  }

  private void addEditorTask(LinearLayout root, final Task task, final int index) {
    LinearLayout item = card(); item.setOrientation(LinearLayout.HORIZONTAL); item.setGravity(Gravity.CENTER_VERTICAL);
    item.setPadding(dp(13), dp(10), dp(8), dp(10));
    LinearLayout.LayoutParams itemLp = matchWrap(); itemLp.topMargin = dp(8); root.addView(item, itemLp);
    TextView icon = text(glyph(task.icon), 20, PRIMARY, false); item.addView(icon, new LinearLayout.LayoutParams(dp(35), dp(34)));
    LinearLayout details = new LinearLayout(this); details.setOrientation(LinearLayout.VERTICAL);
    item.addView(details, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    LinearLayout heading = new LinearLayout(this); heading.setGravity(Gravity.CENTER_VERTICAL); details.addView(heading, matchWrap());
    TextView name = text(task.name, 13, PRIMARY, true); heading.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    TextView dur = text(Fmt.hm(task.durationMinutes * RoutineEngine.MINUTE_MS), 11, activeColor(task), true); heading.addView(dur);
    TextView sub = text(task.isSplit() ? task.partsMinutes.length + " parts · " + task.intervalMinutes + "m Other intervals"
        : taskState(task), 10, SECONDARY, false);
    LinearLayout.LayoutParams subLp = wrap(); subLp.topMargin = dp(3); details.addView(sub, subLp);
    item.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showTaskEditor(task.id); } });

    LinearLayout arrows = new LinearLayout(this); arrows.setOrientation(LinearLayout.VERTICAL); arrows.setGravity(Gravity.CENTER);
    item.addView(arrows, new LinearLayout.LayoutParams(dp(42), LinearLayout.LayoutParams.WRAP_CONTENT));
    TextView up = smallAction("↑", index == 0 ? 0xFF354052 : SURFACE_RAISED);
    TextView down = smallAction("↓", index == data.schedule.tasks.size() - 1 ? 0xFF354052 : SURFACE_RAISED);
    arrows.addView(up, new LinearLayout.LayoutParams(dp(34), dp(26)));
    LinearLayout.LayoutParams downLp = new LinearLayout.LayoutParams(dp(34), dp(26)); downLp.topMargin = dp(3); arrows.addView(down, downLp);
    up.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Tracker.reorderTask(MainActivity.this, task.id, -1, applyListener()); } });
    down.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Tracker.reorderTask(MainActivity.this, task.id, 1, applyListener()); } });
  }

  private void showTaskEditor(final String taskId) {
    final boolean adding = taskId == null;
    final Task old = adding ? null : data.schedule.find(taskId);
    if (!adding && old == null) return;
    final LinearLayout form = form();
    final EditText name = editText(old == null ? "" : old.name, "Name");
    form.addView(name, matchWrap());
    addGap(form, 10);
    TextView iconLabel = text("ICON", 9, MUTED, true); form.addView(iconLabel);
    final Spinner iconSpinner = spinner(ICON_LABELS);
    iconSpinner.setSelection(old == null ? RoutineEngine.ICON_STUDY : Math.max(0, Math.min(4, old.icon)));
    LinearLayout.LayoutParams iconLp = matchWrap(); iconLp.topMargin = dp(5); form.addView(iconSpinner, iconLp);
    addGap(form, 10);
    TextView durationLabel = text("DAILY ALLOCATION", 9, MUTED, true); form.addView(durationLabel);
    LinearLayout durationRow = new LinearLayout(this); durationRow.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout.LayoutParams durationRowLp = matchWrap(); durationRowLp.topMargin = dp(5); form.addView(durationRow, durationRowLp);
    final EditText hours = numberEdit(old == null ? 0 : old.durationMinutes / 60, "Hours");
    final EditText minutes = numberEdit(old == null ? 30 : old.durationMinutes % 60, "Minutes");
    durationRow.addView(hours, new LinearLayout.LayoutParams(0, dp(48), 1f));
    LinearLayout.LayoutParams minuteLp = new LinearLayout.LayoutParams(0, dp(48), 1f); minuteLp.leftMargin = dp(8);
    durationRow.addView(minutes, minuteLp);
    TextView donorLabel = text(adding ? "TIME FROM" : "TIME COUNTERPARTY", 9, MUTED, true);
    LinearLayout.LayoutParams donorTitleLp = wrap(); donorTitleLp.topMargin = dp(10); form.addView(donorLabel, donorTitleLp);
    final ArrayList<String> donorIds = new ArrayList<String>();
    final ArrayList<String> donorNames = new ArrayList<String>();
    for (Task candidate : data.schedule.tasks) if (old == null || !candidate.id.equals(old.id)) {
      donorIds.add(candidate.id);
      int available = RoutineEngine.availableMinutes(data, candidate.id);
      donorNames.add(candidate.name + " · " + Fmt.hm(available * RoutineEngine.MINUTE_MS) + " available");
    }
    final Spinner donorSpinner = new Spinner(this);
    ArrayAdapter<String> donorAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, donorNames);
    donorAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); donorSpinner.setAdapter(donorAdapter);
    String preferred = old == null ? data.schedule.otherId
        : old.id.equals(data.schedule.otherId) ? firstNonOtherId(old.id) : data.schedule.otherId;
    int selected = donorIds.indexOf(preferred); if (selected < 0) selected = 0;
    if (!donorIds.isEmpty()) donorSpinner.setSelection(selected);
    LinearLayout.LayoutParams donorLp = matchWrap(); donorLp.topMargin = dp(5); form.addView(donorSpinner, donorLp);
    final TextView preview = text("", 11, SECONDARY, false);
    LinearLayout.LayoutParams previewLp = matchWrap(); previewLp.topMargin = dp(10); form.addView(preview, previewLp);
    if (!adding) {
      TextView elapsed = text("Elapsed " + Fmt.hm(data.state.consumed(old.id)) + " · remaining "
          + Fmt.hm(RoutineEngine.remainingMs(data, old.id)), 10, MUTED, false);
      LinearLayout.LayoutParams elapsedLp = wrap(); elapsedLp.topMargin = dp(6); form.addView(elapsed, elapsedLp);
      LinearLayout tools = new LinearLayout(this); tools.setGravity(Gravity.CENTER_VERTICAL);
      LinearLayout.LayoutParams toolsLp = matchWrap(); toolsLp.topMargin = dp(12); form.addView(tools, toolsLp);
      TextView split = smallAction("Split", SURFACE_RAISED);
      TextView duplicate = smallAction("Duplicate", SURFACE_RAISED);
      TextView delete = smallAction(old.id.equals(data.schedule.otherId) ? "Protected" : "Delete", 0xFF3B2730);
      tools.addView(split, new LinearLayout.LayoutParams(0, dp(38), 1f));
      LinearLayout.LayoutParams dupLp = new LinearLayout.LayoutParams(0, dp(38), 1f); dupLp.leftMargin = dp(6); tools.addView(duplicate, dupLp);
      LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(0, dp(38), 1f); delLp.leftMargin = dp(6); tools.addView(delete, delLp);
      split.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showSplitDialog(old.id); } });
      duplicate.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Tracker.duplicateTask(MainActivity.this, old.id, applyListener()); } });
      delete.setEnabled(!old.id.equals(data.schedule.otherId));
      delete.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showDeleteDialog(old.id); } });
    }

    final AlertDialog dialog = new AlertDialog.Builder(this)
        .setTitle(adding ? "Add a task" : "Edit task")
        .setView(form)
        .setNegativeButton("Cancel", null)
        .setPositiveButton(adding ? "Add task" : "Save changes", null)
        .create();
    TextWatcher watcher = new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) { updateDurationPreview(preview, old, hours, minutes, donorSpinner, donorIds); }
      @Override public void afterTextChanged(Editable s) { }
    };
    hours.addTextChangedListener(watcher); minutes.addTextChangedListener(watcher);
    donorSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
      @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
        updateDurationPreview(preview, old, hours, minutes, donorSpinner, donorIds);
      }
      @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
    });
    dialog.setOnShowListener(new DialogInterface.OnShowListener() {
      @Override public void onShow(DialogInterface ignored) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
          @Override public void onClick(View view) {
            int duration = parsedDuration(hours, minutes);
            int icon = iconSpinner.getSelectedItemPosition();
            String donor = donorIds.isEmpty() ? data.schedule.otherId : donorIds.get(Math.max(0, donorSpinner.getSelectedItemPosition()));
            dialog.dismiss();
            if (adding) Tracker.addTask(MainActivity.this, name.getText().toString(), icon, duration, donor, applyListener());
            else Tracker.editTask(MainActivity.this, old.id, name.getText().toString(), icon, duration, donor, applyListener());
          }
        });
      }
    });
    dialog.show();
    updateDurationPreview(preview, old, hours, minutes, donorSpinner, donorIds);
  }

  private void updateDurationPreview(TextView preview, Task old, EditText hours, EditText minutes,
      Spinner donorSpinner, List<String> donorIds) {
    int next = parsedDuration(hours, minutes);
    int before = old == null ? 0 : old.durationMinutes;
    int delta = next - before;
    String taskName = old == null ? "New task" : old.name;
    int donorIndex = donorIds.isEmpty() ? -1
        : Math.max(0, Math.min(donorSpinner.getSelectedItemPosition(), donorIds.size() - 1));
    String donorId = donorIndex < 0 ? data.schedule.otherId : donorIds.get(donorIndex);
    Task donorTask = data.schedule.find(donorId);
    String donor = donorTask == null ? "Other" : donorTask.name;
    if (delta < 0 && donorTask != null && RoutineEngine.isComplete(data, donorId)) {
      preview.setText(donor + " is already complete. Choose an unfinished task to receive the returned time.");
      preview.setTextColor(DANGER); return;
    }
    if (delta > 0) {
      int available = RoutineEngine.availableMinutes(data, donorId);
      preview.setText(taskName + " +" + delta + " min  ·  " + donor + " −" + delta + " min"
          + (available < delta ? "  (only " + available + " min available)" : ""));
      preview.setTextColor(available < delta ? DANGER : ACCENT);
    } else if (delta < 0) {
      preview.setText(taskName + " −" + (-delta) + " min  ·  " + donor + " +" + (-delta) + " min");
      preview.setTextColor(SECONDARY);
    } else {
      preview.setText("No time changes · the daily total remains 1,440 minutes."); preview.setTextColor(SECONDARY);
    }
  }

  private void showSplitDialog(final String taskId) {
    final Task task = data.schedule.find(taskId);
    if (task == null || task.id.equals(data.schedule.otherId)) {
      Toast.makeText(this, "Other is reserved for split intervals.", Toast.LENGTH_SHORT).show(); return;
    }
    if (task.durationMinutes < 2) { Toast.makeText(this, "This task needs at least two minutes to split.", Toast.LENGTH_SHORT).show(); return; }
    LinearLayout form = form();
    TextView help = text("Enter the active minutes for each part. They must total " + task.durationMinutes + " minutes.", 12, SECONDARY, false);
    form.addView(help, matchWrap());
    EditText parts = editText(join(task.partsMinutes.length > 1 ? task.partsMinutes
        : new int[] { Math.max(1, task.durationMinutes / 2), Math.max(1, task.durationMinutes - Math.max(1, task.durationMinutes / 2)) }), "Part minutes, e.g. 10, 10, 10");
    LinearLayout.LayoutParams partsLp = matchWrap(); partsLp.topMargin = dp(10); form.addView(parts, partsLp);
    LinearLayout intervalRow = new LinearLayout(this); intervalRow.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout.LayoutParams intervalLp = matchWrap(); intervalLp.topMargin = dp(10); form.addView(intervalRow, intervalLp);
    TextView intervalLabel = text("Other interval (min)", 11, SECONDARY, false);
    intervalRow.addView(intervalLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    final EditText interval = numberEdit(task.isSplit() ? task.intervalMinutes : 5, "Minutes");
    interval.setWidth(dp(100)); intervalRow.addView(interval);
    final CheckBox automatic = new CheckBox(this); automatic.setText("Automatically switch to Other, then resume");
    automatic.setTextColor(PRIMARY); automatic.setTextSize(12); automatic.setButtonTintList(ColorStateList.valueOf(ACCENT));
    automatic.setChecked(task.isSplit() ? task.automaticTransitions : true);
    LinearLayout.LayoutParams autoLp = matchWrap(); autoLp.topMargin = dp(7); form.addView(automatic, autoLp);
    final TextView preview = text("Break intervals are counted inside Other's existing allocation.", 11, MUTED, false);
    LinearLayout.LayoutParams previewLp = matchWrap(); previewLp.topMargin = dp(7); form.addView(preview, previewLp);
    parts.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) { updateSplitPreview(preview, parts, interval, automatic, task); }
      @Override public void afterTextChanged(Editable s) { }
    });
    interval.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) { updateSplitPreview(preview, parts, interval, automatic, task); }
      @Override public void afterTextChanged(Editable s) { }
    });
    automatic.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
      @Override public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
        updateSplitPreview(preview, parts, interval, automatic, task);
      }
    });
    AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Split " + task.name)
        .setView(form).setNegativeButton("Cancel", null)
        .setNeutralButton(task.isSplit() ? "Remove split" : "", null)
        .setPositiveButton("Save split", null).create();
    dialog.setOnShowListener(new DialogInterface.OnShowListener() {
      @Override public void onShow(DialogInterface ignored) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
          @Override public void onClick(View v) {
            int[] values = parseParts(parts.getText().toString());
            int gap = parseInt(interval.getText().toString(), 0);
            Tracker.configureSplit(MainActivity.this, taskId, values, gap, automatic.isChecked(),
                new Tracker.Listener() {
              @Override public void onData(final Tracker.SyncOutcome outcome) {
                handler.post(new Runnable() {
                  @Override public void run() {
                    if (outcome != null && outcome.operation != null && !outcome.operation.ok) {
                      data = outcome.data;
                      preview.setText(outcome.operation.message);
                      preview.setTextColor(DANGER);
                      return;
                    }
                    dialog.dismiss();
                    applyOutcome(outcome);
                  }
                });
              }
            });
          }
        });
        if (task.isSplit()) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() {
          @Override public void onClick(View v) {
            Tracker.clearSplit(MainActivity.this, taskId, applyListener());
            dialog.dismiss();
          }
        });
        else dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setVisibility(View.GONE);
      }
    });
    dialog.show(); updateSplitPreview(preview, parts, interval, automatic, task);
  }

  private void updateSplitPreview(TextView preview, EditText parts, EditText interval,
      CheckBox automatic, Task task) {
    int[] values = parseParts(parts.getText().toString());
    long total = 0L; for (int value : values) total += value;
    int gap = parseInt(interval.getText().toString(), 0);
    long breaks = automatic.isChecked() ? (long) Math.max(0, values.length - 1) * Math.max(0, gap) : 0L;
    int other = RoutineEngine.availableMinutes(data, data.schedule.otherId);
    preview.setText("Parts: " + total + "/" + task.durationMinutes + " min  ·  Other breaks: " + breaks
        + "/" + other + " min available");
    preview.setTextColor(total != task.durationMinutes || automatic.isChecked() && breaks > other ? DANGER : SECONDARY);
  }

  private void showDeleteDialog(final String taskId) {
    final Task task = data.schedule.find(taskId);
    if (task == null || task.id.equals(data.schedule.otherId)) return;
    long used = data.state.consumed(task.id);
    int retired = (int) Math.min(task.durationMinutes,
        (used + RoutineEngine.MINUTE_MS - 1L) / RoutineEngine.MINUTE_MS);
    boolean returnsTime = task.durationMinutes > retired;
    final ArrayList<String> ids = new ArrayList<String>(); final ArrayList<String> labels = new ArrayList<String>();
    for (Task candidate : data.schedule.tasks) if (!candidate.id.equals(taskId)
        && (!returnsTime || !RoutineEngine.isComplete(data, candidate.id))) {
      ids.add(candidate.id); labels.add(candidate.name + (candidate.id.equals(data.schedule.otherId) ? " · default" : ""));
    }
    if (ids.isEmpty()) {
      Toast.makeText(this, "No eligible task can receive the unused allocation.", Toast.LENGTH_LONG).show();
      return;
    }
    final Spinner recipient = new Spinner(this);
    ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, labels);
    adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); recipient.setAdapter(adapter);
    int defaultIndex = ids.indexOf(data.schedule.otherId); if (defaultIndex >= 0) recipient.setSelection(defaultIndex);
    LinearLayout form = form();
    TextView message = text("The unused allocation will be returned to a future task. Elapsed time and this task's history are kept.", 13, SECONDARY, false);
    form.addView(message, matchWrap()); addGap(form, 10); form.addView(recipient, matchWrap());
    new AlertDialog.Builder(this).setTitle("Delete " + task.name + "?").setView(form)
        .setNegativeButton("Cancel", null).setPositiveButton("Delete task", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            int position = Math.max(0, Math.min(recipient.getSelectedItemPosition(), ids.size() - 1));
            String to = ids.get(position);
            Tracker.deleteTask(MainActivity.this, taskId, to, applyListener());
          }
        }).show();
  }

  private void confirmRestoreDefaults() {
    new AlertDialog.Builder(this).setTitle("Restore v1.2 defaults?")
        .setMessage("This restores Walk 30m, Study 15h, Eat 30m, Sleep 6h and Other 2h in their original order. Sleep still starts at midnight. Your 14-day history, saved presets and elapsed time are kept.")
        .setNegativeButton("Keep my schedule", null)
        .setPositiveButton("Restore defaults", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            Tracker.restoreDefaults(MainActivity.this, applyListener());
          }
        }).show();
  }

  private void showSavePresetDialog() {
    final EditText input = editText("My schedule", "Preset name");
    new AlertDialog.Builder(this).setTitle("Save this schedule").setView(input)
        .setNegativeButton("Cancel", null).setPositiveButton("Save preset", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) { Tracker.savePreset(MainActivity.this, input.getText().toString(), applyListener()); }
        }).show();
  }

  private void showLoadPresetDialog() {
    if (data.presets.isEmpty()) {
      new AlertDialog.Builder(this).setTitle("No saved presets yet")
          .setMessage("Use Save preset to keep a copy of your current schedule. Restore v1.2 Defaults is always available separately.")
          .setPositiveButton("Got it", null).show(); return;
    }
    final ArrayList<String> names = new ArrayList<String>();
    for (Preset p : data.presets) names.add(p.name);
    new AlertDialog.Builder(this).setTitle("Load a preset").setItems(names.toArray(new String[names.size()]),
        new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            final String name = names.get(which);
            new AlertDialog.Builder(MainActivity.this).setTitle("Load “" + name + "”?")
                .setMessage("The current schedule will be replaced atomically. Today's elapsed time and history will be preserved.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Load preset", new DialogInterface.OnClickListener() {
                  @Override public void onClick(DialogInterface d, int w) { Tracker.loadPreset(MainActivity.this, name, applyListener()); }
                }).show();
          }
        }).show();
  }

  // ---------------------------------------------------------------- History / recovery

  private void renderHistory(LinearLayout root) {
    addSectionHeader(root, "History", "Your last 14 days, stored on this device.");
    int streak = RoutineEngine.visibleStreak(data.history, TimeZone.getDefault(), System.currentTimeMillis());
    LinearLayout streakCard = card(); streakCard.setPadding(dp(16), dp(14), dp(16), dp(14));
    LinearLayout.LayoutParams streakLp = matchWrap(); streakLp.topMargin = dp(14); root.addView(streakCard, streakLp);
    TextView streakTitle = text(streak >= 3 ? "✦  " + streak + " day streak" : "Streaks start at 3 completed days", 15,
        streak >= 3 ? ACCENT : PRIMARY, true); streakCard.addView(streakTitle);
    TextView streakSub = text("Only fully accounted-for days count. Opening the app alone never advances a streak.", 11, SECONDARY, false);
    LinearLayout.LayoutParams streakSubLp = wrap(); streakSubLp.topMargin = dp(5); streakCard.addView(streakSub, streakSubLp);

    if (data.state.phase == Phase.TRACKING || data.state.phase == Phase.USER_LEFT) {
      TextView recover = action("Recover interrupted time", 0x2AF0787F);
      LinearLayout.LayoutParams recoverLp = matchWrap(); recoverLp.topMargin = dp(10); root.addView(recover, recoverLp);
      recover.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showRecoveryDialog(); } });
    }

    ArrayList<DailyRecord> records = new ArrayList<DailyRecord>(data.history);
    Collections.reverse(records);
    if (records.isEmpty()) {
      LinearLayout empty = card(); empty.setPadding(dp(18), dp(20), dp(18), dp(20));
      LinearLayout.LayoutParams emptyLp = matchWrap(); emptyLp.topMargin = dp(14); root.addView(empty, emptyLp);
      empty.addView(text("No completed day yet", 15, PRIMARY, true));
      TextView help = text("History appears as your real schedule is tracked. It stays here for up to 14 days.", 12, SECONDARY, false);
      LinearLayout.LayoutParams helpLp = wrap(); helpLp.topMargin = dp(6); empty.addView(help, helpLp);
      return;
    }
    for (final DailyRecord record : records) {
      LinearLayout item = card(); item.setPadding(dp(14), dp(12), dp(14), dp(12));
      LinearLayout.LayoutParams lp = matchWrap(); lp.topMargin = dp(8); root.addView(item, lp);
      LinearLayout line = new LinearLayout(this); line.setGravity(Gravity.CENTER_VERTICAL); item.addView(line, matchWrap());
      TextView date = text(formatDate(record.dayStart), 13, PRIMARY, true); line.addView(date, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
      TextView percentage = text(record.qualifying ? "Complete ✓" : record.completionPercent + "%", 11,
          record.qualifying ? GOOD : SECONDARY, true); line.addView(percentage);
      ProgressBar bar = horizontalBar(); bar.setMax(100); bar.setProgress(record.completionPercent);
      bar.setProgressTintList(ColorStateList.valueOf(record.qualifying ? GOOD : ACCENT));
      LinearLayout.LayoutParams barLp = matchWrap(); barLp.topMargin = dp(8); item.addView(bar, barLp);
      TextView summary = text(record.tasks.size() + " tasks · " + record.recoveryMinutes + "m recovery"
          + (record.userLeft ? " · interrupted" : ""), 10, MUTED, false);
      LinearLayout.LayoutParams summaryLp = wrap(); summaryLp.topMargin = dp(5); item.addView(summary, summaryLp);
      item.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showHistoryDetail(record); } });
    }
  }

  private void showHistoryDetail(DailyRecord record) {
    ScrollView scroll = new ScrollView(this);
    LinearLayout content = form();
    scroll.addView(content);
    TextView summary = text(record.completionPercent + "% of planned time · "
        + (record.qualifying ? "qualifying day" : record.userLeft ? "unresolved User Left" : "not yet complete"), 12,
        record.qualifying ? GOOD : SECONDARY, true);
    content.addView(summary, matchWrap()); addGap(content, 10);
    for (DayTask task : record.tasks) {
      LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL);
      TextView name = text(glyph(task.icon) + "  " + task.name, 12, PRIMARY, true);
      row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
      TextView times = text(Fmt.hm(task.actualMs) + " / " + Fmt.hm(task.plannedMinutes * RoutineEngine.MINUTE_MS), 11, SECONDARY, false);
      row.addView(times); content.addView(row, matchWrap());
      if (task.interrupted) {
        TextView interrupted = text("Interrupted or unfinished", 9, DANGER, false);
        LinearLayout.LayoutParams ip = wrap(); ip.topMargin = dp(1); content.addView(interrupted, ip);
      }
      addGap(content, 7);
    }
    if (!record.adjustments.isEmpty()) {
      content.addView(text("RECOVERY & SCHEDULE ADJUSTMENTS", 9, MUTED, true));
      for (String adjustment : record.adjustments) {
        TextView line = text("• " + adjustment, 10, SECONDARY, false);
        LinearLayout.LayoutParams lp = matchWrap(); lp.topMargin = dp(4); content.addView(line, lp);
      }
    }
    new AlertDialog.Builder(this).setTitle(formatDate(record.dayStart)).setView(scroll)
        .setPositiveButton("Done", null).show();
  }

  private void showRecoveryDialog() {
    if (data.schedule.tasks.isEmpty()) return;
    LinearLayout form = form();
    TextView help = text("Add missed minutes back to a task. The same amount is removed from future allocations, starting with Other. Nothing is cleared until the full adjustment can be applied.", 12, SECONDARY, false);
    form.addView(help, matchWrap()); addGap(form, 10);
    final ArrayList<String> taskIds = new ArrayList<String>(); final ArrayList<String> taskNames = new ArrayList<String>();
    for (Task task : data.schedule.tasks) { taskIds.add(task.id); taskNames.add(task.name); }
    final Spinner target = new Spinner(this);
    ArrayAdapter<String> targetAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, taskNames);
    targetAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); target.setAdapter(targetAdapter);
    String suggested = data.state.lastInterruptedTaskId;
    int targetIndex = taskIds.indexOf(suggested); if (targetIndex < 0) targetIndex = 0; target.setSelection(targetIndex);
    form.addView(target, matchWrap());
    final EditText missed = numberEdit(20, "Missed minutes");
    LinearLayout.LayoutParams missedLp = matchWrap(); missedLp.topMargin = dp(8); form.addView(missed, missedLp);
    TextView donorTitle = text("FUTURE DONORS (Other is used first)", 9, MUTED, true);
    LinearLayout.LayoutParams donorTitleLp = wrap(); donorTitleLp.topMargin = dp(11); form.addView(donorTitle, donorTitleLp);
    final ArrayList<String> donorIds = new ArrayList<String>(); final ArrayList<CheckBox> donorChecks = new ArrayList<CheckBox>();
    for (Task task : data.schedule.tasks) {
      int available = RoutineEngine.availableMinutes(data, task.id);
      if (available <= 0 && !task.id.equals(data.schedule.otherId)
          && !task.id.equals(data.schedule.tasks.get(targetIndex).id)) continue;
      CheckBox check = new CheckBox(this);
      check.setText(task.name + " · " + Fmt.hm(available * RoutineEngine.MINUTE_MS) + " available");
      check.setTextSize(11); check.setTextColor(PRIMARY); check.setButtonTintList(ColorStateList.valueOf(ACCENT));
      boolean isTarget = task.id.equals(data.schedule.tasks.get(targetIndex).id);
      check.setChecked(task.id.equals(data.schedule.otherId) && !isTarget);
      check.setEnabled(!isTarget && !task.id.equals(data.schedule.otherId));
      donorIds.add(task.id); donorChecks.add(check); form.addView(check, matchWrap());
    }
    final TextView preview = text("", 11, SECONDARY, false);
    LinearLayout.LayoutParams previewLp = matchWrap(); previewLp.topMargin = dp(7); form.addView(preview, previewLp);
    missed.addTextChangedListener(new TextWatcher() {
      @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
      @Override public void onTextChanged(CharSequence s, int start, int before, int count) { updateRecoveryPreview(preview, taskIds, target, missed, donorIds, donorChecks); }
      @Override public void afterTextChanged(Editable s) { }
    });
    target.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
      @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long rowId) {
        for (int i = 0; i < donorIds.size(); i++) {
          boolean isTarget = donorIds.get(i).equals(taskIds.get(pos));
          boolean isOther = donorIds.get(i).equals(data.schedule.otherId);
          donorChecks.get(i).setEnabled(!isTarget && !isOther);
          if (isTarget) donorChecks.get(i).setChecked(false);
          else if (isOther) donorChecks.get(i).setChecked(true);
        }
        updateRecoveryPreview(preview, taskIds, target, missed, donorIds, donorChecks);
      }
      @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
    });
    AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Recover time")
        .setView(form).setNegativeButton("Cancel", null).setPositiveButton("Apply recovery", null).create();
    dialog.setOnShowListener(new DialogInterface.OnShowListener() {
      @Override public void onShow(DialogInterface ignored) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
          @Override public void onClick(View v) {
            int index = target.getSelectedItemPosition();
            if (index < 0 || index >= taskIds.size()) return;
            ArrayList<String> donors = new ArrayList<String>();
            for (int i = 0; i < donorIds.size(); i++) if (donorChecks.get(i).isChecked()) donors.add(donorIds.get(i));
            Tracker.recover(MainActivity.this, taskIds.get(index), parseInt(missed.getText().toString(), 0), donors,
                new Tracker.Listener() {
              @Override public void onData(final Tracker.SyncOutcome outcome) {
                handler.post(new Runnable() {
                  @Override public void run() {
                    if (outcome != null && outcome.operation != null && !outcome.operation.ok) {
                      data = outcome.data;
                      preview.setText(outcome.operation.message);
                      preview.setTextColor(DANGER);
                      return;
                    }
                    dialog.dismiss();
                    applyOutcome(outcome);
                  }
                });
              }
            });
          }
        });
      }
    });
    dialog.show(); updateRecoveryPreview(preview, taskIds, target, missed, donorIds, donorChecks);
  }

  private void updateRecoveryPreview(TextView preview, List<String> taskIds, Spinner target,
      EditText missed, List<String> donorIds, List<CheckBox> checks) {
    int targetIndex = target.getSelectedItemPosition();
    if (targetIndex < 0 || targetIndex >= taskIds.size()) return;
    int minutes = parseInt(missed.getText().toString(), 0);
    ArrayList<String> selected = new ArrayList<String>();
    for (int i = 0; i < donorIds.size(); i++)
      if (checks.get(i).isChecked()) selected.add(donorIds.get(i));
    Operation previewResult = RoutineEngine.previewRecovery(data, taskIds.get(targetIndex), minutes,
        selected, System.currentTimeMillis(), SystemClock.elapsedRealtime(), TimeZone.getDefault());
    preview.setText(previewResult.message);
    preview.setTextColor(previewResult.ok ? ACCENT : DANGER);
  }

  // ---------------------------------------------------------------- Settings / onboarding

  private void renderSettings(LinearLayout root) {
    addSectionHeader(root, "Settings", "The essentials, kept out of your way.");
    LinearLayout card = card(); card.setPadding(dp(16), dp(15), dp(16), dp(15));
    LinearLayout.LayoutParams lp = matchWrap(); lp.topMargin = dp(14); root.addView(card, lp);
    card.addView(text("Midnight start", 14, PRIMARY, true));
    TextView description = text("Your tracker begins each local day with Sleep first. The v1.2 default schedule remains available in Customize.", 12, SECONDARY, false);
    LinearLayout.LayoutParams dlp = wrap(); dlp.topMargin = dp(6); card.addView(description, dlp);
    TextView help = action("How the tracker works", SURFACE_RAISED);
    LinearLayout.LayoutParams helpLp = matchWrap(); helpLp.topMargin = dp(10); root.addView(help, helpLp);
    help.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showHelpDialog(); } });
    TextView about = action("About 24H Tracker", SURFACE_RAISED);
    LinearLayout.LayoutParams aboutLp = matchWrap(); aboutLp.topMargin = dp(8); root.addView(about, aboutLp);
    about.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        new AlertDialog.Builder(MainActivity.this).setTitle("24H Tracker")
            .setMessage("Version 1.3 · Lightweight, offline tracking. Your tasks, schedule, widget state and 14-day history stay on this device.")
            .setPositiveButton("Done", null).show();
      }
    });
  }

  private void showOnboardingIfNeeded() {
    final SharedPreferences prefs = getSharedPreferences("app_preferences", MODE_PRIVATE);
    if (prefs.getBoolean("onboarding_complete", false)) return;
    String message = "A customizable 24-hour daily tracker that organizes your full day, shows live time remaining and keeps a local history.\n\n"
        + "1. Tracking starts at 00:00 with Sleep.\n"
        + "2. Tasks use their allocated minutes; switch any time without losing progress.\n"
        + "3. Customize durations, order, icons and split sessions.\n"
        + "4. Review the last 14 days and recover missed time.\n\n"
        + "Allowing Android battery optimization exemption can improve background reliability. Android and launcher limits still apply; you can skip it.";
    new AlertDialog.Builder(this).setTitle("Welcome to 24H Tracker")
        .setMessage(message)
        .setNegativeButton("Skip permission", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            prefs.edit().putBoolean("onboarding_complete", true).putBoolean("battery_choice_made", true).commit();
          }
        })
        .setOnCancelListener(new DialogInterface.OnCancelListener() {
          @Override public void onCancel(DialogInterface dialog) {
            prefs.edit().putBoolean("onboarding_complete", true).putBoolean("battery_choice_made", true).commit();
          }
        })
        .setPositiveButton("Allow & start", new DialogInterface.OnClickListener() {
          @Override public void onClick(DialogInterface dialog, int which) {
            prefs.edit().putBoolean("onboarding_complete", true).putBoolean("battery_choice_made", true).commit();
            requestBatteryOptimizationExemptionOnce();
          }
        }).show();
  }

  private void requestBatteryOptimizationExemptionOnce() {
    if (Build.VERSION.SDK_INT < 23) return;
    try {
      android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
      if (pm.isIgnoringBatteryOptimizations(getPackageName())) return;
      Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
          Uri.parse("package:" + getPackageName()));
      startActivity(intent);
    } catch (Exception e) {
      Toast.makeText(this, "You can allow background activity in Android app settings later. The tracker still works without it.", Toast.LENGTH_LONG).show();
    }
  }

  private void showHelpDialog() {
    new AlertDialog.Builder(this).setTitle("How it works")
        .setMessage("Your original daily allocations total exactly 1,440 minutes. At local midnight, Sleep starts automatically. Tap any unfinished task to switch; elapsed time stays with that task.\n\nIn Customize, time changes are borrowed only from unelapsed allocations. Split breaks use Other's existing budget. If a day is interrupted, Recovery previews the donor changes before applying them.\n\nHistory stays on this device for 14 days. Android may defer widget repainting in Doze; the launcher-rendered countdown continues from an absolute deadline where supported.")
        .setPositiveButton("Got it", null).show();
  }

  // ---------------------------------------------------------------- small UI helpers

  private void addSectionHeader(LinearLayout root, String title, String subtitle) {
    TextView heading = text(title, 22, PRIMARY, true); root.addView(heading);
    TextView sub = text(subtitle, 12, SECONDARY, false);
    LinearLayout.LayoutParams lp = wrap(); lp.topMargin = dp(5); root.addView(sub, lp);
  }

  private LinearLayout card() {
    LinearLayout view = new LinearLayout(this); view.setOrientation(LinearLayout.VERTICAL);
    view.setBackground(shape(SURFACE, 18)); return view;
  }

  private LinearLayout form() {
    LinearLayout view = new LinearLayout(this); view.setOrientation(LinearLayout.VERTICAL);
    view.setPadding(dp(20), dp(8), dp(20), dp(8)); return view;
  }

  private TextView text(String value, float size, int color, boolean medium) {
    TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(color);
    view.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
    view.setIncludeFontPadding(false); return view;
  }

  private TextView action(String label, int background) {
    TextView view = text(label, 12, PRIMARY, true); view.setGravity(Gravity.CENTER);
    view.setPadding(dp(12), dp(12), dp(12), dp(12)); view.setBackground(shape(background, 14));
    return view;
  }

  private TextView smallAction(String label, int background) {
    TextView view = text(label, 11, PRIMARY, true); view.setGravity(Gravity.CENTER);
    view.setBackground(shape(background, 10)); return view;
  }

  private EditText editText(String value, String hint) {
    EditText view = new EditText(this); view.setSingleLine(true); view.setText(value); view.setHint(hint);
    view.setTextColor(PRIMARY); view.setHintTextColor(MUTED); view.setTextSize(14);
    view.setPadding(dp(12), dp(8), dp(12), dp(8)); view.setBackground(shape(SURFACE_RAISED, 12));
    return view;
  }

  private EditText numberEdit(int value, String hint) {
    EditText view = editText(String.valueOf(value), hint);
    view.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
    return view;
  }

  private Spinner spinner(String[] values) {
    Spinner spinner = new Spinner(this);
    ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, values);
    adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
    spinner.setAdapter(adapter); return spinner;
  }

  private ProgressBar horizontalBar() {
    ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
    bar.setIndeterminate(false); bar.setProgressBackgroundTintList(ColorStateList.valueOf(0xFF313B4B));
    return bar;
  }

  private GradientDrawable shape(int color, int radiusDp) {
    GradientDrawable drawable = new GradientDrawable(); drawable.setColor(color); drawable.setCornerRadius(dp(radiusDp));
    return drawable;
  }

  private LinearLayout.LayoutParams matchWrap() {
    return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
  }
  private LinearLayout.LayoutParams wrap() {
    return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
  }
  private void addGap(LinearLayout host, int height) {
    View gap = new View(this); host.addView(gap, new LinearLayout.LayoutParams(1, dp(height)));
  }
  private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

  private void showOperation(final Operation operation) {
    if (operation == null) return;
    Toast.makeText(this, operation.message, operation.ok ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
    refresh(false);
  }

  /** Applies an async operation result (message + fresh data) without a second round-trip. */
  private void applyOutcome(final Tracker.SyncOutcome outcome) {
    handler.post(new Runnable() {
      @Override public void run() {
        if (outcome == null) { refresh(false); return; }
        data = outcome.data;
        if (outcome.operation != null) {
          Toast.makeText(MainActivity.this, outcome.operation.message,
              outcome.operation.ok ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
        }
        renderTab();
        buildNavigation();
        if (resumed) {
          handler.removeCallbacks(ticker);
          handler.postDelayed(ticker, 1_000L);
        }
      }
    });
  }

  private Tracker.Listener applyListener() {
    return new Tracker.Listener() {
      @Override public void onData(Tracker.SyncOutcome outcome) { applyOutcome(outcome); }
    };
  }

  private int parsedDuration(EditText hours, EditText minutes) {
    long h = parseInt(hours.getText().toString(), 0);
    long m = parseInt(minutes.getText().toString(), 0);
    long total = h * 60L + m;
    if (total <= 0L) return 0;
    return (int) Math.min(Integer.MAX_VALUE, total);
  }

  private int parseInt(String value, int fallback) {
    try { return Integer.parseInt(value.trim()); } catch (Exception ignored) { return fallback; }
  }

  private int[] parseParts(String text) {
    String[] values = text.split(",");
    if (values.length < 2 || values.length > RoutineEngine.MAX_SPLIT_PARTS) return new int[0];
    int[] parts = new int[values.length];
    try { for (int i = 0; i < values.length; i++) parts[i] = Integer.parseInt(values[i].trim()); }
    catch (Exception ignored) { return new int[0]; }
    return parts;
  }

  private String join(int[] values) {
    StringBuilder b = new StringBuilder();
    for (int i = 0; i < values.length; i++) { if (i > 0) b.append(", "); b.append(values[i]); }
    return b.toString();
  }

  private String firstNonOtherId(String excluded) {
    for (Task task : data.schedule.tasks) if (!task.id.equals(excluded)) return task.id;
    return data.schedule.otherId;
  }

  private String glyph(int icon) { return ICON_GLYPHS[Math.max(0, Math.min(4, icon))]; }
  private int activeColor(Task task) { return WidgetRenderer.COLOR[Math.max(0, Math.min(4, task.icon))]; }
  private int activeColor() {
    Task task = data == null ? null : data.schedule.find(data.state.activeId);
    return task == null ? ACCENT : activeColor(task);
  }
  private String activeName() {
    if (data.state.phase == Phase.WAITING) return "Starts at midnight";
    if (data.state.phase == Phase.USER_LEFT) return "User Left";
    if (data.state.phase == Phase.COMPLETED) return "Day complete";
    Task task = data.schedule.find(data.state.activeId); return task == null ? "Ready" : task.name;
  }
  private String activeGlyph() {
    Task task = data.schedule.find(data.state.activeId); return task == null ? "◷" : glyph(task.icon);
  }
  private String statusHint() {
    if (data.state.phase == Phase.WAITING) return "Your daily tracker starts at 00:00";
    if (data.state.phase == Phase.USER_LEFT) return "Recover missed minutes to continue";
    if (data.state.phase == Phase.COMPLETED) return "Your full schedule is accounted for";
    Task task = data.schedule.find(data.state.activeId);
    return task != null && task.isSplit() ? "Part " + (RoutineEngine.currentPartIndex(data, task.id) + 1) + " of " + task.partsMinutes.length : "Switch tasks any time";
  }
  private String countdownCaption() {
    if (data.state.phase == Phase.WAITING) return "until your day begins";
    if (data.state.phase == Phase.TRACKING) return "until the next task transition";
    return "";
  }
  private String activeCountdown() {
    if (data.state.phase == Phase.WAITING) return timer(Math.max(0L, data.state.nextMidnight - System.currentTimeMillis()));
    if (data.state.phase == Phase.TRACKING) return timer(RoutineEngine.liveRemainingMs(data, System.currentTimeMillis()));
    return data.state.phase == Phase.USER_LEFT ? "Paused" : "24:00:00";
  }
  private String taskState(Task task) {
    if (RoutineEngine.isActive(data, task.id)) return "Active now";
    if (RoutineEngine.isComplete(data, task.id)) return "Completed";
    return Fmt.hm(RoutineEngine.remainingMs(data, task.id)) + " remaining";
  }
  private String todaySummary() {
    long total = 0L;
    for (String id : data.state.consumedMs.keySet()) total += liveConsumed(id);
    return Fmt.hm(total) + " / 24 h";
  }
  private int activeProgress() {
    Task task = data.schedule.find(data.state.activeId);
    return task == null ? 0 : liveProgress(task.id);
  }
  private long liveConsumed(String taskId) {
    long actual = data.state.consumed(taskId);
    if (taskId != null && taskId.equals(data.state.activeId) && data.state.phase == Phase.TRACKING) {
      long elapsed = Math.max(0L, System.currentTimeMillis() - data.state.lastSettleWall);
      actual += Math.min(elapsed, RoutineEngine.nextTransitionRemainingMs(data));
    }
    return actual;
  }
  private int liveProgress(String taskId) {
    Task task = data.schedule.find(taskId); if (task == null || task.durationMinutes <= 0) return 0;
    long actual = liveConsumed(taskId);
    return (int) Math.min(1000L, Math.max(0L, Math.round(1000.0 * actual / (task.durationMinutes * RoutineEngine.MINUTE_MS))));
  }
  private String timer(long millis) {
    long seconds = Math.max(0L, (millis + 999L) / 1_000L);
    long hours = seconds / 3_600L; long minutes = (seconds % 3_600L) / 60L; long remainder = seconds % 60L;
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, remainder);
  }
  private String formatDate(long millis) {
    return new SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(new Date(millis));
  }

  private void updateLiveReadout() {
    if (data == null || liveCountdown == null) return;
    liveCountdown.setText(activeCountdown());
    if (liveProgressBar != null) liveProgressBar.setProgress(activeProgress());
    if (liveTask != null) liveTask.setText(activeName());
    if (liveHint != null) liveHint.setText(statusHint());
    if (todaySummary != null) todaySummary.setText(todaySummary());
    for (int i = 0; i < homeBars.size(); i++) {
      String id = homeBarIds.get(i);
      Task task = data.schedule.find(id);
      homeBars.get(i).setProgress(liveProgress(id));
      if (task != null) {
        homeUsed.get(i).setText(Fmt.used(liveConsumed(id), task.durationMinutes * RoutineEngine.MINUTE_MS));
        homeStates.get(i).setText(taskState(task));
      }
    }
  }
}
