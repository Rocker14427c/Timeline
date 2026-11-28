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
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.SpinnerAdapter;
import android.widget.ArrayAdapter;
import android.widget.NumberPicker.OnValueChangeListener;
import android.widget.TextView;
import android.widget.Toast;

import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.Plan;
import com.timeline24.tracker.core.TrackerEngine;
import com.timeline24.tracker.core.TrackerEngine.BudgetEdit;
import com.timeline24.tracker.core.TrackerEngine.State;

/**
 * In-app customisation screen — the reason the app can serve a large, varied user base.
 *
 * <p>Everything in the shipped tracker is editable here, and every edit <b>keeps the 24 h
 * budget constant</b>: extra time is never created, it is always donated from (or returned
 * to) another task's whole <i>remaining</i> time — time already spent today can never be
 * taken back. Deleting a task donates its entire budget to the catch-all ("Other" by
 * default). Adding a task donates budget from it likewise.
 *
 * <p>The changes are applied to an in-memory draft and only persisted on
 * <b>Save changes</b>, where they take effect immediately — even mid-task, even mid-day.
 * <b>Restore shipped defaults</b> wipes every customisation (tasks, names, icons, colours,
 * budgets, day boundary) and puts back exactly what the app shipped with, then re-renders
 * the screen and the widget.
 */
public class CustomiseActivity extends Activity {

  private static final int STEP_MS = 15 * 60_000; // quick −/+ step on the task rows

  private ScrollView scroll;
  private LinearLayout taskHost;
  private TextView totalLine;
  private TextView boundaryValue;

  /** In-memory draft being edited; only persisted via SAVE CHANGES. */
  private Plan draft;
  /** Consumed-time snapshot used for donation caps; refreshed whenever the screen loads. */
  private State snapshot;
  /**
   * Consumed time re-aligned to the DRAFT after every add/delete (id-keyed), because the
   * engine read paths index consumed time positionally. Kept in sync with {@code draft}.
   */
  private long[] workConsumed;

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
    workConsumed = snapshot != null && snapshot.consumed != null
        ? snapshot.consumed.clone() : new long[draft.count()];
  }

  // ------------------------------------------------------------- UI building

  private void buildUi() {
    scroll = new ScrollView(this);
    scroll.setBackgroundColor(0xFF151923);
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
    label(root, "TASKS  ·  tap a task to edit everything about it");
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
    l.setLetterSpacing(0.15f);
    l.setPadding(0, dp(20), 0, dp(4));
    root.addView(l);
  }

  /** Re-renders every row from the draft + the summary line (keeps scroll position). */
  private void refreshAll() {
    boundaryValue.setText(Fmt.minuteOfDay(draft.boundaryMinute));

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
  }

  private View buildTaskRow(final int i) {
    boolean isOverflow = i == draft.overflowIndex();

    LinearLayout card = new LinearLayout(this);
    card.setOrientation(LinearLayout.HORIZONTAL);
    card.setGravity(Gravity.CENTER_VERTICAL);
    card.setBackground(round(0x0DFFFFFF, 14));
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

    long used = workConsumed != null && i < workConsumed.length ? workConsumed[i] : 0L;
    long left = Math.max(0L, draft.limit[i] - used);
    TextView times = new TextView(this);
    times.setText(fmtBudget(draft.limit[i]) + " budget · used " + Fmt.hm(used)
        + " · " + Fmt.hm(left) + " left");
    times.setTextColor(0xFF8A94AB);
    times.setTextSize(10);
    times.setPadding(0, dp(2), 0, 0);
    mid.addView(times);
    card.addView(mid);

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
    return best; // may be -1 → moveBudget reports a proper failure
  }

  private long consumedOf(int i) {
    return workConsumed != null && i < workConsumed.length ? workConsumed[i] : 0L;
  }

  private static int indexOfTask(String[] ids, String id) {
    for (int i = 0; i < ids.length; i++) {
      if (ids[i].equals(id)) return i;
    }
    return -1;
  }

  /** A throwaway engine-facing view of {@link #workConsumed}, aligned to {@code draft}. */
  private State alignedState() {
    State s = new State();
    if (workConsumed != null) {
      s.consumed = workConsumed.clone();
    }
    return s;
  }

  private void quickStep(int taskIndex, int deltaMs) {
    applyEdit(TrackerEngine.moveBudget(alignedState(), draft, taskIndex, deltaMs,
        defaultDonorFor(taskIndex)), null);
  }

  private void applyEdit(BudgetEdit e, String prefix) {
    if (e.ok) {
      Plan oldDraft = draft;
      long[] nc = new long[e.plan.count()];
      for (int i = 0; i < e.plan.count(); i++) {
        int oldIdx = indexOfTask(oldDraft.id, e.plan.id[i]);
        nc[i] = oldIdx >= 0 && workConsumed != null && oldIdx < workConsumed.length
            ? Math.min(Math.max(0L, workConsumed[oldIdx]), e.plan.limit[i]) : 0L;
      }
      workConsumed = nc;
      draft = e.plan;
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
        draft.boundaryMinute, draft.overflowId, draft.autoStartId);
  }

  private void replaceTaskIcon(int i, String iconKey) {
    String[] icons = draft.icon.clone();
    icons[i] = iconKey;
    draft = new Plan(draft.id, draft.name, icons, draft.style, draft.limit,
        draft.boundaryMinute, draft.overflowId, draft.autoStartId);
  }

  private void replaceTaskStyle(int i, String style) {
    String[] styles = draft.style.clone();
    styles[i] = style;
    draft = new Plan(draft.id, draft.name, draft.icon, styles, draft.limit,
        draft.boundaryMinute, draft.overflowId, draft.autoStartId);
  }

  private void pickBoundary() {
    int minute = draft.boundaryMinute;
    TimePickerDialog dlg = new TimePickerDialog(this,
        new TimePickerDialog.OnTimeSetListener() {
          @Override public void onTimeSet(android.widget.TimePicker view, int hour, int minute) {
            int m = hour * 60 + minute; // plan clamps to 0..1439
            draft = new Plan(draft.id, draft.name, draft.icon, draft.style, draft.limit,
                m, draft.overflowId, draft.autoStartId);
            refreshAll();
            Toast.makeText(CustomiseActivity.this,
                "Day will start at " + Fmt.minuteOfDay(draft.boundaryMinute) + " from now on",
                Toast.LENGTH_SHORT).show();
          }
        }, minute / 60, minute % 60, true);
    dlg.show();
  }

  // ------------------------------------------------------------- dialogs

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
        applyEdit(TrackerEngine.setBudget(alignedState(), draft, i, newLimit, donor),
            "Budget updated");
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
            applyEdit(TrackerEngine.deleteTask(alignedState(), draft, i), "Task deleted");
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
            applyEdit(TrackerEngine.addTask(alignedState(), draft, id, name, "star", "other",
                ms, draft.overflowIndex()), name + " added");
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
