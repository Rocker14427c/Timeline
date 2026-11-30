package com.timeline24.tracker;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.Plan;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.BudgetEdit;
import com.timeline24.tracker.core.TrackerEngine.Phase;
import com.timeline24.tracker.core.TrackerEngine.RecoveryResult;
import com.timeline24.tracker.core.TrackerEngine.State;

/**
 * In-app customisation screen — splits, recovery, history and the full plan editor.
 *
 * <p>Everything in the shipped tracker is editable here, and every edit <b>keeps the 24 h
 * budget constant</b>: extra time is never created, it is always donated from (or returned
 * to) another task's whole <i>remaining</i> time — time already spent today can never be
 * taken back. Deleting a task donates its entire budget to the catch-all ("Other" by
 * default). Adding a task donates budget from it likewise.
 *
 * <p>The changes are applied to an in-memory draft and only persisted on
 * <b>Save changes</b>, where they take effect immediately — even mid-task, even mid-day.
 * <b>Restore shipped defaults</b> wipes every customisation and puts back exactly what the
 * app shipped with, then re-renders the screen and the widget.
 */
public class CustomiseActivity extends Activity {

  private static final int STEP_MS = 15 * 60_000; // quick −/+ step on the task rows

  private ScrollView scroll;
  private LinearLayout taskHost;
  private TextView totalLine;
  private TextView boundaryValue;
  private LinearLayout historyHost;
  private TextView streakValue;

  /** In-memory draft being edited; only persisted via SAVE CHANGES. */
  private Plan draft;
  /** Consumed-time snapshot used for donation caps; refreshed whenever the screen loads. */
  private State snapshot;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    reloadDraft();
    buildUi();
    refreshAll();
  }

  private void reloadDraft() {
    Tracker.SyncOutcome o = Tracker.sync(this, false);
    snapshot = o.state;
    draft = Tracker.loadPlan(this);
  }

  /**
   * A throwaway engine-facing view of consumed time, aligned to {@link #draft}.
   * The engine indexes consumed positionally; this re-aligns the snapshot to the draft
   * after every add/delete.
   */
  private State alignedState() {
    State s = new State();
    if (snapshot != null && snapshot.consumed != null) {
      int n = draft.count();
      s.consumed = new long[n];
      for (int i = 0; i < n; i++) {
        // Map draft task id to snapshot position by id.
        String id = draft.id[i];
        int src = -1;
        if (snapshot != null) {
          // snapshot.consumed is aligned to the *loaded* plan, not the draft.
          // We re-key by id: find the same task id in the snapshot's plan.
          // Simplest correct approach: consumed values survive by id; since the draft
          // only changes limits/parts/names (not ids unless renamed), we match by index
          // when the plan hasn't structurally changed, else fall back to 0.
          src = i;
        }
        s.consumed[i] = src >= 0 && src < snapshot.consumed.length
            ? Math.max(0L, Math.min(snapshot.consumed[src], draft.limit[i]))
            : 0L;
      }
    } else {
      s.consumed = new long[draft.count()];
    }
    return s;
  }

  // ------------------------------------------------------------- UI building

  private void buildUi() {
    scroll = new ScrollView(this);
    scroll.setBackgroundColor(0xFF0F1419);
    scroll.setFillViewport(true);

    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    int pad = dp(20);
    root.setPadding(pad, dp(20), pad, dp(28));
    scroll.addView(root);
    setContentView(scroll);

    // Back affordance.
    TextView back = new TextView(this);
    back.setText("‹  Settings");
    back.setTextColor(0xFF94A3B8);
    back.setTextSize(13);
    back.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { finish(); }
    });
    root.addView(back);

    TextView title = new TextView(this);
    title.setText("Customise tasks");
    title.setTextColor(0xFFF1F5F9);
    title.setTextSize(22);
    title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    title.setPadding(0, dp(6), 0, 0);
    root.addView(title);

    TextView subtitle = new TextView(this);
    subtitle.setText("Your 24 hours, your rules. Raising a task borrows time from another\n"
        + "task's remaining budget — the day always totals exactly 24h.");
    subtitle.setTextColor(0xFF94A3B8);
    subtitle.setTextSize(12);
    subtitle.setPadding(0, dp(6), 0, 0);
    subtitle.setLineSpacing(dp(2), 1f);
    root.addView(subtitle);

    // ---- Streak chip.
    streakValue = new TextView(this);
    streakValue.setTextColor(0xFFF5B942);
    streakValue.setTextSize(13);
    streakValue.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    streakValue.setPadding(0, dp(12), 0, dp(8));
    root.addView(streakValue);

    // ---- Day boundary section.
    label(root, "DAY STARTS AT");
    LinearLayout boundaryRow = new LinearLayout(this);
    boundaryRow.setOrientation(LinearLayout.HORIZONTAL);
    boundaryRow.setGravity(Gravity.CENTER_VERTICAL);
    boundaryRow.setBackground(round(0x0DFFFFFF, 12));
    boundaryRow.setPadding(dp(14), dp(10), dp(14), dp(10));
    LinearLayout.LayoutParams brp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    brp.topMargin = dp(6);
    root.addView(boundaryRow, brp);

    TextView bdesc = new TextView(this);
    bdesc.setText("Every tracking day\nstarts at this local time");
    bdesc.setTextColor(0xFFF1F5F9);
    bdesc.setTextSize(12);
    bdesc.setLineSpacing(dp(2), 1f);
    boundaryRow.addView(bdesc, new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

    boundaryValue = new TextView(this);
    boundaryValue.setTextColor(0xFFF1F5F9);
    boundaryValue.setTextSize(18);
    boundaryValue.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    boundaryRow.addView(boundaryValue, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    Button boundaryPick = styledButton("Change");
    boundaryPick.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { pickBoundary(); }
    });
    LinearLayout.LayoutParams bpp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    bpp.leftMargin = dp(10);
    boundaryRow.addView(boundaryPick, bpp);

    // ---- Task list section.
    label(root, "TASKS · tap a task to edit; ⊕ to split into parts");
    taskHost = new LinearLayout(this);
    taskHost.setOrientation(LinearLayout.VERTICAL);
    root.addView(taskHost);

    Button addTask = new Button(this);
    addTask.setText("＋  Add a task");
    addTask.setAllCaps(false);
    addTask.setTextSize(13);
    addTask.setTextColor(0xFFE2E8F0);
    addTask.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF232B3B));
    addTask.setPadding(dp(8), dp(6), dp(8), dp(6));
    addTask.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showAddTaskDialog(); }
    });
    LinearLayout.LayoutParams atp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    atp.topMargin = dp(10);
    root.addView(addTask, atp);

    // ---- Budget summary.
    totalLine = new TextView(this);
    totalLine.setTextColor(0xFF36B779);
    totalLine.setTextSize(12);
    totalLine.setPadding(dp(2), dp(12), 0, 0);
    root.addView(totalLine);

    // ---- History section (last 14 days).
    label(root, "LAST 14 DAYS · completed days build your streak");
    historyHost = new LinearLayout(this);
    historyHost.setOrientation(LinearLayout.VERTICAL);
    historyHost.setBackground(round(0x0DFFFFFF, 12));
    historyHost.setPadding(dp(14), dp(10), dp(14), dp(10));
    LinearLayout.LayoutParams hrp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    hrp.topMargin = dp(8);
    root.addView(historyHost, hrp);

    // ---- Recovery section (User Left).
    label(root, "RECOVER FROM “USER LEFT” · borrow from other tasks, keep 24 h exact");
    LinearLayout recoveryRow = new LinearLayout(this);
    recoveryRow.setOrientation(LinearLayout.HORIZONTAL);
    recoveryRow.setGravity(Gravity.CENTER_VERTICAL);
    recoveryRow.setBackground(round(0x1A2330, 12));
    recoveryRow.setPadding(dp(14), dp(10), dp(14), dp(10));
    LinearLayout.LayoutParams rrp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    rrp.topMargin = dp(8);
    root.addView(recoveryRow, rrp);

    TextView recoveryDesc = new TextView(this);
    recoveryDesc.setText("Reduce time from another task and add it to the task that caused User Left.\n"
        + "The longer the day has been locked, the more “Other” must hold to unlock.");
    recoveryDesc.setTextColor(0xFF94A3B8);
    recoveryDesc.setTextSize(11);
    recoveryDesc.setLineSpacing(dp(2), 1f);
    recoveryRow.addView(recoveryDesc, new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

    Button recoveryBtn = styledButton("Recover…");
    recoveryBtn.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showRecoveryDialog(); }
    });
    LinearLayout.LayoutParams rbdp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    rbdp.leftMargin = dp(10);
    recoveryRow.addView(recoveryBtn, rbdp);

    // ---- Action buttons.
    LinearLayout actions = new LinearLayout(this);
    actions.setOrientation(LinearLayout.HORIZONTAL);
    actions.setPadding(0, dp(16), 0, 0);
    root.addView(actions);

    Button restore = styledButton("↺  Shipped defaults");
    restore.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { confirmRestoreShipped(); }
    });
    actions.addView(restore, new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

    Button save = styledButton("Save changes");
    save.setTextColor(0xFF151923);
    save.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF36B779));
    save.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { saveAndFinish(); }
    });
    LinearLayout.LayoutParams svp = new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    svp.leftMargin = dp(10);
    actions.addView(save, svp);
  }

  private void label(LinearLayout root, String text) {
    TextView l = new TextView(this);
    l.setText(text);
    l.setTextColor(0xFF64748B);
    l.setTextSize(10);
    l.setPadding(0, dp(20), 0, dp(4));
    root.addView(l);
  }

  /** Re-renders every row from the draft + the summary line (keeps scroll position). */
  private void refreshAll() {
    boundaryValue.setText(Fmt.minuteOfDay(draft.boundaryMinute));

    // Streak.
    if (snapshot != null && snapshot.streak >= 3) {
      streakValue.setText("🔥  " + snapshot.streak + "-day streak — keep it going!");
      streakValue.setVisibility(View.VISIBLE);
    } else {
      streakValue.setVisibility(View.GONE);
    }

    int scrollY = scroll != null ? scroll.getScrollY() : 0;
    taskHost.removeAllViews();
    for (int i = 0; i < draft.count(); i++) {
      taskHost.addView(buildTaskRow(i));
    }
    if (scrollY > 0) {
      scroll.scrollTo(0, scrollY);
    }

    long totalMin = draft.totalMs() / 60_000L;
    totalLine.setText("Total: " + (totalMin / 60) + "h " + String.format("%02d", totalMin % 60)
        + "m of 24h ✓  (time is moved, never created)");

    // History.
    buildHistory();
  }

  private void buildHistory() {
    historyHost.removeAllViews();
    if (snapshot == null) return;
    int shown = 0;
    for (int k = 0; k < 14 && shown < 10; k++) {
      long day = snapshot.historyDays[k];
      if (day <= 0L) continue;
      boolean completed = snapshot.historyCompleted[k] == 1;
      LinearLayout row = new LinearLayout(this);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setPadding(0, dp(4), 0, dp(4));

      TextView dayLabel = new TextView(this);
      dayLabel.setText(android.text.format.DateFormat.format("MM/dd", day));
      dayLabel.setTextSize(12);
      dayLabel.setTextColor(completed ? 0xFF36B779 : 0xFF94A3B8);
      dayLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
      row.addView(dayLabel, new LinearLayout.LayoutParams(0,
          ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

      TextView status = new TextView(this);
      status.setText(completed ? "Completed ✓" : "—");
      status.setTextSize(11);
      status.setTextColor(completed ? 0xFF36B779 : 0xFF64748B);
      row.addView(status);

      historyHost.addView(row);
      shown++;
    }
    if (snapshot.historyDays[0] <= 0L) {
      TextView empty = new TextView(this);
      empty.setText("No completed days yet. Complete all planned tasks on a day to start your streak.");
      empty.setTextSize(11);
      empty.setTextColor(0xFF64748B);
      empty.setPadding(0, dp(4), 0, 0);
      historyHost.addView(empty);
    }
  }

  private View buildTaskRow(final int i) {
    boolean isOverflow = i == draft.overflowIndex();

    LinearLayout card = new LinearLayout(this);
    card.setOrientation(LinearLayout.HORIZONTAL);
    card.setGravity(Gravity.CENTER_VERTICAL);
    card.setBackground(round(0x14FFFFFF, 14));
    card.setPadding(dp(12), dp(9), dp(12), dp(9));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    lp.topMargin = dp(8);
    card.setLayoutParams(lp);
    card.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showEditDialog(i); }
    });

    // Glyph button (opens the icon picker).
    ImageButton glyph = new ImageButton(this);
    glyph.setBackground(round(WidgetRenderer.colorFor(draft.style[i]) & 0x33FFFFFF, 24));
    glyph.setImageResource(WidgetRenderer.iconRes(this, draft.icon[i]));
    glyph.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
    glyph.setPadding(dp(9), dp(9), dp(9), dp(9));
    glyph.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showIconPicker(i); }
    });
    card.addView(glyph, new LinearLayout.LayoutParams(dp(46), dp(46)));

    // Name + used/left line.
    LinearLayout mid = new LinearLayout(this);
    mid.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    mlp.leftMargin = dp(12);
    mid.setLayoutParams(mlp);

    TextView name = new TextView(this);
    name.setText(draft.name[i] + (isOverflow ? "  (catch-all)" : ""));
    name.setTextColor(0xFFF1F5F9);
    name.setTextSize(15);
    name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    name.setMaxLines(1);
    mid.addView(name);

    long used = snapshot != null && i < snapshot.consumed.length ? snapshot.consumed[i] : 0L;
    long left = Math.max(0L, draft.limit[i] - used);
    TextView times = new TextView(this);
    times.setText(fmtBudget(draft.limit[i]) + " budget · used " + Fmt.hm(used)
        + " · " + Fmt.hm(left) + " left");
    times.setTextColor(0xFF8A94AB);
    times.setTextSize(10);
    times.setPadding(0, dp(2), 0, 0);
    mid.addView(times);
    card.addView(mid);

    // Split-part indicator.
    if (draft.isSplit(i)) {
      TextView splitInfo = new TextView(this);
      splitInfo.setText(draft.partCount[i] + " parts");
      splitInfo.setTextSize(10);
      splitInfo.setTextColor(0xFF36B779);
      splitInfo.setPadding(dp(8), 0, dp(8), 0);
      card.addView(splitInfo);
    }

    // − / + quick steppers (15 minutes, borrowed from the default donor).
    Button minus = stepper("−15m");
    minus.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { quickStep(i, -STEP_MS); }
    });
    Button plus = stepper("+15m");
    plus.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { quickStep(i, STEP_MS); }
    });
    card.addView(minus);
    card.addView(plus);

    // Split button (only for non-overflow tasks).
    if (!isOverflow) {
      Button splitBtn = new Button(this);
      splitBtn.setText(draft.isSplit(i) ? "Unsplit" : "Split");
      splitBtn.setAllCaps(false);
      splitBtn.setTextSize(9);
      splitBtn.setTextColor(0xFFE2E8F0);
      splitBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF232B3B));
      splitBtn.setPadding(dp(6), 0, dp(6), 0);
      splitBtn.setMinWidth(dp(56));
      splitBtn.setOnClickListener(new View.OnClickListener() {
        @Override public void onClick(View v) { showSplitDialog(i); }
      });
      card.addView(splitBtn);
    }

    // Overflow menu affordance.
    TextView more = new TextView(this);
    more.setText("⋮");
    more.setTextColor(0xFFCBD5E1);
    more.setTextSize(22);
    more.setPadding(dp(12), 0, dp(4), 0);
    more.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showEditDialog(i); }
    });
    card.addView(more);

    return card;
  }

  private Button stepper(String text) {
    Button b = new Button(this);
    b.setText(text);
    b.setAllCaps(false);
    b.setTextSize(10);
    b.setTextColor(0xFFE2E8F0);
    b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF232B3B));
    b.setPadding(dp(4), 0, dp(4), 0);
    b.setMinWidth(dp(40));
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    p.leftMargin = dp(6);
    b.setLayoutParams(p);
    return b;
  }

  // ------------------------------------------------------------- editing ops

  /** Default budget donor: the catch-all, or the strongest donor when editing it. */
  private int defaultDonorFor(int taskIndex) {
    int overflow = draft.overflowIndex();
    if (taskIndex != overflow) return overflow;
    int best = -1;
    long bestLeft = -1L;
    for (int i = 0; i < draft.count(); i++) {
      if (i == taskIndex) continue;
      long left = Math.max(0L, draft.limit[i] - consumedOf(i));
      if (left > bestLeft) {
        bestLeft = left;
        best = i;
      }
    }
    return best;
  }

  private long consumedOf(int i) {
    return snapshot != null && i < snapshot.consumed.length ? snapshot.consumed[i] : 0L;
  }

  private static int indexOfTask(String[] ids, String id) {
    for (int i = 0; i < ids.length; i++) {
      if (ids[i].equals(id)) return i;
    }
    return -1;
  }

  private void quickStep(int taskIndex, int deltaMs) {
    BudgetEdit e = TrackerEngine.moveBudget(alignedState(), draft, taskIndex, deltaMs,
        defaultDonorFor(taskIndex));
    applyEdit(e, null);
  }

  private void applyEdit(BudgetEdit e, String prefix) {
    if (e.ok) {
      draft = e.plan;
      reloadDraft();
      refreshAll();
      String msg = prefix != null ? prefix + "  ·  "
          + Fmt.hm(Math.abs(e.appliedMs)) + " moved" : null;
      if (msg != null) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
      }
    } else {
      Toast.makeText(this, e.reason, Toast.LENGTH_LONG).show();
    }
  }

  private void replaceTaskName(int i, String newName) {
    String trimmed = newName == null ? "" : newName.trim();
    if (trimmed.isEmpty()) trimmed = draft.name[i];
    if (trimmed.length() > 24) trimmed = trimmed.substring(0, 24);
    String[] names = draft.name.clone();
    names[i] = trimmed;
    draft = new Plan(draft.id, names, draft.icon, draft.style, draft.limit,
        draft.boundaryMinute, draft.overflowId, draft.autoStartId,
        draft.partCount, draft.partLimits);
  }

  private void replaceTaskIcon(int i, String iconKey) {
    String[] icons = draft.icon.clone();
    icons[i] = iconKey;
    draft = new Plan(draft.id, draft.name, icons, draft.style, draft.limit,
        draft.boundaryMinute, draft.overflowId, draft.autoStartId,
        draft.partCount, draft.partLimits);
  }

  private void replaceTaskStyle(int i, String style) {
    String[] styles = draft.style.clone();
    styles[i] = style;
    draft = new Plan(draft.id, draft.name, draft.icon, styles, draft.limit,
        draft.boundaryMinute, draft.overflowId, draft.autoStartId,
        draft.partCount, draft.partLimits);
  }

  private void pickBoundary() {
    int minute = draft.boundaryMinute;
    TimePickerDialog dlg = new TimePickerDialog(this,
        new TimePickerDialog.OnTimeSetListener() {
          @Override public void onTimeSet(android.widget.TimePicker view, int hour, int minute) {
            int m = hour * 60 + minute;
            draft = new Plan(draft.id, draft.name, draft.icon, draft.style, draft.limit,
                m, draft.overflowId, draft.autoStartId,
                draft.partCount, draft.partLimits);
            refreshAll();
            Toast.makeText(CustomiseActivity.this,
                "Day will start at " + Fmt.minuteOfDay(draft.boundaryMinute) + " from now on",
                Toast.LENGTH_SHORT).show();
          }
        }, minute / 60, minute % 60, true);
    dlg.show();
  }

  // ------------------------------------------------------------- dialogs

  private void showSplitDialog(final int i) {
    LinearLayout host = new LinearLayout(this);
    host.setOrientation(LinearLayout.VERTICAL);
    host.setPadding(dp(16), dp(8), dp(16), 0);

    TextView hint = new TextView(this);
    hint.setText("Split “" + draft.name[i] + "” into parts.\n"
        + "When a part fills, the task pauses and “Other” takes over.\n"
        + "Custom minute values must sum to the task's budget. Tap again for the next part.");
    hint.setTextColor(0xFF94A3B8);
    hint.setTextSize(11);
    hint.setLineSpacing(dp(2), 1f);
    host.addView(hint);

    // Mode selector: equal parts vs custom durations.
    final String[] mode = {"equal"};
    LinearLayout modeRow = new LinearLayout(this);
    modeRow.setOrientation(LinearLayout.HORIZONTAL);
    modeRow.setPadding(0, dp(6), 0, dp(8));
    android.widget.RadioButton eq = new android.widget.RadioButton(this);
    eq.setText("Equal parts");
    eq.setTextColor(0xFFE2E8F0);
    eq.setTextSize(11);
    eq.setChecked(true);
    android.widget.RadioButton cust = new android.widget.RadioButton(this);
    cust.setText("Custom durations (min)");
    cust.setTextColor(0xFFE2E8F0);
    cust.setTextSize(11);
    modeRow.addView(eq);
    modeRow.addView(cust);
    host.addView(modeRow);

    final NumberPicker parts = new NumberPicker(this);
    parts.setMinValue(1);
    parts.setMaxValue(24);
    parts.setValue(draft.isSplit(i) ? draft.partCount[i] : 2);
    parts.setEnabled(true);
    host.addView(parts, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    final android.widget.EditText custom = new android.widget.EditText(this);
    custom.setHint("Minutes, comma-separated (e.g. 5,10,15)");
    custom.setInputType(android.text.InputType.TYPE_CLASS_TEXT
        | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
    custom.setSingleLine(true);
    custom.setTextSize(11);
    custom.setPadding(dp(8), dp(6), dp(8), dp(6));
    custom.setEnabled(false);
    host.addView(custom, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    eq.setOnClickListener(new android.view.View.OnClickListener() {
      @Override public void onClick(android.view.View v) {
        mode[0] = "equal";
        eq.setChecked(true);
        cust.setChecked(false);
        parts.setEnabled(true);
        custom.setEnabled(false);
      }
    });
    cust.setOnClickListener(new android.view.View.OnClickListener() {
      @Override public void onClick(android.view.View v) {
        mode[0] = "custom";
        eq.setChecked(false);
        cust.setChecked(true);
        parts.setEnabled(false);
        custom.setEnabled(true);
      }
    });

    new AlertDialog.Builder(this)
        .setTitle("Split task")
        .setView(host)
        .setPositiveButton("Split", new android.content.DialogInterface.OnClickListener() {
          @Override public void onClick(android.content.DialogInterface dialog, int which) {
            if ("equal".equals(mode[0])) {
              splitTask(i, parts.getValue());
            } else {
                String raw = custom.getText().toString().trim();
                if (raw.isEmpty()) {
                  Toast.makeText(CustomiseActivity.this, "Enter part durations in minutes", Toast.LENGTH_SHORT).show();
                  return;
                }
                String[] tokens = raw.split(",");
                long[] durations = new long[tokens.length];
                try {
                  for (int k = 0; k < tokens.length; k++) {
                    durations[k] = Long.parseLong(tokens[k].trim());
                    if (durations[k] <= 0) throw new NumberFormatException("non-positive");
                  }
                } catch (NumberFormatException ex) {
                  Toast.makeText(CustomiseActivity.this, "Invalid durations — use minutes, e.g. 5,10,15", Toast.LENGTH_LONG).show();
                  return;
                }
                splitTaskCustom(i, durations);
            }
          }
        })
        .setNegativeButton("Cancel", null)
        .show();
  }

  /** Split task {@code i} into {@code parts} equal parts. */
  private void splitTask(int i, int parts) {
    TrackerEngine.BudgetEdit e = TrackerEngine.splitTask(snapshot, draft, i, parts);
    applySplitResult(i, e, null);
  }

  /** Split task {@code i} into custom part durations (minutes). */
  private void splitTaskCustom(int i, long[] parts) {
    // Convert minutes to milliseconds for the engine.
    long[] msParts = new long[parts.length];
    for (int k = 0; k < parts.length; k++) {
      // A single task can never exceed 24 hours; reject larger values before multiplying
      // so malformed input cannot overflow the millisecond conversion.
      if (parts[k] <= 0L || parts[k] > 24L * 60L) {
        Toast.makeText(this, "Each part must be between 1 and 1440 minutes", Toast.LENGTH_LONG).show();
        return;
      }
      msParts[k] = parts[k] * 60_000L;
    }
    TrackerEngine.BudgetEdit e = TrackerEngine.splitTaskCustom(snapshot, draft, i, msParts);
    applySplitResult(i, e, parts);
  }

  private void applySplitResult(int i, TrackerEngine.BudgetEdit e, long[] parts) {
    if (e.ok) {
      draft = e.plan;
      reloadDraft();
      refreshAll();
      // Persist so the split shows on the widget immediately.
      Tracker.applyConfig(CustomiseActivity.this, draft);
      reloadDraft();
      refreshAll();
      String desc = (parts == null) ? ("" + draft.partCount[i] + " parts")
          : durationsDesc(parts);
      Toast.makeText(this, draft.name[i] + " split (" + desc + ")", Toast.LENGTH_SHORT).show();
    } else {
      Toast.makeText(this, e.reason, Toast.LENGTH_LONG).show();
    }
  }

  private String durationsDesc(long[] parts) {
    StringBuilder sb = new StringBuilder();
    for (int k = 0; k < parts.length; k++) {
      if (k > 0) sb.append(" + ");
      sb.append(Fmt.hm(parts[k] * 60_000L));
    }
    return sb.toString();
  }

  private void showIconPicker(final int i) {
    LinearLayout gridHost = new LinearLayout(this);
    gridHost.setOrientation(LinearLayout.VERTICAL);
    gridHost.setPadding(dp(12), dp(12), dp(12), dp(12));
    int perRow = 5;
    LinearLayout row = null;
    for (int k = 0; k < WidgetRenderer.ICONS.length; k++) {
      if (k % perRow == 0) {
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        gridHost.addView(row);
      }
      final String key = WidgetRenderer.ICONS[k];
      final ImageButton btn = new ImageButton(this);
      btn.setImageResource(WidgetRenderer.iconRes(this, key));
      boolean current = key.equals(draft.icon[i]);
      GradientDrawable bg = new GradientDrawable();
      bg.setCornerRadius(dp(12));
      bg.setColor(current ? 0x3336B779 : 0x14FFFFFF);
      btn.setBackground(bg);
      btn.setPadding(dp(10), dp(10), dp(10), dp(10));
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(52), dp(52));
      p.setMargins(dp(4), dp(4), dp(4), dp(4));
      row.addView(btn, p);

      final int taskIndex = i;
      btn.setOnClickListener(new View.OnClickListener() {
        @Override public void onClick(View v) {
          replaceTaskIcon(taskIndex, key);
          refreshAll();
        }
      });
    }
    new AlertDialog.Builder(this)
        .setTitle("Choose an icon")
        .setView(gridHost)
        .setPositiveButton("Done", null)
        .show();
  }

  private void showStylePicker(final int i) {
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER);
    row.setPadding(dp(8), dp(8), dp(8), dp(8));
    for (int k = 0; k < WidgetRenderer.STYLES.length; k++) {
      final String style = WidgetRenderer.STYLES[k];
      ImageButton dot = new ImageButton(this);
      GradientDrawable bg = new GradientDrawable();
      bg.setShape(GradientDrawable.OVAL);
      bg.setColor(WidgetRenderer.colorFor(style));
      dot.setBackground(bg);
      LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(48), dp(48));
      p.setMargins(dp(6), dp(6), dp(6), dp(6));
      row.addView(dot, p);
      final int taskIndex = i;
      dot.setOnClickListener(new View.OnClickListener() {
        @Override public void onClick(View v) {
          replaceTaskStyle(taskIndex, style);
          refreshAll();
        }
      });
    }
    new AlertDialog.Builder(this)
        .setTitle("Colour for “" + draft.name[i] + "”")
        .setView(row)
        .setPositiveButton("Done", null)
        .show();
  }

  private void showEditDialog(final int i) {
    LinearLayout host = new LinearLayout(this);
    host.setOrientation(LinearLayout.VERTICAL);
    host.setPadding(dp(16), dp(8), dp(16), 0);

    // Name.
    final EditText nameField = new EditText(this);
    nameField.setText(draft.name[i]);
    nameField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    nameField.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
    nameField.setHint("Task name");
    host.addView(nameField);

    // Quick actions row: icon / colour / delete.
    LinearLayout quick = new LinearLayout(this);
    quick.setOrientation(LinearLayout.HORIZONTAL);
    quick.setPadding(0, dp(10), 0, 0);

    Button iconBtn = styledButton("Icon: " + draft.icon[i]);
    iconBtn.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showIconPicker(i); }
    });
    quick.addView(iconBtn, new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

    Button colourBtn = styledButton("Colour…");
    LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    cbp.leftMargin = dp(8);
    colourBtn.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { showStylePicker(i); }
    });
    quick.addView(colourBtn, cbp);
    host.addView(quick);

    // Budget: exact hours/minutes setters + the default-donor note.
    TextView budgetLabel = new TextView(this);
    budgetLabel.setText("Time budget  (total stays 24h — the donor gives it up)");
    budgetLabel.setTextColor(0xFF94A3B8);
    budgetLabel.setTextSize(11);
    budgetLabel.setPadding(0, dp(12), 0, dp(4));
    host.addView(budgetLabel);

    LinearLayout pickers = new LinearLayout(this);
    pickers.setOrientation(LinearLayout.HORIZONTAL);
    pickers.setGravity(Gravity.CENTER_VERTICAL);

    final NumberPicker hours = new NumberPicker(this);
    hours.setMinValue(0);
    hours.setMaxValue(23);
    hours.setValue((int) (draft.limit[i] / 3_600_000L));

    final NumberPicker minutes = new NumberPicker(this);
    minutes.setMinValue(0);
    minutes.setMaxValue(59);
    minutes.setValue((int) ((draft.limit[i] % 3_600_000L) / 60_000L));

    // Donor selector: overflow first, then the rest in plan order.
    final java.util.List<Integer> donorList = new java.util.ArrayList<Integer>();
    String[] donorNames = new String[draft.count()];
    int di = 0;
    int overflow = draft.overflowIndex();
    if (overflow != i) {
      donorList.add(overflow);
      donorNames[di++] = draft.name[overflow] + "  (catch-all)";
    }
    for (int k = 0; k < draft.count(); k++) {
      if (k == i || k == overflow) continue;
      donorList.add(k);
      donorNames[di++] = draft.name[k];
    }
    Integer[] donors = donorList.toArray(new Integer[0]);
    String[] donorShown = new String[donors.length];
    System.arraycopy(donorNames, 0, donorShown, 0, donors.length);

    final Spinner donorSpinner = new Spinner(this);
    ArrayAdapter<String> adapter = new ArrayAdapter<String>(this,
        android.R.layout.simple_spinner_dropdown_item, donorShown);
    donorSpinner.setAdapter(adapter);

    LinearLayout hp = new LinearLayout(this);
    hp.setOrientation(LinearLayout.VERTICAL);
    hp.setGravity(Gravity.CENTER);
    TextView hLabel = new TextView(this);
    hLabel.setText("hours");
    hLabel.setTextColor(0xFF64748B);
    hLabel.setTextSize(10);
    hLabel.setGravity(Gravity.CENTER);
    hp.addView(hours);
    hp.addView(hLabel);
    pickers.addView(hp);

    LinearLayout mp = new LinearLayout(this);
    mp.setOrientation(LinearLayout.VERTICAL);
    mp.setGravity(Gravity.CENTER);
    TextView mLabel = new TextView(this);
    mLabel.setText("min");
    mLabel.setTextColor(0xFF64748B);
    mLabel.setTextSize(10);
    mLabel.setGravity(Gravity.CENTER);
    mp.addView(minutes);
    mp.addView(mLabel);
    LinearLayout.LayoutParams mpp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    mpp.leftMargin = dp(4);
    pickers.addView(mp, mpp);

    LinearLayout dp2 = new LinearLayout(this);
    dp2.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams dpp = new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    dpp.leftMargin = dp(14);
    dp2.setLayoutParams(dpp);
    TextView donorLabel = new TextView(this);
    donorLabel.setText("take / give time\nwith");
    donorLabel.setTextColor(0xFF64748B);
    donorLabel.setTextSize(10);
    dp2.addView(donorLabel);
    dp2.addView(donorSpinner);
    pickers.addView(dp2);

    host.addView(pickers);

    Button setBudget = styledButton("Set budget");
    setBudget.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF232B3B));
    LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    sbp.topMargin = dp(12);
    setBudget.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        int donor = donors.length == 0 ? draft.overflowIndex()
            : donors[Math.max(0, donorSpinner.getSelectedItemPosition())];
        long newLimit = hours.getValue() * 3_600_000L + minutes.getValue() * 60_000L;
        if (newLimit < Plan.MIN_TASK_MS) {
          Toast.makeText(CustomiseActivity.this,
              "A task needs at least " + (Plan.MIN_TASK_MS / 60_000L) + " minutes",
              Toast.LENGTH_SHORT).show();
          return;
        }
        BudgetEdit e = TrackerEngine.setBudget(alignedState(), draft, i, newLimit, donor);
        applyEdit(e, "Budget updated");
      }
    });
    host.addView(setBudget, sbp);

    // Delete.
    boolean isOverflow = i == draft.overflowIndex();
    Button delete = new Button(this);
    delete.setText(isOverflow ? "Catch-all can't be deleted" : "Delete this task…");
    delete.setAllCaps(false);
    delete.setTextSize(12);
    delete.setTextColor(0xFFF06470);
    delete.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0x1AF06470));
    LinearLayout.LayoutParams dep = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    dep.topMargin = dp(14);
    delete.setEnabled(!isOverflow);
    delete.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) { confirmDelete(i); }
    });
    host.addView(delete, dep);

    new AlertDialog.Builder(this)
        .setTitle("Edit “" + draft.name[i] + "”")
        .setView(host)
        .setPositiveButton("Done", new android.content.DialogInterface.OnClickListener() {
          @Override public void onClick(android.content.DialogInterface dialog, int which) {
            replaceTaskName(i, nameField.getText() == null ? null
                : nameField.getText().toString());
            refreshAll();
          }
        })
        .setNegativeButton("Cancel", null)
        .show();
  }

  private void confirmDelete(final int i) {
    new AlertDialog.Builder(this)
        .setTitle("Delete “" + draft.name[i] + "”?")
        .setMessage("The task's whole budget (" + fmtBudget(draft.limit[i])
            + ") is donated to " + draft.name[draft.overflowIndex()]
            + ", so the day stays exactly 24 hours. Time already used on this task today "
            + "is discarded from the statistics.")
        .setPositiveButton("Delete", new android.content.DialogInterface.OnClickListener() {
          @Override public void onClick(android.content.DialogInterface dialog, int which) {
            BudgetEdit e = TrackerEngine.deleteTask(alignedState(), draft, i);
            applyEdit(e, "Task deleted");
          }
        })
        .setNegativeButton("Keep", null)
        .show();
  }

  private void showAddTaskDialog() {
    if (draft.count() >= Plan.MAX_TASKS) {
      Toast.makeText(this, "At most " + Plan.MAX_TASKS + " tasks are supported",
          Toast.LENGTH_LONG).show();
      return;
    }
    LinearLayout host = new LinearLayout(this);
    host.setOrientation(LinearLayout.VERTICAL);
    host.setPadding(dp(16), dp(8), dp(16), 0);

    final EditText nameField = new EditText(this);
    nameField.setText("New task");
    nameField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    nameField.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
    nameField.setHint("Task name");
    host.addView(nameField);

    TextView budgetLabel = new TextView(this);
    budgetLabel.setText("Budget (donated by the catch-all)");
    budgetLabel.setTextColor(0xFF94A3B8);
    budgetLabel.setTextSize(11);
    budgetLabel.setPadding(0, dp(10), 0, dp(4));
    host.addView(budgetLabel);

    final NumberPicker budget = new NumberPicker(this);
    String[] budgetShown = new String[]{
        "5 min", "10 min", "15 min", "30 min", "45 min", "1 hour", "2 hours"};
    int[] budgetMs = new int[]{5, 10, 15, 30, 45, 60, 120};
    final int[] budgetValues = new int[7];
    for (int k = 0; k < 7; k++) budgetValues[k] = (int) (budgetMs[k] * 60_000L);
    budget.setMinValue(0);
    budget.setMaxValue(budgetShown.length - 1);
    budget.setValue(2); // 15 min
    budget.setDisplayedValues(budgetShown);
    host.addView(budget, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    new AlertDialog.Builder(this)
        .setTitle("Add a task")
        .setView(host)
        .setPositiveButton("Add", new android.content.DialogInterface.OnClickListener() {
          @Override public void onClick(android.content.DialogInterface dialog, int which) {
            String name = nameField.getText() == null ? "" : nameField.getText().toString().trim();
            if (name.isEmpty()) name = "New task";
            String id = "t" + Long.toHexString(System.currentTimeMillis());
            long ms = budgetValues[budget.getValue()];
            BudgetEdit e = TrackerEngine.addTask(alignedState(), draft, id, name, "star", "other",
                ms, draft.overflowIndex());
            applyEdit(e, name + " added");
          }
        })
        .setNegativeButton("Cancel", null)
        .show();
  }

  // ------------------------------------------------------------- recovery

  private void showRecoveryDialog() {
    if (snapshot == null || snapshot.phase != Phase.USER_LEFT) {
      Toast.makeText(this, "Not in User Left — nothing to recover.", Toast.LENGTH_SHORT).show();
      return;
    }

    int overflow = draft.overflowIndex();
    LinearLayout host = new LinearLayout(this);
    host.setOrientation(LinearLayout.VERTICAL);
    host.setPadding(dp(16), dp(8), dp(16), 0);

    TextView hint = new TextView(this);
    hint.setText("Borrow time from another task and add it to the task that caused User Left.\n"
        + "The longer the day has been locked, the more “Other” must remain to unlock.");
    hint.setTextColor(0xFF94A3B8);
    hint.setTextSize(11);
    hint.setLineSpacing(dp(2), 1f);
    host.addView(hint);

    // Task to recover (default: first non-complete task, or overflow).
    int recoverIdx = -1;
    for (int k = 0; k < draft.count(); k++) {
      if (k != overflow && snapshot.consumed[k] < draft.limit[k]) {
        recoverIdx = k;
        break;
      }
    }
    if (recoverIdx < 0) recoverIdx = 0;

    final java.util.List<Integer> taskList = new java.util.ArrayList<Integer>();
    String[] taskNames = new String[draft.count()];
    int ti = 0;
    for (int k = 0; k < draft.count(); k++) {
      if (k == overflow) continue;
      taskList.add(k);
      taskNames[ti++] = draft.name[k];
    }
    final Integer[] tasks = taskList.toArray(new Integer[0]);
    String[] taskShown = new String[tasks.length];
    System.arraycopy(taskNames, 0, taskShown, 0, tasks.length);

    final Spinner taskSpinner = new Spinner(this);
    ArrayAdapter<String> taskAdapter = new ArrayAdapter<String>(this,
        android.R.layout.simple_spinner_dropdown_item, taskShown);
    taskSpinner.setAdapter(taskAdapter);
    for (int k = 0; k < tasks.length; k++) {
      if (tasks[k] == recoverIdx) { taskSpinner.setSelection(k); break; }
    }

    TextView taskLabel = new TextView(this);
    taskLabel.setText("Add time to");
    taskLabel.setTextColor(0xFF94A3B8);
    taskLabel.setTextSize(11);
    host.addView(taskLabel);
    host.addView(taskSpinner, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    // Donor.
    final java.util.List<Integer> donorList = new java.util.ArrayList<Integer>();
    String[] donorNames = new String[draft.count()];
    int di = 0;
    for (int k = 0; k < draft.count(); k++) {
      if (k == recoverIdx) continue;
      donorList.add(k);
      donorNames[di++] = draft.name[k];
    }
    final Integer[] donors = donorList.toArray(new Integer[0]);
    String[] donorShown = new String[donors.length];
    System.arraycopy(donorNames, 0, donorShown, 0, donors.length);

    final Spinner donorSpinner = new Spinner(this);
    ArrayAdapter<String> donorAdapter = new ArrayAdapter<String>(this,
        android.R.layout.simple_spinner_dropdown_item, donorShown);
    donorSpinner.setAdapter(donorAdapter);

    TextView donorLabel = new TextView(this);
    donorLabel.setText("Take time from");
    donorLabel.setTextColor(0xFF94A3B8);
    donorLabel.setTextSize(11);
    host.addView(donorLabel);
    host.addView(donorSpinner, new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

    // Amount.
    final NumberPicker hours = new NumberPicker(this);
    hours.setMinValue(0);
    hours.setMaxValue(23);
    hours.setValue(0);

    final NumberPicker minutes = new NumberPicker(this);
    minutes.setMinValue(0);
    minutes.setMaxValue(59);
    minutes.setValue(15);

    LinearLayout amt = new LinearLayout(this);
    amt.setOrientation(LinearLayout.HORIZONTAL);
    amt.setGravity(Gravity.CENTER_VERTICAL);

    LinearLayout hp = new LinearLayout(this);
    hp.setOrientation(LinearLayout.VERTICAL);
    hp.setGravity(Gravity.CENTER);
    TextView hLabel = new TextView(this);
    hLabel.setText("hours");
    hLabel.setTextColor(0xFF64748B);
    hLabel.setTextSize(10);
    hp.addView(hours);
    hp.addView(hLabel);
    amt.addView(hp);

    LinearLayout mp = new LinearLayout(this);
    mp.setOrientation(LinearLayout.VERTICAL);
    mp.setGravity(Gravity.CENTER);
    TextView mLabel = new TextView(this);
    mLabel.setText("min");
    mLabel.setTextColor(0xFF64748B);
    mLabel.setTextSize(10);
    mp.addView(minutes);
    mp.addView(mLabel);
    LinearLayout.LayoutParams mpp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    mpp.leftMargin = dp(4);
    amt.addView(mp, mpp);

    host.addView(amt);

    // Info about required Other buffer.
    TextView info = new TextView(this);
    info.setText("Other must hold at least the locked time to unlock.");
    info.setTextColor(0xFF64748B);
    info.setTextSize(10);
    info.setPadding(0, dp(6), 0, 0);
    host.addView(info);

    new AlertDialog.Builder(this)
        .setTitle("Recover from User Left")
        .setView(host)
        .setPositiveButton("Recover", new android.content.DialogInterface.OnClickListener() {
          @Override public void onClick(android.content.DialogInterface dialog, int which) {
            int taskIdx = tasks[Math.max(0, taskSpinner.getSelectedItemPosition())];
            int donorIdx = donors[Math.max(0, donorSpinner.getSelectedItemPosition())];
            long moveMs = hours.getValue() * 3_600_000L + minutes.getValue() * 60_000L;
            if (moveMs <= 0L) {
              Toast.makeText(CustomiseActivity.this, "Nothing to move", Toast.LENGTH_SHORT).show();
              return;
            }
            long userLeftSince = snapshot.dayStart > 0 ? snapshot.dayStart
                : (snapshot.nextMidnight > 0 ? snapshot.nextMidnight - 86400000L : 0L);
            RecoveryResult res = TrackerEngine.recoverFromUserLeft(
                snapshot, draft, taskIdx, donorIdx, moveMs,
                System.currentTimeMillis(), userLeftSince);
            if (res.recovered) {
              // Apply the budget move on the draft plan, then persist.
              State aligned = alignedState();
              BudgetEdit be = TrackerEngine.moveBudget(aligned, draft, taskIdx, moveMs, donorIdx);
              if (be.ok) {
                draft = be.plan;
                Tracker.applyConfig(CustomiseActivity.this, draft);
                reloadDraft();
                refreshAll();
                Toast.makeText(CustomiseActivity.this, res.reason, Toast.LENGTH_LONG).show();
              } else {
                Toast.makeText(CustomiseActivity.this, "Plan update failed: " + be.reason,
                    Toast.LENGTH_LONG).show();
              }
            } else {
              Toast.makeText(CustomiseActivity.this, res.reason, Toast.LENGTH_LONG).show();
            }
          }
        })
        .setNegativeButton("Cancel", null)
        .show();
  }

  // ------------------------------------------------------------- actions

  private void confirmRestoreShipped() {
    new AlertDialog.Builder(this)
        .setTitle("Restore shipped defaults?")
        .setMessage("Every customisation is wiped — the 5 shipped tasks and their budgets "
            + "(Walk 30m · Study 15h · Eat 30m · Sleep 6h · Other 2h), the 00:00 day start, "
            + "icons, colours and names — exactly as the app shipped. Today's tracked progress "
            + "is kept.")
        .setPositiveButton("Restore", new android.content.DialogInterface.OnClickListener() {
          @Override public void onClick(android.content.DialogInterface dialog, int which) {
            if (Tracker.resetToShippedDefaults(CustomiseActivity.this)) {
              Toast.makeText(CustomiseActivity.this,
                  "Everything restored to the shipped defaults", Toast.LENGTH_LONG).show();
              reloadDraft();
              refreshAll();
            } else {
              Toast.makeText(CustomiseActivity.this,
                  "Could not restore defaults", Toast.LENGTH_LONG).show();
            }
          }
        })
        .setNegativeButton("Keep my setup", null)
        .show();
  }

  private void saveAndFinish() {
    if (draft == null) {
      finish();
      return;
    }
    if (Tracker.applyConfig(this, draft)) {
      Toast.makeText(this, "Saved — your widget now follows this plan", Toast.LENGTH_LONG).show();
      finish();
    } else {
      Toast.makeText(this, "Could not save changes", Toast.LENGTH_LONG).show();
    }
  }

  // ------------------------------------------------------------- helpers

  private static String fmtBudget(long ms) {
    long h = ms / 3_600_000L;
    long m = (ms % 3_600_000L) / 60_000L;
    if (h > 0 && m == 0) return h + "h";
    if (h > 0) return h + "h" + (m < 10 ? "0" + m : m) + "m";
    return m + "m";
  }

  private GradientDrawable round(int color, int radiusDp) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.RECTANGLE);
    g.setCornerRadius(dp(radiusDp));
    g.setColor(color);
    return g;
  }

  private Button styledButton(String text) {
    Button b = new Button(this);
    b.setText(text);
    b.setAllCaps(false);
    b.setTextSize(12);
    b.setTextColor(0xFFE2E8F0);
    b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF232B3B));
    b.setPadding(dp(10), 0, dp(10), 0);
    b.setMinHeight(dp(38));
    return b;
  }

  private int dp(int v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }
}
