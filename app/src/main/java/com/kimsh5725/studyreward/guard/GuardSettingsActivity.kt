package com.kimsh5725.studyreward.guard

import android.app.Activity
import com.kimsh5725.studyreward.ui.applySystemBarInsets
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.domain.LockEventType
import com.kimsh5725.studyreward.domain.LockLogChain
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Parent-side guard screens, first cut:
 *  - C02 permission setup: accessibility watchdog + notification listener
 *    status, with shortcuts into system settings.
 *  - Allowed / expired app pickers (launcher apps only; no broad package
 *    query permission) feeding [GuardState] for the watchdog.
 *  - P06 device timeline: hash-chained lock events, heartbeat age, and an
 *    explicit "확인 불가 구간" note instead of hiding gaps.
 *
 * Reached only from the parent home (behind the parent PIN gate), except
 * in test mode. Structure stays changeable: policy values live in
 * GuardState, so the later P01/P03/P04 detail screens can replace this
 * combined screen without touching the watchdog.
 */
class GuardSettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySystemBarInsets()
        show()
    }

    override fun onResume() {
        super.onResume()
        show()
    }

    private fun show() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(32), dp(20), dp(32))
            setBackgroundColor(Color.parseColor("#FFF8F0"))
        }
        layout.addView(title("잠금·권한 설정"))
        permissionSection(layout)
        lockTestSection(layout)
        appPickerSection(layout)
        timelineSection(layout)
        setContentView(ScrollView(this).apply { addView(layout) })
    }

    private fun permissionSection(layout: LinearLayout) {
        layout.addView(section("C02 권한"))
        val accessibilityOn = isAccessibilityEnabled()
        val listenerOn = isNotificationListenerEnabled()
        layout.addView(body("잠금 워치독(접근성): ${if (accessibilityOn) "켜짐" else "꺼짐 — 켜야 잠금이 강제돼요"}"))
        layout.addView(button("접근성 설정 열기") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        layout.addView(body("알림 클릭 확인: ${if (listenerOn) "켜짐" else "꺼짐 — 꺼져 있으면 전환 경로가 '기타'로 남아요"}"))
        layout.addView(button("알림 접근 설정 열기") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
    }

    private fun lockTestSection(layout: LinearLayout) {
        layout.addView(section("잠금 테스트"))
        val locked = GuardState.isLocked(this)
        layout.addView(body("현재 잠금 상태: ${if (locked) "잠김" else "풀림"}"))
        layout.addView(button(if (locked) "잠금 끄기" else "잠금 켜고 C05 열기") {
            if (locked) {
                GuardState.setLocked(this, false)
                show()
            } else {
                GuardState.setLocked(this, true)
                startActivity(Intent(this, LockActivity::class.java))
            }
        })
    }

    private fun appPickerSection(layout: LinearLayout) {
        layout.addView(section("허용 앱 · 만료 앱"))
        layout.addView(
            body("허용 앱은 잠금 중에도 열 수 있어요. 만료 앱은 시간이 끝난 뒤 열면 몇 초 뒤 잠금으로 돌아와요."),
        )
        val allowed = GuardState.allowedPackages(this).toMutableSet()
        val expired = GuardState.expiredPackages(this).toMutableSet()
        for ((label, pkg) in launcherApps()) {
            layout.addView(body("$label"))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(Switch(this).apply {
                text = "허용"
                isChecked = pkg in allowed
                setOnCheckedChangeListener { _, checked ->
                    if (checked) allowed.add(pkg) else allowed.remove(pkg)
                    GuardState.setAllowedPackages(this@GuardSettingsActivity, allowed)
                }
            })
            row.addView(Switch(this).apply {
                text = "만료 시 차단"
                isChecked = pkg in expired
                setOnCheckedChangeListener { _, checked ->
                    if (checked) expired.add(pkg) else expired.remove(pkg)
                    GuardState.setExpiredPackages(this@GuardSettingsActivity, expired)
                }
            })
            layout.addView(row)
        }
    }

    private fun timelineSection(layout: LinearLayout) {
        layout.addView(section("P06 기기 타임라인"))
        val events = GuardState.events(this)
        val heartbeatAt = GuardState.lastHeartbeatAt(this)
        val now = System.currentTimeMillis()
        when {
            heartbeatAt == 0L ->
                layout.addView(body("워치독 heartbeat 기록이 아직 없어요. 접근성을 켜면 기록이 시작돼요."))
            now - heartbeatAt > HEARTBEAT_GAP_MS ->
                layout.addView(
                    body("⚠️ 확인 불가 구간: 마지막 heartbeat ${formatTime(heartbeatAt)} 이후 ${(now - heartbeatAt) / 60_000}분째 기록이 없어요."),
                )
            else ->
                layout.addView(body("워치독 정상 동작 중 (마지막 heartbeat ${formatTime(heartbeatAt)})"))
        }
        if (events.isNotEmpty() && !LockLogChain.verify(events)) {
            layout.addView(body("⚠️ 로그 무결성 검증 실패: 기록이 수정·삭제됐을 수 있어요."))
        }
        if (events.isEmpty()) {
            layout.addView(body("아직 기록된 잠금 이벤트가 없어요."))
        }
        for (event in events.asReversed()) {
            val name = when (event.type) {
                LockEventType.LOCK_ON -> "잠금 시작"
                LockEventType.LOCK_OFF -> "잠금 해제"
                LockEventType.GUARD_ESCAPED -> "허용 외 앱 전환 → 재잠금"
                LockEventType.BLOCKED_APP -> "차단된 앱 실행 시도"
                LockEventType.SETTINGS_ATTEMPT -> "설정 진입 시도"
                LockEventType.PERM_REVOKED -> "권한 해제 감지"
                LockEventType.HEARTBEAT -> "heartbeat"
                LockEventType.CLOCK_JUMP -> "기기 시간 변경 의심"
                LockEventType.UNVERIFIABLE_GAP -> "확인 불가 구간"
                LockEventType.ADMIN_ENABLED -> "삭제 방지 켜짐"
                LockEventType.ADMIN_DISABLED -> "삭제 방지 해제됨"
            }
            val detail = buildString {
                append(formatTime(event.atMs)).append(" · ").append(name)
                if (event.pkg.isNotEmpty()) append("\n").append(appLabel(event.pkg))
                if (event.type == LockEventType.GUARD_ESCAPED) {
                    append(" · 경로 ").append(event.trigger.name)
                    if (event.recoverMs >= 0) append(" · 복귀 ${event.recoverMs}ms")
                }
            }
            layout.addView(body(detail))
        }
        layout.addView(button("새로고침") { show() })
    }

    private fun launcherApps(): List<Pair<String, String>> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val resolved = packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        return resolved
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName }
            .distinctBy { it.second }
            .sortedBy { it.first }
    }

    private fun appLabel(pkg: String): String = try {
        @Suppress("DEPRECATION")
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    private fun isAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        return enabled.split(':').any { it.startsWith(packageName) }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, "enabled_notification_listeners",
        ) ?: return false
        return enabled.split(':').any { it.startsWith(packageName) }
    }

    private fun formatTime(ms: Long): String =
        SimpleDateFormat("MM/dd HH:mm:ss", Locale.KOREA).format(Date(ms))

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun title(value: String) = TextView(this).apply {
        text = value; textSize = 26f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#1F2937")); setPadding(0, dp(8), 0, dp(8))
    }

    private fun section(value: String) = TextView(this).apply {
        text = value; textSize = 20f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#1F2937")); setPadding(0, dp(20), 0, dp(6))
    }

    private fun body(value: String) = TextView(this).apply {
        text = value; textSize = 15f
        setTextColor(Color.parseColor("#374151")); setPadding(0, dp(4), 0, dp(4))
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; textSize = 16f; gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(52),
        ).apply { topMargin = dp(8) }
        setOnClickListener {
            try {
                onClick()
            } catch (e: Exception) {
                Toast.makeText(this@GuardSettingsActivity, "열 수 없어요: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val HEARTBEAT_GAP_MS = 5 * 60_000L
    }
}
