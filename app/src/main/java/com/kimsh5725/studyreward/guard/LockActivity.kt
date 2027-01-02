package com.kimsh5725.studyreward.guard

import android.app.Activity
import com.kimsh5725.studyreward.ui.applySystemBarInsets
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import com.kimsh5725.studyreward.domain.LockRule
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.graphics.ImageDecoder
import android.os.Build
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.MainActivity
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.sync.FamilyAuth
import com.kimsh5725.studyreward.domain.MessageRecipient
import com.kimsh5725.studyreward.sync.TimeRequests
import com.kimsh5725.studyreward.update.AppUpdater
import com.kimsh5725.studyreward.widget.WidgetUpdater

/**
 * C05 lock screen (soft lock). Shown when the child's time is used up and
 * re-shown by [LockGuardService] whenever a non-allowed app actually comes
 * to the foreground. Allowed basics (phone / messages) stay reachable;
 * everything else goes through solving problems or asking a parent.
 *
 * Design (2026-12-23): only "문제 풀어 시간 얻기" is a big pill button.
 * Allowed apps are round app icons with a label underneath, four per row,
 * so adding more allowed apps only adds a row instead of another
 * full-width button. "부모님께 시간 요청하기" stays a quiet text button
 * at the bottom (it opens the parent PIN gate).
 *
 * Preview mode (EXTRA_PREVIEW) is for the parent/test flow: it does not
 * engage the watchdog lock state and the back button still works.
 */
class LockActivity : Activity() {

    private var preview = false
    private var requestListener: com.google.firebase.firestore.ListenerRegistration? = null
    /** Allowed-app grid container, rebuilt on resume (2027-01-02). */
    private var allowedGrid: LinearLayout? = null
    /** Parent reply waiting for this screen to be resumed. */
    private var pendingReply: String? = null
    private var replyDialog: AlertDialog? = null

    /**
     * The lock state is derived from the remaining time (#1 P0-1): when
     * a bonus, reward or parent unlock releases it, this screen closes
     * itself instead of staying up on a stale flag.
     */
    private val lockStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != LockReconciler.ACTION_LOCK_STATE_CHANGED) return
            val locked = intent.getBooleanExtra(LockReconciler.EXTRA_LOCKED, true)
            if (!locked && !preview && !isFinishing) finish()
        }
    }

    /**
     * Lying-down mascot loop (95a1a0b) on API 28+; falls back to the
     * static mascot when animations are turned off (움직임 줄이기)
     * or decoding fails.
     */
    private fun setLockMascot(image: ImageView) {
        val animationsOff = Settings.Global.getFloat(
            contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
        ) == 0f
        if (Build.VERSION.SDK_INT < 28 || animationsOff) {
            image.setImageResource(R.drawable.mascot_default)
            return
        }
        runCatching {
            val source = ImageDecoder.createSource(
                resources, R.drawable.mascot_lock_lying_anim,
            )
            val drawable = ImageDecoder.decodeDrawable(source)
            image.setImageDrawable(drawable)
            (drawable as? AnimatedImageDrawable)?.start()
        }.onFailure {
            image.setImageResource(R.drawable.mascot_default)
        }
    }

    /** One allowed app on the lock screen. [fallback] shows when no icon resolves. */
    private data class AllowedApp(
        val label: String,
        val fallback: String,
        val intent: Intent,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySystemBarInsets()
        preview = intent.getBooleanExtra(EXTRA_PREVIEW, false)
        // #198: refresh parent PIN records so a changed/departed
        // parent's old PIN stops working here too. Offline keeps
        // the cached records (unlock must work without network).
        FamilyAuth.fetchParentPins(this)
        // LockActivity never engages the lock itself (#1 P0-1): the
        // service/derived rule decides. This screen only displays it.
        registerLockReceiver()
        // Parent reply/bonus for an in-app message arrives here too:
        // TimeRequests applies a granted bonus once and notifies;
        // this only surfaces it on the lock screen.
        val pairedDeviceId = FamilyAuth.pairedDeviceId(this)
            ?: GuardState.activeDeviceId(this)
        if (pairedDeviceId != null) {
            requestListener = TimeRequests.listenForChild(this, pairedDeviceId) { request ->
                val body = buildString {
                    if (request.status == TimeRequests.STATUS_GRANTED &&
                        request.bonusMinutes > 0
                    ) {
                        append("보너스 ${request.bonusMinutes}분이 추가됐어요!")
                    }
                    if (request.replyText.isNotBlank()) {
                        if (isNotEmpty()) append("\n\n")
                        append(request.replyText)
                    }
                    if (isEmpty()) append("부모님이 요청을 확인하셨어요.")
                }
                // Lifecycle guard (2027-01-02 전수점검): a reply
                // arriving while 전화 is in front (paused) or
                // after finish crashed with BadTokenException.
                // Hold it and show once on resume instead.
                if (isFinishing || isDestroyed) return@listenForChild
                if (!isResumed) {
                    pendingReply = body
                    return@listenForChild
                }
                showReplyDialog(body)
            }
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(40), dp(24), dp(28))
        }

        // #310: version stays visible on the lock screen so a
        // parent can tell which build is locked without unlocking.
        layout.addView(text(
            "다풀고 v${AppUpdater.currentVersionName(this)}", 12f, muted = true,
        ).apply {
            contentDescription =
                "다풀고 버전 ${AppUpdater.currentVersionName(this@LockActivity)}"
        })
        // Mascot on a soft round halo.
        layout.addView(FrameLayout(this).apply {
            background = oval(CORAL_SOFT)
            layoutParams = LinearLayout.LayoutParams(dp(156), dp(156))
            addView(ImageView(this@LockActivity).apply {
                setLockMascot(this)
                layoutParams = FrameLayout.LayoutParams(dp(124), dp(124), Gravity.CENTER)
            })
        })
        val noProfile = !preview && GuardState.lockReason(this) == LockRule.REASON_NO_PROFILE
        layout.addView(text(
            if (noProfile) "기기 연결을 확인해 주세요" else "시간을 다 썼어요",
            30f, bold = true,
        ).apply {
            setPadding(0, dp(20), 0, dp(4))
        })
        layout.addView(text(
            if (noProfile) {
                "부모님께서 기기 연결을 다시 확인해 주셔야 해요."
            } else {
                "문제를 풀면 시간을 더 얻을 수 있어요."
            },
            16f, muted = true,
        ))
        if (preview) {
            layout.addView(TextView(this).apply {
                text = "미리보기 · 실제 잠금은 걸리지 않아요"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(CORAL_DARK))
                background = rounded(CORAL_SOFT, 999)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(12) }
            })
        }

        layout.addView(primaryButton("문제 풀어 시간 얻기") {
            // Critical fix (2026-12-28): bring the existing
            // MainActivity forward as-is. The old OPEN_QUIZ deep link
            // always landed on the reward guide, and startQuiz() then
            // overwrote the in-progress session/draft, so a lock
            // screen over a half-finished quiz reset it to question 1.
            // A plain intent keeps the current screen (quiz session
            // intact); a fresh instance lands on child home, where
            // the draft resume button continues the same run.
            startActivity(
                // #311: ACTION_OPEN_QUIZ lands on the reward guide
                // (or resumes a saved draft) in one tap instead of
                // the home screen; MainActivity keeps a live quiz
                // session untouched on this path.
                Intent(this, MainActivity::class.java)
                    .setAction(WidgetUpdater.ACTION_OPEN_QUIZ)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                    ),
            )
        })

        layout.addView(text("허용된 앱", 13f, muted = true).apply {
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(28); bottomMargin = dp(4) }
        })
        // Kept as a field so onResume can rebuild it: this
        // activity is reused (CLEAR_TOP|SINGLE_TOP), so onCreate
        // alone left the grid stale when the parent changed the
        // allowed list while the lock screen was up.
        allowedGrid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            addView(allowedAppGrid(buildAllowedApps()))
        }
        allowedGrid?.let { layout.addView(it) }

        layout.addView(Button(this).apply {
            // #310: name both halves of this entry point -- asking
            // by message and the parent PIN unlock behind it.
            text = "부모님께 시간 요청 · 부모 해제"
            contentDescription = "부모님께 시간 요청하기, 부모 PIN으로 잠금 해제"
            textSize = 15f
            isAllCaps = false
            setTextColor(Color.parseColor(MUTED))
            background = null
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(48),
            ).apply { topMargin = dp(20) }
            setOnClickListener { parentUnlock() }
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(BG))
            isFillViewport = true
            addView(layout)
        })
    }

    private fun showReplyDialog(body: String) {
        if (isFinishing || isDestroyed) return
        replyDialog?.dismiss()
        replyDialog = AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("부모님 답장")
            .setMessage(body)
            .setPositiveButton("확인", null)
            .show()
    }

    /**
     * Lock-screen shortcuts (#14 P1-10): the parent's allowed list
     * (GuardState.allowedPackages) instead of the old hard-coded
     * phone/SMS pair, plus a safety guard that keeps 전화(긴급전화 포함)
     * and 문자 reachable no matter what the list holds.
     */
    private fun buildAllowedApps(): List<AllowedApp> {
        val apps = mutableListOf<AllowedApp>()
        val shownPackages = mutableSetOf<String>()
        // Safety guard: dialer (emergency call) always stays reachable.
        apps += AllowedApp(
            "전화", "",
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        runCatching {
            getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        }.getOrNull()?.let { shownPackages += it }
        val defaultSms = runCatching { Telephony.Sms.getDefaultSmsPackage(this) }.getOrNull()
        // #14 review LOW: no default SMS app (or no SENDTO handler) → do
        // not show a dead 문자 shortcut; the system may still resolve a
        // smsto handler, in which case keep it.
        val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val hasSms = defaultSms != null || runCatching {
            packageManager.resolveActivity(
                Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")), 0,
            ) != null
        }.getOrDefault(false)
        if (hasSms) {
            apps += AllowedApp("문자", "", smsIntent)
            defaultSms?.let { shownPackages += it }
        }
        // 삼성페이 shortcut (2027-01-02 전수점검): it is a safety
        // package, so the parentAllowed filter below always hid
        // it, and it may have no launcher intent to find anyway.
        // Show it like 전화·문자 when a candidate is installed.
        val payCandidates = listOf(
            "com.samsung.android.spay",
            "com.samsung.android.spayfw",
            "com.samsung.android.samsungpass",
        )
        // A stub/disabled spay package can exist without a
        // launchable activity; picking it by existence alone
        // showed an icon that did nothing when tapped and hid a
        // working later candidate (2027-01-02 review). Prefer a
        // candidate with a real launch intent, then one whose
        // MAIN intent resolves; show nothing if neither exists.
        val payIntent = payCandidates.firstNotNullOfOrNull { pkg ->
            runCatching {
                packageManager.getLaunchIntentForPackage(pkg)
            }.getOrNull()
        } ?: payCandidates.firstNotNullOfOrNull { pkg ->
            val intent = Intent(Intent.ACTION_MAIN).setPackage(pkg)
            intent.takeIf {
                runCatching {
                    packageManager.resolveActivity(it, 0)
                }.getOrNull() != null
            }
        }
        if (payIntent != null) {
            payIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            apps += AllowedApp("삼성페이", "", payIntent)
            shownPackages += payCandidates
        }
        val systemBasics = GuardState.systemAllowedPackages(this)
        val parentAllowed = GuardState.allowedPackages(this)
            .filter { it != packageName && it !in shownPackages && it !in systemBasics }
            .sorted()
        for (pkg in parentAllowed) {
            val launch = runCatching {
                packageManager.getLaunchIntentForPackage(pkg)
            }.getOrNull() ?: continue
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val label = runCatching {
                packageManager.getApplicationLabel(
                    packageManager.getApplicationInfo(pkg, 0),
                ).toString()
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
            apps += AllowedApp(label, "", launch)
            shownPackages += pkg
        }
        return apps
    }

    /** Round-icon grid: [COLUMNS] per row, extra apps wrap to the next row. */
    private fun allowedAppGrid(apps: List<AllowedApp>): LinearLayout {
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        apps.chunked(COLUMNS).forEach { rowApps ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            rowApps.forEach { row.addView(allowedAppCell(it)) }
            // Keep a short last row aligned to the same columns.
            repeat(COLUMNS - rowApps.size) {
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
            }
            grid.addView(row)
        }
        return grid
    }

    private fun allowedAppCell(app: AllowedApp): LinearLayout {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            isFocusable = true
            contentDescription = app.label
            setPadding(0, dp(10), 0, dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                runCatching { startActivity(app.intent) }
                    .onFailure {
                        Toast.makeText(this@LockActivity, "${app.label} 앱을 열 수 없어요.", Toast.LENGTH_SHORT).show()
                    }
            }
        }
        val icon = resolveIcon(app.intent)
        if (icon != null) {
            cell.addView(ImageView(this).apply {
                setImageDrawable(icon)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = oval(SURFACE)
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setOval(0, 0, view.width, view.height)
                    }
                }
                layoutParams = LinearLayout.LayoutParams(dp(60), dp(60))
            })
        } else {
            cell.addView(TextView(this).apply {
                text = app.fallback
                textSize = 26f
                gravity = Gravity.CENTER
                background = oval(SURFACE, BORDER)
                layoutParams = LinearLayout.LayoutParams(dp(60), dp(60))
            })
        }
        cell.addView(TextView(this).apply {
            text = app.label
            textSize = 13f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor(INK))
            setPadding(dp(2), dp(6), dp(2), 0)
        })
        return cell
    }

    /** The real app icon for an intent (dialer / messenger), or null. */
    private fun resolveIcon(intent: Intent): Drawable? = runCatching {
        packageManager.resolveActivity(intent, 0)?.activityInfo?.loadIcon(packageManager)
    }.getOrNull()

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Locked: back does not leave C05. Preview keeps normal back.
        if (preview) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onResume() {
        super.onResume()
        isResumed = true
        // Opened while no lock is engaged (e.g. restored by the system
        // or left over after time was granted): close at once.
        if (!preview && !GuardState.isLocked(this)) {
            finish()
            return
        }
        // Parent may have changed the allowed list while this
        // screen was paused/reused: rebuild the grid.
        allowedGrid?.let { grid ->
            grid.removeAllViews()
            grid.addView(allowedAppGrid(buildAllowedApps()))
        }
        pendingReply?.let { body ->
            pendingReply = null
            showReplyDialog(body)
        }
    }

    private fun registerLockReceiver() {
        val filter = IntentFilter(LockReconciler.ACTION_LOCK_STATE_CHANGED)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(lockStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(lockStateReceiver, filter)
            }
        } catch (_: Exception) {
            // Receiver is a convenience; onResume still closes a stale screen.
        }
    }

    override fun onPause() {
        isResumed = false
        super.onPause()
    }

    override fun onDestroy() {
        replyDialog?.dismiss()
        replyDialog = null
        requestListener?.remove()
        requestListener = null
        try {
            unregisterReceiver(lockStateReceiver)
        } catch (_: Exception) {
            // Already unregistered.
        }
        super.onDestroy()
    }

    /**
     * One "부모님께 시간 요청하기" button, distinguished inside the popup
     * (v0.10.7, user direction): both paths ask a parent, and the default
     * is sending a message. Top section = type a message in-app and send
     * it to the parent app (v0.10.13; not the SMS app); bottom section =
     * parent unlocks right here with the PIN dots + keypad (no system
     * keyboard).
     */
    private fun parentUnlock() {
        // #198: any parent's PIN record (or the legacy shared PIN
        // until records sync) counts as set.
        val saved = if (ParentPinGate.isPinSet(this)) "set" else null
        var pin = ""
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(BG))
            // Extra bottom padding + no clipping: the last keypad row's
            // elevation shadow was cut off at the dialog edge (v0.10.13).
            setPadding(dp(24), dp(20), dp(24), dp(32))
            clipChildren = false
            clipToPadding = false
        }
        root.addView(text("부모님께 시간 요청하기", 22f, bold = true))
        // Default: ask by message.
        root.addView(text("메시지로 부탁하기", 14f, muted = true).apply {
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(14); bottomMargin = dp(8)
            }
        })
        lateinit var dialog: AlertDialog
        val messageInput = EditText(this).apply {
            setText("엄마/아빠, 시간을 다 썼어요. 시간 조금만 더 주세요!")
            setSelection(text.length)
            hint = "부모님께 보낼 내용을 적어 주세요"
            textSize = 16f
            minLines = 2
            maxLines = 4
            setTextColor(Color.parseColor(INK))
            background = rounded(SURFACE, 16)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(10)
            }
        }
        root.addView(messageInput)
        // 받는 사람 선택 (2026-12-29): 엄마/아빠/둘 다, 기본 둘 다.
        var recipient = MessageRecipient.BOTH
        root.addView(text("누구에게 보낼까요?", 14f, muted = true).apply {
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(8)
            }
        })
        val recipientRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(10)
            }
        }
        val recipientButtons = mutableMapOf<String, Button>()
        fun renderRecipient() {
            for ((value, button) in recipientButtons) {
                val selected = value == recipient
                button.setTextColor(
                    Color.parseColor(if (selected) "#FFFFFF" else CORAL_DARK),
                )
                button.background = ripple(
                    if (selected) CORAL else CORAL_SOFT, 14,
                    if (selected) null else BORDER,
                )
            }
        }
        val recipientOptions = listOf(
            MessageRecipient.MOM to "엄마",
            MessageRecipient.DAD to "아빠",
            MessageRecipient.BOTH to "둘 다",
        )
        for ((index, option) in recipientOptions.withIndex()) {
            if (index > 0) recipientRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(8), 1)
            })
            val button = Button(this).apply {
                text = option.second
                textSize = 15f
                isAllCaps = false
                typeface = Typeface.DEFAULT_BOLD
                stateListAnimator = null
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                setOnClickListener {
                    recipient = option.first
                    renderRecipient()
                }
            }
            recipientButtons[option.first] = button
            recipientRow.addView(button)
        }
        renderRecipient()
        root.addView(recipientRow)
        var sendingMessage = false
        root.addView(primaryButton(" 부모님께 메시지 보내기") {
            if (sendingMessage) return@primaryButton
            sendingMessage = true
            val childId = GuardState.activeChildId(this)
            val deviceId = FamilyAuth.pairedDeviceId(this)
                ?: GuardState.activeDeviceId(this)
            if (childId == null || deviceId == null) {
                Toast.makeText(
                    this,
                    "아직 부모님과 연결되지 않았어요. 먼저 부모와 연결하기(페어링)를 끝내 주세요.",
                    Toast.LENGTH_LONG,
                ).show()
                sendingMessage = false
                return@primaryButton
            }
            // Rules check the parent-registered child id bound to
            // this device; prefer it over a local profile id.
            val boundChildIds = FamilyAuth.pairedChildIds(this)
            val sendChildId = if (boundChildIds.isEmpty() || childId in boundChildIds) {
                childId
            } else {
                boundChildIds.first()
            }
            val family = UsageMeter.snapshot(this).family
            val childName = family.child(childId)?.name
                ?: family.children.firstOrNull()?.name ?: "아이"
            TimeRequests.send(
                this, sendChildId, childName, deviceId,
                messageInput.text.toString(), recipient,
            ) { result ->
                sendingMessage = false
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                if (result.ok) dialog.dismiss()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(56))
        })
        // Divider between the two ways of asking.
        root.addView(View(this).apply {
            setBackgroundColor(Color.parseColor(BORDER))
            layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply {
                topMargin = dp(20); bottomMargin = dp(4)
            }
        })
        var emergencyMode = false
        root.addView(text("부모님이 바로 풀어주기", 14f, muted = true).apply {
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(10); bottomMargin = dp(4)
            }
        })
        if (saved == null) {
            // No record cached yet (new paired device): try to fetch
            // it now and explain, instead of implying a PIN exists
            // here to set or that the entered PIN was wrong.
            FamilyAuth.fetchParentPins(this)
            root.addView(
                text(
                    com.kimsh5725.studyreward.domain.ParentPinSetupPolicy
                        .missingRecordsMessage(
                            ParentPinGate.lastFetchFailed(this),
                        ),
                    14f, muted = true,
                ),
            )
        } else {
            root.addView(text("엄마·아빠 중 한 분이 본인 PIN 6자리를 눌러 주세요", 13f, muted = true))
            // Offline emergency release (2026-12-30 safety patch):
            // PIN is verified on-device only, so this works with no
            // network/server. 잠시 풀기 keeps the short grace;
            // 비상 해제 turns the lock feature itself off until a
            // parent re-enables it in 잠금·권한 설정.
            val modeRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(10)
                }
            }
            lateinit var graceButton: Button
            lateinit var emergencyButton: Button
            fun renderMode() {
                // App-styled toggle, not raw Android buttons
                // (2026-12-30 user): selected = coral pill,
                // unselected = soft fill with border, both ripple.
                graceButton.background = ripple(
                    if (emergencyMode) CORAL_SOFT else CORAL, 16,
                    if (emergencyMode) BORDER else null,
                )
                graceButton.setTextColor(
                    Color.parseColor(
                        if (emergencyMode) CORAL_DARK else "#FFFFFF",
                    ),
                )
                emergencyButton.background = ripple(
                    if (emergencyMode) CORAL else CORAL_SOFT, 16,
                    if (emergencyMode) null else BORDER,
                )
                emergencyButton.setTextColor(
                    Color.parseColor(
                        if (emergencyMode) "#FFFFFF" else CORAL_DARK,
                    ),
                )
            }
            graceButton = Button(this).apply {
                text = "잠시 풀기"
                textSize = 15f
                isAllCaps = false
                typeface = Typeface.DEFAULT_BOLD
                stateListAnimator = null
                elevation = 0f
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                setOnClickListener { emergencyMode = false; renderMode() }
            }
            emergencyButton = Button(this).apply {
                text = "비상 해제(잠금 끄기)"
                textSize = 15f
                isAllCaps = false
                typeface = Typeface.DEFAULT_BOLD
                stateListAnimator = null
                elevation = 0f
                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    leftMargin = dp(10)
                }
                setOnClickListener { emergencyMode = true; renderMode() }
            }
            modeRow.addView(graceButton)
            modeRow.addView(emergencyButton)
            root.addView(modeRow)
            renderMode()
            val dots = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(10); bottomMargin = dp(14)
                }
            }
            val dotViews = (0 until 6).map {
                View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                        leftMargin = dp(7); rightMargin = dp(7)
                    }
                }.also { dots.addView(it) }
            }
            fun renderDots() {
                dotViews.forEachIndexed { i, v ->
                    v.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(
                            Color.parseColor(if (i < pin.length) CORAL else BORDER),
                        )
                    }
                }
            }
            renderDots()
            root.addView(dots)
            fun press(key: String) {
                when {
                    key == "⌫" -> pin = pin.dropLast(1)
                    key == "취소" -> { dialog.dismiss(); return }
                    pin.length < 6 -> pin += key
                }
                renderDots()
                if (pin.length == 6) {
                    // Shared ParentUnlockPolicy throttle (#10 P1-6): the
                    // lock screen used to allow unlimited PIN attempts.
                    val outcome = ParentPinGate.verify(this, pin)
                    when (outcome.result) {
                        com.kimsh5725.studyreward.domain.ParentUnlockPolicy.Result.UNLOCKED -> {
                            dialog.dismiss()
                            if (outcome.actorName.isNotBlank()) {
                                Toast.makeText(
                                    this, "${outcome.actorName} 확인됐어요.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            if (!preview && emergencyMode) {
                                GuardState.setEmergencyDisabled(this, true)
                                LockReconciler.reconcile(this)
                                Toast.makeText(
                                    this,
                                    "잠금을 비상 해제했어요. 다시 켜려면 잠금·권한 설정에서 켜 주세요.",
                                    Toast.LENGTH_LONG,
                                ).show()
                            } else if (!preview) {
                                // Parent unlock is an explicit override: keep
                                // the lock off for a short grace window while
                                // the derived lock would still say 0 minutes.
                                GuardState.setParentUnlockUntil(
                                    this,
                                    System.currentTimeMillis() + LockRule.PARENT_UNLOCK_GRACE_MS,
                                )
                                LockReconciler.reconcile(this)
                            }
                            startActivity(
                                Intent(this, MainActivity::class.java)
                                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
                            )
                            finish()
                        }
                        else -> {
                            Toast.makeText(this, outcome.message, Toast.LENGTH_LONG).show()
                            pin = ""; renderDots()
                        }
                    }
                }
            }
            val rows = listOf(
                listOf("1", "2", "3"), listOf("4", "5", "6"),
                listOf("7", "8", "9"), listOf("취소", "0", "⌫"),
            )
            for (rowKeys in rows) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    // Fixed height, same clipping fix as MainActivity PIN pad.
                    // clipChildren=false so key elevation shadows are not
                    // cut by the row bounds (v0.10.13).
                    clipChildren = false
                    clipToPadding = false
                    layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply {
                        bottomMargin = dp(12)
                    }
                }
                for ((index, key) in rowKeys.withIndex()) {
                    if (index > 0) row.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(10), -2)
                    })
                    row.addView(TextView(this).apply {
                        text = key
                        textSize = if (key == "취소") 16f else 24f
                        setTextColor(
                            Color.parseColor(
                                when (key) {
                                    "취소" -> MUTED; "⌫" -> CORAL_DARK; else -> INK
                                },
                            ),
                        )
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        background = if (key == "취소") {
                            ripple(BG, 20, null)
                        } else {
                            ripple(SURFACE, 20, BORDER)
                        }
                        elevation = if (key == "취소") 0f else dp(2).toFloat()
                        isClickable = true
                        layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                        setOnClickListener { press(key) }
                    })
                }
                root.addView(row)
            }
        }
        dialog = AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setView(ScrollView(this).apply {
                clipChildren = false
                clipToPadding = false
                addView(root)
            })
            .create()
        dialog.window?.setBackgroundDrawable(rounded(BG, 28))
        dialog.show()
        dialog.window?.setLayout(
            minOf(
                (resources.displayMetrics.widthPixels * 0.92).toInt(),
                dp(560),
            ),
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun oval(fill: String, stroke: String? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(fill))
            if (stroke != null) setStroke(dp(1), Color.parseColor(stroke))
        }

    private fun rounded(
        fill: String,
        radiusDp: Int,
        stroke: String? = null,
    ): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fill))
            if (stroke != null) {
                setStroke(dp(1), Color.parseColor(stroke))
            }
        }

    /** Rounded fill with a pressed ripple (PIN pad design). */
    private fun ripple(
        fill: String,
        radiusDp: Int,
        stroke: String?,
    ): RippleDrawable = RippleDrawable(
        ColorStateList.valueOf(Color.parseColor(CORAL_SOFT)),
        rounded(fill, radiusDp, stroke),
        rounded("#FFFFFF", radiusDp),
    )

    private fun text(value: String, sizeSp: Float, bold: Boolean = false, muted: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = sizeSp
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(if (muted) MUTED else INK))
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(6), 0, dp(6))
        }

    private fun primaryButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 19f
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        background = ripple(CORAL, 999, null)
        stateListAnimator = null
        elevation = dp(2).toFloat()
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(64),
        ).apply { topMargin = dp(28) }
        setOnClickListener { onClick() }
    }

    companion object {
        /** True only while LockActivity is actually resumed (flicker fix). */
        @Volatile var isResumed: Boolean = false
            private set
        const val EXTRA_PREVIEW = "preview"
        private const val COLUMNS = 4
        private const val BG = "#FFF6EB"
        private const val SURFACE = "#FFFFFF"
        private const val INK = "#1F2937"
        private const val MUTED = "#6B7280"
        private const val BORDER = "#F3E2D3"
        private const val CORAL = "#FF7A59"
        private const val CORAL_DARK = "#E85D3D"
        private const val CORAL_SOFT = "#FFF0E8"
        private const val PARENT_PREFS = "parent_settings"
        private const val KEY_PIN_HASH = "parent_pin_hash"
        private const val KEY_PIN_SALT = "parent_pin_salt"
    }
}
