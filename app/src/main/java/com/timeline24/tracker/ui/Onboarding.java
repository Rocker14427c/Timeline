package com.timeline24.tracker.ui;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.timeline24.tracker.R;

/**
 * First-run onboarding: four pages, built from framework views, that explain the midnight start,
 * the 1,440-minute budget, customization and recovery — then offer the two optional system
 * permissions (notifications, battery optimization) without ever requiring them.
 *
 * <p>Shown as an overlay above the shell so the app behind it is already settled and painted: the
 * first thing a new user sees after dismissing the tour is a correct Today screen.
 */
public final class Onboarding {

  public interface Listener {
    void onFinish();
  }

  private static final int PAGES = 4;

  private final Activity activity;
  private final Ds ds;
  private final Listener listener;
  private final LinearLayout root;
  private final TextView title;
  private final TextView body;
  private final View[] dots;
  private final TextView back;
  private final TextView next;
  private final LinearLayout optional;
  private int page;

  public Onboarding(Activity activity, Ds ds, Listener listener) {
    this.activity = activity;
    this.ds = ds;
    this.listener = listener;

    root = new LinearLayout(activity);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setBackgroundColor(ds.base);
    root.setClickable(true);
    root.setFocusable(true);
    int pad = ds.dp(Ds.S6);
    root.setPaddingRelative(pad, ds.dp(Ds.S8), pad, ds.dp(Ds.S6));

    LinearLayout card = Widgets.heroCard(activity, ds);
    title = ds.title(activity, "");
    card.addView(title, Widgets.fill());
    body = ds.text(activity, "", Ds.TEXT_BODY_SMALL, ds.textSecondary, false);
    LinearLayout.LayoutParams bodyParams = Widgets.fill();
    bodyParams.topMargin = ds.dp(Ds.S3);
    card.addView(body, bodyParams);
    LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    root.addView(card, cardParams);

    dots = new View[PAGES];
    LinearLayout dotRow = new LinearLayout(activity);
    dotRow.setOrientation(LinearLayout.HORIZONTAL);
    dotRow.setGravity(Gravity.CENTER);
    for (int i = 0; i < PAGES; i++) {
      View dot = new View(activity);
      dots[i] = dot;
      LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ds.dp(8), ds.dp(8));
      params.leftMargin = ds.dp(Ds.S1);
      params.rightMargin = ds.dp(Ds.S1);
      dotRow.addView(dot, params);
    }
    LinearLayout.LayoutParams dotParams = Widgets.fill();
    dotParams.topMargin = ds.dp(Ds.S5);
    root.addView(dotRow, dotParams);

    // Optional system permissions, offered once, both skippable.
    optional = new LinearLayout(activity);
    optional.setOrientation(LinearLayout.VERTICAL);
    TextView notifications = Widgets.tonalButton(activity, ds,
        activity.getString(R.string.notification_permission_title), ds.accent);
    notifications.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        Notifier.ensureChannels(activity);
        Notifier.requestPermission(activity);
      }
    });
    optional.addView(notifications, Widgets.fill());
    TextView battery = Widgets.tonalButton(activity, ds,
        activity.getString(R.string.battery_title), ds.textSecondary);
    LinearLayout.LayoutParams batteryParams = Widgets.fill();
    batteryParams.topMargin = ds.dp(Ds.S2);
    battery.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        Prefs.setBatteryAsked(activity);
        try {
          android.content.Intent intent = new android.content.Intent(
              android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
              android.net.Uri.parse("package:" + activity.getPackageName()));
          activity.startActivity(intent);
        } catch (Throwable ignored) {
          // Declining is supported; the tracker settles from timestamps either way.
        }
      }
    });
    optional.addView(battery, batteryParams);
    TextView batteryNote = ds.text(activity, activity.getString(R.string.battery_summary),
        Ds.TEXT_EYEBROW, ds.textMuted, false);
    LinearLayout.LayoutParams noteParams = Widgets.fill();
    noteParams.topMargin = ds.dp(Ds.S2);
    optional.addView(batteryNote, noteParams);
    LinearLayout.LayoutParams optionalParams = Widgets.fill();
    optionalParams.topMargin = ds.dp(Ds.S4);
    root.addView(optional, optionalParams);

    LinearLayout buttons = Widgets.row(activity, ds);
    LinearLayout.LayoutParams buttonParams = Widgets.fill();
    buttonParams.topMargin = ds.dp(Ds.S5);
    back = Widgets.textButton(activity, ds, activity.getString(R.string.onboarding_back));
    back.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        show(page - 1);
      }
    });
    buttons.addView(back, Widgets.weight(1f));
    TextView skip = Widgets.textButton(activity, ds, activity.getString(R.string.skip));
    skip.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        finish();
      }
    });
    buttons.addView(skip, Widgets.weight(1f));
    next = Widgets.filledButton(activity, ds, activity.getString(R.string.onboarding_next));
    next.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        if (page + 1 >= PAGES) finish();
        else show(page + 1);
      }
    });
    buttons.addView(next, Widgets.weight(1f));
    root.addView(buttons, buttonParams);

    show(0);
  }

  public View view() {
    return root;
  }

  /**
   * Dismisses the tour and records that it was seen. Back and Skip both come through here, so a
   * user who leaves the tour early is never shown it again and never lands on a half-seen page.
   */
  public void dismiss() {
    finish();
  }

  private void show(int index) {
    page = Math.max(0, Math.min(PAGES - 1, index));
    int[] titles = { R.string.ob1_title, R.string.ob2_title, R.string.ob3_title,
        R.string.ob4_title };
    int[] bodies = { R.string.ob1_body, R.string.ob2_body, R.string.ob3_body, R.string.ob4_body };
    title.setText(activity.getString(titles[page]));
    body.setText(activity.getString(bodies[page]));
    for (int i = 0; i < dots.length; i++) {
      android.graphics.drawable.GradientDrawable dot =
          new android.graphics.drawable.GradientDrawable();
      dot.setCornerRadius(ds.dp(4));
      dot.setColor(i == page ? ds.accent : ds.outline);
      dots[i].setBackground(dot);
      dots[i].setContentDescription((i + 1) + " / " + PAGES);
    }
    back.setVisibility(page == 0 ? View.INVISIBLE : View.VISIBLE);
    next.setText(page + 1 >= PAGES ? activity.getString(R.string.onboarding_get_started)
        : activity.getString(R.string.onboarding_next));
    optional.setVisibility(page + 1 >= PAGES ? View.VISIBLE : View.GONE);
    root.setContentDescription(title.getText());
    if (!Ds.animationsOff(activity)) {
      body.setAlpha(0f);
      body.animate().alpha(1f).setDuration(240L).start();
    }
  }

  private void finish() {
    Prefs.setOnboardingSeen(activity);
    if (listener != null) listener.onFinish();
  }
}
