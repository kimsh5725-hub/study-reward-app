package com.kimsh5725.studyreward.guard

import android.app.Activity
import com.kimsh5725.studyreward.ui.applySystemBarInsets
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.domain.LockEventType
import com.kimsh5725.studyreward.domain.LockLogChain
import com.kimsh5725.studyreward.domain.LockRule
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Parent-side guard screens, first cut:
 *  - C02 permission setup: accessibility watchdog + notification listener
 *    status, with shortcuts into system settings.
 *  - Allowed apps are NOT picked here: they are per-device
 *    (공통 설정 → 기기 관리 → 기기별 설정) and sync to [GuardState].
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
            setPadding(dp(14), dp(14), dp(14), dp(20))
            setBackgroundColor(Color.parseColor("#FFF8F0"))
        }
        layout.addView(title("잠금·권한 설정"))
        layout.addView(
            body("허용 앱은 기기마다 설치된 앱이 달라서 공통 설정이 아니라 " +
                "공통 설정 → 기기 관리 → 기기별 설정에서 정해요."),
        )
        permissionSection(layout)
        lockTestSection(layout)
        timelineSection(layout)
        setContentView(ScrollView(this).apply { addView(layout) })
    }

    private fun permissionSection(layout: LinearLayout) {
        layout.addView(section("권한"))
        val card = card()
        val accessibilityOn = isAccessibilityEnabled()
        val listenerOn = isNotificationListenerEnabled()
        card.addView(body("잠금 워치독(접근성): ${if (accessibilityOn) "켜짐 " else "꺼짐 — 켜야 잠금이 강제돼요"}"))
        card.addView(button("접근성 설정 열기") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        card.addView(body("알림 클릭 확인: ${if (listenerOn) "켜짐 " else "꺼짐 — 꺼져 있으면 전환 경로가 '기타'로 남아요"}"))
        card.addView(button("알림 접근 설정 열기") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        layout.addView(card)
    }

    private fun lockTestSection(layout: LinearLayout) {
        layout.addView(section("잠금 테스트"))
        val card = card()
        val locked = GuardState.isLocked(this)
        val reason = GuardState.lockReason(this)
        card.addView(body(
            "현재 잠금 상태: " + when {
                locked && reason == LockRule.REASON_NO_PROFILE ->
                    "잠김 (기기 연결을 확인해 주세요)"
                locked -> "잠김 (남은 시간 0)"
                else -> "풀림"
            },
        ))
        // Preview only (#1 P0-1, #19 P2): the real lock is derived from
        // remaining time, so a test button must never flip it on and
        // leave the parent's own device locked.
        card.addView(button("잠금 화면 미리보기 (실제 잠금 아님)") {
            startActivity(
                Intent(this, LockActivity::class.java)
                    .putExtra(LockActivity.EXTRA_PREVIEW, true),
            )
        })
        card.addView(button("잠금 상태 다시 계산") {
            LockReconciler.reconcile(this)
            show()
        })
        layout.addView(card)
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(Color.WHITE)
            setStroke(dp(1), Color.parseColor("#F3E2D3"))
        }
        elevation = dp(2).toFloat()
        setPadding(dp(14), dp(10), dp(14), dp(10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        }
    }

    private fun timelineSection(layout: LinearLayout) {
        layout.addView(section("기기 타임라인"))
        val events = GuardState.events(this)
        val heartbeatAt = GuardState.lastHeartbeatAt(this)
        val now = System.currentTimeMillis()
        when {
            heartbeatAt == 0L ->
                layout.addView(body("워치독 heartbeat 기록이 아직 없어요. 접근성을 켜면 기록이 시작돼요."))
            now - heartbeatAt > HEARTBEAT_GAP_MS ->
                layout.addView(
                    body(" 확인 불가 구간: 마지막 heartbeat ${formatTime(heartbeatAt)} 이후 ${(now - heartbeatAt) / 60_000}분째 기록이 없어요."),
                )
            else ->
                layout.addView(body("워치독 정상 동작 중 (마지막 heartbeat ${formatTime(heartbeatAt)})"))
        }
        val (prunedSeq, prunedHash) = GuardState.logPrunedUpTo(this)
        if (events.isNotEmpty() &&
            !LockLogChain.verifyWithAnchor(events, prunedSeq, prunedHash)
        ) {
            layout.addView(body(" 로그 무결성 검증 실패: 기록이 수정·삭제됐을 수 있어요."))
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
        text = value; textSize = 22f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#1F2937")); setPadding(0, dp(4), 0, dp(2))
    }

    private fun section(value: String) = TextView(this).apply {
        text = value; textSize = 16f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#1F2937")); setPadding(0, dp(14), 0, dp(6))
    }

    private fun body(value: String) = TextView(this).apply {
        text = value; textSize = 14f
        setTextColor(Color.parseColor("#374151")); setPadding(0, dp(3), 0, dp(3))
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; textSize = 14f; gravity = Gravity.CENTER
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#E85D3D"))
        background = RippleDrawable(
            ColorStateList.valueOf(Color.parseColor("#33FF7A59")),
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#FFF0E8"))
            },
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.WHITE)
            },
        )
        minHeight = dp(40); minimumHeight = dp(40)
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(40),
        ).apply { topMargin = dp(6); bottomMargin = dp(2) }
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
