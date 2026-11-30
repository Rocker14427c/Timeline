package com.timeline24.tracker.ui;

import android.app.Activity;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.timeline24.tracker.R;
import com.timeline24.tracker.Tracker;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Operation;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.RoutineEngine.Task;

import java.util.ArrayList;
import java.util.List;

/**
 * The recovery sheet: borrow unelapsed minutes from future tasks and give them to the task that
 * was missed.
 *
 * <p>The preview is a dry run of the very same engine call that applies the change, so the donor
 * debits the user reads are exact — and because {@link RoutineEngine#recover} is atomic, a
 * partially funded request is refused as a whole instead of half-applied.
 */
public final class Recovery {

  private Recovery() {}

  public static void show(final Activity activity, final Host host) {
    final Ds ds = Ds.of(activity);
    final Data data = Tracker.load(activity);
    if (data.state.phase == Phase.WAITING || data.state.phase == Phase.COMPLETED
        || data.state.dayStart <= 0L) {
      host.showMessage(activity.getString(R.string.recover_unavailable));
      return;
    }

    final String[] target = { data.state.lastInterruptedTaskId != null
        ? data.state.lastInterruptedTaskId : data.schedule.otherId };
    final List<String> donors = new ArrayList<String>();
    donors.add(data.schedule.otherId);
    for (Task task : data.schedule.tasks) {
      if (!task.id.equals(data.schedule.otherId)) donors.add(task.id);
    }
    final boolean[] selected = new boolean[data.schedule.tasks.size()];
    for (int i = 0; i < data.schedule.tasks.size(); i++) {
      selected[i] = data.schedule.tasks.get(i).id.equals(data.schedule.otherId);
    }

    int missedMinutes = (int) Math.max(1L, data.state.lastInterruptedRemainingMs
        / RoutineEngine.MINUTE_MS);

    LinearLayout body = new LinearLayout(activity);
    body.setOrientation(LinearLayout.VERTICAL);
    body.addView(ds.text(activity, activity.getString(R.string.recover_hint), Ds.TEXT_LABEL,
        ds.textSecondary, false), Widgets.fill());
    gap(body, ds, Ds.S4);

    body.addView(Widgets.sectionHeader(activity, ds,
        activity.getString(R.string.recover_target)), Widgets.fill());
    final LinearLayout targetHost = new LinearLayout(activity);
    targetHost.setOrientation(LinearLayout.VERTICAL);
    body.addView(targetHost, Widgets.fill());
    gap(body, ds, Ds.S3);

    final Stepper stepper = new Stepper(activity, ds, 1, Math.max(1, missedMinutes * 4), 5,
        missedMinutes, "", activity.getString(R.string.recover_minutes));
    body.addView(Widgets.labeled(activity, ds,
        activity.getString(R.string.recover_minutes), stepper), Widgets.fill());
    gap(body, ds, Ds.S4);

    body.addView(Widgets.sectionHeader(activity, ds,
        activity.getString(R.string.recover_donors)), Widgets.fill());
    final LinearLayout donorHost = new LinearLayout(activity);
    donorHost.setOrientation(LinearLayout.VERTICAL);
    body.addView(donorHost, Widgets.fill());

    final TextView preview = ds.text(activity, "", Ds.TEXT_LABEL, ds.textSecondary, false);
    LinearLayout.LayoutParams previewParams = Widgets.fill();
    previewParams.topMargin = ds.dp(Ds.S4);
    body.addView(preview, previewParams);

    final Runnable[] repaintTargetsRef = new Runnable[1];
    repaintTargetsRef[0] = new Runnable() {
      @Override
      public void run() {
        targetHost.removeAllViews();
        LinearLayout line = Widgets.row(activity, ds);
        int placed = 0;
        for (final Task task : data.schedule.tasks) {
          TextView chip = Widgets.choiceChip(activity, ds, task.name, task.id.equals(target[0]));
          chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
              target[0] = task.id;
              repaintTargetsRef[0].run();
            }
          });
          line.addView(chip, chipParams(ds));
          placed++;
          if (placed % 3 == 0) {
            targetHost.addView(line, Widgets.fill());
            line = Widgets.row(activity, ds);
          }
        }
        if (line.getChildCount() > 0) targetHost.addView(line, Widgets.fill());
      }
    };

    final Runnable[] repaintDonorsRef = new Runnable[1];
    repaintDonorsRef[0] = new Runnable() {
      @Override
      public void run() {
        donorHost.removeAllViews();
        LinearLayout line = Widgets.row(activity, ds);
        int placed = 0;
        for (int index = 0; index < data.schedule.tasks.size(); index++) {
          final Task task = data.schedule.tasks.get(index);
          final int position = index;
          if (task.id.equals(target[0])) continue;
          TextView chip = Widgets.choiceChip(activity, ds, task.name + " · "
              + RoutineEngine.availableMinutes(data, task.id), selected[position]);
          chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
              selected[position] = !selected[position];
              repaintDonorsRef[0].run();
            }
          });
          line.addView(chip, chipParams(ds));
          placed++;
          if (placed % 2 == 0) {
            donorHost.addView(line, Widgets.fill());
            line = Widgets.row(activity, ds);
          }
        }
        if (line.getChildCount() > 0) donorHost.addView(line, Widgets.fill());
      }
    };

    repaintTargetsRef[0].run();
    repaintDonorsRef[0].run();

    TextView previewButton = Widgets.tonalButton(activity, ds,
        activity.getString(R.string.recover_preview), ds.textSecondary);
    previewButton.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        Operation operation = RoutineEngine.previewRecovery(data, target[0], stepper.getValue(),
            chosenDonors(data, target[0], selected), System.currentTimeMillis(),
            SystemClock.elapsedRealtime(), Prefs.timeZone());
        preview.setText(operation.message);
        preview.setTextColor(operation.ok ? ds.positive : ds.negative);
      }
    });
    LinearLayout.LayoutParams previewButtonParams = Widgets.fill();
    previewButtonParams.topMargin = ds.dp(Ds.S4);
    body.addView(previewButton, previewButtonParams);

    Sheet.show(activity, activity.getString(R.string.recover_title), body,
        activity.getString(R.string.recover_apply), new Sheet.Action() {
          @Override
          public void run() {
            Operation operation = Tracker.recover(activity, target[0], stepper.getValue(),
                chosenDonors(data, target[0], selected));
            host.showOperation(operation);
            if (operation.ok) {
              host.haptic(null);
              host.refresh();
            }
          }
        });
  }

  private static List<String> chosenDonors(Data data, String targetId, boolean[] selected) {
    List<String> out = new ArrayList<String>();
    for (int i = 0; i < data.schedule.tasks.size(); i++) {
      Task task = data.schedule.tasks.get(i);
      if (selected[i] && !task.id.equals(targetId)) out.add(task.id);
    }
    if (out.isEmpty()) out.add(data.schedule.otherId);
    return out;
  }

  private static LinearLayout.LayoutParams chipParams(Ds ds) {
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    params.rightMargin = ds.dp(Ds.S2);
    params.bottomMargin = ds.dp(Ds.S2);
    return params;
  }

  private static void gap(LinearLayout parent, Ds ds, float dp) {
    parent.addView(Widgets.spacer(parent.getContext(), ds, dp), Widgets.gap(ds, dp));
  }
}
