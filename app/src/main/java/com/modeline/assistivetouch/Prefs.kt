package com.modeline.assistivetouch

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes

/**
 * 플로팅 버튼의 제스처(한 번 터치 / 두 번 터치 / 길게 누르기)로 실행할 수 있는 동작.
 */
enum class GestureAction(
    val key: String,
    @StringRes val labelRes: Int,
    @StringRes val shortLabelRes: Int
) {
    QUICK_PANEL("quick_panel", R.string.action_quick_panel, R.string.action_quick_panel),
    HOME("home", R.string.action_home, R.string.action_home_short),
    RECENTS("recents", R.string.action_recents, R.string.action_recents_short),
    SCREENSHOT("screenshot", R.string.action_screenshot, R.string.action_screenshot_short),
    BACK("back", R.string.action_back, R.string.action_back_short),
    NOTIFICATIONS("notifications", R.string.action_notifications, R.string.action_notifications_short),
    LOCK_SCREEN("lock_screen", R.string.action_lock_screen, R.string.action_lock_screen_short),
    NONE("none", R.string.action_none, R.string.action_none);

    companion object {
        fun fromKey(key: String?): GestureAction =
            entries.firstOrNull { it.key == key } ?: NONE
    }
}

/**
 * MainActivity 와 OverlayService 가 함께 쓰는 SharedPreferences 키/기본값 모음.
 */
object Prefs {
    const val NAME = "assistive_touch_prefs"

    const val KEY_X = "overlay_x"
    const val KEY_Y = "overlay_y"
    const val KEY_SIZE_DP = "button_size_dp"
    const val KEY_OPACITY = "button_opacity"
    const val KEY_GESTURE_SINGLE = "gesture_single"
    const val KEY_GESTURE_DOUBLE = "gesture_double"
    const val KEY_GESTURE_LONG = "gesture_long"

    const val SIZE_SMALL_DP = 44
    const val SIZE_NORMAL_DP = 54
    const val SIZE_LARGE_DP = 64
    const val DEFAULT_SIZE_DP = SIZE_NORMAL_DP

    const val MIN_OPACITY = 0.3f
    const val DEFAULT_OPACITY = 0.8f

    val DEFAULT_GESTURE_SINGLE: GestureAction = GestureAction.HOME
    val DEFAULT_GESTURE_DOUBLE: GestureAction = GestureAction.SCREENSHOT
    val DEFAULT_GESTURE_LONG: GestureAction = GestureAction.QUICK_PANEL

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun getGesture(
        prefs: SharedPreferences,
        key: String,
        default: GestureAction
    ): GestureAction {
        val stored = prefs.getString(key, default.key)
        return GestureAction.entries.firstOrNull { it.key == stored } ?: default
    }

    fun getSizeDp(prefs: SharedPreferences): Int {
        val saved = prefs.getInt(KEY_SIZE_DP, DEFAULT_SIZE_DP)
        return when (saved) {
            SIZE_SMALL_DP, SIZE_NORMAL_DP, SIZE_LARGE_DP -> saved
            else -> DEFAULT_SIZE_DP
        }
    }

    fun getOpacity(prefs: SharedPreferences): Float =
        prefs.getFloat(KEY_OPACITY, DEFAULT_OPACITY).coerceIn(MIN_OPACITY, 1f)
}
