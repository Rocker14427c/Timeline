package com.timeline24.tracker.ui;

import com.timeline24.tracker.R;

/**
 * Maps the engine's glyph indices ({@code RoutineEngine.ICON_*}) to vector drawables.
 *
 * <p>Indices 0-4 are the five shipped families and keep their original artwork, so every
 * schedule written by v1.2/v1.3 renders identically. All glyphs are single-colour vectors and
 * are tinted at draw time with {@code core/Palette}, which is why one file serves every theme
 * and every accent colour.
 */
public final class Icons {

  private static final int[] TASK = {
      R.drawable.ic_walk,       //  0 ICON_WALK
      R.drawable.ic_study,      //  1 ICON_STUDY
      R.drawable.ic_eat,        //  2 ICON_EAT
      R.drawable.ic_sleep,      //  3 ICON_SLEEP
      R.drawable.ic_other,      //  4 ICON_OTHER
      R.drawable.ic_briefcase,  //  5 ICON_WORK
      R.drawable.ic_dumbbell,   //  6 ICON_EXERCISE
      R.drawable.ic_commute,    //  7 ICON_COMMUTE
      R.drawable.ic_family,     //  8 ICON_FAMILY
      R.drawable.ic_social,     //  9 ICON_SOCIAL
      R.drawable.ic_chores,     // 10 ICON_CHORES
      R.drawable.ic_creative,   // 11 ICON_CREATIVE
      R.drawable.ic_media,      // 12 ICON_MEDIA
      R.drawable.ic_rest,       // 13 ICON_REST
      R.drawable.ic_run,        // 14 ICON_RUN
      R.drawable.ic_music,      // 15 ICON_MUSIC
      R.drawable.ic_phone,      // 16 ICON_PHONE
      R.drawable.ic_heart,      // 17 ICON_HEALTH
      R.drawable.ic_leaf,       // 18 ICON_NATURE
      R.drawable.ic_coffee,     // 19 ICON_COFFEE
      R.drawable.ic_shopping,   // 20 ICON_SHOPPING
      R.drawable.ic_prayer,     // 21 ICON_PRAYER
      R.drawable.ic_code,       // 22 ICON_CODE
      R.drawable.ic_book,       // 23 ICON_READ
      R.drawable.ic_game,       // 24 ICON_GAME
      R.drawable.ic_pet,        // 25 ICON_PET
      R.drawable.ic_travel,     // 26 ICON_TRAVEL
      R.drawable.ic_drop,       // 27 ICON_HYGIENE
      R.drawable.ic_plan,       // 28 ICON_PLAN
      R.drawable.ic_star,       // 29 ICON_LEARN
  };

  private Icons() {}

  /** Number of selectable task glyphs. */
  public static int taskCount() {
    return TASK.length;
  }

  /** Drawable resource for a task glyph index; out-of-range values fall back to Other. */
  public static int task(int index) {
    if (index < 0 || index >= TASK.length) return TASK[4];
    return TASK[index];
  }
}
