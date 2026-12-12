package com.timeline24.tracker.ui;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.timeline24.tracker.R;
import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.Palette;
import com.timeline24.tracker.core.Reports;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Task;
import com.timeline24.tracker.Tracker;

import java.util.ArrayList;

/**
 * Today: the live hero, the 24-hour ring, quick actions and the task list.
 *
 * <p>Repainting is split in two on purpose. {@link #tick} runs every second while the
 * destination is visible and only writes text, colours and progress — the view tree is built once
 * and rows are rebuilt only when the schedule's shape actually changes ({@link #signature}).
 * Every number shown is derived from timestamps, never from counted ticks.
 */
public final class TodayScreen extends Screen {

  /** One task row and the views that get repainted each second. */
  private static final class Row {
    String id;
    LinearLayout root;
    LinearLayout iconHost;
    TextView name;
    TextView meta;
    TextView state;
    ProgressBar bar;
    ImageView noteFlag;
  }

  private TextView dateHeadline;
  private LinearLayout recoveredNote;
  private LinearLayout heroCard;
  private LinearLayout heroIcon;
  private TextView heroName;
  private TextView heroStatus;
  private TextView heroCountdown;
  private TextView heroCaption;
  private SegmentsView segments;
  private TextView partLabel;
  private ProgressBar heroBar;
  private TextView heroUsed;
  private TextView heroLeft;

  private RingView ring;
  private TextView ringPercent;
  private TextView ringCaption;
  private TextView ringReset;
  private TextView streakChip;

  private TextView switchButton;
  private TextView recoverButton;
  private TextView customizeButton;

  private LinearLayout listHost;
  private TextView listBudget;
  private final ArrayList<Row> rows = new ArrayList<Row>();
  private String builtSignature = "";

  public TodayScreen(Host host) {
    super(host);
  }

  // ------------------------------------------------------------------ build

  @Override
  protected void build(LinearLayout root) {
    Activity c = activity();
    Ds ds = ds();

    // rebuild() detaches the old tree, so the row holders and the signature that guards them
    // have to be dropped here or bind() would repaint views that are no longer on screen.
    rows.clear();
    builtSignature = "";

    add(root, ds.eyebrow(c, s(R.string.today_eyebrow)));
    dateHeadline = ds.headline(c, "");
    LinearLayout.LayoutParams headlineParams = Widgets.fill();
    headlineParams.topMargin = ds.dp(Ds.S1);
    root.addView(dateHeadline, headlineParams);

    // Shown once when the mirror rescued an unreadable payload; dismissible.
    recoveredNote = Widgets.card(c, ds);
    recoveredNote.setBackground(ds.tonal(Ds.RADIUS_CARD, ds.negative, 0.14f));
    TextView noteText = ds.text(c, s(R.string.state_recovered_note), Ds.TEXT_LABEL,
        ds.textPrimary, false);
    ImageView noteClose = Widgets.iconButton(c, ds, R.drawable.ic_close, ds.textSecondary,
        s(R.string.cd_close_sheet));
    noteClose.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        Prefs.setStateRecovered(activity(), false);
        recoveredNote.setVisibility(View.GONE);
      }
    });
    LinearLayout noteRow = Widgets.row(c, ds);
    noteRow.addView(noteText, Widgets.weight(1f));
    noteRow.addView(noteClose, new LinearLayout.LayoutParams(ds.dp(48), ds.dp(48)));
    recoveredNote.addView(noteRow, Widgets.fill());
    recoveredNote.setVisibility(View.GONE);
    LinearLayout.LayoutParams noteParams = Widgets.fill();
    noteParams.topMargin = ds.dp(Ds.S3);
    root.addView(recoveredNote, noteParams);

    addGap(root, Ds.S4);
    buildHero(root);
    addGap(root, Ds.S4);
    buildDayRing(root);
    addGap(root, Ds.S4);
    buildQuickActions(root);
    addGap(root, Ds.S5);
    buildTaskList(root);
    addGap(root, Ds.S5);
    buildWidgetHint(root);
  }

  private void buildHero(LinearLayout root) {
    Activity c = activity();
    Ds ds = ds();
    heroCard = Widgets.heroCard(c, ds);

    heroCard.addView(ds.eyebrow(c, s(R.string.hero_active)), Widgets.fill());

    LinearLayout line = Widgets.row(c, ds);
    LinearLayout.LayoutParams lineParams = Widgets.fill();
    lineParams.topMargin = ds.dp(Ds.S3);
    heroIcon = Widgets.iconCircle(c, ds, R.drawable.ic_clock, ds.accent, 46f);
    line.addView(heroIcon, new LinearLayout.LayoutParams(ds.dp(46), ds.dp(46)));

    LinearLayout titles = new LinearLayout(c);
    titles.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    titleParams.leftMargin = ds.dp(Ds.S4);
    titleParams.rightMargin = ds.dp(Ds.S3);
    heroName = ds.title(c, "");
    titles.addView(heroName, Widgets.fill());
    heroStatus = ds.text(c, "", Ds.TEXT_LABEL, ds.textSecondary, false);
    heroStatus.setPaddingRelative(0, ds.dp(Ds.S1), 0, 0);
    titles.addView(heroStatus, Widgets.fill());
    line.addView(titles, titleParams);

    LinearLayout clockBlock = new LinearLayout(c);
    clockBlock.setOrientation(LinearLayout.VERTICAL);
    clockBlock.setGravity(Gravity.END);
    heroCountdown = ds.text(c, "00:00:00", Ds.TEXT_TITLE, ds.accent, true);
    heroCountdown.setGravity(Gravity.END);
    clockBlock.addView(heroCountdown, Widgets.fill());
    heroCaption = ds.text(c, "", Ds.TEXT_EYEBROW, ds.textMuted, false);
    heroCaption.setGravity(Gravity.END);
    clockBlock.addView(heroCaption, Widgets.fill());
    line.addView(clockBlock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT));
    heroCard.addView(line, lineParams);

    // Split parts, only meaningful while a split task runs.
    segments = new SegmentsView(c);
    LinearLayout.LayoutParams segmentParams = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ds.dp(8));
    segmentParams.topMargin = ds.dp(Ds.S4);
    heroCard.addView(segments, segmentParams);
    partLabel = ds.text(c, "", Ds.TEXT_EYEBROW, ds.textMuted, false);
    LinearLayout.LayoutParams partParams = Widgets.fill();
    partParams.topMargin = ds.dp(Ds.S2);
    heroCard.addView(partLabel, partParams);

    heroBar = Widgets.bar(c, ds, ds.accent, 8f);
    LinearLayout.LayoutParams barParams = Widgets.fill();
    barParams.topMargin = ds.dp(Ds.S4);
    heroCard.addView(heroBar, barParams);

    LinearLayout foot = Widgets.row(c, ds);
    LinearLayout.LayoutParams footParams = Widgets.fill();
    footParams.topMargin = ds.dp(Ds.S2);
    heroUsed = ds.text(c, "", Ds.TEXT_LABEL, ds.textMuted, false);
    foot.addView(heroUsed, Widgets.weight(1f));
    heroLeft = ds.text(c, "", Ds.TEXT_LABEL, ds.textSecondary, true);
    heroLeft.setGravity(Gravity.END);
    foot.addView(heroLeft, Widgets.weight(1f));
    heroCard.addView(foot, footParams);

    root.addView(heroCard, Widgets.fill());
  }

  private void buildDayRing(LinearLayout root) {
    Activity c = activity();
    Ds ds = ds();
    LinearLayout card = Widgets.card(c, ds);

    LinearLayout line = Widgets.row(c, ds);
    FrameLayout ringHost = new FrameLayout(c);
    ring = new RingView(c);
    ringHost.addView(ring, new FrameLayout.LayoutParams(ds.dp(96), ds.dp(96)));
    LinearLayout centre = new LinearLayout(c);
    centre.setOrientation(LinearLayout.VERTICAL);
    centre.setGravity(Gravity.CENTER);
    ringPercent = ds.text(c, "", Ds.TEXT_TITLE, ds.textPrimary, true);
    ringPercent.setGravity(Gravity.CENTER);
    centre.addView(ringPercent, Widgets.fill());
    ringCaption = ds.text(c, "", Ds.TEXT_EYEBROW, ds.textMuted, false);
    ringCaption.setGravity(Gravity.CENTER);
    centre.addView(ringCaption, Widgets.fill());
    FrameLayout.LayoutParams centreParams = new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    centreParams.gravity = Gravity.CENTER;
    ringHost.addView(centre, centreParams);
    ring.setContentDescription(s(R.string.cd_day_ring));
    line.addView(ringHost, new LinearLayout.LayoutParams(ds.dp(96), ds.dp(96)));

    LinearLayout side = new LinearLayout(c);
    side.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams sideParams = new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    sideParams.leftMargin = ds.dp(Ds.S4);
    streakChip = Widgets.choiceChip(c, ds, s(R.string.streak_none), false);
    streakChip.setClickable(false);
    streakChip.setFocusable(false);
    LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    side.addView(streakChip, chipParams);
    ringReset = ds.text(c, "", Ds.TEXT_LABEL, ds.textSecondary, false);
    ringReset.setPaddingRelative(0, ds.dp(Ds.S3), 0, 0);
    side.addView(ringReset, Widgets.fill());
    line.addView(side, sideParams);
    card.addView(line, Widgets.fill());
    root.addView(card, Widgets.fill());
  }

  private void buildQuickActions(LinearLayout root) {
    Activity c = activity();
    Ds ds = ds();
    LinearLayout card = Widgets.card(c, ds);
    card.addView(ds.eyebrow(c, s(R.string.quick_actions)), Widgets.fill());

    LinearLayout line = Widgets.row(c, ds);
    LinearLayout.LayoutParams lineParams = Widgets.fill();
    lineParams.topMargin = ds.dp(Ds.S3);

    switchButton = Widgets.tonalButton(c, ds, s(R.string.action_switch), ds.accent);
    switchButton.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        host.haptic(view);
        switchToNext();
      }
    });
    line.addView(switchButton, Widgets.weight(1f));

    recoverButton = Widgets.tonalButton(c, ds, s(R.string.recover_time), ds.textSecondary);
    LinearLayout.LayoutParams recoverParams = Widgets.weight(1f);
    recoverParams.leftMargin = ds.dp(Ds.S2);
    recoverButton.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        host.haptic(view);
        host.recoverTime();
      }
    });
    line.addView(recoverButton, recoverParams);

    customizeButton = Widgets.textButton(c, ds, s(R.string.open_customize));
    LinearLayout.LayoutParams customizeParams = Widgets.weight(1f);
    customizeParams.leftMargin = ds.dp(Ds.S2);
    customizeButton.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        host.selectTab(1);
      }
    });
    line.addView(customizeButton, customizeParams);

    card.addView(line, lineParams);
    root.addView(card, Widgets.fill());
  }

  private void buildTaskList(LinearLayout root) {
    Activity c = activity();
    Ds ds = ds();
    LinearLayout card = Widgets.card(c, ds);

    LinearLayout header = Widgets.row(c, ds);
    TextView title = ds.eyebrow(c, s(R.string.task_list_title));
    header.addView(title, Widgets.weight(1f));
    listBudget = ds.text(c, "", Ds.TEXT_LABEL, ds.textSecondary, true);
    listBudget.setGravity(Gravity.END);
    header.addView(listBudget, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT));
    card.addView(header, Widgets.fill());

    listHost = new LinearLayout(c);
    listHost.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams listParams = Widgets.fill();
    listParams.topMargin = ds.dp(Ds.S2);
    card.addView(listHost, listParams);

    TextView hint = ds.text(c, s(R.string.reorder_hint), Ds.TEXT_EYEBROW, ds.textMuted, false);
    LinearLayout.LayoutParams hintParams = Widgets.fill();
    hintParams.topMargin = ds.dp(Ds.S3);
    card.addView(hint, hintParams);

    root.addView(card, Widgets.fill());
  }

  /**
   * Asks the launcher to pin the home-screen widget, which is what the card's button says it does.
   * Needs no permission and no network. Returns false when this launcher cannot pin, so the caller
   * can fall back to the widget settings, where the theme and compact mode live.
   */
  private boolean requestPinWidget() {
    try {
      android.appwidget.AppWidgetManager manager =
          android.appwidget.AppWidgetManager.getInstance(activity());
      android.content.ComponentName provider = new android.content.ComponentName(activity(),
          com.timeline24.tracker.MainWidgetProvider.class);
      if (manager == null || !manager.isRequestPinAppWidgetSupported(provider)) return false;
      return manager.requestPinAppWidget(provider, null, null);
    } catch (Throwable ignored) {
      return false;
    }
  }

  private void buildWidgetHint(LinearLayout root) {
    Activity c = activity();
    Ds ds = ds();
    LinearLayout card = Widgets.card(c, ds);
    card.addView(ds.eyebrow(c, s(R.string.widget_preview_label)), Widgets.fill());
    TextView note = ds.text(c, s(R.string.widget_preview_note), Ds.TEXT_LABEL, ds.textSecondary,
        false);
    LinearLayout.LayoutParams noteParams = Widgets.fill();
    noteParams.topMargin = ds.dp(Ds.S2);
    card.addView(note, noteParams);
    TextView add = Widgets.tonalButton(c, ds, s(R.string.add_widget), ds.accent);
    LinearLayout.LayoutParams addParams = Widgets.fill();
    addParams.topMargin = ds.dp(Ds.S3);
    add.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        // The button says "add widget to home screen", so it has to ask the launcher to pin one.
        // It used to switch to the Settings tab, which cannot add a widget either, so the only
        // control on this card did not do the one thing it claimed.
        if (!requestPinWidget()) host.selectTab(3);
      }
    });
    card.addView(add, addParams);
    root.addView(card, Widgets.fill());
  }

  // ------------------------------------------------------------------ bind

  @Override
  public void bind(Data data, long now) {
    if (data == null) return;
    Ds ds = ds();
    Activity c = activity();

    dateHeadline.setText(TimeFmt.dateFull(c, now));
    recoveredNote.setVisibility(Prefs.stateRecovered(c) ? View.VISIBLE : View.GONE);

    String shape = signature(data);
    if (!shape.equals(builtSignature)) {
      builtSignature = shape;
      rebuildRows(data);
    }

    bindHero(data, now);
    bindRing(data, now);
    bindQuickActions(data);
    bindRows(data, now);
  }

  @Override
  public void tick(Data data, long now) {
    if (data == null) return;
    bindHero(data, now);
    bindRing(data, now);
    bindRows(data, now);
  }

  /** Everything that would require new rows; anything else is a repaint. */
  private String signature(Data data) {
    StringBuilder out = new StringBuilder();
    out.append(data.schedule.otherId).append('#').append(data.state.phase.ordinal());
    for (Task task : data.schedule.tasks) {
      out.append('|').append(task.id).append(':').append(task.name).append(':')
          .append(task.durationMinutes).append(':').append(task.icon).append(':')
          .append(task.color).append(':').append(task.notes == null ? "" : task.notes.length())
          .append(':').append(task.isSplit() ? task.partsMinutes.length : 0);
    }
    return out.toString();
  }

  private void bindHero(Data data, long now) {
    Activity c = activity();
    Ds ds = ds();
    Phase phase = data.state.phase;
    String resetClock = TimeFmt.clock(c, RoutineEngine.nextDayStart(now, Prefs.timeZone(),
        data.dayStartHour));
    Task active = data.schedule.find(data.state.activeId);
    Task resume = data.schedule.find(data.state.splitResumeTaskId);
    boolean onBreak = phase == Phase.TRACKING && resume != null && active != null
        && active.id.equals(data.schedule.otherId);

    String title;
    String status;
    long countdownMs;
    String caption;
    if (phase == Phase.WAITING) {
      title = s(R.string.hero_waiting);
      status = s(R.string.status_waiting_first_run, resetClock);
      countdownMs = Math.max(0L, RoutineEngine.nextDayStart(now, Prefs.timeZone(),
          data.dayStartHour) - now);
      caption = s(R.string.hero_starts_in, TimeFmt.hm(countdownMs));
    } else if (phase == Phase.USER_LEFT) {
      title = s(R.string.hero_user_left);
      status = s(R.string.status_user_left, resetClock);
      countdownMs = 0L;
      caption = s(R.string.hero_resets_in, resetClock);
    } else if (phase == Phase.COMPLETED) {
      title = s(R.string.hero_completed);
      status = s(R.string.status_completed, resetClock);
      countdownMs = 0L;
      caption = s(R.string.hero_resets_in, resetClock);
    } else if (onBreak) {
      title = resume.name;
      long breakLeft = Math.max(0L, data.state.splitBreakRemainingMs
          - Math.max(0L, now - data.state.lastSettleWall));
      status = s(R.string.status_break_line, resume.name, Fmt.hm(breakLeft));
      countdownMs = RoutineEngine.liveRemainingMs(data, now);
      caption = s(R.string.hero_next_change, TimeFmt.hm(countdownMs));
    } else if (active != null) {
      title = active.name;
      countdownMs = RoutineEngine.liveRemainingMs(data, now);
      status = s(R.string.status_active_line, active.name, Fmt.hm(countdownMs));
      caption = s(R.string.hero_next_change, TimeFmt.hm(countdownMs));
    } else {
      title = s(R.string.hero_waiting);
      status = s(R.string.status_waiting_first_run, resetClock);
      countdownMs = 0L;
      caption = "";
    }

    heroName.setText(title);
    heroStatus.setText(status);
    heroCountdown.setText(TimeFmt.countdown(countdownMs));
    heroCaption.setText(caption);

    int color = active == null ? ds.accent : Palette.colorOf(active);
    heroCountdown.setTextColor(phase == Phase.TRACKING ? color : ds.textMuted);
    repaintIconCircle(heroIcon, active == null ? RoutineEngine.ICON_OTHER : active.icon, color,
        46f);
    heroCard.setBackground(ds.card(Ds.RADIUS_HERO));

    long consumed = active == null ? 0L : liveConsumed(data, active.id, now);
    long planned = active == null ? 0L : active.durationMinutes * RoutineEngine.MINUTE_MS;
    heroBar.setProgressDrawable(barDrawable(ds, color));
    Widgets.setBarProgress(heroBar, permille(consumed, planned), !Ds.animationsOff(c));
    heroUsed.setText(Fmt.used(consumed, planned));
    heroLeft.setText(active == null ? ""
        : s(R.string.remaining_short, Fmt.hm(Math.max(0L, planned - consumed))));

    // Split parts.
    boolean split = phase == Phase.TRACKING && active != null && active.isSplit();
    segments.setVisibility(split ? View.VISIBLE : View.GONE);
    partLabel.setVisibility(split ? View.VISIBLE : View.GONE);
    if (split) {
      int parts = active.partsMinutes.length;
      int running = RoutineEngine.currentPartIndex(data, active.id);
      long before = 0L;
      for (int i = 0; i < running && i < parts; i++) {
        before += active.partsMinutes[i] * RoutineEngine.MINUTE_MS;
      }
      long partMs = running < parts ? active.partsMinutes[running] * RoutineEngine.MINUTE_MS : 0L;
      float fraction = partMs <= 0L ? 1f : (consumed - before) / (float) partMs;
      segments.setColors(color, Palette.withAlpha(color, 0xBB), ds.track);
      segments.setParts(parts, running, Math.max(0f, Math.min(1f, fraction)));
      partLabel.setText(s(R.string.part_indicator, running + 1, parts));
    }
  }

  private void bindRing(Data data, long now) {
    Activity c = activity();
    Ds ds = ds();
    long tracked = 0L;
    for (Task task : data.schedule.tasks) tracked += liveConsumed(data, task.id, now);
    long dayMs = RoutineEngine.DAY_MINUTES * RoutineEngine.MINUTE_MS;
    int permille = permille(tracked, dayMs);

    ring.setColors(ds.track, ds.accent);
    ring.setProgress(permille);
    ringPercent.setText(s(R.string.day_progress_percent, permille / 10));
    ringCaption.setText(s(R.string.day_progress, Fmt.hm(tracked)));

    int streak = RoutineEngine.visibleStreak(data.history, Prefs.timeZone(), now,
        data.dayStartHour);
    int qualifying = Reports.qualifyingDays(data);
    String chip;
    if (streak >= 3) chip = s(R.string.streak_chip, streak);
    else if (qualifying <= 0) chip = s(R.string.streak_none);
    else chip = s(R.string.streak_progress, qualifying);
    streakChip.setText(chip);
    streakChip.setTextColor(streak >= 3 ? ds.positive : ds.textSecondary);
    streakChip.setContentDescription(chip);

    ringReset.setText(s(R.string.hero_resets_in, TimeFmt.clock(c,
        RoutineEngine.nextDayStart(now, Prefs.timeZone(), data.dayStartHour))));
  }

  private void bindQuickActions(Data data) {
    boolean running = data.state.phase == Phase.TRACKING || data.state.phase == Phase.WAITING;
    switchButton.setAlpha(running && nextTaskId(data) != null ? 1f : 0.4f);
    switchButton.setEnabled(running && nextTaskId(data) != null);
    boolean canRecover = data.state.phase == Phase.USER_LEFT || data.state.unresolvedUserLeft;
    recoverButton.setAlpha(canRecover ? 1f : 0.4f);
    recoverButton.setEnabled(canRecover);
  }

  private void bindRows(Data data, long now) {
    Activity c = activity();
    Ds ds = ds();
    long tracked = 0L;
    for (Task task : data.schedule.tasks) tracked += liveConsumed(data, task.id, now);
    listBudget.setText(s(R.string.day_progress, Fmt.hm(tracked)));

    for (int i = 0; i < rows.size(); i++) {
      Row row = rows.get(i);
      Task task = data.schedule.find(row.id);
      if (task == null) continue;
      int color = Palette.colorOf(task);
      boolean active = RoutineEngine.isActive(data, task.id);
      boolean complete = RoutineEngine.isComplete(data, task.id);
      long consumed = liveConsumed(data, task.id, now);
      long planned = task.durationMinutes * RoutineEngine.MINUTE_MS;

      row.name.setText(task.name);
      row.name.setTextColor(active ? ds.textPrimary : complete ? ds.textMuted : ds.textSecondary);
      row.meta.setText(s(R.string.used_of_total, Fmt.hm(consumed), Fmt.hm(planned)));
      row.state.setText(rowState(data, task));
      row.state.setTextColor(complete ? ds.positive : active ? color : ds.textMuted);
      row.bar.setProgressDrawable(barDrawable(ds, complete ? ds.positive : color));
      Widgets.setBarProgress(row.bar, permille(consumed, planned), !Ds.animationsOff(c));
      row.root.setBackground(active ? ds.tonal(Ds.RADIUS_CARD, color, 0.12f)
          : ds.surface(Ds.RADIUS_CARD, ds.raised));
      row.noteFlag.setVisibility(task.notes == null || task.notes.trim().isEmpty()
          ? View.INVISIBLE : View.VISIBLE);
      row.iconHost.setAlpha(complete && !active ? 0.55f : 1f);
      row.root.setContentDescription(rowDescription(c, data, task, consumed, planned, active,
          complete));
      repaintIconCircle(row.iconHost, task.icon, color, 40f);
    }
  }

  private String rowState(Data data, Task task) {
    if (RoutineEngine.isActive(data, task.id)) return s(R.string.hero_active);
    if (RoutineEngine.isComplete(data, task.id)) return s(R.string.complete_tick);
    return s(R.string.remaining_short, Fmt.hm(RoutineEngine.remainingMs(data, task.id)));
  }

  private String rowDescription(android.content.Context c, Data data, Task task, long consumed,
      long planned, boolean active, boolean complete) {
    StringBuilder out = new StringBuilder();
    out.append(task.name).append(", ").append(Pickers.iconLabel(c, task.icon)).append(", ");
    out.append(s(R.string.used_of_total, Fmt.hm(consumed), Fmt.hm(planned)));
    if (active) out.append(", ").append(s(R.string.hero_active));
    else if (complete) out.append(", ").append(s(R.string.complete_tick));
    if (task.notes != null && !task.notes.trim().isEmpty()) {
      out.append(", ").append(task.notes.trim());
    }
    return out.toString();
  }

  // ------------------------------------------------------------------ rows

  private void rebuildRows(Data data) {
    Activity c = activity();
    Ds ds = ds();
    rows.clear();
    listHost.removeAllViews();
    for (int index = 0; index < data.schedule.tasks.size(); index++) {
      final Task task = data.schedule.tasks.get(index);
      final Row row = new Row();
      row.id = task.id;

      row.root = new LinearLayout(c);
      row.root.setOrientation(LinearLayout.HORIZONTAL);
      row.root.setGravity(Gravity.CENTER_VERTICAL);
      row.root.setBackground(ds.surface(Ds.RADIUS_CARD, ds.raised));
      row.root.setMinimumHeight(ds.dp(64));
      int pad = ds.dp(Ds.S2);
      row.root.setPaddingRelative(pad, ds.dp(Ds.S3), pad, ds.dp(Ds.S3));
      LinearLayout.LayoutParams rootParams = Widgets.fill();
      rootParams.topMargin = ds.dp(Ds.S2);

      final ImageView handle = Widgets.iconButton(c, ds, R.drawable.ic_drag, ds.textMuted,
          s(R.string.cd_drag_handle));
      handle.setLayoutParams(new LinearLayout.LayoutParams(ds.dp(48), ds.dp(48)));
      row.root.addView(handle);

      row.iconHost = Widgets.iconCircle(c, ds, Icons.task(task.icon), Palette.colorOf(task), 40f);
      LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(ds.dp(40), ds.dp(40));
      iconParams.leftMargin = ds.dp(Ds.S1);
      iconParams.rightMargin = ds.dp(Ds.S3);
      row.root.addView(row.iconHost, iconParams);

      LinearLayout texts = new LinearLayout(c);
      texts.setOrientation(LinearLayout.VERTICAL);
      row.name = ds.text(c, task.name, Ds.TEXT_BODY, ds.textPrimary, true);
      texts.addView(row.name, Widgets.fill());
      LinearLayout metaLine = Widgets.row(c, ds);
      row.meta = ds.text(c, "", Ds.TEXT_EYEBROW, ds.textMuted, false);
      metaLine.addView(row.meta, new LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
      row.noteFlag = new ImageView(c);
      row.noteFlag.setImageResource(R.drawable.ic_note);
      Widgets.tint(row.noteFlag, ds.textMuted);
      row.noteFlag.setContentDescription(s(R.string.field_notes));
      LinearLayout.LayoutParams noteParams = new LinearLayout.LayoutParams(ds.dp(12), ds.dp(12));
      noteParams.leftMargin = ds.dp(Ds.S2);
      metaLine.addView(row.noteFlag, noteParams);
      texts.addView(metaLine, Widgets.fill());
      row.root.addView(texts, Widgets.weight(1f));

      LinearLayout right = new LinearLayout(c);
      right.setOrientation(LinearLayout.VERTICAL);
      right.setGravity(Gravity.END);
      row.state = ds.text(c, "", Ds.TEXT_EYEBROW, ds.textMuted, true);
      row.state.setGravity(Gravity.END);
      right.addView(row.state, Widgets.fill());
      row.bar = Widgets.bar(c, ds, Palette.colorOf(task), 6f);
      LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(ds.dp(84), ds.dp(6));
      barParams.topMargin = ds.dp(Ds.S2);
      barParams.gravity = Gravity.END;
      right.addView(row.bar, barParams);
      LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
      rightParams.leftMargin = ds.dp(Ds.S3);
      row.root.addView(right, rightParams);

      row.root.setClickable(true);
      row.root.setFocusable(true);
      row.root.setBackground(ds.touch(Ds.RADIUS_CARD, ds.raised));
      row.root.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          host.haptic(view);
          select(row.id);
        }
      });
      row.root.setOnLongClickListener(new View.OnLongClickListener() {
        @Override
        public boolean onLongClick(View view) {
          host.haptic(view);
          host.editTask(row.id);
          return true;
        }
      });
      new DragReorder(listHost, row.root, handle, new DragReorder.Callback() {
        @Override
        public void onMoved(int from, int to) {
          move(row.id, from, to);
        }
      });

      listHost.addView(row.root, rootParams);
      rows.add(row);
    }
  }

  /** Replaces the glyph circle's contents in place instead of rebuilding the row. */
  private void repaintIconCircle(LinearLayout circle, int iconIndex, int color, float sizeDp) {
    if (circle.getChildCount() == 0) return;
    Ds ds = ds();
    android.graphics.drawable.GradientDrawable background =
        new android.graphics.drawable.GradientDrawable();
    background.setCornerRadius(ds.dp(sizeDp / 2f));
    background.setColor(Palette.withAlpha(color, ds.light ? 0x24 : 0x2E));
    background.setStroke(Math.max(1, ds.dp(1)), Palette.withAlpha(color, 0x66));
    circle.setBackground(background);
    View child = circle.getChildAt(0);
    if (child instanceof ImageView) {
      ImageView glyph = (ImageView) child;
      glyph.setImageResource(Icons.task(iconIndex));
      Widgets.tint(glyph, color);
    }
  }

  private android.graphics.drawable.Drawable barDrawable(Ds ds, int color) {
    android.graphics.drawable.GradientDrawable track =
        new android.graphics.drawable.GradientDrawable();
    track.setCornerRadius(ds.dp(Ds.RADIUS_BAR));
    track.setColor(ds.track);
    android.graphics.drawable.GradientDrawable fill =
        new android.graphics.drawable.GradientDrawable();
    fill.setCornerRadius(ds.dp(Ds.RADIUS_BAR));
    fill.setColor(color);
    android.graphics.drawable.LayerDrawable layers =
        new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {
            track, new android.graphics.drawable.ClipDrawable(fill, Gravity.LEFT,
                android.graphics.drawable.ClipDrawable.HORIZONTAL) });
    layers.setId(0, android.R.id.background);
    layers.setId(1, android.R.id.progress);
    return layers;
  }

  // ------------------------------------------------------------------ actions

  private void select(String taskId) {
    Data data = host.data();
    if (data.state.phase != Phase.TRACKING && data.state.phase != Phase.WAITING) {
      host.showMessage(s(R.string.switch_blocked_phase));
      return;
    }
    if (RoutineEngine.isComplete(data, taskId)) {
      Task task = data.schedule.find(taskId);
      host.showMessage(s(R.string.switch_blocked_complete, task == null ? taskId : task.name));
      return;
    }
    Tracker.onSelect(activity(), taskId);
    host.refresh();
    Task task = data.schedule.find(taskId);
    if (task != null) host.showMessage(s(R.string.switched_to, task.name));
  }

  private void switchToNext() {
    Data data = host.data();
    String next = nextTaskId(data);
    if (next == null) {
      host.showMessage(s(R.string.switch_blocked_complete, s(R.string.task_list_title)));
      return;
    }
    select(next);
  }

  /** Next task in schedule order with time left — the same rule the tile and widget use. */
  private String nextTaskId(Data data) {
    if (data.state.phase != Phase.TRACKING && data.state.phase != Phase.WAITING) return null;
    int start = data.schedule.indexOf(data.state.activeId);
    int count = data.schedule.tasks.size();
    for (int step = 1; step <= count; step++) {
      int index = (start + step) % count;
      Task candidate = data.schedule.tasks.get(index);
      if (candidate == null || RoutineEngine.isComplete(data, candidate.id)) continue;
      if (RoutineEngine.availableMinutes(data, candidate.id) <= 0) continue;
      return candidate.id;
    }
    return null;
  }

  /** Applies a drag or arrow reorder through the engine, which keeps the budget intact. */
  private void move(String taskId, int from, int to) {
    if (from == to) return;
    int direction = to > from ? 1 : -1;
    RoutineEngine.Operation last = null;
    for (int step = 0; step < Math.abs(to - from); step++) {
      last = Tracker.reorderTask(activity(), taskId, direction);
      if (!last.ok) break;
    }
    host.refresh();
    if (last != null && !last.ok) host.showOperation(last);
  }

  // ------------------------------------------------------------------ shared maths

  /**
   * Live consumed time for a task: the settled amount plus, for the running task only, the
   * wall-clock time since the last settle capped at the next transition. No tick counting.
   */
  private long liveConsumed(Data data, String taskId, long now) {
    long actual = data.state.consumed(taskId);
    if (taskId != null && taskId.equals(data.state.activeId)
        && data.state.phase == Phase.TRACKING) {
      long elapsed = Math.max(0L, now - data.state.lastSettleWall);
      actual += Math.min(elapsed, RoutineEngine.nextTransitionRemainingMs(data));
    }
    return actual;
  }

  private static int permille(long actual, long planned) {
    if (planned <= 0L) return 0;
    return (int) Math.max(0L, Math.min(1000L, Math.round(1000.0 * actual / planned)));
  }
}
