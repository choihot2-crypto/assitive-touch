package com.modeline.assistivetouch

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt

/**
 * 어시스티브 터치 메인 화면.
 *
 * 1. '다른 앱 위에 표시' 권한 상태 + 설정 바로 열기
 * 2. '접근성 서비스' 상태 + 설정 바로 열기
 * 3. 플로팅 버튼 켜기 / 끄기
 * 4. 버튼 크기(44 / 54 / 64dp) 및 투명도 조절
 * 5. 제스처 설정(한 번 터치 / 두 번 터치 / 길게 누르기)
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var btnOverlaySetting: MaterialButton
    private lateinit var btnAccessibilitySetting: MaterialButton
    private lateinit var switchOverlay: MaterialSwitch
    private lateinit var toggleSize: MaterialButtonToggleGroup
    private lateinit var sliderOpacity: Slider
    private lateinit var tvOpacityValue: TextView
    private lateinit var spinnerSingle: Spinner
    private lateinit var spinnerDouble: Spinner
    private lateinit var spinnerLong: Spinner

    /** 코드에서 스위치/토글 상태를 바꿀 때 리스너가 다시 동작하지 않게 하는 가드 */
    private var updatingUi = false

    private val gestureActions: List<GestureAction> = GestureAction.entries.toList()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            // 알림 권한은 거부되어도 서비스는 정상 동작한다.
            if (granted) {
                Toast.makeText(this, R.string.toast_notification_granted, Toast.LENGTH_SHORT).show()
            }
            startOverlayService()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs.prefs(this)

        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)
        btnOverlaySetting = findViewById(R.id.btnOverlaySetting)
        btnAccessibilitySetting = findViewById(R.id.btnAccessibilitySetting)
        switchOverlay = findViewById(R.id.switchOverlay)
        toggleSize = findViewById(R.id.toggleSize)
        sliderOpacity = findViewById(R.id.sliderOpacity)
        tvOpacityValue = findViewById(R.id.tvOpacityValue)
        spinnerSingle = findViewById(R.id.spinnerSingle)
        spinnerDouble = findViewById(R.id.spinnerDouble)
        spinnerLong = findViewById(R.id.spinnerLong)

        btnOverlaySetting.setOnClickListener { openOverlaySettings() }
        btnAccessibilitySetting.setOnClickListener { openAccessibilitySettings() }

        setupOverlaySwitch()
        setupSizeToggle()
        setupOpacitySlider()
        setupGestureSpinners()
    }

    override fun onResume() {
        super.onResume()
        refreshState()
    }

    // ---------------------------------------------------------------------
    // 상태 표시
    // ---------------------------------------------------------------------

    private fun refreshState() {
        // 1. 다른 앱 위에 표시 권한
        bindPermissionStatus(
            tvOverlayStatus,
            granted = Settings.canDrawOverlays(this),
            okTextRes = R.string.status_allowed,
            badTextRes = R.string.status_needed
        )

        // 2. 접근성 서비스
        val accessibilityOn = TouchAccessibilityService.isEnabled(this)
        tvAccessibilityStatus.text =
            getString(if (accessibilityOn) R.string.status_on else R.string.status_off)
        tvAccessibilityStatus.setTextColor(
            ContextCompat.getColor(this, if (accessibilityOn) R.color.ok else R.color.warn)
        )
        tvAccessibilityStatus.setBackgroundResource(
            if (accessibilityOn) R.drawable.bg_status_ok else R.drawable.bg_status_warn
        )

        // 3. 플로팅 버튼 스위치
        setSwitchState(OverlayService.isRunning)
    }

    private fun bindPermissionStatus(
        view: TextView,
        granted: Boolean,
        okTextRes: Int,
        badTextRes: Int
    ) {
        view.text = getString(if (granted) okTextRes else badTextRes)
        view.setTextColor(ContextCompat.getColor(this, if (granted) R.color.ok else R.color.warn))
        view.setBackgroundResource(if (granted) R.drawable.bg_status_ok else R.drawable.bg_status_warn)
    }

    private fun setSwitchState(checked: Boolean) {
        updatingUi = true
        switchOverlay.isChecked = checked
        updatingUi = false
    }

    // ---------------------------------------------------------------------
    // 권한 설정 이동
    // ---------------------------------------------------------------------

    private fun openOverlaySettings() {
        val packageUri = Uri.parse("package:$packageName")
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)
        try {
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (_: Exception) {
                Toast.makeText(this, R.string.toast_settings_unavailable, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.toast_settings_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------------------------
    // 플로팅 버튼 켜기 / 끄기
    // ---------------------------------------------------------------------

    private fun setupOverlaySwitch() {
        switchOverlay.setOnCheckedChangeListener { _, isChecked ->
            if (updatingUi) return@setOnCheckedChangeListener
            if (isChecked) {
                requestEnableOverlay()
            } else {
                disableOverlay()
            }
        }
    }

    private fun requestEnableOverlay() {
        // 1) 오버레이 권한 확인
        if (!Settings.canDrawOverlays(this)) {
            setSwitchState(false)
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_overlay_title)
                .setMessage(R.string.dialog_overlay_message)
                .setPositiveButton(R.string.btn_open_settings) { _, _ -> openOverlaySettings() }
                .setNegativeButton(R.string.btn_cancel, null)
                .show()
            return
        }

        // 2) 접근성 서비스 확인
        if (!TouchAccessibilityService.isEnabled(this)) {
            setSwitchState(false)
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_accessibility_title)
                .setMessage(R.string.dialog_accessibility_message)
                .setPositiveButton(R.string.btn_open_settings) { _, _ -> openAccessibilitySettings() }
                .setNeutralButton(R.string.dialog_accessibility_neutral) { _, _ -> startOverlayService() }
                .setNegativeButton(R.string.btn_cancel, null)
                .show()
            return
        }

        // 3) Android 13+ 알림 권한 (없어도 서비스는 동작)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        startOverlayService()
    }

    private fun startOverlayService() {
        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, OverlayService::class.java)
            )
            setSwitchState(true)
            mainHandler.postDelayed({ refreshState() }, 400)
        } catch (_: Exception) {
            setSwitchState(false)
            Toast.makeText(this, R.string.toast_action_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun disableOverlay() {
        stopService(Intent(this, OverlayService::class.java))
        setSwitchState(false)
        mainHandler.postDelayed({ refreshState() }, 300)
    }

    // ---------------------------------------------------------------------
    // 버튼 크기 / 투명도
    // ---------------------------------------------------------------------

    private fun setupSizeToggle() {
        val checkedId = when (Prefs.getSizeDp(prefs)) {
            Prefs.SIZE_SMALL_DP -> R.id.btnSizeSmall
            Prefs.SIZE_LARGE_DP -> R.id.btnSizeLarge
            else -> R.id.btnSizeNormal
        }
        toggleSize.check(checkedId)

        toggleSize.addOnButtonCheckedListener { _, buttonId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val sizeDp = when (buttonId) {
                R.id.btnSizeSmall -> Prefs.SIZE_SMALL_DP
                R.id.btnSizeLarge -> Prefs.SIZE_LARGE_DP
                else -> Prefs.SIZE_NORMAL_DP
            }
            prefs.edit().putInt(Prefs.KEY_SIZE_DP, sizeDp).apply()
        }
    }

    private fun setupOpacitySlider() {
        // Slider 는 30~100 사이 5 단위 값만 허용
        val savedPercent = (Prefs.getOpacity(prefs) * 100f).roundToInt()
        val initial = (((savedPercent + 2) / 5) * 5).coerceIn(30, 100)

        sliderOpacity.value = initial.toFloat()
        tvOpacityValue.text = getString(R.string.opacity_value, initial)

        sliderOpacity.addOnChangeListener { _, value, fromUser ->
            val percent = value.roundToInt()
            tvOpacityValue.text = getString(R.string.opacity_value, percent)
            if (fromUser) {
                prefs.edit().putFloat(Prefs.KEY_OPACITY, percent / 100f).apply()
            }
        }
    }

    // ---------------------------------------------------------------------
    // 제스처 설정
    // ---------------------------------------------------------------------

    private fun setupGestureSpinners() {
        setupGestureSpinner(spinnerSingle, Prefs.KEY_GESTURE_SINGLE, Prefs.DEFAULT_GESTURE_SINGLE)
        setupGestureSpinner(spinnerDouble, Prefs.KEY_GESTURE_DOUBLE, Prefs.DEFAULT_GESTURE_DOUBLE)
        setupGestureSpinner(spinnerLong, Prefs.KEY_GESTURE_LONG, Prefs.DEFAULT_GESTURE_LONG)
    }

    private fun setupGestureSpinner(spinner: Spinner, key: String, default: GestureAction) {
        val labels = gestureActions.map { getString(it.labelRes) }
        val adapter = ArrayAdapter(this, R.layout.item_spinner_selected, labels)
        adapter.setDropDownViewResource(R.layout.item_spinner_dropdown)
        spinner.adapter = adapter

        val current = Prefs.getGesture(prefs, key, default)
        val initialIndex = gestureActions.indexOf(current).coerceAtLeast(0)
        spinner.setSelection(initialIndex, false)

        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                val action = gestureActions.getOrNull(position) ?: return
                if (prefs.getString(key, null) != action.key) {
                    prefs.edit().putString(key, action.key).apply()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }
}
