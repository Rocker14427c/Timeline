package com.timeline24.tracker.ui;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.timeline24.tracker.R;
import com.timeline24.tracker.core.Fmt;
import com.timeline24.tracker.core.Palette;
import com.timeline24.tracker.core.Reports;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.DailyRecord;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.DayTask;
import com.timeline24.tracker.core.RoutineEngine.Task;

import java.util.ArrayList;
import java.util.List;

/**
 * History: the weekly summary, planned-vs-actual chart, insights, the 24-hour donut,
 * achievements and the retained 14 local days.
 *
 * <p>Every number here is read out of {@code core/Reports}, which derives from the same records
 * the engine wrote — nothing is estimated, smoothed or invented, and days without a record draw
 * no bars at all.
 */
public final class HistoryScreen extends Screen {

  private static final int CHART_DAYS = 7;
  private static final int LIST_DAYS = 14;

  private TextView weekBody;
  private BarChartView chart;
  private TextView chartEmpty;
  private TextView statStreak;
  private TextView statQualifying;
  private TextView statUnresolved;
  private TextView statRecovered;
  private DonutView donut;
  private LinearLayout donutLegend;
  private TextView donutEmpty;
  private LinearLayout achievementHost;
  private LinearLayout dayHost;
  private LinearLayout emptyCard;
  private TextView emptyTitle;
  private TextView emptyHint;
  private String builtDays = "";

  public HistoryScreen(Host host) {
    super(host);
  }

  // ------------------------------------------------------------------ build

  @Override
  protected void build(LinearLayout root) {
    Activity c = activity();
    Ds ds = ds();

    // See TodayScreen.build: a rebuild starts from an empty tree and empty signatures.
    dayRows.clear();
    builtDays = "";

    add(root, ds.title(c, s(R.string.history_title)));
    TextView retention = ds.text(c, s(R.string.history_retention), Ds.TEXT_LABEL, ds.textMuted,
        false);
    LinearLayout.LayoutParams retentionParams = Widgets.fill();
    retentionParams.topMargin = ds.dp(Ds.S1);
    root.addView(retention, retentionParams);
    addGap(root, Ds.S4);

    emptyTitle = ds.headline(c, s(R.string.history_empty));
    emptyHint = ds.text(c, s(R.string.history_empty_hint), Ds.TEXT_LABEL, ds.textSecondary, false);
    emptyCard = Widgets.card(c, ds);
    emptyCard.addView(emptyTitle, Widgets.fill());
    emptyCard.addView(emptyHint, Widgets.fill());
    add(root, emptyCard);

    // Weekly summary.
    LinearLayout weekCard = Widgets.card(c, ds);
    weekCard.addView(ds.eyebrow(c, s(R.string.week_summary_title)), Widgets.fill());
    weekBody = ds.text(c, "", Ds.TEXT_BODY, ds.textPrimary, false);
    LinearLayout.LayoutParams weekParams = Widgets.fill();
    weekParams.topMargin = ds.dp(Ds.S2);
    weekCard.addView(weekBody, weekParams);
    add(root, weekCard);
    addGap(root, Ds.S4);

    // Planned vs actual.
    LinearLayout chartCard = Widgets.card(c, ds);
    chartCard.addView(ds.eyebrow(c, s(R.string.weekly_title)), Widgets.fill());
    chartCard.addView(ds.text(c, s(R.string.planned_vs_actual), Ds.TEXT_LABEL, ds.textMuted,
        false), Widgets.fill());
    chart = new BarChartView(c);
    LinearLayout.LayoutParams chartParams = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ds.dp(148));
    chartParams.topMargin = ds.dp(Ds.S4);
    chartCard.addView(chart, chartParams);
    LinearLayout legend = Widgets.row(c, ds);
    legend.addView(key(c, ds, ds.textSecondary, s(R.string.planned_label), false),
        legendParams(ds));
    legend.addView(key(c, ds, ds.accent, s(R.string.actual_label), true), legendParams(ds));
    LinearLayout.LayoutParams legendParams = Widgets.fill();
    legendParams.topMargin = ds.dp(Ds.S3);
    chartCard.addView(legend, legendParams);
    chartEmpty = ds.text(c, s(R.string.no_data_yet), Ds.TEXT_LABEL, ds.textMuted, false);
    chartCard.addView(chartEmpty, Widgets.fill());
    add(root, chartCard);
    addGap(root, Ds.S4);

    // Insights.
    LinearLayout insightCard = Widgets.card(c, ds);
    insightCard.addView(ds.eyebrow(c, s(R.string.insights_title)), Widgets.fill());
    LinearLayout topRow = Widgets.row(c, ds);
    LinearLayout.LayoutParams topParams = Widgets.fill();
    topParams.topMargin = ds.dp(Ds.S3);
    statStreak = stat(topRow, s(R.string.best_streak));
    statQualifying = stat(topRow, s(R.string.qualifying_days));
    insightCard.addView(topRow, topParams);
    LinearLayout bottomRow = Widgets.row(c, ds);
    LinearLayout.LayoutParams bottomParams = Widgets.fill();
    bottomParams.topMargin = ds.dp(Ds.S3);
    statUnresolved = stat(bottomRow, s(R.string.unresolved_days));
    statRecovered = stat(bottomRow, s(R.string.recovered_total));
    insightCard.addView(bottomRow, bottomParams);
    add(root, insightCard);
    addGap(root, Ds.S4);

    // 24-hour donut for the newest retained day.
    LinearLayout donutCard = Widgets.card(c, ds);
    donutCard.addView(ds.eyebrow(c, s(R.string.donut_title)), Widgets.fill());
    LinearLayout donutRow = Widgets.row(c, ds);
    LinearLayout.LayoutParams donutRowParams = Widgets.fill();
    donutRowParams.topMargin = ds.dp(Ds.S3);
    donut = new DonutView(c);
    donutRow.addView(donut, new LinearLayout.LayoutParams(ds.dp(112), ds.dp(112)));
    donutLegend = new LinearLayout(c);
    donutLegend.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams legendParams2 = new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    legendParams2.leftMargin = ds.dp(Ds.S4);
    donutRow.addView(donutLegend, legendParams2);
    donutCard.addView(donutRow, donutRowParams);
    donutEmpty = ds.text(c, s(R.string.no_data_yet), Ds.TEXT_LABEL, ds.textMuted, false);
    donutCard.addView(donutEmpty, Widgets.fill());
    add(root, donutCard);
    addGap(root, Ds.S4);

    // Achievements (earned from this device's own history).
    LinearLayout achievementCard = Widgets.card(c, ds);
    achievementCard.addView(ds.eyebrow(c, s(R.string.achievements_title)), Widgets.fill());
    achievementCard.addView(ds.text(c, s(R.string.achievements_hint), Ds.TEXT_EYEBROW,
        ds.textMuted, false), Widgets.fill());
    achievementHost = new LinearLayout(c);
    achievementHost.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams achievementParams = Widgets.fill();
    achievementParams.topMargin = ds.dp(Ds.S3);
    achievementCard.addView(achievementHost, achievementParams);
    add(root, achievementCard);
    addGap(root, Ds.S5);

    add(root, Widgets.sectionHeader(c, ds, s(R.string.history_title)));
    dayHost = new LinearLayout(c);
    dayHost.setOrientation(LinearLayout.VERTICAL);
    add(root, dayHost);
  }

  private LinearLayout.LayoutParams legendParams(Ds ds) {
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    params.rightMargin = ds.dp(Ds.S4);
    return params;
  }

  private View key(Activity c, Ds ds, int color, String label, boolean filled) {
    LinearLayout row = Widgets.row(c, ds);
    View swatch = new View(c);
    android.graphics.drawable.GradientDrawable shape =
        new android.graphics.drawable.GradientDrawable();
    shape.setCornerRadius(ds.dp(3));
    shape.setColor(filled ? color : 0);
    shape.setStroke(Math.max(1, ds.dp(2)), color);
    swatch.setBackground(shape);
    row.addView(swatch, new LinearLayout.LayoutParams(ds.dp(12), ds.dp(12)));
    TextView text = ds.text(c, label, Ds.TEXT_EYEBROW, ds.textMuted, false);
    LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    textParams.leftMargin = ds.dp(Ds.S2);
    row.addView(text, textParams);
    row.setContentDescription(label);
    return row;
  }

  /** One stat block; returns the value view so bind() can write into it. */
  private TextView stat(LinearLayout row, String label) {
    Activity c = activity();
    Ds ds = ds();
    LinearLayout block = new LinearLayout(c);
    block.setOrientation(LinearLayout.VERTICAL);
    block.setBackground(ds.surface(Ds.RADIUS_CHIP, ds.raised));
    int pad = ds.dp(Ds.S3);
    block.setPaddingRelative(pad, pad, pad, pad);
    TextView value = ds.headline(c, "0");
    block.addView(value, Widgets.fill());
    block.addView(ds.text(c, label, Ds.TEXT_EYEBROW, ds.textMuted, false), Widgets.fill());
    LinearLayout.LayoutParams params = Widgets.weight(1f);
    params.rightMargin = ds.dp(Ds.S2);
    row.addView(block, params);
    return value;
  }

  // ------------------------------------------------------------------ bind

  @Override
  public void bind(Data data, long now) {
    if (data == null) return;
    Activity c = activity();
    Ds ds = ds();

    boolean empty = data.history.isEmpty();
    weekBody.setVisibility(empty ? View.GONE : View.VISIBLE);
    chart.setVisibility(empty ? View.GONE : View.VISIBLE);
    chartEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
    donut.setVisibility(empty ? View.GONE : View.VISIBLE);
    donutLegend.setVisibility(empty ? View.GONE : View.VISIBLE);
    donutEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
    emptyCard.setVisibility(empty ? View.VISIBLE : View.GONE);

    weekBody.setText(s(R.string.week_summary_body, Reports.qualifyingDays(data),
        Reports.bestStreak(data), Reports.recoveredMinutes(data)));

    bindChart(data, now);
    statStreak.setText(String.valueOf(Reports.bestStreak(data)));
    statQualifying.setText(String.valueOf(Reports.qualifyingDays(data)));
    statUnresolved.setText(String.valueOf(Reports.unresolvedDays(data)));
    statRecovered.setText(String.valueOf(Reports.recoveredMinutes(data)));
    statStreak.setTextColor(Reports.bestStreak(data) >= 3 ? ds.positive : ds.textPrimary);

    bindDonut(data);
    bindAchievements(data, now);

    String days = daySignature(data);
    if (!days.equals(builtDays)) {
      builtDays = days;
      rebuildDays(data, now);
    } else {
      repaintDayStatuses(data, now);
    }
  }

  private void bindChart(Data data, long now) {
    long[] starts = Reports.recentDayStarts(data, Prefs.timeZone(), now, CHART_DAYS);
    int[] planned = Reports.plannedMinutesPerDay(data, Prefs.timeZone(), now, CHART_DAYS);
    int[] actual = Reports.actualMinutesPerDay(data, Prefs.timeZone(), now, CHART_DAYS);
    boolean[] present = new boolean[Math.min(starts.length, planned.length)];
    String[] labels = new String[present.length];
    for (int i = 0; i < present.length; i++) {
      present[i] = starts[i] > 0L && (planned[i] > 0 || actual[i] > 0);
      labels[i] = starts[i] > 0L ? TimeFmt.weekdayShort(activity(), starts[i]) : "";
    }
    Ds ds = ds();
    // planned outline, actual fill, axis label, baseline
    chart.setColors(ds.textMuted, ds.accent, ds.textSecondary, ds.outline);
    chart.setData(planned, actual, present, labels);
  }

  private void bindDonut(Data data) {
    Activity c = activity();
    Ds ds = ds();
    DailyRecord record = data.history.isEmpty() ? null : data.history.get(data.history.size() - 1);
    donutLegend.removeAllViews();
    if (record == null || record.tasks.isEmpty()) {
      donut.setData(new int[0], new float[0]);
      return;
    }
    List<int[]> segments = Reports.donutSegments(record);
    int[] colors = new int[segments.size()];
    float[] fractions = new float[segments.size()];
    for (int i = 0; i < segments.size(); i++) {
      int[] segment = segments.get(i);
      DayTask task = record.tasks.get(segment[0]);
      int color = Palette.colorOf(task.icon, task.color);
      colors[i] = color;
      fractions[i] = (segment[2] - segment[1]) / (float) RoutineEngine.DAY_MINUTES;

      LinearLayout line = Widgets.row(c, ds);
      View swatch = new View(c);
      android.graphics.drawable.GradientDrawable shape =
          new android.graphics.drawable.GradientDrawable();
      shape.setCornerRadius(ds.dp(3));
      shape.setColor(color);
      swatch.setBackground(shape);
      line.addView(swatch, new LinearLayout.LayoutParams(ds.dp(10), ds.dp(10)));
      TextView label = ds.text(c, task.name, Ds.TEXT_EYEBROW, ds.textSecondary, false);
      LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0,
          ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
      labelParams.leftMargin = ds.dp(Ds.S2);
      line.addView(label, labelParams);
      int minutes = segment[2] - segment[1];
      line.addView(ds.text(c, Pickers.durationLabel(minutes), Ds.TEXT_EYEBROW, ds.textMuted, true),
          new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
              ViewGroup.LayoutParams.WRAP_CONTENT));
      line.setContentDescription(task.name + ", " + Pickers.durationLabel(minutes));
      donutLegend.addView(line, Widgets.fill());
    }
    donut.setColors(ds.track, ds.card);
    donut.setData(colors, fractions);
  }

  /** Achievements are read out of retained history and today's live state — never assumed. */
  private void bindAchievements(Data data, long now) {
    Activity c = activity();
    Ds ds = ds();
    achievementHost.removeAllViews();

    boolean completeDay = false;
    for (DailyRecord record : data.history) {
      if (record.completionPercent >= 100.0 || record.qualifying) completeDay = true;
    }
    boolean splitFinished = false;
    for (Task task : data.schedule.tasks) {
      if (task.isSplit() && RoutineEngine.isComplete(data, task.id)) splitFinished = true;
    }

    boolean[][] earned = {
        { data.history.size() > 0 },
        { Reports.bestStreak(data) >= 3 },
        { Reports.bestStreak(data) >= 7 },
        { completeDay },
        { Reports.recoveredMinutes(data) > 0 },
        { splitFinished },
    };
    int[] labels = { R.string.achievement_first_day, R.string.achievement_streak_3,
        R.string.achievement_streak_7, R.string.achievement_complete_day,
        R.string.achievement_recovered, R.string.achievement_split };

    LinearLayout line = Widgets.row(c, ds);
    int placed = 0;
    for (int i = 0; i < labels.length; i++) {
      boolean has = earned[i][0];
      TextView chip = Widgets.choiceChip(c, ds, s(labels[i]), has);
      chip.setClickable(false);
      chip.setFocusable(true);
      chip.setTextColor(has ? ds.positive : ds.textMuted);
      chip.setContentDescription(s(labels[i]) + ", "
          + (has ? s(R.string.day_completed) : s(R.string.no_data_yet)));
      LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,
          ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
      params.rightMargin = ds.dp(Ds.S2);
      params.bottomMargin = ds.dp(Ds.S2);
      line.addView(chip, params);
      placed++;
      if (placed % 2 == 0) {
        achievementHost.addView(line, Widgets.fill());
        line = Widgets.row(c, ds);
      }
    }
    if (line.getChildCount() > 0) achievementHost.addView(line, Widgets.fill());
  }

  private String daySignature(Data data) {
    StringBuilder out = new StringBuilder();
    for (DailyRecord record : data.history) {
      out.append(record.dayStart).append(':').append((int) record.completionPercent).append(':')
          .append(record.qualifying ? 'q' : '-').append(record.userLeft ? 'u' : '-').append(':')
          .append(record.tasks.size()).append('|');
    }
    return out.toString();
  }

  private final ArrayList<DayRow> dayRows = new ArrayList<DayRow>();

  /** One rendered history row. */
  private static final class DayRow {
    long dayStart;
    TextView label;
    TextView value;
    TextView status;
  }

  private void rebuildDays(Data data, long now) {
    Activity c = activity();
    Ds ds = ds();
    dayRows.clear();
    dayHost.removeAllViews();
    // Newest first: the retained window is stored oldest first.
    for (int i = data.history.size() - 1; i >= 0 && i > data.history.size() - 1 - LIST_DAYS; i--) {
      final DailyRecord record = data.history.get(i);
      final DayRow row = new DayRow();
      row.dayStart = record.dayStart;

      LinearLayout line = new LinearLayout(c);
      line.setOrientation(LinearLayout.HORIZONTAL);
      line.setGravity(Gravity.CENTER_VERTICAL);
      line.setBackground(ds.touch(Ds.RADIUS_CARD, ds.raised));
      line.setMinimumHeight(ds.dp(60));
      int pad = ds.dp(Ds.S4);
      line.setPaddingRelative(pad, ds.dp(Ds.S3), pad, ds.dp(Ds.S3));

      LinearLayout texts = new LinearLayout(c);
      texts.setOrientation(LinearLayout.VERTICAL);
      row.label = ds.text(c, TimeFmt.relativeDay(c, record.dayStart, now, data.dayStartHour),
          Ds.TEXT_BODY, ds.textPrimary, true);
      texts.addView(row.label, Widgets.fill());
      row.status = ds.text(c, "", Ds.TEXT_EYEBROW, ds.textMuted, false);
      texts.addView(row.status, Widgets.fill());
      line.addView(texts, Widgets.weight(1f));

      row.value = ds.text(c, "", Ds.TEXT_SUBTITLE, ds.accent, true);
      line.addView(row.value, new LinearLayout.LayoutParams(
          ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
      ImageView chevron = new ImageView(c);
      chevron.setImageResource(R.drawable.ic_chevron);
      Widgets.tint(chevron, ds.textMuted);
      chevron.setContentDescription(s(R.string.day_detail_title));
      LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(ds.dp(20),
          ds.dp(20));
      chevronParams.leftMargin = ds.dp(Ds.S2);
      line.addView(chevron, chevronParams);

      line.setContentDescription(row.label.getText() + ", " + row.value.getText());
      line.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          showDayDetail(record.dayStart);
        }
      });
      LinearLayout.LayoutParams lineParams = Widgets.fill();
      lineParams.topMargin = ds.dp(Ds.S2);
      dayHost.addView(line, lineParams);
      dayRows.add(row);
    }
    repaintDayStatuses(data, now);
  }

  private void repaintDayStatuses(Data data, long now) {
    Ds ds = ds();
    for (int i = 0; i < dayRows.size(); i++) {
      DayRow row = dayRows.get(i);
      DailyRecord record = recordFor(data, row.dayStart);
      if (record == null) continue;
      String status;
      int color;
      if (record.qualifying) {
        status = s(R.string.day_completed);
        color = ds.positive;
      } else if (record.userLeft) {
        status = s(R.string.day_user_left);
        color = ds.negative;
      } else if (!record.finalized) {
        status = s(R.string.day_in_progress);
        color = ds.accent;
      } else {
        status = s(R.string.day_finalized);
        color = ds.textMuted;
      }
      if (record.recoveryMinutes > 0) {
        status = status + " · " + s(R.string.recovered_total) + " " + record.recoveryMinutes;
      }
      row.status.setText(status);
      row.status.setTextColor(color);
      row.value.setText(s(R.string.day_progress_percent, (int) record.completionPercent));
      row.label.setText(TimeFmt.relativeDay(activity(), record.dayStart, now, data.dayStartHour));
    }
  }

  private DailyRecord recordFor(Data data, long dayStart) {
    for (DailyRecord record : data.history) {
      if (record.dayStart == dayStart) return record;
    }
    return null;
  }

  // ------------------------------------------------------------------ detail

  /** One retained day: per-task planned vs actual, the adjustment log, and recovery if live. */
  public void showDayDetail(long dayStart) {
    final Activity c = activity();
    final Ds ds = ds();
    final Data data = host.data();
    final DailyRecord record = recordFor(data, dayStart);
    if (record == null) return;
    long today = RoutineEngine.startOfDay(host.now(), Prefs.timeZone(), data.dayStartHour);
    final boolean live = record.dayStart == today;

    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    body.addView(ds.text(c, TimeFmt.dateFull(c, record.dayStart), Ds.TEXT_BODY_SMALL,
        ds.textSecondary, false), Widgets.fill());
    addGapTo(body, Ds.S3);

    for (DayTask task : record.tasks) {
      LinearLayout line = Widgets.row(c, ds);
      LinearLayout icon = Widgets.iconCircle(c, ds, Icons.task(task.icon),
          Palette.colorOf(task.icon, task.color), 34f);
      line.addView(icon, new LinearLayout.LayoutParams(ds.dp(34), ds.dp(34)));
      LinearLayout texts = new LinearLayout(c);
      texts.setOrientation(LinearLayout.VERTICAL);
      LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0,
          ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
      textParams.leftMargin = ds.dp(Ds.S3);
      TextView name = ds.text(c, task.name, Ds.TEXT_BODY_SMALL, ds.textPrimary, false);
      texts.addView(name, Widgets.fill());
      StringBuilder meta = new StringBuilder();
      meta.append(s(R.string.used_of_total, Fmt.hm(task.actualMs),
          Fmt.hm(task.plannedMinutes * RoutineEngine.MINUTE_MS)));
      if (task.interrupted) meta.append(" · ").append(s(R.string.interrupted_marker));
      texts.addView(ds.text(c, meta.toString(), Ds.TEXT_EYEBROW, ds.textMuted, false),
          Widgets.fill());
      line.addView(texts, textParams);
      TextView percent = ds.text(c, s(R.string.day_progress_percent,
          task.plannedMinutes <= 0 ? 0 : (int) Math.min(100,
              Math.round(100f * task.actualMs
                  / (task.plannedMinutes * RoutineEngine.MINUTE_MS)))),
          Ds.TEXT_LABEL, ds.textSecondary, true);
      line.addView(percent, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
          ViewGroup.LayoutParams.WRAP_CONTENT));
      line.setContentDescription(task.name + ", " + meta.toString());
      LinearLayout.LayoutParams lineParams = Widgets.fill();
      lineParams.bottomMargin = ds.dp(Ds.S2);
      body.addView(line, lineParams);
    }

    addGapTo(body, Ds.S3);
    body.addView(Widgets.sectionHeader(c, ds, s(R.string.adjustments_log)), Widgets.fill());
    if (record.adjustments == null || record.adjustments.isEmpty()) {
      body.addView(ds.text(c, s(R.string.no_adjustments), Ds.TEXT_LABEL, ds.textMuted, false),
          Widgets.fill());
    } else {
      for (String adjustment : record.adjustments) {
        body.addView(ds.text(c, adjustment, Ds.TEXT_LABEL, ds.textSecondary, false),
            Widgets.fill());
      }
    }

    if (record.userLeft && !record.qualifying) {
      addGapTo(body, Ds.S4);
      body.addView(ds.text(c, live ? s(R.string.recover_hint) : s(R.string.recover_unavailable),
          Ds.TEXT_LABEL, live ? ds.textSecondary : ds.negative, false), Widgets.fill());
    }

    if (live && record.userLeft && !record.qualifying) {
      Sheet.show(c, s(R.string.day_detail_title), body, s(R.string.recover_time),
          new Sheet.Action() {
            @Override
            public void run() {
              host.recoverTime();
            }
          });
    } else {
      Sheet.show(c, s(R.string.day_detail_title), body, s(R.string.close), null);
    }
  }

  private void addGapTo(LinearLayout parent, float dp) {
    parent.addView(Widgets.spacer(activity(), ds(), dp), Widgets.gap(ds(), dp));
  }
}
