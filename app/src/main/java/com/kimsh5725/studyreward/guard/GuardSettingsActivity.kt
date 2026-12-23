package com.kimsh5725.studyreward.guard

import android.app.Activity
import com.kimsh5725.studyreward.ui.applySystemBarInsets
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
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
            setPadding(dp(14), dp(14), dp(14), dp(20))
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
        layout.addView(section("권한"))
        val card = card()
        val accessibilityOn = isAccessibilityEnabled()
        val listenerOn = isNotificationListenerEnabled()
        card.addView(body("잠금 워치독(접근성): ${if (accessibilityOn) "켜짐 ✅" else "꺼짐 — 켜야 잠금이 강제돼요"}"))
        card.addView(button("접근성 설정 열기") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        card.addView(body("알림 클릭 확인: ${if (listenerOn) "켜짐 ✅" else "꺼짐 — 꺼져 있으면 전환 경로가 '기타'로 남아요"}"))
        card.addView(button("알림 접근 설정 열기") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        layout.addView(card)
    }

    private fun lockTestSection(layout: LinearLayout) {
        layout.addView(section("잠금 테스트"))
        val card = card()
        val locked = GuardState.isLocked(this)
        card.addView(body("현재 잠금 상태: ${if (locked) "잠김 🔒" else "풀림"}"))
        card.addView(button(if (locked) "잠금 끄기" else "잠금 켜고 잠금 화면 열기") {
            if (locked) {
                GuardState.setLocked(this, false)
                show()
            } else {
                GuardState.setLocked(this, true)
                startActivity(Intent(this, LockActivity::class.java))
            }
        })
        layout.addView(card)
    }

    private fun appPickerSection(layout: LinearLayout) {
        layout.addView(section("허용 앱 · 만료 앱"))
        layout.addView(
            body("허용: 잠금 중에도 열 수 있어요. 만료 차단: 시간이 끝난 뒤 열면 몇 초 뒤 잠금으로 돌아와요."),
        )
        val allowed = GuardState.allowedPackages(this).toMutableSet()
        val expired = GuardState.expiredPackages(this).toMutableSet()
        val card = card()
        // Column header aligned with the two switch columns below.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        header.addView(headerLabel("앱", weight = true))
        header.addView(headerLabel("허용"))
        header.addView(headerLabel("만료 차단"))
        card.addView(header)
        val apps = launcherApps()
        for ((index, entry) in apps.withIndex()) {
            val (label, pkg) = entry
            if (index > 0) card.addView(divider())
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            row.addView(TextView(this).apply {
                text = label; textSize = 14f
                setTextColor(Color.parseColor("#1F2937"))
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            row.addView(appSwitch("$label 허용", pkg in allowed) { checked ->
                if (checked) allowed.add(pkg) else allowed.remove(pkg)
                GuardState.setAllowedPackages(this@GuardSettingsActivity, allowed)
            })
            row.addView(appSwitch("$label 만료 시 차단", pkg in expired) { checked ->
                if (checked) expired.add(pkg) else expired.remove(pkg)
                GuardState.setExpiredPackages(this@GuardSettingsActivity, expired)
            })
            card.addView(row)
        }
        if (apps.isEmpty()) card.addView(body("표시할 앱이 없어요."))
        layout.addView(card)
    }

    private fun headerLabel(value: String, weight: Boolean = false) = TextView(this).apply {
        text = value; textSize = 12f; typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.parseColor("#6B7280"))
        gravity = if (weight) Gravity.START else Gravity.CENTER
        layoutParams = if (weight) {
            LinearLayout.LayoutParams(0, -2, 1f)
        } else {
            LinearLayout.LayoutParams(dp(64), -2)
        }
    }

    private fun appSwitch(desc: String, checked: Boolean, onChange: (Boolean) -> Unit) =
        Switch(this).apply {
            contentDescription = desc
            isChecked = checked
            val states = arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(),
            )
            thumbTintList = ColorStateList(
                states,
                intArrayOf(Color.WHITE, Color.WHITE),
            )
            trackTintList = ColorStateList(
                states,
                intArrayOf(
                    Color.parseColor("#FF7A59"),
                    Color.parseColor("#E5E7EB"),
                ),
            )
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(36)).apply {
                gravity = Gravity.CENTER
            }
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }

    private fun divider() = View(this).apply {
        setBackgroundColor(Color.parseColor("#F3E2D3"))
        layoutParams = LinearLayout.LayoutParams(-1, dp(1))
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
