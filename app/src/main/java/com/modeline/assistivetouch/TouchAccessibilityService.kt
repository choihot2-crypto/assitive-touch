package com.modeline.assistivetouch

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent

/**
 * 홈·최근 앱·뒤로가기·알림창·화면 잠금·화면 캡처 같은 시스템 전역 동작(performGlobalAction)을
 * 실행하기 위한 접근성 서비스.
 *
 * 화면 내용은 읽지 않으며(accessibility_service_config 에서 canRetrieveWindowContent=false),
 * OverlayService 가 [instance] 를 통해 바로 performGlobalAction 을 호출한다.
 */
class TouchAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: TouchAccessibilityService? = null
            private set

        /**
         * 접근성 서비스가 켜져 있는지 확인한다.
         * (싱글톤이 살아 있거나, 시스템 설정의 활성 접근성 서비스 목록에 포함되어 있으면 true)
         */
        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val expected = ComponentName(context, TouchAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabled)
            while (splitter.hasNext()) {
                val component = ComponentName.unflattenFromString(splitter.next())
                if (component == expected) return true
            }
            return false
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 화면 내용을 읽거나 이벤트를 처리하지 않는다.
    }

    override fun onInterrupt() {
        // no-op
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }
}
