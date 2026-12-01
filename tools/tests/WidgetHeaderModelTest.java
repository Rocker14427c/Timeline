import com.timeline24.tracker.core.RoutineEngine;
import com.timeline24.tracker.core.RoutineEngine.Data;
import com.timeline24.tracker.core.RoutineEngine.Phase;
import com.timeline24.tracker.core.WidgetHeaderModel;
import com.timeline24.tracker.core.WidgetHeaderModel.BannerMode;
import com.timeline24.tracker.core.WidgetHeaderModel.Mode;
import com.timeline24.tracker.core.WidgetHeaderModel.Tone;

import java.util.TimeZone;

/**
 * Regression tests for widget header rendering. The shipped widget showed "User Left" and
 * hid the countdown on every TRACKING day because the header decision chain fell through
 * to a trailing else. The model makes the decision table exhaustive and this suite pins it.
 */
public final class WidgetHeaderModelTest {
  static int assertions;
  static final TimeZone UTC = TimeZone.getTimeZone("UTC");
  static final long MIN = 60_000L;
  static final long ELAPSED_NOW = 987_654_321L;

  public static void main(String[] args) throws Exception {
    trackingShowsCountdownAndTaskName();
    countdownBaseMatchesEngineRemaining();
    exhaustedDayShowsUserLeftWithCountdownHidden();
    completedDayIsCompleteAndHiddenBanner();
    legacyWaitingShowsCountdownBanner();
    configuredBoundaryClockRendersInBanner();
    boundaryClockFormatsAndClamps();
    trackingWithoutActiveTaskNeverClaimsTracking();

    System.out.println("WidgetHeaderModel: " + assertions + " assertions passed");
  }

  static void trackingShowsCountdownAndTaskName() throws Exception {
    long t0 = time("2026-02-12 00:00");
    Data d = RoutineEngine.freshData(t0, UTC); // install at boundary: immediately tracking
    RoutineEngine.settle(d, t0 + 5 * MIN, t0 + 5 * MIN, false, UTC);
    long now = t0 + 5 * MIN;
    WidgetHeaderModel model = WidgetHeaderModel.from(d, now, ELAPSED_NOW);
    eq(model.mode, Mode.TRACKING, "a tracking day renders as TRACKING");
    check(model.countdownVisible, "the countdown Chronometer is visible while tracking");
    check(model.countdownDown, "the countdown counts down");
    eq(model.countdownFormat, "%s left", "the countdown carries the remaining-time format");
    eq(model.statusText, "Sleep •", "the header names the active task");
    eq(model.dotIcon, RoutineEngine.ICON_SLEEP, "the dot uses the task icon");
    eq(model.bannerMode, BannerMode.HIDDEN, "no banner while tracking");
  }

  static void countdownBaseMatchesEngineRemaining() throws Exception {
    long t0 = time("2026-02-13 00:00");
    Data d = RoutineEngine.freshData(t0, UTC);
    long now = t0 + 37 * MIN;
    RoutineEngine.settle(d, now, now, false, UTC);
    WidgetHeaderModel model = WidgetHeaderModel.from(d, now, ELAPSED_NOW);
    long remaining = RoutineEngine.liveRemainingMs(d, now);
    eq(model.countdownBaseMs, ELAPSED_NOW + remaining, "countdown base is elapsedNow + live remaining");
  }

  static void exhaustedDayShowsUserLeftWithCountdownHidden() throws Exception {
    long t0 = time("2026-02-14 00:00");
    Data d = RoutineEngine.freshData(t0, UTC);
    RoutineEngine.select(d, "other", t0, t0, UTC);
    RoutineEngine.settle(d, t0 + 3 * 60 * MIN, t0 + 3 * 60 * MIN, false, UTC);
    eq(d.state.phase, Phase.USER_LEFT, "precondition: the day ended in User Left");
    WidgetHeaderModel model = WidgetHeaderModel.from(d, t0 + 3 * 60 * MIN, ELAPSED_NOW);
    eq(model.mode, Mode.USER_LEFT, "a closed day renders as USER_LEFT");
    check(!model.countdownVisible, "the countdown is hidden once the day is closed");
    eq(model.statusText, "User Left", "the header says User Left, not a stale task name");
    eq(model.statusTone, Tone.CORAL, "the header uses the warning tone");
    eq(model.bannerMode, BannerMode.USER_LEFT, "the red banner is shown");
    eq(model.bannerRight, "Resets at 00:00", "the banner names the reset boundary");
    check(model.bannerRed, "the banner uses the red style");
  }

  static void completedDayIsCompleteAndHiddenBanner() throws Exception {
    long t0 = time("2026-02-15 00:00");
    Data d = RoutineEngine.freshData(t0, UTC);
    d.state.phase = Phase.COMPLETED;
    d.state.activeId = null;
    d.state.completedAt = t0 + 1;
    WidgetHeaderModel model = WidgetHeaderModel.from(d, t0 + 1, ELAPSED_NOW);
    eq(model.mode, Mode.COMPLETED, "a completed day renders as COMPLETED");
    eq(model.statusText, "Day complete ✓", "the header celebrates completion");
    check(!model.countdownVisible, "no countdown on a completed day");
    eq(model.bannerMode, BannerMode.HIDDEN, "no banner on a completed day");
  }

  static void legacyWaitingShowsCountdownBanner() throws Exception {
    long t0 = time("2026-02-16 00:00");
    Data d = new Data();
    d.state = new RoutineEngine.State();
    d.state.phase = Phase.WAITING;
    d.state.nextMidnight = t0 + 4 * 60 * MIN;
    WidgetHeaderModel model = WidgetHeaderModel.from(d, t0, ELAPSED_NOW);
    eq(model.mode, Mode.WAITING, "a legacy waiting day renders as WAITING");
    eq(model.statusText, "Waiting", "the header shows the waiting state");
    check(!model.countdownVisible, "no countdown before the day opens");
    eq(model.bannerMode, BannerMode.WAITING_COUNTDOWN, "the waiting banner carries the countdown");
    check(model.bannerRightCountdown, "the banner countdown counts down to the boundary");
    eq(model.bannerRightBaseMs, ELAPSED_NOW + 4 * 60 * MIN, "the banner counts to nextMidnight");
    eq(model.bannerRightFormat, "Starts in %s", "the banner format matches the waiting copy");
    eq(model.bannerLeft, "Starts at 00:00", "the banner names the boundary");
  }

  static void configuredBoundaryClockRendersInBanner() throws Exception {
    long t0 = time("2026-02-17 00:00");
    Data userLeft = new Data();
    userLeft.settings.dayStartMinutes = 300; // 05:00
    userLeft.state = new RoutineEngine.State();
    userLeft.state.phase = Phase.USER_LEFT;
    WidgetHeaderModel model = WidgetHeaderModel.from(userLeft, t0, ELAPSED_NOW);
    eq(model.bannerRight, "Resets at 05:00", "USER_LEFT banner uses the configured boundary");

    Data waiting = new Data();
    waiting.settings.dayStartMinutes = 300;
    waiting.state = new RoutineEngine.State();
    waiting.state.phase = Phase.WAITING;
    waiting.state.nextMidnight = t0 + 60 * MIN;
    WidgetHeaderModel waitingModel = WidgetHeaderModel.from(waiting, t0, ELAPSED_NOW);
    eq(waitingModel.bannerLeft, "Starts at 05:00", "WAITING banner uses the configured boundary");
  }

  static void boundaryClockFormatsAndClamps() {
    eq(WidgetHeaderModel.boundaryClock(0), "00:00", "midnight");
    eq(WidgetHeaderModel.boundaryClock(60), "01:00", "one in the morning");
    eq(WidgetHeaderModel.boundaryClock(95), "01:35", "compound minutes");
    eq(WidgetHeaderModel.boundaryClock(300), "05:00", "five am");
    eq(WidgetHeaderModel.boundaryClock(1439), "23:59", "last minute of the day");
    eq(WidgetHeaderModel.boundaryClock(-5), "00:00", "negative clamps to midnight");
    eq(WidgetHeaderModel.boundaryClock(99999), "23:59", "overflow clamps to end of day");
  }

  static void trackingWithoutActiveTaskNeverClaimsTracking() throws Exception {
    long t0 = time("2026-02-18 00:00");
    Data d = RoutineEngine.freshData(t0, UTC);
    d.state.phase = Phase.TRACKING;
    d.state.activeId = "nosuchtask"; // inconsistent payload: engine would never emit this
    WidgetHeaderModel model = WidgetHeaderModel.from(d, t0, ELAPSED_NOW);
    check(model.mode != Mode.TRACKING, "an inconsistent payload never claims to be tracking");
    check(!model.countdownVisible, "no countdown without an active task");
  }

  static long time(String value) throws Exception {
    java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US);
    format.setTimeZone(UTC);
    return format.parse(value).getTime();
  }

  static void eq(Object got, Object want, String msg) {
    assertions++;
    if (want == null ? got != null : !want.equals(got))
      throw new AssertionError(msg + " (expected " + want + ", got " + got + ")");
  }
  static void eq(long got, long want, String msg) {
    assertions++;
    if (got != want) throw new AssertionError(msg + " (expected " + want + ", got " + got + ")");
  }
  static void check(boolean got, String msg) { assertions++; if (!got) throw new AssertionError(msg); }
}
