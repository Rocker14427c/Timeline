package com.timeline24.tracker;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.timeline24.tracker.core.Fmt;

/**
 * Onboarding / start screen. Shown only on the very first launch; subsequent launches go
 * straight to the main tracker. Clutter-free: tells the user what the app is for, how to
 * use it, and asks once for battery optimisation so automatic widget state updates are less
 * likely to be delayed by aggressive OEM battery managers. After onboarding there is no
 * separate battery button — the app just works.
 *
 * <p>State settles every second while a task is active and at minute cadence otherwise; the
 * native widget countdown runs between updates, so no refresh button is needed anywhere.
 */
public class StartScreenActivity extends Activity {

  private static final String PREFS_FIRST = "first_launch";

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    // Only show onboarding on the very first launch.
    SharedPreferences prefs = getSharedPreferences("tracker_config", Context.MODE_PRIVATE);
    if (!prefs.getBoolean(PREFS_FIRST, true)) {
      startActivity(new Intent(StartScreenActivity.this, MainActivity.class));
      finish();
      return;
    }
    prefs.edit().putBoolean(PREFS_FIRST, false).apply();
    buildUi();
  }

  private void buildUi() {
    ScrollView scroll = new ScrollView(this);
    scroll.setBackgroundColor(0xFF0F1419);
    scroll.setFillViewport(true);

    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    int pad = dp(24);
    root.setPadding(pad, pad, pad, pad);
    scroll.addView(root);
    setContentView(scroll);

    // App mark.
    TextView mark = new TextView(this);
    mark.setText("24H");
    mark.setTextColor(0xFF36B779);
    mark.setTextSize(34);
    mark.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    root.addView(mark);

    TextView appName = new TextView(this);
    appName.setText("24-Hour Activity Tracker");
    appName.setTextColor(0xFFF1F5F9);
    appName.setTextSize(20);
    appName.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    appName.setPadding(0, dp(4), 0, dp(24));
    root.addView(appName);

    // ---- What it's for.
    label(root, "WHAT IT DOES");
    TextView what = new TextView(this);
    what.setText(
        "One budget — 24 hours — for your whole day.\n\n"
            + "Split your day into tasks (Walk, Study, Eat, Sleep, Other…), each with its own "
            + "time budget. The total always stays exactly 24 hours: give one task more time "
            + "and another gives it up. When a task hits its limit, the next task takes over "
            + "automatically. Every day resets at your chosen start time.\n\n"
            + "Everything lives in a home-screen widget — open the app to customise, check "
            + "progress or review your streak.");
    what.setTextColor(0xFFCBD5E1);
    what.setTextSize(14);
    what.setLineSpacing(dp(4), 1.15f);
    what.setPadding(0, dp(4), 0, dp(20));
    root.addView(what);

    // ---- How to use.
    label(root, "HOW TO USE");
    String[] steps = {
        "1. Tap any circular task icon in the widget to start that task — its ring glows while running.",
        "2. When a task hits its limit, the next task (or “Other”) takes over automatically.",
        "3. ✎ Customise tasks, budgets, icons, colours and your day-start time — every edit keeps 24 h exact.",
        "4. Split a task into equal or custom parts (e.g. Eat → 5 + 10 + 15 min); when a part fills, Other takes over.",
        "5. Your streak builds after 3+ consecutive days where every planned task is complete.",
        "6. Everything resets at your day start. Reboots never lose tracked time."
    };
    for (String step : steps) {
      TextView s = new TextView(this);
      s.setText(step);
      s.setTextColor(0xFFE2E8F0);
      s.setTextSize(13);
      s.setLineSpacing(dp(2), 1.1f);
      s.setPadding(0, dp(2), 0, dp(10));
      root.addView(s);
    }

    // ---- Battery optimisation (ask once during onboarding).
    label(root, "KEEP THE WIDGET LIVE");
    TextView why = new TextView(this);
    why.setText(
        "To keep your widget counting down in realtime — even overnight and after reboots — "
            + "please exempt 24H Tracker from battery optimisation. This is asked only once;"
            + "there is no battery button elsewhere in the app.");
    why.setTextColor(0xFF94A3B8);
    why.setTextSize(12);
    why.setLineSpacing(dp(2), 1.1f);
    why.setPadding(0, dp(4), 0, dp(12));
    root.addView(why);

    boolean alreadyExempt = isIgnoringBatteryOptimizations();
    Button battery = new Button(this);
    battery.setText(alreadyExempt
        ? "✓ Battery optimisation disabled"
        : "Allow battery use (exempt from optimisation)");
    battery.setAllCaps(false);
    battery.setTextSize(13);
    battery.setTextColor(alreadyExempt ? 0xFF151923 : 0xFFE2E8F0);
    battery.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
        alreadyExempt ? 0xFF36B779 : 0xFF36B779));
    battery.setPadding(dp(12), dp(10), dp(12), dp(10));
    battery.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        if (alreadyExempt) {
          Toast.makeText(StartScreenActivity.this,
              "Already exempt — the widget will stay live.", Toast.LENGTH_SHORT).show();
          goToMain();
          return;
        }
        if (Build.VERSION.SDK_INT >= 23) {
          android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
          if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
            Toast.makeText(StartScreenActivity.this,
                "Already exempt — the widget will stay live.", Toast.LENGTH_SHORT).show();
            goToMain();
            return;
          }
          Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
              Uri.parse("package:" + getPackageName()));
          startActivity(i);
        } else {
          goToMain();
        }
      }
    });
    LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
    bp.topMargin = dp(4);
    root.addView(battery, bp);

    // Continue button.
    Button continueBtn = new Button(this);
    continueBtn.setText("Continue to tracker →");
    continueBtn.setAllCaps(false);
    continueBtn.setTextSize(14);
    continueBtn.setTextColor(0xFF151923);
    continueBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF36B779));
    continueBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
    continueBtn.setOnClickListener(new View.OnClickListener() {
      @Override public void onClick(View v) {
        goToMain();
      }
    });
    LinearLayout.LayoutParams ccp = new LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
    ccp.topMargin = dp(16);
    root.addView(continueBtn, ccp);

    // Footer.
    TextView footer = new TextView(this);
    footer.setText("Fully offline · no accounts · no internet · your 24 hours stay on your phone");
    footer.setTextColor(0xFF64748B);
    footer.setTextSize(10);
    footer.setGravity(Gravity.CENTER);
    footer.setPadding(0, dp(20), 0, dp(4));
    root.addView(footer);
  }

  private void label(LinearLayout root, String text) {
    TextView l = new TextView(this);
    l.setText(text);
    l.setTextColor(0xFF64748B);
    l.setTextSize(10);
    l.setPadding(0, dp(14), 0, dp(6));
    root.addView(l);
  }

  private boolean isIgnoringBatteryOptimizations() {
    if (Build.VERSION.SDK_INT < 23) return true;
    android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
    return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
  }

  private void goToMain() {
    if (!isIgnoringBatteryOptimizations()) {
      Toast.makeText(this,
          "The tracker still works without the exemption, but some phones may delay widget updates.",
          Toast.LENGTH_LONG).show();
    }
    startMain();
  }

  private void startMain() {
    startActivity(new Intent(StartScreenActivity.this, MainActivity.class));
    finish();
  }

  private int dp(int v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }
}
