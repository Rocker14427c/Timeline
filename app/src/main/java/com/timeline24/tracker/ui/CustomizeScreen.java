package com.timeline24.tracker.ui;

import android.app.Activity;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.timeline24.tracker.R;
import com.timeline24.tracker.Tracker;
import com.timeline24.tracker.core.Palette;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Operation;
import com.timeline24.tracker.core.RoutineEngine.Preset;
import com.timeline24.tracker.core.RoutineEngine.Schedule;
import com.timeline24.tracker.core.RoutineEngine.Task;

import java.util.ArrayList;

/**
 * Customize: the editable schedule, the 24-hour budget, templates, presets and the restore path.
 *
 * <p>Every mutation goes through {@link Tracker}, which settles, validates and persists inside one
 * transaction, so this screen never has to decide whether an edit is affordable — it shows the
 * engine's own answer, verbatim. Rows are rebuilt only when the schedule's shape or the preset
 * list changes; everything else is a repaint.
 */
public final class CustomizeScreen extends Screen {

  private TextView budgetHeader;
  private TextView budgetNote;
  private LinearLayout listHost;
  private LinearLayout presetHost;
  private TextView presetEmpty;
  private LinearLayout templateHost;
  private String builtTasks = "";
  private String builtPresets = "";
  private boolean templatesBuilt;

  public CustomizeScreen(Host host) {
    super(host);
  }

  // ------------------------------------------------------------------ build

  @Override
  protected void build(LinearLayout root) {
    Activity c = activity();
    Ds ds = ds();

    // See TodayScreen.build: a rebuild starts from an empty tree and empty signatures.
    builtTasks = "";
    builtPresets = "";
    templatesBuilt = false;

    add(root, ds.title(c, s(R.string.customize_title)));
    addGap(root, Ds.S3);

    LinearLayout budget = Widgets.card(c, ds);
    budgetHeader = ds.headline(c, "");
    budget.addView(budgetHeader, Widgets.fill());
    budgetNote = ds.text(c, "", Ds.TEXT_LABEL, ds.textSecondary, false);
    LinearLayout.LayoutParams noteParams = Widgets.fill();
    noteParams.topMargin = ds.dp(Ds.S1);
    budget.addView(budgetNote, noteParams);
    add(root, budget);
    addGap(root, Ds.S4);

    LinearLayout addRow = Widgets.row(c, ds);
    TextView addTask = Widgets.filledButton(c, ds, s(R.string.add_task));
    addTask.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        host.haptic(view);
        showEditor(null);
      }
    });
    addRow.addView(addTask, Widgets.weight(1f));
    TextView addSplit = Widgets.tonalButton(c, ds, s(R.string.split_title), ds.textSecondary);
    addSplit.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        chooseTaskForSplit();
      }
    });
    LinearLayout.LayoutParams splitParams = Widgets.weight(1f);
    splitParams.leftMargin = ds.dp(Ds.S2);
    addRow.addView(addSplit, splitParams);
    add(root, addRow);

    addGap(root, Ds.S5);
    add(root, Widgets.sectionHeader(c, ds, s(R.string.task_list_title)));
    listHost = new LinearLayout(c);
    listHost.setOrientation(LinearLayout.VERTICAL);
    add(root, listHost);
    TextView hint = ds.text(c, s(R.string.reorder_hint), Ds.TEXT_EYEBROW, ds.textMuted, false);
    LinearLayout.LayoutParams hintParams = Widgets.fill();
    hintParams.topMargin = ds.dp(Ds.S3);
    root.addView(hint, hintParams);

    addGap(root, Ds.S6);
    add(root, Widgets.sectionHeader(c, ds, s(R.string.templates_title)));
    LinearLayout templateCard = Widgets.card(c, ds);
    templateHost = new LinearLayout(c);
    templateHost.setOrientation(LinearLayout.VERTICAL);
    templateCard.addView(templateHost, Widgets.fill());
    TextView templateHint = ds.text(c, s(R.string.templates_hint), Ds.TEXT_LABEL, ds.textMuted,
        false);
    LinearLayout.LayoutParams templateHintParams = Widgets.fill();
    templateHintParams.topMargin = ds.dp(Ds.S3);
    templateCard.addView(templateHint, templateHintParams);
    add(root, templateCard);

    addGap(root, Ds.S5);
    add(root, Widgets.sectionHeader(c, ds, s(R.string.preset_title)));
    LinearLayout presetCard = Widgets.card(c, ds);
    presetEmpty = ds.text(c, s(R.string.preset_empty), Ds.TEXT_LABEL, ds.textMuted, false);
    presetCard.addView(presetEmpty, Widgets.fill());
    presetHost = new LinearLayout(c);
    presetHost.setOrientation(LinearLayout.VERTICAL);
    presetCard.addView(presetHost, Widgets.fill());
    TextView savePreset = Widgets.tonalButton(c, ds, s(R.string.preset_save), ds.accent);
    savePreset.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        showPresetSave();
      }
    });
    LinearLayout.LayoutParams saveParams = Widgets.fill();
    saveParams.topMargin = ds.dp(Ds.S3);
    presetCard.addView(savePreset, saveParams);
    add(root, presetCard);

    addGap(root, Ds.S6);
    TextView restore = Widgets.destructiveButton(c, ds, s(R.string.restore_defaults));
    restore.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        confirmRestoreDefaults();
      }
    });
    add(root, restore);
  }

  // ------------------------------------------------------------------ bind

  @Override
  public void bind(Data data, long now) {
    if (data == null) return;
    Ds ds = ds();

    int accounted = RoutineEngine.totalPlannedMinutes(data) + data.retiredMinutes;
    budgetHeader.setText(s(R.string.budget_header, accounted));
    if (accounted == RoutineEngine.DAY_MINUTES) {
      budgetNote.setText(s(R.string.budget_balanced));
      budgetNote.setTextColor(ds.positive);
    } else {
      budgetNote.setText(s(R.string.budget_broken, RoutineEngine.DAY_MINUTES - accounted));
      budgetNote.setTextColor(ds.negative);
    }

    String tasks = signature(data.schedule);
    if (!tasks.equals(builtTasks)) {
      builtTasks = tasks;
      rebuildRows(data);
    }
    String presets = presetSignature(data);
    if (!presets.equals(builtPresets)) {
      builtPresets = presets;
      rebuildPresets(data);
    }
    if (!templatesBuilt) {
      templatesBuilt = true;
      rebuildTemplates();
    }
  }

  /** Anything that would need different rows; a repaint keeps the views that exist. */
  private String signature(Schedule schedule) {
    StringBuilder out = new StringBuilder();
    for (Task task : schedule.tasks) {
      out.append(task.id).append(':').append(task.name).append(':').append(task.durationMinutes)
          .append(':').append(task.icon).append(':').append(task.color).append(':')
          .append(task.notes == null ? "" : task.notes).append(':')
          .append(task.isSplit() ? task.partsMinutes.length + "@" + task.intervalMinutes
              + (task.automaticTransitions ? "a" : "m") : "-").append('|');
    }
    return out.toString();
  }

  private String presetSignature(Data data) {
    StringBuilder out = new StringBuilder();
    for (Preset preset : data.presets) {
      out.append(preset.name).append(':').append(preset.schedule.tasks.size()).append('|');
    }
    return out.toString();
  }

  private void rebuildRows(Data data) {
    Activity c = activity();
    Ds ds = ds();
    listHost.removeAllViews();
    for (int index = 0; index < data.schedule.tasks.size(); index++) {
      final Task task = data.schedule.tasks.get(index);
      final int position = index;
      final boolean isOther = task.id.equals(data.schedule.otherId);
      final boolean last = index == data.schedule.tasks.size() - 1;

      LinearLayout row = new LinearLayout(c);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setBackground(ds.touch(Ds.RADIUS_CARD, ds.raised));
      row.setMinimumHeight(ds.dp(64));
      int pad = ds.dp(Ds.S2);
      row.setPaddingRelative(pad, ds.dp(Ds.S3), pad, ds.dp(Ds.S3));
      LinearLayout.LayoutParams rowParams = Widgets.fill();
      rowParams.topMargin = ds.dp(Ds.S2);

      ImageView handle = Widgets.iconButton(c, ds, R.drawable.ic_drag, ds.textMuted,
          s(R.string.cd_drag_handle));
      row.addView(handle, new LinearLayout.LayoutParams(ds.dp(48), ds.dp(48)));

      LinearLayout icon = Widgets.iconCircle(c, ds, Icons.task(task.icon), Palette.colorOf(task),
          38f);
      LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(ds.dp(38), ds.dp(38));
      iconParams.leftMargin = ds.dp(Ds.S1);
      iconParams.rightMargin = ds.dp(Ds.S3);
      row.addView(icon, iconParams);

      LinearLayout texts = new LinearLayout(c);
      texts.setOrientation(LinearLayout.VERTICAL);
      texts.addView(ds.text(c, task.name, Ds.TEXT_BODY, ds.textPrimary, true), Widgets.fill());
      texts.addView(ds.text(c, rowMeta(data, task, isOther), Ds.TEXT_EYEBROW, ds.textMuted, false),
          Widgets.fill());
      row.addView(texts, Widgets.weight(1f));

      // Two arrow buttons used to sit here as well, which made six controls on one row: at
      // 320dp the fixed widths left the task's own name about 58dp, and every one of them was
      // under the 48dp minimum because the layout params said so. Reordering keeps both of its
      // paths - the drag handle for a thumb and Move up / Move down in this sheet for TalkBack -
      // and the row is left with room for the thing it is actually about.
      final boolean isFirst = position == 0;
      ImageView more = Widgets.iconButton(c, ds, R.drawable.ic_tune, ds.textSecondary,
          s(R.string.cd_more_actions, task.name));
      more.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          showRowActions(task.id, isOther, isFirst, last);
        }
      });
      row.addView(more, new LinearLayout.LayoutParams(ds.dp(48), ds.dp(48)));

      row.setContentDescription(task.name + ", " + rowMeta(data, task, isOther));
      row.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          showEditor(task.id);
        }
      });
      new DragReorder(listHost, row, handle, new DragReorder.Callback() {
        @Override
        public void onMoved(int from, int to) {
          move(task.id, from, to);
        }
      });
      listHost.addView(row, rowParams);
    }
  }

  private String rowMeta(Data data, Task task, boolean isOther) {
    StringBuilder out = new StringBuilder();
    out.append(Pickers.durationLabel(task.durationMinutes));
    if (task.isSplit()) {
      out.append(" · ").append(s(R.string.split_summary, task.partsMinutes.length,
          task.intervalMinutes));
    }
    if (isOther) out.append(" · ").append(s(R.string.field_donor));
    if (task.notes != null && !task.notes.trim().isEmpty()) {
      out.append(" · ").append(s(R.string.field_notes));
    }
    int available = RoutineEngine.availableMinutes(data, task.id);
    if (available < task.durationMinutes) {
      out.append(" · ").append(s(R.string.available_minutes, available));
    }
    return out.toString();
  }

  private void move(String taskId, int from, int to) {
    if (from == to) return;
    int direction = to > from ? 1 : -1;
    Operation last = null;
    for (int step = 0; step < Math.abs(to - from); step++) {
      last = Tracker.reorderTask(activity(), taskId, direction);
      if (!last.ok) break;
    }
    host.refresh();
    if (last != null && !last.ok) host.showOperation(last);
  }

  private void rebuildPresets(Data data) {
    Activity c = activity();
    Ds ds = ds();
    presetHost.removeAllViews();
    presetEmpty.setVisibility(data.presets.isEmpty() ? View.VISIBLE : View.GONE);
    for (final Preset preset : data.presets) {
      LinearLayout row = new LinearLayout(c);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setMinimumHeight(ds.dp(52));

      LinearLayout texts = new LinearLayout(c);
      texts.setOrientation(LinearLayout.VERTICAL);
      texts.addView(ds.text(c, preset.name, Ds.TEXT_BODY, ds.textPrimary, false), Widgets.fill());
      int total = 0;
      for (Task task : preset.schedule.tasks) total += task.durationMinutes;
      texts.addView(ds.text(c, s(R.string.template_detail, preset.schedule.tasks.size(),
          Pickers.durationLabel(total)), Ds.TEXT_EYEBROW, ds.textMuted, false), Widgets.fill());
      row.addView(texts, Widgets.weight(1f));

      TextView load = Widgets.textButton(c, ds, s(R.string.preset_load));
      load.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          Operation operation = Tracker.loadPreset(activity(), preset.name);
          host.showOperation(operation);
          if (operation.ok) host.refresh();
        }
      });
      row.addView(load, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
          ViewGroup.LayoutParams.WRAP_CONTENT));

      ImageView rename = Widgets.iconButton(c, ds, R.drawable.ic_edit, ds.textSecondary,
          s(R.string.rename) + " " + preset.name);
      rename.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          showPresetRename(preset.name);
        }
      });
      row.addView(rename, new LinearLayout.LayoutParams(ds.dp(48), ds.dp(48)));

      ImageView delete = Widgets.iconButton(c, ds, R.drawable.ic_delete, ds.negative,
          s(R.string.delete) + " " + preset.name);
      delete.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          Operation operation = Tracker.deletePreset(activity(), preset.name);
          host.showOperation(operation);
          if (operation.ok) host.refresh();
        }
      });
      row.addView(delete, new LinearLayout.LayoutParams(ds.dp(48), ds.dp(48)));

      presetHost.addView(row, Widgets.fill());
    }
  }

  private void rebuildTemplates() {
    Activity c = activity();
    Ds ds = ds();
    templateHost.removeAllViews();
    for (final String key : RoutineEngine.templateKeys()) {
      Schedule sample = RoutineEngine.templateSchedule(key);
      if (sample == null) continue;
      LinearLayout row = new LinearLayout(c);
      row.setOrientation(LinearLayout.VERTICAL);
      row.setBackground(ds.touch(Ds.RADIUS_CHIP, 0));
      row.setMinimumHeight(ds.dp(52));
      int pad = ds.dp(Ds.S2);
      row.setPaddingRelative(pad, ds.dp(Ds.S3), pad, ds.dp(Ds.S3));
      row.addView(ds.text(c, templateLabel(key), Ds.TEXT_BODY, ds.textPrimary, true),
          Widgets.fill());
      row.addView(ds.text(c, s(R.string.template_detail, sample.tasks.size(),
          sampleNames(sample)), Ds.TEXT_LABEL, ds.textMuted, false), Widgets.fill());
      row.setContentDescription(templateLabel(key) + ", "
          + s(R.string.template_detail, sample.tasks.size(), sampleNames(sample)));
      row.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          host.haptic(view);
          Operation operation = Tracker.applyTemplate(activity(), key, templateLabel(key));
          host.showOperation(operation);
          if (operation.ok) host.refresh();
        }
      });
      templateHost.addView(row, Widgets.fill());
    }
  }

  private String templateLabel(String key) {
    if (RoutineEngine.TEMPLATE_STUDENT.equals(key)) return s(R.string.template_student);
    if (RoutineEngine.TEMPLATE_SHIFT.equals(key)) return s(R.string.template_shift);
    if (RoutineEngine.TEMPLATE_BALANCED.equals(key)) return s(R.string.template_balanced);
    if (RoutineEngine.TEMPLATE_FOCUS.equals(key)) return s(R.string.template_focus);
    if (RoutineEngine.TEMPLATE_WELLNESS.equals(key)) return s(R.string.template_wellness);
    return s(R.string.template_default);
  }

  private String sampleNames(Schedule schedule) {
    StringBuilder out = new StringBuilder();
    int shown = 0;
    for (Task task : schedule.tasks) {
      if (shown >= 3) {
        out.append(" …");
        break;
      }
      if (shown > 0) out.append(", ");
      out.append(task.name);
      shown++;
    }
    return out.toString();
  }

  // ------------------------------------------------------------------ editor

  /**
   * Per-editor state, held in an object rather than in screen fields so a nested picker repaints
   * exactly the editor that opened it and two sheets can never share a selection.
   */
  private final class Editor {
    final Activity activity;
    final Ds ds;
    final Data data;
    final Task task;
    final int[] icon;
    final int[] color;
    final String[] donor;
    LinearLayout identity;

    Editor(Data data, Task task) {
      this.activity = activity();
      this.ds = ds();
      this.data = data;
      this.task = task;
      this.icon = new int[] { task == null ? RoutineEngine.ICON_OTHER : task.icon };
      this.color = new int[] { task == null ? RoutineEngine.COLOR_AUTO : task.color };
      this.donor = new String[] { defaultDonor(data, task == null ? null : task.id) };
    }

    int resolvedColor() {
      return Palette.colorOf(icon[0], color[0]);
    }

    void repaintIdentity() {
      if (identity == null) return;
      int resolved = resolvedColor();
      android.graphics.drawable.GradientDrawable background =
          new android.graphics.drawable.GradientDrawable();
      background.setCornerRadius(ds.dp(24));
      background.setColor(Palette.withAlpha(resolved, ds.light ? 0x24 : 0x2E));
      background.setStroke(Math.max(1, ds.dp(1)), Palette.withAlpha(resolved, 0x66));
      identity.setBackground(background);
      View child = identity.getChildAt(0);
      if (child instanceof ImageView) {
        ((ImageView) child).setImageResource(Icons.task(icon[0]));
        Widgets.tint((ImageView) child, resolved);
      }
    }
  }

  /** The task editor; {@code taskId == null} adds a new task. */
  public void showEditor(final String taskId) {
    final Activity c = activity();
    final Ds ds = ds();
    final Data data = host.data();
    final Task task = taskId == null ? null : data.schedule.find(taskId);
    if (taskId != null && task == null) return;
    final Editor editor = new Editor(data, task);

    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);

    final EditText nameField = Widgets.textField(c, ds, s(R.string.field_name),
        task == null ? "" : task.name, false);
    body.addView(Widgets.labeled(c, ds, s(R.string.field_name), nameField), Widgets.fill());
    addGapTo(body, Ds.S4);

    // Glyph and colour, with a live preview so the choice is visible before saving.
    LinearLayout identityRow = Widgets.row(c, ds);
    editor.identity = Widgets.iconCircle(c, ds, Icons.task(editor.icon[0]),
        editor.resolvedColor(), 48f);
    identityRow.addView(editor.identity, new LinearLayout.LayoutParams(ds.dp(48), ds.dp(48)));
    LinearLayout pickers = new LinearLayout(c);
    pickers.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams pickerParams = new LinearLayout.LayoutParams(0,
        ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    pickerParams.leftMargin = ds.dp(Ds.S3);
    TextView pickIcon = Widgets.tonalButton(c, ds, s(R.string.field_icon), ds.textSecondary);
    pickIcon.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        Pickers.iconPicker(c, ds, editor.icon[0], editor.resolvedColor(),
            new Pickers.IntListener() {
              @Override
              public void onPick(int value) {
                editor.icon[0] = value;
                editor.repaintIdentity();
              }
            });
      }
    });
    pickers.addView(pickIcon, Widgets.fill());
    TextView pickColor = Widgets.tonalButton(c, ds, s(R.string.field_color), ds.textSecondary);
    pickColor.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        Pickers.colorPicker(c, ds, editor.color[0], new Pickers.IntListener() {
          @Override
          public void onPick(int value) {
            editor.color[0] = value;
            editor.repaintIdentity();
          }
        });
      }
    });
    LinearLayout.LayoutParams colorParams = Widgets.fill();
    colorParams.topMargin = ds.dp(Ds.S2);
    pickers.addView(pickColor, colorParams);
    identityRow.addView(pickers, pickerParams);
    body.addView(identityRow, Widgets.fill());
    addGapTo(body, Ds.S4);

    final Stepper stepper = new Stepper(c, ds, 5, RoutineEngine.DAY_MINUTES, 5,
        task == null ? 30 : task.durationMinutes, "", s(R.string.field_duration));
    final String[] donorSelection = editor.donor;
    final LinearLayout donorHost = new LinearLayout(c);
    donorHost.setOrientation(LinearLayout.VERTICAL);
    final TextView donorPreview = ds.text(c, "", Ds.TEXT_LABEL, ds.textSecondary, false);
    final Runnable previewDonor = new Runnable() {
      @Override
      public void run() {
        int duration = stepper.getValue();
        int current = task == null ? 0 : task.durationMinutes;
        int delta = duration - current;
        Task donorTask = data.schedule.find(donorSelection[0]);
        String donorName = donorTask == null ? "" : donorTask.name;
        StringBuilder text = new StringBuilder();
        if (delta == 0) {
          text.append(s(R.string.donor_preview_none));
        } else if (delta > 0) {
          text.append(s(R.string.donor_preview_give, donorName, delta));
        } else {
          text.append(s(R.string.donor_preview_take, donorName, -delta));
        }
        boolean unfunded = false;
        if (donorTask != null) {
          int available = RoutineEngine.availableMinutes(data, donorTask.id);
          text.append(" · ").append(s(R.string.available_minutes, available));
          unfunded = delta > available;
        }
        donorPreview.setText(text.toString());
        donorPreview.setTextColor(unfunded ? ds.negative : ds.textSecondary);
      }
    };
    stepper.setListener(new Stepper.Listener() {
      @Override
      public void onChange(int value) {
        previewDonor.run();
      }
    });
    body.addView(Widgets.labeled(c, ds, s(R.string.field_duration), stepper), Widgets.fill());
    addGapTo(body, Ds.S3);
    body.addView(Widgets.sectionHeader(c, ds, s(R.string.field_donor)), Widgets.fill());
    body.addView(donorHost, Widgets.fill());
    LinearLayout.LayoutParams previewParams = Widgets.fill();
    previewParams.topMargin = ds.dp(Ds.S3);
    body.addView(donorPreview, previewParams);
    donorChips(donorHost, data, taskId, donorSelection, null, previewDonor);
    addGapTo(body, Ds.S4);

    final EditText notesField = Widgets.multilineField(c, ds, s(R.string.field_notes),
        task == null || task.notes == null ? "" : task.notes);
    body.addView(Widgets.labeled(c, ds, s(R.string.field_notes), notesField), Widgets.fill());
    final TextView noteCounter = ds.text(c, "", Ds.TEXT_EYEBROW, ds.textMuted, false);
    LinearLayout.LayoutParams counterParams = Widgets.fill();
    counterParams.topMargin = ds.dp(Ds.S1);
    body.addView(noteCounter, counterParams);
    notesField.addTextChangedListener(new TextWatcher() {
      @Override
      public void beforeTextChanged(CharSequence text, int start, int count, int after) {}

      @Override
      public void onTextChanged(CharSequence text, int start, int before, int count) {
        noteCounter.setText(text.length() + " / " + RoutineEngine.MAX_NOTE_CHARS);
        noteCounter.setTextColor(text.length() > RoutineEngine.MAX_NOTE_CHARS ? ds.negative
            : ds.textMuted);
      }

      @Override
      public void afterTextChanged(Editable text) {}
    });
    noteCounter.setText((task == null || task.notes == null ? 0 : task.notes.length())
        + " / " + RoutineEngine.MAX_NOTE_CHARS);
    previewDonor.run();

    if (task != null) {
      // Structural and destructive actions live in the same sheet, below the form.
      LinearLayout actions = Widgets.row(c, ds);
      TextView split = Widgets.textButton(c, ds, s(R.string.action_split));
      split.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          showSplitEditor(task.id);
        }
      });
      actions.addView(split, Widgets.weight(1f));
      TextView duplicate = Widgets.textButton(c, ds, s(R.string.action_duplicate));
      duplicate.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          showDuplicate(task.id);
        }
      });
      actions.addView(duplicate, Widgets.weight(1f));
      TextView delete = Widgets.destructiveButton(c, ds, s(R.string.action_delete));
      delete.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          showDelete(task.id);
        }
      });
      actions.addView(delete, Widgets.weight(1f));
      LinearLayout.LayoutParams actionParams = Widgets.fill();
      actionParams.topMargin = ds.dp(Ds.S4);
      body.addView(actions, actionParams);
    }

    Sheet.show(c, s(task == null ? R.string.new_task_title : R.string.edit_task_title), body,
        s(R.string.save), new Sheet.Action() {
          @Override
          public void run() {
            String name = nameField.getText().toString().trim();
            String notes = notesField.getText().toString();
            int duration = stepper.getValue();
            Operation operation = task == null
                ? Tracker.addTask(c, name, editor.icon[0], editor.color[0], notes, duration,
                    donorSelection[0])
                : Tracker.editTask(c, task.id, name, editor.icon[0], editor.color[0], notes,
                    duration, donorSelection[0]);
            host.showOperation(operation);
            if (operation.ok) {
              host.haptic(null);
              host.refresh();
            }
          }
        });
  }

  /**
   * Chip row for choosing a donor or recipient. {@code cap} is repainted with the selection so a
   * duplicate sheet always shows the largest amount the chosen task can actually fund.
   */
  private void donorChips(LinearLayout parent, final Data data, final String excludeId,
      final String[] selection, final TextView cap, final Runnable onChange) {
    final Activity c = activity();
    final Ds ds = ds();
    final LinearLayout hostView = new LinearLayout(c);
    hostView.setOrientation(LinearLayout.VERTICAL);
    parent.addView(hostView, Widgets.fill());
    final Runnable[] repaintRef = new Runnable[1];
    repaintRef[0] = new Runnable() {
      @Override
      public void run() {
        hostView.removeAllViews();
        LinearLayout line = Widgets.row(c, ds);
        int placed = 0;
        for (final Task candidate : data.schedule.tasks) {
          if (candidate.id.equals(excludeId)) continue;
          TextView chip = Widgets.choiceChip(c, ds, candidate.name,
              candidate.id.equals(selection[0]));
          chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
              selection[0] = candidate.id;
              repaintRef[0].run();
              if (onChange != null) onChange.run();
            }
          });
          LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
              ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
          params.rightMargin = ds.dp(Ds.S2);
          params.bottomMargin = ds.dp(Ds.S2);
          line.addView(chip, params);
          placed++;
          if (placed % 3 == 0) {
            hostView.addView(line, Widgets.fill());
            line = Widgets.row(c, ds);
          }
        }
        if (line.getChildCount() > 0) hostView.addView(line, Widgets.fill());
        if (cap != null) {
          cap.setText(s(R.string.max_fundable,
              RoutineEngine.availableMinutes(data, selection[0])));
        }
      }
    };
    repaintRef[0].run();
  }

  // ------------------------------------------------------------------ split

  private void chooseTaskForSplit() {
    final Data data = host.data();
    ArrayList<String> names = new ArrayList<String>();
    final ArrayList<String> ids = new ArrayList<String>();
    for (Task task : data.schedule.tasks) {
      if (task.id.equals(data.schedule.otherId)) continue;
      names.add(task.name);
      ids.add(task.id);
    }
    if (ids.isEmpty()) return;
    Pickers.choose(activity(), s(R.string.split_title), names.toArray(new String[names.size()]),
        null, -1, new Pickers.IntListener() {
          @Override
          public void onPick(int value) {
            showSplitEditor(ids.get(value));
          }
        });
  }

  /** Per-sheet split state, so the parts list repaints itself without screen-wide fields. */
  private final class SplitEditor {
    final Activity activity;
    final Ds ds;
    final Task task;
    final ArrayList<Integer> parts = new ArrayList<Integer>();
    LinearLayout host;
    TextView total;
    /** Held so repaint() can disable it at the part limit instead of letting it tap dead. */
    TextView addPart;

    SplitEditor(Task task) {
      this.activity = activity();
      this.ds = ds();
      this.task = task;
      if (task.isSplit()) {
        for (int value : task.partsMinutes) parts.add(Integer.valueOf(value));
      } else {
        int first = Math.max(5, task.durationMinutes / 2);
        parts.add(Integer.valueOf(first));
        parts.add(Integer.valueOf(Math.max(5, task.durationMinutes - first)));
      }
    }

    void repaint() {
      host.removeAllViews();
      for (int index = 0; index < parts.size(); index++) {
        final int position = index;
        LinearLayout line = Widgets.row(activity, ds);
        line.addView(ds.text(activity, s(R.string.part_indicator, position + 1, parts.size()),
            Ds.TEXT_BODY_SMALL, ds.textSecondary, false), Widgets.weight(1f));
        Stepper stepper = new Stepper(activity, ds, 5, Math.max(5, task.durationMinutes), 5,
            parts.get(position).intValue(), "", s(R.string.split_parts_title));
        stepper.setListener(new Stepper.Listener() {
          @Override
          public void onChange(int value) {
            parts.set(position, Integer.valueOf(value));
            updateTotal();
          }
        });
        line.addView(stepper, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));
        ImageView remove = Widgets.iconButton(activity, ds, R.drawable.ic_minus, ds.negative,
            s(R.string.cd_remove_part));
        boolean removable = parts.size() > 2;
        remove.setEnabled(removable);
        remove.setAlpha(removable ? 1f : 0.35f);
        remove.setOnClickListener(new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            if (parts.size() <= 2) return;
            parts.remove(position);
            repaint();
          }
        });
        line.addView(remove, new LinearLayout.LayoutParams(ds.dp(48), ds.dp(48)));
        LinearLayout.LayoutParams lineParams = Widgets.fill();
        lineParams.bottomMargin = ds.dp(Ds.S2);
        host.addView(line, lineParams);
      }
      updateTotal();
      // The remove buttons are dimmed when a split is down to two parts; the add button has to say
      // the same at the other end, or it looks live and does nothing at the limit.
      boolean canAdd = parts.size() < RoutineEngine.MAX_SPLIT_PARTS;
      if (addPart != null) {
        addPart.setEnabled(canAdd);
        addPart.setAlpha(canAdd ? 1f : 0.35f);
      }
    }

    /** The engine rejects a split whose parts do not add up; the sheet says so up front. */
    void updateTotal() {
      int sum = 0;
      for (Integer value : parts) sum += value.intValue();
      if (sum == task.durationMinutes) {
        total.setText(s(R.string.split_total_ok));
        total.setTextColor(ds.positive);
      } else {
        total.setText(s(R.string.split_total, sum, task.durationMinutes));
        total.setTextColor(ds.negative);
      }
    }

    int[] values() {
      int[] out = new int[parts.size()];
      for (int i = 0; i < parts.size(); i++) out[i] = parts.get(i).intValue();
      return out;
    }
  }

  /**
   * The split editor: part durations that must add up to the allocation, an interval and the
   * automatic-break switch. The engine still validates that Other can fund the breaks.
   */
  public void showSplitEditor(final String taskId) {
    final Activity c = activity();
    final Ds ds = ds();
    Data data = host.data();
    Task found = data.schedule.find(taskId);
    if (found == null || found.id.equals(data.schedule.otherId)) return;
    final Task task = found;
    final SplitEditor editor = new SplitEditor(task);
    final boolean[] automatic = { task.automaticTransitions };

    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    body.addView(Widgets.sectionHeader(c, ds, s(R.string.split_parts_title)), Widgets.fill());
    editor.host = new LinearLayout(c);
    editor.host.setOrientation(LinearLayout.VERTICAL);
    body.addView(editor.host, Widgets.fill());
    editor.total = ds.text(c, "", Ds.TEXT_LABEL, ds.textSecondary, false);
    LinearLayout.LayoutParams totalParams = Widgets.fill();
    totalParams.topMargin = ds.dp(Ds.S3);
    body.addView(editor.total, totalParams);

    LinearLayout controls = Widgets.row(c, ds);
    final TextView addPart = Widgets.tonalButton(c, ds, s(R.string.split_add_part), ds.accent);
    editor.addPart = addPart;
    addPart.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        if (editor.parts.size() >= RoutineEngine.MAX_SPLIT_PARTS) return;
        editor.parts.add(Integer.valueOf(5));
        editor.repaint();
      }
    });
    controls.addView(addPart, Widgets.weight(1f));
    TextView equal = Widgets.tonalButton(c, ds, s(R.string.split_equal), ds.textSecondary);
    equal.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        int count = editor.parts.size();
        int base = Math.max(5, task.durationMinutes / count);
        editor.parts.clear();
        for (int i = 0; i < count; i++) editor.parts.add(Integer.valueOf(base));
        editor.parts.set(count - 1,
            Integer.valueOf(Math.max(5, task.durationMinutes - base * (count - 1))));
        editor.repaint();
      }
    });
    LinearLayout.LayoutParams equalParams = Widgets.weight(1f);
    equalParams.leftMargin = ds.dp(Ds.S2);
    controls.addView(equal, equalParams);
    LinearLayout.LayoutParams controlParams = Widgets.fill();
    controlParams.topMargin = ds.dp(Ds.S3);
    body.addView(controls, controlParams);

    final Stepper intervalStepper = new Stepper(c, ds, 0, 180, 5, task.intervalMinutes, "",
        s(R.string.split_interval));
    LinearLayout.LayoutParams intervalParams = Widgets.fill();
    intervalParams.topMargin = ds.dp(Ds.S4);
    body.addView(Widgets.labeled(c, ds, s(R.string.split_interval), intervalStepper),
        intervalParams);

    LinearLayout automaticRow = Widgets.switchRow(c, ds, s(R.string.split_automatic), null,
        automatic[0], new CompoundButton.OnCheckedChangeListener() {
          @Override
          public void onCheckedChanged(CompoundButton button, boolean checked) {
            automatic[0] = checked;
          }
        });
    LinearLayout.LayoutParams automaticParams = Widgets.fill();
    automaticParams.topMargin = ds.dp(Ds.S3);
    body.addView(automaticRow, automaticParams);

    if (task.isSplit()) {
      TextView clear = Widgets.destructiveButton(c, ds, s(R.string.split_clear));
      clear.setOnClickListener(new View.OnClickListener() {
        @Override
        public void onClick(View view) {
          Operation operation = Tracker.clearSplit(c, taskId);
          host.showOperation(operation);
          if (operation.ok) host.refresh();
        }
      });
      LinearLayout.LayoutParams clearParams = Widgets.fill();
      clearParams.topMargin = ds.dp(Ds.S3);
      body.addView(clear, clearParams);
    }

    editor.repaint();

    Sheet.show(c, s(R.string.split_title) + " · " + task.name, body, s(R.string.apply),
        new Sheet.Action() {
          @Override
          public void run() {
            Operation operation = Tracker.configureSplit(c, taskId, editor.values(),
                intervalStepper.getValue(), automatic[0]);
            host.showOperation(operation);
            if (operation.ok) host.refresh();
          }
        });
  }

  // ------------------------------------------------------------------ destructive

  private void showDuplicate(final String taskId) {
    final Activity c = activity();
    final Ds ds = ds();
    final Data data = host.data();
    final Task task = data.schedule.find(taskId);
    if (task == null) return;
    final String[] donor = { defaultDonor(data, taskId) };

    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    body.addView(ds.text(c, s(R.string.duplicate_hint), Ds.TEXT_LABEL, ds.textSecondary, false),
        Widgets.fill());
    addGapTo(body, Ds.S4);
    final Stepper stepper = new Stepper(c, ds, 5, Math.max(5, task.durationMinutes), 5,
        task.durationMinutes, "", s(R.string.duplicate_size));
    body.addView(Widgets.labeled(c, ds, s(R.string.duplicate_size), stepper), Widgets.fill());
    final TextView cap = ds.text(c, s(R.string.max_fundable,
        RoutineEngine.availableMinutes(data, donor[0])), Ds.TEXT_EYEBROW, ds.textMuted, false);
    LinearLayout.LayoutParams capParams = Widgets.fill();
    capParams.topMargin = ds.dp(Ds.S2);
    body.addView(cap, capParams);
    addGapTo(body, Ds.S4);
    body.addView(Widgets.sectionHeader(c, ds, s(R.string.field_donor)), Widgets.fill());
    donorChips(body, data, null, donor, cap, null);

    Sheet.show(c, s(R.string.duplicate_title) + " · " + task.name, body,
        s(R.string.duplicate_full, task.durationMinutes), new Sheet.Action() {
          @Override
          public void run() {
            Operation operation = Tracker.duplicateTask(c, taskId, stepper.getValue(), donor[0]);
            host.showOperation(operation);
            if (operation.ok) host.refresh();
          }
        });
  }

  private void showDelete(final String taskId) {
    final Activity c = activity();
    final Ds ds = ds();
    final Data data = host.data();
    final Task task = data.schedule.find(taskId);
    if (task == null) return;
    final String[] recipient = { defaultDonor(data, taskId) };

    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    body.addView(ds.text(c, s(R.string.delete_task_warning), Ds.TEXT_LABEL, ds.textSecondary,
        false), Widgets.fill());
    addGapTo(body, Ds.S4);
    body.addView(Widgets.sectionHeader(c, ds, s(R.string.field_recipient)), Widgets.fill());
    donorChips(body, data, taskId, recipient, null, null);

    Sheet.show(c, s(R.string.delete_task_title) + " · " + task.name, body, s(R.string.delete),
        new Sheet.Action() {
          @Override
          public void run() {
            Operation operation = Tracker.deleteTask(c, taskId, recipient[0]);
            if (!operation.ok) {
              host.showOperation(operation);
              return;
            }
            host.refresh();
            // Undo re-adds the same allocation, funded by the task that received the minutes.
            Snack.show(c, s(R.string.task_deleted, task.name), s(R.string.undo),
                new Snack.Action() {
                  @Override
                  public void run() {
                    Operation undo = Tracker.addTask(c, task.name, task.icon, task.color,
                        task.notes, task.durationMinutes, recipient[0]);
                    host.showOperation(undo);
                    if (undo.ok) host.refresh();
                  }
                });
          }
        }, s(R.string.cancel), null);
  }

  private void confirmRestoreDefaults() {
    Activity c = activity();
    Ds ds = ds();
    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    body.addView(ds.text(c, s(R.string.restore_defaults_warning), Ds.TEXT_BODY_SMALL,
        ds.textPrimary, false), Widgets.fill());
    Sheet.show(c, s(R.string.restore_defaults), body, s(R.string.restore_defaults),
        new Sheet.Action() {
          @Override
          public void run() {
            Operation operation = Tracker.restoreDefaults(activity());
            host.showOperation(operation);
            if (operation.ok) host.refresh();
          }
        }, s(R.string.cancel), null);
  }

  /**
   * The row's overflow sheet. Reordering is offered here as well as through the drag handle, and the
   * direction that cannot apply - up on the first row, down on the last - is left out rather than
   * shown disabled, so the sheet never offers something that will refuse.
   */
  private void showRowActions(final String taskId, final boolean isOther, boolean isFirst,
      boolean isLast) {
    ArrayList<String> options = new ArrayList<String>();
    final ArrayList<Integer> actions = new ArrayList<Integer>();
    options.add(s(R.string.action_edit));
    actions.add(Integer.valueOf(1));
    if (!isFirst) {
      options.add(s(R.string.action_move_up));
      actions.add(Integer.valueOf(5));
    }
    if (!isLast) {
      options.add(s(R.string.action_move_down));
      actions.add(Integer.valueOf(6));
    }
    if (!isOther) {
      options.add(s(R.string.action_split));
      actions.add(Integer.valueOf(2));
    }
    options.add(s(R.string.action_duplicate));
    actions.add(Integer.valueOf(3));
    options.add(s(R.string.action_delete));
    actions.add(Integer.valueOf(4));
    Pickers.choose(activity(), s(R.string.row_actions_title),
        options.toArray(new String[options.size()]), null, -1, new Pickers.IntListener() {
          @Override
          public void onPick(int value) {
            int action = actions.get(value).intValue();
            if (action == 1) showEditor(taskId);
            else if (action == 2) showSplitEditor(taskId);
            else if (action == 3) showDuplicate(taskId);
            else if (action == 4) showDelete(taskId);
            else reorder(taskId, action == 5 ? -1 : 1);
          }
        });
  }

  /** One step of the same engine-mediated reorder the arrows used to perform. */
  private void reorder(String taskId, int direction) {
    host.haptic(null);
    Operation operation = Tracker.reorderTask(activity(), taskId, direction);
    host.showOperation(operation);
    if (operation.ok) host.refresh();
  }

  // ------------------------------------------------------------------ presets

  private void showPresetSave() {
    final Activity c = activity();
    final EditText field = Widgets.textField(c, ds(), s(R.string.preset_name_hint), "", false);
    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    body.addView(field, Widgets.fill());
    Sheet.show(c, s(R.string.preset_save), body, s(R.string.save), new Sheet.Action() {
      @Override
      public void run() {
        Operation operation = Tracker.savePreset(c, field.getText().toString().trim());
        host.showOperation(operation);
        if (operation.ok) host.refresh();
      }
    });
  }

  private void showPresetRename(final String oldName) {
    final Activity c = activity();
    final EditText field = Widgets.textField(c, ds(), s(R.string.preset_name_hint), oldName, false);
    LinearLayout body = new LinearLayout(c);
    body.setOrientation(LinearLayout.VERTICAL);
    body.addView(field, Widgets.fill());
    Sheet.show(c, s(R.string.rename), body, s(R.string.save), new Sheet.Action() {
      @Override
      public void run() {
        Operation operation = Tracker.renamePreset(c, oldName, field.getText().toString().trim());
        host.showOperation(operation);
        if (operation.ok) host.refresh();
      }
    });
  }

  // ------------------------------------------------------------------ helpers

  /** Other is the default donor, matching the engine's own preference. */
  private String defaultDonor(Data data, String excludeId) {
    if (!data.schedule.otherId.equals(excludeId)) return data.schedule.otherId;
    for (Task task : data.schedule.tasks) {
      if (!task.id.equals(excludeId)) return task.id;
    }
    return data.schedule.otherId;
  }

  private void addGapTo(LinearLayout parent, float dp) {
    parent.addView(Widgets.spacer(activity(), ds(), dp), Widgets.gap(ds(), dp));
  }
}
