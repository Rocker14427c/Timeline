package com.timeline24.tracker.ui;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.timeline24.tracker.core.RoutineEngine.Data;

/**
 * One destination: Today, Customize, History or Settings.
 *
 * <p>{@link #view()} builds the tree once; {@link #bind(Data, long)} repaints it from a settled
 * snapshot; {@link #tick(Data, long)} is the cheap per-second path used only while the
 * destination is visible. Screens that would otherwise rebuild on every tick override
 * {@code tick} and touch text and progress only.
 */
public abstract class Screen {

  protected final Host host;
  private ScrollView scroll;
  protected LinearLayout content;

  protected Screen(Host host) {
    this.host = host;
  }

  public final View view() {
    if (scroll == null) {
      Activity activity = host.activity();
      scroll = new ScrollView(activity);
      scroll.setFillViewport(false);
      scroll.setClipToPadding(false);
      scroll.setVerticalScrollBarEnabled(false);
      scroll.setBackgroundColor(host.ds().base);
      content = new LinearLayout(activity);
      content.setOrientation(LinearLayout.VERTICAL);
      Ds ds = host.ds();
      content.setPaddingRelative(ds.dp(Ds.S5), ds.dp(Ds.S5), ds.dp(Ds.S5), ds.dp(Ds.S8));
      scroll.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
          ViewGroup.LayoutParams.WRAP_CONTENT));
      build(content);
    }
    return scroll;
  }

  /** Rebuilds the whole tree. Called when the palette, locale or structure changed. */
  public final void rebuild() {
    if (scroll == null) return;
    content.removeAllViews();
    build(content);
    bind(host.data(), host.now());
  }

  /** Populates {@code root} with this destination's cards. Called once per build. */
  protected abstract void build(LinearLayout root);

  /** Repaints from a settled snapshot. Must not rebuild the tree. */
  public abstract void bind(Data data, long now);

  /** Per-second repaint while visible. Defaults to a full bind. */
  public void tick(Data data, long now) {
    bind(data, now);
  }

  public void onResume() {}

  public void onPause() {}

  protected Activity activity() {
    return host.activity();
  }

  protected Ds ds() {
    return host.ds();
  }

  protected String s(int resource) {
    return host.activity().getString(resource);
  }

  protected String s(int resource, Object... args) {
    return host.activity().getString(resource, args);
  }

  protected void add(LinearLayout root, View view) {
    root.addView(view, Widgets.fill());
  }

  protected void addGap(LinearLayout root, float dp) {
    root.addView(Widgets.spacer(activity(), ds(), dp), Widgets.gap(ds(), dp));
  }
}
