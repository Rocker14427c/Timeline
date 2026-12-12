package com.timeline24.tracker.ui;

import android.app.Activity;
import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.timeline24.tracker.R;

/**
 * First-run onboarding: four short pages that explain the midnight start, the 1,440-minute budget,
 * customization and privacy, then a fifth page offering the two optional system permissions
 * (notifications, battery optimization) as cards that say plainly whether each is granted.
 *
 * <p>Built as a {@link FrameLayout} overlay that {@code MainActivity} adds <em>above</em> the shell
 * rather than into it. Adding it as a third child of the shell's vertical LinearLayout was the bug
 * that made the app unusable on first run: the shell already spends its height on the weighted
 * screen host plus the tab bar, so a MATCH_PARENT sibling was laid out <em>below</em> the tab bar,
 * the buttons fell off the display and there was no way to reach Today.
 *
 * <p>The page content scrolls and the buttons are pinned below it, so every page is reachable at
 * 320x568dp with the font scale at 2.0. Insets are applied here as well as on the shell, because
 * the shell's listener pads its own children and cannot reach a sibling.
 */
public final class Onboarding {

  public interface Listener {
    void onFinish();
  }

  /** Four copy pages plus the permissions page. */
  private static final int PAGES = 5;

  private final Activity activity;
  private final Ds ds;
  private final Listener listener;
  private final FrameLayout root;
  private final ScrollView scroll;
  private final TextView title;
  private final TextView body;
  private final LinearLayout permissions;
  private final View[] dots;
  private final TextView back;
  private final TextView next;
  private final PermissionSlot notifications;
  private final PermissionSlot battery;
  private int page;

  /** One permission card: its state line and the button that asks for it. */
  private static final class PermissionSlot {
    final TextView state;
    final TextView action;

    PermissionSlot(TextView state, TextView action) {
      this.state = state;
      this.action = action;
    }
  }

  public Onboarding(Activity activity, Ds ds, Listener listener) {
    this.activity = activity;
    this.ds = ds;
    this.listener = listener;

    root = new FrameLayout(activity);
    root.setBackgroundColor(ds.base);
    // Swallows touches so nothing behind the tour can be tapped, and takes the insets itself: the
    // shell pads its own children and this view is a sibling of the shell, not one of them.
    root.setClickable(true);
    root.setFocusable(true);
    root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
      @Override
      public android.view.WindowInsets onApplyWindowInsets(View target,
          android.view.WindowInsets insets) {
        target.setPadding(0, insets.getSystemWindowInsetTop(), 0,
            insets.getSystemWindowInsetBottom());
        return insets;
      }
    });

    LinearLayout content = new LinearLayout(activity);
    content.setOrientation(LinearLayout.VERTICAL);
    root.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT));

    // The page is the part that can grow past the screen at a large font scale, so it is the part
    // that scrolls; fillViewport keeps short pages top-aligned instead of centred.
    scroll = new ScrollView(activity);
    scroll.setFillViewport(true);
    scroll.setVerticalScrollbarPosition(View.SCROLLBAR_POSITION_RIGHT);
    content.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0,
        1f));

    LinearLayout pageHost = new LinearLayout(activity);
    pageHost.setOrientation(LinearLayout.VERTICAL);
    int horizontal = ds.dp(Ds.S6);
    pageHost.setPaddingRelative(horizontal, ds.dp(Ds.S6), horizontal, ds.dp(Ds.S4));
    scroll.addView(pageHost, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT));

    LinearLayout card = Widgets.heroCard(activity, ds);
    pageHost.addView(card, Widgets.fill());
    title = ds.title(activity, "");
    card.addView(title, Widgets.fill());
    body = ds.text(activity, "", Ds.TEXT_BODY, ds.textSecondary, false);
    LinearLayout.LayoutParams bodyParams = Widgets.fill();
    bodyParams.topMargin = ds.dp(Ds.S3);
    card.addView(body, bodyParams);

    // The two optional permissions, each as a card that reports its own state.
    permissions = new LinearLayout(activity);
    permissions.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams permissionParams = Widgets.fill();
    permissionParams.topMargin = ds.dp(Ds.S4);
    pageHost.addView(permissions, permissionParams);

    notifications = permissionCard(permissions, R.drawable.ic_bell,
        activity.getString(R.string.notifications_title),
        activity.getString(R.string.notification_permission_body), ds.accent,
        new View.OnClickListener() {
          @Override
          public void onClick(View view) {
            Notifier.ensureChannels(activity);
            Notifier.requestPermission(activity);
          }
        });
    battery = permissionCard(permissions, R.drawable.ic_battery,
        activity.getString(R.string.battery_title),
        activity.getString(R.string.battery_summary), ds.textSecondary,
        new View.OnClickListener() {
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

    // Pinned below the scroll view, so it is on screen on every page at every font scale.
    LinearLayout bottom = new LinearLayout(activity);
    bottom.setOrientation(LinearLayout.VERTICAL);
    bottom.setPaddingRelative(horizontal, ds.dp(Ds.S4), horizontal, ds.dp(Ds.S5));
    content.addView(bottom, Widgets.fill());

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
    bottom.addView(dotRow, Widgets.fill());

    next = Widgets.filledButton(activity, ds, activity.getString(R.string.onboarding_next));
    next.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        if (page + 1 >= PAGES) finish();
        else show(page + 1);
      }
    });
    LinearLayout.LayoutParams nextParams = Widgets.fill();
    nextParams.topMargin = ds.dp(Ds.S4);
    bottom.addView(next, nextParams);

    LinearLayout textRow = Widgets.row(activity, ds);
    back = Widgets.textButton(activity, ds, activity.getString(R.string.onboarding_back));
    back.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        show(page - 1);
      }
    });
    textRow.addView(back, Widgets.weight(1f));
    TextView skip = Widgets.textButton(activity, ds, activity.getString(R.string.skip));
    skip.setOnClickListener(new View.OnClickListener() {
      @Override
      public void onClick(View view) {
        finish();
      }
    });
    textRow.addView(skip, Widgets.weight(1f));
    LinearLayout.LayoutParams textParams = Widgets.fill();
    textParams.topMargin = ds.dp(Ds.S1);
    bottom.addView(textRow, textParams);

    show(0);
  }

  /**
   * Builds one permission card and returns the views whose text and visibility track the grant.
   * The button disappears once the permission is held, so a granted card cannot be tapped into a
   * system dialog the user has already answered.
   */
  private PermissionSlot permissionCard(LinearLayout parent, int iconRes, CharSequence heading,
      CharSequence summary, int tint, View.OnClickListener onAllow) {
    LinearLayout card = Widgets.card(activity, ds);
    LinearLayout.LayoutParams cardParams = Widgets.fill();
    if (parent.getChildCount() > 0) cardParams.topMargin = ds.dp(Ds.S3);
    parent.addView(card, cardParams);

    LinearLayout header = Widgets.row(activity, ds);
    card.addView(header, Widgets.fill());
    LinearLayout icon = Widgets.iconCircle(activity, ds, iconRes, tint, 40f);
    header.addView(icon, new LinearLayout.LayoutParams(ds.dp(40), ds.dp(40)));
    LinearLayout texts = new LinearLayout(activity);
    texts.setOrientation(LinearLayout.VERTICAL);
    LinearLayout.LayoutParams textParams = Widgets.weight(1f);
    textParams.leftMargin = ds.dp(Ds.S3);
    header.addView(texts, textParams);
    texts.addView(ds.text(activity, heading, Ds.TEXT_BODY, ds.textPrimary, true), Widgets.fill());
    TextView summaryView = ds.text(activity, summary, Ds.TEXT_LABEL, ds.textMuted, false);
    LinearLayout.LayoutParams summaryParams = Widgets.fill();
    summaryParams.topMargin = ds.dp(2);
    texts.addView(summaryView, summaryParams);
    TextView state = ds.text(activity, "", Ds.TEXT_EYEBROW, ds.textMuted, true);
    LinearLayout.LayoutParams stateParams = Widgets.fill();
    stateParams.topMargin = ds.dp(Ds.S2);
    texts.addView(state, stateParams);

    TextView action = Widgets.tonalButton(activity, ds, activity.getString(R.string.allow), tint);
    action.setOnClickListener(onAllow);
    LinearLayout.LayoutParams actionParams = Widgets.fill();
    actionParams.topMargin = ds.dp(Ds.S3);
    card.addView(action, actionParams);
    return new PermissionSlot(state, action);
  }

  public View view() {
    return root;
  }

  /**
   * Steps back one page. Returns false on the first page, where the system back should leave the
   * activity instead: the tour is then still pending and comes back on the next launch, which is
   * what a user who backs out of a first-run tour expects.
   */
  public boolean back() {
    if (page <= 0) return false;
    show(page - 1);
    return true;
  }

  /**
   * Dismisses the tour and records that it was seen. Skip and Get started both come through here,
   * so a user who leaves the tour early is never shown it again and never lands on a half-seen page.
   */
  public void dismiss() {
    finish();
  }

  /**
   * Re-reads both grants. Called when the activity resumes, because both permissions are answered
   * outside this view: notifications by a system dialog, battery optimization by a settings screen.
   */
  public void refreshPermissions() {
    boolean canNotify = Notifier.permissionGranted(activity);
    notifications.state.setText(activity.getString(canNotify ? R.string.permission_granted
        : R.string.permission_not_granted));
    notifications.state.setTextColor(canNotify ? ds.positive : ds.textMuted);
    notifications.action.setVisibility(canNotify ? View.GONE : View.VISIBLE);

    boolean exempt = false;
    try {
      android.os.PowerManager power = (android.os.PowerManager)
          activity.getSystemService(Context.POWER_SERVICE);
      exempt = power != null && power.isIgnoringBatteryOptimizations(activity.getPackageName());
    } catch (Throwable ignored) {
      // A platform without the query simply keeps offering the button.
    }
    battery.state.setText(activity.getString(exempt ? R.string.permission_granted
        : R.string.permission_not_granted));
    battery.state.setTextColor(exempt ? ds.positive : ds.textMuted);
    battery.action.setVisibility(exempt ? View.GONE : View.VISIBLE);
  }

  private void show(int index) {
    page = Math.max(0, Math.min(PAGES - 1, index));
    int[] titles = { R.string.ob1_title, R.string.ob2_title, R.string.ob3_title,
        R.string.ob4_title, R.string.ob5_title };
    int[] bodies = { R.string.ob1_body, R.string.ob2_body, R.string.ob3_body,
        R.string.ob4_body, R.string.ob5_body };
    title.setText(activity.getString(titles[page]));
    body.setText(activity.getString(bodies[page]));
    boolean last = page + 1 >= PAGES;
    permissions.setVisibility(last ? View.VISIBLE : View.GONE);
    if (last) refreshPermissions();
    for (int i = 0; i < dots.length; i++) {
      android.graphics.drawable.GradientDrawable dot =
          new android.graphics.drawable.GradientDrawable();
      dot.setCornerRadius(ds.dp(4));
      dot.setColor(i == page ? ds.accent : ds.outline);
      dots[i].setBackground(dot);
      dots[i].setContentDescription((i + 1) + " / " + PAGES);
    }
    back.setVisibility(page == 0 ? View.INVISIBLE : View.VISIBLE);
    next.setText(activity.getString(last ? R.string.onboarding_get_started
        : R.string.onboarding_next));
    // A page reached from a longer one keeps the old scroll offset otherwise, which reads as a
    // page that starts in the middle of its own text.
    scroll.scrollTo(0, 0);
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
