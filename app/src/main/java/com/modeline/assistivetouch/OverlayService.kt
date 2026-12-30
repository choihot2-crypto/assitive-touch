package com.modeline.assistivetouch

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 화면 위에 떠 있는 어시스티브 터치 플로팅 버튼과 2×3 퀵 패널을 관리하는 포그라운드 서비스.
 *
 * - 한 번 터치 / 두 번 터치 / 길게 누르기 제스처를 사용자가 정한 동작으로 실행한다.
 * - 드래그로 이동하고 손을 떼면 좌/우 화면 가장자리로 부드럽게 스냅한다.
 * - 시스템 전역 동작은 [TouchAccessibilityService.instance] 의 performGlobalAction 으로 실행한다.
 */
class OverlayService : Service(), SharedPreferences.OnSharedPreferenceChangeListener {

    companion object {
        private const val CHANNEL_ID = "assistive_touch_overlay"
        private const val NOTIFICATION_ID = 1001

        /** 두 번째 탭을 기다리는 시간 (ms) */
        private const val DOUBLE_TAP_TIMEOUT_MS = 250L

        /** 길게 누르기 판정 시간 (ms) */
        private const val LONG_PRESS_TIMEOUT_MS = 450L

        /** 퀵 패널을 닫고 캡처하기까지의 지연 (ms) — 패널이 사진에 찍히지 않게 함 */
        private const val SCREENSHOT_PANEL_DELAY_MS = 220L

        /** 캡처 직전 플로팅 버튼을 숨기고 화면 갱신을 기다리는 시간 (ms) */
        private const val SCREENSHOT_HIDE_GAP_MS = 40L

        /** 캡처 후 플로팅 버튼을 다시 보여주기까지의 시간 (ms) */
        private const val SCREENSHOT_RESTORE_DELAY_MS = 350L

        /** 가장자리 스냅 애니메이션 시간 (ms) */
        private const val SNAP_DURATION_MS = 220L

        /** 유휴 상태로 돌아가 반투명해지기까지의 시간 (ms) */
        private const val IDLE_DIM_DELAY_MS = 1500L

        /** 유휴 딤 배율 (설정된 투명도 × 이 값) */
        private const val IDLE_ALPHA_FACTOR = 0.55f

        /** 패널 항목 클릭 후 동작 실행까지의 짧은 지연 (ms) */
        private const val PANEL_ACTION_DELAY_MS = 50L

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: SharedPreferences
    private val mainHandler = Handler(Looper.getMainLooper())

    private var buttonView: FrameLayout? = null
    private var buttonIcon: ImageView? = null
    private var buttonParams: WindowManager.LayoutParams? = null

    private var panelRoot: FrameLayout? = null
    private var panelOpen = false

    private var currentSizePx = 0
    private var touchSlop = 0

    private var activeAlpha = Prefs.DEFAULT_OPACITY
    private var idleAlpha = Prefs.DEFAULT_OPACITY * IDLE_ALPHA_FACTOR

    // 터치 판정 상태
    private var isDragging = false
    private var isLongPressed = false
    private var awaitingSecondTap = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0

    private var snapAnimator: ValueAnimator? = null
    private var pendingSingleTap: Runnable? = null
    private var longPressRunnable: Runnable? = null
    private var screenshotInProgress = false

    private val idleRunnable = Runnable {
        val view = buttonView ?: return@Runnable
        if (!isDragging) {
            view.animate().cancel()
            view.animate().alpha(idleAlpha).setDuration(220).start()
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        prefs = Prefs.prefs(this)
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop

        activeAlpha = Prefs.getOpacity(prefs)
        idleAlpha = activeAlpha * IDLE_ALPHA_FACTOR

        prefs.registerOnSharedPreferenceChangeListener(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        isRunning = true
        if (buttonView == null) {
            addFloatingButton()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        pendingSingleTap = null
        longPressRunnable = null
        snapAnimator?.cancel()
        snapAnimator = null
        screenshotInProgress = false

        closePanel()

        buttonView?.let { view ->
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Exception) {
            }
        }
        buttonView = null
        buttonIcon = null
        buttonParams = null

        prefs.unregisterOnSharedPreferenceChangeListener(this)
        isRunning = false
        super.onDestroy()
    }

    // ---------------------------------------------------------------------
    // 포그라운드 알림
    // ---------------------------------------------------------------------

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun startAsForeground() {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ---------------------------------------------------------------------
    // 플로팅 버튼
    // ---------------------------------------------------------------------

    private fun addFloatingButton() {
        if (!Settings.canDrawOverlays(this)) return

        currentSizePx = dp(Prefs.getSizeDp(prefs))

        val container = FrameLayout(this)
        val bg = GradientDrawable().apply {
            setShape(GradientDrawable.OVAL)
            setColor(Color.parseColor("#E6141822"))
            setStroke(dp(1.5f), Color.parseColor("#55FFFFFF"))
        }
        container.background = bg
        container.elevation = dp(6).toFloat()

        val icon = ImageView(this)
        icon.setImageResource(R.drawable.ic_assistive_touch)
        icon.imageTintList = ColorStateList.valueOf(Color.WHITE)
        container.addView(
            icon,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        updateIconPadding(icon, currentSizePx)

        val bounds = screenSize()
        val params = WindowManager.LayoutParams(
            currentSizePx,
            currentSizePx,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val savedX = prefs.getInt(Prefs.KEY_X, -1)
            val savedY = prefs.getInt(Prefs.KEY_Y, -1)
            val maxX = (bounds.x - currentSizePx).coerceAtLeast(0)
            val maxY = (bounds.y - currentSizePx).coerceAtLeast(0)
            x = if (savedX >= 0) savedX.coerceIn(0, maxX) else maxX
            y = if (savedY >= 0) {
                savedY.coerceIn(0, maxY)
            } else {
                (bounds.y * 0.62f).toInt().coerceIn(0, maxY)
            }
        }

        container.alpha = idleAlpha
        container.setOnTouchListener { _, event -> handleTouch(container, params, event) }

        try {
            windowManager.addView(container, params)
        } catch (_: Exception) {
            return
        }

        buttonView = container
        buttonIcon = icon
        buttonParams = params
        scheduleIdleDim()
    }

    private fun updateIconPadding(icon: ImageView, sizePx: Int) {
        val pad = (sizePx * 0.12f).roundToInt()
        val lp = icon.layoutParams as? FrameLayout.LayoutParams ?: return
        lp.setMargins(pad, pad, pad, pad)
        icon.layoutParams = lp
    }

    // ---------------------------------------------------------------------
    // 터치 판정: 드래그 / 롱프레스 / 싱글·더블 탭
    // ---------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private fun handleTouch(
        view: FrameLayout,
        params: WindowManager.LayoutParams,
        event: MotionEvent
    ): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                snapAnimator?.cancel()
                snapAnimator = null
                mainHandler.removeCallbacks(idleRunnable)

                // 250ms 안에 두 번째 탭이 들어왔는지 확인
                val pending = pendingSingleTap
                if (pending != null) {
                    mainHandler.removeCallbacks(pending)
                    pendingSingleTap = null
                    awaitingSecondTap = true
                } else {
                    awaitingSecondTap = false
                }

                isDragging = false
                isLongPressed = false
                downRawX = event.rawX
                downRawY = event.rawY
                startX = params.x
                startY = params.y

                view.animate().cancel()
                view.animate().alpha(activeAlpha).setDuration(120).start()

                scheduleLongPress(view)
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY

                if (!isDragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop.toDouble()) {
                    // 드래그로 전환: 탭/롱프레스 예약을 모두 취소
                    isDragging = true
                    isLongPressed = false
                    awaitingSecondTap = false
                    cancelLongPress()
                }

                if (isDragging) {
                    val bounds = screenSize()
                    val maxX = (bounds.x - currentSizePx).coerceAtLeast(0)
                    val maxY = (bounds.y - currentSizePx).coerceAtLeast(0)
                    val newX = (startX + dx).roundToInt().coerceIn(0, maxX)
                    val newY = (startY + dy).roundToInt().coerceIn(0, maxY)
                    if (newX != params.x || newY != params.y) {
                        params.x = newX
                        params.y = newY
                        try {
                            windowManager.updateViewLayout(view, params)
                        } catch (_: Exception) {
                        }
                    }
                }
            }

            MotionEvent.ACTION_UP -> {
                cancelLongPress()
                if (isDragging) {
                    isDragging = false
                    savePosition(params)
                    snapToEdge(view, params)
                } else {
                    if (!isLongPressed) {
                        handleTap()
                    }
                    isLongPressed = false
                    scheduleIdleDim()
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelLongPress()
                val wasDragging = isDragging
                isDragging = false
                isLongPressed = false
                awaitingSecondTap = false
                if (wasDragging) {
                    savePosition(params)
                    snapToEdge(view, params)
                } else {
                    scheduleIdleDim()
                }
            }
        }
        return true
    }

    private fun scheduleLongPress(view: View) {
        cancelLongPress()
        val runnable = Runnable {
            longPressRunnable = null
            if (isDragging) return@Runnable

            isLongPressed = true
            awaitingSecondTap = false
            pendingSingleTap?.let { mainHandler.removeCallbacks(it) }
            pendingSingleTap = null

            // 롱프레스 햅틱 피드백
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

            val action = Prefs.getGesture(
                prefs,
                Prefs.KEY_GESTURE_LONG,
                Prefs.DEFAULT_GESTURE_LONG
            )
            if (action != GestureAction.NONE) {
                executeAction(action)
            }
        }
        longPressRunnable = runnable
        mainHandler.postDelayed(runnable, LONG_PRESS_TIMEOUT_MS)
    }

    private fun cancelLongPress() {
        longPressRunnable?.let { mainHandler.removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun handleTap() {
        val doubleAction = Prefs.getGesture(
            prefs,
            Prefs.KEY_GESTURE_DOUBLE,
            Prefs.DEFAULT_GESTURE_DOUBLE
        )
        val singleAction = Prefs.getGesture(
            prefs,
            Prefs.KEY_GESTURE_SINGLE,
            Prefs.DEFAULT_GESTURE_SINGLE
        )

        // 두 번째 탭이 250ms 안에 들어온 경우 → 예약 취소 후 즉시 두 번 터치 동작
        if (awaitingSecondTap) {
            awaitingSecondTap = false
            if (doubleAction != GestureAction.NONE) {
                executeAction(doubleAction)
            }
            return
        }

        // 두 번 터치가 '없음'이면 지연 없이 즉시 한 번 터치 동작 실행
        if (doubleAction == GestureAction.NONE) {
            if (singleAction != GestureAction.NONE) {
                executeAction(singleAction)
            }
            return
        }

        // 250ms 동안 두 번째 탭을 기다렸다가 없으면 한 번 터치 동작 실행
        val runnable = Runnable {
            pendingSingleTap = null
            val action = Prefs.getGesture(
                prefs,
                Prefs.KEY_GESTURE_SINGLE,
                Prefs.DEFAULT_GESTURE_SINGLE
            )
            if (action != GestureAction.NONE) {
                executeAction(action)
            }
        }
        pendingSingleTap = runnable
        mainHandler.postDelayed(runnable, DOUBLE_TAP_TIMEOUT_MS)
    }

    private fun scheduleIdleDim() {
        mainHandler.removeCallbacks(idleRunnable)
        mainHandler.postDelayed(idleRunnable, IDLE_DIM_DELAY_MS)
    }

    private fun savePosition(params: WindowManager.LayoutParams) {
        prefs.edit()
            .putInt(Prefs.KEY_X, params.x)
            .putInt(Prefs.KEY_Y, params.y)
            .apply()
    }

    private fun snapToEdge(view: FrameLayout, params: WindowManager.LayoutParams) {
        snapAnimator?.cancel()
        val bounds = screenSize()
        val maxX = (bounds.x - currentSizePx).coerceAtLeast(0)
        val centerX = params.x + currentSizePx / 2
        val targetX = if (centerX < bounds.x / 2) 0 else maxX

        val animator = ValueAnimator.ofInt(params.x, targetX)
        animator.duration = SNAP_DURATION_MS
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { animation ->
            params.x = animation.animatedValue as Int
            try {
                windowManager.updateViewLayout(view, params)
            } catch (_: Exception) {
            }
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                snapAnimator = null
                savePosition(params)
                scheduleIdleDim()
            }
        })
        snapAnimator = animator
        animator.start()
    }

    // ---------------------------------------------------------------------
    // 동작 실행
    // ---------------------------------------------------------------------

    private fun executeAction(action: GestureAction) {
        when (action) {
            GestureAction.NONE -> Unit
            GestureAction.QUICK_PANEL -> {
                if (panelOpen) closePanel() else openQuickPanel()
            }
            GestureAction.SCREENSHOT -> performScreenshot()
            GestureAction.HOME ->
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            GestureAction.RECENTS ->
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            GestureAction.BACK ->
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            GestureAction.NOTIFICATIONS ->
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            GestureAction.LOCK_SCREEN ->
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        }
    }

    private fun performGlobalAction(globalAction: Int) {
        if (panelOpen) closePanel()

        val service = TouchAccessibilityService.instance
        if (service == null) {
            Toast.makeText(this, R.string.toast_accessibility_off, Toast.LENGTH_SHORT).show()
            return
        }
        val ok = service.performGlobalAction(globalAction)
        if (!ok) {
            Toast.makeText(this, R.string.toast_action_failed, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 화면 캡처: 퀵 패널이 열려 있으면 먼저 닫고,
     * 220ms 뒤 플로팅 버튼을 잠깐 숨긴(View.INVISIBLE) 상태에서 캡처를 실행한 뒤
     * 350ms 후에 버튼을 다시 보여준다.
     */
    private fun performScreenshot() {
        if (screenshotInProgress) return
        screenshotInProgress = true

        if (panelOpen) closePanel()

        mainHandler.postDelayed({
            val service = TouchAccessibilityService.instance
            if (service == null) {
                screenshotInProgress = false
                Toast.makeText(this, R.string.toast_accessibility_off, Toast.LENGTH_SHORT).show()
                return@postDelayed
            }

            // 캡처 직전 플로팅 버튼 자체도 숨겨서 스크린샷에 동그라미가 찍히지 않게 함
            buttonView?.visibility = View.INVISIBLE

            mainHandler.postDelayed({
                val ok = service.performGlobalAction(
                    AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT
                )
                if (!ok) {
                    Toast.makeText(this, R.string.toast_action_failed, Toast.LENGTH_SHORT).show()
                }

                mainHandler.postDelayed({
                    buttonView?.visibility = View.VISIBLE
                    screenshotInProgress = false
                    scheduleIdleDim()
                }, SCREENSHOT_RESTORE_DELAY_MS)
            }, SCREENSHOT_HIDE_GAP_MS)
        }, SCREENSHOT_PANEL_DELAY_MS)
    }

    // ---------------------------------------------------------------------
    // 2×3 퀵 패널
    // ---------------------------------------------------------------------

    private val panelItems: List<Pair<GestureAction, Int>> = listOf(
        GestureAction.HOME to R.drawable.ic_home,
        GestureAction.RECENTS to R.drawable.ic_recents,
        GestureAction.SCREENSHOT to R.drawable.ic_screenshot,
        GestureAction.BACK to R.drawable.ic_back,
        GestureAction.NOTIFICATIONS to R.drawable.ic_notifications,
        GestureAction.LOCK_SCREEN to R.drawable.ic_lock
    )

    private fun openQuickPanel() {
        if (panelOpen || !Settings.canDrawOverlays(this)) return

        val bounds = screenSize()
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.parseColor("#66000000"))
        root.isClickable = true
        root.setOnClickListener { closePanel() }

        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(12), dp(14), dp(12), dp(14))
        card.background = GradientDrawable().apply {
            setCornerRadius(dp(20).toFloat())
            setColor(Color.parseColor("#F51A1E2A"))
            setStroke(dp(1), Color.parseColor("#33FFFFFF"))
        }
        card.elevation = dp(10).toFloat()
        card.isClickable = true
        card.setOnClickListener { /* 카드 안쪽 터치는 바깥 터치로 닫히지 않게 소비 */ }

        val cellWidth = dp(68)
        val cellHeight = dp(76)
        val cardWidth = dp(12) * 2 + cellWidth * 3
        val cardHeight = dp(14) * 2 + cellHeight * 2

        var rowLayout: LinearLayout? = null
        panelItems.forEachIndexed { index, item ->
            if (index % 3 == 0) {
                val row = LinearLayout(this)
                row.orientation = LinearLayout.HORIZONTAL
                card.addView(
                    row,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
                rowLayout = row
            }
            rowLayout?.addView(createPanelCell(item.first, item.second, cellWidth, cellHeight))
        }

        val margin = dp(8)
        val buttonX = buttonParams?.x ?: 0
        val buttonY = buttonParams?.y ?: ((bounds.y - currentSizePx) * 0.62f).toInt()
        val buttonCenterX = buttonX + currentSizePx / 2
        val rawCardX = if (buttonCenterX < bounds.x / 2) {
            buttonX + currentSizePx + margin
        } else {
            buttonX - cardWidth - margin
        }
        val cardX = rawCardX.coerceIn(margin, (bounds.x - cardWidth - margin).coerceAtLeast(margin))
        val edgeY = dp(28)
        val cardY = (buttonY + currentSizePx / 2 - cardHeight / 2)
            .coerceIn(edgeY, (bounds.y - cardHeight - edgeY).coerceAtLeast(edgeY))

        root.addView(
            card,
            FrameLayout.LayoutParams(cardWidth, cardHeight).apply {
                leftMargin = cardX
                topMargin = cardY
            }
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }

        try {
            windowManager.addView(root, params)
        } catch (_: Exception) {
            return
        }

        panelRoot = root
        panelOpen = true
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(120).start()
    }

    private fun createPanelCell(
        action: GestureAction,
        iconRes: Int,
        widthPx: Int,
        heightPx: Int
    ): LinearLayout {
        val cell = LinearLayout(this)
        cell.orientation = LinearLayout.VERTICAL
        cell.gravity = Gravity.CENTER
        cell.isClickable = true
        cell.layoutParams = LinearLayout.LayoutParams(widthPx, heightPx)

        val outValue = TypedValue()
        if (theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outValue, true)) {
            cell.setBackgroundResource(outValue.resourceId)
        }

        val iconBg = GradientDrawable().apply {
            setShape(GradientDrawable.OVAL)
            setColor(Color.parseColor("#26FFFFFF"))
        }
        val iconSize = dp(44)
        val iconPad = dp(10)
        val iconView = ImageView(this)
        iconView.setImageResource(iconRes)
        iconView.imageTintList = ColorStateList.valueOf(Color.WHITE)
        iconView.background = iconBg
        iconView.setPadding(iconPad, iconPad, iconPad, iconPad)
        cell.addView(iconView, LinearLayout.LayoutParams(iconSize, iconSize))

        val label = TextView(this)
        label.text = getString(action.shortLabelRes)
        label.setTextColor(Color.parseColor("#F2FFFFFF"))
        label.textSize = 11.5f
        label.gravity = Gravity.CENTER
        label.maxLines = 1
        cell.addView(
            label,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        )

        cell.setOnClickListener {
            closePanel()
            mainHandler.postDelayed({
                executeAction(action)
            }, PANEL_ACTION_DELAY_MS)
        }
        return cell
    }

    private fun closePanel() {
        val root = panelRoot
        panelRoot = null
        panelOpen = false
        if (root != null) {
            root.animate().cancel()
            try {
                windowManager.removeViewImmediate(root)
            } catch (_: Exception) {
            }
        }
    }

    // ---------------------------------------------------------------------
    // 설정 변경 반영
    // ---------------------------------------------------------------------

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            Prefs.KEY_SIZE_DP -> applyButtonSize()
            Prefs.KEY_OPACITY -> applyOpacityFromPrefs()
        }
    }

    private fun applyButtonSize() {
        val view = buttonView ?: return
        val params = buttonParams ?: return
        val newSize = dp(Prefs.getSizeDp(prefs))
        if (newSize == currentSizePx) return

        currentSizePx = newSize
        val bounds = screenSize()
        params.width = newSize
        params.height = newSize
        params.x = params.x.coerceIn(0, (bounds.x - newSize).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (bounds.y - newSize).coerceAtLeast(0))

        buttonIcon?.let { updateIconPadding(it, newSize) }
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
        savePosition(params)
    }

    private fun applyOpacityFromPrefs() {
        activeAlpha = Prefs.getOpacity(prefs)
        idleAlpha = activeAlpha * IDLE_ALPHA_FACTOR
        val view = buttonView ?: return
        view.animate().cancel()
        view.alpha = if (isDragging) activeAlpha else idleAlpha
    }

    // ---------------------------------------------------------------------
    // 유틸
    // ---------------------------------------------------------------------

    private fun dp(value: Int): Int = dp(value.toFloat())

    private fun dp(value: Float): Int =
        (value * resources.displayMetrics.density).roundToInt()

    private fun screenSize(): Point {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val rect = windowManager.maximumWindowMetrics.bounds
                return Point(rect.width(), rect.height())
            } catch (_: Throwable) {
                // 아래 Resources 폴백 사용
            }
        }
        val dm = Resources.getSystem().displayMetrics
        return Point(dm.widthPixels, dm.heightPixels)
    }
}
