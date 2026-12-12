package com.timeline24.tracker;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.timeline24.tracker.core.BackupCodec;
import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Operation;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.ui.Backup;
import com.timeline24.tracker.ui.BottomNav;
import com.timeline24.tracker.ui.CustomizeScreen;
import com.timeline24.tracker.ui.Ds;
import com.timeline24.tracker.ui.HistoryScreen;
import com.timeline24.tracker.ui.Host;
import com.timeline24.tracker.ui.Lang;
import com.timeline24.tracker.ui.LayoutCheck;
import com.timeline24.tracker.ui.Notifier;
import com.timeline24.tracker.ui.Onboarding;
import com.timeline24.tracker.ui.Prefs;
import com.timeline24.tracker.ui.Recovery;
import com.timeline24.tracker.ui.Screen;
import com.timeline24.tracker.ui.SettingsScreen;
import com.timeline24.tracker.ui.Sheet;
import com.timeline24.tracker.ui.Snack;
import com.timeline24.tracker.ui.ThemeManager;
import com.timeline24.tracker.ui.TimeFmt;
import com.timeline24.tracker.ui.TodayScreen;
import com.timeline24.tracker.ui.Widgets;

/**
 * The single activity: four destinations over a bottom navigation bar, plus first-run
 * onboarding.
 *
 * <p>Time accounting is never done here. The activity settles through {@link Tracker}, hands the
 * resulting immutable snapshot to the visible {@link Screen}, and then only repaints: the visible
 * Today screen gets a one-second {@code tick} that writes text and progress, and a full settle is
 * scheduled for the next real boundary (task transition, day start, or a minute from now). No
 * tick counting, no foreground service, no view-tree rebuild per second.
 */
public class MainActivity extends Activity implements Host {

  private static final String TAB_KEY = "tab";

  private final Handler handler = new Handler(Looper.getMainLooper());
  private final Screen[] screens = new Screen[4];

  /**
   * Content view: holds the shell and, above it, the first-run tour. A FrameLayout rather than the
   * shell itself so an overlay can cover the tab bar instead of being laid out underneath it.
   */
  private FrameLayout root;
  private LinearLayout shell;
  private FrameLayout screenHost;
  private BottomNav navigation;
  private Onboarding onboarding;

  private Ds ds;
  private Data data;
  private long now;
  private int selectedTab;
  private boolean resumed;
  private Object backCallback;
  private boolean backRegistered;

  // ------------------------------------------------------------------ lifecycle

  /**
   * Wraps the base context in the chosen language before anything is inflated, so every screen,
   * sheet, picker and notification label resolves from the same catalogue the user picked.
   */
  @Override
  protected void attachBaseContext(android.content.Context newBase) {
    super.attachBaseContext(Lang.wrap(newBase));
  }

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    ThemeManager.apply(this);
    super.onCreate(savedInstanceState);
    ds = Ds.of(this);
    ThemeManager.edgeToEdge(this);
    Notifier.ensureChannels(this);

    buildShell();
    selectedTab = savedInstanceState != null ? savedInstanceState.getInt(TAB_KEY, 0)
        : tabFromIntent(getIntent());
    refresh();
    showTab(selectedTab, false);
    navigation.select(selectedTab, false);
    updateBackHandling();
    showOnboardingIfNeeded();
    maybeStartExportFromShortcut(getIntent());
    maybeDumpHierarchy(getIntent());
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    // A hierarchy request must not move the user's screen: without this, an intent carrying only the
    // dump extra would read as "no tab requested" and jump back to Today.
    if (intent != null && intent.getBooleanExtra("dumpHierarchy", false)) {
      maybeDumpHierarchy(intent);
      return;
    }
    int tab = tabFromIntent(intent);
    if (tab != selectedTab) selectTab(tab);
    maybeStartExportFromShortcut(intent);
  }

  @Override
  protected void onSaveInstanceState(Bundle out) {
    out.putInt(TAB_KEY, selectedTab);
    super.onSaveInstanceState(out);
  }

  @Override
  protected void onResume() {
    super.onResume();
    resumed = true;
    // Both onboarding permissions are answered outside the app, so the cards have to be re-read
    // when it comes back to the foreground.
    if (onboarding != null) onboarding.refreshPermissions();
    refresh();
    handler.removeCallbacks(ticker);
    handler.post(ticker);
  }

  @Override
  protected void onPause() {
    resumed = false;
    handler.removeCallbacks(ticker);
    for (Screen screen : screens) {
      if (screen != null) screen.onPause();
    }
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    handler.removeCallbacks(ticker);
    if (Build.VERSION.SDK_INT >= 33 && backRegistered) {
      getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
          (android.window.OnBackInvokedCallback) backCallback);
      backRegistered = false;
    }
    super.onDestroy();
  }

  /**
   * Back leaves the tour first, then returns to Today, then exits. Below Android 13 this is the
   * only path; above it the registered {@code OnBackInvokedCallback} calls the same handler.
   */
  @Override
  public void onBackPressed() {
    if (onboarding != null) {
      // Back steps through the tour; on the first page it leaves the activity without marking the
      // tour seen, so it is still there on the next launch.
      if (onboarding.back()) return;
      super.onBackPressed();
      return;
    }
    if (selectedTab != 0) {
      selectTab(0);
      return;
    }
    super.onBackPressed();
  }

  // ------------------------------------------------------------------ shell

  private void buildShell() {
    shell = new LinearLayout(this);
    shell.setOrientation(LinearLayout.VERTICAL);
    shell.setBackgroundColor(ds.base);

    screenHost = new FrameLayout(this);
    shell.addView(screenHost, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        0, 1f));

    int[] icons = { R.drawable.ic_home, R.drawable.ic_tune, R.drawable.ic_chart,
        R.drawable.ic_settings };
    String[] labels = { getString(R.string.tab_today), getString(R.string.tab_customize),
        getString(R.string.tab_history), getString(R.string.tab_settings) };
    navigation = new BottomNav(this, ds, icons, labels, new BottomNav.Listener() {
      @Override
      public void onTab(int index) {
        selectTab(index);
      }
    });
    shell.addView(navigation, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT));

    // Edge to edge: the status bar pads the content, the navigation bar pads the tab bar.
    shell.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
      @Override
      public android.view.WindowInsets onApplyWindowInsets(View target,
          android.view.WindowInsets insets) {
        int top = insets.getSystemWindowInsetTop();
        int bottom = insets.getSystemWindowInsetBottom();
        target.setPadding(0, top, 0, 0);
        navigation.setPadding(0, 0, 0, bottom);
        return insets;
      }
    });
    root = new FrameLayout(this);
    root.setBackgroundColor(ds.base);
    root.addView(shell, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT));
    setContentView(root);
  }

  /**
   * Undocumented: writes the current window's view tree to the app's own external files directory as
   * a hierarchy dump. {@code uiautomator dump} cannot produce one for a screen that repaints every
   * second, which is Today and the first-run tour above it, so the app writes its own tree. It needs
   * no permission and no network, writes nothing unless the extra is present, and is what lets the
   * layout gate cover the two screens that matter most on a first run.
   */
  private void maybeDumpHierarchy(Intent intent) {
    if (intent == null || !intent.getBooleanExtra("dumpHierarchy", false)) return;
    // After the screen has measured and laid out; a dump taken earlier records zero-size views.
    root.postDelayed(new Runnable() {
      @Override
      public void run() {
        LayoutCheck.dumpHierarchy(MainActivity.this);
      }
    }, 700L);
  }

  /**
   * Launcher shortcuts declare {@code <extra android:name="tab" android:value="1"/>}, which the
   * resource compiler may hand over as a string, so both typings are accepted.
   */
  private int tabFromIntent(Intent intent) {
    if (intent == null) return 0;
    int tab = intent.getIntExtra("tab", -1);
    if (tab < 0) {
      String raw = intent.getStringExtra("tab");
      if (raw != null) {
        try {
          tab = Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
          tab = 0;
        }
      }
    }
    return tab >= 0 && tab < screens.length ? tab : 0;
  }

  private void maybeStartExportFromShortcut(Intent intent) {
    if (intent == null) return;
    if ("export".equals(intent.getStringExtra("action"))) {
      intent.removeExtra("action");
      Backup.exportJson(this);
    }
  }

  private Screen screen(int index) {
    if (screens[index] == null) {
      switch (index) {
        case 1: screens[index] = new CustomizeScreen(this); break;
        case 2: screens[index] = new HistoryScreen(this); break;
        case 3: screens[index] = new SettingsScreen(this); break;
        case 0:
        default: screens[index] = new TodayScreen(this); break;
      }
    }
    return screens[index];
  }

  private void showTab(int index, boolean animate) {
    Screen screen = screen(index);
    screenHost.removeAllViews();
    View view = screen.view();
    screenHost.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT));
    if (animate && !Ds.animationsOff(this)) {
      view.setAlpha(0f);
      view.setTranslationX(ds.dp(14));
      view.animate().alpha(1f).translationX(0f).setDuration(220L).start();
    }
    if (data != null) screen.bind(data, now);
  }

  // ------------------------------------------------------------------ Host

  @Override
  public Activity activity() {
    return this;
  }

  @Override
  public Ds ds() {
    return ds;
  }

  @Override
  public Data data() {
    return data;
  }

  @Override
  public long now() {
    return now;
  }

  @Override
  public void refresh() {
    Tracker.SyncOutcome outcome = Tracker.syncAndRender(this, false);
    data = outcome.data;
    now = outcome.now;
    // Consume, do not read: refresh() runs often, and re-arming the note here would resurrect it
    // after the user dismissed it.
    if (Tracker.consumeMirrorRescue()) Prefs.setStateRecovered(this, true);
    Prefs.setDayStartHour(this, data.dayStartHour);
    if (screens[selectedTab] != null) screens[selectedTab].bind(data, now);
    if (resumed) {
      handler.removeCallbacks(ticker);
      handler.postDelayed(ticker, 1_000L);
    }
  }

  @Override
  public void rebuild() {
    for (int i = 0; i < screens.length; i++) {
      if (screens[i] != null) screens[i].rebuild();
    }
    navigation.refreshAccent();
  }

  @Override
  public void showOperation(Operation operation) {
    if (operation == null) return;
    Snack.showOperation(this, operation);
    if (operation.ok) haptic(null);
  }

  @Override
  public void showMessage(CharSequence message) {
    Snack.show(this, message);
  }

  @Override
  public void selectTab(int index) {
    if (index < 0 || index >= screens.length || index == selectedTab) return;
    selectedTab = index;
    navigation.select(index, true);
    showTab(index, true);
    updateBackHandling();
    if (resumed) {
      handler.removeCallbacks(ticker);
      handler.post(ticker);
    }
  }

  @Override
  public void editTask(final String taskId) {
    selectTab(1);
    screenHost.post(new Runnable() {
      @Override
      public void run() {
        ((CustomizeScreen) screen(1)).showEditor(taskId);
      }
    });
  }

  @Override
  public void recoverTime() {
    Recovery.show(this, this);
  }

  @Override
  public void haptic(View source) {
    if (!Prefs.haptics(this)) return;
    View target = source != null ? source : getWindow().getDecorView();
    if (target != null) target.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
  }

  // ------------------------------------------------------------------ ticker

  /**
   * Repaints once a second while Today is visible and the day is running; otherwise waits for the
   * next boundary the engine already knows about. Every value shown is derived from timestamps.
   */
  private final Runnable ticker = new Runnable() {
    @Override
    public void run() {
      if (!resumed || data == null) return;
      long nowMs = System.currentTimeMillis();
      long untilBoundary = data.state.nextMidnight - nowMs;
      if (untilBoundary <= 0L) {
        refresh();
        return;
      }
      long delay = Math.min(60_000L, untilBoundary);
      if (data.state.phase == Phase.TRACKING) {
        long left = RoutineEngine.liveRemainingMs(data, nowMs);
        if (left <= 0L) {
          refresh();
          return;
        }
        delay = Math.min(delay, left);
      }
      boolean live = data.state.phase == Phase.TRACKING || data.state.phase == Phase.WAITING;
      if (selectedTab == 0 && live && screens[0] != null) {
        screens[0].tick(data, nowMs);
        handler.postDelayed(this, 1_000L);
      } else {
        handler.postDelayed(this, Math.max(1_000L, delay));
      }
    }
  };

  // ------------------------------------------------------------------ back

  /**
   * Predictive back: on Android 13+ the system owns the gesture (and its animation) while Today is
   * showing, and the app only intercepts when a back should return to Today instead of exiting.
   */
  private void updateBackHandling() {
    if (Build.VERSION.SDK_INT < 33) return;
    boolean intercept = onboarding != null || selectedTab != 0;
    android.window.OnBackInvokedDispatcher dispatcher = getOnBackInvokedDispatcher();
    if (intercept && !backRegistered) {
      if (backCallback == null) {
        backCallback = new android.window.OnBackInvokedCallback() {
          @Override
          public void onBackInvoked() {
            onBackPressed();
          }
        };
      }
      dispatcher.registerOnBackInvokedCallback(
          android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
          (android.window.OnBackInvokedCallback) backCallback);
      backRegistered = true;
    } else if (!intercept && backRegistered) {
      dispatcher.unregisterOnBackInvokedCallback(
          (android.window.OnBackInvokedCallback) backCallback);
      backRegistered = false;
    }
  }

  // ------------------------------------------------------------------ onboarding

  private void showOnboardingIfNeeded() {
    if (Prefs.onboardingSeen(this)) return;
    onboarding = new Onboarding(this, ds, new Onboarding.Listener() {
      @Override
      public void onFinish() {
        dismissOnboardingView();
      }
    });
    // Above the shell, never inside it: as a third child of the shell's vertical LinearLayout the
    // tour was laid out below the tab bar, its buttons fell off the display and the screen host
    // collapsed to zero height, which made a first run impossible to get past.
    root.addView(onboarding.view(), new FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    // The tour is modal. Hiding the shell from accessibility as well as from sight stops TalkBack
    // from walking into controls that cannot be reached while the tour is up.
    shell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    updateBackHandling();
  }

  private void dismissOnboardingView() {
    if (onboarding != null) {
      root.removeView(onboarding.view());
      shell.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
      onboarding = null;
    }
    updateBackHandling();
    refresh();
  }

  // ------------------------------------------------------------------ results

  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent intent) {
    super.onActivityResult(requestCode, resultCode, intent);
    Uri uri = intent == null ? null : intent.getData();
    if (resultCode != RESULT_OK || uri == null) return;
    if (requestCode == Backup.REQUEST_EXPORT_JSON) {
      boolean ok = Backup.write(this, uri, Tracker.exportJson(this));
      if (ok) Prefs.setLastBackupAt(this, System.currentTimeMillis());
      showMessage(getString(ok ? R.string.export_done : R.string.export_failed));
      refresh();
    } else if (requestCode == Backup.REQUEST_EXPORT_CSV) {
      boolean ok = Backup.write(this, uri, Tracker.exportCsv(this));
      showMessage(getString(ok ? R.string.export_done : R.string.export_failed));
    } else if (requestCode == Backup.REQUEST_IMPORT_JSON) {
      confirmImport(Backup.read(this, uri));
    }
  }

  @Override
  public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(requestCode, permissions, results);
    if (requestCode == Notifier.PERMISSION_REQUEST) {
      boolean granted = results != null && results.length > 0
          && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
      if (granted) {
        Prefs.setNotifications(this, true);
        showMessage(getString(R.string.notifications_enabled_summary));
      } else {
        showMessage(getString(R.string.notif_permission_denied));
      }
      refresh();
    }
  }

  /** Restoring replaces everything, so it is confirmed with the file's own metadata first. */
  private void confirmImport(final String document) {
    BackupCodec.Info info = Tracker.inspectBackup(document);
    if (info == null) {
      showMessage(getString(R.string.import_failed));
      return;
    }
    LinearLayout body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    String version = info.version == null ? getString(R.string.theme_system) : info.version;
    String exported = info.exportedAt > 0L ? TimeFmt.dateFull(this, info.exportedAt) + " "
        + TimeFmt.clock(this, info.exportedAt) : getString(R.string.no_data_yet);
    String zone = info.timeZoneId == null ? Prefs.timeZone().getID() : info.timeZoneId;
    body.addView(ds.text(this, getString(R.string.import_preview_body, version, exported,
        Integer.valueOf(info.days), zone), Ds.TEXT_BODY_SMALL, ds.textPrimary, false),
        Widgets.fill());
    TextView warning = ds.text(this, getString(R.string.import_warning), Ds.TEXT_LABEL,
        ds.negative, false);
    LinearLayout.LayoutParams warningParams = Widgets.fill();
    warningParams.topMargin = ds.dp(Ds.S3);
    body.addView(warning, warningParams);

    Sheet.show(this, getString(R.string.import_preview_title), body,
        getString(R.string.import_backup), new Sheet.Action() {
          @Override
          public void run() {
            Operation operation = Tracker.importJson(MainActivity.this, document);
            showOperation(operation);
            if (operation.ok) {
              for (int i = 0; i < screens.length; i++) screens[i] = null;
              refresh();
              showTab(selectedTab, false);
            }
          }
        }, getString(R.string.cancel), null);
  }
}
