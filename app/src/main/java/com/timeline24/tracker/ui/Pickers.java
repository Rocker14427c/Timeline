package com.timeline24.tracker.ui;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.timeline24.tracker.R;
import com.timeline24.tracker.core.Palette;

import java.util.Locale;

/**
 * Bottom-sheet pickers shared by the editor, settings and onboarding: colour, glyph, duration,
 * day boundary, and a generic single-choice list.
 *
 * <p>Every picker is selection-only — it never mutates engine state. The host applies the choice
 * through {@code Tracker}, so a rejected operation can be surfaced without a half-edited row.
 */
public final class Pickers {

  public interface IntListener {
    void onPick(int value);
  }

  private Pickers() {}

  // ------------------------------------------------------------------ colour

  /**
   * The locked family palette plus extended colours. Index 0 is "auto" — the engine's family
   * colour — and is drawn as a ring so it never reads as a missing swatch.
   */
  public static Dialog colorPicker(Activity activity, final Ds ds, int current,
      final IntListener listener) {
    final Context c = activity;
    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);

    final TextView preview = ds.text(c, colorPreview(c, current), Ds.TEXT_LABEL, ds.textMuted, false);
    final ChipGrid[] ref = new ChipGrid[1];
    ChipGrid grid = new ChipGrid(c, ds, 5, Palette.SWATCHES.length, current,
        new ChipGrid.Binder() {
          @Override
          public View build(Context context, Ds d, final int index, boolean selected) {
            View view = swatch(context, d, index, selected);
            view.setOnClickListener(new View.OnClickListener() {
              @Override
              public void onClick(View clicked) {
                if (ref[0] != null) ref[0].setSelected(index);
                preview.setText(colorPreview(c, index));
              }
            });
            return view;
          }
        });
    ref[0] = grid;
    body.addView(grid, Widgets.fill());
    body.addView(Widgets.spacer(c, ds, Ds.S4));
    body.addView(preview, Widgets.fill());

    final ChipGrid boundGrid = grid;
    return Sheet.show(activity, c.getString(R.string.field_color), body,
        c.getString(R.string.save), new Sheet.Action() {
          @Override
          public void run() {
            listener.onPick(boundGrid.getSelected());
          }
        });
  }

  private static View swatch(Context c, Ds ds, int index, boolean selected) {
    int color = index == 0 ? ds.accent : Palette.SWATCHES[index];
    int size = ds.dp(44);
    LinearLayout host = new LinearLayout(c);
    host.setOrientation(LinearLayout.VERTICAL);
    host.setGravity(Gravity.CENTER);
    GradientDrawable shape = new GradientDrawable();
    shape.setCornerRadius(size / 2f);
    if (index == 0) {
      // "Auto": a ring in the current accent, not a solid fill.
      shape.setColor(Palette.withAlpha(color, ds.light ? 0x1A : 0x22));
      shape.setStroke(ds.dp(selected ? 4 : 2), color);
    } else {
      shape.setColor(color);
      shape.setStroke(ds.dp(selected ? 4 : 1), selected ? ds.textPrimary : Palette.onColor(color));
    }
    host.setBackground(shape);
    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
    params.gravity = Gravity.CENTER;
    params.setMargins(ds.dp(2), ds.dp(2), ds.dp(2), ds.dp(2));
    host.setLayoutParams(params);
    host.setMinimumHeight(ds.dp(48));
    host.setMinimumWidth(ds.dp(48));
    host.setClickable(true);
    host.setFocusable(true);
    host.setContentDescription(swatchLabel(c, index) + (selected
        ? ", " + c.getString(R.string.color_selected) : ""));
    return host;
  }

  private static String colorPreview(Context c, int index) {
    return index == 0 ? c.getString(R.string.color_auto)
        : c.getString(R.string.color_named, swatchLabel(c, index));
  }

  private static String swatchLabel(Context c, int index) {
    String[] names = c.getResources().getStringArray(R.array.swatch_names);
    return index >= 0 && index < names.length ? names[index] : "#" + index;
  }

  /** Localised glyph name, used for content descriptions and TalkBack announcements. */
  public static String iconLabel(Context c, int index) {
    String[] names = c.getResources().getStringArray(R.array.icon_names);
    return index >= 0 && index < names.length ? names[index] : "#" + index;
  }


  // ------------------------------------------------------------------ glyph

  /** A 5-across grid of task glyphs, tinted with the task's resolved colour. */
  public static Dialog iconPicker(Activity activity, final Ds ds, int current, final int tint,
      final IntListener listener) {
    final Context c = activity;
    final ChipGrid[] ref = new ChipGrid[1];
    ChipGrid grid = new ChipGrid(c, ds, 5, Icons.taskCount(), current, new ChipGrid.Binder() {
      @Override
      public View build(Context context, Ds d, final int index, boolean selected) {
        View view = Widgets.iconChip(context, d, Icons.task(index), tint, selected);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(d.dp(48), d.dp(48));
        params.gravity = Gravity.CENTER;
        params.setMargins(d.dp(2), d.dp(2), d.dp(2), d.dp(2));
        view.setLayoutParams(params);
        view.setContentDescription(context.getString(R.string.cd_task_icon, iconLabel(context, index)));
        view.setOnClickListener(new View.OnClickListener() {
          @Override
          public void onClick(View clicked) {
            if (ref[0] != null) ref[0].setSelected(index);
          }
        });
        return view;
      }
    });
    ref[0] = grid;
    final ChipGrid boundGrid = grid;
    return Sheet.show(activity, c.getString(R.string.field_icon), grid,
        c.getString(R.string.save), new Sheet.Action() {
          @Override
          public void run() {
            listener.onPick(boundGrid.getSelected());
          }
        });
  }

  // ------------------------------------------------------------------ duration

  /** A stepper plus quick chips; the exact current value is always preserved, never rounded. */
  public static Dialog durationPicker(Activity activity, final Ds ds, int current,
      final IntListener listener) {
    final Context c = activity;
    final int[] options = { 5, 15, 30, 45, 60, 90, 120, 240 };
    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);

    final Stepper stepper = new Stepper(c, ds, 5, 1440, 5, current, "",
        c.getString(R.string.field_duration));
    body.addView(Widgets.labeled(c, ds, c.getString(R.string.field_duration), stepper),
        Widgets.fill());
    body.addView(Widgets.spacer(c, ds, Ds.S4));
    body.addView(Widgets.sectionHeader(c, ds, c.getString(R.string.quick_actions)), Widgets.fill());

    final ChipGrid[] ref = new ChipGrid[1];
    ChipGrid grid = new ChipGrid(c, ds, 4, options.length,
        contains(options, current) ? indexOf(options, current) : -1, new ChipGrid.Binder() {
      @Override
      public View build(Context context, Ds d, final int index, boolean selected) {
        TextView chip = Widgets.choiceChip(context, d, durationLabel(options[index]), selected);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(d.dp(3), d.dp(3), d.dp(3), d.dp(3));
        chip.setLayoutParams(params);
        chip.setOnClickListener(new View.OnClickListener() {
          @Override
          public void onClick(View clicked) {
            if (ref[0] != null) ref[0].setSelected(index);
            stepper.setValue(options[index]);
          }
        });
        return chip;
      }
    });
    ref[0] = grid;
    final ChipGrid boundChips = grid;
    body.addView(grid, Widgets.fill());

    stepper.setListener(new Stepper.Listener() {
      @Override
      public void onChange(int value) {
        boundChips.setSelected(contains(options, value) ? indexOf(options, value) : -1);
      }
    });

    return Sheet.show(activity, c.getString(R.string.field_duration), body,
        c.getString(R.string.save), new Sheet.Action() {
          @Override
          public void run() {
            listener.onPick(stepper.getValue());
          }
        });
  }

  private static boolean contains(int[] values, int value) {
    for (int candidate : values) {
      if (candidate == value) return true;
    }
    return false;
  }

  /** "5m", "1h", "1h 30m" — the wording the widget and notifications already use. */
  public static String durationLabel(int minutes) {
    if (minutes < 60) return minutes + "m";
    if (minutes % 60 == 0) return (minutes / 60) + "h";
    return String.format(Locale.US, "%dh %dm", minutes / 60, minutes % 60);
  }

  // ------------------------------------------------------------------ day boundary

  /** The tracking-day start hour, with a plain-language explanation of what it changes. */
  public static Dialog dayBoundaryPicker(Activity activity, final Ds ds, int current,
      final IntListener listener) {
    final Context c = activity;
    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);

    final TextView summary = ds.text(c, boundarySummary(c, current), Ds.TEXT_LABEL, ds.textMuted,
        false);
    summary.setPaddingRelative(0, 0, 0, ds.dp(Ds.S4));
    body.addView(summary, Widgets.fill());

    final ChipGrid[] ref = new ChipGrid[1];
    ChipGrid grid = new ChipGrid(c, ds, 4, 24, current, new ChipGrid.Binder() {
      @Override
      public View build(Context context, Ds d, final int index, boolean selected) {
        TextView chip = Widgets.choiceChip(context, d, TimeFmt.hourLabel(context, index), selected);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(d.dp(3), d.dp(3), d.dp(3), d.dp(3));
        chip.setLayoutParams(params);
        chip.setContentDescription(context.getString(R.string.day_boundary_title) + ", "
            + TimeFmt.hourLabel(context, index));
        chip.setOnClickListener(new View.OnClickListener() {
          @Override
          public void onClick(View clicked) {
            if (ref[0] != null) ref[0].setSelected(index);
            summary.setText(boundarySummary(c, index));
          }
        });
        return chip;
      }
    });
    ref[0] = grid;
    body.addView(grid, Widgets.fill());
    final ChipGrid boundGrid = grid;

    return Sheet.show(activity, c.getString(R.string.day_boundary_title), body,
        c.getString(R.string.save), new Sheet.Action() {
          @Override
          public void run() {
            listener.onPick(boundGrid.getSelected());
          }
        });
  }

  private static int indexOf(int[] values, int value) {
    for (int i = 0; i < values.length; i++) {
      if (values[i] == value) return i;
    }
    return -1;
  }

  private static String boundarySummary(Context c, int hour) {
    if (hour == 0) return c.getString(R.string.day_boundary_at_midnight);
    return c.getString(R.string.day_boundary_picker_at, TimeFmt.hourLabel(c, hour));
  }

  // ------------------------------------------------------------------ generic

  /** A single-choice list sheet: themes, templates, week start, presets, snooze lengths. */
  public static Dialog choose(Activity activity, String title, String[] options,
      String[] summaries, int current, final IntListener listener) {
    final Ds ds = Ds.of(activity);
    final Context c = activity;
    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    for (int index = 0; index < options.length; index++) {
      final int boundIndex = index;
      boolean selected = index == current;
      LinearLayout row = new LinearLayout(c);
      row.setOrientation(LinearLayout.VERTICAL);
      row.setMinimumHeight(ds.dp(52));
      row.setPaddingRelative(ds.dp(Ds.S3), ds.dp(Ds.S3), ds.dp(Ds.S3), ds.dp(Ds.S3));
      row.setBackground(ds.touch(Ds.RADIUS_CHIP, selected ? Palette.withAlpha(ds.accent, 0x1F) : 0));
      row.addView(ds.text(c, options[index], Ds.TEXT_BODY,
          selected ? ds.accent : ds.textPrimary, selected), Widgets.fill());
      if (summaries != null && index < summaries.length && summaries[index] != null) {
        row.addView(ds.text(c, summaries[index], Ds.TEXT_LABEL, ds.textMuted, false),
            Widgets.fill());
      }
      if (selected) {
        ImageView check = new ImageView(c);
        check.setImageResource(R.drawable.ic_check);
        Widgets.tint(check, ds.accent);
        check.setContentDescription(c.getString(R.string.color_selected));
        row.addView(check, new LinearLayout.LayoutParams(ds.dp(20), ds.dp(20)));
      }
      row.setContentDescription(options[index]);
      row.setClickable(true);
      row.setFocusable(true);
      row.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View clicked) {
          listener.onPick(boundIndex);
        }
      });
      body.addView(row, Widgets.fill());
    }
    return Sheet.show(activity, title, body);
  }
}
