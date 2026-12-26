package com.kimsh5725.studyreward

import android.app.Activity
import android.app.AlertDialog
import android.app.admin.DevicePolicyManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.data.ProblemPackLoader
import com.kimsh5725.studyreward.diag.DiagLog
import com.kimsh5725.studyreward.guard.ActiveProfileResolver
import com.kimsh5725.studyreward.guard.GuardSettingsActivity
import com.kimsh5725.studyreward.guard.GuardState
import com.kimsh5725.studyreward.guard.LockActivity
import com.kimsh5725.studyreward.guard.LockReconciler
import com.kimsh5725.studyreward.guard.ParentPinGate
import com.kimsh5725.studyreward.guard.RemainingTimeNotification
import com.kimsh5725.studyreward.guard.StudyDeviceAdminReceiver
import com.kimsh5725.studyreward.guard.UsageMeter
import com.kimsh5725.studyreward.domain.*
import android.widget.Switch
import com.kimsh5725.studyreward.domain.Question
import com.kimsh5725.studyreward.domain.QuestionKind
import com.kimsh5725.studyreward.domain.QuizSession
import com.kimsh5725.studyreward.domain.RewardCalculator
import com.kimsh5725.studyreward.domain.Subject
import com.kimsh5725.studyreward.update.AppUpdater
import com.kimsh5725.studyreward.update.ReleaseNotes
import com.kimsh5725.studyreward.widget.WidgetUpdater
import com.kimsh5725.studyreward.sync.DeviceAppPolicySync
import com.kimsh5725.studyreward.sync.DeviceCommands
import com.kimsh5725.studyreward.guard.DeviceRinger
import com.kimsh5725.studyreward.sync.FamilyAuth
import com.kimsh5725.studyreward.domain.LocationPolicy
import com.kimsh5725.studyreward.sync.LocationSync
import com.kimsh5725.studyreward.sync.TimeRequests
import com.kimsh5725.studyreward.ui.applySystemBarInsets
import com.kimsh5725.studyreward.sync.FirebaseSync
import com.kimsh5725.studyreward.location.LocationConsent
import com.kimsh5725.studyreward.location.ParentLocationActivity
import com.kimsh5725.studyreward.location.ParentPlaceAlerts
import com.kimsh5725.studyreward.location.ParentQuizAlerts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Local MVP (2026-12-23): problem-pack JSON from assets, child quiz flow
 * (choice / short / unit-split, TTS speaker button, retry at 50%), and a
 * parent screen with the four reward modes as radio buttons plus the
 * parent-only source_type tags. Firebase wiring comes after the schema
 * settles; the parent PIN gate is a later step, so parent mode is not yet
 * locked. Child screens never render source_type.
 *
 * UI (v0.3.0): card-based layout built in code (no Compose dependency yet).
 * Big touch targets, a progress bar, selectable choice cards, a fixed
 * bottom action button so the next step is always reachable without
 * scrolling, and the parent source list collapsed by default.
 */
class MainActivity : Activity() {

    private var questions: List<Question> = emptyList()
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private var session: QuizSession? = null
    private var sessionId: String = ""
    /** 소요시간: finished segments + the running segment's start. */
    private var sessionElapsedBaseSeconds: Long = 0L
    private var sessionSegmentStartedAtMs: Long = 0L
    private var challengeStartedAtMs: Long = 0L

    private fun currentSessionElapsedSeconds(): Long {
        val segment = if (sessionSegmentStartedAtMs > 0L) {
            (System.currentTimeMillis() - sessionSegmentStartedAtMs) / 1000L
        } else {
            0L
        }
        return (sessionElapsedBaseSeconds + segment).coerceAtLeast(0L)
    }
    /** 풀이노트 strokes of the running session, by question id. */
    private val sessionNotes = mutableMapOf<String, String>()
    /** 풀이노트 접기/크게보기 상태는 문제 사이에서도 유지한다. */
    private var noteCollapsed = false
    private var noteExpanded = false
    private var queue: List<Question> = emptyList()
    private var queueIndex = 0
    private var retryPhase = false
    /** 제출 전 한 번 더 확인하기를 이미 거쳤는지 (v0.10.5). */
    private var reviewDone = false
    private var selectedChoice: String? = null
    /** Live half-typed answer of the shown question, for draft save. */
    private var currentAnswerProvider: (() -> String)? = null
    /** Draft input to prefill on the next showQuestion (resume). */
    private var pendingDraftInput: String? = null
    private var onHome = true
    private var screen: Screen = Screen.ROLE_SELECT
    /**
     * Previous-page stack for nested detail screens (2026-12-24 user
     * report: 보상방식·값 설정에서 뒤로가면 홈으로 나가짐). Opening a
     * detail page from another page pushes how to re-show the current
     * page; Back pops one step. Home screens clear it, bottom tabs
     * reset it to [home], and same-screen re-renders never push.
     */
    private val backStack = mutableListOf<() -> Unit>()
    /** Bottom-tab highlight key: home/history/reward/settings/study. */
    private var navTab = "home"
    /** Child-card swipe direction for the entry slide animation. */
    private var cardSlideFrom = 0

    /** Last accepted navigation tap, for the #183 debounce. */
    private var lastNavAtMs = 0L

    /**
     * #183: a fast double tap (or touch-through) used to walk
     * 홈 -> 정책 -> 보상 방식·값 in one gesture because the second
     * tap landed on the next screen's button. Ignore navigation
     * taps within 450ms of the previous accepted one.
     */
    private fun navDebounced(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastNavAtMs < 450L) return true
        lastNavAtMs = now
        return false
    }

    private fun goDeeper(back: () -> Unit, next: () -> Unit) {
        if (navDebounced()) return
        captureRewardDraft()
        backStack.add(back)
        next()
    }

    private fun goTab(next: () -> Unit) {
        // No debounce here: goTab is only called from bottomNav(),
        // whose click listener already passed navDebounced() for
        // this same tap. Checking again saw a 0ms gap and swallowed
        // every 이력·보상·설정 tap (v0.10.42 regression).
        captureRewardDraft()
        backStack.clear()
        backStack.add { showParentHome() }
        next()
    }
    private var previewChildId: String? = null
    /** Parent temporarily in settings on a child device (PIN-gated). */
    private var parentSessionOnChildDevice = false
    private var activeChildId: String = SampleFamily.children[0].id
    private var activeDeviceId: String = SampleFamily.devices[1].id
    /** Where pairing/family-id dialogs return to (P02 or P08). */
    private var afterParentDialog: (() -> Unit)? = null
    /** Pending in-app time requests from children (parent home cards). */
    private var pendingTimeRequests: List<TimeRequests.TimeRequest> = emptyList()
    private var parentRequestListener:
        com.google.firebase.firestore.ListenerRegistration? = null
    /** Parent-home 현재 위치 card: latest fix per linked device. */
    private var parentLocationLatest: Map<String, LocationSync.Latest?> =
        emptyMap()
    private val parentLocationListeners =
        mutableMapOf<String, com.google.firebase.firestore.ListenerRegistration?>()
    /** Stage 2 common places, for naming the parent-home fix. */
    private var parentPlaces: List<LocationSync.Place> = emptyList()
    private var parentPlacesListener:
        com.google.firebase.firestore.ListenerRegistration? = null
    /** 홈 기기 정보 주소 캐시: 약 100m 격자별 (기기 여러 대 대응). */
    private val homeAddressCache = mutableMapOf<String, String>()
    private val homeAddressPending = mutableSetOf<String>()
    /** 기록 탭 위치 하위탭: 입출입 이벤트 (2026-12-26 이동). */
    private var historyPlaceEvents: List<LocationSync.PlaceEvent> = emptyList()
    private var historyPlaceListener:
        com.google.firebase.firestore.ListenerRegistration? = null
    private var historyPlaceChildId: String = ""
    private var childRequestListener:
        com.google.firebase.firestore.ListenerRegistration? = null
    /** Device-finder ring commands for this paired device (#191). */
    private var ringListener:
        com.google.firebase.firestore.ListenerRegistration? = null
    private var ringDialog: AlertDialog? = null
    /**
     * Child waiting screen (v0.10.36): live watch on the pending
     * pairingRequests document so a parent approval finishes pairing
     * automatically. Kept only while the waiting screen is visible;
     * onPause / screen change / onDestroy remove it.
     */
    private var pairingWatchListener:
        com.google.firebase.firestore.ListenerRegistration? = null
    private var pairingWatchCode: String? = null
    /** Bumped on every stop so a stale queued snapshot callback is ignored. */
    private var pairingWatchGeneration = 0
    /** Pending code to re-arm after onPause -> onResume on the same screen. */
    private var pairingResumeCode: String? = null
    /**
     * True only while a child waiting screen (onboarding / child pairing)
     * is the visible screen (v0.10.37 MEDIUM 2). Any other screen's
     * setContentView clears it, so onResume never re-arms a watcher for
     * a waiting screen the child already left (e.g. widget deep link).
     */
    private var pairingWaitingVisible = false
    /** Status line of the visible waiting screen, updated when the watch ends (v0.10.37). */
    private var pairingStatusView: TextView? = null
    /** One-shot notice shown at the top of the next waiting-screen render (v0.10.37). */
    private var pairingNotice: String? = null
    /**
     * Guards finishChildPairing against running twice when a manual
     * 지금 확인 answer races the live listener approval (v0.10.37 LOW 4).
     */
    private var pairingFinishInFlight = false

    /**
     * Deletion-protection state when the app was paused (v0.10.38).
     * Enabling it happens in a system screen; on return the visible
     * card/button must refresh immediately instead of waiting for a
     * tab switch to rebuild the screen (user report 2026-12-25).
     */
    private var deletionProtectionAtPause: Boolean? = null
    /** Child-home hero remaining-time view, ticked per second. */
    private var childHomeRemainingView: TextView? = null
    private var childHomeTick: Runnable? = null
    /** #195 parent-home 30s sync tick (child usage -> parent screen). */
    private var parentHomeTick: Runnable? = null
    /** Pool signature of the rendered child home (#181 rerender). */
    private var childHomeSignature: String? = null
    /**
     * Unsaved 보상 설정 draft (v0.10.39): weekday base minutes and
     * carryover edits survive a trip into 보상 방식·값 설정 and
     * back instead of evaporating on re-render.
     */
    private var policyDraftChildId: String? = null
    private var policyDraftWeekday: MutableList<Int>? = null
    private var policyDraftCarryEnabled: Boolean? = null
    private var policyDraftRatio: String? = null
    private var policyDraftMinScore: String? = null
    private var policyDraftCapture: (() -> Unit)? = null
    /**
     * Unsaved 보상 방식·값 draft (#183): raw input values keyed by
     * prefs key, captured whenever the screen is left (back, tab,
     * deeper navigation) so toggling 용돈 보상 and wandering off no
     * longer evaporates the edit. [rewardDraftCapture] is armed by
     * showParent and disarmed once captured or saved.
     */
    private var rewardDraftChildId: String? = null
    private var rewardDraftValues: Map<String, String>? = null
    private var rewardDraftCapture: (() -> Unit)? = null

    /** S1 자동 저장: 입력이 바뀔 때마다 [action]을 부른다. */
    private fun EditText.afterTextChanged(action: () -> Unit) {
        addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(e: Editable?) = action()
            override fun beforeTextChanged(
                c: CharSequence?, a: Int, b: Int, d: Int,
            ) {}
            override fun onTextChanged(
                c: CharSequence?, a: Int, b: Int, d: Int,
            ) {}
        })
    }

    private fun captureRewardDraft() {
        val capture = rewardDraftCapture ?: return
        rewardDraftCapture = null
        capture()
    }

    /** 문항 화면이 소유하는 초안 키 (보상 화면과 분리, Gemini 리뷰). */
    private val questionDraftKeys = setOf(
        KEY_QUESTIONS_PER_RUN, KEY_CHALLENGE_ENABLED, KEY_QUESTION_SETTINGS,
    )

    /**
     * True when a captured draft differs from the saved prefs.
     * [questionScope]=true면 문항 키만, false면 보상 키만 본다.
     */
    private fun rewardDraftDirty(
        childId: String,
        questionScope: Boolean? = null,
    ): Boolean {
        val draft = rewardDraftValues ?: return false
        if (rewardDraftChildId != childId) return false
        return draft.any { (key, value) ->
            val inScope = when (questionScope) {
                true -> key in questionDraftKeys
                false -> key !in questionDraftKeys
                null -> true
            }
            inScope && savedRewardValue(key, childId) != value
        }
    }

    /** 다른 화면 초안은 보존하고 이 화면 키만 초안에 반영한다. */
    private fun mergeRewardDraft(
        childId: String,
        ownValues: Map<String, String>,
        questionScope: Boolean,
    ) {
        val other = if (rewardDraftChildId == childId) {
            (rewardDraftValues ?: emptyMap()).filterKeys { key ->
                if (questionScope) key !in questionDraftKeys
                else key in questionDraftKeys
            }
        } else {
            emptyMap()
        }
        rewardDraftChildId = childId
        rewardDraftValues = other + ownValues
    }

    /** 저장 후 이 화면 키만 초안에서 지우고 다른 화면 초안은 남긴다. */
    private fun clearRewardDraftScope(questionScope: Boolean) {
        val remaining = (rewardDraftValues ?: emptyMap()).filterKeys { key ->
            if (questionScope) key !in questionDraftKeys
            else key in questionDraftKeys
        }
        if (remaining.isEmpty()) {
            rewardDraftChildId = null
            rewardDraftValues = null
        } else {
            rewardDraftValues = remaining
        }
    }

    /** Saved prefs value in the same raw-string shape as the draft. */
    private fun savedRewardValue(key: String, childId: String): String =
        when (key) {
            KEY_PERFECT_ENABLED ->
                childPrefBoolean(key, childId, true).toString()
            KEY_ALLOWANCE_ENABLED, KEY_PERFECT_CAP_EXEMPT ->
                childPrefBoolean(key, childId, false).toString()
            KEY_CHALLENGE_ENABLED -> challengeEnabled(childId).toString()
            KEY_QUESTIONS_PER_RUN ->
                childPrefInt(key, childId, QUESTIONS_PER_RUN).toString()
            KEY_PERFECT_MINUTES -> childPrefInt(key, childId, 10).toString()
            KEY_PERFECT_WON -> childPrefInt(key, childId, 0).toString()
            KEY_CHALLENGE_BONUS_MINUTES ->
                challengeBonusMinutes(childId).toString()
            KEY_QUESTION_SETTINGS -> QuestionSettings.deserialize(
                childPrefString(key, childId, "") ?: "",
            ).serialize()
            KEY_MODE -> childPrefString(
                key, childId, RewardCalculator.RewardMode.PER_POINT.name,
            ) ?: RewardCalculator.RewardMode.PER_POINT.name
            else -> childPrefString(key, childId, "") ?: ""
        }
    /** Code whose completion already ran; a second answer for it is ignored. */
    private var pairingFinishedCode: String? = null
    private var lastPendingRequestIds: Set<String> = emptySet()
    /** Remote child-device heartbeats by device id (v0.10.31). */
    private var remoteHeartbeats: Map<String, Long> = emptyMap()
    private var autoSyncInFlight = false
    private var lastAutoSyncMs = 0L
    /** Sync requested while one was already running; rerun after. */
    private var pendingAutoSyncReason: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingThrottleRun: Runnable? = null
    private var pairedDeviceFetchInFlight = false
    private var lastPairedDeviceFetchMs = 0L
    private fun prefs() = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Reward settings are per child, not family-common (user
     * 2026-12-24): each child stores under "<base>@<childId>".
     * Reads fall back to the legacy family-common key so the
     * existing setting becomes every child's initial value and
     * nothing is lost on upgrade; the first save for a child
     * writes only that child's keys.
     */
    private fun childKey(base: String, childId: String) = "$base@$childId"

    private fun childPrefString(
        base: String, childId: String, default: String?,
    ): String? = prefs().getString(childKey(base, childId), null)
        ?: prefs().getString(base, default)

    private fun childPrefInt(base: String, childId: String, default: Int): Int {
        val prefs = prefs()
        val key = childKey(base, childId)
        return if (prefs.contains(key)) prefs.getInt(key, default)
        else prefs.getInt(base, default)
    }

    private fun childPrefBoolean(
        base: String, childId: String, default: Boolean,
    ): Boolean {
        val prefs = prefs()
        val key = childKey(base, childId)
        return if (prefs.contains(key)) prefs.getBoolean(key, default)
        else prefs.getBoolean(base, default)
    }

    /**
     * Design themes (2026-12-24): parent and child each keep their
     * own local choice (default 1안 크림·코랄). The token set is
     * resolved per screen role every time a screen layout is built,
     * so a parent session on a child device still uses the parent
     * theme and the child preview uses the child theme.
     */
    private fun themeFor(parentRole: Boolean): AppTheme =
        AppTheme.parse(prefs().getString(AppTheme.storageKey(parentRole), null))

    private fun applyTheme(parentRole: Boolean) {
        currentTheme = themeFor(parentRole)
        currentChildRole = !parentRole
        window.statusBarColor = COLOR_BG
        window.navigationBarColor = COLOR_BG
    }

    private fun applyThemeForScreen() {
        // P0 (2026-12-26): a parent device must never fall into the
        // child theme/menus from a shared screen; only an explicit
        // child preview uses the child theme there.
        val parentRole = if (previewChildId == null &&
            deviceRole() == ROLE_PARENT
        ) {
            true
        } else when (screen) {
            Screen.PARENT_HOME, Screen.PARENT_SUB -> true
            Screen.CHILD_HOME, Screen.QUIZ, Screen.RESULT, Screen.REWARD_GUIDE,
            Screen.PROFILE_SELECT, Screen.CHILD_PAIRING,
            Screen.CHILD_HISTORY, Screen.CHILD_SETTINGS -> false
            Screen.ROLE_SELECT -> deviceRole() != ROLE_CHILD
        }
        applyTheme(parentRole)
        // 홈 뒷배경도 테마 배경을 따른다 (2026-12-26 사용자 재요청:
        // 부모 홈 F4F7FB·자녀 홈 FFF7F1 하드코딩이라 테마를 바꿔도
        // 홈만 옛 색으로 남았다). 상태바·하단 시스템 바도 같은 색.
        window.statusBarColor = COLOR_BG
        window.navigationBarColor = COLOR_BG
    }

    /** Theme picker; saves only this role's key, then re-renders. */
    private fun themePickerDialog(parentRole: Boolean, rerender: () -> Unit) {
        val current = themeFor(parentRole)
        val labels = AppTheme.entries.map {
            (if (it == current) "● " else "○ ") + it.label + "\n" + it.description
        }.toTypedArray()
        AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle(if (parentRole) "부모 화면 테마" else "내 화면 테마")
            .setItems(labels) { _, which ->
                val picked = AppTheme.entries[which]
                prefs().edit()
                    .putString(AppTheme.storageKey(parentRole), picked.name)
                    .apply()
                applyTheme(parentRole)
                Toast.makeText(
                    this, "${picked.label} 테마로 바꿨어요.", Toast.LENGTH_SHORT,
                ).show()
                rerender()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /**
     * This device's fixed role (v0.10.12): a parent device always opens
     * the parent home and a child device always opens the child home.
     * There is no in-app parent<->child switch anymore; the role is
     * chosen once at setup (or changed in parent settings after PIN).
     * Existing installs are inferred once: a paired device is a child
     * device, a parent-signed-in unpaired device is a parent device.
     */
    private fun deviceRole(): String? {
        prefs().getString(KEY_DEVICE_ROLE, null)?.let { return it }
        val inferred = when {
            FamilyAuth.pairedDeviceId(this) != null -> ROLE_CHILD
            FamilyAuth.isParentSignedIn(this) -> ROLE_PARENT
            else -> null
        }
        if (inferred != null) {
            setDeviceRole(inferred)
            // Already paired / signed in: established install, so the
            // first-run onboarding must not be forced on it.
            prefs().edit().putBoolean(KEY_ONBOARDING_DONE, true).apply()
        }
        return inferred
    }
    private fun setDeviceRole(role: String) {
        prefs().edit().putString(KEY_DEVICE_ROLE, role).apply()
    }
    private fun clearDeviceRole() {
        prefs().edit().remove(KEY_DEVICE_ROLE).apply()
    }
    /** Child profile/device registration done on this device (v0.10.13). */
    private fun childProfileRegistered(): Boolean =
        prefs().getBoolean(KEY_CHILD_PROFILE_REGISTERED, false)
    private fun isChildDevice() = deviceRole() == ROLE_CHILD
    /** Shared (multi-child) only when THIS device is the shared one. */
    private fun thisDeviceShared(): Boolean {
        val pairedId = FamilyAuth.pairedDeviceId(this)
        val device = familyAdmin().devices.firstOrNull { it.id == pairedId }
            ?: return activeDevice().isShared
        return device.isShared
    }
    /** Entry point: route by this device's fixed role. */
    private fun onboardingDone(): Boolean =
        prefs().getBoolean(KEY_ONBOARDING_DONE, false)

    private fun finishOnboarding() {
        prefs().edit().putBoolean(KEY_ONBOARDING_DONE, true)
            .remove(KEY_ONBOARDING_STEP).apply()
    }

    private fun showDeviceHome() {
        previewChildId = null
        val role = deviceRole()
        if (role != null && !onboardingDone()) {
            val established = FamilyAuth.pairedDeviceId(this) != null ||
                FamilyAuth.isParentSignedIn(this)
            if (established) {
                finishOnboarding()
            } else {
                // Killed mid-onboarding: resume where it stopped.
                when (prefs().getString(KEY_ONBOARDING_STEP, null)) {
                    STEP_CHILD_GUIDE -> { showOnboardingGuide(child = true); return }
                    STEP_PARENT_FAMILY -> { showParentFamilyRegister(); return }
                    STEP_PARENT_GUIDE -> { showOnboardingGuide(child = false); return }
                    else -> {
                        if (role == ROLE_CHILD) showChildOnboarding()
                        else showParentOnboarding()
                        return
                    }
                }
            }
        }
        when (role) {
            ROLE_PARENT -> { parentSessionOnChildDevice = false; showParentHome() }
            ROLE_CHILD -> {
                parentSessionOnChildDevice = false
                // #196: gate before profile select too.
                if (childPermissionBlocked()) {
                    showChildPermissionGate()
                } else if (thisDeviceShared() && familyAdmin().children.size > 1) {
                    showProfileSelect()
                }
                else showChildHome()
            }
            else -> showDeviceSetup()
        }
    }

    /** P01/P03/P04 local state; sample family until the parent edits it. */
    private fun familyAdmin(): FamilyAdminState =
        FamilyAdminState.deserialize(prefs().getString(KEY_FAMILY_ADMIN, null))

    private fun saveFamilyAdmin(state: FamilyAdminState) {
        prefs().edit().putString(KEY_FAMILY_ADMIN, state.serialize()).apply()
    }

    private fun weekdayIndex(): Int = RewardDayKey.weekdayIndex(System.currentTimeMillis())

    /** Pairing binding, but only on a child device: a parent device
     *  with a stale binding must still see every child. */
    private fun pairedChildIdsOnChildDevice(): List<String> =
        if (isChildDevice()) FamilyAuth.pairedChildIds(this) else emptyList()

    /**
     * Heal a paired child device on start/resume (v0.10.46 P0):
     * installs that paired before sample removal kept the sample
     * children/devices next to the real one (3 children, 3 devices)
     * and the in-memory active child reset to the sample child-1 on
     * every process start. Prune to the paired children + this
     * device only, restore the active child from the stored paired
     * profile, and fix the parent-view selection the same way.
     * Idempotent; a no-op without a pairing binding.
     */
    private fun cleanupPairedInstall() {
        if (!isChildDevice()) return
        val pairedDevice = FamilyAuth.pairedDeviceId(this) ?: return
        val pairedIds = FamilyAuth.pairedChildIds(this)
        if (pairedIds.isEmpty()) return
        val state = familyAdmin()
        val cleaned = state
            .withoutSampleFamily(pairedIds.toSet())
            .pairedOnly(pairedIds, pairedDevice)
        if (cleaned != state) saveFamilyAdmin(cleaned)
        val resolved = cleaned.resolveActiveChildId(
            activeChildId, GuardState.activeChildId(this), pairedIds,
        ) ?: return
        activeChildId = resolved
        activeDeviceId = pairedDevice
        if (GuardState.activeChildId(this) != resolved ||
            GuardState.activeDeviceId(this) != pairedDevice
        ) {
            GuardState.setActiveProfile(this, resolved, pairedDevice)
        }
        if (prefs().getString(KEY_LAST_SELECTED_CHILD, null) !in pairedIds) {
            prefs().edit().putString(KEY_LAST_SELECTED_CHILD, resolved).apply()
        }
    }

    private fun activeChild(): ChildProfile {
        val state = familyAdmin()
        val pairedIds = pairedChildIdsOnChildDevice()
        val resolved = state.resolveActiveChildId(
            activeChildId, GuardState.activeChildId(this), pairedIds,
        )
        val child = resolved?.let { state.child(it) }
        if (child == null) {
            // Paired but the profile never landed locally: never
            // fall back to a sample child (v0.10.46 P0).
            if (pairedIds.isNotEmpty()) {
                activeChildId = pairedIds.first()
                return ChildProfile(
                    pairedIds.first(), "자녀", "", 1, "coral", 0, 0, 0,
                )
            }
            return SampleFamily.children[0]
        }
        activeChildId = child.id
        return child.toChildProfile(weekdayIndex())
    }

    private fun activeDevice(): DeviceProfile {
        val device = familyAdmin().deviceProfileFor(activeChildId, activeDeviceId)
        activeDeviceId = device.id
        return device
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagLog.init(this)
        DiagLog.log(
            "app_start",
            role = if (deviceRole() == ROLE_CHILD) "child" else "parent",
        )
        applySystemBarInsets()
        applyTheme(deviceRole() != ROLE_CHILD)
        window.statusBarColor = COLOR_BG
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        questions = ProblemPackLoader.load(this)
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tuneTts(Locale.KOREA)
        }
        cleanupPairedInstall()
        if (!handleWidgetIntent(intent)) showDeviceHome()
        // Child-device identity for Firebase sync. No-op in builds
        // without google-services.json; failures stay silent here and
        // surface only on the parent sync action (docs/FIREBASE.md).
        FirebaseSync.ensureAnonymousAuth(this)
        // Silent update check on launch; only speaks up when a newer
        // GitHub Release exists (docs/RELEASE.md).
        checkForUpdate(manual = false)
    }

    override fun onResume() {
        super.onResume()
        isResumed = true
        // Returning to the app must not resurrect a sample/unpaired
        // active child (v0.10.46 P0).
        cleanupPairedInstall()
        DiagLog.log(
            "app_resume",
            role = if (deviceRole() == ROLE_CHILD) "child" else "parent",
        )
        // Sync P0 (v0.10.31): returning to the app is a sync point —
        // child heartbeat goes out immediately instead of waiting
        // for the 120-minute interval, pending records upload, and
        // the remote ledger merges in.
        autoSyncNow("resume")
        // Location MVP: restart collection when both switches are on.
        if (deviceRole() == ROLE_CHILD) LocationConsent.startIfAllowed(this)
        // Foreground-only pairing watch: re-arm it only when the activity
        // returns to the still-visible child waiting screen (v0.10.36).
        // A screen change drops pairingWaitingVisible, so a stale code
        // can no longer be re-armed (v0.10.37 MEDIUM 2).
        val resumePairingCode = pairingResumeCode
        pairingResumeCode = null
        val deletionWasOn = deletionProtectionAtPause
        deletionProtectionAtPause = null
        if (deletionWasOn != null && deletionWasOn != deletionProtectionOn()) {
            if (deletionProtectionOn()) {
                Toast.makeText(
                    this, "앱 삭제 방지가 켜졌어요.", Toast.LENGTH_LONG,
                ).show()
            }
            when (screen) {
                Screen.CHILD_HOME -> showChildHome()
                Screen.CHILD_SETTINGS -> showChildSettings()
                else -> Unit
            }
        }
        // v0.10.40: onPause stopped the 1s child-home tick; re-render
        // on resume so the countdown/watchdog card restart instead of
        // freezing at the pre-pause value (P1).
        if (screen == Screen.CHILD_HOME && deletionWasOn == null) {
            showChildHome()
        }
        if (PairingWatchPolicy.shouldRearmOnResume(
                onWaitingScreen = pairingWaitingVisible,
                resumeCode = resumePairingCode,
                pendingCode = FamilyAuth.pendingPairingCode(this),
            ) && resumePairingCode != null
        ) {
            pairingWaitingVisible = startPairingWatch(resumePairingCode)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // v0.10.39 P0: granting notifications must post the ongoing
        // remaining-time notification immediately; before this the
        // shade stayed empty until the next child-home entry.
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted && permissions.contains(
                android.Manifest.permission.POST_NOTIFICATIONS,
            )
        ) {            RemainingTimeNotification.refresh(this)
            if (screen == Screen.CHILD_HOME) showChildHome()
        }
        if (requestCode == LOCATION_PERMISSION_REQUEST) {
            if (LocationConsent.hasForegroundPermission(this)) {
                if (!LocationConsent.hasBackgroundPermission(this) &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ) {
                    Toast.makeText(
                        this,
                        "앱을 닫아도 경로가 쌓이려면 위치 권한을 '항상 허용'으로 바꿔 주세요.",
                        Toast.LENGTH_LONG,
                    ).show()
                    requestPermissions(
                        arrayOf(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION),
                        LOCATION_BACKGROUND_PERMISSION_REQUEST,
                    )
                } else {
                    LocationConsent.startIfAllowed(this)
                }
            } else {
                LocationConsent.setLocalEnabled(this, false)
                Toast.makeText(
                    this, "위치 권한이 꺼져 있어 위치 공유를 시작하지 않았어요.",
                    Toast.LENGTH_LONG,
                ).show()
            }
            if (screen == Screen.CHILD_SETTINGS) showChildSettings()
        }
        if (requestCode == LOCATION_BACKGROUND_PERMISSION_REQUEST) {
            LocationConsent.startIfAllowed(this)
            if (screen == Screen.CHILD_SETTINGS) showChildSettings()
        }
    }

    /** Lock watchdog (accessibility) enabled for this app? */
    private fun guardAccessibilityOn(): Boolean {
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ) ?: return false
        return enabled.split(':').any { it.startsWith(packageName) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetIntent(intent)
    }

    /**
     * Widget deep links (W01/W02). Parent links always pass the PIN
     * gate before the selected child changes, so a failed gate never
     * leaks into a child screen. Returns true when handled.
     */
    private fun handleWidgetIntent(intent: Intent?): Boolean {
        val childId = intent?.getStringExtra(WidgetUpdater.EXTRA_CHILD_ID)
        // #213: 위치 화면 하단 탭에서 돌아온 경우.
        val openTab = intent?.getStringExtra(
            ParentLocationActivity.EXTRA_OPEN_PARENT_TAB,
        )
        if (openTab != null) {
            val targetChild = intent.getStringExtra(
                ParentLocationActivity.EXTRA_CHILD_ID,
            )?.takeIf { familyAdmin().child(it) != null }
                ?: ParentHomeModel.correctedSelection(
                    familyAdmin().children.map { it.id },
                    prefs().getString(KEY_LAST_SELECTED_CHILD, null),
                )
            // 내부 키는 표시 라벨과 분리해 유지한다 (S2: 기본->시간
            // 라벨 변경이 복귀 경로를 깨지 않게). 위치 설정 상단 탭에서
            // 넘어오는 설정 분류 키를 추가하고, 모르는 값은 홈으로
            // fallback 한다 (구버전 extra 호환).
            when (openTab) {
                "history" -> if (targetChild != null) {
                    showChildHistory(targetChild)
                } else showParentHome()
                "settings", "settings_time" ->
                    showParentSettingsHub(targetChild)
                "settings_questions" -> if (targetChild != null) {
                    showParentQuestions(targetChild)
                } else showParentSettingsHub(targetChild)
                "settings_reward" -> if (targetChild != null) {
                    showParent(targetChild)
                } else showParentSettingsHub(targetChild)
                "settings_common" -> showCommonSettings(targetChild)
                else -> showParentHome()
            }
            return true
        }
        return when (intent?.action) {
            WidgetUpdater.ACTION_OPEN_QUIZ -> {
                previewChildId = null
                val pairedIds = pairedChildIdsOnChildDevice()
                if (childId != null && familyAdmin().child(childId) != null &&
                    (pairedIds.isEmpty() || childId in pairedIds)
                ) {
                    activeChildId = childId
                }
                if (questions.isEmpty()) showChildHome() else showRewardGuide()
                true
            }
            WidgetUpdater.ACTION_OPEN_PROFILE_SELECT -> {
                previewChildId = null
                showProfileSelect()
                true
            }
            WidgetUpdater.ACTION_OPEN_PARENT_CHILD -> {
                fun open() {
                    val pairedIds = pairedChildIdsOnChildDevice()
                    if (childId != null && familyAdmin().child(childId) != null &&
                        (pairedIds.isEmpty() || childId in pairedIds)
                    ) {
                        prefs().edit()
                            .putString(KEY_LAST_SELECTED_CHILD, childId).apply()
                    }
                    showParentHome()
                }
                // On a child device the parent area stays PIN-gated.
                if (isChildDevice()) {
                    showChildHome()
                    parentGate { parentSessionOnChildDevice = true; open() }
                } else open()
                true
            }
            else -> false
        }
    }

    /**
     * Back-stack isolation (SCREEN_PLAN §3.6): Back never switches
     * roles. Child home exits (shared tablet: profile select, parent
     * preview: parent home), parent home exits instead of falling
     * through to the child home, parent detail pages return to the
     * parent home keeping the selected childId, and the quiz asks
     * before abandoning. Role switches stay on explicit buttons
     * (child -> parent always through the D00 PIN gate).
     */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = handleBack()

    /** System Back and the on-screen ‹ header share this path. */
    private fun handleBack() {
        captureRewardDraft()
        val shared = familyAdmin().devices.any {
            it.isShared && activeChildId in it.childIds
        }
        when (
            BackNavigation.actionFor(
                screen, previewChildId != null, shared,
                hasPreviousPage = backStack.isNotEmpty(),
            )
        ) {
            BackAction.TO_PREVIOUS_PAGE -> {
                val previous = backStack.removeAt(backStack.lastIndex)
                previous()
            }
            BackAction.EXIT_APP -> {
                @Suppress("DEPRECATION")
                super.onBackPressed()
            }
            BackAction.TO_PROFILE_SELECT -> showProfileSelect()
            BackAction.TO_PARENT_HOME,
            BackAction.TO_PARENT_HOME_KEEP_CHILD -> {
                previewChildId = null
                showParentHome()
            }
            BackAction.TO_ROLE_SELECT -> showDeviceHome()
            BackAction.TO_CHILD_HOME -> showChildHome()
            BackAction.CONFIRM_ABANDON_QUIZ -> AlertDialog.Builder(this, R.style.DapulgoDialog)
                .setTitle("그만할까요?")
                .setMessage("지금까지 푼 내용은 임시저장돼요. 나중에 이어서 풀 수 있어요!")
                .setPositiveButton("저장하고 나가기") { _, _ ->
                    saveQuizDraft(); showChildHome()
                }
                .setNegativeButton("계속 풀기", null)
                .show()
        }
    }

    private fun checkForUpdate(manual: Boolean, openNotesOnNoUpdate: Boolean = false) {
        // Immediate feedback: without it a manual tap looks like a
        // no-op while the network check runs (on-device check
        // 2026-12-24: tap_no_change on 업데이트 확인).
        val progress = if (manual) {
            AlertDialog.Builder(this, R.style.DapulgoDialog)
                .setTitle("업데이트 확인 중…")
                .setMessage("최신 버전을 확인하고 있어요. 잠시만 기다려 주세요.")
                .setCancelable(false)
                .show()
        } else {
            null
        }
        AppUpdater.check(this) { result ->
            progress?.dismiss()
            when (result) {
                is AppUpdater.CheckResult.Available -> {
                    val info = result.info
                    AlertDialog.Builder(this, R.style.DapulgoDialog)
                        .setTitle("새 버전이 있어요")
                        .setMessage(
                            "다풀고 ${info.version.versionName} 버전으로 업데이트할 수 있어요. " +
                                "다운로드가 끝나면 설치 화면이 열려요.",
                        )
                        .setPositiveButton("지금 업데이트") { _, _ ->
                            AppUpdater.downloadAndInstall(this, info) { message ->
                                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                            }
                        }
                        .setNegativeButton("나중에", null)
                        .show()
                }
                AppUpdater.CheckResult.UpToDate -> if (manual) {
                    Toast.makeText(
                        this,
                        "이미 최신 버전이에요 (v${AppUpdater.currentVersionName(this)}).",
                        Toast.LENGTH_LONG,
                    ).show()
                    if (openNotesOnNoUpdate) showReleaseNotes()
                }
                is AppUpdater.CheckResult.Failed -> if (manual) {
                    Toast.makeText(
                        this, "업데이트 확인 실패: ${result.message}", Toast.LENGTH_LONG,
                    ).show()
                    // Offline/failed: notes are bundled, so still open.
                    if (openNotesOnNoUpdate) showReleaseNotes()
                }
            }
        }
    }

    override fun onPause() {
        isResumed = false
        stopChildHomeTick()
        stopParentHomeTick()
        deletionProtectionAtPause = deletionProtectionOn()
        // Backgrounding mid-quiz keeps a draft to resume from.
        if (screen == Screen.QUIZ) saveQuizDraft()
        // Pairing watcher is foreground-only (battery): remember the
        // waiting screen's code to re-arm on resume, then drop the
        // Firestore listener (v0.10.36). Nothing is remembered when the
        // watcher was off or the waiting screen is not visible (v0.10.37).
        pairingResumeCode = if (pairingWaitingVisible) pairingWatchCode else null
        stopPairingWatch()
        // Structured log flush point (v0.10.32).
        DiagLog.flush()
        super.onPause()
    }

    /**
     * Every screen render funnels through setContentView, so leaving the
     * child waiting screen drops its pairing-approval listener right
     * here (v0.10.36); waiting screens re-arm after setContentView.
     */
    override fun setContentView(view: View) {
        stopChildHomeTick()
        stopParentHomeTick()
        stopPairingWatch()
        // Every screen change leaves the waiting screen as well: drop its
        // resume code and visibility flag so onResume cannot re-arm the
        // watcher on another screen (v0.10.37 MEDIUM 2).
        pairingWaitingVisible = false
        pairingResumeCode = null
        pairingStatusView = null
        super.setContentView(view)
    }

    override fun onDestroy() {
        parentRequestListener?.remove(); parentRequestListener = null
        parentLocationListeners.values.forEach { it?.remove() }
        parentLocationListeners.clear()
        parentPlacesListener?.remove(); parentPlacesListener = null
        childRequestListener?.remove(); childRequestListener = null
        ringListener?.remove(); ringListener = null
        ringDialog?.dismiss(); ringDialog = null
        stopPairingWatch()
        tts?.stop()
        tts?.shutdown()
        AppUpdater.cancelPendingReceiver()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    // ---------- screens ----------


    private fun previewBanner(layout: LinearLayout) {
        val id = previewChildId ?: return
        val child = familyAdmin().child(id) ?: return
        val bar = slimBanner(COLOR_ACCENT_BG)
        bar.addView(
            text(
                "미리보기 중 (${child.name})",
                14f, COLOR_ACCENT_INK, bold = true,
            ).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) },
        )
        bar.addView(
            textButton("부모 화면으로 ›") {
                previewChildId = null; showParentHome()
            },
        )
        layout.addView(bar)
    }
    /** First-run only: fix this device as a parent or a child device. */
    private fun showDeviceSetup() {
        RemainingTimeNotification.cancel(this)
        screen = Screen.ROLE_SELECT
        stopSpeaking(); onHome = true; previewChildId = null
        val layout = screenLayout()
        layout.addView(mascot(R.drawable.mascot_default, COLOR_PINK_BG, sizeDp = 140))
        layout.addView(text("다풀고", 36f, COLOR_INK, bold = true, center = true))
        layout.addView(
            text(
                "처음 오셨네요! 이 기기는 누구 기기예요?\n한 번 정하면 이 기기는 계속 그 화면으로 열려요.",
                17f, COLOR_MUTED, center = true,
            ).withBottomMargin(24),
        )
        layout.addView(primaryButton(" 아이에요") {
            setDeviceRole(ROLE_CHILD)
            parentSessionOnChildDevice = false
            showChildOnboarding()
        }.withBottomMargin(12))
        layout.addView(secondaryButton(" 부모에요") {
            setDeviceRole(ROLE_PARENT)
            parentSessionOnChildDevice = false
            showParentOnboarding()
        }.withBottomMargin(12))
        layout.addView(
            text(
                "잘못 골라도 부모님 설정(PIN 확인)에서 기기 역할을 바꿀 수 있어요.",
                14f, COLOR_MUTED, center = true,
            ).withBottomMargin(12),
        )
        layout.addView(text("버전 ${AppUpdater.currentVersionName(this)}", 14f, COLOR_MUTED, center = true))
        setContentView(screenWithBottom(layout, null))
    }

    /** Untouched sample state (nothing saved yet) starts onboarding
     * from a truly empty family, so no sample child survives. A
     * child-side profile that was never pairing-approved (older
     * versions created one on the child device) is likewise dropped
     * instead of leaking into the parent's first family: a profile
     * exists only once pairing approval creates/selects it, or the
     * parent adds a child after family registration. Established
     * installs (paired device or family link) keep their children. */
    private fun onboardingBaseState(): FamilyAdminState {
        if (prefs().getString(KEY_FAMILY_ADMIN, null) == null) {
            return FamilyAdminState()
        }
        val state = familyAdmin()
        val established = FamilyAuth.pairedDeviceId(this) != null ||
            FirebaseSync.familyId(this) != null
        if (established) return state
        val orphanChildSide = childProfileRegistered() ||
            prefs().getString(KEY_ONBOARDING_CHILD_ID, null) != null
        val sampleOnly = state.children.isNotEmpty() &&
            state.children.all { it.id in FamilyAdminState.SAMPLE_CHILD_IDS }
        return if (orphanChildSide || sampleOnly) {
            state.copy(children = emptyList(), devices = emptyList())
        } else {
            state
        }
    }

    /**
     * Child onboarding: pairing request first, always. There is no
     * standalone profile creation on the child device (user rule
     * 2026-12-23): the profile is decided on the parent device at
     * approval time (create, or pick an existing child) and arrives
     * with the approval. If pairing never completes, no profile is
     * left behind on this device either.
     */
    private fun showChildOnboarding() {
        screen = Screen.ROLE_SELECT
        stopSpeaking(); onHome = true; previewChildId = null
        prefs().edit().putString(KEY_ONBOARDING_STEP, STEP_CHILD_PROFILE).apply()
        val layout = screenLayout()
        layout.addView(text("아이 기기 설정", 26f, COLOR_INK, bold = true).withBottomMargin(6))
        layout.addView(
            text(
                "먼저 부모 기기와 페어링해 주세요. 프로필은 부모님이 승인할 때 " +
                    "만들거나 골라서 이 기기로 보내줘요. 페어링이 안 되면 " +
                    "프로필도 남지 않아요.",
                14f, COLOR_MUTED,
            ).withBottomMargin(14),
        )
        val notice = pairingNotice
        pairingNotice = null
        if (notice != null) {
            val noticeCard = card(fill = COLOR_ACCENT_BG, stroke = COLOR_ACCENT_BORDER)
            noticeCard.addView(text(notice, 14f, COLOR_ACCENT_INK, bold = true))
            layout.addView(noticeCard)
        }
        val pairCard = card()
        var watchStatusText: TextView? = null
        pairCard.addView(text("부모 기기 페어링 (자녀 기기 등록)", 18f, COLOR_INK, bold = true))
        val paired = FamilyAuth.pairedDeviceId(this)
        val familyId = FirebaseSync.familyId(this)
        val pending = FamilyAuth.pendingPairingCode(this)
        val showsPending = pending != null && FirebaseSync.isConfigured(this) &&
            !(paired != null && familyId != null)
        when {
            !FirebaseSync.isConfigured(this) ->
                pairCard.addView(
                    text("이 빌드에는 Firebase 설정이 없어요.", 15f, COLOR_MUTED)
                        .withBottomMargin(8),
                )
            paired != null && familyId != null ->
                pairCard.addView(
                    text(" 부모 기기와 연결됐어요.", 16f, COLOR_MINT, bold = true)
                        .withBottomMargin(8),
                )
            else -> {
                if (pending != null) {
                    pairCard.addView(
                        text("부모님 앱에 이 코드를 입력해 달라고 하세요", 15f, COLOR_MUTED, center = true),
                    )
                    pairCard.addView(
                        text(pending, 44f, COLOR_PRIMARY, bold = true, center = true)
                            .withBottomMargin(6),
                    )
                    // v0.10.36: the approval arrives over Firestore while
                    // this screen is visible — no confirm tap needed.
                    // v0.10.37: the line is kept as the status view so a
                    // listener error / expired code updates it in place.
                    watchStatusText = text(
                        "부모님이 승인하면 저절로 다음으로 넘어가요.",
                        14f, COLOR_MINT, bold = true, center = true,
                    ).also { pairCard.addView(it.withBottomMargin(6)) }
                    pairCard.addView(textButton("지금 확인") {
                        FamilyAuth.checkPairing(this) { status ->
                            if (status.approved) {
                                finishChildPairing(status)
                            } else {
                                Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
                                showChildOnboarding()
                            }
                        }
                    }.withBottomMargin(8))
                }
                val deviceNameInput = labeledInput(
                    pairCard, "이 기기 이름", "자녀 기기",
                    numeric = false, last = true,
                )
                pairCard.addView(secondaryButton(
                    if (pending == null) "페어링 코드 받기" else "새 코드 받기",
                ) {
                FamilyAuth.createPairingRequest(
                this, deviceNameInput.text.toString().trim().ifBlank { "자녀 기기" },
                    ) { status ->
                        Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
                        showChildOnboarding()
                    }
                })
            }
        }
        layout.addView(pairCard)
        if (paired != null && familyId != null) {
            layout.addView(primaryButton("다음: 기본 설명") {
                showOnboardingGuide(child = true)
            }.withBottomMargin(8))
        }
        layout.addView(textButton("← 처음으로") { showDeviceSetup() })
        setContentView(screenWithBottom(layout, null))
        // Foreground-only: finish by itself as soon as the parent approves.
        pairingStatusView = watchStatusText
        if (showsPending) {
            pairingWaitingVisible = startPairingWatch(pending!!)
        }
    }

    /** Parent onboarding step 1: Google 로그인. */
    private fun showParentOnboarding() {
        screen = Screen.ROLE_SELECT
        stopSpeaking(); onHome = true; previewChildId = null
        prefs().edit().putString(KEY_ONBOARDING_STEP, STEP_PARENT_LOGIN).apply()
        val layout = screenLayout()
        layout.addView(mascot(R.drawable.mascot_default, COLOR_PINK_BG, sizeDp = 120))
        layout.addView(text("부모 기기 설정", 26f, COLOR_INK, bold = true, center = true))
        layout.addView(
            text(
                "1. 구글 로그인 → 2. 가족 등록 → 3. 기본 설명 → 부모 홈\n" +
                    "로그인하면 가족을 만들고 자녀 기기를 승인할 수 있어요.",
                15f, COLOR_MUTED, center = true,
            ).withBottomMargin(20),
        )
        if (FamilyAuth.isParentSignedIn(this)) {
            layout.addView(
                text(
                    " 로그인됨" +
                        (FamilyAuth.parentDisplayName(this)?.let { " · $it" } ?: ""),
                    16f, COLOR_MINT, bold = true, center = true,
                ).withBottomMargin(12),
            )
            layout.addView(primaryButton("다음: 가족 등록") {
                showParentFamilyRegister()
            }.withBottomMargin(8))
            // Resetting to the first step keeps the Google session, so
            // switching accounts needs an explicit logout here too
            // (2026-12-24 user request), not only in 공통 설정.
            layout.addView(secondaryButton("다른 구글 계정으로 바꾸기 (로그아웃)") {
                confirmParentLogout { showParentOnboarding() }
            }.withBottomMargin(8))
        } else {
            layout.addView(primaryButton("부모 Google 로그인") {
                FamilyAuth.signInParent(this) { result ->
                    if (!result.ok) {
                        Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    } else {
                        showParentFamilyRegister()
                    }
                }
            }.withBottomMargin(8))
            if (!FirebaseSync.isConfigured(this)) {
                layout.addView(
                    text(
                        "이 빌드에는 Firebase 설정이 없어 로그인이 안 돼요. " +
                            "가족 등록만 먼저 해 둘 수 있어요.",
                        14f, COLOR_MUTED, center = true,
                    ).withBottomMargin(8),
                )
                layout.addView(secondaryButton("로그인 없이 가족 등록으로") {
                    showParentFamilyRegister()
                }.withBottomMargin(8))
            }
        }
        layout.addView(textButton("← 처음으로") { showDeviceSetup() })
        setContentView(screenWithBottom(layout, null))
    }

    /** Parent onboarding step 2: 가족 등록 + 아빠에요/엄마에요 + PIN. */
    private fun showParentFamilyRegister() {
        screen = Screen.ROLE_SELECT
        stopSpeaking(); onHome = true; previewChildId = null
        prefs().edit().putString(KEY_ONBOARDING_STEP, STEP_PARENT_FAMILY).apply()
        val layout = screenLayout()
        layout.addView(text("가족 등록", 26f, COLOR_INK, bold = true).withBottomMargin(14))
        val base = onboardingBaseState()
        val form = card()
        val familyInput = labeledInput(
            form, "우리 가족 이름", base.familyName, numeric = false, last = true,
        )
        layout.addView(form)
        layout.addView(sectionLabel("나는 누구예요?"))
        var parentKind = prefs().getString(KEY_PARENT_KIND, null)
        val kindRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val kindButtons = mutableMapOf<String, Button>()
        fun renderKind() {
            for ((kind, button) in kindButtons) {
                val selected = kind == parentKind
                button.setTextColor(if (selected) Color.WHITE else COLOR_PRIMARY)
                button.background = ripple(
                    if (selected) COLOR_PRIMARY else COLOR_SELECTED_BG, null, 14,
                )
            }
        }
        for ((index, kind) in listOf("아빠", "엄마").withIndex()) {
            if (index > 0) kindRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(8), 1)
            })
            val button = secondaryButton("${kind}에요") {
                parentKind = kind
                prefs().edit().putString(KEY_PARENT_KIND, kind).apply()
                renderKind()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f) }
            kindButtons[kind] = button
            kindRow.addView(button)
        }
        renderKind()
        layout.addView(kindRow.withBottomMargin(14))
        val pinSet = ParentPinGate.isPinSet(this)
        layout.addView(
            text(
                if (pinSet) "내 PIN이 설정돼 있어요. 엄마·아빠 각자 자기 PIN을 정하고, 자녀 기기에서는 어느 부모 PIN으로든 열려요."
                else "내 PIN 6자리를 정해 주세요. 엄마·아빠 각자 자기 PIN을 정하고, 자녀 기기에서는 어느 부모 PIN으로든 열려요.",
                14f, COLOR_MUTED,
            ).withBottomMargin(8),
        )
        layout.addView(secondaryButton(if (pinSet) "내 PIN 다시 설정" else "내 PIN 설정하기") {
            if (pinSet) changePinDialog()
            else parentGate { showParentFamilyRegister() }
        }.withBottomMargin(14))
        layout.addView(primaryButton("가족 등록하고 다음으로") {
            val kind = parentKind
            if (kind == null) {
                Toast.makeText(this, "아빠에요/엄마에요 중 하나를 골라 주세요.", Toast.LENGTH_LONG).show()
                return@primaryButton
            }
            if (!ParentPinGate.isPinSet(this)) {
                Toast.makeText(this, "내 PIN을 먼저 설정해 주세요.", Toast.LENGTH_LONG).show()
                return@primaryButton
            }
            val updated = onboardingBaseState().copy(
                familyName = familyInput.text.toString().trim()
                    .ifBlank { "우리 가족" }.take(20),
                parentName = kind,
            )
            saveFamilyAdmin(updated)
            if (FamilyAuth.isParentSignedIn(this)) {
                FamilyAuth.ensureFamily(this, updated.familyName, updated.children) { fam ->
                    Toast.makeText(this, fam.message, Toast.LENGTH_LONG).show()
                    showOnboardingGuide(child = false)
                }
            } else {
                showOnboardingGuide(child = false)
            }
        }.withBottomMargin(8))
        // Co-parent join (2026-12-24): a spouse whose family already
        // exists must NOT create a second family here. They request
        // to join with a P- code and an existing parent approves it
        // in 공통 설정. Initial implementation; real spouse testing
        // waits for stabilization.
        layout.addView(sectionLabel("이미 가족이 있어요"))
        val pendingJoin = FamilyAuth.pendingParentJoinCode(this)
        if (pendingJoin != null) {
            val joinCard = card()
            joinCard.addView(
                text("기존 가족 구성원에게 이 코드를 알려 주세요", 15f, COLOR_MUTED, center = true),
            )
            joinCard.addView(
                text(pendingJoin, 36f, COLOR_PRIMARY, bold = true, center = true)
                    .withBottomMargin(10),
            )
            joinCard.addView(primaryButton("승인 확인") {
                val kind = parentKind
                if (kind == null || !ParentPinGate.isPinSet(this)) {
                    Toast.makeText(
                        this, "아빠에요/엄마에요와 내 PIN을 먼저 정해 주세요.",
                        Toast.LENGTH_LONG,
                    ).show()
                    return@primaryButton
                }
                saveFamilyAdmin(onboardingBaseState().copy(parentName = kind))
                FamilyAuth.checkParentJoin(this) { status ->
                    Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
                    if (status.approved) {
                        showOnboardingGuide(child = false)
                    } else {
                        showParentFamilyRegister()
                    }
                }
            }.withBottomMargin(8))
            joinCard.addView(secondaryButton("새 코드 받기") {
                FamilyAuth.createParentJoinRequest(this) { status ->
                    Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
                    showParentFamilyRegister()
                }
            })
            layout.addView(joinCard)
        } else {
            layout.addView(secondaryButton("가족에 가입 요청하기 (배우자)") {
                val kind = parentKind
                if (kind == null) {
                    Toast.makeText(this, "아빠에요/엄마에요 중 하나를 골라 주세요.", Toast.LENGTH_LONG).show()
                    return@secondaryButton
                }
                if (!ParentPinGate.isPinSet(this)) {
                    Toast.makeText(this, "내 PIN을 먼저 설정해 주세요.", Toast.LENGTH_LONG).show()
                    return@secondaryButton
                }
                if (!FamilyAuth.isParentSignedIn(this)) {
                    Toast.makeText(this, "먼저 부모 Google 로그인이 필요해요.", Toast.LENGTH_LONG).show()
                    return@secondaryButton
                }
                saveFamilyAdmin(onboardingBaseState().copy(parentName = kind))
                FamilyAuth.createParentJoinRequest(this) { status ->
                    Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
                    showParentFamilyRegister()
                }
            }.withBottomMargin(8))
            layout.addView(
                text(
                    "배우자가 이미 가족을 만들었다면 새 가족을 만들지 말고 " +
                        "가입 요청 코드를 받아 기존 구성원에게 승인을 부탁하세요.",
                    14f, COLOR_MUTED,
                ).withBottomMargin(8),
            )
        }
        layout.addView(textButton("← 처음으로") { showDeviceSetup() })
        setContentView(screenWithBottom(layout, null))
    }

    /**
     * One-page 기본 설명 + 필요한 권한 (user flow). Child also turns
     * on 삭제 방지 here; parent gets needed permissions but no
     * deletion protection (2026-12-23 correction).
     */
    private fun showOnboardingGuide(child: Boolean) {
        screen = Screen.ROLE_SELECT
        stopSpeaking(); onHome = true; previewChildId = null
        prefs().edit().putString(
            KEY_ONBOARDING_STEP, if (child) STEP_CHILD_GUIDE else STEP_PARENT_GUIDE,
        ).apply()
        val layout = screenLayout()
        layout.addView(mascot(R.drawable.mascot_default, COLOR_PINK_BG, sizeDp = 110))
        layout.addView(
            text("다풀고 기본 설명", 26f, COLOR_INK, bold = true, center = true)
                .withBottomMargin(12),
        )
        val guide = card()
        val lines = if (child) {
            listOf(
                " 문제를 풀면 놀 수 있는 시간이 늘어나요.",
                "⏰ 시간이 다 되면 잠금 화면이 나와요. 문제를 더 풀거나 부모님께 메시지로 부탁할 수 있어요.",
                " 부모님께 보낸 메시지는 부모님 앱에 알림으로 가고, 답장이나 보너스 시간이 올 수 있어요.",
                " 부모님 설정은 부모님 PIN을 눌러야 열려요.",
            )
        } else {
            listOf(
                " 자녀가 문제를 풀면 놀 수 있는 시간이 늘어나요. 기본 시간·보상은 부모 홈에서 정해요.",
                " 자녀가 시간 요청 메시지를 보내면 이 앱에 알림이 와요. 바로 답장하거나 보너스 버튼으로 시간을 줄 수 있어요.",
                " 자녀 기기는 부모 홈의 자녀 카드에서 페어링 코드로 연결해요.",
                " 자녀 기기의 부모 설정은 PIN을 눌러야 열려요.",
            )
        }
        for (line in lines) {
            guide.addView(text(line, 15f, COLOR_INK).withBottomMargin(10))
        }
        layout.addView(guide)
        layout.addView(sectionLabel("필요한 권한 켜기"))
        val permCard = card()
        permCard.addView(
            text(
                if (child) {
                    "알림은 부모님 답장·보너스를 받는 데, 잠금 권한은 시간이 " +
                        "다 됐을 때 잠그는 데 필요해요."
                } else {
                    "알림은 자녀 메시지 요청을 바로 받는 데 필요해요."
                },
                14f, COLOR_MUTED,
            ).withBottomMargin(10),
        )
        permCard.addView(secondaryButton(" 알림 허용하기") {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4106,
                )
            } else {
                Toast.makeText(this, "이 기기에서는 따로 허용할 필요가 없어요.", Toast.LENGTH_SHORT).show()
            }
        }.withBottomMargin(8))
        if (child) {
            permCard.addView(secondaryButton(" 잠금·사용 시간 권한 켜기") {
                startActivity(Intent(this, GuardSettingsActivity::class.java))
            }.withBottomMargin(8))
        } else {
            permCard.addView(secondaryButton("⬇ 앱 업데이트 설치 허용하기") {
                runCatching {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName"),
                        ),
                    )
                }.onFailure {
                    Toast.makeText(this, "설정 화면을 열지 못했어요.", Toast.LENGTH_LONG).show()
                }
            }.withBottomMargin(8))
        }
        layout.addView(permCard)
        if (child) {
            layout.addView(deletionProtectionCard(childDevice = true))
        }
        layout.addView(primaryButton("다음") {
            // #196: a paired child device finishes onboarding only
            // with the watchdog permission on.
            if (child && childPermissionBlocked()) {
                Toast.makeText(
                    this,
                    "잠금·사용 시간 권한을 먼저 켜 주세요. 켜기 전에는 " +
                        "자녀 화면으로 들어갈 수 없어요.",
                    Toast.LENGTH_LONG,
                ).show()
                return@primaryButton
            }
            finishOnboarding()
            if (child) {
                if (thisDeviceShared() && familyAdmin().children.size > 1) {
                    showProfileSelect()
                } else {
                    showChildHome()
                }
            } else {
                ensureParentRequestListener()
                showParentHome()
            }
        }.withBottomMargin(8))
        layout.addView(textButton("← 처음으로") { showDeviceSetup() })
        setContentView(screenWithBottom(layout, null))
    }

    /** Pretty PIN pad (v0.10.6): dots + in-dialog keypad, no system
     * keyboard. onComplete returns true to dismiss, false to clear. */
    private fun showPinPad(title: String, onComplete: (String) -> Boolean) {
        var pin = ""
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BG)
            // Extra bottom padding + no clipping: the last keypad row's
            // elevation shadow was cut off at the dialog edge (v0.10.13).
            setPadding(dp(24), dp(20), dp(24), dp(32))
            clipChildren = false
            clipToPadding = false
        }
        root.addView(mascot(R.drawable.mascot_default, COLOR_PINK_BG, sizeDp = 72))
        root.addView(text(title, 22f, COLOR_INK, bold = true, center = true))
        root.addView(text("PIN 6자리를 눌러 주세요", 14f, COLOR_MUTED, center = true).withBottomMargin(16))
        val dots = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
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
                    setColor(if (i < pin.length) COLOR_PRIMARY else COLOR_TRACK)
                }
            }
        }
        renderDots()
        root.addView(dots.withBottomMargin(18))
        lateinit var dialog: AlertDialog
        fun press(key: String) {
            when {
                key == "⌫" -> pin = pin.dropLast(1)
                key == "취소" -> { dialog.dismiss(); return }
                pin.length < 6 -> pin += key
            }
            renderDots()
            if (pin.length == 6) {
                if (onComplete(pin)) dialog.dismiss()
                else { pin = ""; renderDots() }
            }
        }
        val rows = listOf(
            listOf("1", "2", "3"), listOf("4", "5", "6"),
            listOf("7", "8", "9"), listOf("취소", "0", "⌫"),
        )
        for (rowKeys in rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                // Fixed row height: WRAP_CONTENT rows inside an
                // AlertDialog custom view were clipped after row 1
                // on device (v0.10.6 screenshot), hiding 4-9/0.
                // clipChildren=false so key elevation shadows are not
                // cut by the row bounds (v0.10.13).
                clipChildren = false
                clipToPadding = false
                layoutParams = LinearLayout.LayoutParams(-1, dp(58)).apply { bottomMargin = dp(12) }
            }
            for ((index, key) in rowKeys.withIndex()) {
                if (index > 0) row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(10), dp(58))
                })
                row.addView(TextView(this).apply {
                    text = key
                    textSize = if (key == "취소") 16f else 26f
                    setTextColor(when (key) {
                        "취소" -> COLOR_MUTED; "⌫" -> COLOR_PRIMARY_DARK; else -> COLOR_INK
                    })
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = ripple(
                        if (key == "취소") COLOR_BG else COLOR_CARD,
                        if (key == "취소") null else COLOR_BORDER, 20,
                    )
                    elevation = dp(2).toFloat()
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f)
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        press(key)
                    }
                })
            }
            root.addView(row)
        }
        dialog = showSizedDialog(root)
    }

    /**
     * AlertDialog with a custom view clipped the PIN keypad after the
     * first row on device (v0.10.6): wrap in a ScrollView and size the
     * window to content (92% width, WRAP height) so every row shows.
     */
    private fun showSizedDialog(root: LinearLayout): AlertDialog {
        val dialog = AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setView(ScrollView(this).apply {
                clipChildren = false
                clipToPadding = false
                addView(root)
            })
            .create()
        dialog.window?.setBackgroundDrawable(rounded(COLOR_BG, null, 28))
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).toInt(),
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        return dialog
    }

    /**
     * #198 PIN gate: any parent's PIN unlocks, and the outcome names
     * which parent it was (actor for bonus/penalty history). With no
     * PIN at all the pad sets one: signed-in parents get their own
     * synced record; on a child device (or before sign-in) a
     * local-only record is kept until parents set theirs.
     */
    private fun parentGate(onSuccess: () -> Unit) {
        val delay = ParentPinGate.delayRemainingMs(this)
        if (delay > 0L) {
            Toast.makeText(this, "잠시 뒤 다시 시도해 주세요.", Toast.LENGTH_LONG).show(); return
        }
        val pinSet = ParentPinGate.isPinSet(this)
        showPinPad(if (!pinSet) "내 PIN 설정" else "부모님 확인이 필요해요") { pin ->
            if (!pinSet) {
                setOwnPin(pin)
                onSuccess(); true
            } else {
                val outcome = ParentPinGate.verify(this, pin)
                if (outcome.result == ParentUnlockPolicy.Result.UNLOCKED) {
                    if (outcome.actorName.isNotBlank()) {
                        Toast.makeText(
                            this, "${outcome.actorName} 확인됐어요.",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    onSuccess(); true
                } else {
                    Toast.makeText(this, outcome.message, Toast.LENGTH_LONG).show()
                    false
                }
            }
        }
    }

    /** Set/replace my own PIN record and publish it when possible. */
    private fun setOwnPin(pin: String) {
        val uid = FamilyAuth.parentUid(this)
        val record = ParentPinCrypto.newRecord(
            pin = pin,
            actorUid = uid ?: ParentPinRecord.LOCAL_ACTOR_UID,
            actorName = if (uid != null) currentActor().second else "부모님",
            nowMs = System.currentTimeMillis(),
        )
        ParentPinGate.saveRecord(this, record)
        if (uid != null) {
            prefs().edit().remove(KEY_PIN_PUBLISHED_MS).apply()
            syncOwnParentPin()
        }
    }
    private fun showProfileSelect() {
        screen = Screen.PROFILE_SELECT
        onHome = false
        val layout = screenLayout()
        layout.addView(text("누구인가요?", 28f, COLOR_INK, bold = true).withBottomMargin(16))
        val pairedIds = pairedChildIdsOnChildDevice()
        val selectable = familyAdmin().children.filter {
            pairedIds.isEmpty() || it.id in pairedIds
        }
        for (child in selectable) {
            layout.addView(primaryButton("● ${child.name} · ${child.gradeLabel}") {
                activeChildId = child.id; showChildHome()
                // W01 must reflect the picked profile immediately.
                WidgetUpdater.refreshAll(this)
            }.withBottomMargin(12))
        }
        setContentView(screenWithBottom(layout, null))
    }
    private fun stopChildHomeTick() {
        childHomeTick?.let { mainHandler.removeCallbacks(it) }
        childHomeTick = null
        childHomeRemainingView = null
    }

    private fun stopParentHomeTick() {
        parentHomeTick?.let { mainHandler.removeCallbacks(it) }
        parentHomeTick = null
    }

    /**
     * #195: while the parent home is visible, sync every 30s so a
     * child device's 1-minute usage deltas (uploaded immediately by
     * LockGuardService after each drawDelta) show up as deducted
     * remaining time without leaving and re-entering the screen.
     * autoSyncNow rerenders the parent home only when data changed.
     */
    private fun startParentHomeTick() {
        stopParentHomeTick()
        val tick = object : Runnable {
            override fun run() {
                if (screen != Screen.PARENT_HOME) return
                autoSyncNow("parent-home-periodic")
                mainHandler.postDelayed(this, 30_000L)
            }
        }
        parentHomeTick = tick
        mainHandler.postDelayed(tick, 30_000L)
    }

    /**
     * #198 actor for bonus/penalty history: on a parent device the
     * signed-in parent; on a child device the parent whose PIN
     * unlocked this session. Blank uid = local/legacy PIN, name only.
     */
    private fun currentActor(): Pair<String, String> {
        val uid = FamilyAuth.parentUid(this)
        if (uid != null) {
            val kind = prefs().getString(KEY_PARENT_KIND, null)
            val name = kind ?: familyAdmin().parentName
            return uid to name
        }
        val (lastUid, lastName) = ParentPinGate.lastActor(this)
        return lastUid to lastName.ifBlank { familyAdmin().parentName }
    }

    /**
     * #198: publish my PIN record if it changed since the last
     * publish, relabelling a local-only record (set before Google
     * sign-in) with my real uid first. Runs inside autoSyncNow;
     * failures retry on the next sync because the marker only moves
     * on success.
     */
    private fun syncOwnParentPin() {
        val uid = FamilyAuth.parentUid(this) ?: return
        if (FirebaseSync.familyId(this) == null) return
        var record = ParentPinGate.ownRecord(this, uid)
        if (record == null) {
            val local = ParentPinGate.records(this)
                .firstOrNull { it.isLocalOnly } ?: return
            record = local.copy(
                actorUid = uid,
                actorName = currentActor().second,
            )
            ParentPinGate.saveRecord(this, record)
            ParentPinGate.removeRecord(
                this, ParentPinRecord.LOCAL_ACTOR_UID,
            )
        }
        if (prefs().getLong(KEY_PIN_PUBLISHED_MS, 0L) == record.updatedAtMs) {
            return
        }
        FamilyAuth.publishParentPin(this, record) { result ->
            if (result.ok) {
                prefs().edit()
                    .putLong(KEY_PIN_PUBLISHED_MS, record.updatedAtMs)
                    .apply()
            }
        }
    }

    /**
     * 1s hero refresh while the child home is visible (v0.10.39),
     * plus #181: a 30s periodic sync so a parent penalty/bonus
     * lands on the open child home without re-entering it, and a
     * full rerender when the pools (or today's penalty) changed so
     * the breakdown tiles and 벌점 line move with the hero number.
     */
    private fun startChildHomeTick(childId: String, deviceId: String) {
        val view = childHomeRemainingView
        stopChildHomeTick()
        childHomeRemainingView = view
        var ticks = 0
        var lastElapsedMs = android.os.SystemClock.elapsedRealtime()
        val tick = object : Runnable {
            override fun run() {
                val view = childHomeRemainingView ?: return
                if (screen != Screen.CHILD_HOME) return
                ticks += 1
                // v0.10.48 (user 2026-12-25): time on the child home
                // itself counts too. LockGuardService never meters
                // our own package (quiz/settings stay free), so the
                // home tick charges the shared meter remainder per
                // second and flushes 60s deltas like the guard does.
                // The tick only runs while this screen is foreground
                // (onPause/setContentView stop it).
                val nowElapsedMs = android.os.SystemClock.elapsedRealtime()
                val elapsedSec =
                    ((nowElapsedMs - lastElapsedMs) / 1000L).toInt()
                        .coerceIn(0, 5)
                lastElapsedMs = nowElapsedMs
                if (elapsedSec > 0 && previewChildId == null &&
                    FamilyAuth.pairedDeviceId(this@MainActivity) != null &&
                    !GuardState.isLocked(this@MainActivity)
                ) {
                    chargeChildHomeSeconds(elapsedSec)
                }
                if (ticks % 30 == 0 && previewChildId == null) {
                    autoSyncNow("child-home-periodic")
                }
                val snap = UsageMeter.snapshot(this@MainActivity)
                val signature = childHomeSignatureOf(snap, childId)
                if (signature != childHomeSignature) {
                    // Pools moved under the open home (penalty, bonus,
                    // settlement): redraw everything, not just hero.
                    showChildHome()
                    return
                }
                view.text = childRemainingLabel(
                    UsageMeter.displayRemainingSec(
                        snap, childId, deviceId,
                        GuardState.meterRemainderSec(this@MainActivity),
                    ),
                )
                mainHandler.postDelayed(this, 1_000L)
            }
        }
        childHomeTick = tick
        mainHandler.postDelayed(tick, 1_000L)
    }

    /**
     * v0.10.48: charge seconds spent on the child home through the
     * same remainder/delta path LockGuardService uses for other
     * apps, so hero, shade notification, 오늘 사용 and the parent
     * screen all move together. Flushes each full 60s (and the
     * exact remainder at zero so the lock engages on time).
     */
    private fun chargeChildHomeSeconds(elapsedSec: Int) {
        var remainder = GuardState.meterRemainderSec(this) + elapsedSec
        val today = todayKey()
        while (remainder > 0) {
            val snap = UsageMeter.snapshot(this)
            val profile = ActiveProfileResolver.resolve(this) ?: break
            val usable = snap.wallet.usableRemainingSec(
                childId = profile.childId,
                deviceId = profile.deviceId,
                rewardBalanceMinutes =
                    snap.ledger.balanceMinutes(profile.childId),
                deviceCommonUsable = UsageMeter.deviceCommonUsable(
                    snap, profile.childId, profile.deviceId,
                ),
            )
            val flush = remainder >= UsageMeter.config.deltaSec ||
                usable in 1..remainder
            if (!flush) break
            val chargeSec = minOf(remainder, UsageMeter.config.deltaSec)
            val nowMs = System.currentTimeMillis()
            val remaining = UsageMeter.drawDelta(
                context = this,
                pkg = packageName,
                windowStartMs = nowMs - chargeSec * 1000L,
                windowEndMs = nowMs,
                seconds = chargeSec,
            ) ?: break
            FirebaseSync.uploadPendingNow(this)
            remainder -= chargeSec
            GuardState.setMeterRemainderSec(this, remainder, today)
            WidgetUpdater.refreshAll(this)
            if (LockReconciler.reconcile(this)) {
                GuardState.setMeterRemainderSec(this, 0, today)
                remainder = 0
                break
            }
            if (remaining <= 0) break
        }
        GuardState.setMeterRemainderSec(this, remainder, today)
        RemainingTimeNotification.refresh(this)
    }

    private fun childHomeSignatureOf(
        snap: UsageMeter.Snapshot,
        childId: String,
    ): String {
        val breakdown = snap.wallet.childTimeBreakdown(
            childId, snap.ledger.balanceMinutes(childId),
        )
        return listOf(
            breakdown.baseSec, breakdown.bonusSec, breakdown.carriedSec,
            snap.ledger.penaltySecOn(childId, todayKey()),
        ).joinToString("|")
    }

    /** #196: paired child device without the accessibility watchdog. */
    private fun childPermissionBlocked(): Boolean =
        ChildPermissionGate.decide(
            isChildDevice = isChildDevice(),
            paired = FamilyAuth.pairedDeviceId(this) != null,
            accessibilityOn = guardAccessibilityOn(),
            preview = previewChildId != null,
        ) == ChildPermissionGate.Decision.BLOCK_ACCESSIBILITY_OFF

    /**
     * #196 gate screen: the child home (and quiz entry) stays closed
     * until the accessibility watchdog is on, because without it
     * usage is never metered and the lock never engages. The only
     * ways forward are the PIN-gated parent paths: turn the
     * permission on, or open parent settings. Returning from system
     * settings rerenders via onResume (screen stays CHILD_HOME), so
     * the gate lifts by itself once the permission is on.
     */
    private fun showChildPermissionGate() {
        backStack.clear()
        navTab = "home"
        screen = Screen.CHILD_HOME
        stopSpeaking(); onHome = true
        if (previewChildId == null) autoSyncNow("child-permission-gate")
        val layout = screenLayout()
        layout.addView(mascot(R.drawable.mascot_default, COLOR_PINK_BG, sizeDp = 120))
        layout.addView(
            text(
                "부모님 확인이 필요해요", 26f, COLOR_INK,
                bold = true, center = true,
            ).withBottomMargin(10),
        )
        val gateCard = card()
        gateCard.addView(
            text(
                "⚠️ 시간 차감·잠금 권한(접근성)이 꺼져 있어요",
                17f, COLOR_DANGER, bold = true,
            ).withBottomMargin(8),
        )
        gateCard.addView(
            text(
                "이 권한이 꺼져 있으면 다른 앱을 써도 시간이 줄지 않고 " +
                    "잠금도 걸리지 않아요. 그래서 권한을 켜기 전에는 " +
                    "자녀 화면으로 들어갈 수 없어요.\n\n" +
                    "부모님이 PIN을 눌러 권한을 켜 주세요.",
                15f, COLOR_MUTED,
            ).withBottomMargin(12),
        )
        gateCard.addView(primaryButton("부모님 확인 후 권한 켜기") {
            parentGate {
                startActivity(Intent(this, GuardSettingsActivity::class.java))
            }
        }.withBottomMargin(8))
        gateCard.addView(secondaryButton("부모님 설정 열기") {
            parentGate {
                parentSessionOnChildDevice = true
                showParentHome()
            }
        }.withBottomMargin(8))
        gateCard.addView(secondaryButton("다시 확인") { showChildHome() })
        layout.addView(gateCard)
        setContentView(screenWithBottom(layout, null))
    }

    private fun showChildHome() {
        // #196: no home entry until the watchdog permission is on.
        if (childPermissionBlocked()) {
            showChildPermissionGate()
            return
        }
        backStack.clear()
        navTab = "home"
        screen = Screen.CHILD_HOME
        stopSpeaking(); onHome = true
        // Entering the child home is a sync point (v0.10.34,
        // throttled inside): a parent bonus granted while this app
        // stayed open must land without a force-stop/reopen.
        if (previewChildId == null) autoSyncNow("child-home")
        val child = activeChild(); val device = activeDevice()
        // Metering charges this profile; preview never sets it, and
        // the no-device placeholder must never be charged.
        if (previewChildId == null) {
            if (device.id == FamilyAdminState.NO_DEVICE.id) {
                if (FamilyAuth.pairedDeviceId(this) == null) {
                    GuardState.clearActiveProfile(this)
                } else {
                    // #4 P0-4: never clear a paired profile into fail-open.
                    // Heal the local device record from the parent's
                    // registry; if the profile still cannot be resolved
                    // the reconciler locks fail-closed with a reason.
                    ensureLocalPairedDevice()
                    ActiveProfileResolver.resolve(this)
                }
            } else {
                GuardState.setActiveProfile(
                    this, child.id, FamilyAuth.pairedDeviceId(this) ?: device.id,
                )
            }
            // Lock is derived from remaining time (#1 P0-1): re-derive
            // when the child home (re)opens with a profile picked.
            LockReconciler.reconcile(this)
        }
        if (previewChildId == null) {
            FamilyAuth.pairedDeviceId(this)?.let { pairedId ->
                DeviceAppPolicySync.publishAndApply(this, pairedId)
            }
        }
        val snap = UsageMeter.snapshot(this)
        val walletChild = snap.wallet.child(child.id)
        val rewardBalanceMin = snap.ledger.balanceMinutes(child.id)
        val totalSec = UsageMeter.displayRemainingSec(
            snap, child.id, device.id, GuardState.meterRemainderSec(this),
        )
        if (previewChildId == null) {
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4104,
                )
            }
            RemainingTimeNotification.update(
                this, child.name, totalSec, GuardState.isLocked(this),
            )
        }
        val layout = screenLayout()
        previewBanner(layout)
        // 확정 시안 (2026-12-25): 큰 섹션 = 흰 카드 1장, 카드 안
        // 단순 숫자는 배경 박스 없는 평면 열, 눌리는 것만 버튼/› 행.
        val greeting = homeCard()
        val greetingRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val greetingText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        greetingText.addView(
            text("안녕, ${child.name}! ", 26f, COLOR_INK, bold = true)
                .apply { maxLines = 1 },
        )
        val usedTodaySec = walletChild?.usedTodaySec ?: 0
        greetingText.addView(
            text(
                device.name +
                    if (usedTodaySec > 0) {
                        " · 오늘 사용 ${minuteLabel(usedTodaySec)}"
                    } else {
                        ""
                    },
                15f, COLOR_MUTED,
            ).apply { maxLines = 1 },
        )
        greetingRow.addView(greetingText)
        greetingRow.addView(
            mascot(R.drawable.mascot_default, COLOR_CARD, sizeDp = 72).apply {
                layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
            },
        )
        greeting.addView(greetingRow)
        layout.addView(greeting)

        // Remaining time is the hero number; the pool breakdown is
        // three stat tiles instead of a stack of info rows.
        val gauge = homeCard()
        val breakdown = snap.wallet.childTimeBreakdown(child.id, rewardBalanceMin)
        val gaugeHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        gaugeHead.addView(
            text("남은 시간", 16f, COLOR_INK, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        gauge.addView(gaugeHead)
        val heroRemaining = text(
            childRemainingLabel(totalSec), 44f, COLOR_PRIMARY_DARK,
            bold = true,
        ).apply { maxLines = 1 }.withBottomMargin(8)
        gauge.addView(heroRemaining)
        childHomeRemainingView = heroRemaining
        val totalPoolSec = breakdown.baseSec + breakdown.bonusSec + breakdown.carriedSec
        if (totalPoolSec > 0) {
            gauge.addView(
                progressBar(totalSec.coerceIn(0, totalPoolSec), totalPoolSec)
                    .withBottomMargin(12),
            )
        }
        // 0분 제외 칩 1줄 (확정 시안): 풀이/부모/도전/기타 출처와
        // 내일 이월 예정, 오늘 벌점이 있으면 함께 보여준다.
        val todayPenaltySec = snap.ledger.penaltySecOn(child.id, todayKey())
        val carryConfig = familyAdmin().child(child.id)?.carryoverConfig
        val plannedCarryMin = if (carryConfig != null && carryConfig.enabled &&
            Carryover.conditionMet(
                carryConfig,
                DailySettlement.completedSessions(
                    snap.ledger, child.id, todayKey(),
                ),
            )
        ) {
            Carryover.plannedCarryMinutes(
                carryConfig,
                CarryoverBuckets(
                    carriedMinutes = breakdown.carriedSec / 60,
                    todayRemainingMinutes =
                        (breakdown.baseSec + breakdown.bonusSec) / 60,
                ),
            )
        } else {
            0
        }
        val chips = mutableListOf<String>()
        if (breakdown.baseSec > 0) {
            chips += "기본 +${minuteLabel(breakdown.baseSec)}"
        }
        chips += bonusChipLabels(child.id, snap.ledger, walletChild)
        if (plannedCarryMin > 0) chips += "내일 이월 +${plannedCarryMin}분"
        if (todayPenaltySec > 0) {
            chips += "오늘 벌점 -${minuteLabel(todayPenaltySec)}"
        }
        if (chips.isNotEmpty()) {
            val chipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            chips.forEach { label ->
                chipRow.addView(
                    chip(label).apply {
                        layoutParams = LinearLayout.LayoutParams(-2, -2)
                            .apply { rightMargin = dp(6) }
                        maxLines = 1
                        if (label.startsWith("오늘 벌점")) {
                            setTextColor(COLOR_DANGER)
                            background = rounded(COLOR_PINK_BG, null, 999)
                        }
                    },
                )
            }
            gauge.addView(
                HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(chipRow)
                },
            )
        }
        layout.addView(gauge)
        val deviceOpenSec = UsageMeter.deviceOpenRemainingSec(snap, device.id)
        if (deviceOpenSec > 0) {
            val openBanner = slimBanner(COLOR_MINT_BG)
            openBanner.addView(
                text(
                    "이 기기 임시 열림 ${TimePools.format(deviceOpenSec)} 남음" +
                        " · 내 시간은 줄지 않아요",
                    14f, COLOR_INK, bold = true,
                ).apply { maxLines = 1 },
            )
            layout.addView(openBanner)
        }
        layout.addView(todayStudyCard(child.id, snap.ledger))
        val wrongCount = loadStudyHistory().todayWrongCount(child.id, todayKey())
        if (wrongCount > 0) {
            val wrongCard = homeCard().apply {
                isClickable = true
                isFocusable = true
                contentDescription = "틀린 문제 ${wrongCount}개 다시 보기"
                setOnClickListener { showTodayWrong(child.id) }
            }
            val wrongRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            wrongRow.addView(
                text(
                    "틀린 문제 ${wrongCount}개 다시 보기", 16f, COLOR_INK,
                    bold = true,
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    maxLines = 1
                },
            )
            wrongRow.addView(text("›", 20f, COLOR_MUTED, bold = true))
            wrongCard.addView(wrongRow)
            layout.addView(wrongCard)
        }
        // Deletion protection lives on the child device, so surface it
        // here (parent PIN required to enable), not only in P08.
        // v0.10.39 P0: without the accessibility watchdog nothing
        // meters usage and time never decreases — say so loudly on
        // the child home instead of failing silently.
        if (previewChildId == null &&
            FamilyAuth.pairedDeviceId(this) != null && !guardAccessibilityOn()
        ) {
            val guardNotice = slimBanner(COLOR_PINK_BG)
            guardNotice.orientation = LinearLayout.VERTICAL
            guardNotice.gravity = Gravity.START
            guardNotice.addView(
                text(
                    "⚠️ 시간 차감·잠금 권한이 꺼져 있어요",
                    15f, COLOR_DANGER, bold = true,
                ).apply { maxLines = 1 },
            )
            guardNotice.addView(
                text(
                    "꺼져 있으면 다른 앱을 써도 시간이 줄지 않고 잠금도 안 걸려요.",
                    13f, COLOR_MUTED,
                ).apply { maxLines = 1 }.withBottomMargin(6),
            )
            guardNotice.addView(
                compactButton("부모님 확인 후 켜기") {
                    parentGate {
                        startActivity(
                            Intent(this, GuardSettingsActivity::class.java),
                        )
                    }
                },
            )
            layout.addView(guardNotice)
        }
        if (previewChildId == null &&
        FamilyAuth.pairedDeviceId(this) != null && !deletionProtectionOn()
        ) {
            val adminNotice = slimBanner(COLOR_SELECTED_BG)
            adminNotice.orientation = LinearLayout.VERTICAL
            adminNotice.gravity = Gravity.START
            adminNotice.addView(
                text("앱 삭제 방지가 꺼져 있어요", 15f, COLOR_INK, bold = true)
                    .apply { maxLines = 1 },
            )
            adminNotice.addView(
                text(
                    "부모님이 켜 주시면 이 기기에서 다풀고를 지울 수 없어요.",
                    13f, COLOR_MUTED,
                ).apply { maxLines = 1 }.withBottomMargin(6),
            )
            adminNotice.addView(
                compactButton("부모님 확인 후 켜기") {
                    parentGate { requestDeletionProtection() }
                },
            )
            layout.addView(adminNotice)
        }
        if (previewChildId == null) {
            ensureChildRequestListener()
            // No "부모와 연결하기" on the child home (user
            // 2026-12-24): child mode only starts after pairing, so
            // the button was dead weight here. Theme, parent
            // settings and the lock preview moved to the 설정 tab
            // (showChildSettings); pairing status / re-pair lives
            // there too, so recovery stays reachable.
            if (FamilyAuth.pairedDeviceId(this) != null &&
                FirebaseSync.familyId(this) != null
            ) {
                val actionRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                        bottomMargin = dp(12)
                    }
                }
                actionRow.addView(
                    secondaryButton(" 부모님께 메시지") { parentMessageDialog() }
                        .apply { layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f) },
                )
                if (thisDeviceShared() && familyAdmin().children.size > 1) {
                    actionRow.addView(
                        secondaryButton("프로필 바꾸기") { showProfileSelect() }
                            .apply {
                                layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                                    .apply { leftMargin = dp(8) }
                            },
                    )
                }
                layout.addView(actionRow)
            } else if (thisDeviceShared() && familyAdmin().children.size > 1) {
                layout.addView(secondaryButton("프로필 바꾸기") { showProfileSelect() }.withBottomMargin(12))
            }
        }
        val draft = if (previewChildId == null) loadQuizDraft(child.id) else null
        if (draft != null && questions.isNotEmpty()) {
            layout.addView(
                secondaryButton("새로 풀기 (임시저장 지우기)") {
                    clearQuizDraft(child.id); showRewardGuide()
                }.withBottomMargin(12),
            )
        }
        val start: View? = when {
            previewChildId != null -> slimBanner(COLOR_ACCENT_BG).apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                addView(
                    text(
                        "미리보기 · 보기 전용 · 기록·잔액 반영 없음",
                        14f, COLOR_ACCENT_INK, bold = true,
                    ).apply { maxLines = 1 },
                )
            }
            questions.isEmpty() -> null
            draft != null -> primaryButton(
                "▶  이어서 풀기 (${draft.progressLabel})",
            ) { resumeQuiz(draft) }
            else -> primaryButton(" 문제 풀고 시간 벌기") { showRewardGuide() }
        }
        setContentView(screenWithBottom(layout, start))
        // setContentView stops the tick; re-arm it for this render.
        childHomeRemainingView = heroRemaining
        childHomeSignature = childHomeSignatureOf(snap, child.id)
        startChildHomeTick(child.id, device.id)
    }

    /** Parent-PIN-gated on-device location consent (위치 MVP). */
    private fun toggleLocationConsent() {
        if (LocationConsent.localEnabled(this)) {
            LocationConsent.setLocalEnabled(this, false)
            LocationConsent.stop(this)
            Toast.makeText(this, "이 기기 위치 공유를 껐어요.", Toast.LENGTH_LONG).show()
            showChildSettings()
            return
        }
        AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("위치 공유를 허용할까요?")
            .setMessage(
                "부모가 위치 탭에서 이 기기 수집을 켠 경우에만 위치가 " +
                    "기록돼요. 달토끼 동선 기준(정지 15분·도보 2분·차량 1분)으로 날짜별 " +
                    "경로가 쌓이고, 부모의 실시간 요청에도 응답해요.\n\n" +
                    "다음 화면에서 위치 권한을 허용하고, 앱을 닫아도 " +
                    "기록되려면 '항상 허용'을 골라 주세요.",
            )
            .setPositiveButton("허용하기") { _, _ ->
                LocationConsent.setLocalEnabled(this, true)
                if (LocationConsent.hasForegroundPermission(this)) {
                    if (!LocationConsent.hasBackgroundPermission(this) &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ) {
                        requestPermissions(
                            arrayOf(
                                android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
                            ),
                            LOCATION_BACKGROUND_PERMISSION_REQUEST,
                        )
                    } else {
                        LocationConsent.startIfAllowed(this)
                        showChildSettings()
                    }
                } else {
                    requestPermissions(
                        arrayOf(
                            android.Manifest.permission.ACCESS_FINE_LOCATION,
                            android.Manifest.permission.ACCESS_COARSE_LOCATION,
                        ),
                        LOCATION_PERMISSION_REQUEST,
                    )
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    /**
     * C06 child settings tab (user 2026-12-24): everything that used
     * to sit under the child home cards — theme, parent settings
     * (PIN), lock preview — plus pairing status / re-pair, which
     * stays reachable here instead of on the home.
     */
    private fun showChildSettings() {
        backStack.clear()
        navTab = "settings"
        screen = Screen.CHILD_SETTINGS
        stopSpeaking(); onHome = false
        val layout = screenLayout()
        layout.addView(subHeader("설정"))
        val themeCard = card()
        settingsRow(
            themeCard, "테마 바꾸기",
            value = themeFor(parentRole = false).label,
        ) { themePickerDialog(parentRole = false) { showChildSettings() } }
        layout.addView(themeCard)
        val parentCard = card()
        val paired = FamilyAuth.pairedDeviceId(this) != null &&
            FirebaseSync.familyId(this) != null
        parentCard.addView(
            infoRow("부모와 연결", if (paired) "연결됨" else "연결 안 됨"),
        )
        settingsRow(parentCard, "부모님 설정", value = "PIN 확인") {
            parentGate {
                parentSessionOnChildDevice = true
                showParentHome()
            }
        }
        settingsRow(parentCard, "잠금 화면 미리보기") {
            startActivity(
                Intent(this, LockActivity::class.java)
                    .putExtra(LockActivity.EXTRA_PREVIEW, true),
            )
        }
        if (paired) {
            // Pairing request stays reachable even when paired
            // (re-pair / new parent device), user rule 2026-12-23.
            settingsRow(parentCard, "페어링 다시 요청하기") {
                goDeeper({ showChildSettings() }) { showChildPairing() }
            }
        }
        layout.addView(parentCard)
        // Location MVP stage 1: on-device consent lives here behind
        // the parent PIN; the parent tab switch is the other half.
        val locationCard = card()
        val locationOn = LocationConsent.localEnabled(this)
        val locationValue = when {
            !paired -> "연결 필요"
            locationOn && LocationConsent.hasForegroundPermission(this) &&
                LocationConsent.hasBackgroundPermission(this) -> "허용됨"
            locationOn && LocationConsent.hasForegroundPermission(this) ->
                "항상 허용 필요"
            locationOn -> "권한 필요"
            else -> "꺼짐"
        }
        settingsRow(locationCard, "위치 공유 허용", value = locationValue) {
            parentGate { toggleLocationConsent() }
        }
        locationCard.addView(
            text(
                "부모가 위치 탭에서 이 기기 수집을 켜고, 여기서도 허용해야 " +
                    "경로가 쌓여요. 둘 중 하나라도 끄면 수집이 멈춰요.",
                13f, COLOR_MUTED,
            ).withBottomMargin(4),
        )
        layout.addView(locationCard)
        layout.addView(
            text(
                "다풀고 v${AppUpdater.currentVersionName(this)}",
                12f, COLOR_MUTED, center = true,
            ),
        )
        setContentView(screenWithBottom(layout, null))
    }


    /**
     * 기록 날짜 줄 (2026-12-25 개편): 배경 없이 가운데
     * ‹ 2026-12-25 ›, 우측 작은 전체기간 텍스트 버튼.
     * 오늘로는 오늘이 아닐 때만 보인다. 날짜를 누르면 달력.
     */
    private fun historyDateBar(
        day: String,
        showAll: Boolean,
        onPick: (String, Boolean) -> Unit,
    ): View {
        // 기록은 오늘(정산 기준일)까지만: 미래 일자로는 못 간다
        // (사용자 요청 2026-12-24). yyyy-MM-dd는 사전순=날짜순.
        val today = todayKey()
        fun clampToToday(picked: String): String =
            if (picked > today) today else picked
        fun shift(days: Int): String {
            val cal = java.util.Calendar.getInstance()
            val parts = day.split("-").mapNotNull { it.toIntOrNull() }
            if (parts.size == 3) cal.set(parts[0], parts[1] - 1, parts[2])
            cal.add(java.util.Calendar.DAY_OF_YEAR, days)
            return clampToToday(
                SimpleDateFormat("yyyy-MM-dd", Locale.KOREAN).format(cal.time),
            )
        }
        fun arrow(label: String, enabled: Boolean, action: () -> Unit) =
            text(label, 22f, COLOR_INK, bold = true, center = true).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                gravity = Gravity.CENTER
                isClickable = enabled
                isFocusable = enabled
                alpha = if (enabled) 1f else 0.3f
                contentDescription =
                    if (label == "‹") "전날 기록 보기" else "다음날 기록 보기"
                if (enabled) setOnClickListener { action() }
            }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // Left spacer balances the 전체기간 button so the date
        // group sits in the middle.
        bar.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(72), 1)
        })
        bar.addView(arrow("‹", !showAll) { onPick(shift(-1), false) })
        bar.addView(
            text(
                if (showAll) "전체기간" else day, 17f, COLOR_INK,
                bold = true, center = true,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                gravity = Gravity.CENTER
                maxLines = 1
                isClickable = true
                isFocusable = true
                contentDescription = "날짜를 눌러 달력에서 고르기"
                setOnClickListener {
                    val parts = clampToToday(day).split("-")
                        .mapNotNull { it.toIntOrNull() }
                    val cal = java.util.Calendar.getInstance()
                    if (parts.size == 3) {
                        cal.set(parts[0], parts[1] - 1, parts[2])
                    }
                    val todayParts = today.split("-")
                        .mapNotNull { it.toIntOrNull() }
                    val maxCal = java.util.Calendar.getInstance()
                    if (todayParts.size == 3) {
                        maxCal.set(
                            todayParts[0], todayParts[1] - 1,
                            todayParts[2], 23, 59, 59,
                        )
                    }
                    android.app.DatePickerDialog(
                        this@MainActivity,
                        { _, y, m, d ->
                            onPick(
                                clampToToday(
                                    "%04d-%02d-%02d".format(y, m + 1, d),
                                ),
                                false,
                            )
                        },
                        cal.get(java.util.Calendar.YEAR),
                        cal.get(java.util.Calendar.MONTH),
                        cal.get(java.util.Calendar.DAY_OF_MONTH),
                    ).apply {
                        datePicker.maxDate = maxCal.timeInMillis
                    }.show()
                }
            },
        )
        bar.addView(
            arrow("›", !showAll && day < today) { onPick(shift(1), false) },
        )
        bar.addView(
            textButton(if (showAll) "날짜별" else "전체기간") {
                onPick(day, !showAll)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(72), dp(44))
                gravity = Gravity.CENTER
                textSize = 14f
            },
        )
        wrap.addView(bar)
        if (!showAll && day != today) {
            val todayRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            todayRow.addView(
                textButton("오늘로") { onPick(today, false) }.apply {
                    textSize = 14f
                    setPadding(dp(8), dp(2), dp(4), dp(6))
                },
            )
            wrap.addView(todayRow)
        }
        return wrap.withBottomMargin(4)
    }

    // ---------- 도전 문제 (하루 1회, 2026-12-24) ----------

    private fun challengeAttemptToday(childId: String): String? =
        prefs().getString(childKey(KEY_CHALLENGE_ATTEMPT, childId), null)
            ?.takeIf { it.startsWith(todayKey() + "|") }
            ?.substringAfter("|")

    private fun recordChallengeAttempt(childId: String, state: String) {
        prefs().edit()
            .putString(childKey(KEY_CHALLENGE_ATTEMPT, childId), todayKey() + "|" + state)
            .apply()
    }

    private fun challengeEnabled(childId: String): Boolean =
        childPrefBoolean(KEY_CHALLENGE_ENABLED, childId, true)

    private fun challengeBonusMinutes(childId: String): Int =
        childPrefInt(KEY_CHALLENGE_BONUS_MINUTES, childId, 30).coerceAtLeast(0)

    /**
     * 도전 문제 1문항: 현재 난이도 +2단계, 문제를 보여준 시점에
     * 오늘 도전으로 기록해 껐다 켜도 두 번째 기회가 없다.
     */
    private fun startChallenge() {
        val child = activeChild()
        if (previewChildId != null || !challengeEnabled(child.id) ||
            challengeAttemptToday(child.id) != null || questions.isEmpty()
        ) {
            showResult(); return
        }
        val targetLevel = DailyChallengeSettings().challengeLevel(child.level, 5)
        val reported = reportedQuestionIds(child.id)
        // 신고 문항은 절대 제외한다(전부 신고돼도 전체 풀로 되살리지 않음).
        val usable = questions.filterNot { it.id in reported }
        // 2026-12-27 뮤즈 리뷰 MEDIUM 2: 도전 문제에도 일반 문제와 같은 절대 기준을
        // 일관되게 적용한다 — 체크한 단원·난이도 체크·프롬프트 excludeUnits와
        // 부정으로 하드 제외된 유형·난이도(2026-12-27 뮤즈 MEDIUM: 가중치 0이 아니라 scope 제외).
        val settings = loadQuestionSettings(child.id)
        val scope = usable.filter { q ->
            val key = QuestionCatalog.unitKeyOf(q)
            (settings.checkedUnits.isEmpty() || key in settings.checkedUnits) &&
                (settings.rules.excludeUnits.isEmpty() || key !in settings.rules.excludeUnits) &&
                (settings.rules.excludedKinds.isEmpty() ||
                    q.kind !in settings.rules.excludedKinds) &&
                (settings.rules.excludedDifficulties.isEmpty() ||
                    QuestionCatalog.difficultyTagOf(q) !in settings.rules.excludedDifficulties) &&
                (settings.difficultyTags.isEmpty() ||
                    QuestionCatalog.difficultyTagOf(q) in settings.difficultyTags)
        }
        if (scope.isEmpty()) {
            Toast.makeText(
                this,
                "체크한 문항 범위에 도전 문제로 낼 문제가 없어요. 문항 탭에서 범위를 확인해 주세요.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        // 목표 난이도(+2단계) 우선, 없으면 그 이상, 그래도 없으면 같은 범위 안에서 고른다.
        val pool = scope.filter { it.level == targetLevel }
            .ifEmpty { scope.filter { it.level >= targetLevel } }
            .ifEmpty { scope }
        val question = QuestionSelection.pick(
            pool, 1,
            loadStudyHistory().recentQuestionIds(child.id),
        ).first()
        challengeStartedAtMs = System.currentTimeMillis()
        recordChallengeAttempt(child.id, "pending")
        screen = Screen.QUIZ
        stopSpeaking(); onHome = false
        val layout = screenLayout()
        // 문제 영역 틀고정 (일반 문제와 동일).
        val sticky = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        sticky.addView(subHeader(" 도전 문제"))
        sticky.addView(
            text(
                "하루 딱 한 번이에요. 맞히면 보너스 +${challengeBonusMinutes(child.id)}분!",
                16f, COLOR_MUTED,
            ).withBottomMargin(10),
        )
        val promptCard = card().apply { setPadding(dp(20), dp(18), dp(20), dp(16)) }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (question.unit.isNotBlank()) head.addView(chip(question.unit))
        head.addView(
            text("난이도 L${question.level}", 14f, COLOR_MUTED, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                gravity = Gravity.END
            },
        )
        head.addView(
            compactButton("", heightDp = 40) { speak(question) }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(40)).apply {
                    leftMargin = dp(8)
                }
                contentDescription = "문제 읽어주기"
                setCompoundDrawablesWithIntrinsicBounds(
                    R.drawable.ic_dapulgo_sound_tint, 0, 0, 0,
                )
                compoundDrawableTintList =
                    ColorStateList.valueOf(COLOR_PRIMARY_DARK)
            },
        )
        promptCard.addView(head.withBottomMargin(12))
        promptCard.addView(
            text(question.prompt, 28f, COLOR_INK, bold = true).apply {
                setLineSpacing(0f, 1.35f)
                maxLines = 6
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
        )
        sticky.addView(promptCard)
        val noteKey = "challenge-" + question.id
        layout.addView(solutionNoteSection(noteKey))
        var picked: String? = null
        val input = EditText(this).apply {
            hint = "답을 입력하세요"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(COLOR_INK)
            setHintTextColor(COLOR_MUTED)
            background = rounded(COLOR_CARD, COLOR_BORDER, 20, strokeDp = 2)
            setPadding(dp(16), dp(18), dp(16), dp(18))
        }
        val unitInputs = mutableListOf<EditText>()
        var activeInput: EditText? = null
        fun watchFocus(box: EditText) {
            box.showSoftInputOnFocus = false
            box.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) activeInput = box
                styleAnswerInput(box, hasFocus)
            }
            box.setOnClickListener {
                activeInput = box
                box.requestFocus()
            }
        }
        when (question.kind) {
            QuestionKind.CHOICE -> {
                layout.addView(sectionLabel("답을 골라요"))
                val views = mutableListOf<TextView>()
                for (choice in question.choices) {
                    val view = choiceCard(choice) {
                        picked = choice
                        for (other in views) {
                            val label = other.tag as String
                            styleChoice(other, label, selected = label == choice)
                        }
                    }
                    views.add(view)
                    layout.addView(view.withBottomMargin(8))
                }
            }
            QuestionKind.SHORT -> {
                layout.addView(sectionLabel("답을 입력해요"))
                layout.addView(input.withBottomMargin(12))
                // 도전문제도 일반 문제와 같은 숫자 키패드 (2026-12-24).
                if (question.answer.trim().toDoubleOrNull() != null) {
                    input.inputType = InputType.TYPE_CLASS_NUMBER or
                        InputType.TYPE_NUMBER_FLAG_DECIMAL or
                        InputType.TYPE_NUMBER_FLAG_SIGNED
                    watchFocus(input)
                    activeInput = input
                    styleAnswerInput(input, focused = true)
                    layout.addView(numericKeypad { activeInput })
                }
            }
            QuestionKind.UNIT_SPLIT -> {
                layout.addView(sectionLabel("단위칸마다 숫자를 입력해요"))
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                for (field in question.unitFields) {
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                            .apply { rightMargin = dp(6) }
                    }
                    val box = EditText(this).apply {
                        hint = "0"; textSize = 32f; gravity = Gravity.CENTER
                        setTextColor(COLOR_INK); setHintTextColor(COLOR_MUTED)
                        background = rounded(COLOR_CARD, COLOR_BORDER, 20, strokeDp = 2)
                        setPadding(dp(8), dp(16), dp(8), dp(16))
                        inputType = InputType.TYPE_CLASS_NUMBER or
                            InputType.TYPE_NUMBER_FLAG_DECIMAL or
                            InputType.TYPE_NUMBER_FLAG_SIGNED
                    }
                    unitInputs.add(box)
                    watchFocus(box)
                    cell.addView(box.withBottomMargin(6))
                    cell.addView(
                        text(field.label, 17f, COLOR_MUTED, bold = true, center = true),
                    )
                    row.addView(cell)
                }
                layout.addView(row.withBottomMargin(12))
                activeInput = unitInputs.firstOrNull()
                activeInput?.let { styleAnswerInput(it, focused = true) }
                layout.addView(numericKeypad { activeInput })
            }
        }
        val submit = primaryButton("도전 제출하기") {
            val answer = when (question.kind) {
                QuestionKind.CHOICE -> picked
                QuestionKind.SHORT -> input.text.toString().trim().ifEmpty { null }
                QuestionKind.UNIT_SPLIT ->
                    unitInputs.joinToString("|") { it.text.toString().trim() }            }
            if (answer == null || QuizSession.isAllBlankUnitInput(answer)) {
                Toast.makeText(this, "답을 먼저 입력해 주세요.", Toast.LENGTH_SHORT).show()
                return@primaryButton
            }
            val succeeded = QuizSession.isCorrect(question, answer)
            recordChallengeAttempt(child.id, if (succeeded) "success" else "fail")
            var bonus = 0
            // 도전 문제가 꺼져 있으면 실제 지급은 0분(ChallengeBonusSetting.effectiveBonusMinutes).
            val effectiveChallengeBonus = ChallengeBonusSetting.effectiveBonusMinutes(
                challengeEnabled(child.id), challengeBonusMinutes(child.id),
            )
            // 도전문제도 이력에 남긴다 (성공/실패 모두, 2026-12-24).
            // sessionId는 보너스 원장과 같아 부모 이력 문항별 보기가
            // 그대로 연결된다.
            saveStudyHistory(
                loadStudyHistory().add(
                    StudyRecord(
                        sessionId = "challenge-${child.id}-${todayKey()}",
                        childId = child.id,
                        dayKey = todayKey(),
                        createdAtMs = System.currentTimeMillis(),
                        score = if (succeeded) 100 else 0,
                        totalQuestions = 1,
                        firstCorrect = if (succeeded) 1 else 0,
                        retryCorrect = 0,
                        creditedMinutes =
                            if (succeeded) effectiveChallengeBonus else 0,
                        allowanceWon = 0,
                        perfectBonusMinutes = 0,
                        perfectBonusWon = 0,
                        wrongQuestionIds =
                            if (succeeded) emptyList() else listOf(question.id),
                        firstAnswers = mapOf(question.id to answer.orEmpty()),
                        retryAnswers = emptyMap(),
                        questionIds = listOf(question.id),
                        noteStrokes = sessionNotes[noteKey]
                            ?.takeIf { it.isNotBlank() }
                            ?.let { mapOf(question.id to it) }
                            ?: emptyMap(),
                        durationSeconds = if (challengeStartedAtMs > 0L) {
                            ((System.currentTimeMillis() -
                                challengeStartedAtMs) / 1000L)
                                .coerceAtLeast(0L)
                        } else {
                            0L
                        },
                    ),
                ),
            )
            if (succeeded) {
                bonus = effectiveChallengeBonus
                if (bonus > 0) {
                    val outcome = loadRewardLedger().credit(
                        sessionId = "challenge-${child.id}-${todayKey()}",
                        childId = child.id,
                        computedMinutes = bonus,
                        score = 100, totalQuestions = 1,
                        firstCorrect = 1, retryCorrect = 0,
                        practice = false,
                        createdAtMs = System.currentTimeMillis(),
                        dayKey = todayKey(),
                    )
                    if (outcome is RewardLedger.CreditResult.Credited) {
                        saveRewardLedger(outcome.ledger)
                        WidgetUpdater.refreshAll(this)
                        LockReconciler.reconcile(this)
                        lastAutoSyncMs = 0L
                        autoSyncNow("challenge")
                    }
                }
            }
            val resultLayout = screenLayout()
            resultLayout.addView(
                text(
                    if (succeeded) " 도전 성공!" else "아쉬워요, 도전 실패",
                    30f, COLOR_INK, bold = true, center = true,
                ).withBottomMargin(12),
            )
            resultLayout.addView(
                text(
                    if (succeeded) {
                        "보너스 +${bonus}분이 적립됐어요."
                    } else {
                        "정답은 ${formatAnswer(question, question.answer)} 였어요. " +
                            "내일 다시 도전할 수 있어요."
                    },
                    17f, COLOR_MUTED, center = true,
                ).withBottomMargin(16),
            )
            for (step in question.solutionSteps) {
                resultLayout.addView(text("· $step", 15f, COLOR_MUTED))
            }
            setContentView(
                screenWithBottom(
                    resultLayout,
                    primaryButton("처음으로") { showHome() },
                ),
            )
        }
        setContentView(screenWithBottom(layout, quizBottomBar(submit), sticky))
    }

    /**
     * C05 child study history tab (user 2026-12-24): the child sees
     * their own problem history — every finished session, newest
     * first, with the wrong questions of that session one tap away.
     * Parent-only ledger/penalty entries stay on the parent 이력.
     */
    private fun showChildStudyHistory(selectedDay: String? = null, showAll: Boolean = false) {
        backStack.clear()
        navTab = "history"
        screen = Screen.CHILD_HISTORY
        stopSpeaking(); onHome = false
        val child = activeChild()
        val layout = screenLayout()
        layout.addView(subHeader("문제 이력"))
        val day = selectedDay ?: todayKey()
        layout.addView(historyDateBar(day, showAll) { picked, all ->
            showChildStudyHistory(picked, all)
        })
        val records = loadStudyHistory().records
            .filter { it.childId == child.id && (showAll || it.dayKey == day) }
            .sortedByDescending { it.createdAtMs }
            .take(50)
        if (records.isEmpty()) {
            layout.addView(
                text(
                    if (showAll) "아직 푼 문제가 없어요. 문제를 풀면 여기에 기록돼요."
                    else "이 날짜에는 푼 기록이 없어요. ◀ ▶ 로 날짜를 옮겨 보세요.",
                    15f, COLOR_MUTED, center = true,
                ).withBottomMargin(12),
            )
        } else {
            val timeFormat = SimpleDateFormat("MM/dd HH:mm", Locale.KOREAN)
            for (record in records) {
                val item = card()
                val isChallenge = record.sessionId.startsWith("challenge-")
                item.addView(
                    text(
                        "${timeFormat.format(Date(record.createdAtMs))} · " +
                            if (isChallenge) {
                                if (record.score >= 100) {
                                    " 도전문제 성공"
                                } else {
                                    " 도전문제 실패"
                                }
                            } else {
                                "${record.score}점"
                            },
                        16f, COLOR_INK, bold = true,
                    ).withBottomMargin(4),
                )
                item.addView(
                    text(
                        "${record.firstCorrect}/${record.totalQuestions}개 처음에 정답" +
                            (if (record.retryCorrect > 0) {
                                " · 다시 풀어 ${record.retryCorrect}개"
                            } else {
                                ""
                            }) +
                            " · +${record.creditedMinutes}분" +
                            (if (record.perfectBonusMinutes > 0) {
                                " (스페셜 +${record.perfectBonusMinutes}분 포함)"
                            } else {
                                ""
                            }) +
                            (if (record.allowanceWon > 0) {
                                " · +${"%,d".format(record.allowanceWon)}원"
                            } else {
                                ""
                            }) +
                            (record.durationText?.let { " · 소요 $it" }
                                ?: ""),
                        14f, COLOR_MUTED,
                    ).withBottomMargin(6),
                )
                if (record.wrongQuestionIds.isEmpty() && !isChallenge) {
                    item.addView(
                        text("틀린 문제 없음 · 완벽해요! ", 14f, COLOR_SUCCESS, bold = true)
                            .withBottomMargin(6),
                    )
                }
                item.addView(
                    compactButton("문항별 보기", heightDp = 44) {
                        goDeeper({ showChildStudyHistory(day, showAll) }) {
                            showRecordDetail(record, parentMode = false)
                        }
                    },
                )
                layout.addView(item)
            }
        }
        setContentView(screenWithBottom(layout, null))
    }

    /** One past session's wrong questions: prompt, my answer, answer, steps. */
    private fun showRecordWrong(record: StudyRecord) {
        screen = Screen.CHILD_HISTORY
        stopSpeaking(); onHome = false
        val layout = screenLayout()
        val timeFormat = SimpleDateFormat("MM/dd HH:mm", Locale.KOREAN)
        layout.addView(
            subHeader(
                "${timeFormat.format(Date(record.createdAtMs))} 틀린 문제",
            ),
        )
        val byId = questions.associateBy { it.id }
        var shown = 0
        for (questionId in record.wrongQuestionIds) {
            val question = byId[questionId] ?: continue
            shown++
            val item = card()
            item.addView(text(question.prompt, 18f, COLOR_INK, bold = true).withBottomMargin(8))
            val mine = record.retryAnswers[questionId] ?: record.firstAnswers[questionId]
            if (mine != null) {
                item.addView(text("내 답: ${formatAnswer(question, mine)}", 16f, COLOR_MUTED).withBottomMargin(4))
            }
            item.addView(text("정답: ${formatAnswer(question, question.answer)}", 17f, COLOR_SUCCESS, bold = true).withBottomMargin(8))
            for (step in question.solutionSteps) {
                item.addView(text("· $step", 15f, COLOR_MUTED))
            }
            layout.addView(item)
        }
        if (shown == 0) {
            layout.addView(
                text("틀린 문제를 찾을 수 없어요.", 15f, COLOR_MUTED, center = true),
            )
        }
        setContentView(screenWithBottom(layout, null))
    }

    /**
     * 문항별 상세 (v0.10.26): every question of one session in order —
     * 처음/다시 답, 정답, 풀이, 풀이노트.
     *
     * P0 (2026-12-26 user): this screen is shared by child 이력 and
     * parent 기록, but it used to stamp itself CHILD_HISTORY either
     * way, so a parent opening it got the child bottom menu
     * (문제풀기 included — the parent could actually solve problems
     * as the child). [parentMode] keeps the parent's screen, theme
     * and bottom menu; the two modes never mix.
     *
     * 전체/틀린 문항 tabs (2026-12-26 user): 틀린 문항 = first answer
     * wrong (retry-correct included, same set as wrongQuestionIds).
     */
    private fun showRecordDetail(
        record: StudyRecord,
        parentMode: Boolean,
        wrongOnly: Boolean = false,
        pageIndex: Int = 0,
    ) {
        screen = if (parentMode) Screen.PARENT_SUB else Screen.CHILD_HISTORY
        navTab = "history"
        stopSpeaking(); onHome = false
        val layout = screenLayout()
        val timeFormat = SimpleDateFormat("MM/dd HH:mm", Locale.KOREAN)
        layout.addView(
            subHeader(
                "${timeFormat.format(Date(record.createdAtMs))} · " +
                    "${record.score}점 문항별",
            ),
        )
        val byId = questions.associateBy { it.id }
        val orderedIds = record.questionIds.ifEmpty {
            (record.firstAnswers.keys + record.wrongQuestionIds)
                .distinct()
        }
        // Parent marks (v0.10.81): the record's local copy plus the
        // ledger marker entries, which are what actually syncs
        // between the parent and child phones (studyHistory docs
        // are create-only). Either source marks the question.
        val ledger = loadRewardLedger()
        val correctPrefix = "parent-correct-${record.sessionId}-"
        val parentCorrectIds = record.parentCorrectQuestionIds.toSet() +
            ledger.entries
                .filter {
                    it.childId == record.childId &&
                        it.sessionId.startsWith(correctPrefix)
                }
                .map { it.sessionId.removePrefix(correctPrefix) }
        val reportedIds = record.reportedQuestionIds.toSet() +
            ledger.entries
                .filter {
                    it.childId == record.childId &&
                        it.sessionId.startsWith("parent-report-")
                }
                .map { it.sessionId.removePrefix("parent-report-") }
        fun isWrong(questionId: String): Boolean {
            if (questionId in parentCorrectIds) return false
            val question = byId[questionId] ?: return false
            return questionId in record.wrongQuestionIds ||
                !QuizSession.isCorrect(
                    question, record.firstAnswers[questionId],
                )
        }
        val visibleIds = orderedIds.filter { it in byId }
        val wrongCount = visibleIds.count { isWrong(it) }
        layout.addView(
            underlineTabs(
                listOf(
                    "전체 ${visibleIds.size}",
                    "틀린 문항 $wrongCount",
                ),
                if (wrongOnly) 1 else 0,
            ) { index ->
                showRecordDetail(record, parentMode, wrongOnly = index == 1)
            },
        )
        // One question at a time (2026-12-26 user): the whole
        // session used to render on one scrolling page. Prev/next
        // buttons page through the current tab's questions.
        val filtered = orderedIds.withIndex().filter { (_, questionId) ->
            questionId in byId && (!wrongOnly || isWrong(questionId))
        }
        if (filtered.isEmpty()) {
            layout.addView(
                text(
                    if (wrongOnly && visibleIds.isNotEmpty()) {
                        "틀린 문항이 없어요. 완벽해요!"
                    } else {
                        "이 기록은 문항별 정보가 없어요. " +
                            "새로 푼 문제부터 문항별로 볼 수 있어요."
                    },
                    15f, COLOR_MUTED, center = true,
                ),
            )
            setContentView(screenWithBottom(layout, null))
            return
        }
        val page = pageIndex.coerceIn(0, filtered.size - 1)
        val (index, questionId) = filtered[page]
        val question = byId.getValue(questionId)
        val first = record.firstAnswers[questionId]
        val retry = record.retryAnswers[questionId]
        val status = when {
            questionId in parentCorrectIds -> "부모 정답 처리 "
            QuizSession.isCorrect(question, first) -> "처음에 정답 "
            QuizSession.isCorrect(question, retry) -> "다시 풀어 정답 "
            else -> "틀림 "
        }
        val item = card()
        item.addView(
            text(
                "${index + 1}. $status · 난이도 ${question.difficulty}" +
                    if (questionId in reportedIds) " · 신고됨" else "",
                14f, COLOR_MUTED, bold = true,
            ).withBottomMargin(4),
        )
        item.addView(
            text(question.prompt, 18f, COLOR_INK, bold = true)
                .withBottomMargin(8),
        )
        if (first != null) {
            item.addView(
                text(
                    "처음 답: ${formatAnswer(question, first)}",
                    16f, COLOR_MUTED,
                ).withBottomMargin(4),
            )
        }
        if (retry != null) {
            item.addView(
                text(
                    "다시 푼 답: ${formatAnswer(question, retry)}",
                    16f, COLOR_MUTED,
                ).withBottomMargin(4),
            )
        }
        item.addView(
            text(
                "정답: ${formatAnswer(question, question.answer)}",
                17f, COLOR_SUCCESS, bold = true,
            ).withBottomMargin(8),
        )
        for (step in question.solutionSteps) {
            item.addView(text("· $step", 15f, COLOR_MUTED))
        }
        val note = record.noteStrokes[questionId]
        if (!note.isNullOrBlank()) {
            item.addView(
                text("풀이노트", 14f, COLOR_MUTED, bold = true)
                    .withBottomMargin(4),
            )
            item.addView(
                SolutionNoteView(this, note, readOnly = true) {}
                    .apply {
                        val noteHeightDp = (220 *
                            (SolutionNote.maxY(note).coerceAtLeast(1000) / 1000f))
                            .toInt().coerceIn(220, 520)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(noteHeightDp),
                        )
                        background = rounded(COLOR_CARD, COLOR_BORDER, 16)
                    },
            )
        }
        layout.addView(item)
        // Parent-only actions (v0.10.81): 정답 처리 for a wrong
        // question, 문제 신고 to drop it from later 출제. The child
        // screen never shows these.
        if (parentMode) {
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(12)
                }
            }
            if (isWrong(questionId)) {
                actions.addView(
                    secondaryButton("정답 처리") {
                        parentMarkCorrect(record, question, wrongOnly, page)
                    }.apply {
                        layoutParams =
                            LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                                rightMargin = dp(8)
                            }
                    },
                )
            }
            if (questionId !in reportedIds) {
                actions.addView(
                    secondaryButton("문제 신고") {
                        parentReportQuestion(record, question, wrongOnly, page)
                    }.apply {
                        layoutParams =
                            LinearLayout.LayoutParams(0, dp(48), 1f)
                    },
                )
            }
            if (actions.childCount > 0) layout.addView(actions)
        }
        if (filtered.size > 1) {
            val nav = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            }
            nav.addView(
                secondaryButton("◀ 이전 문제") {
                    showRecordDetail(record, parentMode, wrongOnly, page - 1)
                }.apply {
                    layoutParams =
                        LinearLayout.LayoutParams(0, dp(52), 1f)
                    isEnabled = page > 0
                    alpha = if (page > 0) 1f else 0.4f
                },
            )
            nav.addView(
                text(
                    "${page + 1} / ${filtered.size}",
                    16f, COLOR_MUTED, bold = true, center = true,
                ).apply {
                    layoutParams =
                        LinearLayout.LayoutParams(dp(84), -2)
                },
            )
            nav.addView(
                primaryButton("다음 문제 ▶") {
                    showRecordDetail(record, parentMode, wrongOnly, page + 1)
                }.apply {
                    layoutParams =
                        LinearLayout.LayoutParams(0, dp(52), 1f)
                    isEnabled = page < filtered.size - 1
                    alpha = if (page < filtered.size - 1) 1f else 0.4f
                },
            )
            layout.addView(nav)
        }
        setContentView(screenWithBottom(layout, null))
    }

    /**
     * 부모 정답 처리 (v0.10.81): a wrong question the parent judges
     * correct (bad grading, ambiguous prompt). Score/counts are
     * recomputed as if it were first-pass correct, and only the
     * reward delta is credited, under the idempotent ledger id
     * parent-correct-<sessionId>-<questionId> so a double tap or a
     * second parent phone can never credit twice. The delta lands
     * on today so the time is usable now.
     */
    private fun parentMarkCorrect(
        record: StudyRecord,
        question: Question,
        wrongOnly: Boolean,
        page: Int,
    ) {
        val entryId = "parent-correct-${record.sessionId}-${question.id}"
        if (loadRewardLedger().entries.any { it.sessionId == entryId }) {
            Toast.makeText(this, "이미 정답 처리된 문항이에요.", Toast.LENGTH_SHORT)
                .show()
            return
        }
        AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("정답 처리할까요?")
            .setMessage(
                "이 문항을 맞힌 것으로 바꿔요. 점수가 오르고, " +
                    "보상 시간 차액이 있으면 오늘 시간에 더해져요.",
            )
            .setNegativeButton("취소", null)
            .setPositiveButton("정답 처리") { _, _ ->
                val wasRetryCorrect = QuizSession.isCorrect(
                    question, record.retryAnswers[question.id],
                )
                val newFirst = (record.firstCorrect + 1)
                    .coerceAtMost(record.totalQuestions.coerceAtLeast(1))
                val newRetry = if (wasRetryCorrect) {
                    (record.retryCorrect - 1).coerceAtLeast(0)
                } else {
                    record.retryCorrect
                }
                val share = if (record.totalQuestions > 0) {
                    100.0 / record.totalQuestions
                } else {
                    0.0
                }
                val newScore = kotlin.math.round(
                    newFirst * share + newRetry * share * 0.5,
                ).toInt().coerceIn(0, 100)
                val ledgerBefore = loadRewardLedger()
                val alreadyBefore = (
                    ledgerBefore.creditedOn(record.childId, record.dayKey) -
                        record.creditedMinutes
                    ).coerceAtLeast(0)
                val delta = (
                    loadRewardSettings(record.childId).breakdown(
                        score = newScore,
                        alreadyEarnedTodayMinutes = alreadyBefore,
                        firstCorrect = newFirst,
                        totalQuestions = record.totalQuestions,
                    ).totalMinutes - record.creditedMinutes
                    ).coerceAtLeast(0)
                val outcome = ledgerBefore.credit(
                    sessionId = entryId,
                    childId = record.childId,
                    computedMinutes = delta,
                    score = newScore,
                    totalQuestions = 0,
                    firstCorrect = 0,
                    retryCorrect = 0,
                    practice = false,
                    createdAtMs = System.currentTimeMillis(),
                    dayKey = todayKey(),
                )
                if (outcome is RewardLedger.CreditResult.Credited) {
                    saveRewardLedger(outcome.ledger)
                }
                val granted = outcome.entry.creditedMinutes
                val updated = record.copy(
                    score = newScore,
                    firstCorrect = newFirst,
                    retryCorrect = newRetry,
                    creditedMinutes = record.creditedMinutes + granted,
                    wrongQuestionIds =
                        record.wrongQuestionIds - question.id,
                    parentCorrectQuestionIds =
                        (record.parentCorrectQuestionIds + question.id)
                            .distinct(),
                )
                saveStudyHistory(loadStudyHistory().replace(updated))
                lastAutoSyncMs = 0L
                autoSyncNow("parent-correct")
                Toast.makeText(
                    this,
                    if (granted > 0) {
                        "정답 처리했어요. 보상 +${granted}분"
                    } else {
                        "정답 처리했어요."
                    },
                    Toast.LENGTH_SHORT,
                ).show()
                showRecordDetail(updated, parentMode = true, wrongOnly, page)
            }
            .show()
    }

    /**
     * 부모 문제 신고 (v0.10.81): mark a broken/ambiguous question so
     * it drops out of later 출제 (startQuiz/startChallenge filter
     * reported ids). The marker is a 0-minute ledger entry
     * (parent-report-<questionId>) because that is the channel
     * that syncs to the child phone; idempotent by entry id.
     */
    private fun parentReportQuestion(
        record: StudyRecord,
        question: Question,
        wrongOnly: Boolean,
        page: Int,
    ) {
        val entryId = "parent-report-${question.id}"
        if (loadRewardLedger().entries.any {
                it.sessionId == entryId && it.childId == record.childId
            }
        ) {
            Toast.makeText(this, "이미 신고된 문제예요.", Toast.LENGTH_SHORT)
                .show()
            return
        }
        AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("문제를 신고할까요?")
            .setMessage(
                "신고한 문제는 이후 출제에서 빠져요. " +
                    "문제팩 수정 대상으로 남습니다.",
            )
            .setNegativeButton("취소", null)
            .setPositiveButton("신고") { _, _ ->
                val outcome = loadRewardLedger().credit(
                    sessionId = entryId,
                    childId = record.childId,
                    computedMinutes = 0,
                    score = 0,
                    totalQuestions = 0,
                    firstCorrect = 0,
                    retryCorrect = 0,
                    practice = false,
                    createdAtMs = System.currentTimeMillis(),
                    dayKey = todayKey(),
                )
                if (outcome is RewardLedger.CreditResult.Credited) {
                    saveRewardLedger(outcome.ledger)
                }
                val granted = outcome.entry.creditedMinutes
                val updated = record.copy(
                    reportedQuestionIds =
                        (record.reportedQuestionIds + question.id)
                            .distinct(),
                )
                saveStudyHistory(loadStudyHistory().replace(updated))
                lastAutoSyncMs = 0L
                autoSyncNow("parent-report")
                Toast.makeText(
                    this, "신고했어요. 이후 출제에서 빠져요.",
                    Toast.LENGTH_SHORT,
                ).show()
                showRecordDetail(updated, parentMode = true, wrongOnly, page)
            }
            .show()
    }

    /** Question ids a parent reported for [childId] (v0.10.81). */
    private fun reportedQuestionIds(childId: String): Set<String> =
        loadStudyHistory().reportedQuestionIds(childId) +
            loadRewardLedger().entries
                .filter {
                    it.childId == childId &&
                        it.sessionId.startsWith("parent-report-")
                }
                .map { it.sessionId.removePrefix("parent-report-") }

    private fun loadStudyHistory(): StudyHistory =
        StudyHistory.deserialize(prefs().getString(KEY_STUDY_HISTORY, null))

    private fun saveStudyHistory(history: StudyHistory) {
        prefs().edit().putString(KEY_STUDY_HISTORY, history.serialize()).apply()
    }

    private fun loadAllowanceSettings(
        childId: String = activeChildId,
    ): AllowanceSettings {
        val prefs = prefs()
        return AllowanceSettings(
            enabled = childPrefBoolean(KEY_ALLOWANCE_ENABLED, childId, false),
            mode = AllowanceSettings.AllowanceMode.PER_POINT,
            wonPerPoint = childPrefString(KEY_ALLOWANCE_WON_PER_POINT, childId, "")
                ?.toDoubleOrNull()?.takeIf { it >= 0 },
            capWonPerAttempt = childPrefString(KEY_ALLOWANCE_CAP, childId, "")
                ?.toIntOrNull()?.takeIf { it >= 0 },
        )
    }

    /**
     * 자녀 홈 "오늘의 공부" 카드 (v0.10.5): 풀기 전 기대 보상 범위,
     * 오늘 이력, 틀린 문제 보기. 기록은 로컬 저장이라 재시작 후에도
     * 남는다. 부모 미리보기에서는 버튼 없이 보기만 한다.
     */
    private fun todayStudyCard(childId: String, ledger: RewardLedger): LinearLayout {
        val card = homeCard()
        val history = loadStudyHistory()
        val today = history.today(childId, todayKey())
        card.addView(
            text("오늘의 공부", 19f, COLOR_INK, bold = true)
                .withBottomMargin(10),
        )

        // 연초록 요약 배너 1장 (확정 시안): 기대 보상 + 만점 스페셜/
        // 용돈 잔액을 중복 없이 최대 2줄로.
        val settings = loadRewardSettings(childId)
        val earnedToday = ledger.creditedOn(childId, todayKey())
        val (minMin, maxMin) = settings.expectedRangeMinutes(earnedToday)
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(COLOR_MINT_BG, null, 16)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(12)
            }
        }
        banner.addView(
            text(
                when {
                    maxMin <= 0 -> "보상 규칙이 아직 설정되지 않았어요"
                    minMin == maxMin -> "다 풀면 +${maxMin}분"
                    else -> "다 풀면 최대 +${maxMin}분"
                },
                17f, COLOR_MINT, bold = true,
            ).apply { maxLines = 1 },
        )
        val subParts = mutableListOf<String>()
        if (settings.perfectBonusEnabled && settings.perfectBonusMinutes > 0) {
            subParts += "만점 스페셜 +${settings.perfectBonusMinutes}분"
        }
        val allowance = loadAllowanceSettings(childId)
        if (allowance.enabled) {
            val balance = history.allowanceBalanceWon(childId)
            if (balance > 0) subParts += "용돈 잔액 ${"%,d".format(balance)}원"
        }
        if (subParts.isNotEmpty()) {
            banner.addView(
                text(subParts.joinToString(" · "), 13f, COLOR_MUTED)
                    .apply { maxLines = 1 },
            )
        }
        card.addView(banner)

        // 평면 3열: 오늘 | 최근 | 틀린 문제
        val wrongCount = history.todayWrongCount(childId, todayKey())
        card.addView(
            infoColumns(
                listOf(
                    "오늘" to "${today.size}회",
                    "최근" to (today.lastOrNull()?.let { "${it.score}점" } ?: "-"),
                    "틀린 문제" to "${wrongCount}개",
                ),
            ),
        )

        // 구분선 아래 최근 기록 2줄
        if (today.isNotEmpty()) {
            card.addView(
                View(this).apply {
                    setBackgroundColor(COLOR_BORDER)
                    layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply {
                        topMargin = dp(2)
                        bottomMargin = dp(8)
                    }
                },
            )
            val timeFormat = SimpleDateFormat("HH:mm", Locale.KOREAN)
            today.takeLast(2).reversed().forEach { record ->
                card.addView(
                    text(
                        "${timeFormat.format(Date(record.createdAtMs))} · " +
                            "${record.score}점 · +${record.creditedMinutes}분",
                        14f, COLOR_MUTED,
                    ).apply { maxLines = 1 }.withBottomMargin(4),
                )
            }
        }
        return card
    }

    /** 오늘 틀린 문제만 모아 문제·내 답·정답·풀이를 보여준다. */
    private fun showTodayWrong(childId: String) {
        screen = Screen.RESULT
        stopSpeaking(); onHome = false
        val layout = screenLayout()
        layout.addView(subHeader("오늘 틀린 문제"))
        val byId = questions.associateBy { it.id }
        var shown = 0
        for (record in loadStudyHistory().today(childId, todayKey())) {
            for (questionId in record.wrongQuestionIds) {
                val question = byId[questionId] ?: continue
                shown++
                val item = card()
                item.addView(text(question.prompt, 18f, COLOR_INK, bold = true).withBottomMargin(8))
                val mine = record.retryAnswers[questionId] ?: record.firstAnswers[questionId]
                if (mine != null) {
                    item.addView(text("내 답: ${formatAnswer(question, mine)}", 16f, COLOR_MUTED).withBottomMargin(4))
                }
                item.addView(text("정답: ${formatAnswer(question, question.answer)}", 17f, COLOR_SUCCESS, bold = true).withBottomMargin(8))
                for (step in question.solutionSteps) {
                    item.addView(text("· $step", 15f, COLOR_MUTED))
                }
                layout.addView(item)
            }
        }
        if (shown == 0) {
            layout.addView(text("오늘 틀린 문제가 없어요. 완벽해요! ", 17f, COLOR_INK, center = true))
        }
        setContentView(screenWithBottom(layout, null))
    }

    /**
     * P02 parent home (2026-12-23 rework): one child card at a time in
     * a circular pager (swipe, arrows, tappable dots; selection kept
     * across relaunch), three compact boxes scoped to that childId,
     * and a 확인 할 일 section. Account/sync/device/test-mode blocks
     * moved to P08 common settings; details open in one hop.
     */

    /**
     * Parent: live in-app time requests (v0.10.13). Registered once;
     * TimeRequests posts the local notification, this keeps the
     * parent-home cards current. Re-render only when the pending set
     * changes so a half-typed reply is never wiped by a snapshot.
     */
    private fun ensureParentRequestListener() {
        if (parentRequestListener != null) return
        parentRequestListener = TimeRequests.listenForParent(this) { requests ->
            pendingTimeRequests = requests.filter { it.isPending }
            val ids = pendingTimeRequests.map { it.id }.toSet()
            if (ids != lastPendingRequestIds) {
                lastPendingRequestIds = ids
                if (screen == Screen.PARENT_HOME) showParentHome()
            }
        }
    }

    /**
     * Child: parent reply/bonus for messages sent from this device.
     * TimeRequests applies a granted bonus once and notifies; this
     * surfaces it and refreshes the child home balance.
     */
    private fun ensureChildRequestListener() {
        ensureRingListener()
        if (childRequestListener != null) return
        val deviceId = FamilyAuth.pairedDeviceId(this) ?: return
        childRequestListener = TimeRequests.listenForChild(this, deviceId) { request ->
            val body = buildString {
                if (request.status == TimeRequests.STATUS_GRANTED &&
                    request.bonusMinutes > 0
                ) {
                    append("보너스 ${request.bonusMinutes}분이 추가됐어요!")
                }
                if (request.replyText.isNotBlank()) {
                    if (isNotEmpty()) append(" ")
                    append(request.replyText)
                }
                if (isEmpty()) append("부모님이 요청을 확인하셨어요.")
            }
            Toast.makeText(this, "부모님 답장 · $body", Toast.LENGTH_LONG).show()
            if (screen == Screen.CHILD_HOME) showChildHome()
        }
    }

    /**
     * Child device: parent "벨소리 울리기" commands (#191). The guard
     * service registers the same listener for when the app is closed;
     * DeviceRinger dedupes by request id. Here we only add the
     * foreground stop dialog.
     */
    private fun ensureRingListener() {
        if (ringListener != null) return
        ringListener = DeviceCommands.listenForRing(this) { ringing, byName ->
            if (ringing) {
                if (ringDialog?.isShowing != true) {
                    ringDialog = AlertDialog.Builder(this, R.style.DapulgoDialog)
                        .setTitle("기기 찾기 중이에요")
                        .setMessage(
                            "${byName}님이 벨소리 울리기를 눌렀어요. " +
                                "1분 뒤 자동으로 꺼져요.",
                        )
                        .setPositiveButton("벨소리 끄기") { _, _ ->
                            DeviceRinger.stopLocal(this)
                        }
                        .setCancelable(false)
                        .show()
                    // Auto-stop (60s) or notification stop leaves no
                    // callback here; close the dialog with the ring.
                    mainHandler.postDelayed({
                        if (!DeviceRinger.isRinging) {
                            ringDialog?.dismiss()
                            ringDialog = null
                        }
                    }, DeviceRinger.RING_MS + 1_000L)
                }
            } else {
                ringDialog?.dismiss()
                ringDialog = null
            }
        }
    }

    /** One pending time-request card: reply text and/or bonus grant. */
    private fun timeRequestCard(request: TimeRequests.TimeRequest): LinearLayout {
        val card = card(fill = COLOR_ACCENT_BG, stroke = COLOR_ACCENT_BORDER)
        val whenText = if (request.createdAtMs > 0) {
            SimpleDateFormat("MM/dd HH:mm", Locale.KOREAN)
                .format(Date(request.createdAtMs))
        } else {
            ""
        }
        card.addView(
            text(
                " ${request.childName}의 시간 요청" +
                    if (whenText.isNotEmpty()) " · $whenText" else "",
                17f, COLOR_INK, bold = true,
            ).withBottomMargin(4),
        )
        card.addView(text(request.message, 16f, COLOR_INK).withBottomMargin(10))
        val replyInput = labeledInput(
            card, "답장 (비워도 돼요)", "", numeric = false, last = true,
        )
        val buttonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(10)
            }
        }
        buttonRow.addView(
            compactButton("답장 보내기", heightDp = 40) {
                val reply = replyInput.text.toString().trim()
                if (reply.isEmpty()) {
                    Toast.makeText(this, "답장 내용을 입력해 주세요.", Toast.LENGTH_LONG)
                        .show()
                    return@compactButton
                }
                TimeRequests.reply(
                    this, request, reply, currentActor().second,
                ) { result ->
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    if (result.ok) showParentHome()
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) },
        )
        buttonRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), 1)
        })
        buttonRow.addView(
            compactButton("보너스 주기", heightDp = 40) {
                bonusDialog(
                    request.childId, request.childName,
                    request = request,
                    replyText = replyInput.text.toString(),
                )
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) },
        )
        buttonRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), 1)
        })
        buttonRow.addView(
            compactButton("닫기", heightDp = 40) {
                TimeRequests.dismiss(
                    this, request, currentActor().second,
                ) { result ->
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    if (result.ok) showParentHome()
                }
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) },
        )
        card.addView(buttonRow)
        return card
    }

    /** Child home: type a message to the parents in-app (not SMS). */
    private fun parentMessageDialog() {
        val child = activeChild()
        val deviceId = FamilyAuth.pairedDeviceId(this)
        if (deviceId == null || FirebaseSync.familyId(this) == null) {
            Toast.makeText(
                this,
                "아직 부모님과 연결되지 않았어요. 먼저 부모와 연결하기(페어링)를 끝내 주세요.",
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val input = labeledInput(
            form, "부모님께 보낼 내용",
            "엄마/아빠, 시간 조금만 더 주세요!",
            numeric = false, last = true,
        )
        // Rules check the parent-registered child id bound to this
        // device; prefer it over a locally registered profile id.
        val boundChildIds = FamilyAuth.pairedChildIds(this)
        val sendChildId = if (boundChildIds.isEmpty() || child.id in boundChildIds) {
            child.id
        } else {
            boundChildIds.first()
        }
        AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("부모님께 메시지 보내기")
            .setView(form)
            .setPositiveButton("보내기") { _, _ ->
                TimeRequests.send(
                    this, sendChildId, child.name, deviceId,
                    input.text.toString(),
                ) { result ->
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("취소", null).show()
    }

    private fun showParentHome() {
        backStack.clear()
        navTab = "home"
        RemainingTimeNotification.cancel(this)
        ensureParentRequestListener()
        // 문제풀이 부모 알림 (2026-12-26): default on, off switch in
        // 공통 설정. Starting from the parent home (foreground)
        // satisfies the FGS start restrictions; the service then
        // keeps listening with the app closed.
        if (ParentQuizAlerts.enabled(this) &&
            Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                4107,
            )
        }
        ParentQuizAlerts.startIfEnabled(this)
        // 입출입 알림도 기본 켜짐 (2026-12-26 가족 장소): 한 부모가
        // 추가한 가족 장소를 다른 부모도 같이 받도록 부모 홈
        // 진입에서 함께 시작한다.
        ParentPlaceAlerts.startIfEnabled(this)
        autoSyncNow("parent-home")
        screen = Screen.PARENT_HOME
        stopSpeaking(); onHome = false
        val layout = screenLayout()
        val family = familyAdmin()
        val snap = UsageMeter.snapshot(this)
        val ledger = snap.ledger

        // In-app time requests from children: reply / bonus right here.
        for (request in pendingTimeRequests) {
            layout.addView(timeRequestCard(request))
        }

        val selectedId = ParentHomeModel.correctedSelection(
            family.children.map { it.id },
            prefs().getString(KEY_LAST_SELECTED_CHILD, null),
        )
        if (selectedId == null) {
            val empty = homeCard()
            empty.addView(mascot(R.drawable.mascot_default, COLOR_PINK_BG, sizeDp = 96))
            empty.addView(
                text("아직 등록된 자녀가 없어요", 18f, COLOR_INK, bold = true, center = true)
                    .withBottomMargin(12),
            )
            // Child first (user rule 2026-12-23): no pairing a child
            // device before a child exists to pair it to.
            empty.addView(
                text(
                    "먼저 아이를 추가해 주세요. 자녀가 있어야 기기를 페어링할 수 있어요.",
                    14f, COLOR_MUTED, center = true,
                ).withBottomMargin(12),
            )
            empty.addView(primaryButton("+ 아이 추가") { addChildAfterRestore() })
            layout.addView(empty)
            setContentView(screenWithBottom(layout, null))
            startParentHomeTick()
            return
        }
        prefs().edit().putString(KEY_LAST_SELECTED_CHILD, selectedId).apply()
        val index = family.children.indexOfFirst { it.id == selectedId }
        val managed = family.children[index]
        fun move(delta: Int) {
            val next = family.children[
                ParentHomeModel.wrapIndex(index, delta, family.children.size)
            ]
            prefs().edit().putString(KEY_LAST_SELECTED_CHILD, next.id).apply()
            cardSlideFrom = delta
            showParentHome()
        }

        // Pager chrome: arrows + dots (swipe alone is never required).
        if (family.children.size > 1) {
            val pagerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            family.children.forEachIndexed { i, child ->
                pagerRow.addView(
                    text(
                        if (i == index) "●" else "○", 11f,
                        if (i == index) COLOR_PRIMARY else COLOR_BORDER,
                        center = true,
                    )
                        .apply {
                            contentDescription = "${child.name} 카드로 이동"
                            setPadding(dp(10), dp(8), dp(10), dp(8))
                            isClickable = true
                            setOnClickListener {
                                prefs().edit()
                                    .putString(KEY_LAST_SELECTED_CHILD, child.id).apply()
                                showParentHome()
                            }
                        },
                )
            }
            layout.addView(pagerRow.withBottomMargin(10))
        }

        // Swipe container: children consume touches, so intercept a
        // clear horizontal drag before they see it (v0.10.6 fix).
        val cardBox = object : LinearLayout(this) {
            private var downX = 0f
            private var downY = 0f
            override fun onInterceptTouchEvent(event: android.view.MotionEvent): Boolean {
                when (event.action) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        downX = event.x; downY = event.y
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        val dx = event.x - downX
                        val dy = event.y - downY
                        if (family.children.size > 1 &&
                            kotlin.math.abs(dx) > dp(28) &&
                            kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f
                        ) return true
                    }
                }
                return super.onInterceptTouchEvent(event)
            }
            override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
                when (event.action) {
                    android.view.MotionEvent.ACTION_MOVE -> {
                        // Card follows the finger at reduced travel.
                        if (family.children.size > 1) {
                            translationX = (event.x - downX) * 0.35f
                        }
                    }
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        val dx = event.x - downX
                        if (family.children.size > 1 &&
                            kotlin.math.abs(dx) > dp(48)
                        ) {
                            val delta = if (dx < 0) 1 else -1
                            animate()
                                .translationX(-delta * dp(72).toFloat())
                                .alpha(0.35f)
                                .setDuration(140)
                                .withEndAction { move(delta) }
                                .start()
                        } else {
                            animate().translationX(0f).setDuration(160).start()
                        }
                        return true
                    }
                }
                return true
            }
        }.apply { orientation = LinearLayout.VERTICAL }

        // Box 1: 슬림 헤더 카드 + 오늘 남은 시간 카드 (확정 시안).
        val device = family.deviceProfileFor(managed.id)
        val balanceMin = ledger.balanceMinutes(managed.id)
        val breakdown = snap.wallet.childTimeBreakdown(managed.id, balanceMin)
        val walletChild = snap.wallet.child(managed.id)
        val linked = family.devices.filter { !it.revoked && managed.id in it.childIds }
        val pairedLinked = ChildPairingFlow.pairedDevices(
            family.devices, managed.id, remoteHeartbeats.keys,
        )
        val thisDeviceLinked = FamilyAuth.pairedDeviceId(this)
            ?.let { pairedId -> linked.any { it.id == pairedId } } == true
        val remoteLast = linked.mapNotNull { remoteHeartbeats[it.id] }
            .maxOrNull()
        val localLast = if (thisDeviceLinked) {
            GuardState.lastHeartbeatAt(this).takeIf { it > 0 }
        } else {
            null
        }
        val badgeLast = listOfNotNull(remoteLast, localLast).maxOrNull()
        val badgeHeartbeat = if (badgeLast != null) {
            Heartbeat.status(
                HeartbeatConfig(GuardState.heartbeatIntervalMinutes(this)),
                badgeLast,
                System.currentTimeMillis(),
            )
        } else {
            null
        }
        ensureParentLocationListeners(linked.map { it.id })

        val headerCard = homeCard()
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(
            text(
                managed.name.take(1), 20f, COLOR_PRIMARY_DARK,
                bold = true, center = true,
            ).apply {
                gravity = Gravity.CENTER
                background = rounded(COLOR_SELECTED_BG, null, 999)
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                    .apply { rightMargin = dp(12) }
            },
        )
        val headerText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        headerText.addView(
            text(
                "${managed.name} · ${managed.gradeLabel}",
                19f, COLOR_INK, bold = true,
            ).apply { maxLines = 1 },
        )
        headerText.addView(
            text(
                "난이도 ${managed.level}단계 · " + when {
                    pairedLinked.isNotEmpty() ->
                        pairedLinked.joinToString(", ") { it.name }
                    linked.isNotEmpty() -> "아직 연결 안 됨"
                    else -> "연결된 기기 없음"
                },
                13f, COLOR_MUTED,
            ).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
        )
        headerRow.addView(headerText)
        headerRow.addView(
            connectionBadgeView(
                ParentHomeModel.connectionBadge(pairedLinked.size, badgeHeartbeat),
                badgeLast,
            ),
        )
        headerCard.addView(headerRow)
        if (pairedLinked.isEmpty()) {
            headerCard.addView(
                primaryButton("자녀 기기 연결하기") {
                    afterParentDialog = { showParentHome() }
                    approvePairingDialog(preselectChildId = managed.id)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(48))
                        .apply { topMargin = dp(10) }
                },
            )
        }
        cardBox.addView(headerCard)

        val info = homeCard()
        val remainingHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        remainingHead.addView(
            text("오늘 남은 시간", 16f, COLOR_INK, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                maxLines = 1
            },
        )
        val usedTodaySec = walletChild?.usedTodaySec ?: 0
        if (usedTodaySec > 0) {
            remainingHead.addView(
                text(
                    "오늘 사용 ${minuteLabel(usedTodaySec)}",
                    13f, COLOR_MUTED,
                ).apply { maxLines = 1 },
            )
        }
        info.addView(remainingHead)
        info.addView(
            text(
                "${minuteLabel(breakdown.totalSec, ceil = true)} 남음",
                42f, COLOR_PRIMARY_DARK, bold = true,
            ).apply { maxLines = 1 }.withBottomMargin(6),
        )
        val parentPoolSec =
            breakdown.baseSec + breakdown.bonusSec + breakdown.carriedSec
        if (parentPoolSec > 0) {
            info.addView(
                progressBar(
                    breakdown.totalSec.coerceIn(0, parentPoolSec),
                    parentPoolSec,
                ).withBottomMargin(12),
            )
        }
        val todayPenaltySec = ledger.penaltySecOn(managed.id, todayKey())
        info.addView(
            infoColumns(
                listOf(
                    "기본시간" to minuteLabel(breakdown.baseSec),
                    "보너스" to minuteLabel(breakdown.bonusSec),
                    "오늘 벌점" to if (todayPenaltySec > 0) {
                        "-${minuteLabel(todayPenaltySec)}"
                    } else {
                        "0분"
                    },
                ),
            ),
        )
        // 보너스 상세 1줄 고정 4열 (0분 포함, 확정 시안 추가):
        // 문제 | 부모 | 도전 | 기타
        val bonusParts = bonusSourceMinutes(managed.id, ledger, walletChild)
        info.addView(
            infoColumns(
                listOf(
                    "문제" to "${bonusParts[0]}분",
                    "부모" to "${bonusParts[1]}분",
                    "도전" to "${bonusParts[2]}분",
                    "기타" to "${bonusParts[3]}분",
                ),
            ),
        )
        if (breakdown.carriedSec > 0) {
            info.addView(
                text(
                    "지난번 남은 ${minuteLabel(breakdown.carriedSec)} 포함",
                    13f, COLOR_MUTED,
                ).apply { maxLines = 1 }.withBottomMargin(8),
            )
        }
        val deviceOpenSec = UsageMeter.deviceOpenRemainingSec(snap, device.id)
        if (deviceOpenSec > 0) {
            info.addView(
                text(
                    "이 기기 임시 열림 ${minuteLabel(deviceOpenSec)} (자녀 시간과 별도)",
                    13f, COLOR_MUTED,
                ).apply { maxLines = 1 }.withBottomMargin(8),
            )
        }
        val infoButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        infoButtons.addView(
            primaryButton("보너스 주기") { bonusDialog(managed.id, managed.name) }
                .apply {
                    textSize = 15f
                    layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                },
        )
        infoButtons.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), 1)
        })
        infoButtons.addView(
            outlineButton("벌점 주기", COLOR_DANGER) {
                penaltyDialog(managed.id, managed.name)
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f) },
        )
        infoButtons.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), 1)
        })
        infoButtons.addView(
            outlineButton("아이 화면 ›", 0xFF3182F6.toInt()) {
                previewChildId = managed.id; activeChildId = managed.id
                showChildHome()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f) },
        )
        info.addView(infoButtons)
        cardBox.addView(info)

        // Box 2: 오늘 문제풀이 카드 (확정 시안).
        val stats = ParentHomeModel.todayStats(ledger, managed.id, todayKey())
        val historyBox = homeCard()
        historyBox.addView(
            text("오늘 문제풀이", 17f, COLOR_INK, bold = true)
                .withBottomMargin(10),
        )
        historyBox.addView(
            infoColumns(
                listOf(
                    "풀이" to "${stats.sessions}회",
                    "문항" to "${stats.questions}문제",
                    "정답" to "${stats.correct}개",
                    "획득" to "+${stats.creditedMinutes}분",
                ),
            ),
        )
        historyBox.addView(moveRow("풀이·사용·위치 이력 보기") {
            goDeeper({ showParentHome() }) { showChildHistory(managed.id) }
        })
        cardBox.addView(historyBox)

        // Box 3: {자녀} 기기 정보 카드 (2026-12-26 사용자 제안).
        // 연결 기기마다 현재 위치(장소 안이면 장소명, 밖이면 동
        // 단위 주소)와 배터리 잔량·충전 여부를 함께 보여준다.
        // 앱별 사용시간·기기별 기본시간은 이 카드에 다음 단계로
        // 붙인다 (총 기본시간을 기기별로 나눠 쓰는 구조 대비).
        val deviceCard = homeCard()
        val deviceHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        deviceHead.addView(
            text(
                "${managed.name} 기기 정보", 15f, COLOR_INK, bold = true,
            ).apply {
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        deviceHead.addView(
            outlineButton("지도 보기 ›", 0xFF3182F6.toInt()) {
                showParentLocation(managed.id)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(118), dp(44))
            },
        )
        deviceCard.addView(deviceHead)
        if (linked.isEmpty()) {
            deviceCard.addView(
                text(
                    "연결된 기기가 없어요", 13f, COLOR_MUTED,
                ).apply { maxLines = 1 },
            )
        }
        linked.forEach { linkedDevice ->
            val fix = parentLocationLatest[linkedDevice.id]
            val line = if (fix == null) {
                "${linkedDevice.name}\n" +
                    "아직 확인된 위치·배터리가 없어요 " +
                    "(자녀 앱 업데이트와 위치 수집을 확인해 주세요)"
            } else {
                val sameDay = LocationPolicy.dayKey(fix.recordedAtMs) ==
                    LocationPolicy.dayKey(System.currentTimeMillis())
                val time = SimpleDateFormat(
                    if (sameDay) "HH:mm" else "MM/dd HH:mm",
                    Locale.KOREAN,
                ).format(Date(fix.recordedAtMs))
                val placeName = parentPlaces.firstOrNull { place ->
                    LocationPolicy.distanceM(
                        place.lat, place.lng, fix.lat, fix.lng,
                    ) <= place.radiusM
                }?.name
                // 장소 안이면 장소명, 밖이면 동 단위 주소. 주소는
                // 비동기 변환이라 처음엔 '주소 확인 중'으로 두고
                // 변환이 끝나면 홈을 다시 그린다.
                val where = placeName
                    ?: homeAddressFor(fix.lat, fix.lng)
                    ?: "주소 확인 중"
                val battery = fix.batteryLevel?.let { level ->
                    "배터리 $level%" +
                        if (fix.batteryCharging) " (충전 중)" else ""
                } ?: "배터리 아직 없음"
                "${linkedDevice.name}\n" +
                    "위치 $where · $battery · $time 확인"
            }
            deviceCard.addView(
                text(line, 13f, COLOR_MUTED).apply {
                    maxLines = 2
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                        .apply { topMargin = dp(8) }
                },
            )
        }
        // 오늘 사용 요약은 이미 동기화되는 usedTodaySec로 바로
        // 보여준다. 앱별 사용시간은 자녀 기기 수집 자체가 아직
        // 없어 다음 단계로 남긴다 (없는 데이터를 지어내지 않음).
        deviceCard.addView(
            text(
                "오늘 사용 ${minuteLabel(usedTodaySec)}" +
                    " · 앱별 사용시간은 아직 수집하지 않아요.",
                12f, COLOR_MUTED,
            ).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { topMargin = dp(8) }
            },
        )
        cardBox.addView(deviceCard)
        layout.addView(cardBox)
        if (cardSlideFrom != 0) {
            val from = cardSlideFrom
            cardSlideFrom = 0
            cardBox.translationX = from * dp(72).toFloat()
            cardBox.alpha = 0.35f
            cardBox.animate().translationX(0f).alpha(1f)
                .setDuration(200).start()
        }

        // 확인 할 일: anomalies only. The sync-backlog item was
        // removed from the parent home (2026-12-24 user); sync state
        // stays visible in 개발자 설정.
        val anomalies = ParentHomeModel.anomalyCount(
            GuardState.events(this),
            System.currentTimeMillis() - 24 * 60 * 60 * 1000L,
        )
        if (anomalies > 0) {
            layout.addView(sectionLabel("확인할 일"))
            layout.addView(
                secondaryButton("이상 의심 ${anomalies}건 확인") {
                    startActivity(Intent(this, GuardSettingsActivity::class.java))
                }.withBottomMargin(8),
            )
        }
        if (parentSessionOnChildDevice) {
            layout.addView(secondaryButton("부모 설정 끝내기 (자녀 화면으로)") {
                showDeviceHome()
            })
        }
        setContentView(screenWithBottom(layout, null))
        // #195: keep remaining time live while this screen is open.
        startParentHomeTick()
    }

    /** This-device heartbeat line; never dressed up as a remote child. */
    private fun heartbeatLine(): String {
        val interval = GuardState.heartbeatIntervalMinutes(this)
        val last = GuardState.lastHeartbeatAt(this)
        val status = Heartbeat.status(
            HeartbeatConfig(interval),
            if (last > 0) last else null,
            System.currentTimeMillis(),
        )
        val label = when (status) {
            HeartbeatStatus.NORMAL -> " 정상"
            HeartbeatStatus.DELAYED -> " 지연"
            HeartbeatStatus.UNVERIFIABLE -> " 확인 불가"
        }
        val lastText = if (last > 0) {
            SimpleDateFormat("HH:mm", Locale.KOREAN).format(Date(last))
        } else {
            "기록 없음"
        }
        val (appliedMin, _) = GuardState.heartbeatApplied(this)
        val appliedNote = if (appliedMin in 1..Int.MAX_VALUE && appliedMin != interval) {
            " · 적용 대기 (기기 ${appliedMin}분)"
        } else {
            ""
        }
        return "$label · 이 기기 기준 마지막 확인 $lastText · 주기 ${interval}분$appliedNote"
    }

    /**
     * Automatic two-way sync (v0.10.31 P0). Before this, uploads ran
     * only from the developer-settings manual button and the ledger
     * never downloaded, so parent and child balances silently
     * diverged. Throttled to once per 15s per process; study /
     * pairing / bonus callers reset the throttle for immediacy.
     * Failures are recorded by [FirebaseSync] for diagnosis and
     * never block the screen.
     */
    private fun autoSyncNow(reason: String) {
        val now = System.currentTimeMillis()
        if (autoSyncInFlight) {
            // v0.10.34: a bonus granted (or study finished) while a
            // sync was already running used to be dropped entirely —
            // the new ledger entry waited for some later trigger that
            // might never come while the app stayed open. Queue one
            // rerun instead; it starts as soon as this run finishes.
            pendingAutoSyncReason = reason
            return
        }
        if (now - lastAutoSyncMs < 15_000L) {
            // #18 P2-18: a call inside the 15s throttle used to be dropped
            // entirely. Queue it and fire once the window expires.
            pendingAutoSyncReason = reason
            if (pendingThrottleRun == null) {
                val waitMs = (15_000L - (now - lastAutoSyncMs)).coerceAtLeast(1L)
                val run = Runnable {
                    pendingThrottleRun = null
                    if (autoSyncInFlight) return@Runnable
                    val pending = pendingAutoSyncReason
                    pendingAutoSyncReason = null
                    if (pending != null) {
                        lastAutoSyncMs = 0L
                        autoSyncNow(pending)
                    }
                }
                pendingThrottleRun = run
                mainHandler.postDelayed(run, waitMs)
            }
            return
        }
        pendingThrottleRun?.let { mainHandler.removeCallbacks(it) }
        pendingThrottleRun = null
        if (!FirebaseSync.isConfigured(this)) return
        val fid = FirebaseSync.familyId(this) ?: return
        autoSyncInFlight = true
        lastAutoSyncMs = now
        // #198: publish my PIN record if it changed (parent device).
        syncOwnParentPin()
        ensureLocalPairedDevice()
        val pairedId = FamilyAuth.pairedDeviceId(this)
        if (pairedId != null) {
            FirebaseSync.sendHeartbeat(
                this, pairedId, reason,
                GuardState.heartbeatIntervalMinutes(this),
            )
            GuardState.heartbeat(this, now)
        }
        val snap = UsageMeter.snapshot(this)
        val docs = SyncPlan.pendingDocuments(
            familyId = fid,
            ledger = snap.ledger,
            wallet = snap.wallet,
            lockEvents = GuardState.events(this),
            deviceId = pairedId
                ?: GuardState.activeDeviceId(this) ?: activeDeviceId,
            syncedIds = FirebaseSync.syncedIds(this),
            history = loadStudyHistory(),
        )
        // Upload, ledger download and heartbeat download run in
        // parallel (v0.10.34): chaining the downloads inside the
        // upload callback meant one slow/failed upload also blocked
        // receiving a parent bonus on the child device.
        var branchesLeft = 7
        fun branchDone() {
            branchesLeft -= 1
            if (branchesLeft > 0) return
            autoSyncInFlight = false
            val pending = pendingAutoSyncReason
            pendingAutoSyncReason = null
            if (pending != null) {
                lastAutoSyncMs = 0L
                autoSyncNow(pending)
            }
        }
        // #5 P1-1: ledger merge and usage-delta apply are one logical
        // branch — deltas need the merged SPEND entries to separate the
        // static-bonus part from the ledger part, so apply only after
        // both downloads land.
        var walletBranchLeft = 2
        var ledgerRemote: List<RewardEntry>? = null
        var deltasRemote: List<UsageDelta>? = null
        fun applyWalletSync() {
            walletBranchLeft -= 1
            if (walletBranchLeft > 0) return
            var changed = false
            val ledger = ledgerRemote
            if (ledger == null) {
                // #5 review MEDIUM: ledger fetch failed (null ≠ empty) —
                // skip usage-delta apply this round so a delta's ledger
                // part is never deducted from static pools twice.
                branchDone()
                return
            }
            if (ledger.isNotEmpty()) {
                val (merged, fresh) = loadRewardLedger().mergedWith(ledger)
                if (fresh > 0) {
                    saveRewardLedger(merged)
                    changed = true
                }
            }
            val deltas = deltasRemote
            if (deltas != null && deltas.isNotEmpty()) {
                val appliedDeltas = UsageMeter.applyRemoteDeltas(this, deltas)
                if (appliedDeltas > 0) changed = true
            }
            if (changed) {
                WidgetUpdater.refreshAll(this)
                // A parent bonus merged from the ledger can release a
                // 0-minute lock (#1 P0-1).
                LockReconciler.reconcile(this)
                when (screen) {
                    Screen.PARENT_HOME -> showParentHome()
                    Screen.CHILD_HOME -> showChildHome()
                    else -> Unit
                }
            }
            branchDone()
        }
        FirebaseSync.uploadPending(this, docs) { branchDone() }
        FirebaseSync.fetchLedgerEntries(this) { remote ->
            ledgerRemote = remote
            applyWalletSync()
        }
        val usageDayKeys = listOf(
            todayKey(),
            RewardDayKey.of(System.currentTimeMillis() - 24 * 60 * 60 * 1000L),
        )
        FirebaseSync.fetchUsageDeltas(this, usageDayKeys) { deltas ->
            deltasRemote = deltas
            applyWalletSync()
        }
        FirebaseSync.fetchDeviceHeartbeats(this) { beats ->
            val changed = beats != remoteHeartbeats
            remoteHeartbeats = beats
            if (changed && screen == Screen.PARENT_HOME) {
                showParentHome()
            }
            branchDone()
        }
        // #6 P1-2: child device picks up the parent's base-time,
        // carryover and reward settings changes here.
        FamilyAuth.fetchChildrenPolicy(this) { applied ->
            if (applied > 0) {
                WidgetUpdater.refreshAll(this)
                LockReconciler.reconcile(this)
                when (screen) {
                    Screen.CHILD_HOME -> showChildHome()
                    Screen.PARENT_HOME -> showParentHome()
                    else -> Unit
                }
            }
            branchDone()
        }
        // #198: parent PIN records — a changed/departed parent's old
        // PIN stops working here once this lands.
        FamilyAuth.fetchParentPins(this) { branchDone() }
        // #7 P1-3: 문항별 상세·풀이노트·소요시간을 내려받아 부모 이력과 연결.
        FirebaseSync.fetchStudyHistory(this) { remote ->
            if (remote.isNotEmpty()) {
                val (merged, fresh) = loadStudyHistory().mergedWith(remote)
                if (fresh > 0) {
                    saveStudyHistory(merged)
                    when (screen) {
                        Screen.CHILD_HOME -> showChildHome()
                        Screen.PARENT_HOME -> showParentHome()
                        else -> Unit
                    }
                }
            }
            branchDone()
        }
        // 뮤즈 리뷰 HIGH 1: 자녀 기기가 attempts에 남긴 question_settings_applied 마커를
        // 부모 기기가 읽어 로컬 PENDING 질문 상태를 APPLIED로 병합한다.
        if (FamilyAuth.isParentSignedIn(this)) {
            FamilyAuth.fetchQuestionApplied(this) { changed ->
                if (changed > 0) {
                    when (screen) {
                        Screen.PARENT_HOME -> showParentHome()
                        else -> Unit
                    }
                }
                branchDone()
            }
        } else {
            branchDone()
        }
    }

    /**
     * Heal the child device's local registry (v0.10.34): installs
     * paired before this version never stored their own device, so
     * the child home showed the "연결된 기기 없음" fallback even
     * though pairing itself was fine. Fetch the parent-registered
     * record once and upsert it; no re-pairing needed.
     */
    private fun ensureLocalPairedDevice() {
        val pairedId = FamilyAuth.pairedDeviceId(this) ?: return
        if (pairedDeviceFetchInFlight) return
        val pairedChildIds = FamilyAuth.pairedChildIds(this)
        // Only heal when at least one parent-bound child exists locally
        // (a device record needs a linked child), and when the local
        // record is missing, revoked, or its childIds drifted from the
        // parent's binding (#4 P0-4).
        val family = familyAdmin()
        val knownPaired = pairedChildIds.filter { family.child(it) != null }
        if (knownPaired.isEmpty()) return
        val local = family.device(pairedId)
        val localMatches = local != null && !local.revoked &&
            knownPaired.all { it in local.childIds } &&
            (activeChildId !in knownPaired || activeChildId in local.childIds)
        if (localMatches) return
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastPairedDeviceFetchMs < PAIRED_DEVICE_FETCH_COOLDOWN_MS) return
        lastPairedDeviceFetchMs = nowMs
        pairedDeviceFetchInFlight = true
        FirebaseSync.fetchPairedDevice(this, pairedId) { remote ->
            pairedDeviceFetchInFlight = false
            if (remote != null) {
                val current = familyAdmin()
                val merged = current.withPairedDevice(remote)
                if (merged != current) {
                    saveFamilyAdmin(merged)
                    if (screen == Screen.CHILD_HOME) showChildHome()
                }
            }
        }
    }

    private fun pendingSyncCount(snap: UsageMeter.Snapshot): Int {
        val syncDeviceId = FamilyAuth.pairedDeviceId(this)
            ?: GuardState.activeDeviceId(this) ?: activeDeviceId
        return SyncPlan.pendingCount(
            ledger = snap.ledger,
            wallet = snap.wallet,
            lockEvents = GuardState.events(this),
            syncedIds = FirebaseSync.syncedIds(this),
            deviceId = syncDeviceId,
            history = loadStudyHistory(),
        )
    }

    /**
     * P07: grant bonus minutes to exactly this child (v0.10.7).
     * Amount chips + -5/+5 stepper + grant button in one custom view;
     * the old setMessage+setItems combo hid the amount list on Android,
     * so the parent could not see how much they were granting.
     * Time only — no allowance in the bonus grant.
     */
    private fun bonusDialog(
        childId: String,
        childName: String,
        request: TimeRequests.TimeRequest? = null,
        replyText: String = "",
    ) {
        var minutes = 10
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BG)
            setPadding(dp(20), dp(16), dp(20), dp(14))
        }
        root.addView(text("${childName} 보너스 지급", 20f, COLOR_INK, bold = true))
        root.addView(
            text("얼마를 줄까요?", 13f, COLOR_MUTED).withBottomMargin(8),
        )
        val preview = text("", 26f, COLOR_PRIMARY_DARK, bold = true, center = true)
        root.addView(preview.withBottomMargin(10))
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(8)
            }
        }
        val chipViews = mutableListOf<Pair<Int, TextView>>()
        fun render() {
            preview.text = "+${minutes}분"
            for ((value, view) in chipViews) {
                val selected = value == minutes
                view.setTextColor(if (selected) Color.WHITE else COLOR_PRIMARY_DARK)
                view.background = ripple(
                    if (selected) COLOR_PRIMARY else COLOR_SELECTED_BG, null, 999,
                )
            }
        }
        for ((index, value) in listOf(10, 20, 30, 60, 90).withIndex()) {
            if (index > 0) chipRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(6), -2)
            })
            val chipView = TextView(this).apply {
                text = "${value}분"
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
                setOnClickListener { minutes = value; render() }
            }
            chipViews += value to chipView
            chipRow.addView(chipView)
        }
        root.addView(chipRow)
        val stepperRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(10)
            }
        }
        stepperRow.addView(secondaryButton("-5분") {
            minutes = (minutes - 5).coerceAtLeast(5); render()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f) })
        stepperRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(6), -2)
        })
        stepperRow.addView(secondaryButton("+5분") {
            minutes = (minutes + 5).coerceAtMost(180); render()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f) })
        root.addView(stepperRow)
        lateinit var dialog: AlertDialog
        root.addView(primaryButton("보너스 지급하기") {
            val (actorUid, actorName) = currentActor()
            if (request == null) {
                // Direct grant (v0.10.31): record as a ledger CREDIT
                // so it uploads and the child device merges it into
                // its balance. The old wallet-only grant never left
                // the parent phone.
                val outcome = loadRewardLedger().credit(
                    sessionId = "bonus-" + java.util.UUID.randomUUID(),
                    childId = childId,
                    computedMinutes = minutes,
                    score = 0, totalQuestions = 0,
                    firstCorrect = 0, retryCorrect = 0,
                    practice = false,
                    createdAtMs = System.currentTimeMillis(),
                    dayKey = todayKey(),
                    actorUid = actorUid,
                    actorName = actorName,
                )
                if (outcome is RewardLedger.CreditResult.Credited) {
                    saveRewardLedger(outcome.ledger)
                }
                lastAutoSyncMs = 0L
                autoSyncNow("bonus")
            } else {
                UsageMeter.grantBonus(
                    this, childId, minutes, actorName = actorName,
                    ledgerEntryId = "bonus-request-" + request.id,
                    actorUid = actorUid,
                )
                lastAutoSyncMs = 0L
                autoSyncNow("bonus-request")
            }
            WidgetUpdater.refreshAll(this)
            dialog.dismiss()
            if (request != null) {
                // Answer the child's in-app request too: the child
                // device applies the same bonus once on receipt.
                TimeRequests.grant(
                    this, request, minutes, replyText, actorName,
                ) { result ->
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    showParentHome()
                }
            } else {
                Toast.makeText(
                    this, "보너스 ${minutes}분을 지급했어요.", Toast.LENGTH_SHORT,
                ).show()
                showParentHome()
            }
        }.withBottomMargin(8))
        root.addView(secondaryButton("취소") { dialog.dismiss() })
        render()
        dialog = showSizedDialog(root)
    }

    /** P06 minimum: this child's ledger history + penalty entry. */
    private fun showChildHistory(
        childId: String,
        selectedDay: String? = null,
        showAll: Boolean = false,
        filter: RecordFilter = RecordFilter.QUIZ,
    ) {
        navTab = "history"
        screen = Screen.PARENT_SUB
        stopSpeaking(); onHome = false
        val family = familyAdmin()
        val child = family.child(childId) ?: run { showParentHome(); return }
        val layout = screenLayout()
        layout.addView(subHeader("${child.name} 기록"))
        val day = selectedDay ?: todayKey()
        val activeFilter = if (filter == RecordFilter.BONUS_PENALTY ||
            filter == RecordFilter.USAGE ||
            filter == RecordFilter.LOCATION
        ) {
            filter
        } else {
            RecordFilter.QUIZ
        }
        layout.addView(historyDateBar(day, showAll) { picked, all ->
            showChildHistory(childId, picked, all, activeFilter)
        })
        // 기록 필터 밑줄 탭 (2026-12-25): 전체 탭은 빼고 간소하게
        // 풀이·보너스·감점·앱·사용만. 기본은 풀이.
        val filterTabs = listOf(
            RecordFilter.QUIZ,
            RecordFilter.BONUS_PENALTY,
            RecordFilter.USAGE,
            RecordFilter.LOCATION,
        )
        layout.addView(
            underlineTabs(
                listOf("풀이", "보너스·감점", "앱·사용", "위치"),
                filterTabs.indexOf(activeFilter),
            ) { index ->
                showChildHistory(childId, day, showAll, filterTabs[index])
            },
        )
        if (activeFilter == RecordFilter.LOCATION) {
            // 입출입 기록은 위치 탭에서 기록 탭 위치 하위탭으로
            // 옮겼다 (2026-12-26). 날짜 선택 기준은 다른 필터와 같다.
            if (historyPlaceChildId != childId) {
                historyPlaceListener?.remove()
                historyPlaceChildId = childId
                historyPlaceEvents = emptyList()
                historyPlaceListener =
                    LocationSync.listenChildEvents(this, childId) { events ->
                        if (events != historyPlaceEvents) {
                            historyPlaceEvents = events
                            if (navTab == "history") {
                                showChildHistory(
                                    childId, day, showAll,
                                    RecordFilter.LOCATION,
                                )
                            }
                        }
                    }
            }
            layout.addView(sectionLabel("입출입 기록"))
            val events = historyPlaceEvents
                .filter { showAll || RewardDayKey.of(it.recordedAtMs) == day }
                .sortedByDescending { it.recordedAtMs }
                .take(50)
            if (events.isEmpty()) {
                layout.addView(
                    text(
                        "아직 입출입 기록이 없어요. 장소 알림을 켜면 " +
                            "도착·출발이 여기 쌓여요.",
                        15f, COLOR_MUTED,
                    ).withBottomMargin(8),
                )
            } else {
                for (event in events) {
                    val whenText = SimpleDateFormat(
                        "MM/dd HH:mm", Locale.KOREAN,
                    ).format(Date(event.recordedAtMs))
                    val verb = if (event.type == "enter") "도착" else "출발"
                    val row = plainSection()
                    row.addView(
                        statusPill(
                            if (event.type == "enter") "도착" else "출발",
                            COLOR_SELECTED_BG, COLOR_PRIMARY_DARK,
                        ).withBottomMargin(6),
                    )
                    row.addView(
                        text(
                            "${event.placeName} $verb",
                            15f, COLOR_INK, bold = true,
                        ).withBottomMargin(4),
                    )
                    row.addView(text(whenText, 13f, COLOR_MUTED))
                    layout.addView(row)
                    layout.addView(dividerView())
                }
            }
            setContentView(screenWithBottom(layout, null))
            return
        }
        val allEntries = loadRewardLedger().entries
            .filter {
                it.childId == childId && (showAll || it.dayKey == day) &&
                    RecordFilters.matches(it, activeFilter)
            }
            .sortedByDescending { it.createdAtMs }
        val entries = allEntries.take(30)
        // Summary totals cover the whole selection (전체기간 포함),
        // not only the 30 rows shown below.
        val earnedMin = allEntries
            .filter { it.kind == RewardEntryKind.CREDIT && !it.practice }
            .sumOf { it.creditedMinutes }
        val usedMin = allEntries
            .filter {
                it.kind == RewardEntryKind.SPEND ||
                    it.kind == RewardEntryKind.PENALTY
            }
            .sumOf { it.creditedMinutes }
        val quizCount = allEntries.count { it.totalQuestions > 0 }
        // 요약 줄: 박스 없이 글자 3열 + 얇은 세로 구분선.
        layout.addView(
            infoColumns(
                listOf(
                    "받은 시간" to "+${earnedMin}분",
                    "사용·벌점" to "-${usedMin}분",
                    "문제풀이" to "${quizCount}회",
                ),
            ),
        )
        layout.addView(dividerView())
        // 정책 변경·보너스 지급 기록도 이력 탭에서 다 본다
        // (2026-12-24 사용자: 보상 탭 변경 이력 삭제). 별도 섹션으로
        // 아래에 묻지 않고, 같은 날짜 기준(전체/날짜별)으로 최근
        // 기록 타임라인에 시간순으로 섞어 보여준다.
        val policyEntries = if (RecordFilters.policyRowVisible(activeFilter)) {
            family.historyFor(childId)
                .filter { showAll || RewardDayKey.of(it.updatedAtMs) == day }
        } else {
            emptyList()
        }
        layout.addView(sectionLabel("최근 기록"))
        if (entries.isEmpty() && policyEntries.isEmpty()) {
            layout.addView(
                text("아직 기록이 없어요.", 15f, COLOR_MUTED)
                    .withBottomMargin(8),
            )
        } else {
            val rows = mutableListOf<Pair<Long, View>>()
            for (entry in entries) {
                val whenText = SimpleDateFormat("MM/dd HH:mm", Locale.KOREAN)
                    .format(Date(entry.createdAtMs))
                val (kind, pillFill, pillInk) = when {
                    entry.sessionId.startsWith("challenge-") ->
                        Triple(" 도전문제", COLOR_ACCENT_BG, COLOR_ACCENT_INK)
                    entry.sessionId.startsWith("settle-") ->
                        Triple("06:00 정산", COLOR_SELECTED_BG, COLOR_PRIMARY_DARK)
                    entry.sessionId.startsWith("bonus-") ->
                        Triple("부모 보너스", COLOR_ACCENT_BG, COLOR_ACCENT_INK)
                    entry.sessionId.startsWith("parent-correct-") ->
                        Triple("부모 정답 처리", COLOR_MINT_BG, COLOR_MINT)
                    entry.sessionId.startsWith("parent-report-") ->
                        Triple("문제 신고", COLOR_TRACK, COLOR_MUTED)
                    entry.practice ->
                        Triple("연습(미지급)", COLOR_TRACK, COLOR_MUTED)
                    entry.kind == RewardEntryKind.SPEND ->
                        Triple("사용", COLOR_PINK_BG, COLOR_DANGER)
                    entry.kind == RewardEntryKind.PENALTY ->
                        Triple("벌점", COLOR_PINK_BG, COLOR_DANGER)
                    entry.totalQuestions > 0 && entry.score == 0 &&
                        entry.creditedMinutes == 0 ->
                        Triple("0점 · 보상 없음", COLOR_TRACK, COLOR_MUTED)
                    else -> Triple("문제풀이 보상", COLOR_MINT_BG, COLOR_MINT)
                }
                val amount = when {
                    entry.practice -> "0분"
                    entry.totalQuestions > 0 && entry.score == 0 &&
                        entry.creditedMinutes == 0 -> "0분"
                    entry.kind == RewardEntryKind.CREDIT &&
                        !entry.sessionId.startsWith("settle-") ->
                        "+${entry.creditedMinutes}분"
                    else -> "-${entry.creditedMinutes}분"
                }
                val record = if (entry.totalQuestions > 0) {
                    loadStudyHistory().records
                        .firstOrNull { it.sessionId == entry.sessionId }
                } else {
                    null
                }
                val detail = if (entry.totalQuestions > 0) {
                    "${entry.score}점 · 처음 정답 ${entry.firstCorrect} · " +
                        "다시 푼 정답 ${entry.retryCorrect} / ${entry.totalQuestions}문제" +
                        (record?.durationText?.let { " · 소요 $it" } ?: "")
                } else {
                    whenText
                }
                val row = plainSection()
                val rowTop = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                rowTop.addView(statusPill(kind, pillFill, pillInk))
                rowTop.addView(
                    text(amount, 18f, COLOR_INK, bold = true).apply {
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                        gravity = Gravity.END
                    },
                )
                row.addView(rowTop)
                // #198: bonus/penalty rows name the acting parent.
                val actorText = if (entry.actorName.isNotBlank()) {
                    " · ${entry.actorName}"
                } else {
                    ""
                }
                row.addView(
                    text(
                        (if (entry.totalQuestions > 0) {
                            "$whenText · $detail"
                        } else {
                            detail
                        }) + actorText,
                        14f, COLOR_MUTED,
                    ).withBottomMargin(6),
                )
                RecordFilters.capTrimNote(entry)?.let { note ->
                    row.addView(
                        text(note, 13f, COLOR_DANGER, bold = true)
                            .withBottomMargin(6),
                    )
                }
                if (entry.totalQuestions > 0) {
                    if (record != null) {
                        row.addView(
                            compactButton("문항별 보기", heightDp = 44) {
                                goDeeper({
                                    showChildHistory(childId, day, showAll, filter)
                                }) {
                                    showRecordDetail(record, parentMode = true)
                                }
                            },
                        )
                    } else {
                        row.addView(
                            text(
                                "문항별 기록은 자녀 기기에서 동기화되면 볼 수 있어요.",
                                13f, COLOR_MUTED,
                            ),
                        )
                    }
                }
                rows += entry.createdAtMs to row
            }
            for (entry in policyEntries) {
                val whenText = SimpleDateFormat("MM/dd HH:mm", Locale.KOREAN)
                    .format(Date(entry.updatedAtMs))
                val row = plainSection()
                row.addView(statusPill("지급·정책", COLOR_SELECTED_BG, COLOR_PRIMARY_DARK).withBottomMargin(6))
                row.addView(
                    text(entry.summary, 15f, COLOR_INK, bold = true)
                        .withBottomMargin(4),
                )
                row.addView(
                    text("$whenText · ${entry.updatedBy}", 13f, COLOR_MUTED),
                )
                rows += entry.updatedAtMs to row
            }
            for ((_, row) in rows.sortedByDescending { it.first }) {
                layout.addView(row)
                layout.addView(dividerView())
            }
        }
        layout.addView(
            textButton("벌점 주기") { penaltyDialog(childId, child.name) }.apply {
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(8)
                }
            },
        )
        setContentView(screenWithBottom(layout, null))
    }

    /**
     * P08 common settings: account, sync, devices/pairing, test mode,
     * deletion protection, heartbeat interval, child add/edit (the
     * only child-add entry point), family name, PIN, update check.
     * Child-scoped settings stay on the P02 card -> P04 path.
     */

    /** Small "?" that opens an explanation popup (user direction:
     * settings buttons stay short, explanations live behind "?"). */
    private fun helpIcon(title: String, body: String): TextView =
        TextView(this).apply {
            text = "?"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(COLOR_PRIMARY_DARK)
            gravity = Gravity.CENTER
            background = ripple(COLOR_SELECTED_BG, COLOR_BORDER, 12)
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            contentDescription = "$title 설명 보기"
            isClickable = true
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity, R.style.DapulgoDialog)
                    .setTitle(title)
                    .setMessage(body)
                    .setPositiveButton("알겠어요", null)
                    .show()
            }
        }

    /** Card/section title row with a trailing "?" help icon. */
    private fun titleWithHelp(
        title: String,
        helpTitle: String,
        helpBody: String,
        size: Float = 18f,
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        }
        addView(
            text(title, size, COLOR_INK, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        addView(helpIcon(helpTitle, helpBody))
    }

    private fun sectionLabelWithHelp(
        title: String,
        helpTitle: String,
        helpBody: String,
    ): LinearLayout = titleWithHelp(title, helpTitle, helpBody, size = 16f)

    /**
     * Common settings (2026-12-24 user screenshot + pickle spec):
     * one white rounded card per section, no menu floating outside
     * a card, and thin one-line rows with a pale divider and a
     * right-hand chevron instead of big full-width pill buttons.
     * Only the family-info save stays a (small) primary button,
     * inside its card. Logout / role switch keep their confirm
     * dialogs; a child row opens an edit/delete sheet.
     */

    /**
     * #206 설정 허브: 5분류 시간·문항·보상·위치·공통 (S2 순서).
     * 시간은 요일별 기본 시간·이월(showChildPolicy), 보상은 보상 방식·값(showParent),
     * 문항은 문제 수·도전 문제·출처 태그 전용 화면
     * (showParentQuestions, v0.10.55 분리). 위치는 수집 기능이 아직
     * 없어 준비 중 화면을 정직하게 보여준다. 공통은 기존 공통 설정.
     */
    private fun showParentSettingsHub(childId: String?) {
        // 상단 탭 방식 (2026-12-25): no list hub; 설정 opens on the
        // 시간 tab and the tab bar on each category screen switches
        // straight between 시간·문항·보상·위치·공통 (S2).
        if (childId != null) {
            showChildPolicy(childId)
        } else {
            showCommonSettings(null)
        }
    }

    /**
     * 위치 MVP 1단계: 네이버 지도·날짜별 경로·기기별 수집 스위치·
     * 실시간 요청은 전용 화면에서 연다. 지점·반경·입출입 알림은
     * 2단계다.
     */
    private fun showParentLocation(childId: String?, settingsMode: Boolean = false) {
        navTab = if (settingsMode) "settings" else "location"
        screen = Screen.PARENT_SUB
        stopSpeaking(); onHome = false
        val family = familyAdmin()
        val child = childId?.let { family.child(it) }
            ?: family.children.firstOrNull()
        val linked = if (child == null) {
            emptyList()
        } else {
            family.devices.filter { !it.revoked && child.id in it.childIds }
        }
        // 위치탭·설정-위치탭은 별도 Activity라 다른 탭(같은 화면
        // 교체)과 달리 슬라이드 전환이 보였다 (2026-12-26 사용자
        // 영상). 진입·복귀 모두 애니메이션을 끄고 즉시 바꾼다.
        startActivity(
            Intent(this, ParentLocationActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(ParentLocationActivity.EXTRA_CHILD_ID, child?.id ?: "")
                .putExtra(ParentLocationActivity.EXTRA_CHILD_NAME, child?.name ?: "자녀")
                .putExtra(
                    ParentLocationActivity.EXTRA_DEVICE_IDS,
                    linked.map { it.id }.toTypedArray(),
                )
                .putExtra(
                    ParentLocationActivity.EXTRA_DEVICE_NAMES,
                    linked.map { it.name }.toTypedArray(),
                )
                .putExtra(
                    ParentLocationActivity.EXTRA_ALL_CHILD_IDS,
                    family.children.map { it.id }.toTypedArray(),
                )
                .putExtra(
                    ParentLocationActivity.EXTRA_ALL_CHILD_NAMES,
                    family.children.map { it.name }.toTypedArray(),
                )
                .putExtra(
                    ParentLocationActivity.EXTRA_SETTINGS_MODE, settingsMode,
                ),
        )
        suppressActivityTransition(close = false)
    }

    /**
     * Activity 전환 애니메이션 끄기. FLAG_ACTIVITY_NO_ANIMATION만으로는
     * 기기/API에 따라 닫힐 때 애니메이션이 남을 수 있어, 시작·종료
     * 양쪽에서 명시적으로 0으로 막는다 (제미나이 보탬 2026-12-26).
     * API 34+는 overrideActivityTransition, 그 아래는
     * overridePendingTransition.
     */
    private fun suppressActivityTransition(close: Boolean) {
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(
                if (close) {
                    Activity.OVERRIDE_TRANSITION_CLOSE
                } else {
                    Activity.OVERRIDE_TRANSITION_OPEN
                },
                0,
                0,
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun showCommonSettings(childId: String? = null) {
        navTab = "settings"
        screen = Screen.PARENT_SUB
        stopSpeaking(); onHome = false
        val state = familyAdmin()
        val layout = screenLayout()
        layout.addView(subHeader("설정"))
        layout.addView(
            settingsTabs(
                childId ?: ParentHomeModel.correctedSelection(
                    state.children.map { it.id },
                    prefs().getString(KEY_LAST_SELECTED_CHILD, null),
                ),
                "공통",
            ),
        )

        // ---- 가족·기기 ----
        layout.addView(
            sectionLabelWithHelp(
                "가족·기기", "가족·기기",
                "구글 로그인으로 가족을 만들면 자녀 기기 페어링을 승인하고 " +
                    "자녀의 시간 요청 메시지를 받을 수 있어요.\n\n" +
                    "예시: 자녀 태블릿에 뜬 6자리 코드를 여기서 승인하면 " +
                    "그 기기가 우리 가족으로 연결돼요.",
            ),
        )
        val familyId = FirebaseSync.familyId(this)
        val familyCard = card()
        val accountStatus = when {
            !FirebaseSync.isConfigured(this) -> "Firebase 설정 없는 빌드예요."
            FamilyAuth.isParentSignedIn(this) ->
                "부모 로그인됨" +
                    (FamilyAuth.parentDisplayName(this)?.let { " · $it" } ?: "") +
                    (if (familyId != null) " · 가족 연결됨" else " · 가족 생성 전")
            else -> "부모 Google 로그인이 필요해요."
        }
        familyCard.addView(text(accountStatus, 15f, COLOR_MUTED).withBottomMargin(4))
        if (!FamilyAuth.isParentSignedIn(this)) {
            settingsRow(familyCard, "부모 Google 로그인", accent = true) {
                FamilyAuth.signInParent(this) { result ->
                    if (!result.ok) {
                        Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    } else {
                        val current = familyAdmin()
                        FamilyAuth.ensureFamily(this, current.familyName, current.children) { fam ->
                            Toast.makeText(this, fam.message, Toast.LENGTH_LONG).show()
                            showCommonSettings()
                        }
                    }
                }
            }
        } else {
            if (familyId == null) {
                settingsRow(familyCard, "가족 만들기", accent = true) {
                    val current = familyAdmin()
                    FamilyAuth.ensureFamily(this, current.familyName, current.children) { fam ->
                        Toast.makeText(this, fam.message, Toast.LENGTH_LONG).show()
                        showCommonSettings()
                    }
                }
            }
            settingsRow(familyCard, "자녀 기기 페어링") {
                if (familyAdmin().children.isEmpty()) {
                    Toast.makeText(
                        this, "먼저 아이를 추가해 주세요. 자녀가 있어야 기기를 페어링할 수 있어요.",
                        Toast.LENGTH_LONG,
                    ).show()
                    addChildAfterRestore()
                } else {
                    afterParentDialog = { showCommonSettings() }
                    approvePairingDialog()
                }
            }
            if (familyId != null) {
                settingsRow(familyCard, "배우자(공동 부모) 추가 승인") {
                    approveParentJoinDialog()
                }
            } else {
                val pendingJoin = FamilyAuth.pendingParentJoinCode(this)
                if (pendingJoin != null) {
                    familyCard.addView(
                        text("가입 요청 코드: $pendingJoin", 16f, COLOR_PRIMARY, bold = true)
                            .withBottomMargin(4),
                    )
                    settingsRow(familyCard, "가입 승인 확인", accent = true) {
                        FamilyAuth.checkParentJoin(this) { status ->
                            Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
                            showCommonSettings()
                        }
                    }
                }
                settingsRow(familyCard, "가족에 가입 요청하기 (배우자)") {
                    FamilyAuth.createParentJoinRequest(this) { status ->
                        Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
                        showCommonSettings()
                    }
                }
            }
        }
        settingsRow(
            familyCard, "기기 관리",
            value = "${state.devices.count { !it.revoked }}대",
        ) { goDeeper({ showCommonSettings() }) { showDeviceAdmin() } }
        if (FamilyAuth.isParentSignedIn(this) && familyId != null) {
            // #193: manual re-restore (data cleared, spouse joined, or
            // the automatic restore at login failed) and the
            // parent-confirmed duplicate/orphan cleanup screen.
            settingsRow(familyCard, "서버 자녀·기기 목록 복원") {
                FamilyAuth.restoreFamilyRoster(this) { restored, error ->
                    Toast.makeText(
                        this,
                        if (restored == null) {
                            "목록을 내려받지 못했어요. ${error ?: "네트워크를 확인해 주세요."}"
                        } else if (restored.restoredChildIds.isEmpty() &&
                            restored.restoredDeviceIds.isEmpty() &&
                            restored.removedArchivedChildIds.isEmpty()
                        ) {
                            "서버 목록과 이미 같아요."
                        } else {
                            "자녀 ${restored.restoredChildIds.size}명·기기 " +
                                "${restored.restoredDeviceIds.size}대를 복원했어요."
                        },
                        Toast.LENGTH_LONG,
                    ).show()
                    showCommonSettings()
                }
            }
            settingsRow(familyCard, "중복·보관 자녀 정리") {
                goDeeper({ showCommonSettings() }) { showChildCleanup() }
            }
        }
        layout.addView(familyCard)

        // ---- 등록된 자녀 ----
        layout.addView(
            sectionLabelWithHelp(
                "등록된 자녀 (${state.children.size}명)", "등록된 자녀",
                "자녀 프로필을 추가·수정·삭제해요. 요일별 기본 시간과 " +
                    "보상 같은 정책은 부모 홈의 자녀 카드에서 바꿔요.\n\n" +
                    "예시: 학년이 올라가면 자녀 행을 눌러 학년·난이도를 올려 주세요.",
            ),
        )
        val childrenCard = card()
        if (state.children.isEmpty()) {
            childrenCard.addView(
                text("아직 등록된 자녀가 없어요", 15f, COLOR_MUTED).withBottomMargin(4),
            )
        }
        for (child in state.children) {
            // #182: tap goes straight to the edit dialog; delete
            // lives inside it, no 수정/삭제 chooser first.
            settingsRow(
                childrenCard, child.name,
                value = "${child.gradeLabel} · 난이도 ${child.level}단계",
                colorName = child.colorName,
            ) { childEditDialog(child) }
        }
        settingsRow(childrenCard, "+ 아이 추가", accent = true) { addChildAfterRestore() }
        layout.addView(childrenCard)

        // ---- 가족 정보 ----
        layout.addView(
            sectionLabelWithHelp(
                "가족 정보", "가족 정보",
                "부모 홈 인사말과 가족 표시에 써요.\n\n" +
                    "예시: 보호자 이름을 '아빠'로 두면 \"안녕하세요, 아빠님\"으로 나와요.",
            ),
        )
        val nameCard = card()
        val familyInput = labeledInput(nameCard, "우리 가족 이름", state.familyName, numeric = false)
        val parentInput = labeledInput(
            nameCard, "보호자 이름 (별명)", state.parentName, numeric = false, last = true,
        )
        nameCard.addView(primaryButton("저장") {
            saveFamilyAdmin(
                familyAdmin().copy(
                    familyName = familyInput.text.toString().trim().ifBlank { "우리 가족" }.take(20),
                    parentName = parentInput.text.toString().trim().ifBlank { "부모님" }.take(20),
                ),
            )
            Toast.makeText(this, "저장했어요.", Toast.LENGTH_SHORT).show()
            showCommonSettings()
        }.apply {
            textSize = 15f
            minHeight = dp(42)
            layoutParams = LinearLayout.LayoutParams(-1, dp(42)).apply {
                topMargin = dp(10)
            }
        })
        layout.addView(nameCard)

        // ---- 알림 ----
        layout.addView(
            sectionLabelWithHelp(
                "알림", "알림",
                "자녀가 문제를 다 풀면 이 기기에 점수와 보상 시간 " +
                    "알림이 와요. 알림 표시가 떠 있는 동안 받아요.\n\n" +
                    "예시: 아이가 80점으로 마치면 '문제풀이 완료 · " +
                    "보상 +20분' 알림이 와요. 장소 도착·출발 알림은 " +
                    "위치 설정에서 따로 켜고 꺼요.",
            ),
        )
        val alertCard = card()
        val quizAlertSwitch = Switch(this).apply {
            text = "문제풀이 알림 받기"; textSize = 17f
            isChecked = ParentQuizAlerts.enabled(this@MainActivity)
            contentDescription = "문제풀이 알림 받기"
        }
        quizAlertSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked && Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(
                    android.Manifest.permission.POST_NOTIFICATIONS,
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    4107,
                )
            }
            ParentQuizAlerts.setEnabled(this, checked)
            Toast.makeText(
                this,
                if (checked) {
                    "문제풀이 알림을 켰어요. 알림 표시가 떠 있는 동안 받아요."
                } else {
                    "문제풀이 알림을 껐어요."
                },
                Toast.LENGTH_LONG,
            ).show()
        }
        alertCard.addView(quizAlertSwitch)
        layout.addView(alertCard)

        // ---- 모양 ----
        // Parent theme only; the child picks their own on the child
        // home (no PIN), stored under a separate local key.
        layout.addView(sectionLabel("모양"))
        val themeCard = card()
        settingsRow(
            themeCard, "테마",
            value = themeFor(parentRole = true).label,
        ) { themePickerDialog(parentRole = true) { showCommonSettings() } }
        layout.addView(themeCard)

        // ---- 앱·기타 ----
        // Rarely touched items (PIN change, device role) sit in this
        // last card (user direction 2026-12-23). No app-deletion
        // protection here: that is a child-device-only setting.
        layout.addView(
            sectionLabelWithHelp(
                "앱·기타", "앱·기타",
                "업데이트 확인과 개발자 설정, 부모 PIN 변경, 기기 역할 전환이 있어요.\n\n" +
                    "기기 역할은 부모 기기는 열면 부모 화면, 자녀 기기는 열면 자녀 화면이 " +
                    "나오는 고정 설정이에요. 기기를 다른 용도로 바꿀 때만 바꿔요. " +
                    "기록과 연결은 지워지지 않아요.",
            ),
        )
        val etcCard = card()
        settingsRow(
            etcCard, "업데이트 확인",
            value = "v${AppUpdater.currentVersionName(this)}",
        ) { checkForUpdate(manual = true) }
        // #198: each parent manages only their own PIN here.
        val myUid = FamilyAuth.parentUid(this)
        val myPinSet = when {
            myUid != null -> ParentPinGate.ownRecord(this, myUid) != null
            else -> ParentPinGate.isPinSet(this)
        }
        settingsRow(
            etcCard,
            if (myPinSet) "내 PIN 변경" else "내 PIN 설정",
            value = if (myPinSet) {
                "${currentActor().second} · 설정됨"
            } else {
                "자녀 기기에서 구분돼요"
            },
        ) { changePinDialog() }
        val role = deviceRole()
        settingsRow(
            etcCard, "기기 역할 전환",
            value = when (role) {
                ROLE_PARENT -> "부모 → 자녀"
                ROLE_CHILD -> "자녀 → 부모"
                else -> "미설정"
            },
        ) {
            if (role == null) {
                Toast.makeText(
                    this, "아직 기기 역할이 정해지지 않았어요.", Toast.LENGTH_LONG,
                ).show()
            } else {
                val other = if (role == ROLE_CHILD) ROLE_PARENT else ROLE_CHILD
                val otherLabel =
                    if (other == ROLE_CHILD) "자녀 기기로 바꾸기" else "부모 기기로 바꾸기"
                AlertDialog.Builder(this, R.style.DapulgoDialog)
                    .setTitle(otherLabel)
                    .setMessage(
                        "이 기기를 " +
                            (if (other == ROLE_CHILD) "자녀" else "부모") +
                            " 기기로 바꿀까요? 초기 설정부터 다시 진행해요. " +
                            "기록과 연결은 지워지지 않아요.",
                    )
                    .setPositiveButton("바꾸기") { _, _ ->
                        setDeviceRole(other)
                        prefs().edit().putBoolean(KEY_ONBOARDING_DONE, false)
                            .remove(KEY_ONBOARDING_STEP).apply()
                        parentSessionOnChildDevice = false
                        showDeviceHome()
                    }
                    .setNegativeButton("취소", null)
                    .show()
            }
        }
        settingsRow(etcCard, "개발자 설정") {
            goDeeper({ showCommonSettings() }) { showDeveloperSettings() }
        }
        layout.addView(etcCard)
        // ---- 계정 ----
        // Logout sits in its own section at the very bottom so it
        // cannot be mis-tapped next to device management
        // (pickle on-device check 2026-12-24).
        if (FamilyAuth.isParentSignedIn(this)) {
            layout.addView(sectionLabel("계정"))
            val accountCard = card()
            settingsRow(accountCard, "구글 로그아웃", danger = true) {
                confirmParentLogout { showCommonSettings() }
            }
            // #198: leaving deletes my PIN record first, so the old
            // PIN stops working on child devices after sync.
            if (FirebaseSync.familyId(this) != null) {
                settingsRow(accountCard, "가족 나가기", danger = true) {
                    confirmLeaveFamily()
                }
            }
            layout.addView(accountCard)
        }
        setContentView(screenWithBottom(layout, null))
    }
    /**
     * Developer/check buttons (sync, family ID, heartbeat) live apart
     * from everyday parent settings (user direction 2026-12-23).
     */
    private fun showDeveloperSettings() {
        navTab = "settings"
        screen = Screen.PARENT_SUB
        stopSpeaking(); onHome = false
        val snap = UsageMeter.snapshot(this)
        val familyId = FirebaseSync.familyId(this)
        val layout = screenLayout()
        layout.addView(subHeader("개발자 설정"))
        layout.addView(
            text(
                "개발·점검 과정에서 쓰는 버튼이에요. 평소에는 안 눌러도 돼요.",
                14f, COLOR_MUTED,
            ).withBottomMargin(12),
        )

        val pendingSync = pendingSyncCount(snap)
        val syncCard = card()
        syncCard.addView(
            titleWithHelp(
                "동기화", "동기화",
                "이 기기에 쌓인 학습·사용 기록을 가족으로 올려요. " +
                    "보통은 자동으로 올라가니, 대기 건수가 안 줄 때만 눌러 보세요.\n\n" +
                    "예시: 동기화 대기 3건이면 아직 안 올라간 기록이 3건 있다는 뜻이에요.",
            ),
        )
        val syncStatus = when {
            !FirebaseSync.isConfigured(this) ->
                "Firebase 설정 없는 빌드 · 동기화 대기 ${pendingSync}건"
            familyId == null ->
                "Firebase 연결됨 · 가족 연결 전 · 동기화 대기 ${pendingSync}건"
            else ->
                "동기화 대기 ${pendingSync}건" +
                    if (FirebaseSync.lastSyncMs(this) > 0) {
                        " · 마지막 동기화 " + SimpleDateFormat(
                            "MM/dd HH:mm", Locale.KOREAN,
                        ).format(Date(FirebaseSync.lastSyncMs(this)))
                    } else {
                        ""
                    }
        }
        syncCard.addView(text(syncStatus, 15f, COLOR_MUTED).withBottomMargin(8))
        FirebaseSync.lastError(this)?.let { error ->
            val at = FirebaseSync.lastErrorMs(this)
            val atText = if (at > 0) {
                SimpleDateFormat("MM/dd HH:mm", Locale.KOREAN)
                    .format(Date(at)) + " · "
            } else {
                ""
            }
            syncCard.addView(
                text(
                    " 마지막 동기화 실패: $atText$error",
                    14f, COLOR_DANGER,
                ).withBottomMargin(8),
            )
        }
        syncCard.addView(secondaryButton("지금 동기화") {
            val fid = FirebaseSync.familyId(this)
            if (!FirebaseSync.isConfigured(this)) {
                Toast.makeText(this, "이 빌드에는 Firebase 설정이 없어요.", Toast.LENGTH_LONG).show()
            } else if (fid == null) {
                Toast.makeText(this, "먼저 가족 ID를 연결해 주세요.", Toast.LENGTH_LONG).show()
            } else {
                val now = UsageMeter.snapshot(this)
                val docs = SyncPlan.pendingDocuments(
                    familyId = fid,
                    ledger = now.ledger,
                    wallet = now.wallet,
                    lockEvents = GuardState.events(this),
                    deviceId = FamilyAuth.pairedDeviceId(this)
                        ?: GuardState.activeDeviceId(this) ?: activeDeviceId,
                    syncedIds = FirebaseSync.syncedIds(this),
                    history = loadStudyHistory(),
                )
                Toast.makeText(this, "동기화 중… (${docs.size}건)", Toast.LENGTH_SHORT).show()
                FirebaseSync.uploadPending(this, docs) { result ->
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    showDeveloperSettings()
                }
            }
        })
        layout.addView(syncCard)

        val familyCard = card()
        familyCard.addView(
            titleWithHelp(
                "가족 ID", "가족 ID",
                "페어링이 안 될 때 쓰는 임시 연결이에요. 비우고 저장하면 " +
                    "연결이 해제돼요. 동기화 대기 기록은 지워지지 않아요.",
            ),
        )
        familyCard.addView(
            secondaryButton(if (familyId == null) "가족 ID 연결" else "가족 ID 바꾸기") {
                afterParentDialog = { showDeveloperSettings() }
                familyIdDialog()
            },
        )
        layout.addView(familyCard)

        val heartbeatCard = card()
        heartbeatCard.addView(
            titleWithHelp(
                "생존 확인 주기", "생존 확인 주기",
                "자녀 기기가 살아 있는지 확인하는 간격이에요. " +
                    "기준 시간 넘게 소식이 없으면 확인 불가로 표시돼요(자동 벌점 없음).\n\n" +
                    "예시: 30분 주기면 90분 넘게 공백일 때 확인 불가예요.",
            ),
        )
        heartbeatCard.addView(text(heartbeatLine(), 15f, COLOR_MUTED).withBottomMargin(4))
        val interval = GuardState.heartbeatIntervalMinutes(this)
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((presetIndex, preset) in HeartbeatConfig.PRESET_MINUTES.withIndex()) {
            presetRow.addView(
                compactButton("${preset}분") {
                    GuardState.setHeartbeatIntervalMinutes(this, preset)
                    Toast.makeText(this, "주기를 ${preset}분으로 저장했어요.", Toast.LENGTH_SHORT)
                        .show()
                    showDeveloperSettings()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
                        .apply {
                            if (presetIndex < HeartbeatConfig.PRESET_MINUTES.lastIndex) {
                                rightMargin = dp(4)
                            }
                        }
                },
            )
        }
        heartbeatCard.addView(presetRow.withBottomMargin(8))
        heartbeatCard.addView(
            text("현재 ${interval}분 주기예요. 위 버튼으로만 바꿔요.", 14f, COLOR_MUTED)
                .withBottomMargin(4),
        )
        layout.addView(heartbeatCard)

        // Diagnostics log (v0.10.32): whitelisted structured lines
        // only — no answers or personal data — copy/share in one tap
        // when the sync channel itself is down.
        val diagCard = card()
        diagCard.addView(
            titleWithHelp(
                "진단 로그", "진단 로그",
                "동기화·하트비트 성공/실패 같은 기록만 기기 안에 최근 " +
                    "200KB까지 쌓여요. 답안이나 개인정보는 남기지 않아요. " +
                    "문제가 있을 때 복사해서 보내 주시면 원인을 찾기 쉬워요.",
            ),
        )
        val diagText = DiagLog.exportText(this)
        val diagLines = diagText.lines().count { it.isNotBlank() }
        diagCard.addView(
            text(
                if (diagLines == 0) {
                    "아직 쌓인 진단 기록이 없어요."
                } else {
                    "진단 기록 ${diagLines}줄이 쌓여 있어요."
                },
                15f, COLOR_MUTED,
            ).withBottomMargin(8),
        )
        val diagRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        diagRow.addView(
            compactButton("로그 복사") {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE)
                    as? ClipboardManager
                clipboard?.setPrimaryClip(
                    ClipData.newPlainText("다풀고 진단 로그", diagText),
                )
                Toast.makeText(
                    this, "진단 로그를 복사했어요.", Toast.LENGTH_SHORT,
                ).show()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                    .apply { rightMargin = dp(6) }
            },
        )
        diagRow.addView(
            compactButton("로그 공유") {
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "다풀고 진단 로그")
                    putExtra(Intent.EXTRA_TEXT, diagText)
                }
                startActivity(Intent.createChooser(share, "진단 로그 공유"))
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            },
        )
        diagCard.addView(diagRow.withBottomMargin(8))
        diagCard.addView(
            secondaryButton("진단 요약 지금 올리기") {
                FirebaseSync.uploadDiagnostics(
                    this, reason = "manual", force = true,
                ) { ok ->
                    Toast.makeText(
                        this,
                        if (ok) {
                            "진단 요약을 올렸어요."
                        } else {
                            "진단 요약을 올리지 못했어요. 로그 복사를 이용해 주세요."
                        },
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
        )
        layout.addView(diagCard)

        val releaseNotesCard = card()
        releaseNotesCard.addView(
            titleWithHelp(
                "릴리즈노트", "릴리즈노트",
                "버전별로 무엇이 바뀌었는지 최신순으로 봐요. " +
                    "지금 설치된 버전이 맨 위에 표시돼요.",
            ),
        )
        settingsRow(
            releaseNotesCard, "릴리즈노트",
            value = "v${AppUpdater.currentVersionName(this)}",
        ) { goDeeper({ showDeveloperSettings() }) { showReleaseNotes() } }
        layout.addView(releaseNotesCard)
        layout.addView(
            text(
                "버전 ${AppUpdater.currentVersionName(this)}",
                14f, COLOR_MUTED, center = true,
            ).withBottomMargin(12),
        )
        layout.addView(secondaryButton("공통 설정으로") { showCommonSettings() })
        setContentView(screenWithBottom(layout, null))
    }

    /**
     * Release notes (user request 2026-12-24): version history
     * inside developer settings, newest first. Entries live in
     * [ReleaseNotes] next to the updater so a version bump adds
     * its entry in the same commit.
     */
    private fun showReleaseNotes() {
        navTab = "settings"
        screen = Screen.PARENT_SUB
        stopSpeaking(); onHome = false
        val layout = screenLayout()
        layout.addView(subHeader("릴리즈노트"))
        layout.addView(
            text(
                "지금 버전 v${AppUpdater.currentVersionName(this)} · 최신순이에요.",
                14f, COLOR_MUTED,
            ).withBottomMargin(12),
        )
        for (entry in ReleaseNotes.entries) {
            val entryCard = card()
            entryCard.addView(
                text(
                    "v${entry.version}" +
                        if (entry.date.isBlank()) "" else " · ${entry.date}",
                    16f, COLOR_INK, bold = true,
                ).withBottomMargin(6),
            )
            for (item in entry.items) {
                entryCard.addView(
                    text("• $item", 14f, COLOR_MUTED).withBottomMargin(4),
                )
            }
            layout.addView(entryCard)
        }
        layout.addView(secondaryButton("개발자 설정으로") { showDeveloperSettings() })
        setContentView(screenWithBottom(layout, null))
    }

    /**
     * #198: change MY PIN. On a child device a synced parent's PIN
     * cannot be changed here (rules only let each parent write their
     * own record, and the next sync would restore the old one), so
     * point to that parent's own device instead of pretending.
     */
    private fun changePinDialog() {
        val uid = FamilyAuth.parentUid(this)
        if (uid == null && isChildDevice()) {
            val (lastUid, lastName) = ParentPinGate.lastActor(this)
            if (lastUid.isNotBlank()) {
                Toast.makeText(
                    this,
                    "${lastName.ifBlank { "부모님" }} PIN 변경은 본인 부모 " +
                        "기기에서 해 주세요. 바꾸면 자녀 기기에도 동기화돼요.",
                    Toast.LENGTH_LONG,
                ).show()
                return
            }
        }
        showPinPad("새 내 PIN") { pin ->
            setOwnPin(pin)
            Toast.makeText(
                this,
                if (uid != null) {
                    "내 PIN을 바꿨어요. 옛 PIN은 동기화 후 자녀 기기에서 " +
                        "쓸 수 없어요."
                } else {
                    "PIN을 바꿨어요."
                },
                Toast.LENGTH_LONG,
            ).show()
            true
        }
    }

    /**
     * After pairing approval the parent-decided profiles are the
     * authoritative ones. A profile that does not exist locally yet
     * is created from the approval payload (the child device never
     * creates a standalone profile first); a single local profile
     * from an older version is renamed to the approved id so its
     * balances stay attached, then name/grade/level are synced.
     * Sample children/devices are removed first (v0.10.46 P0).
     */
    private fun adoptPairedProfiles(status: FamilyAuth.PairingStatus) {
        val profiles = status.profiles
        val adopted = profiles.firstOrNull()?.id
            ?: status.childIds.firstOrNull() ?: return
        val linkedIds = status.childIds.ifEmpty { profiles.map { it.id } }
        // v0.10.46 P0: the sample family never survives pairing.
        // Before this, the real profile was appended next to the
        // sample children (only a single local child was replaced),
        // so a paired device showed sample 2 + real 1.
        var state = familyAdmin().withoutSampleFamily(
            (linkedIds + profiles.map { it.id }).toSet(),
        )
        if (profiles.isEmpty()) {
            if (state.child(adopted) == null) {
                val local = state.child(activeChildId)
                    ?: state.children.firstOrNull()
                state = if (local != null) {
                    state.copy(
                        children = state.children.map {
                            if (it.id == local.id) it.copy(id = adopted) else it
                        },
                        devices = state.devices.map { device ->
                            device.copy(
                                childIds = device.childIds.map {
                                    if (it == local.id) adopted else it
                                },
                            )
                        },
                    )
                } else {
                    // No profile payload and no real local profile:
                    // a placeholder under the paired id, never a
                    // sample child. A later re-pairing refreshes it.
                    state.copy(
                        children = state.children + ManagedChild(
                            id = adopted, name = "자녀", grade = 1, level = 1,
                            colorName = "coral",
                            baseMinutesByWeekday =
                                FamilyAdminState.DEFAULT_BASE_MINUTES,
                        ),
                    )
                }
            }
        } else {
            for (profile in profiles) {
                val existing = state.child(profile.id)
                state = when {
                    existing != null -> state.copy(
                        children = state.children.map {
                            if (it.id == profile.id) {
                                it.copy(
                                    name = profile.name, grade = profile.grade,
                                    level = profile.level,
                                    colorName = profile.colorName,
                                    baseMinutesByWeekday = profile.baseMinutesByWeekday,
                                )
                            } else {
                                it
                            }
                        },
                    )
                    state.children.size == 1 && profiles.size == 1 -> {
                        val local = state.children.first()
                        state.copy(
                            children = listOf(
                                local.copy(
                                    id = profile.id, name = profile.name,
                                    grade = profile.grade, level = profile.level,
                                    colorName = profile.colorName,
                                    baseMinutesByWeekday = profile.baseMinutesByWeekday,
                                ),
                            ),
                            devices = state.devices.map { device ->
                                device.copy(
                                    childIds = device.childIds.map {
                                        if (it == local.id) profile.id else it
                                    },
                                )
                            },
                        )
                    }
                    else -> state.copy(
                        children = state.children + ManagedChild(
                            id = profile.id, name = profile.name,
                            grade = profile.grade, level = profile.level,
                            colorName = profile.colorName,
                            baseMinutesByWeekday = profile.baseMinutesByWeekday,
                        ),
                    )
                }
            }
        }
        // Register this device locally too (v0.10.34): adopting only
        // the profiles left the child home on the no-device
        // fallback. Name/type are provisional until
        // ensureLocalPairedDevice reads the parent-registered
        // record during the sync below.
        val deviceId = status.deviceId
        if (deviceId != null) {
            state = state.withPairedDevice(
                ManagedDevice(
                    id = deviceId,
                    name = "자녀 기기",
                    deviceType = if (
                        resources.configuration.smallestScreenWidthDp >= 600
                    ) {
                        "tablet"
                    } else {
                        "phone"
                    },
                    childIds = linkedIds,
                ),
            )
        }
        // Only the paired children and this device stay on a child
        // device (v0.10.46 P0): a sibling bound to another device,
        // or a leftover sample, must not show here.
        state = state.pairedOnly(linkedIds, deviceId)
        saveFamilyAdmin(state)
        prefs().edit()
            .putBoolean(KEY_CHILD_PROFILE_REGISTERED, true)
            .putString(KEY_LAST_SELECTED_CHILD, adopted)
            .apply()
        activeChildId = adopted
        if (deviceId != null) {
            activeDeviceId = deviceId
            GuardState.setActiveProfile(this, adopted, deviceId)
        }
        // Pairing just completed: heartbeat + first upload now, so
        // the parent phone leaves 확인 필요 immediately (v0.10.31).
        lastAutoSyncMs = 0L
        autoSyncNow("pairing")
    }

    /** Removes the child-side pairing watcher (battery: foreground only). */
    private fun stopPairingWatch() {
        pairingWatchGeneration++
        pairingWatchListener?.remove()
        pairingWatchListener = null
        pairingWatchCode = null
    }

    /**
     * Child waiting screen: listen to the pending pairingRequests
     * document so the parent's approval finishes pairing by itself
     * (v0.10.36). The listener is kept only while the waiting screen is
     * visible: setContentView (any screen change), onPause and onDestroy
     * all call [stopPairingWatch], and onResume re-arms it when the same
     * pending screen is still showing.
     *
     * v0.10.37 (MEDIUM 3): an answer other than PENDING/APPROVED — a
     * listener error or EXPIRED/MISSING/INCOMPLETE — is no longer
     * dropped silently; [recoverPairingWatch] reports it on screen.
     * Returns true when the listener was attached.
     */
    private fun startPairingWatch(code: String): Boolean {
        if (pairingWatchListener != null && pairingWatchCode == code) return true
        stopPairingWatch()
        val generation = pairingWatchGeneration
        pairingWatchCode = code
        val registration = FamilyAuth.listenPairing(this, code) { status ->
            // A snapshot queued before the screen was left (or belonging
            // to an earlier listener) must not act.
            if (generation != pairingWatchGeneration || pairingWatchCode != code) {
                return@listenPairing
            }
            when (
                PairingWatchPolicy.actionFor(
                    state = status.state,
                    approved = status.approved,
                    error = status.error,
                )
            ) {
                PairingWatchAction.KEEP_WAITING -> Unit
                PairingWatchAction.FINISH -> finishChildPairing(status)
                PairingWatchAction.RECOVER -> recoverPairingWatch(status)
            }
        }
        if (registration == null) {
            pairingWatchCode = null
            return false
        }
        pairingWatchListener = registration
        return true
    }
    /**
     * The watch ended without an approval (v0.10.37 MEDIUM 3): take the
     * listener down, tell the child with a toast, and update the
     * waiting screen. EXPIRED / MISSING / INCOMPLETE drop the dead code
     * and re-render so 새 코드 받기 is the next tap; a listener error
     * keeps the code and turns the status line into a retry prompt
     * (지금 확인 / 새 코드 받기).
     */
    private fun recoverPairingWatch(status: FamilyAuth.PairingStatus) {
        stopPairingWatch()
        pairingWaitingVisible = false
        val clearsCode = PairingWatchPolicy.clearsPendingCode(status.state, status.error)
        val guidance = when {
            status.error ->
                "지금 확인을 눌러 다시 시도하거나 새 코드를 받아 주세요."
            status.state == PairingRequestDoc.State.INCOMPLETE ->
                "부모님께 다시 승인을 부탁하거나 새 코드를 받아 주세요."
            else -> "새 코드를 받아 다시 시도해 주세요."
        }
        val message = "${status.message}\n$guidance"
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        if (clearsCode) {
            FamilyAuth.clearPendingPairingCode(this)
            pairingNotice = message
            if (screen == Screen.CHILD_PAIRING) showChildPairing() else showChildOnboarding()
        } else {
            pairingStatusView?.apply {
                text = message
                setTextColor(COLOR_DANGER)
            }
        }
    }

    /**
     * Child device: pairing is approved — adopt the parent-decided
     * profiles (local ManagedDevice registration, active profile
     * binding, first sync), close onboarding when it was the first
     * pairing, and land on the child home (v0.10.36).
     *
     * v0.10.37 (LOW 4): a manual 지금 확인 answer and the live listener
     * can both carry the approval. The in-flight flag plus the finished
     * code keep the toast / home transition to a single run.
     */
    private fun finishChildPairing(status: FamilyAuth.PairingStatus) {
        val code = status.code
        if (pairingFinishInFlight) return
        if (code != null && code == pairingFinishedCode) return
        pairingFinishInFlight = true
        pairingFinishedCode = code
        try {
            stopPairingWatch()
            adoptPairedProfiles(status)
            finishOnboarding()
            Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
            showChildHome()
        } finally {
            pairingFinishInFlight = false
        }
    }

    /** Child device: mint a pairing code and watch for the parent's
     * approval while this screen is visible (v0.10.36: finishes pairing
     * automatically, no confirm tap). Always reachable, paired or not:
     * the child side asks first and the profile is decided by the parent
     * at approval time. */
    private fun showChildPairing() {
        screen = Screen.CHILD_PAIRING
        stopSpeaking(); onHome = false
        val layout = screenLayout()
        layout.addView(subHeader("자녀 기기 페어링"))
        val notice = pairingNotice
        pairingNotice = null
        if (notice != null) {
            val noticeCard = card(fill = COLOR_ACCENT_BG, stroke = COLOR_ACCENT_BORDER)
            noticeCard.addView(text(notice, 14f, COLOR_ACCENT_INK, bold = true))
            layout.addView(noticeCard)
        }
        val paired = FamilyAuth.pairedDeviceId(this)
        val familyId = FirebaseSync.familyId(this)
        val pending = FamilyAuth.pendingPairingCode(this)
        var watchStatusText: TextView? = null
        if (!FirebaseSync.isConfigured(this)) {
            layout.addView(text("이 빌드에는 Firebase 설정이 없어요.", 16f, COLOR_MUTED).withBottomMargin(12))
        } else {
            if (paired != null && familyId != null) {
                layout.addView(
                    text(
                        "이미 가족에 연결된 기기예요. 다시 연결하려면 새 코드를 받아 " +
                            "부모님께 승인을 부탁하세요.",
                        16f, COLOR_MUTED,
                    ).withBottomMargin(12),
                )
            } else {
                layout.addView(
                    text(
                        "프로필을 먼저 만들 필요 없어요. 코드를 받아 부모님께 알려 주면, " +
                            "부모님이 승인할 때 프로필을 만들거나 골라서 보내줘요.",
                        16f, COLOR_MUTED,
                    ).withBottomMargin(12),
                )
            }
            if (pending != null) {
                layout.addView(text("부모님께 이 코드를 알려 주세요", 16f, COLOR_MUTED, center = true))
                layout.addView(text(pending, 44f, COLOR_PRIMARY, bold = true, center = true).withBottomMargin(6))
                watchStatusText = text(
                    "부모님이 승인하면 자동으로 연결돼요.",
                    14f, COLOR_MINT, bold = true, center = true,
                ).also { layout.addView(it.withBottomMargin(6)) }
                layout.addView(textButton("지금 확인") {
                    FamilyAuth.checkPairing(this) { status ->
                        if (status.approved) {
                            finishChildPairing(status)
                        } else {
                            Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
                            showChildPairing()
                        }
                    }
                }.withBottomMargin(10))
            }
            layout.addView(secondaryButton(if (pending == null) "페어링 코드 받기" else "새 코드 받기") {
                val device = activeDevice()
                FamilyAuth.createPairingRequest(this, device.name) { status ->
                    Toast.makeText(this, status.message, Toast.LENGTH_LONG).show()
                    showChildPairing()
                }
            }.withBottomMargin(12))
        }
        layout.addView(deletionProtectionCard(childDevice = true))
        setContentView(screenWithBottom(layout, null))
        // Foreground-only: finish by itself as soon as the parent approves.
        pairingStatusView = watchStatusText
        if (pending != null) {
            pairingWaitingVisible = startPairingWatch(pending)
        }
    }

    /**
     * Parent: enter the child device's code and approve it.
     * Profile rule (user, 2026-12-23): if no child is registered     * yet, this popup creates the profile; if children exist, pick
     * among them (multi-select for shared devices) or create a new
     * profile. Grade/level are button chips, never typed. Nothing
     * is saved locally until approval succeeds: on failure/cancel
     * the entered profile is discarded with the pairing.
     */
    private fun approvePairingDialog(
        preselectChildId: String? = null,
        preselectDeviceId: String? = null,
    ) {
        val state = familyAdmin()
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val codeInput = EditText(this).apply {
            hint = "자녀 기기 코드 6자리"
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(6))
            gravity = Gravity.CENTER; textSize = 24f
        }
        form.addView(codeInput)

        var newDeviceBoxRef: (() -> Unit)? = null
        val selectedChildIds = mutableSetOf<String>()
        if (preselectChildId != null &&
            state.children.any { it.id == preselectChildId }
        ) {
            selectedChildIds.add(preselectChildId)
        }
        // "이어서 연결" (#190): the waiting device and its children
        // arrive pre-selected, so only the code is left to type.
        val preselectedDevice = preselectDeviceId?.let { id ->
            state.devices.firstOrNull { it.id == id && !it.revoked }
        }
        if (preselectedDevice != null) {
            selectedChildIds.addAll(
                preselectedDevice.childIds.filter { childId ->
                    state.children.any { it.id == childId }
                },
            )
        }
        var createNew = state.children.isEmpty()
        val newProfileBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val childNameInput = labeledInput(
            newProfileBox, "아이 이름 (별명)", "", numeric = false,
        )
        val gradeChoice = numberChoice(
            newProfileBox, "학년", (1..6).toList(), initial = 1,
        ) { "초$it" }
        val levelChoice = numberChoice(
            newProfileBox, "난이도", (1..5).toList(), initial = 1, last = true,
        ) { "$it" }
        fun renderNewProfileBox() {
            newProfileBox.visibility = if (createNew) View.VISIBLE else View.GONE
        }
        if (state.children.isNotEmpty()) {
            form.addView(
                text("이 기기를 쓸 자녀를 골라 주세요", 14f, COLOR_INK, bold = true)
                    .withBottomMargin(6),
            )
            val toggleButtons = mutableMapOf<String, Button>()
            fun renderToggles() {
                for ((id, button) in toggleButtons) {
                    val selected = id in selectedChildIds ||
                        (id == NEW_PROFILE_ID && createNew)
                    button.setTextColor(if (selected) Color.WHITE else COLOR_PRIMARY_DARK)
                    button.background = ripple(
                        if (selected) COLOR_PRIMARY else COLOR_SELECTED_BG, null, 14,
                    )
                }
                renderNewProfileBox()
            }
            for (child in state.children) {
                val button = compactButton(
                    "${child.name} · ${child.gradeLabel} · 난이도 ${child.level}",
                    heightDp = 40,
                ) {
                    if (child.id in selectedChildIds) {
                        selectedChildIds.remove(child.id)
                    } else {
                        selectedChildIds.add(child.id)
                    }
                    renderToggles()
                }.apply { layoutParams = LinearLayout.LayoutParams(-1, dp(40)) }
                toggleButtons[child.id] = button
                form.addView(button.withBottomMargin(6))
            }
            val newButton = compactButton("+ 새 프로필 생성", heightDp = 40) {
                createNew = !createNew
                renderToggles()
            }.apply { layoutParams = LinearLayout.LayoutParams(-1, dp(40)) }
            toggleButtons[NEW_PROFILE_ID] = newButton
            form.addView(newButton.withBottomMargin(6))
            renderToggles()
        } else {
            form.addView(
                text(
                    "아직 등록된 자녀가 없어요. 프로필을 만들면서 승인해요.",
                    14f, COLOR_MUTED,
                ).withBottomMargin(6),
            )
            renderNewProfileBox()
        }
        form.addView(newProfileBox)

        // Device: reuse a registered one or register this as new.
        val usableDevices = state.devices.filter { !it.revoked }
        var selectedDeviceId: String? = preselectedDevice?.id
        if (usableDevices.isNotEmpty()) {
            form.addView(
                text("기기", 14f, COLOR_INK, bold = true).withBottomMargin(6),
            )
            val deviceButtons = mutableMapOf<String, Button>()
            fun renderDevices() {
                for ((id, button) in deviceButtons) {
                    val selected = id == selectedDeviceId ||
                        (id == NEW_PROFILE_ID && selectedDeviceId == null)
                    button.setTextColor(if (selected) Color.WHITE else COLOR_PRIMARY_DARK)
                    button.background = ripple(
                        if (selected) COLOR_PRIMARY else COLOR_SELECTED_BG, null, 14,
                    )
                }
                // Defined below; guarded because renderDevices runs
                // once before the box exists.
                newDeviceBoxRef?.invoke()
            }
            val newDeviceButton = compactButton("새 기기로 등록", heightDp = 40) {
                selectedDeviceId = null
                renderDevices()
            }.apply { layoutParams = LinearLayout.LayoutParams(-1, dp(40)) }
            deviceButtons[NEW_PROFILE_ID] = newDeviceButton
            form.addView(newDeviceButton.withBottomMargin(6))
            for (device in usableDevices) {
                val names = device.childIds
                    .mapNotNull { state.child(it)?.name }.joinToString(", ")
                val button = compactButton("${device.name} ($names)", heightDp = 40) {
                    selectedDeviceId = device.id
                    renderDevices()
                }.apply { layoutParams = LinearLayout.LayoutParams(-1, dp(40)) }
                deviceButtons[device.id] = button
                form.addView(button.withBottomMargin(6))
            }
            renderDevices()
        }

        // New device: name + 폰/태블릿 are chosen here (v0.10.38), so
        // first login is child -> code approval in one flow instead
        // of a separate registration screen that ended unpaired.
        val newDeviceBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val preselectedChild = preselectChildId?.let { state.child(it) }
        val newDeviceName = labeledInput(
            newDeviceBox, "기기 이름",
            preselectedChild?.let {
                ChildPairingFlow.suggestedDeviceName(it.name)
            } ?: "자녀 기기",
            numeric = false,
        )
        val newDeviceTypeGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
        }
        var newPhoneRadioId = -1
        var newTabletRadioId = -1
        for ((value, label) in listOf("phone" to "폰", "tablet" to "태블릿")) {
            val radio = RadioButton(this).apply {
                id = View.generateViewId()
                text = label; textSize = 16f; tag = value; minHeight = dp(48)
            }
            if (value == "phone") newPhoneRadioId = radio.id
            if (value == "tablet") newTabletRadioId = radio.id
            newDeviceTypeGroup.addView(radio)
        }
        if (newTabletRadioId >= 0) newDeviceTypeGroup.check(newTabletRadioId)
        newDeviceBox.addView(text("기기 종류", 14f, COLOR_INK, bold = true))
        newDeviceBox.addView(newDeviceTypeGroup)
        form.addView(newDeviceBox)
        fun renderNewDeviceBox() {
            newDeviceBox.visibility =
                if (selectedDeviceId == null) View.VISIBLE else View.GONE
        }
        newDeviceBoxRef = { renderNewDeviceBox() }
        renderNewDeviceBox()

        val dialog = AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("자녀 기기 페어링")
            .setMessage("자녀 기기에 뜬 6자리 코드를 입력해 주세요.")
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton("승인", null)
            .setNegativeButton("취소", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = codeInput.text.toString().trim()
                if (code.startsWith("P-", ignoreCase = true) ||
                    code.startsWith("P", ignoreCase = true)
                ) {
                    Toast.makeText(
                        this,
                        "이 코드는 공동 부모 가입용이에요. 공통 설정의 배우자 추가 승인에서 입력해 주세요.",
                        Toast.LENGTH_LONG,
                    ).show()
                    return@setOnClickListener
                }
                if (code.length != 6) {
                    Toast.makeText(this, "코드는 숫자 6자리예요.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                // Tentative state only: saved after approval succeeds,
                // discarded if pairing fails (user rule 2026-12-23).
                var current = familyAdmin()
                val childIds = selectedChildIds.toMutableList()
                if (createNew) {
                    val name = childNameInput.text.toString().trim()
                    if (name.isBlank()) {
                        Toast.makeText(
                            this, "아이 이름을 입력해 주세요.", Toast.LENGTH_LONG,
                        ).show()
                        return@setOnClickListener
                    }
                    // #193: same-name guard — an existing (possibly
                    // just-restored) child is almost certainly the
                    // same kid; pick that profile above instead of
                    // splitting the ledger with a new id.
                    if (ParentRestore.sameNameChildren(
                            current.children, name,
                        ).isNotEmpty()
                    ) {
                        Toast.makeText(
                            this,
                            "'$name' 자녀가 이미 있어요. 위에서 기존 자녀를 " +
                                "골라 주세요. 새로 만들면 보상 기록이 나뉘어요.",
                            Toast.LENGTH_LONG,
                        ).show()
                        return@setOnClickListener
                    }
                    val id = "child-" + UUID.randomUUID().toString().take(8)
                    current = current.addChild(id, name, gradeChoice(), levelChoice())
                    childIds.add(id)
                }
                if (childIds.isEmpty()) {
                    Toast.makeText(
                        this, "자녀를 고르거나 새 프로필을 만들어 주세요.",
                        Toast.LENGTH_LONG,
                    ).show()
                    return@setOnClickListener
                }
                val existingDevice = usableDevices.firstOrNull { it.id == selectedDeviceId }
                val device = if (existingDevice != null) {
                    val updated = existingDevice.copy(
                        childIds = childIds,
                        pairingCode = null, pairingExpiresAtMs = 0L,
                        pairedAtMs = System.currentTimeMillis(),
                    )
                    current = current.copy(
                        devices = current.devices.map {
                            if (it.id == updated.id) updated else it
                        },
                    )
                    updated
                } else {
                    val created = ManagedDevice(
                        id = "device-" + UUID.randomUUID().toString().take(8),
                        name = newDeviceName.text.toString().trim()
                            .ifBlank { "자녀 기기" }.take(16),
                        deviceType = (newDeviceTypeGroup
                            .findViewById<RadioButton>(
                                newDeviceTypeGroup.checkedRadioButtonId,
                            )?.tag as? String) ?: "tablet",
                        childIds = childIds,
                        pairedAtMs = System.currentTimeMillis(),
                    )
                    current = current.addDevice(created)
                    created
                }
                val tentative = current
                FamilyAuth.approvePairing(this, code, device, tentative.children) { result ->
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    if (result.ok) {
                        saveFamilyAdmin(tentative)
                        dialog.dismiss()
                        (afterParentDialog ?: { showParentHome() })()
                    }
                    // On failure the popup stays open and the entered
                    // profile is not saved anywhere.
                }
            }
        }
        dialog.show()
    }

    /**
     * Existing parent: enter the spouse's P- join code, see who is
     * asking, then approve or reject. The P- prefix and the
     * separate collection keep this unmistakable from the 6-digit
     * child-device pairing code (2026-12-24).
     */
    private fun approveParentJoinDialog() {
        val input = EditText(this).apply {
            hint = "P-12345678"
            inputType = InputType.TYPE_CLASS_TEXT
            filters = arrayOf(InputFilter.LengthFilter(10))
            gravity = Gravity.CENTER; textSize = 24f
        }
        val dialog = AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("배우자(공동 부모) 추가 승인")
            .setMessage("배우자 기기에 뜬 P- 코드를 입력해 주세요. 자녀 기기 코드(숫자 6자리)와 달라요.")
            .setView(input)
            .setPositiveButton("요청 확인", null)
            .setNegativeButton("취소", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val raw = input.text.toString().trim()
                if (raw.length == 6 && raw.all { it.isDigit() }) {
                    Toast.makeText(
                        this,
                        "이 코드는 자녀 기기용이에요. 자녀 기기 페어링에서 입력해 주세요.",
                        Toast.LENGTH_LONG,
                    ).show()
                    return@setOnClickListener
                }
                FamilyAuth.lookupParentJoin(this, raw) { info, error ->
                    if (info == null) {
                        Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                    } else {
                        AlertDialog.Builder(this, R.style.DapulgoDialog)
                            .setTitle("공동 부모로 추가할까요?")
                            .setMessage(
                                "요청한 계정: ${info.requesterName}\n" +
                                    "승인하면 이 계정이 우리 가족의 공동 부모가 돼요. " +
                                    "본인이 맞는지 확인해 주세요.",
                            )
                            .setPositiveButton("승인") { _, _ ->
                                FamilyAuth.decideParentJoin(this, info.code, approve = true) { result ->
                                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                                    if (result.ok) dialog.dismiss()
                                }
                            }
                            .setNegativeButton("거절") { _, _ ->
                                FamilyAuth.decideParentJoin(this, info.code, approve = false) { result ->
                                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                                    if (result.ok) dialog.dismiss()
                                }
                            }
                            .setNeutralButton("닫기", null)
                            .show()
                    }
                }
            }
        }
        dialog.show()
    }

    /** Manual family link (kept for recovery; pairing sets the id itself). */
    private fun familyIdDialog() {
        val input = EditText(this).apply {
            hint = "가족 ID"
            setText(FirebaseSync.familyId(this@MainActivity) ?: "")
            setSelection(text.length)
        }
        AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("가족 ID 연결")
            .setMessage(
                "페어링 흐름이 완성되기 전까지 쓰는 임시 연결이에요. " +
                    "비우고 저장하면 연결이 해제돼요. 동기화 대기 기록은 지워지지 않아요.",
            )
            .setView(input)
            .setPositiveButton("저장") { _, _ ->
                if (FirebaseSync.setFamilyId(this, input.text.toString())) {
                    Toast.makeText(this, "가족 ID를 저장했어요.", Toast.LENGTH_SHORT).show()
                    (afterParentDialog ?: { showParentHome() })()
                } else {
                    Toast.makeText(
                        this, "가족 ID 형식이 맞지 않아요.", Toast.LENGTH_LONG,
                    ).show()
                }
            }
            .setNegativeButton("취소", null).show()
    }

    private fun showHome() { showChildHome(); return
        @Suppress("UNREACHABLE_CODE")
        run {
        stopSpeaking()
        onHome = true
        val layout = screenLayout()

        layout.addView(mascot(R.drawable.mascot_default, COLOR_PINK_BG, sizeDp = 140))
        layout.addView(text("다풀고", 36f, COLOR_INK, bold = true, center = true))
        layout.addView(
            text(
                "문제를 풀면 보상 시간을 받을 수 있어요",
                17f,
                COLOR_MUTED,
                center = true,
            ).withBottomMargin(24),
        )

        if (questions.isEmpty()) {
            val card = card()
            card.addView(text("문제팩을 불러오지 못했어요", 19f, COLOR_DANGER, bold = true))
            card.addView(text("assets 문제팩 JSON을 확인해 주세요.", 16f, COLOR_MUTED))
            layout.addView(card)
        } else {
            val card = card()
            card.addView(infoRow("준비된 문제", "${questions.size}개"))
            card.addView(infoRow("한 번에 풀기", "최대 ${QUESTIONS_PER_RUN}개"))
            card.addView(infoRow("틀린 문제", "다시 풀면 절반 점수"))
            layout.addView(card)
        }

        layout.addView(secondaryButton(" 부모 모드") { showParent() }.withBottomMargin(12))
        layout.addView(
            secondaryButton(" 업데이트 확인") { checkForUpdate(manual = true) }
                .withBottomMargin(20),
        )
        layout.addView(
            text(
                "버전 ${AppUpdater.currentVersionName(this)}",
                14f,
                COLOR_MUTED,
                center = true,
            ),
        )

        val start = if (questions.isEmpty()) {
            null
        } else {
            primaryButton("▶  문제 풀기 시작") { startQuiz() }
        }
        setContentView(screenWithBottom(layout, start))
        }
    }

    /**
     * Pre-quiz reward guide (v0.10.32): the parent's live reward     * numbers first, problems only after 시작하기. Every entry
     * point (home button, study tab, widget) lands here; resuming a
     * draft skips it because that run already started.
     */
    private fun showRewardGuide() {
        // #196: widget/deep-link quiz entry passes the same gate.
        if (childPermissionBlocked()) {
            showChildPermissionGate()
            return
        }
        if (questions.isEmpty()) {
            showChildHome()
            return
        }
        navTab = "study"
        screen = Screen.REWARD_GUIDE
        stopSpeaking(); onHome = false
        val child = activeChild()
        val settings = loadRewardSettings(child.id)
        val earnedToday = loadRewardLedger().creditedOn(child.id, todayKey())
        val perRun = childPrefInt(
            KEY_QUESTIONS_PER_RUN, child.id, QUESTIONS_PER_RUN,
        ).coerceIn(1, 30)
        val (minMin, maxMin) = settings.expectedRangeMinutes(earnedToday)

        val layout = screenLayout()
        layout.addView(subHeader("문제 풀기 전에"))
        val hero = card(fill = COLOR_SELECTED_BG).apply {
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        hero.addView(
            mascot(R.drawable.mascot_default, COLOR_CARD, sizeDp = 92).apply {
                layoutParams = LinearLayout.LayoutParams(dp(92), dp(92)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(8)
                }
            },
        )
        hero.addView(
            text(
                "이렇게 시간을 받아요, ${child.name}!",
                22f, COLOR_INK, bold = true, center = true,
            ).withBottomMargin(6),
        )
        hero.addView(
            text(
                if (maxMin > 0) {
                    if (minMin == maxMin) "+${maxMin}분" else "+${minMin}~${maxMin}분"
                } else {
                    "보상 규칙 설정 전이에요"
                },
                34f, COLOR_MINT, bold = true, center = true,
            ),
        )
        hero.addView(
            text(
                settings.policySummary(earnedToday),
                15f, COLOR_MUTED, center = true,
            ),
        )
        layout.addView(hero)

        val policyCard = card().apply {
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        policyCard.addView(
            text(" 보상 규칙", 18f, COLOR_INK, bold = true).withBottomMargin(10),
        )
        for (line in settings.policyLines(perRun, earnedToday)) {
            policyCard.addView(
                text("· $line", 16f, COLOR_INK)
                    .apply { setLineSpacing(0f, 1.35f) }
                    .withBottomMargin(6),
            )
        }
        val allowance = loadAllowanceSettings(child.id)
        if (allowance.enabled) {
            val (minWon, maxWon) = allowance.expectedRangeWon(
                loadStudyHistory().allowanceAccruedOn(child.id, todayKey()),
                perfectBonusWon = if (settings.perfectBonusEnabled) {
                    settings.perfectBonusWon
                } else {
                    0
                },
                perfectBonusCapExempt = settings.perfectBonusCapExempt,
            )
            if (maxWon > 0) {
                policyCard.addView(
                    text(
                        "·  용돈도 +${"%,d".format(minWon)}~" +
                            "${"%,d".format(maxWon)}원 쌓여요.",
                        16f, COLOR_INK,
                    ).withBottomMargin(6),
                )
            }
        }
        layout.addView(policyCard)
        setContentView(
            screenWithBottom(
                layout,
                primaryButton("▶  시작하기") { startQuiz() },
            ),
        )
    }

    private fun startQuiz() {
        // 문항 설정 본체 + #203 프롬프트 규칙 (2026-12-27): 체크한 단원·난이도와
        // 저장된 해석 규칙으로 문제팩의 고정 ID 문항을 고르고, 조건에 맞는 문항이
        // 없거나 부족하면 QuestionPicker가 전체 풀로 안전하게 폴백한다.
        // 최근 문제 회피: 방금 푼 문제는 뒤로 밀어 새 문제가 먼저 나오게 한다 (2026-12-26).
        val settings = loadQuestionSettings(activeChildId)
        val questionCount = childPrefInt(
            KEY_QUESTIONS_PER_RUN, activeChildId, QUESTIONS_PER_RUN,
        ).coerceIn(1, 30)
        val result = QuestionPicker.pick(
            pool = questions,
            count = questionCount,
            context = QuestionPickerContext(
                checkedUnits = settings.checkedUnits,
                difficultyTags = settings.difficultyTags,
                rules = settings.rules,
                excludedIds = reportedQuestionIds(activeChildId),
            ),
            recentIds = loadStudyHistory().recentQuestionIds(activeChildId),
        )
        var picked = result.questions
        if (picked.isEmpty()) {
            // 문제팩이 비어 있는 등 예외 상황의 최후 안전망.
            // 단 신고 문항·체크한 단원 밖·프롬프트 제외 단원·제외 유형·제외 난이도는
            // 여기서도 되살리지 않는다(2026-12-27 뮤즈 리뷰 MEDIUM).
            val safePool = questions.filter { q ->
                q.id !in reportedQuestionIds(activeChildId) &&
                    (settings.checkedUnits.isEmpty() ||
                        QuestionCatalog.unitKeyOf(q) in settings.checkedUnits) &&
                    (settings.rules.excludeUnits.isEmpty() ||
                        QuestionCatalog.unitKeyOf(q) !in settings.rules.excludeUnits) &&
                    (settings.rules.excludedKinds.isEmpty() ||
                        q.kind !in settings.rules.excludedKinds) &&
                    (settings.rules.excludedDifficulties.isEmpty() ||
                        QuestionCatalog.difficultyTagOf(q) !in settings.rules.excludedDifficulties) &&
                    (settings.difficultyTags.isEmpty() ||
                        QuestionCatalog.difficultyTagOf(q) in settings.difficultyTags)
            }
            picked = QuestionSelection.pick(safePool, questionCount, emptyList())
        }
        if (picked.isEmpty()) {
            // 체크한 범위에 낼 문항이 하나도 없다 — 범위 밖으로 넘어가지 않고 안내만 한다.
            val reason = result.fallbackReasons.firstOrNull()
                ?: "체크한 문항 범위에 출제할 문제가 없어요."
            Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
            return
        }
        // 프롬프트가 "반영 대기"였다면 이번 출제에 규칙을 문제팩에 적용했으므로
        // "반영 완료"로 바꿔 부모 기기에도 상태를 알린다(뮤즈 리뷰 HIGH 1).
        // 부모 미리보기(previewChildId)는 자녀가 실제로 풀지 않았으므로 상태·마커를 바꾸지 않는다
        // (제미나이 리뷰 2026-12-27).
        if (previewChildId == null && settings.promptStatus == QuestionPromptStatus.PENDING) {
            val applied = QuestionSettingsComposer.markApplied(
                settings, result.copy(questions = picked), System.currentTimeMillis(),
            )
            if (applied != settings) {
                saveQuestionSettings(activeChildId, applied)
                if (FamilyAuth.isParentSignedIn(this)) {
                    publishChildPolicy(activeChildId)
                } else {
                    // 자녀 기기는 children 문서를 쓸 수 없다(부모 전용 가드). 대신 이미
                    // write 권한이 있는 attempts/{id}에 question_settings_applied를 남긴다.
                    FamilyAuth.publishQuestionApplied(this, activeChildId, applied)
                }
            }
        } else if (previewChildId == null &&
            settings.promptStatus == QuestionPromptStatus.APPLIED &&
            !FamilyAuth.isParentSignedIn(this)
        ) {
            // 이전에 마커 기록이 네트워크 문제로 실패했다면 다음 출제 때 다시 올린다.
            val hash = QuestionPromptHash.of(settings.prompt)
            if (settings.prompt.isNotBlank() &&
                !FamilyAuth.isQuestionAppliedSynced(this, activeChildId, hash)
            ) {
                FamilyAuth.publishQuestionApplied(this, activeChildId, settings)
            }
        }
        sessionId = UUID.randomUUID().toString()
        sessionElapsedBaseSeconds = 0L
        sessionSegmentStartedAtMs = System.currentTimeMillis()
        sessionNotes.clear()
        session = QuizSession(picked)
        queue = picked
        queueIndex = 0
        retryPhase = false
        reviewDone = false
        pendingDraftInput = null
        showQuestion()
        saveQuizDraft()
    }

    private fun draftKey(childId: String) = "quiz_draft_$childId"

    /** Today's draft for [childId]; stale (pre-06:00 reset) is dropped. */
    private fun loadQuizDraft(childId: String): QuizDraft? {
        val draft = QuizDraft.deserialize(
            prefs().getString(draftKey(childId), null),
        ) ?: return null
        if (!draft.isForToday(todayKey()) ||
            draft.questionIds.any { id -> questions.none { it.id == id } }
        ) {
            clearQuizDraft(childId)
            return null
        }
        return draft
    }
    private fun clearQuizDraft(childId: String = activeChildId) {
        prefs().edit().remove(draftKey(childId)).apply()
    }

    private fun saveQuizDraft() {
        val current = session ?: return
        if (previewChildId != null || queue.isEmpty()) return
        val draft = QuizDraft(
            childId = activeChildId,
            sessionId = sessionId,
            dayKey = todayKey(),
            questionIds = current.questions.map { it.id },
            queueIds = queue.map { it.id },
            queueIndex = queueIndex.coerceIn(queue.indices),
            retryPhase = retryPhase,
            firstAnswers = current.firstAnswersSnapshot(),
            retryAnswers = current.retryAnswersSnapshot(),
            currentInput = currentAnswerProvider?.invoke() ?: "",
            savedAtMs = System.currentTimeMillis(),
            elapsedSeconds = currentSessionElapsedSeconds(),
        )
        prefs().edit().putString(draftKey(activeChildId), draft.serialize())
            .apply()
    }

    private fun resumeQuiz(draft: QuizDraft) {
        val byId = questions.associateBy { it.id }
        val picked = draft.questionIds.mapNotNull { byId[it] }
        val resumedQueue = draft.queueIds.mapNotNull { byId[it] }
        if (picked.isEmpty() || resumedQueue.isEmpty()) {
            clearQuizDraft(draft.childId); startQuiz(); return
        }
        sessionId = draft.sessionId
        sessionElapsedBaseSeconds = draft.elapsedSeconds
        sessionSegmentStartedAtMs = System.currentTimeMillis()
        session = QuizSession(picked).apply {
            draft.firstAnswers.forEach { (id, answer) ->
                if (picked.any { it.id == id }) answerFirst(id, answer)
            }
            draft.retryAnswers.forEach { (id, answer) ->
                if (picked.any { it.id == id }) answerRetry(id, answer)
            }
        }
        queue = resumedQueue
        queueIndex = draft.queueIndex.coerceIn(resumedQueue.indices)
        retryPhase = draft.retryPhase
        pendingDraftInput = draft.currentInput
        showQuestion()
    }

    private fun showQuestion() {
        screen = Screen.QUIZ
        stopSpeaking()
        onHome = false
        val question = queue[queueIndex]
        // Revisiting from the pre-submit review prefills the saved answer.
        val draftInput = pendingDraftInput ?: if (retryPhase) {
            session?.retryAnswer(question.id)
        } else {
            session?.firstAnswer(question.id)
        }
        pendingDraftInput = null
        selectedChoice = if (question.kind == QuestionKind.CHOICE) {
            draftInput?.takeIf { it in question.choices }
        } else {
            null
        }
        currentAnswerProvider = null
        val layout = screenLayout()

        // Header: phase pill + position + quit, then one progress
        // segment per question so progress is countable at a glance.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val phaseLabel = if (retryPhase) " 다시 풀기" else " 문제 풀기"
        header.addView(statusPill(phaseLabel, COLOR_SELECTED_BG, COLOR_PRIMARY_DARK))
        header.addView(
            text("${queueIndex + 1} / ${queue.size}", 18f, COLOR_INK, bold = true)
                .apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                        leftMargin = dp(10)
                    }
                },
        )
        header.addView(
            mascot(R.drawable.mascot_cheer, COLOR_MINT_BG, sizeDp = 44).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                    rightMargin = dp(6)
                }
            },
        )
        header.addView(textButton("그만하기") { confirmQuit() })
        // 문제 영역 틀고정: header+progress+prompt stay fixed while
        // the note/answer area below scrolls (2026-12-24).
        val sticky = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        sticky.addView(header.withBottomMargin(10))
        sticky.addView(segmentedProgress(queueIndex + 1, queue.size).withBottomMargin(10))

        // Prompt card: unit chip + big prompt + read-aloud inside.
        val promptCard = card().apply { setPadding(dp(20), dp(18), dp(20), dp(16)) }
        val promptHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (question.unit.isNotBlank()) {
            promptHead.addView(chip(question.unit))
        }
        promptHead.addView(
            text("Q${queueIndex + 1}", 14f, COLOR_MUTED, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                gravity = Gravity.END
            },
        )
        // Small speaker icon beside the prompt (2026-12-24 user order:
        // 문제+작은 스피커 → 풀이노트 → 정답 입력).
        promptHead.addView(
            compactButton("", heightDp = 40) { speak(question) }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(40)).apply {
                    leftMargin = dp(8)
                }
                contentDescription = "문제 읽어주기"
                setCompoundDrawablesWithIntrinsicBounds(
                    R.drawable.ic_dapulgo_sound_tint, 0, 0, 0,
                )
                compoundDrawableTintList =
                    ColorStateList.valueOf(COLOR_PRIMARY_DARK)
            },
        )
        promptCard.addView(promptHead.withBottomMargin(12))
        promptCard.addView(
            text(question.prompt, 28f, COLOR_INK, bold = true).apply {
                setLineSpacing(0f, 1.35f)
                // 틀고정 영역이 화면을 다 먹지 않게 높이 상한.
                maxLines = 6
                ellipsize = android.text.TextUtils.TruncateAt.END
            }.withBottomMargin(6),
        )
        sticky.addView(promptCard)
        if (previewChildId != null) {
            layout.addView(text("QID: ${question.id} · 출처: ${question.source.wireName} · 미리보기 전용", 13f, COLOR_MUTED).withBottomMargin(8))
            layout.addView(secondaryButton("문제 신고/검토") {
                Toast.makeText(this, "문항 검토 접수는 다음 단계에서 연결돼요. QID ${question.id}", Toast.LENGTH_LONG).show()
            }.withBottomMargin(12))
        }

        // 풀이노트: 접기/크게보기 토글 + 일부 지우개 (인라인 확장).
        layout.addView(solutionNoteSection(question.id))

        // Answer area.
        val shortInput = EditText(this).apply {
            hint = "답을 입력하세요"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(COLOR_INK)
            setHintTextColor(COLOR_MUTED)
            background = rounded(COLOR_CARD, COLOR_BORDER, 20, strokeDp = 2)
            setPadding(dp(16), dp(18), dp(16), dp(18))
            if (question.answer.trim().toDoubleOrNull() != null) {
                inputType = InputType.TYPE_CLASS_NUMBER or
                    InputType.TYPE_NUMBER_FLAG_DECIMAL or
                    InputType.TYPE_NUMBER_FLAG_SIGNED
                    }
        }
        val unitInputs = mutableListOf<EditText>()
        var activeInput: EditText? = null
        fun watchFocus(input: EditText) {
            input.showSoftInputOnFocus = false
            input.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    activeInput = input
                }
                styleAnswerInput(input, hasFocus)
            }
            input.setOnClickListener {
                activeInput = input
                input.requestFocus()
            }
        }
        when (question.kind) {
            QuestionKind.CHOICE -> {
                layout.addView(sectionLabel("답을 골라요"))
                val choiceViews = mutableListOf<TextView>()
                fun makeChoice(choice: String): TextView {
                    val choiceView = choiceCard(choice) {
                        selectedChoice = choice
                        for (other in choiceViews) {
                            val label = other.tag as String
                            styleChoice(other, label, selected = label == choice)
                        }
                        saveQuizDraft()
                    }
                    if (choice == selectedChoice) {
                        styleChoice(choiceView, choice, selected = true)
                    }
                    choiceViews.add(choiceView)
                    return choiceView
                }
                if (ChoiceLayout.columnsFor(question.choices) == 2) {
                    // Short choices: 2x2 grid, far less scroll (C03).
                    question.choices.chunked(2).forEach { rowChoices ->
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                        }
                        rowChoices.forEachIndexed { i, choice ->
                            row.addView(
                                makeChoice(choice).apply {
                                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                                        .apply { if (i == 0) rightMargin = dp(8) }
                                },
                            )
                        }
                        if (rowChoices.size == 1) {
                            row.addView(View(this).apply {
                                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                            })
                        }
                        layout.addView(row.withBottomMargin(8))
                    }
                } else {
                    for (choice in question.choices) {
                        layout.addView(makeChoice(choice).withBottomMargin(8))
                    }
                }
            }
            QuestionKind.SHORT -> {
                layout.addView(sectionLabel("답을 입력해요"))
                layout.addView(shortInput.withBottomMargin(16))
                if (question.answer.trim().toDoubleOrNull() != null) {
                    watchFocus(shortInput)
                    activeInput = shortInput
                    styleAnswerInput(shortInput, focused = true)
                    layout.addView(numericKeypad { activeInput })
                }
            }
            QuestionKind.UNIT_SPLIT -> {
                layout.addView(sectionLabel("단위칸마다 숫자를 입력해요"))
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                for ((index, field) in question.unitFields.withIndex()) {
                    if (index > 0) {
                        row.addView(
                            text("", 16f, COLOR_MUTED).apply {
                                layoutParams = LinearLayout.LayoutParams(dp(10), -2)
                            },
                        )
                    }
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    }
                    val input = EditText(this).apply {
                        hint = "0"
                        textSize = 32f
                        gravity = Gravity.CENTER
                        setTextColor(COLOR_INK)
                        setHintTextColor(COLOR_MUTED)
                        background = rounded(COLOR_CARD, COLOR_BORDER, 20, strokeDp = 2)
                        setPadding(dp(8), dp(16), dp(8), dp(16))
                        inputType = InputType.TYPE_CLASS_NUMBER or
                            InputType.TYPE_NUMBER_FLAG_DECIMAL or
                            InputType.TYPE_NUMBER_FLAG_SIGNED
                    }
                    unitInputs.add(input)
                    watchFocus(input)
                    cell.addView(input.withBottomMargin(6))
                    cell.addView(text(field.label, 17f, COLOR_MUTED, bold = true, center = true))
                    row.addView(cell)
                }
                layout.addView(row.withBottomMargin(16))
                activeInput = unitInputs.firstOrNull()
                activeInput?.let { styleAnswerInput(it, focused = true) }
                layout.addView(numericKeypad { activeInput })
            }
        }

        currentAnswerProvider = {
            when (question.kind) {
                QuestionKind.CHOICE -> selectedChoice ?: ""
                QuestionKind.SHORT -> shortInput.text.toString()
                QuestionKind.UNIT_SPLIT ->
                    unitInputs.joinToString("|") { it.text.toString() }
            }
        }
        if (draftInput != null) {
            when (question.kind) {
                QuestionKind.SHORT -> shortInput.setText(draftInput)
                QuestionKind.UNIT_SPLIT -> {
                    val parts = draftInput.split("|")
                    unitInputs.forEachIndexed { index, input ->
                        input.setText(parts.getOrNull(index) ?: "")
                    }
                }
                QuestionKind.CHOICE -> Unit
            }
        }

        val last = queueIndex == queue.size - 1
        val next = primaryButton(if (last) " 제출하기" else "다음 문제  ▶") {
            val answer = when (question.kind) {
                QuestionKind.CHOICE -> selectedChoice
                QuestionKind.SHORT -> shortInput.text.toString().trim().ifEmpty { null }
                QuestionKind.UNIT_SPLIT -> {
                    // Blank-box policy comes from the pack gradingPolicy:
                    // all blank is blocked below; a single blank box is
                    // passed through and counted as 0 by the grader.
                    unitInputs.map { it.text.toString().trim() }.joinToString("|")
                }
            }
            if (answer == null || QuizSession.isAllBlankUnitInput(answer)) {
                Toast.makeText(this, "답을 먼저 입력해 주세요.", Toast.LENGTH_SHORT).show()
                return@primaryButton
            }
            if (QuizSession.needsCarryHint(question, answer)) {
                // Equivalent but un-normalized (e.g. 1시간 90분): hint and
                // let the child fix the form; the attempt is not recorded.
                Toast.makeText(
                    this,
                    "값은 맞는데 단위 환산이 필요해요. 큰 단위로 올려서 다시 써 보세요.",
                    Toast.LENGTH_LONG,
                ).show()
                return@primaryButton
            }
            val current = session ?: return@primaryButton
            if (retryPhase) {
                current.answerRetry(question.id, answer)
            } else {
                current.answerFirst(question.id, answer)
            }
            if (last && !retryPhase && !reviewDone) {
                showReviewCheck()
            } else if (last) {
                finishPass()
            } else {
                queueIndex++
                pendingDraftInput = null
                currentAnswerProvider = null
                saveQuizDraft()
                showQuestion()
            }
        }
        val prev = if (queueIndex > 0) {
            compactButton("◀ 이전", heightDp = 58) {
                // Keep the current typed/selected answer before moving
                // back, so returning forward restores it as-is.
                val currentAnswer = currentAnswerProvider?.invoke()?.trim().orEmpty()
                val current = session
                if (current != null && currentAnswer.isNotEmpty() &&
                    !QuizSession.isAllBlankUnitInput(currentAnswer)
                ) {
                    if (retryPhase) {
                        current.answerRetry(question.id, currentAnswer)
                    } else {
                        current.answerFirst(question.id, currentAnswer)
                    }
                }
                queueIndex--
                pendingDraftInput = null
                currentAnswerProvider = null
                saveQuizDraft()
                showQuestion()
            }.apply {
                contentDescription = "이전 문제로 돌아가기"
            }
        } else {
            null
        }
        setContentView(screenWithBottom(layout, quizBottomBar(next, prev), sticky))
    }

    /**
     * 제출 전 한 번 더 확인하기 (v0.10.5): 첫 시도 제출 직전에 내 답을
     * 모아 보여주고, 문제로 돌아가 고칠 수 있게 한다. 강제로 막지 않으며
     * 이대로 제출도 가능하다. 100점 스페셜은 첫 시도 기준임을 알린다.
     */
    private fun showReviewCheck() {
        stopSpeaking()
        val current = session ?: return
        val layout = screenLayout()
        layout.addView(text("한 번 더 확인하기", 26f, COLOR_INK, bold = true).withBottomMargin(8))
        val settings = loadRewardSettings()
        layout.addView(text(
            "제출하면 점수가 정해져요. 답을 다시 보고 고칠 수 있어요." +
                if (settings.perfectBonusEnabled && settings.perfectBonusMinutes > 0) {
                    " 처음에 전부 맞히면  스페셜 +${settings.perfectBonusMinutes}분!"
                } else {
                    ""
                },
            16f, COLOR_MUTED,
        ).withBottomMargin(12))
        for ((index, question) in current.questions.withIndex()) {
            val item = card()
            item.addView(text("${index + 1}. ${question.prompt}", 17f, COLOR_INK, bold = true).withBottomMargin(6))
            val mine = current.firstAnswer(question.id)
            item.addView(text(
                if (mine.isNullOrBlank()) "내 답: 아직 없어요" else "내 답: ${formatAnswer(question, mine)}",
                16f, if (mine.isNullOrBlank()) COLOR_DANGER else COLOR_MUTED,
            ).withBottomMargin(8))
            item.addView(compactButton("이 문제 다시 보기", heightDp = 44) {
                queue = current.questions
                queueIndex = index
                retryPhase = false
                pendingDraftInput = null
                currentAnswerProvider = null
                showQuestion()
            })
            layout.addView(item)
        }
        layout.addView(secondaryButton("처음 문제부터 다시 보기") {
            queue = current.questions
            queueIndex = 0
            retryPhase = false
            pendingDraftInput = null
            currentAnswerProvider = null
            showQuestion()
        }.withBottomMargin(12))
        val submit = primaryButton("이대로 제출하기") {
            reviewDone = true
            finishPass()
        }
        setContentView(screenWithBottom(layout, submit))
    }

    private fun confirmQuit() {
        AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("그만할까요?")
            .setMessage("지금까지 푼 내용은 임시저장돼요. 나중에 이어서 풀 수 있어요!")
            .setPositiveButton("저장하고 나가기") { _, _ ->
                saveQuizDraft(); showHome()
            }
            .setNegativeButton("계속 풀기", null)
            .show()
    }
    private fun finishPass() {
        stopSpeaking()
        val current = session ?: return
        if (!retryPhase) {
            val wrong = current.wrongQuestions()
            if (wrong.isNotEmpty()) {
                // Score stays hidden until after the retry decision (DESIGN 9.4).
                val layout = screenLayout()
                layout.addView(mascot(R.drawable.mascot_retry, COLOR_MINT_BG, sizeDp = 124))
                layout.addView(
                text(
                        "틀린 문제가 ${wrong.size}개 있어요",
                        26f,
                        COLOR_INK,
                        bold = true,
                        center = true,
                    ).withBottomMargin(16),
                )
                val card = card()
                card.addView(
                    text(
                        "다시 풀어서 맞히면 그 문제는 절반 점수로 인정돼요. " +
                            "점수는 다시 풀기가 끝난 뒤에 알려줄게요.",
                        17f,
                        COLOR_MUTED,
                    ).apply { setLineSpacing(0f, 1.35f) },
                )
                layout.addView(card)
                layout.addView(
                    secondaryButton("바로 결과 보기") { showResult() }.withBottomMargin(12),
                )
                val retry = primaryButton("틀린 문제 다시 풀기") {
                    queue = wrong.shuffled()
                    queueIndex = 0
                    retryPhase = true
                    pendingDraftInput = null
                    currentAnswerProvider = null
                    saveQuizDraft()
                    showQuestion()
                }
                setContentView(screenWithBottom(layout, retry))
                return
            }
        }
        showResult()
    }

    private fun showResult() {
        // Submitted: the draft has served its purpose.
        if (previewChildId == null) clearQuizDraft()
        currentAnswerProvider = null
        screen = Screen.RESULT
        stopSpeaking()
        onHome = false
        val current = session ?: return
        val result = current.result()
        val settings = loadRewardSettings()
        val rewardEligible = current.questions.all { it.isRewardEligible }
        val ledgerBefore = loadRewardLedger()
        val breakdown = if (rewardEligible) {
            settings.breakdown(
                score = result.score,
                alreadyEarnedTodayMinutes = ledgerBefore.creditedOn(activeChildId, todayKey()),
                firstCorrect = result.firstCorrect,
                totalQuestions = result.total,
            )
        } else {
            ParentRewardSettings.Breakdown(0, 0, perfectAchieved = false)
        }
        val computedMinutes = breakdown.totalMinutes
        val allowanceSettings = loadAllowanceSettings()
        val historyBefore = loadStudyHistory()
        val allowanceWon = if (rewardEligible && previewChildId == null) {
            allowanceSettings.accruedWon(
                score = result.score,
                alreadyAccruedTodayWon = historyBefore.allowanceAccruedOn(activeChildId, todayKey()),
                perfectBonusWon = if (breakdown.perfectAchieved) settings.perfectBonusWon else 0,
                perfectBonusCapExempt = settings.perfectBonusCapExempt,
            )
        } else {
            0
        }
        // Credit exactly once per session (sessionId is the idempotency key):
        // re-entering this screen returns the existing entry instead of
        // double-crediting. Parent preview records nothing at all.
        val creditedEntry = if (previewChildId != null || sessionId.isBlank()) {
            null
        } else {
            val outcome = ledgerBefore.credit(
                sessionId = sessionId,
                childId = activeChildId,
                computedMinutes = computedMinutes,
                score = result.score,
                totalQuestions = result.total,
                firstCorrect = result.firstCorrect,
                retryCorrect = result.retryCorrect,
                practice = !rewardEligible,
                createdAtMs = System.currentTimeMillis(),
                dayKey = todayKey(),
            )
            if (outcome is RewardLedger.CreditResult.Credited) {
                DiagLog.log(
                    "quiz_finish", role = "child",
                    count = result.total,
                    minutes = outcome.entry.creditedMinutes,
                    score = result.score,
                )
                saveRewardLedger(outcome.ledger)
                WidgetUpdater.refreshAll(this)
                LockReconciler.reconcile(this)
                // Study credit must reach the parent phone without
                // a manual sync button (v0.10.31 P0).
                lastAutoSyncMs = 0L
                autoSyncNow("study")
            }
            outcome.entry
        }
        val rewardMinutes = creditedEntry?.creditedMinutes ?: 0
        if (previewChildId == null && sessionId.isNotBlank()) {
            saveStudyHistory(
                historyBefore.add(
                    StudyRecord(
                        sessionId = sessionId,
                        childId = activeChildId,
                        dayKey = todayKey(),
                        createdAtMs = System.currentTimeMillis(),
                        score = result.score,
                        totalQuestions = result.total,
                        firstCorrect = result.firstCorrect,
                        retryCorrect = result.retryCorrect,
                        creditedMinutes = rewardMinutes,
                        allowanceWon = allowanceWon,
                        perfectBonusMinutes = breakdown.perfectBonusMinutes,
                        perfectBonusWon = if (breakdown.perfectAchieved) settings.perfectBonusWon else 0,
                        wrongQuestionIds = current.wrongQuestions().map { it.id },
                        firstAnswers = current.firstAnswersSnapshot(),
                        retryAnswers = current.retryAnswersSnapshot(),
                        questionIds = current.questions.map { it.id },
                        noteStrokes = sessionNotes.toMap(),
                        durationSeconds = currentSessionElapsedSeconds(),
                    ),
                ),
            )
        }

        val layout = screenLayout()
        val encouragement = when {
            result.score >= 90 -> "정말 잘했어요! "
            result.score >= 70 -> "잘했어요! "
            result.score >= 40 -> "조금만 더 힘내요! "
            else -> "다음엔 더 잘할 수 있어요! "
        }
        // Score hero: mascot, encouragement, big score and the three
        // counts as stat tiles in one card.
        val hero = card(fill = COLOR_SELECTED_BG).apply {
            setPadding(dp(18), dp(18), dp(18), dp(16))
        }
        hero.addView(
            mascot(
                if (result.score >= 70) R.drawable.mascot_happy else R.drawable.mascot_retry,
                COLOR_CARD,
                sizeDp = 116,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(dp(116), dp(116)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(8)
                }
            },
        )
        hero.addView(
            text(encouragement, 24f, COLOR_INK, bold = true, center = true),
        )
        hero.addView(
            text("${result.score}점", 64f, COLOR_PRIMARY_DARK, bold = true, center = true)
                .withBottomMargin(10),
        )
        hero.addView(
            statRow(
                listOf(
                    Triple("처음에 정답", "${result.firstCorrect}개", COLOR_CARD),
                    Triple("다시 풀어 정답", "${result.retryCorrect}개", COLOR_CARD),
                    Triple("모두", "${result.total}개", COLOR_CARD),
                ),
            ),
        )
        if (result.retryCorrect > 0) {
            hero.addView(
                text(
                    "다시 풀어 맞힌 문제는 절반 점수로 인정됐어요.",
                    13f, COLOR_MUTED, center = true,
                ),
            )
        }
        layout.addView(hero)

        val rewardCard = card(fill = COLOR_ACCENT_BG, stroke = COLOR_ACCENT_BORDER)
            .apply { setPadding(dp(18), dp(16), dp(18), dp(16)) }
        rewardCard.addView(
            text("⏰ 보상 시간 +${rewardMinutes}분", 30f, COLOR_ACCENT_INK, bold = true, center = true)
                .withBottomMargin(6),
        )
        when {
            previewChildId != null -> rewardCard.addView(
                text("부모 미리보기 풀이예요. 아이 기록·잔액·통계에는 반영되지 않아요.", 15f, COLOR_ACCENT_INK, center = true),
            )
            !rewardEligible -> rewardCard.addView(
                text(
                    "검수되지 않은 문제가 있어 이번에는 연습 모드예요. 보상 시간은 지급되지 않아요.",
                    15f,
                    COLOR_ACCENT_INK,
                    center = true,
                ),
            )
            rewardMinutes == 0 -> rewardCard.addView(
                text(
                    "부모 모드에서 보상 규칙을 설정하면 보상 시간이 계산돼요.",
                    15f,
                    COLOR_ACCENT_INK,
                    center = true,
                ),
            )
            else -> rewardCard.addView(
                text(
                    "보상 잔액에 적립됐어요. 지금 잔액 ${loadRewardLedger().balanceMinutes(activeChildId)}분",
                    15f,
                    COLOR_ACCENT_INK,
                    center = true,
                ),
            )
        }
        if (breakdown.perfectAchieved && breakdown.perfectBonusMinutes > 0) {
            rewardCard.addView(text(
                " 100점 스페셜 보너스 +${breakdown.perfectBonusMinutes}분! " +
                    "처음에 전부 맞혔어요 (기본 ${breakdown.baseMinutes}분 + 스페셜)",
                16f, COLOR_ACCENT_INK, bold = true, center = true,
            ))
        }
        if (allowanceWon > 0) {
            rewardCard.addView(text(
                " 용돈 +${"%,d".format(allowanceWon)}원 적립됐어요",
                16f, COLOR_ACCENT_INK, bold = true, center = true,
            ))
        }
        layout.addView(rewardCard)

        // Review list: questions to look at again first (full 풀이),
        // first-try correct ones as compact one-line rows.
        val indexed = current.questions.withIndex().toList()
        val reviewFirst = indexed.filter { (_, question) ->
            !QuizSession.isCorrect(question, current.firstAnswer(question.id))
        }
        val correctFirst = indexed.filter { (_, question) ->
            QuizSession.isCorrect(question, current.firstAnswer(question.id))
        }
        fun questionCard(index: Int, question: Question) {
            val first = current.firstAnswer(question.id)
            val retry = current.retryAnswer(question.id)
            val (status, fill, ink) = when {
                QuizSession.isCorrect(question, first) ->
                    Triple(" 처음에 맞혔어요", COLOR_MINT_BG, COLOR_MINT)
                QuizSession.isCorrect(question, retry) ->
                    Triple(" 다시 풀어 맞혔어요", COLOR_SELECTED_BG, COLOR_PRIMARY_DARK)
                else -> Triple(" 틀렸어요", COLOR_PINK_BG, COLOR_DANGER)
            }
            val item = card()
            item.addView(statusPill(status, fill, ink).withBottomMargin(8))
            item.addView(
                text("${index + 1}. ${question.prompt}", 18f, COLOR_INK, bold = true)
                    .apply { setLineSpacing(0f, 1.3f) }
                    .withBottomMargin(8),
            )
            val mine = retry ?: first
            if (mine != null) {
                item.addView(
                    text("내 답: ${formatAnswer(question, mine)}", 16f, COLOR_MUTED)
                        .withBottomMargin(4),
                )
            }
            item.addView(
                text("정답: ${formatAnswer(question, question.answer)}", 17f, COLOR_SUCCESS, bold = true)
                    .withBottomMargin(8),
            )
            for (step in question.solutionSteps) {
                item.addView(
                    text("· $step", 15f, COLOR_MUTED).apply { setLineSpacing(0f, 1.3f) },
                )
            }
            layout.addView(item)
        }
        if (reviewFirst.isNotEmpty()) {
            layout.addView(sectionLabel(" 다시 볼 문제 (${reviewFirst.size}개)"))
            for ((index, question) in reviewFirst) questionCard(index, question)
        }
        if (correctFirst.isNotEmpty()) {
            layout.addView(sectionLabel(" 처음에 맞힌 문제 (${correctFirst.size}개)"))
            for ((index, question) in correctFirst) {
                val row = card().apply { setPadding(dp(16), dp(10), dp(16), dp(10)) }
                row.addView(
                    text(
                        "${index + 1}. ${question.prompt}  →  ${formatAnswer(question, question.answer)}",
                        15f, COLOR_MUTED,
                    ).apply { setLineSpacing(0f, 1.3f) },
                )
                layout.addView(row)
            }
        }

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        if (previewChildId == null && questions.isNotEmpty() &&
            challengeEnabled(activeChildId)
        ) {
            val attempt = challengeAttemptToday(activeChildId)
            val label = when (attempt) {
                null -> " 도전 문제"
                "success" -> " 도전 문제 · 성공"
                "fail" -> " 도전 문제 · 실패"
                else -> " 도전 문제 · 도전 중"
            }
            bottom.addView(
                secondaryButton(label) { startChallenge() }.apply {
                    isEnabled = attempt == null
                    alpha = if (attempt == null) 1f else 0.45f
                    layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f)
                        .apply { rightMargin = dp(8) }
                },
            )
        }
        bottom.addView(
            primaryButton("처음으로") { showHome() }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f)
            },
        )
        setContentView(screenWithBottom(layout, bottom))
    }

    /** Unit-split answers are stored joined with "|"; show them with labels. */    private fun formatAnswer(question: Question, answer: String): String {
        if (question.kind != QuestionKind.UNIT_SPLIT || !answer.contains('|')) {
            return answer
        }
        val parts = answer.split('|')
        if (parts.size != question.unitFields.size) return answer
        return question.unitFields.indices.joinToString(" ") { index ->
            "${parts[index].ifBlank { "0" }}${question.unitFields[index].label}"
        }
    }


    // ---------- P01 family / P03 devices / P04 policy (local) ----------

    /**
     * #181 penalty: deducts from the child's TOTAL time (기본 +
     * 보너스 + 지난번 남은), clamped at zero, never carried to
     * tomorrow. Fixed amounts above the total collapse into the
     * "전부 차감해 0분으로" choice.
     */
    private fun penaltyDialog(childId: String, childName: String) {
        val snap = UsageMeter.snapshot(this)
        val totalSec = snap.wallet.personalRemainingSec(
            childId, snap.ledger.balanceMinutes(childId),
        )
        // Custom view: AlertDialog setMessage + setItems together
        // hides the item list, so the options never appeared
        // (pickle on-device check 2026-12-24).
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        form.addView(
            text(
                if (totalSec > 0) {
                    "지금 남은 총 시간 ${TimePools.format(totalSec)}에서 " +
                        "차감해요. 기본시간·보너스·지난번 남은 시간 순서로 " +
                        "빠지고, 내일로 이월되지 않아요."
                } else {
                    "지금 남은 시간이 없어서 차감할 게 없어요."
                },
                14f, COLOR_MUTED,
            ).withBottomMargin(10),
        )
        lateinit var dialog: AlertDialog
        fun applyAndReport(requestedSec: Int, label: String) {
            dialog.dismiss()
            val (actorUid, actorName) = currentActor()
            val outcome = UsageMeter.applyPenalty(
                this, childId, requestedSec,
                actorUid = actorUid, actorName = actorName,
            )
            WidgetUpdater.refreshAll(this)
            // Push the PENALTY entry now so the child device deducts
            // without waiting for its next scheduled sync.
            autoSyncNow("penalty")
            Toast.makeText(
                this,
                if (outcome.appliedSec > 0) {
                    "$label 적용 · 남은 시간 " +
                        TimePools.format(outcome.remainingSec)
                } else {
                    "차감할 남은 시간이 없어요."
                },
                Toast.LENGTH_LONG,
            ).show()
            if (navTab == "history") {
                showChildHistory(childId)
            } else {
                showParentHome()
            }
        }
        if (totalSec > 0) {
            for (minutes in intArrayOf(10, 20, 30, 60)) {
                if (minutes * 60 >= totalSec) continue
                form.addView(
                    secondaryButton("${minutes}분 벌점") {
                        applyAndReport(minutes * 60, "벌점 ${minutes}분")
                    }.withBottomMargin(8),
                )
            }
            form.addView(
                primaryButton("전부 차감해 0분으로") {
                    applyAndReport(Int.MAX_VALUE, "전부 차감")
                }.withBottomMargin(8),
            )
        }
        dialog = AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("${childName} 벌점 주기")
            .setView(form)
            .setNegativeButton("취소", null)
            .create()
        dialog.show()
    }

    /** P01 child/family admin now lives inside P08 common settings. */
    private fun showFamilyAdmin() = showCommonSettings()

    /**
     * #193: before creating a new child profile, download the server
     * roster and merge it in. A data-cleared or spouse device otherwise
     * sees an empty list and creates a duplicate child id for a kid who
     * already exists (splitting the ledger and forcing re-pairing).
     * When children were just restored the parent is pointed at the
     * existing list first; adding another is still possible.
     */
    private fun addChildAfterRestore() {
        if (!FamilyAuth.isParentSignedIn(this) ||
            FirebaseSync.familyId(this) == null
        ) {
            childEditDialog(null)
            return
        }
        FamilyAuth.restoreFamilyRoster(this) { restored, error ->
            when {
                restored == null -> {
                    AlertDialog.Builder(this, R.style.DapulgoDialog)
                        .setTitle("서버 목록을 확인하지 못했어요")
                        .setMessage(
                            "이미 등록된 자녀가 서버에 있을 수 있어요. " +
                                "그대로 새로 만들면 같은 아이가 두 명으로 " +
                                "나뉘어 보상 기록이 갈라져요.\n\n" +
                                "(${error ?: "네트워크를 확인해 주세요."})",
                        )
                        .setPositiveButton("그래도 추가") { _, _ ->
                            childEditDialog(null)
                        }
                        .setNegativeButton("취소", null)
                        .show()
                }
                restored.restoredChildIds.isNotEmpty() -> {
                    val names = familyAdmin().children
                        .filter { it.id in restored.restoredChildIds }
                        .joinToString(", ") { it.name }
                    AlertDialog.Builder(this, R.style.DapulgoDialog)
                        .setTitle("서버 자녀를 복원했어요")
                        .setMessage(
                            "이미 등록돼 있던 자녀 ${restored.restoredChildIds.size}명" +
                                "($names)을 목록으로 가져왔어요. " +
                                "이 아이들이라면 새로 만들지 말고 기존 " +
                                "자녀를 그대로 써 주세요. 기기 연결과 " +
                                "보상 기록이 이어져요.",
                        )
                        .setPositiveButton("기존 목록 보기") { _, _ ->
                            showCommonSettings()
                        }
                        .setNegativeButton("다른 아이 추가") { _, _ ->
                            childEditDialog(null)
                        }
                        .show()
                }
                else -> childEditDialog(null)
            }
        }
    }

    private fun childEditDialog(existing: ManagedChild?) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val name = labeledInput(form, "이름 (별명)", existing?.name ?: "", numeric = false)
        val grade = numberChoice(form, "학년", (1..6).toList(), existing?.grade ?: 1) { "초$it" }
        val level = numberChoice(
            form, "난이도", (1..5).toList(), existing?.level ?: 1, last = true,
        ) { "$it" }
        val color = colorChoice(form, existing?.colorName)
        lateinit var editDialog: AlertDialog
        if (existing != null) {
            // #182: delete inside the edit dialog, apart from
            // 저장/취소 and in danger colour; absent for a new child.
            form.addView(
                secondaryButton("자녀 삭제") {
                    AlertDialog.Builder(this, R.style.DapulgoDialog)
                        .setTitle("${existing.name} 삭제")
                        .setMessage(
                            "자녀 프로필과 기기 연결이 목록에서 사라져요.\n\n" +
                                "보상 원장·이력 기록은 지워지지 않고 서버에 " +
                                "남아요. 같은 이름으로 다시 추가하면 새 " +
                                "자녀가 되어 옛 기록과 이어지지 않으니, " +
                                "되살리려면 공통 설정의 '중복·보관 자녀 " +
                                "정리'에서 보관된 자녀를 복원해 주세요.",
                        )
                        .setPositiveButton("삭제") { _, _ ->
                            deleteChild(existing) {
                                editDialog.dismiss()
                                showCommonSettings()
                            }
                        }
                        .setNegativeButton("취소", null).show()
                }.apply {
                    setTextColor(COLOR_DANGER)
                    layoutParams = LinearLayout.LayoutParams(-1, dp(48))
                        .apply { topMargin = dp(16) }
                },
            )
        }
        fun saveChild() {
            val childName = name.text.toString().trim()
            if (childName.isBlank()) {
                Toast.makeText(this, "이름을 입력해 주세요.", Toast.LENGTH_LONG).show()
                return
            }
            val g = grade()
            val l = level()
            val newChildId = if (existing == null) {
                "child-" + UUID.randomUUID().toString().take(8)
            } else null
            val updated = if (existing == null) {
                familyAdmin().addChild(
                    newChildId!!, childName, g, l, colorName = color(),
                )
            } else {
                familyAdmin().updateChildBasic(
                    existing.id, childName, g, l, colorName = color(),
                )
            }
            saveFamilyAdmin(updated)
            editDialog.dismiss()
            // Push the profile (incl. colour) to the family docs so
            // paired child devices converge; local save already
            // happened, so a sync failure only delays convergence.
            // ensureFamily restores the server roster first (#193),
            // so this write can never resurrect an archived child.
            if (FamilyAuth.isParentSignedIn(this) &&
                FirebaseSync.familyId(this) != null
            ) {
                FamilyAuth.ensureFamily(
                    this, updated.familyName, updated.children,
                ) { }
            }
            // User 2026-12-25 (v0.10.38): a brand-new child goes
            // straight to the pairing-code approval dialog with
            // the child pre-selected. The old route (register a
            // device name/type, then home) ended unpaired while
            // looking connected. Cancelling lands on the parent
            // home, which now shows 아직 연결 안 됨 + the code
            // button. Editing an existing profile stays in settings.
            when (ChildPairingFlow.nextAfterSave(isNewChild = newChildId != null)) {
                ChildSaveNext.PAIRING_CODE_DIALOG -> {
                    showParentHome()
                    afterParentDialog = { showParentHome() }
                    approvePairingDialog(preselectChildId = newChildId)
                }
                ChildSaveNext.STAY_IN_SETTINGS -> showFamilyAdmin()
            }
        }
        editDialog = AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle(if (existing == null) "자녀 추가" else "자녀 수정")
            .setView(form)
            .setPositiveButton(if (existing == null) "추가" else "저장", null)
            .setNegativeButton("취소", null)
            .create()
        editDialog.setOnShowListener {
            editDialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener {
                    // #193: same-name guard. The roster was restored
                    // before this dialog opened, so a same-name child
                    // here is very likely the same kid; creating
                    // another splits the ledger. The parent can still
                    // proceed for a genuinely different child.
                    val childName = name.text.toString().trim()
                    val duplicates = if (existing == null) {
                        ParentRestore.sameNameChildren(
                            familyAdmin().children, childName,
                        )
                    } else {
                        emptyList()
                    }
                    if (duplicates.isEmpty()) {
                        saveChild()
                    } else {
                        AlertDialog.Builder(this, R.style.DapulgoDialog)
                            .setTitle("같은 이름의 자녀가 있어요")
                            .setMessage(
                                "'$childName' 자녀가 이미 등록돼 있어요. " +
                                    "같은 아이라면 새로 만들지 말고 기존 " +
                                    "자녀를 써 주세요. 새로 만들면 보상 " +
                                    "기록이 두 자녀에게 나뉘고 기기도 " +
                                    "다시 페어링해야 해요.",
                            )
                            .setPositiveButton("기존 자녀 쓰기") { _, _ ->
                                editDialog.dismiss()
                                showCommonSettings()
                            }
                            .setNegativeButton("다른 아이예요, 추가") { _, _ ->
                                saveChild()
                            }
                            .show()
                    }
                }
        }
        editDialog.show()
    }

    /**
     * #193 child delete = server archive first, then local removal.
     * Hard delete is denied by firestore.rules, so the server doc is
     * soft-archived (ledger untouched, restorable from the 정리
     * screen). If the archive write fails the local copy stays, so the
     * child does not silently reappear on the next roster restore.
     * Without a family link there is nothing on the server to archive.
     */
    private fun deleteChild(child: ManagedChild, onDone: () -> Unit) {
        if (!FamilyAuth.isParentSignedIn(this) ||
            FirebaseSync.familyId(this) == null
        ) {
            saveFamilyAdmin(familyAdmin().removeChild(child.id))
            Toast.makeText(
                this,
                "이 기기 목록에서 지웠어요. 서버 가족에 연결돼 있지 않아 " +
                    "서버 기록은 건드리지 않았어요.",
                Toast.LENGTH_LONG,
            ).show()
            onDone()
            return
        }
        FamilyAuth.setChildArchived(this, child.id, archived = true) { result ->
            Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
            if (result.ok) {
                saveFamilyAdmin(familyAdmin().removeChild(child.id))
                onDone()
            }
            // On failure keep the local child and stay in the dialog:
            // deleting only locally would resurrect on next restore.
        }
    }

    /**
     * #193 중복·보관 자녀 정리: server roster with device-link and
     * duplicate-name markers. Nothing is auto-deleted; the parent
     * archives orphans/duplicates one by one (soft delete, ledger
     * kept) and can un-archive from the 보관 목록 below.
     */
    private fun showChildCleanup() {
        navTab = "settings"
        screen = Screen.PARENT_SUB
        stopSpeaking(); onHome = false
        val layout = screenLayout()
        layout.addView(subHeader("중복·보관 자녀 정리"))
        layout.addView(
            text(
                "서버에 등록된 자녀 전체예요. 기기 연결이 없거나 같은 " +
                    "이름이 겹치는 자녀는 정리 후보로 표시해요. 자동으로 " +
                    "지우지 않으니 확인하고 하나씩 보관해 주세요. 보관해도 " +
                    "보상 원장 기록은 남고, 아래 보관 목록에서 복원하면 " +
                    "같은 기록으로 다시 연결돼요.",
                14f, COLOR_MUTED,
            ).withBottomMargin(12),
        )
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        body.addView(text("서버 목록을 불러오는 중이에요…", 15f, COLOR_MUTED))
        layout.addView(body)
        setContentView(screenWithBottom(layout, null))
        FamilyAuth.fetchFamilyRoster(this) { roster, error ->
            if (screen != Screen.PARENT_SUB) return@fetchFamilyRoster
            body.removeAllViews()
            if (roster == null) {
                body.addView(
                    text(
                        "목록을 내려받지 못했어요. ${error ?: "네트워크를 확인해 주세요."}",
                        15f, COLOR_DANGER,
                    ),
                )
                body.addView(secondaryButton("다시 시도") { showChildCleanup() })
                return@fetchFamilyRoster
            }
            val candidates = ParentRestore.cleanupCandidates(
                roster.children, roster.devices,
            )
            body.addView(sectionLabel("등록된 자녀 (${candidates.size}명)"))
            if (candidates.isEmpty()) {
                body.addView(
                    text("서버에 등록된 자녀가 없어요.", 15f, COLOR_MUTED)
                        .withBottomMargin(8),
                )
            }
            for (candidate in candidates) {
                val child = candidate.child
                val cardView = card()
                val badges = mutableListOf<String>()
                if (candidate.duplicateName) badges += "같은 이름 중복"
                if (candidate.orphan) badges += "기기 연결 없음"
                cardView.addView(
                    text(
                        "${child.name} · 초${child.grade} · 난이도 ${child.level}" +
                            if (badges.isEmpty()) "" else "  (${badges.joinToString(", ")})",
                        16f,
                        if (candidate.needsReview) COLOR_DANGER else COLOR_INK,
                        bold = true,
                    ).withBottomMargin(4),
                )
                cardView.addView(
                    text(
                        if (candidate.orphan) {
                            "연결된 기기가 없어요. 예전에 만들다 만 중복 " +
                                "자녀일 수 있어요."
                        } else {
                            "연결 기기: ${candidate.linkedDeviceNames.joinToString(", ")}"
                        },
                        14f, COLOR_MUTED,
                    ).withBottomMargin(8),
                )
                cardView.addView(secondaryButton("이 자녀 보관") {
                    AlertDialog.Builder(this, R.style.DapulgoDialog)
                        .setTitle("${child.name} 보관")
                        .setMessage(
                            "목록과 기기 연결에서 사라져요. 보상 원장 " +
                                "기록은 지워지지 않고 남으며, 보관 목록에서 " +
                                "복원하면 같은 기록으로 다시 연결돼요.",
                        )
                        .setPositiveButton("보관") { _, _ ->
                            FamilyAuth.setChildArchived(
                                this, child.id, archived = true,
                            ) { result ->
                                Toast.makeText(
                                    this, result.message, Toast.LENGTH_LONG,
                                ).show()
                                if (result.ok) {
                                    saveFamilyAdmin(
                                        familyAdmin().removeChild(child.id),
                                    )
                                    showChildCleanup()
                                }
                            }
                        }
                        .setNegativeButton("취소", null)
                        .show()
                })
                body.addView(cardView.withBottomMargin(10))
            }
            val archived = roster.children.filter { it.archived }
            body.addView(sectionLabel("보관된 자녀 (${archived.size}명)"))
            if (archived.isEmpty()) {
                body.addView(
                    text("보관된 자녀가 없어요.", 15f, COLOR_MUTED)
                        .withBottomMargin(8),
                )
            }
            for (child in archived) {
                val cardView = card()
                cardView.addView(
                    text(
                        "${child.name} · 초${child.grade} · 난이도 ${child.level}",
                        16f, COLOR_INK, bold = true,
                    ).withBottomMargin(8),
                )
                cardView.addView(secondaryButton("복원") {
                    FamilyAuth.setChildArchived(
                        this, child.id, archived = false,
                    ) { result ->
                        Toast.makeText(this, result.message, Toast.LENGTH_LONG)
                            .show()
                        if (result.ok) {
                            FamilyAuth.restoreFamilyRoster(this) { _, _ ->
                                showChildCleanup()
                            }
                        }
                    }
                }.withBottomMargin(8))
                // #197: real delete, PIN + name confirmation.
                cardView.addView(secondaryButton("완전 삭제 (기록까지 전부)") {
                    confirmDeleteArchivedChild(child.id, child.name)
                }.apply { setTextColor(COLOR_DANGER) })
                body.addView(cardView.withBottomMargin(10))
            }
        }
    }



    /**
     * #197: permanently delete an archived child with all records.
     * Two gates before anything is touched: the parent PIN (any
     * parent's, #198) and typing the child's name exactly. Only
     * archived children reach here; the server re-checks the
     * archived flag in FamilyAuth and in firestore.rules.
     */
    private fun confirmDeleteArchivedChild(childId: String, childName: String) {
        parentGate {
            val form = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), 0)
            }
            form.addView(
                text(
                    "'$childName' 자녀와 보상 원장·문제풀이 기록·사용 " +
                        "기록·시간 요청까지 전부 삭제해요. 복원할 수 없어요.\n\n" +
                        "계속하려면 자녀 이름을 그대로 입력해 주세요.",
                    15f, COLOR_MUTED,
                ).withBottomMargin(10),
            )
            val nameInput = labeledInput(
                form, "자녀 이름", "", numeric = false, last = true,
            )
            AlertDialog.Builder(this, R.style.DapulgoDialog)
                .setTitle("완전 삭제")
                .setView(form)
                .setPositiveButton("전부 삭제") { _, _ ->
                    if (nameInput.text.toString().trim() != childName) {
                        Toast.makeText(
                            this,
                            "이름이 맞지 않아 삭제하지 않았어요.",
                            Toast.LENGTH_LONG,
                        ).show()
                        return@setPositiveButton
                    }
                    Toast.makeText(
                        this, "삭제 중이에요…", Toast.LENGTH_SHORT,
                    ).show()
                    FamilyAuth.deleteArchivedChild(this, childId) { result ->
                        Toast.makeText(
                            this, result.message, Toast.LENGTH_LONG,
                        ).show()
                        if (result.ok) {
                            // Local copies go too, or the next sync
                            // would re-upload the deleted records.
                            UsageMeter.purgeChild(this, childId)
                            saveStudyHistory(
                                loadStudyHistory().withoutChild(childId),
                            )
                            showChildCleanup()
                        }
                    }
                }
                .setNegativeButton("취소", null)
                .show()
        }
    }

    /**
     * 기기·페어링 (P03), reworked for #190 (2026-12-25): one entry,
     * one flow. "자녀 기기 연결하기" opens [approvePairingDialog],
     * which picks child + device (new or existing) + the 6-digit
     * code the child device minted, and only a successful approval
     * saves anything. The old screen had three competing paths
     * (top approval button, yellow banner button, device-only
     * registration form ending in "등록했어요" before any real
     * connection) plus local pairing-code rows ("코드 없음" /
     * "코드 다시 발급") that meant nothing to the real flow.
     *
     * Existing devices show 연결됨 / 연결 대기 plainly; a waiting
     * device's "이어서 연결" reopens the same dialog with that
     * device and its children pre-selected. Card actions are
     * compact chips in one row (#190 user note), with the danger
     * action kept visually separate. Paired devices get
     * "벨소리 울리기" (#191).
     */
    private fun showDeviceAdmin(preselectChildId: String? = null) {
        navTab = "settings"
        screen = Screen.PARENT_SUB
        stopSpeaking(); onHome = false
        val state = familyAdmin()
        val layout = screenLayout()
        layout.addView(subHeader("기기·페어링"))
        val addedChild = preselectChildId?.let { state.child(it) }
        if (addedChild != null) {
            val note = card(fill = COLOR_ACCENT_BG, stroke = COLOR_ACCENT_BORDER)
            note.addView(
                text(
                    "${addedChild.name} 프로필을 저장했어요",
                    16f, COLOR_ACCENT_INK, bold = true,
                ).withBottomMargin(4),
            )
            note.addView(
                text(
                    "아래 [자녀 기기 연결하기]에서 ${addedChild.name}이(가) " +
                        "미리 선택돼 있어요. 자녀 기기에 뜬 6자리 코드를 " +
                        "입력해 승인하면 연결이 끝나요.",
                    14f, COLOR_ACCENT_INK,
                ),
            )
            layout.addView(note)
        }
        layout.addView(primaryButton("자녀 기기 연결하기") {
            afterParentDialog = { showDeviceAdmin() }
            approvePairingDialog(preselectChildId = preselectChildId)
        }.withBottomMargin(6))
        layout.addView(
            text(
                "자녀 기기에 다풀고를 설치해 [페어링 코드 받기]를 누르면 " +
                    "6자리 코드가 떠요. 연결할 자녀와 기기를 고르고 그 " +
                    "코드를 입력해 승인하면 한 번에 연결돼요.",
                14f, COLOR_MUTED,
            ).withBottomMargin(14),
        )
        layout.addView(
            sectionLabelWithHelp(
                "등록된 기기", "기기·페어링",
                "연결됨: 코드 승인이 끝나 자녀 기기와 실제로 연결된 " +
                    "기기예요. 벨소리 울리기와 허용 앱 설정을 쓸 수 있어요.\n\n" +
                    "연결 대기: 기기 정보만 있고 아직 코드 승인이 안 된 " +
                    "기기예요. [이어서 연결]을 눌러 코드만 입력하면 돼요.\n\n" +
                    "연결 해제를 누르면 목록에서 바로 삭제돼요. " +
                    "학습 기록과 남은 시간은 지워지지 않아요.",
            ),
        )
        if (state.devices.none { !it.revoked }) {
            layout.addView(
                text(
                    "아직 등록한 기기가 없어요. 위 [자녀 기기 연결하기]로 " +
                        "첫 기기를 연결해 주세요.",
                    16f, COLOR_MUTED,
                ).withBottomMargin(12),
            )
        }
        for (device in state.devices.filter { !it.revoked }) {
            val names = device.childIds
                .mapNotNull { state.child(it)?.name }.joinToString(", ")
            val c = card()
            c.addView(
                text(
                    "${device.name} · " +
                        if (device.deviceType == "tablet") "태블릿" else "폰",
                    18f, COLOR_INK, bold = true,
                ),
            )
            c.addView(infoRow("연결 자녀", names.ifBlank { "없음" }))
            c.addView(
                infoRow(
                    "상태",
                    if (device.isPaired) {
                        "연결됨" + if (device.isShared) " · 공용 기기" else ""
                    } else {
                        "연결 대기 · 코드 입력 승인이 필요해요"
                    },
                ),
            )
            // Compact chip row (#190): main actions side by side,
            // danger action separate below.
            val chipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(8)
                }
            }
            fun chip(label: String, first: Boolean, action: () -> Unit) {
                chipRow.addView(
                    compactButton(label, heightDp = 40) { action() }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                            .apply { if (!first) leftMargin = dp(6) }
                    },
                )
            }
            if (device.isPaired) {
                chip("벨소리 울리기", first = true) { ringDeviceDialog(device) }
            } else {
                chip("이어서 연결", first = true) {
                    afterParentDialog = { showDeviceAdmin() }
                    approvePairingDialog(preselectDeviceId = device.id)
                }
            }
            chip("기기별 설정 · 허용 앱", first = false) {
                goDeeper({ showDeviceAdmin() }) { showDeviceAppSettings(device) }
            }
            c.addView(chipRow)
            c.addView(
                compactButton("연결 해제·삭제", heightDp = 36) {
                    AlertDialog.Builder(this, R.style.DapulgoDialog)
                        .setTitle("${device.name} 연결 해제·삭제")
                        .setMessage(
                            "해제하면 이 기기는 목록에서 바로 삭제돼요. " +
                                "학습 기록과 남은 시간은 남아요.",
                        )
                        .setPositiveButton("해제·삭제") { _, _ ->
                            saveFamilyAdmin(familyAdmin().removeDevice(device.id))
                            showDeviceAdmin()
                        }
                        .setNegativeButton("취소", null).show()
                }.apply {
                    setTextColor(COLOR_DANGER)
                    background = ripple(COLOR_PINK_BG, null, 14)
                    layoutParams = LinearLayout.LayoutParams(-1, dp(36))
                        .apply { topMargin = dp(6) }
                },
            )
            layout.addView(c)
        }
        setContentView(screenWithBottom(layout, null))
    }

    /**
     * Parent "벨소리 울리기" (#191): send the ring command and show
     * live state — waiting for the child device, ringing (acked),
     * or stopped — so an offline device is distinguishable from a
     * ringing one. Stoppable from here; auto-stops after 1 minute.
     */
    private fun ringDeviceDialog(device: ManagedDevice) {
        val statusView = text(
            "벨소리를 보내는 중이에요…", 15f, COLOR_INK,
        ).apply { setPadding(dp(20), dp(8), dp(20), 0) }
        var listener: com.google.firebase.firestore.ListenerRegistration? = null
        val dialog = AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("${device.name} 벨소리 울리기")
            .setMessage(
                "무음·진동이어도 가장 큰 소리로 울려요. " +
                    "방해금지 모드에서는 기기 설정에 따라 소리가 " +
                    "막힐 수 있어요.",
            )
            .setView(statusView)
            .setPositiveButton("벨소리 끄기") { _, _ ->
                DeviceCommands.stopRing(this, device.id)
            }
            .setNegativeButton("닫기", null)
            .create()
        dialog.setOnDismissListener { listener?.remove() }
        dialog.show()
        val sentAtMs = System.currentTimeMillis()
        listener = DeviceCommands.listenRingState(this, device.id) { state ->
            if (state == null || state.requestedAtMs < sentAtMs - 5_000L) {
                return@listenRingState
            }
            statusView.text = when (state.status) {
                DeviceCommands.STATUS_REQUESTED ->
                    "보냈어요. 자녀 기기 응답을 기다리는 중이에요. " +
                        "기기가 꺼져 있거나 오프라인이면 응답이 없어요."
                DeviceCommands.STATUS_ACKED ->
                    "자녀 기기가 받았어요. 최대 볼륨으로 울리는 중이에요. " +
                        "1분 뒤 자동으로 꺼져요."
                DeviceCommands.STATUS_DONE ->
                    "1분이 지나 벨소리가 자동으로 꺼졌어요."
                DeviceCommands.STATUS_STOPPED ->
                    "벨소리가 꺼졌어요."
                else -> statusView.text
            }
        }
        DeviceCommands.requestRing(this, device.id) { result ->
            if (!result.ok) statusView.text = result.message
        }
    }


    /**
     * 기기별 설정 (user direction 2026-12-24): 공통 설정 → 기기 관리 →
     * 기기별 설정. Installed apps differ per device, so the allowed
     * list is picked from THIS device's published app list, never a
     * family-common list. No separate 만료 차단 toggle: study time is
     * one shared pool — while it remains every app may run, and once
     * it ends the lock allows only these apps and blocks the rest.
     */
    private fun showDeviceAppSettings(device: ManagedDevice) {
        navTab = "settings"
        screen = Screen.PARENT_SUB
        stopSpeaking(); onHome = false
        val layout = screenLayout()
        layout.addView(subHeader("${device.name} · 기기별 설정"))
        layout.addView(sectionLabel("허용 앱"))
        layout.addView(
            text(
                "시간이 끝난 뒤 잠금 중에도 열 수 있는 앱이에요. " +
                    "허용하지 않은 앱은 잠금 중에 전부 차단돼요. " +
                    "이 기기에 설치된 앱만 보여요.",
                14f, COLOR_MUTED,
            ).withBottomMargin(10),
        )
        val box = card()
        box.addView(text("이 기기의 앱 목록을 불러오는 중…", 15f, COLOR_MUTED))
        layout.addView(box)
        if (FamilyAuth.pairedDeviceId(this) == device.id) {
            layout.addView(secondaryButton("이 기기 잠금·권한·타임라인") {
                startActivity(Intent(this, GuardSettingsActivity::class.java))
            }.withBottomMargin(8))
        }
        layout.addView(secondaryButton("기기 관리로") { showDeviceAdmin() })
        setContentView(screenWithBottom(layout, null))

        val isThisDevice = FamilyAuth.pairedDeviceId(this) == device.id
        // Firestore allowedPackages is parent-account-only (rules): a
        // child device in a parent PIN session has an anonymous account,
        // so its save must stay local instead of being rejected (#9).
        val canWriteRemote =
            FamilyAuth.isParentSignedIn(this) && FirebaseSync.familyId(this) != null
        fun render(apps: List<InstalledApp>, allowed: MutableSet<String>, localOnly: Boolean, note: String?) {
            // Search-to-add (user direction 2026-12-24): never dump
            // the whole installed list; show only allowed apps and
            // search results for adding more.
            box.removeAllViews()
            if (note != null) {
                box.addView(text(note, 14f, COLOR_MUTED).withBottomMargin(8))
            }
            if (apps.isEmpty()) {
                box.addView(
                    text(
                        "아직 이 기기의 앱 목록이 올라오지 않았어요. " +
                            "자녀 기기에서 다풀고를 한 번 열면 설치된 앱 목록이 올라와요.",
                        15f, COLOR_MUTED,
                    ),
                )
                return
            }
            fun save() {
                if (isThisDevice) {
                    // This device's own guard reads local state first: save
                    // locally right away even when the Firestore policy
                    // write is parent-only (#9 P1-5).
                    GuardState.setAllowedPackages(this@MainActivity, allowed)
                    GuardState.setExpiredPackages(this@MainActivity, emptySet())
                }
                if (!localOnly) {
                    DeviceAppPolicySync.saveAllowed(
                        this@MainActivity, device.id, allowed,
                    ) { ok, message ->
                        if (!ok) {
                            Toast.makeText(
                                this@MainActivity, message, Toast.LENGTH_LONG,
                            ).show()
                            if (!isThisDevice) showDeviceAppSettings(device)
                        } else if (isThisDevice) {
                            // Policy landed: do not let an older applied
                            // mark re-apply over the just-saved list.
                            GuardState.setAppPolicyAppliedAtMs(
                                this@MainActivity, System.currentTimeMillis(),
                            )
                        }
                    }
                }
            }
            val allowedBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            fun renderAllowed() {
                allowedBox.removeAllViews()
                val allowedApps = apps.filter { it.packageName in allowed }
                if (allowedApps.isEmpty()) {
                    allowedBox.addView(
                        text(
                            "아직 허용한 앱이 없어요. 아래에서 검색해 추가해 주세요.",
                            15f, COLOR_MUTED,
                        ).withBottomMargin(8),
                    )
                }
                for (app in allowedApps) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(4), dp(6), dp(4), dp(6))
                    }
                    row.addView(
                        text(app.label, 16f, COLOR_INK).apply {
                            maxLines = 1
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                        },
                    )
                    row.addView(compactButton("빼기") {
                        allowed.remove(app.packageName)
                        save()
                        renderAllowed()
                    })
                    allowedBox.addView(row)
                }
            }
            renderAllowed()
            box.addView(allowedBox)
            val searchInput = EditText(this).apply {
                hint = "앱 검색해서 추가"
                textSize = 16f
                setSingleLine(true)
                layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply {
                    topMargin = dp(10)
                }
            }
            box.addView(searchInput)
            val resultsBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            box.addView(resultsBox)
            fun renderResults(query: String) {
                resultsBox.removeAllViews()
                val q = query.trim()
                if (q.isEmpty()) return
                val matches = apps.filter {
                    it.packageName !in allowed &&
                        (it.label.contains(q, ignoreCase = true) ||
                            it.packageName.contains(q, ignoreCase = true))
                }.take(20)
                if (matches.isEmpty()) {
                    resultsBox.addView(
                        text("이 기기에서 '$q' 앱을 찾지 못했어요.", 14f, COLOR_MUTED)
                            .withBottomMargin(4),
                    )
                    return
                }
                for (app in matches) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(4), dp(6), dp(4), dp(6))
                    }
                    row.addView(
                        text(app.label, 16f, COLOR_INK).apply {
                            maxLines = 1
                            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                        },
                    )
                    row.addView(compactButton("추가") {
                        allowed.add(app.packageName)
                        save()
                        renderAllowed()
                        renderResults(searchInput.text.toString())
                    })
                    resultsBox.addView(row)
                }
            }
            searchInput.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    renderResults(s?.toString().orEmpty())
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }

        DeviceAppPolicySync.load(this, device.id) { result ->
            val policy = result.policy
            when {
                // This-device branch must come first (#9 P1-5): the old
                // order sent a child device with a published app list
                // down the remote path even before checking isThisDevice.
                isThisDevice -> {
                    DeviceAppPolicySync.publishAndApply(this, device.id)
                    render(
                        DeviceAppPolicySync.localInstalledApps(this),
                        GuardState.allowedPackages(this).toMutableSet(),
                        localOnly = !canWriteRemote,
                        note = if (canWriteRemote) {
                            "이 기기에 설치된 앱이에요."
                        } else {
                            "이 기기에 설치된 앱이에요. 저장은 이 기기에 바로 적용되고, " +
                                "다른 기기 허용 앱은 부모님 폰에서 바꿔 주세요."
                        },
                    )
                }
                result.ok && policy != null && policy.installedApps.isNotEmpty() ->
                    render(
                        policy.installedApps,
                        policy.prunedToInstalled().allowedPackages.toMutableSet(),
                        localOnly = false,
                        note = null,
                    )
                result.ok ->
                    render(emptyList(), mutableSetOf(), localOnly = false, note = null)
                else ->
                    render(
                        emptyList(), mutableSetOf(), localOnly = false,
                        note = result.message,
                    )
            }
        }
    }

    private fun showChildPolicy(childId: String) {
        navTab = "settings"
        screen = Screen.PARENT_SUB
        stopSpeaking(); onHome = false
        val state = familyAdmin()
        val child = state.child(childId) ?: run { showParentHome(); return }
        val layout = screenLayout()
        layout.addView(subHeader("설정"))
        layout.addView(settingsTabs(childId, "시간"))
        layout.addView(
            text("${child.name} 기준으로 바꿔요.", 13f, COLOR_MUTED)
                .withBottomMargin(4),
        )
        // S1: 저장 버튼 없이 바꾸면 자동 저장한다.
        val autoSaveStatus = text(
            "", 13f, COLOR_MUTED,
        ).withBottomMargin(8).apply {
            visibility = View.GONE
        }
        layout.addView(autoSaveStatus)
        var scheduleAutoSave: () -> Unit = {}
        layout.addView(
            sectionLabelWithHelp(
                "요일별 기본 시간 (분)", "요일별 기본 시간",
                "문제를 안 풀어도 매일 기본으로 주는 시간이에요.\n\n" +
                    "예시: 평일 60분, 주말 120분으로 두면 토요일 아침에 120분부터 시작해요.",
            ),
        )
        val days = listOf("월", "화", "수", "목", "금", "토", "일")
        val form = card()
        // One-line rows + tap sheet (design opt1, pickle proposal
        // 2026-12-23, applied 2026-12-24): seven expanded
        // stepper+preset blocks made this screen ~35 buttons tall.
        // Restore an unsaved draft after a 보상 방식 round-trip
        // (v0.10.39: edits used to evaporate on re-render).
        val weekdayValues = if (policyDraftChildId == childId) {
            policyDraftWeekday?.toMutableList()
                ?: child.baseMinutesByWeekday.toMutableList()
        } else {
            child.baseMinutesByWeekday.toMutableList()
        }
        val weekdayValueViews = mutableListOf<TextView>()
        for (index in days.indices) {
            if (index > 0) {
                form.addView(View(this).apply {
                    setBackgroundColor(COLOR_BORDER)
                    layoutParams = LinearLayout.LayoutParams(-1, dp(1))
                })
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(4), dp(14), dp(4), dp(14))
                contentDescription = "${days[index]}요일 기본 시간 바꾸기"
            }
            row.addView(
                text("${days[index]}요일", 16f, COLOR_INK, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                },
            )
            val valueView = text(
                "${weekdayValues[index]}분 ›", 16f, COLOR_PRIMARY_DARK, bold = true,
            )
            weekdayValueViews.add(valueView)
            row.addView(valueView)
            row.setOnClickListener {
                weekdayMinutesSheet("${days[index]}요일", weekdayValues[index]) { picked ->
                    weekdayValues[index] = picked
                    weekdayValueViews[index].text = "${picked}분 ›"
                    scheduleAutoSave()
                }
            }
            form.addView(row)
        }
        layout.addView(form)
        layout.addView(
            sectionLabelWithHelp(
                "지난번 남은 시간 이월", "남은 시간 이월",
                "어제 안 쓰고 남은 시간의 일부를 오늘로 넘겨요. 매일 06:00에 정산해요.\n\n" +
                    "예시: 어제 20분이 남고 이월 비율 50%면 오늘 10분이 더해져요. " +
                    "최소 점수 조건을 두면 그 점수를 넘긴 날만 이월돼요.",
            ),
        )
        val carryCard = card()
        val draftForChild = policyDraftChildId == childId
        val carrySwitch = Switch(this).apply {
            text = "이월 사용"; textSize = 17f
            isChecked = if (draftForChild) {
                policyDraftCarryEnabled ?: child.carryoverConfig.enabled
            } else {
                child.carryoverConfig.enabled
            }
        }
        carryCard.addView(carrySwitch)
        val ratioInput = presetStepperInput(
            carryCard, "이월 비율 % (0~100)",
            if (draftForChild) {
                policyDraftRatio ?: child.carryoverConfig.ratioPercent.toString()
            } else {
                child.carryoverConfig.ratioPercent.toString()            },
            presets = listOf(0, 30, 50, 100), step = 5, max = 100, suffix = "%",
        )
        val minScoreInput = presetStepperInput(
            carryCard, "최소 점수 조건 (비우면 끔)",
            if (draftForChild) {
                policyDraftMinScore
                    ?: child.carryoverConfig.minScorePercent?.toString() ?: ""
            } else {
                child.carryoverConfig.minScorePercent?.toString() ?: ""
            },
            presets = listOf(60, 70, 80, 90), step = 5, max = 100, allowOff = true, last = true,
        )
        layout.addView(carryCard)
        // 탭을 오가도 저장 안 한 기본 설정이 남게 캡처해 둔다.
        policyDraftCapture = {
            policyDraftChildId = childId
            policyDraftWeekday = weekdayValues.toMutableList()
            policyDraftCarryEnabled = carrySwitch.isChecked
            policyDraftRatio = ratioInput.text.toString()
            policyDraftMinScore = minScoreInput.text.toString()
        }
        // S1 자동 저장: 검증에 걸리면 저장하지 않고 상태줄에 알린다.
        // 값이 저장된 값과 같으면 이력·정책 버전을 건드리지 않는다.
        fun autoSavePolicy() {
            val current = familyAdmin().child(childId) ?: return
            val carryErrors = RewardSettingsValidation.validateCarryover(
                enabled = carrySwitch.isChecked,
                ratioPercent = ratioInput.text.toString(),
                minScorePercent = minScoreInput.text.toString(),
            )
            if (carryErrors.isNotEmpty()) {
                autoSaveStatus.text = "아직 저장 안 됐어요: " +
                    carryErrors.joinToString(" ") { it.message }
                autoSaveStatus.setTextColor(COLOR_DANGER)
                autoSaveStatus.visibility = View.VISIBLE
                return
            }
            val values = weekdayValues.map { it.coerceIn(0, 1439) }
            val carryover = CarryoverConfig(
                enabled = carrySwitch.isChecked,
                ratioPercent = ratioInput.text.toString().toIntOrNull()
                    ?.coerceIn(0, 100) ?: current.carryoverConfig.ratioPercent,
                minScorePercent = minScoreInput.text.toString().trim()
                    .toIntOrNull()?.coerceIn(0, 100),
            )
            if (current.baseMinutesByWeekday == values &&
                current.carryoverConfig == carryover
            ) {
                autoSaveStatus.text = ""
                autoSaveStatus.visibility = View.GONE
                return
            }
            saveFamilyAdmin(
                familyAdmin().updateChildPolicy(
                    childId, values,
                    updatedBy = familyAdmin().parentName,
                    nowMs = System.currentTimeMillis(),
                    carryoverConfig = carryover,
                ),
            )
            publishChildPolicy(childId)
            if (policyDraftChildId == childId) {
                policyDraftChildId = null
                policyDraftWeekday = null
                policyDraftCarryEnabled = null
                policyDraftRatio = null
                policyDraftMinScore = null
            }
            autoSaveStatus.text = "자동 저장됐어요. 이력 탭에서 확인할 수 있어요."
            autoSaveStatus.setTextColor(COLOR_PRIMARY_DARK)
            autoSaveStatus.visibility = View.VISIBLE
            WidgetUpdater.refreshAll(this)
        }
        val autoSaveHandler = Handler(Looper.getMainLooper())
        var pendingAutoSave: Runnable? = null
        scheduleAutoSave = {
            pendingAutoSave?.let { autoSaveHandler.removeCallbacks(it) }
            val runnable = Runnable { autoSavePolicy() }
            pendingAutoSave = runnable
            autoSaveHandler.postDelayed(runnable, 700)
        }
        carrySwitch.setOnCheckedChangeListener { _, _ -> scheduleAutoSave() }
        ratioInput.afterTextChanged { scheduleAutoSave() }
        minScoreInput.afterTextChanged { scheduleAutoSave() }
        // 옛 버전에서 저장 안 하고 나간 초안이 있으면 들어온 김에 저장한다.
        if (draftForChild) scheduleAutoSave()
        // 변경 이력은 보상 화면에 두지 않는다 (2026-12-24 사용자):
        // 정책 변경·지급 기록은 이력 탭 타임라인에서 다 본다.
        setContentView(screenWithBottom(layout, null))
    }

    private fun showParent(childId: String = activeChildId) {
        navTab = "settings"
        screen = Screen.PARENT_SUB
        stopSpeaking()
        onHome = false
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val layout = screenLayout()

        val childName = familyAdmin().child(childId)?.name
        layout.addView(subHeader("설정"))
        layout.addView(settingsTabs(childId, "보상"))
        if (childName != null) {
            layout.addView(
                text("$childName 기준으로 바꿔요.", 13f, COLOR_MUTED)
                    .withBottomMargin(8),
            )
        }
        // #183: restore an unsaved draft captured when this screen
        // was left; #184: surface already-saved missing required
        // values instead of letting them pay 0 silently.
        val draft = if (rewardDraftChildId == childId) {
            rewardDraftValues
        } else {
            null
        }
        fun initial(key: String): String =
            draft?.get(key) ?: savedRewardValue(key, childId)
        // S1: 저장 버튼 없이 바꾸면 자동 저장한다.
        val autoSaveStatus = text(
            "", 13f, COLOR_MUTED,
        ).withBottomMargin(10).apply {
            visibility = View.GONE
        }
        layout.addView(autoSaveStatus)
        var scheduleAutoSave: () -> Unit = {}
        if (!rewardDraftDirty(childId, questionScope = false)) {
            // 문항 필드 오류는 문항 화면에서 고치므로 여기서는 빼고
            // 보여준다 (v0.10.55 문항 화면 분리).
            val savedErrors = RewardSettingsValidation.validate(
                validationInput(savedRewardValues(childId)),
            ).filter {
                it.field != RewardSettingsValidation.Field.QUESTIONS_PER_RUN
            }
            if (savedErrors.isNotEmpty()) {
                layout.addView(
                    text(
                        "필수값이 비어 있어요: " +
                            savedErrors.joinToString(" ") { it.message },
                        14f, COLOR_DANGER, bold = true,
                    ).withBottomMargin(10),
                )
            }
        }

        // 시간/용돈 tabs (2026-12-24 user): time rewards and money
        // rewards were interleaved in one long scroll (the special
        // bonus card mixed 추가 시간 and 추가 용돈). Each tab keeps
        // its own inputs; both boxes stay in the hierarchy (one
        // GONE) so switching tabs never loses an unsaved value, and
        // the single save button below writes both tabs at once.
        val timeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val allowanceBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val pillTabs = currentTheme == AppTheme.TOSS
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            if (pillTabs) {
                background = rounded(COLOR_SELECTED_BG, null, 14)
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }
        }
        fun tabButton(label: String): Button = Button(this).apply {
            text = label
            textSize = 16f
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            minHeight = dp(44)
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
        }
        val timeTab = tabButton("시간 보상 · ON")
        val allowanceTab = tabButton("용돈 보상")
        var allowanceOn = initial(KEY_ALLOWANCE_ENABLED).toBoolean()
        var allowanceSelected = false
        fun renderTabs(showAllowance: Boolean) {
            allowanceSelected = showAllowance
            allowanceTab.text =
                "용돈 보상 · " + if (allowanceOn) "ON" else "OFF"
            timeBox.visibility = if (showAllowance) View.GONE else View.VISIBLE
            allowanceBox.visibility = if (showAllowance) View.VISIBLE else View.GONE
            if (pillTabs) {
                timeTab.background = ripple(
                    if (showAllowance) COLOR_SELECTED_BG else COLOR_PRIMARY,
                    null, 10,
                )
                timeTab.setTextColor(
                    if (showAllowance) COLOR_PRIMARY_DARK else COLOR_ON_PRIMARY,
                )
                allowanceTab.background = ripple(
                    if (showAllowance) COLOR_PRIMARY else COLOR_SELECTED_BG,
                    null, 10,
                )
                allowanceTab.setTextColor(
                    if (showAllowance) COLOR_ON_PRIMARY else COLOR_PRIMARY_DARK,
                )
            } else {
                // Underline tabs: selected tab gets a primary bottom
                // edge (layered drawable), unselected stays plain.
                fun underline(selected: Boolean) =
                    android.graphics.drawable.LayerDrawable(
                        arrayOf(
                            rounded(COLOR_BG, null, 0),
                            GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                setColor(
                                    if (selected) COLOR_PRIMARY
                                    else COLOR_BORDER,
                                )
                            },
                        ),
                    ).apply {
                        setLayerInset(1, 0, dp(42), 0, 0)
                    }
                timeTab.background = underline(!showAllowance)
                allowanceTab.background = underline(showAllowance)
                timeTab.setTextColor(
                    if (showAllowance) COLOR_MUTED else COLOR_PRIMARY_DARK,
                )
                allowanceTab.setTextColor(
                    if (showAllowance) COLOR_PRIMARY_DARK else COLOR_MUTED,
                )
            }
            timeTab.contentDescription =
                if (showAllowance) "시간 보상 탭, 켜짐" else "시간 보상 탭, 켜짐 (선택됨)"
            allowanceTab.contentDescription =
                "용돈 보상 탭, " + (if (allowanceOn) "켜짐" else "꺼짐") +
                    if (showAllowance) " (선택됨)" else ""
        }
        timeTab.setOnClickListener { renderTabs(false) }
        allowanceTab.setOnClickListener { renderTabs(true) }
        tabRow.addView(timeTab)
        tabRow.addView(allowanceTab)
        layout.addView(tabRow.withBottomMargin(12))
        layout.addView(timeBox)
        layout.addView(allowanceBox)
        renderTabs(false)

        timeBox.addView(
            sectionLabelWithHelp(
                "보상 방식", "보상 방식",
                "① 점수 비례: 점수만큼 시간. ② 최소 점수: 기준을 넘기면 정해진 시간. " +
                    "③ 구간별: 점수 구간마다 다른 시간. 하나만 골라요.\n\n" +
                    "예시: 1점당 1분이면 80점에 80분이에요.",
            ),
        )
        val modeCard = card()
        val modeGroup = RadioGroup(this)
        // One rule only (user 2026-12-24): the mixed mode is gone, and
        // a saved MIXED_LONGEST falls back to ①. Checking goes through
        // RadioGroup.check after all buttons exist -- setting
        // isChecked on buttons before they join the group left two
        // buttons lit at once (screenshot 2026-12-24).
        val modes = listOf(
            RewardCalculator.RewardMode.PER_POINT to "① 점수 비례 시간 (1점당 몇 분)",
            RewardCalculator.RewardMode.THRESHOLD to "② 최소 점수 시간 (기준 이상이면 정해진 시간)",
            RewardCalculator.RewardMode.SCORE_BANDS to "③ 점수 구간별 시간",
        )
        val savedMode = initial(KEY_MODE)
            .takeIf { name -> modes.any { it.first.name == name } }
            ?: RewardCalculator.RewardMode.PER_POINT.name
        var selectedRadioId = -1
        for ((mode, label) in modes) {
            val radio = RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                textSize = 16f
                setTextColor(COLOR_INK)
                tag = mode.name
                minHeight = dp(52)
                setPadding(dp(8), dp(10), dp(8), dp(10))
            }
            if (mode.name == savedMode) selectedRadioId = radio.id
            modeGroup.addView(radio)
        }
        if (selectedRadioId >= 0) modeGroup.check(selectedRadioId)
        modeCard.addView(modeGroup)
        timeBox.addView(modeCard)

        timeBox.addView(
            sectionLabelWithHelp(
                "보상 값", "보상 값",
                "고른 보상 방식에 쓰는 숫자예요. 1회 최대 분과 하루 최대 보상 분은 " +
                    "비우면 제한이 없어요. 하루 최대 보상 분은 오늘 이미 받은 " +
                    "보상과 합쳐 그 이상 문제풀이 보상이 늘지 않게 해요. " +
                    "요일별 기본시간과는 별도라, 기본시간보다 작게 정해도 " +
                    "기본시간은 깎이지 않아요.\n\n" +
                    "예시: 구간 표 90:60,70:30 은 90점 이상 60분, 70점 이상 30분이에요.",
            ),
        )
        val valuesCard = card()
        // Only the selected mode's inputs show (user 2026-12-24);
        // each mode's inputs live in their own box so they toggle as
        // one. The per-attempt cap and question count below are
        // common to every mode and stay visible.
        fun modeBox(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val perPointBox = modeBox()
        val thresholdBox = modeBox()
        val bandsBox = modeBox()
        valuesCard.addView(perPointBox)
        valuesCard.addView(thresholdBox)
        valuesCard.addView(bandsBox)
        val minutesPerPoint = labeledInput(
            perPointBox,
            "1점당 분 (예: 1)",
            initial(KEY_MINUTES_PER_POINT),
        )
        val thresholdScore = presetRowInput(
            thresholdBox, "기준 점수", initial(KEY_THRESHOLD_SCORE),
            presets = listOf(60, 70, 80, 90), step = 5, max = 100,
        )
        val thresholdMinutes = presetRowInput(
            thresholdBox, "기준 도달 시 분", initial(KEY_THRESHOLD_MINUTES),
            presets = listOf(10, 20, 30, 60), step = 5, suffix = "분", last = true,
        )
        val scoreBands = labeledInput(
            bandsBox,
            "구간 표 (예: 90:60,70:30)",
            initial(KEY_SCORE_BANDS),
            numeric = false,
        )
        fun renderModeInputs() {
            val checked = modeGroup.findViewById<RadioButton>(
                modeGroup.checkedRadioButtonId,
            )?.tag as? String
            perPointBox.visibility =
                if (checked == RewardCalculator.RewardMode.PER_POINT.name) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
            thresholdBox.visibility =
                if (checked == RewardCalculator.RewardMode.THRESHOLD.name) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
            bandsBox.visibility =
                if (checked == RewardCalculator.RewardMode.SCORE_BANDS.name) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
        }
        modeGroup.setOnCheckedChangeListener { _, _ -> renderModeInputs() }
        renderModeInputs()
        val capMinutes = presetRowInput(
            valuesCard, "1회 최대 분 (비우면 제한 없음)",
            initial(KEY_CAP_MINUTES),
            presets = listOf(20, 30, 60, 90, 120), step = 5, suffix = "분",
            allowOff = true,
        )
        val dailyCapMinutes = presetRowInput(
            valuesCard, "하루 최대 보상 분 (비우면 제한 없음)",
            initial(KEY_CAP_MINUTES_PER_DAY),
            presets = listOf(60, 90, 120, 180, 240), step = 5, min = 5,
            suffix = "분", allowOff = true, last = true,
        )
        timeBox.addView(valuesCard)

        timeBox.addView(
            sectionLabelWithHelp(
                "100점 스페셜 보너스 · 시간", "스페셜 보너스 · 시간",
                "100점을 받으면 시간을 추가로 줘요. 스페셜 추가 용돈은 " +
                    "용돈 탭에서 정해요.",
            ),
        )
        val bonusTimeCard = card()
        val perfectSwitch = Switch(this).apply {
            text = "100점 스페셜 보너스 사용"; textSize = 16f
            isChecked = initial(KEY_PERFECT_ENABLED).toBoolean()
        }
        bonusTimeCard.addView(perfectSwitch)
        val perfectMinutes = presetRowInput(
            bonusTimeCard, "스페셜 추가 시간",
            initial(KEY_PERFECT_MINUTES),
            presets = listOf(0, 5, 10, 15, 20), step = 5, suffix = "분",
            last = true,
        )
        val perfectCapExemptSwitch = Switch(this).apply {
            text = "상한을 넘어도 스페셜 보너스 지급"; textSize = 16f
            isChecked = initial(KEY_PERFECT_CAP_EXEMPT).toBoolean()
        }
        bonusTimeCard.addView(perfectCapExemptSwitch)
        timeBox.addView(bonusTimeCard)

        // 도전 문제 보너스 시간 (2026-12-27 문항 → 보상 탭 이동).
        // 도전 문제 사용 스위치는 문항 탭에 있고, 그 값이 ON일 때만 여기서 조절할 수 있다.
        val challengeOn = initial(KEY_CHALLENGE_ENABLED).toBoolean()
        timeBox.addView(
            sectionLabelWithHelp(
                "도전 문제 보너스", "도전 문제 보너스",
                "하루 1회 도전 문제를 맞히면 받는 보너스 시간이에요. " +
                    "도전 문제를 켜고 끄는 스위치는 문항 탭에 있어요.",
            ),
        )
        val challengeBonusCard = card()
        challengeBonusCard.addView(
            text(
                ChallengeBonusSetting.hintText(challengeOn),
                13f,
                if (challengeOn) COLOR_MUTED else COLOR_DANGER,
                bold = !challengeOn,
            ).withBottomMargin(4),
        )
        val challengeBonus = presetRowInput(
            challengeBonusCard, "도전 성공 보너스 시간",
            initial(KEY_CHALLENGE_BONUS_MINUTES),
            presets = listOf(10, 20, 30, 60), step = 5, max = 600,
            suffix = "분", last = true,
            enabled = ChallengeBonusSetting.isInputEnabled(challengeOn),
            disabledText = ChallengeBonusSetting.VALUE_OFF_LABEL,
        )
        timeBox.addView(challengeBonusCard)

        allowanceBox.addView(
            sectionLabelWithHelp(
                "용돈 적립", "용돈 적립",
                "문제를 풀면 점수에 비례해 용돈이 쌓여요.\n\n" +
                    "예시: 용돈 1점당 10원이면 80점에 800원이 쌓여요.",
            ),
        )
        val allowanceCard = card()
        val allowanceSwitch = Switch(this).apply {
            text = "용돈 적립 사용 (점수 비례)"; textSize = 16f
            isChecked = initial(KEY_ALLOWANCE_ENABLED).toBoolean()
        }
        allowanceCard.addView(allowanceSwitch)
        allowanceSwitch.setOnCheckedChangeListener { _, checked ->
            allowanceOn = checked
            renderTabs(allowanceSelected)
            scheduleAutoSave()
        }
        val allowanceWonPerPoint = labeledInput(
            allowanceCard, "용돈 1점당 원 (예: 10)",
            initial(KEY_ALLOWANCE_WON_PER_POINT),
        )
        val allowanceCap = presetRowInput(
            allowanceCard, "용돈 1회 최대 원 (비우면 제한 없음)",
            initial(KEY_ALLOWANCE_CAP),
            presets = listOf(500, 1000, 2000), step = 100, max = 100000,
            suffix = "원", allowOff = true, last = true,
        )
        allowanceBox.addView(allowanceCard)
        allowanceBox.addView(
            sectionLabelWithHelp(
                "100점 스페셜 보너스 · 용돈", "스페셜 보너스 · 용돈",
                "100점을 받으면 용돈을 추가로 줘요. 스페셜 보너스를 " +
                    "켜고 끄는 스위치는 시간 탭에 있어요.",
            ),
        )
        val bonusWonCard = card()
        val perfectWon = presetRowInput(
            bonusWonCard, "스페셜 추가 용돈 (용돈 켰을 때만)",
            initial(KEY_PERFECT_WON),
            presets = listOf(0, 500, 1000), step = 100, max = 100000,
            suffix = "원", last = true,
        )
        allowanceBox.addView(bonusWonCard)

        // 문제 수·도전 문제·출처 태그는 문항 전용 화면
        // (showParentQuestions)으로 분리했다 (v0.10.55). 보상 화면
        // 저장·초안에서는 그 값들을 initial()로 그대로 보존한다.

        // #183: snapshot every input in prefs-key shape; armed as
        // the leave-screen capture and reused by the save button.
        fun currentValues(): Map<String, String> {
            val checkedId = modeGroup.checkedRadioButtonId
            val checked = if (checkedId >= 0) {
                modeGroup.findViewById<RadioButton>(checkedId)?.tag as? String
            } else {
                null
            }
            return mapOf(
                KEY_MODE to (checked
                    ?: RewardCalculator.RewardMode.PER_POINT.name),
                KEY_MINUTES_PER_POINT to minutesPerPoint.text.toString().trim(),
                KEY_THRESHOLD_SCORE to thresholdScore.text.toString().trim(),
                KEY_THRESHOLD_MINUTES to thresholdMinutes.text.toString().trim(),
                KEY_SCORE_BANDS to scoreBands.text.toString().trim(),
                KEY_CAP_MINUTES to capMinutes.text.toString().trim(),
                KEY_CAP_MINUTES_PER_DAY to
                    dailyCapMinutes.text.toString().trim(),
                KEY_PERFECT_ENABLED to perfectSwitch.isChecked.toString(),
                KEY_PERFECT_MINUTES to perfectMinutes.text.toString().trim(),
                KEY_PERFECT_WON to perfectWon.text.toString().trim(),
                KEY_PERFECT_CAP_EXEMPT to
                    perfectCapExemptSwitch.isChecked.toString(),
                KEY_ALLOWANCE_ENABLED to allowanceSwitch.isChecked.toString(),
                KEY_ALLOWANCE_WON_PER_POINT to
                    allowanceWonPerPoint.text.toString().trim(),
                KEY_ALLOWANCE_CAP to allowanceCap.text.toString().trim(),
                KEY_CHALLENGE_BONUS_MINUTES to
                    challengeBonus.text.toString().trim(),
            )
        }
        rewardDraftCapture = {
            mergeRewardDraft(childId, currentValues(), questionScope = false)
        }
        // S1 자동 저장: 검증에 걸리면(빈 값·부분 입력) 저장하지 않고
        // 상태줄에 알린다. 초안은 그대로 남아 탭을 오가도 이어진다.
        fun autoSaveReward() {
            val values = currentValues()
            // 도전 문제 보너스 검증에는 문항 탭의 도전 사용 값이 필요해 합쳐서 본다.
            val errors = RewardSettingsValidation.validate(
                validationInput(savedRewardValues(childId) + values),
            ).filter {
                it.field != RewardSettingsValidation.Field.QUESTIONS_PER_RUN
            }
            if (errors.isNotEmpty()) {
                autoSaveStatus.text = "아직 저장 안 됐어요: " +
                    errors.joinToString(" ") { it.message }
                autoSaveStatus.setTextColor(COLOR_DANGER)
                autoSaveStatus.visibility = View.VISIBLE
                return
            }
            val changed = values.any { (key, value) ->
                key !in questionDraftKeys &&
                    savedRewardValue(key, childId) != value
            }
            if (!changed) {
                autoSaveStatus.text = ""
                autoSaveStatus.visibility = View.GONE
                return
            }
            applyRewardValues(childId, values)
            clearRewardDraftScope(questionScope = false)
            rewardDraftCapture = {
                mergeRewardDraft(childId, currentValues(), questionScope = false)
            }
            saveFamilyAdmin(
                familyAdmin().recordHistory(
                    childId = childId,
                    summary = "보상 방식·값 설정 자동 저장",
                    updatedBy = familyAdmin().parentName,
                    nowMs = System.currentTimeMillis(),
                ),
            )
            publishChildPolicy(childId)
            autoSaveStatus.text = "자동 저장됐어요. 다음 채점부터 적용돼요."
            autoSaveStatus.setTextColor(COLOR_PRIMARY_DARK)
            autoSaveStatus.visibility = View.VISIBLE
        }
        val autoSaveHandler = Handler(Looper.getMainLooper())
        var pendingAutoSave: Runnable? = null
        scheduleAutoSave = {
            pendingAutoSave?.let { autoSaveHandler.removeCallbacks(it) }
            val runnable = Runnable { autoSaveReward() }
            pendingAutoSave = runnable
            autoSaveHandler.postDelayed(runnable, 700)
        }
        listOf(
            minutesPerPoint, thresholdScore, thresholdMinutes, scoreBands,
            capMinutes, dailyCapMinutes, perfectMinutes,
            allowanceWonPerPoint, allowanceCap, perfectWon, challengeBonus,
        ).forEach { input -> input.afterTextChanged { scheduleAutoSave() } }
        perfectSwitch.setOnCheckedChangeListener { _, _ -> scheduleAutoSave() }
        perfectCapExemptSwitch.setOnCheckedChangeListener { _, _ ->
            scheduleAutoSave()
        }
        modeGroup.setOnCheckedChangeListener { _, _ ->
            renderModeInputs()
            scheduleAutoSave()
        }
        // 옛 버전에서 저장 안 하고 나간 초안이 있으면 들어온 김에 저장한다.
        if (rewardDraftDirty(childId, questionScope = false)) {
            scheduleAutoSave()
        }
        setContentView(screenWithBottom(layout, null))
    }

    /**
     * 문항 탭 (2026-12-27 개편) — 문항 설정 본체 + #203 프롬프트.
     *
     * ① 문항: 한 번에 풀 문제 수, 도전 문제 사용(보너스 시간은 보상 탭으로 이동).
     * ② 배운 단원: 학년·학기별 단원을 체크하고, 단원마다 실제 샘플 문제(정답은 눌러야
     *    보이고 "다른 샘플 보기"로 교체)를 펼쳐 볼 수 있다. 체크한 단원에서만 출제되고,
     *    아무것도 체크하지 않으면 전체 단원에서 출제한다.
     * ③ 난이도: 쉬움/보통/어려움 체크(비어 있으면 전체).
     * ④ 출제 프롬프트(#203): 자유 문장을 저장하면 결정론적 해석 규칙으로 바꿔
     *    반영 대기 → 다음 문제풀기에서 반영 완료로 표시한다.
     *
     * 보상 화면(showParent)과 같은 초안(rewardDraftValues)·저장 경로
     * (applyRewardValues + publishChildPolicy)를 쓰되, 이 화면에서 고치지 않는
     * 보상 값은 초안/저장값 그대로 보존한다. 반대도 마찬가지라 어느 화면에서
     * 저장해도 다른 쪽 값이 덮이지 않는다.
     */
    private fun showParentQuestions(childId: String) {
        navTab = "settings"
        screen = Screen.PARENT_SUB
        stopSpeaking()
        onHome = false
        val layout = screenLayout()
        val childName = familyAdmin().child(childId)?.name
        layout.addView(subHeader("설정"))
        layout.addView(settingsTabs(childId, "문항"))
        if (childName != null) {
            layout.addView(
                text("$childName 기준으로 바꿔요.", 13f, COLOR_MUTED)
                    .withBottomMargin(8),
            )
        }
        val draft = if (rewardDraftChildId == childId) {
            rewardDraftValues
        } else {
            null
        }
        fun initial(key: String): String =
            draft?.get(key) ?: savedRewardValue(key, childId)
        // S1: 저장 버튼 없이 바꾸면 자동 저장한다.
        val autoSaveStatus = text(
            "", 13f, COLOR_MUTED,
        ).withBottomMargin(10).apply { visibility = View.GONE }
        layout.addView(autoSaveStatus)
        var scheduleAutoSave: () -> Unit = {}

        val rawSavedSettings = QuestionSettings.deserialize(
            savedRewardValue(KEY_QUESTION_SETTINGS, childId),
        )
        // 뮤즈 리뷰 HIGH 1: 자녀 기기가 이미 적용(APPLIED)했던 같은 프롬프트면
        // 로컬에 병합해 부모 화면이 "반영 대기"로 되돌아가지 않게 한다.
        val savedSettings = QuestionSettingsComposer.mergeRemoteApplied(
            rawSavedSettings, FamilyAuth.cachedAppliedMarker(this, childId),
        )
        if (savedSettings != rawSavedSettings) saveQuestionSettings(childId, savedSettings)
        val draftSettingsRaw = draft?.get(KEY_QUESTION_SETTINGS)
        val initSettings = if (draftSettingsRaw != null) {
            QuestionSettingsComposer.mergeRemoteApplied(
                QuestionSettings.deserialize(draftSettingsRaw),
                FamilyAuth.cachedAppliedMarker(this, childId),
            )
        } else {
            savedSettings
        }
        var lastSavedSettings = savedSettings
        val catalog = QuestionCatalog.effectiveCatalog(questions)
        val checkedUnits = initSettings.checkedUnits.toMutableSet()
        val difficultyTags = initSettings.difficultyTags.toMutableSet()
        var bulkUpdating = false

        if (!rewardDraftDirty(childId, questionScope = true)) {
            // 보상 필드 오류는 보상 화면에서 고치므로 여기서는 문항 필드 오류만 보여준다.
            val savedErrors = RewardSettingsValidation.validate(
                validationInput(savedRewardValues(childId)),
            ).filter { it.field == RewardSettingsValidation.Field.QUESTIONS_PER_RUN }
            if (savedErrors.isNotEmpty()) {
                layout.addView(
                    text(
                        "필수값이 비어 있어요: " +
                            savedErrors.joinToString(" ") { it.message },
                        14f, COLOR_DANGER, bold = true,
                    ).withBottomMargin(10),
                )
            }
        }

        // ① 문항: 문제 수 + 도전 문제 사용. 도전 보너스 시간은 보상 탭으로 이동(2026-12-27).
        layout.addView(
            sectionLabelWithHelp(
                "문항", "문항",
                "한 번에 풀 문제 수와 하루 1회 도전 문제(난이도 +2단계)를 정해요. " +
                    "도전 문제의 보너스 시간은 보상 탭에서 정해요.",
            ),
        )
        val questionCard = card()
        val questionsPerRun = presetRowInput(
            questionCard, "한 번에 풀 문제 수",
            initial(KEY_QUESTIONS_PER_RUN),
            presets = listOf(3, 5, 10, 15), step = 1, min = 1, max = 30,
            suffix = "개",
        )
        val challengeSwitch = Switch(this).apply {
            text = "도전 문제 사용 (하루 1회, 난이도 +2단계)"; textSize = 16f
            isChecked = initial(KEY_CHALLENGE_ENABLED).toBoolean()
            setPadding(dp(4), dp(10), dp(4), dp(4))
        }
        questionCard.addView(challengeSwitch)
        questionCard.addView(
            text(
                "도전 성공 보너스 시간은 보상 탭에서 정해요. 도전 문제를 끄면 보너스는 적용되지 않아요.",
                13f, COLOR_MUTED,
            ).withBottomMargin(2),
        )
        layout.addView(questionCard)

        // ② 배운 단원 체크 + 샘플 미리보기.
        layout.addView(
            sectionLabelWithHelp(
                "배운 단원", "배운 단원",
                "부모가 체크한 단원에서만 출제돼요. 아직 배우지 않은 단원은 체크를 풀어 주세요.\n\n" +
                    "아무것도 체크하지 않으면 전체 단원에서 출제돼요. 체크한 범위의 문제가 풀 문제 수보다 " +
                    "적으면 체크하지 않은 단원으로 넘어가지 않고 있는 만큼만 출제해요. " +
                    "단원 오른쪽 '샘플 보기'를 누르면 " +
                    "그 단원의 실제 문제를 보고, '정답 보기'를 눌러 정답과 풀이를 확인할 수 있어요.",
            ),
        )
        val unitSummaryView = text("", 13f, COLOR_MUTED).withBottomMargin(6)
        layout.addView(unitSummaryView)
        val unitCard = card()
        val unitChecks = mutableMapOf<String, CheckBox>()
        val sampleRenderers = mutableListOf<() -> Unit>()
        val sampleIndexByUnit = mutableMapOf<String, Int>()

        fun refreshSummary() {
            val unitPool = if (checkedUnits.isEmpty()) {
                questions
            } else {
                questions.filter { QuestionCatalog.unitKeyOf(it) in checkedUnits }
            }
            val filtered = if (difficultyTags.isEmpty()) {
                unitPool
            } else {
                unitPool.filter { QuestionCatalog.difficultyTagOf(it) in difficultyTags }
            }
            val unitText = if (checkedUnits.isEmpty()) {
                "전체 단원"
            } else {
                "${checkedUnits.size}개 단원"
            }
            val diffText = if (difficultyTags.isEmpty()) {
                "전체 난이도"
            } else {
                difficultyTags.sorted().joinToString("·")
            }
            val noUnitMatch = checkedUnits.isNotEmpty() &&
                questions.isNotEmpty() &&
                questions.none { QuestionCatalog.unitKeyOf(it) in checkedUnits }
            val note = when {
                noUnitMatch -> " · 체크한 단원에 문항이 없어 출제할 수 없어요"
                filtered.isEmpty() && questions.isNotEmpty() ->
                    " · 이 범위에 문항이 없어 출제할 수 없어요"
                else -> ""
            }
            unitSummaryView.text =
                "출제 범위 · $unitText · $diffText · 지금 조건 ${filtered.size}문항$note"
        }

        val difficultyChecks = mutableListOf<Pair<String, CheckBox>>()
        fun refreshDifficultyCounts() {
            val unitPool = if (checkedUnits.isEmpty()) {
                questions
            } else {
                questions.filter { QuestionCatalog.unitKeyOf(it) in checkedUnits }
            }
            for ((tag, view) in difficultyChecks) {
                val count = unitPool.count { QuestionCatalog.difficultyTagOf(it) == tag }
                view.text = "$tag · ${count}문제"
            }
        }
        fun refreshSamples() {
            sampleRenderers.forEach { it() }
        }

        val grouped = catalog.groupBy { it.grade to it.semester }
            .toList()
            .sortedWith(compareBy({ it.first.first }, { it.first.second }))
        for ((gradeSemester, units) in grouped) {
            val (grade, semester) = gradeSemester
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(8), dp(2), dp(2))
            }
            header.addView(
                text("초${grade} · ${semester}학기", 14f, COLOR_PRIMARY_DARK, bold = true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                },
            )
            header.addView(
                textButton("전체 선택") {
                    bulkUpdating = true
                    units.forEach { unit ->
                        checkedUnits += unit.key
                        unitChecks[unit.key]?.isChecked = true
                    }
                    bulkUpdating = false
                    refreshSummary()
                    refreshDifficultyCounts()
                    scheduleAutoSave()
                },
            )
            header.addView(
                textButton("해제") {
                    bulkUpdating = true
                    units.forEach { unit ->
                        checkedUnits -= unit.key
                        unitChecks[unit.key]?.isChecked = false
                    }
                    bulkUpdating = false
                    refreshSummary()
                    refreshDifficultyCounts()
                    scheduleAutoSave()
                },
            )
            unitCard.addView(header)
            for (unit in units) {
                val unitRow = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                }
                val head = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val sampleBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    visibility = View.GONE
                    setPadding(0, dp(4), 0, dp(8))
                }
                var expanded = false

                fun renderSample(box: LinearLayout) {
                    box.removeAllViews()
                    val unitPool = questions.filter {
                        QuestionCatalog.unitKeyOf(it) == unit.key
                    }
                    val filtered = if (difficultyTags.isEmpty()) {
                        unitPool
                    } else {
                        unitPool.filter {
                            QuestionCatalog.difficultyTagOf(it) in difficultyTags
                        }
                    }
                    if (difficultyTags.isNotEmpty() && filtered.isEmpty() && unitPool.isNotEmpty()) {
                        box.addView(
                            text(
                                "체크한 난이도에 맞는 샘플이 없어 전체 난이도에서 보여줘요.",
                                12f, COLOR_MUTED,
                            ).withBottomMargin(4),
                        )
                    }
                    val pool = filtered.ifEmpty { unitPool }
                    if (pool.isEmpty()) {
                        box.addView(text("이 단원의 샘플 문항이 없어요.", 13f, COLOR_MUTED))
                        return
                    }
                    val start = sampleIndexByUnit[unit.key] ?: 0
                    val picks = (0 until minOf(2, pool.size)).map {
                        pool[(start + it) % pool.size]
                    }
                    picks.forEachIndexed { index, q ->
                        val item = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            background = rounded(COLOR_BG, COLOR_BORDER, 10)
                            setPadding(dp(10), dp(8), dp(10), dp(8))
                            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                                bottomMargin = dp(6)
                            }
                        }
                        item.addView(
                            text(
                                "샘플 ${index + 1} · ${QuestionCatalog.difficultyTagOf(q)} · L${q.level}",
                                12f, COLOR_MUTED,
                            ).withBottomMargin(2),
                        )
                        item.addView(
                            text(q.prompt, 14f, COLOR_INK, bold = true).withBottomMargin(4),
                        )
                        if (q.choices.isNotEmpty()) {
                            item.addView(
                                text(
                                    "보기: " + q.choices.joinToString(" / "),
                                    13f, COLOR_INK,
                                ).withBottomMargin(4),
                            )
                        }
                        val answerView = text(
                            "정답: ${q.answer}\n풀이: ${q.solutionSteps.joinToString(" → ")}",
                            13f, COLOR_PRIMARY_DARK,
                        ).apply { visibility = View.GONE }
                        val answerButton = textButton("정답 보기") {}
                        answerButton.setOnClickListener {
                            val show = answerView.visibility != View.VISIBLE
                            answerView.visibility = if (show) View.VISIBLE else View.GONE
                            answerButton.text = if (show) "정답 숨기기" else "정답 보기"
                        }
                        item.addView(answerButton)
                        item.addView(answerView)
                        box.addView(item)
                    }
                    box.addView(
                        textButton("다른 샘플 보기") {
                            sampleIndexByUnit[unit.key] =
                                (start + picks.size) % pool.size
                            renderSample(box)
                        },
                    )
                }

                val check = CheckBox(this).apply {
                    text = "${unit.unit} · ${unit.questionCount}문제"
                    textSize = 15f
                    setTextColor(COLOR_INK)
                    isChecked = unit.key in checkedUnits
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    setOnCheckedChangeListener { _, checked ->
                        if (bulkUpdating) return@setOnCheckedChangeListener
                        if (checked) checkedUnits += unit.key else checkedUnits -= unit.key
                        refreshSummary()
                        refreshDifficultyCounts()
                        scheduleAutoSave()
                    }
                }
                unitChecks[unit.key] = check
                head.addView(check)
                val sampleToggle = textButton(if (expanded) "샘플 닫기" else "샘플 보기") {}
                sampleToggle.setOnClickListener {
                    expanded = !expanded
                    sampleBox.visibility = if (expanded) View.VISIBLE else View.GONE
                    sampleToggle.text = if (expanded) "샘플 닫기" else "샘플 보기"
                    if (expanded) renderSample(sampleBox)
                }
                head.addView(sampleToggle)
                unitRow.addView(head)
                unitRow.addView(sampleBox)
                unitCard.addView(unitRow)
                sampleRenderers += { if (expanded) renderSample(sampleBox) }
            }
        }
        layout.addView(unitCard)

        // ③ 난이도 체크.
        layout.addView(
            sectionLabelWithHelp(
                "난이도", "난이도",
                "체크한 난이도의 문제만 출제돼요. 아무것도 체크하지 않으면 전체 난이도에서 출제돼요.\n\n" +
                    "쉬움은 1~2단계, 보통은 3단계, 어려움은 4~5단계 문제예요. " +
                    "체크한 단원·난이도 안의 문제가 풀 문제 수보다 적으면 다른 난이도로 넘어가지 않고 " +
                    "있는 만큼만 출제해요. " +
                    "단원 샘플을 열어 두면 난이도를 바꿀 때마다 샘플이 바로 바뀌어요.",
            ),
        )
        val difficultyCard = card()
        for (tag in listOf("쉬움", "보통", "어려움")) {
            val check = CheckBox(this).apply {
                text = tag
                textSize = 15f
                setTextColor(COLOR_INK)
                isChecked = tag in difficultyTags
                setOnCheckedChangeListener { _, checked ->
                    if (checked) difficultyTags += tag else difficultyTags -= tag
                    refreshSummary()
                    refreshDifficultyCounts()
                    refreshSamples()
                    scheduleAutoSave()
                }
            }
            difficultyChecks += tag to check
            difficultyCard.addView(check)
        }
        difficultyCard.addView(
            text(
                "아무것도 체크하지 않으면 전체 난이도에서 출제해요.",
                13f, COLOR_MUTED,
            ).withBottomMargin(2),
        )
        layout.addView(difficultyCard)

        // ④ 출제 프롬프트(#203): 자유 문장 → 결정론적 해석 규칙 + 반영 대기/완료 상태.
        layout.addView(
            sectionLabelWithHelp(
                "출제 프롬프트", "출제 프롬프트",
                "자유롭게 쓰면 앱이 학년·학기·단원·난이도·유형·키워드를 해석해 출제에 반영해요.\n\n" +
                    "예: 초2 1학기 덧셈과 뺄셈 위주로, 쉬운 문제와 보통 문제를 골고루, " +
                    "받아올림이 있는 문제도 조금.\n" +
                    "단원 체크가 항상 우선이에요. 체크하지 않은 단원으로는 프롬프트가 출제 범위를 넓히지 않아요.",
            ),
        )
        val promptCard = card()
        val promptInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(initSettings.prompt)
            hint = "예: 초2 1학기 덧셈과 뺄셈 위주로, 쉬운 문제와 보통 문제를 골고루"
            textSize = 15f
            setTextColor(COLOR_INK)
            setHintTextColor(COLOR_MUTED)
            gravity = Gravity.TOP or Gravity.START
            minLines = 3
            maxLines = 6
            background = rounded(COLOR_BG, COLOR_BORDER, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(8)
            }
        }
        promptCard.addView(promptInput)
        val rulesSummaryView = text("", 13f, COLOR_PRIMARY_DARK).withBottomMargin(4)
        promptCard.addView(rulesSummaryView)
        val promptStatusView = text("", 13f, COLOR_MUTED).withBottomMargin(4)
        promptCard.addView(promptStatusView)
        promptCard.addView(
            textButton("프롬프트 지우기") { promptInput.setText("") },
        )
        layout.addView(promptCard)

        fun updatePromptPreview() {
            val typed = promptInput.text.toString().trim()
            when {
                typed.isEmpty() -> {
                    rulesSummaryView.text =
                        "아직 프롬프트가 없어요. 비워 두면 단원·난이도 체크만으로 출제돼요."
                    promptStatusView.text = ""
                }
                typed == lastSavedSettings.prompt -> {
                    rulesSummaryView.text =
                        "해석 규칙 · " + lastSavedSettings.rules.summary(catalog)
                    promptStatusView.text = lastSavedSettings.promptStatusLabel().orEmpty()
                    promptStatusView.setTextColor(
                        if (lastSavedSettings.promptStatus == QuestionPromptStatus.PENDING) {
                            COLOR_DANGER
                        } else {
                            COLOR_PRIMARY_DARK
                        },
                    )
                }
                else -> {
                    val rules = QuestionPromptParser.parse(typed, catalog)
                    rulesSummaryView.text = "해석 규칙(저장 전) · " + rules.summary(catalog)
                    promptStatusView.text = "저장하면 반영 대기로 바뀌어요."
                    promptStatusView.setTextColor(COLOR_MUTED)
                }
            }
        }

        fun buildSettings(): QuestionSettings {
            val promptText = promptInput.text.toString().trim()
            var next = lastSavedSettings.copy(
                checkedUnits = checkedUnits.toSet(),
                difficultyTags = difficultyTags.toSet(),
            )
            if (promptText != lastSavedSettings.prompt) {
                next = QuestionSettingsComposer.withPrompt(
                    next, promptText, catalog, System.currentTimeMillis(),
                    appliedMarker = FamilyAuth.cachedAppliedMarker(this@MainActivity, childId),
                )
            }
            // 같은 promptHash가 이미 적용된 상태면 자동저장이 다시 PENDING으로 덮지 않는다.
            next = QuestionSettingsComposer.mergeRemoteApplied(
                next, FamilyAuth.cachedAppliedMarker(this@MainActivity, childId),
            )
            return next
        }

        // Full-map values: 문항 inputs from this screen only. Reward keys
        // are written by 보상 화면만, so each tab saves only its own keys
        // and never overwrites the other tab's saved/draft values (2026-12-27).
        fun currentValues(): Map<String, String> {
            return mapOf(
                KEY_QUESTIONS_PER_RUN to questionsPerRun.text.toString().trim(),
                KEY_CHALLENGE_ENABLED to challengeSwitch.isChecked.toString(),
                KEY_QUESTION_SETTINGS to buildSettings().serialize(),
            )
        }
        rewardDraftCapture = {
            mergeRewardDraft(childId, currentValues(), questionScope = true)
        }
        // S1 자동 저장 (보상 화면과 같은 규칙).
        fun autoSaveQuestions() {
            val nextSettings = buildSettings()
            val values = mapOf(
                KEY_QUESTIONS_PER_RUN to questionsPerRun.text.toString().trim(),
                KEY_CHALLENGE_ENABLED to challengeSwitch.isChecked.toString(),
                KEY_QUESTION_SETTINGS to nextSettings.serialize(),
            )
            val errors = RewardSettingsValidation.validate(
                validationInput(savedRewardValues(childId) + values),
            ).filter { it.field == RewardSettingsValidation.Field.QUESTIONS_PER_RUN }
            if (errors.isNotEmpty()) {
                autoSaveStatus.text = "아직 저장 안 됐어요: " +
                    errors.joinToString(" ") { it.message }
                autoSaveStatus.setTextColor(COLOR_DANGER)
                autoSaveStatus.visibility = View.VISIBLE
                return
            }
            val changed = values.any { (key, value) ->
                key in questionDraftKeys &&
                    savedRewardValue(key, childId) != value
            }
            if (!changed) {
                autoSaveStatus.text = ""
                autoSaveStatus.visibility = View.GONE
                return
            }
            applyRewardValues(childId, values)
            lastSavedSettings = nextSettings
            clearRewardDraftScope(questionScope = true)
            rewardDraftCapture = {
                mergeRewardDraft(childId, currentValues(), questionScope = true)
            }
            saveFamilyAdmin(
                familyAdmin().recordHistory(
                    childId = childId,
                    summary = "문항 설정 자동 저장",
                    updatedBy = familyAdmin().parentName,
                    nowMs = System.currentTimeMillis(),
                ),
            )
            publishChildPolicy(childId)
            autoSaveStatus.text = "자동 저장됐어요. 다음 문제풀기부터 적용돼요."
            autoSaveStatus.setTextColor(COLOR_PRIMARY_DARK)
            autoSaveStatus.visibility = View.VISIBLE
            updatePromptPreview()
        }
        val autoSaveHandler = Handler(Looper.getMainLooper())
        var pendingAutoSave: Runnable? = null
        scheduleAutoSave = {
            pendingAutoSave?.let { autoSaveHandler.removeCallbacks(it) }
            val runnable = Runnable { autoSaveQuestions() }
            pendingAutoSave = runnable
            autoSaveHandler.postDelayed(runnable, 700)
        }
        questionsPerRun.afterTextChanged { scheduleAutoSave() }
        challengeSwitch.setOnCheckedChangeListener { _, _ -> scheduleAutoSave() }
        promptInput.afterTextChanged {
            updatePromptPreview()
            scheduleAutoSave()
        }
        refreshSummary()
        refreshDifficultyCounts()
        updatePromptPreview()
        if (rewardDraftDirty(childId, questionScope = true)) {
            scheduleAutoSave()
        }
        // 화면을 열면 자녀 기기의 question_settings_applied 마커를 바로 확인해
        // 부모 화면 상태를 갱신한다(뮤즈 리뷰 HIGH 1).
        if (FamilyAuth.isParentSignedIn(this)) {
            FamilyAuth.fetchQuestionApplied(this) {
                val cached = FamilyAuth.cachedAppliedMarker(this, childId)
                val latest = QuestionSettingsComposer.mergeRemoteApplied(lastSavedSettings, cached)
                if (latest != lastSavedSettings && latest.prompt == lastSavedSettings.prompt) {
                    lastSavedSettings = latest
                    if (screen == Screen.PARENT_SUB) updatePromptPreview()
                }
            }
        }

        // Source tags are parent-only and long (one row per question), so
        // they start collapsed instead of pushing the settings off screen.
        layout.addView(sectionLabel("문항 출처 태그 (부모 전용)"))
        val sourceCard = card()
        val bySource = questions.groupingBy { it.source.wireName }.eachCount()
        sourceCard.addView(
            text(
                "아이 화면에는 표시되지 않아요. 모두 ${questions.size}개" +
                    if (bySource.isEmpty()) {
                        ""
                    } else {
                        " (" + bySource.entries.joinToString(", ") { "${it.key} ${it.value}" } + ")"
                    },
                15f,
                COLOR_MUTED,
            ).withBottomMargin(12),
        )
        val sourceList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        for (question in questions) {
            sourceList.addView(
                text(
                    "${question.id} · ${question.source.wireName} · " +
                        "L${question.level} · ${question.unit}" +
                        (question.sourceNote?.let { " · $it" } ?: ""),
                    13f,
                    COLOR_MUTED,
                ).withBottomMargin(6),
            )
        }
        val toggle = secondaryButton("출처 목록 펼치기") {}
        toggle.setOnClickListener {
            val show = sourceList.visibility != View.VISIBLE
            sourceList.visibility = if (show) View.VISIBLE else View.GONE
            toggle.text = if (show) "출처 목록 접기" else "출처 목록 펼치기"
        }
        sourceCard.addView(toggle.withBottomMargin(12))
        sourceCard.addView(sourceList)
        layout.addView(sourceCard)

        setContentView(screenWithBottom(layout, null))
    }

    // ---------- reward ledger ----------

    /** Reward day rolls over at 06:00 (RewardLedgerConfig.resetHour). */
    private fun todayKey(): String = RewardDayKey.of(System.currentTimeMillis())

    private fun loadRewardLedger(): RewardLedger =
        RewardLedger.deserialize(prefs().getString(KEY_REWARD_LEDGER, null))

    private fun saveRewardLedger(ledger: RewardLedger) {
        prefs().edit().putString(KEY_REWARD_LEDGER, ledger.serialize()).apply()    }

    /** All reward-setting keys, in draft/payload shape. */
    private fun savedRewardValues(childId: String): Map<String, String> =
        listOf(
            KEY_MODE, KEY_MINUTES_PER_POINT, KEY_THRESHOLD_SCORE,
            KEY_THRESHOLD_MINUTES, KEY_SCORE_BANDS, KEY_CAP_MINUTES,
            KEY_CAP_MINUTES_PER_DAY,
            KEY_QUESTIONS_PER_RUN, KEY_PERFECT_ENABLED,
            KEY_PERFECT_MINUTES, KEY_PERFECT_WON, KEY_PERFECT_CAP_EXEMPT,
            KEY_ALLOWANCE_ENABLED, KEY_ALLOWANCE_WON_PER_POINT,
            KEY_ALLOWANCE_CAP, KEY_CHALLENGE_ENABLED,
            KEY_CHALLENGE_BONUS_MINUTES, KEY_QUESTION_SETTINGS,
        ).associateWith { savedRewardValue(it, childId) }

    /** 자녀별 문항 설정(단원/난이도/프롬프트/해석 규칙/반영 상태). */
    private fun loadQuestionSettings(childId: String): QuestionSettings =
        QuestionSettings.deserialize(
            childPrefString(KEY_QUESTION_SETTINGS, childId, "") ?: "",
        )

    private fun saveQuestionSettings(childId: String, settings: QuestionSettings) {
        prefs().edit()
            .putString(childKey(KEY_QUESTION_SETTINGS, childId), settings.serialize())
            .apply()
    }

    private fun validationInput(
        values: Map<String, String>,
    ): RewardSettingsInput {
        val mode = try {
            RewardCalculator.RewardMode.valueOf(
                values[KEY_MODE]
                    ?: RewardCalculator.RewardMode.PER_POINT.name,
            )
        } catch (e: IllegalArgumentException) {
            RewardCalculator.RewardMode.PER_POINT
        }
        return RewardSettingsInput(
            mode = mode,
            minutesPerPoint = values[KEY_MINUTES_PER_POINT] ?: "",
            thresholdScore = values[KEY_THRESHOLD_SCORE] ?: "",
            thresholdMinutes = values[KEY_THRESHOLD_MINUTES] ?: "",
            scoreBands = values[KEY_SCORE_BANDS] ?: "",
            capMinutesPerAttempt = values[KEY_CAP_MINUTES] ?: "",
            capMinutesPerDay = values[KEY_CAP_MINUTES_PER_DAY] ?: "",
            allowanceEnabled =
                values[KEY_ALLOWANCE_ENABLED]?.toBoolean() ?: false,
            allowanceWonPerPoint = values[KEY_ALLOWANCE_WON_PER_POINT] ?: "",
            allowanceCapPerAttempt = values[KEY_ALLOWANCE_CAP] ?: "",
            challengeEnabled =
                values[KEY_CHALLENGE_ENABLED]?.toBoolean() ?: false,
            challengeBonusMinutes =
                values[KEY_CHALLENGE_BONUS_MINUTES] ?: "",
            questionsPerRun = values[KEY_QUESTIONS_PER_RUN] ?: "",
            perfectBonusEnabled =
                values[KEY_PERFECT_ENABLED]?.toBoolean() ?: false,
            perfectBonusMinutes = values[KEY_PERFECT_MINUTES] ?: "",
            perfectBonusWon = values[KEY_PERFECT_WON] ?: "",
        )
    }

    /**
     * Persist reward values (already validated) to per-child prefs.
     * [values]에 들어 있는 키만 쓴다 — 문항 화면은 문항 키만, 보상 화면은
     * 보상 키만 저장해서 다른 탭의 저장 안 한 초안·설정을 덮지 않는다(2026-12-27).
     */
    private fun applyRewardValues(childId: String, values: Map<String, String>) {
        val editor = prefs().edit()
        fun str(key: String) {
            values[key]?.let { editor.putString(childKey(key, childId), it) }
        }
        fun flag(key: String) {
            values[key]?.let { editor.putBoolean(childKey(key, childId), it.toBoolean()) }
        }
        fun int(key: String, range: IntRange, default: Int) {
            values[key]?.let {
                editor.putInt(childKey(key, childId), it.toIntOrNull()?.coerceIn(range) ?: default)
            }
        }
        values[KEY_MODE]?.let {
            editor.putString(
                childKey(KEY_MODE, childId),
                it.ifBlank { RewardCalculator.RewardMode.PER_POINT.name },
            )
        }
        str(KEY_MINUTES_PER_POINT)
        str(KEY_THRESHOLD_SCORE)
        str(KEY_THRESHOLD_MINUTES)
        str(KEY_SCORE_BANDS)
        str(KEY_CAP_MINUTES)
        str(KEY_CAP_MINUTES_PER_DAY)
        int(KEY_QUESTIONS_PER_RUN, 1..30, QUESTIONS_PER_RUN)
        flag(KEY_PERFECT_ENABLED)
        int(KEY_PERFECT_MINUTES, 0..600, 10)
        int(KEY_PERFECT_WON, 0..100000, 0)
        flag(KEY_PERFECT_CAP_EXEMPT)
        flag(KEY_ALLOWANCE_ENABLED)
        str(KEY_ALLOWANCE_WON_PER_POINT)
        str(KEY_ALLOWANCE_CAP)
        flag(KEY_CHALLENGE_ENABLED)
        int(KEY_CHALLENGE_BONUS_MINUTES, 0..600, 30)
        str(KEY_QUESTION_SETTINGS)
        editor.apply()
    }

    /**
     * Reward settings as the Firestore policy map (#6 P1-2); keys match
     * the local prefs keys so the child device applies them verbatim.
     * 저장된 값만 보낸다 — 저장 안 한 문항/보상 초안이 다른 화면
     * 저장·정책 게시 때 자녀 기기로 암묵 전송되지 않게 한다.
     */
    private fun rewardSettingsPayload(childId: String): Map<String, Any?> {
        val values = savedRewardValues(childId)
        fun longOf(key: String, fallback: Long): Long =
            values[key]?.toLongOrNull() ?: fallback
        return mapOf(
            "reward_mode" to (values[KEY_MODE]
                ?: RewardCalculator.RewardMode.PER_POINT.name),
            "minutes_per_point" to (values[KEY_MINUTES_PER_POINT] ?: ""),
            "threshold_score" to (values[KEY_THRESHOLD_SCORE] ?: ""),
            "threshold_minutes" to (values[KEY_THRESHOLD_MINUTES] ?: ""),
            "score_bands" to (values[KEY_SCORE_BANDS] ?: ""),
            "cap_minutes_per_attempt" to (values[KEY_CAP_MINUTES] ?: ""),
            "cap_minutes_per_day" to
                (values[KEY_CAP_MINUTES_PER_DAY] ?: ""),
            "questions_per_run" to
                longOf(KEY_QUESTIONS_PER_RUN, QUESTIONS_PER_RUN.toLong()),
            "perfect_bonus_enabled" to
                (values[KEY_PERFECT_ENABLED]?.toBoolean() ?: true),
            "perfect_bonus_minutes" to longOf(KEY_PERFECT_MINUTES, 10L),
            "perfect_bonus_won" to longOf(KEY_PERFECT_WON, 0L),
            "perfect_bonus_cap_exempt" to
                (values[KEY_PERFECT_CAP_EXEMPT]?.toBoolean() ?: false),
            "allowance_enabled" to
                (values[KEY_ALLOWANCE_ENABLED]?.toBoolean() ?: false),
            "allowance_won_per_point" to
                (values[KEY_ALLOWANCE_WON_PER_POINT] ?: ""),
            "allowance_cap_per_attempt" to (values[KEY_ALLOWANCE_CAP] ?: ""),
            "challenge_enabled" to
                (values[KEY_CHALLENGE_ENABLED]?.toBoolean() ?: true),
            "challenge_bonus_minutes" to
                longOf(KEY_CHALLENGE_BONUS_MINUTES, 30L),
            // 문항 설정 본체·#203 프롬프트 직렬화 문자열(다른 부모·자녀 기기 동기화).
            "question_settings" to (values[KEY_QUESTION_SETTINGS] ?: ""),
        )
    }

    /** Push one child's base/carryover/reward policy to Firestore (parent only, #6 P1-2). */
    private fun publishChildPolicy(childId: String) {
        val child = familyAdmin().child(childId) ?: return
        FamilyAuth.publishChildPolicy(this, child, rewardSettingsPayload(childId))
    }

    // ---------- reward settings ----------

    private fun loadRewardSettings(
        childId: String = activeChildId,
    ): ParentRewardSettings {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val mode = try {
            RewardCalculator.RewardMode.valueOf(
                childPrefString(KEY_MODE, childId, RewardCalculator.RewardMode.PER_POINT.name)
                    ?: RewardCalculator.RewardMode.PER_POINT.name,
            )
        } catch (e: IllegalArgumentException) {
            RewardCalculator.RewardMode.PER_POINT
        }
        val bands = (childPrefString(KEY_SCORE_BANDS, childId, "") ?: "")
            .split(",")
            .mapNotNull { entry ->
                val parts = entry.trim().split(":")
                if (parts.size != 2) {
                    null
                } else {
                    val minScore = parts[0].trim().toIntOrNull()
                    val minutes = parts[1].trim().toIntOrNull()
                    if (minScore == null || minutes == null || minScore < 0 || minutes < 0) {
                        null
                    } else {
                        RewardCalculator.ScoreBand(minScore, minutes)
                    }
                }
            }
        return ParentRewardSettings(
            mode = mode,
            minutesPerPoint = childPrefString(KEY_MINUTES_PER_POINT, childId, "")
                ?.toDoubleOrNull()?.takeIf { it >= 0 },
            thresholdScore = childPrefString(KEY_THRESHOLD_SCORE, childId, "")
                ?.toIntOrNull()?.takeIf { it >= 0 },
            thresholdMinutes = childPrefString(KEY_THRESHOLD_MINUTES, childId, "")
                ?.toIntOrNull()?.takeIf { it >= 0 },
            scoreBands = bands,
            capMinutesPerAttempt = childPrefString(KEY_CAP_MINUTES, childId, "")
                ?.toIntOrNull()?.takeIf { it >= 0 },
            capMinutesPerDay = childPrefString(
                KEY_CAP_MINUTES_PER_DAY, childId, "",
            )?.toIntOrNull()?.takeIf { it > 0 },
            perfectBonusEnabled = childPrefBoolean(KEY_PERFECT_ENABLED, childId, true),
            perfectBonusMinutes = childPrefInt(KEY_PERFECT_MINUTES, childId, 10).coerceAtLeast(0),
            perfectBonusWon = childPrefInt(KEY_PERFECT_WON, childId, 0).coerceAtLeast(0),
            perfectBonusCapExempt = childPrefBoolean(KEY_PERFECT_CAP_EXEMPT, childId, false),
        )
    }

    // ---------- TTS ----------

    private fun speak(question: Question) {
        val engine = tts
        if (engine == null || !ttsReady) {
            Toast.makeText(this, "음성 읽기를 준비 중이에요. 잠시 후 다시 눌러 주세요.", Toast.LENGTH_SHORT).show()
            return
        }
        tuneTts(if (question.subject == Subject.ENGLISH) Locale.US else Locale.KOREA)
        val spoken = buildString {
            append(ProblemReadingSettings.spokenText(question.prompt))
            if (question.choices.isNotEmpty()) {
                append(". 보기: ")
                append(
                    question.choices.joinToString(", ") {
                        ProblemReadingSettings.spokenText(it)
                    },
                )
            }
        }
        engine.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "question-${question.id}")
    }

    /**
     * Softer on-device voice (2026-12-23 "너무 컴퓨터같은 말투"):
     * highest-quality voice for the locale (offline voices first so
     * it still works without network), slightly higher pitch and a
     * slower rate for young ears.
     */
    private fun tuneTts(locale: Locale) {
        val engine = tts ?: return
        engine.language = locale
        val best = engine.voices
            ?.filter { it.locale.language == locale.language }
            ?.sortedWith(
                compareBy({ it.isNetworkConnectionRequired },
                    { -it.quality }, { it.latency }),
            )
            ?.firstOrNull()
        if (best != null) engine.voice = best
        engine.setPitch(1.08f)
        engine.setSpeechRate(0.90f)
    }

    private fun stopSpeaking() {
        tts?.stop()
    }

    // ---------- deletion protection / labels ----------

    private fun deletionProtectionOn(): Boolean =
        getSystemService(DevicePolicyManager::class.java)
            ?.isAdminActive(StudyDeviceAdminReceiver.component(this)) == true

    private fun requestDeletionProtection() {
        startActivity(
            Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                .putExtra(
                    DevicePolicyManager.EXTRA_DEVICE_ADMIN,
                    StudyDeviceAdminReceiver.component(this),
                )
                .putExtra(
                    DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                    "다풀고를 지우지 못하게 막아요. 부모님이 언제든 끌 수 있어요.",
                ),
        )
    }

    /**
     * Device Admin deletion protection. It only guards the device it is
     * enabled on, so the child-device setup flow (pairing screen, child
     * home notice) is the primary entry point; P08 shows the same card
     * for this device with that scope stated.
     */
    private fun deletionProtectionCard(childDevice: Boolean): LinearLayout {
        val adminCard = card()
        adminCard.addView(text("앱 삭제 방지", 18f, COLOR_INK, bold = true))
        val adminActive = deletionProtectionOn()
        val scope = "이 자녀 기기에서 켜야 이 기기에서 삭제가 막혀요. "
        adminCard.addView(
            text(
                scope + if (adminActive) {
                    "켜져 있어요. 해제하기 전에는 앱을 삭제할 수 없어요. " +
                        "시스템 설정에서 해제하면 그 기록이 바로 남아요."
                } else {
                    "꺼져 있어요. 켜면 해제하기 전에는 앱을 삭제할 수 없어요. " +
                        "단, 시스템 설정에서 끝까지 해제하면 그 뒤에는 삭제가 가능해요."
                },
                15f, COLOR_MUTED,
            ).withBottomMargin(8),
        )
        if (!adminActive) {
            adminCard.addView(primaryButton("삭제 방지 켜기") {
                requestDeletionProtection()
            })
        }
        return adminCard
    }

    private fun colorLabel(colorName: String): String = when (colorName) {
        "coral" -> "코랄"
        "mint" -> "민트"
        "sky" -> "하늘"
        "butter" -> "버터"
        "lavender" -> "라벤더"
        "rose" -> "로즈"
        else -> colorName
    }

    /** Actual dot colour for a stored profile colour name. */
    private fun profileColorValue(colorName: String): Int = when (colorName) {
        "coral" -> Color.parseColor("#FF7A59")
        "mint" -> Color.parseColor("#2FBFA5")
        "sky" -> Color.parseColor("#38BDF8")
        "butter" -> Color.parseColor("#EAB308")
        "lavender" -> Color.parseColor("#A78BFA")
        "rose" -> Color.parseColor("#F472B6")
        else -> COLOR_PRIMARY
    }

    /** [color] lightened toward white by [fraction] (0..1). */
    private fun blendWithWhite(color: Int, fraction: Float): Int {
        fun mix(channel: Int) =
            (channel + (255 - channel) * fraction).toInt().coerceIn(0, 255)
        return Color.rgb(
            mix(Color.red(color)), mix(Color.green(color)),
            mix(Color.blue(color)),
        )
    }

    /** "● 이름 · …" with the dot in the child's profile colour. */
    private fun childTitleText(label: String, colorName: String, size: Float): TextView =
        text("● $label", size, COLOR_INK, bold = true).apply {
            val spannable = SpannableString(text)
            spannable.setSpan(
                ForegroundColorSpan(profileColorValue(colorName)),
                0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            text = spannable
        }

    /** Pill badge for the child card connection state. */
    private fun connectionBadgeView(
        badge: ParentHomeModel.ConnectionBadge,
        lastHeartbeatAtMs: Long? = null,
    ): TextView {
        val (label, fg, bg) = when (badge) {
            ParentHomeModel.ConnectionBadge.UNLINKED ->
                Triple("미연결", COLOR_DANGER, Color.parseColor("#FEE2E2"))
            ParentHomeModel.ConnectionBadge.CONNECTED ->
                Triple("연결됨", COLOR_SUCCESS, Color.parseColor("#DCFCE7"))
            ParentHomeModel.ConnectionBadge.CHECK_NEEDED ->
                Triple(
                    // #207: show when we last heard from the device,
                    // so 확인필요 is not a bare dead end.
                    ParentHomeModel.lastHeartbeatLabel(
                        lastHeartbeatAtMs, System.currentTimeMillis(),
                    )?.let { "확인필요 · 마지막 $it" } ?: "확인필요",
                    Color.parseColor("#B45309"), Color.parseColor("#FEF3C7"),
                )
        }
        return text(label, 13f, fg, bold = true, center = true).apply {
            background = rounded(bg, fg, 999)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            contentDescription = "기기 연결 상태: $label"
        }
    }

    /**
     * Profile colour chips for the child add/edit dialog
     * (2026-12-24): the stored colour was visible in lists but had
     * no editor. Two rows of three; returns a getter like
     * [numberChoice]. A new child starts on the first unused colour.
     */
    private fun colorChoice(parent: LinearLayout, initial: String?): () -> String {
        val colors = FamilyAdminConfig().profileColors
        var selected = initial?.takeIf { it in colors }
            ?: colors.firstOrNull { c ->
                familyAdmin().children.none { it.colorName == c }
            }
            ?: colors.first()
        parent.addView(
            text("프로필 색상", 13f, COLOR_MUTED, bold = true).withBottomMargin(4),
        )
        val buttons = mutableMapOf<String, Button>()
        fun render() {
            for ((value, button) in buttons) {
                val isSelected = value == selected
                val own = profileColorValue(value)
                // #192: the dot is a real oval drawable in the
                // option's own colour, not a "●" span — the span
                // rendered every dot in the button's blue text
                // colour on device. The dot keeps its colour when
                // selected; selection shows as a tinted fill, a
                // thick own-colour border and a check.
                val dot = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(own)
                    setStroke(dp(1), COLOR_BORDER)
                    setSize(dp(14), dp(14))
                }
                button.setCompoundDrawables(dot, null, null, null)
                button.compoundDrawablePadding = dp(6)
                button.text = if (isSelected) {
                    "${colorLabel(value)} ✓"
                } else {
                    colorLabel(value)
                }
                button.setTextColor(COLOR_INK)
                button.background = ripple(
                    if (isSelected) blendWithWhite(own, 0.78f)
                    else COLOR_SELECTED_BG,
                    if (isSelected) own else COLOR_BORDER, 999,
                )
            }
        }
        for (rowColors in colors.chunked(3)) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for ((index, value) in rowColors.withIndex()) {
                val button = compactButton(colorLabel(value), heightDp = 36) {
                    selected = value
                    render()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                        if (index > 0) leftMargin = dp(4)
                    }
                }
                buttons[value] = button
                row.addView(button)
            }
            render()
            parent.addView(row.withBottomMargin(6))
        }
        return { selected }
    }

    /**
     * Confirm before parent logout (2026-12-24): signing out returns
     * this device to an anonymous identity, so a paired child device
     * must be re-approved, and the next Google sign-in shows the
     * account picker (prompt=select_account in FamilyAuth).
     */
    /** #198: leave the family (PIN gate + explicit confirm). */
    private fun confirmLeaveFamily() {
        parentGate {
            AlertDialog.Builder(this, R.style.DapulgoDialog)
                .setTitle("가족 나가기")
                .setMessage(
                    "이 가족에서 나갈까요?\n" +
                        "내 PIN 기록이 먼저 삭제돼서, 자녀 기기가 " +
                        "동기화한 뒤에는 내 옛 PIN으로 열 수 없어요. " +
                        "자녀·기록은 남은 부모에게 그대로 남아요. " +
                        "마지막 부모는 나갈 수 없어요.",
                )
                .setPositiveButton("나가기") { _, _ ->
                    FamilyAuth.leaveFamily(this) { result ->
                        Toast.makeText(
                            this, result.message, Toast.LENGTH_LONG,
                        ).show()
                        if (result.ok) showDeviceHome()
                    }
                }
                .setNegativeButton("취소", null)
                .show()
        }
    }

    private fun confirmParentLogout(onDone: () -> Unit) {
        AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("구글 로그아웃")
            .setMessage(
                "부모 구글 계정에서 로그아웃할까요?\n" +
                    "서버의 가족 데이터는 지워지지 않아요. 다시 로그인할 때 " +
                    "계정을 고를 수 있어요. 이 기기가 자녀 기기로도 연결돼 " +
                    "있다면 페어링 승인을 다시 받아야 해요.",
            )
            .setPositiveButton("로그아웃") { _, _ ->
                FamilyAuth.signOutParent(this) { result ->
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    onDone()
                }
            }
            .setNegativeButton("취소", null)
            .show()
    }

    // ---------- view helpers ----------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(
    fill: Int,
        stroke: Int?,
        radiusDp: Int,
        strokeDp: Int = 1,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(fill)
        if (stroke != null) setStroke(dp(strokeDp), stroke)
    }

    private fun ripple(fill: Int, stroke: Int?, radiusDp: Int): RippleDrawable {
        val content = rounded(fill, stroke, radiusDp, strokeDp = 2)
        val mask = rounded(Color.WHITE, null, radiusDp)
        return RippleDrawable(ColorStateList.valueOf(COLOR_RIPPLE), content, mask)
    }

    private fun <T : View> T.withBottomMargin(marginDp: Int): T {
        val params = (layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(-1, -2)
        params.bottomMargin = dp(marginDp)
        layoutParams = params
        return this
    }

    private fun screenLayout(): LinearLayout {
        applyThemeForScreen()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
    }

    /** ‹ + centred title header for detail screens (mockup 구성). */
    private fun subHeader(title: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(12)
            }
            addView(
                text("‹", 30f, COLOR_INK, bold = true, center = true).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    contentDescription = "이전 페이지로 돌아가기"
                    setOnClickListener { handleBack() }
                },
            )
            addView(
                text(title, 18f, COLOR_INK, bold = true, center = true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    maxLines = 1
                },
            )
            addView(View(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            })
        }

    /**
     * Fixed bottom tab bar (mockup 구성). Parent: 홈/기록/위치/설정
     * (#206; 보상·문항은 설정 5분류로 이동) for the selected child;
     * child: 홈/문제풀기/이력/설정 (user
     * 2026-12-24; the old 모양 tab is the theme row in 설정).
     * Hidden in quiz/result/onboarding and during parent preview.
     */
    private fun bottomNav(): LinearLayout? {
        if (previewChildId != null) return null
        // v0.10.38: vector icons, not glyph characters — 보상·설정·
        // 문제풀기 glyphs were missing from the source and rendered
        // as blank space above the label.
        data class Tab(
            val key: String,
            val label: String,
            val iconRes: Int,
            val action: () -> Unit,
        )
        // P0 (2026-12-26): child tabs (문제풀기 included) only ever
        // render on a child device. A parent device that somehow
        // lands on a child screen keeps the parent menu instead of
        // silently switching modes.
        val childScreen = screen == Screen.CHILD_HOME ||
            screen == Screen.CHILD_HISTORY ||
            screen == Screen.CHILD_SETTINGS
        val tabs: List<Tab> = when {
            screen == Screen.PARENT_HOME || screen == Screen.PARENT_SUB ||
                (childScreen && deviceRole() == ROLE_PARENT) -> {
                val childId = ParentHomeModel.correctedSelection(
                    familyAdmin().children.map { it.id },
                    prefs().getString(KEY_LAST_SELECTED_CHILD, null),
                )
                fun needChild() {
                    // No child yet: say so and open the add flow
                    // instead of silently ignoring the tap.
                    Toast.makeText(
                        this, "먼저 아이를 추가해 주세요.", Toast.LENGTH_LONG,
                    ).show()
                    showParentHome()
                    addChildAfterRestore()
                }
                listOf(
                    Tab("home", "홈", R.drawable.ic_dapulgo_home_tint) {
                        backStack.clear(); showParentHome()
                    },
                    Tab("history", "기록", R.drawable.ic_dapulgo_history_tint) {
                        if (childId != null) {
                            goTab { showChildHistory(childId) }
                        } else {
                            needChild()
                        }
                    },
                    Tab("location", "위치", R.drawable.ic_dapulgo_location_tint) {
                        goTab { showParentLocation(childId) }
                    },
                    Tab("settings", "설정", R.drawable.ic_dapulgo_settings_tint) {
                        goTab { showParentSettingsHub(childId) }
                    },
                )
            }
            childScreen -> listOf(
                Tab("home", "홈", R.drawable.ic_dapulgo_home_tint) { showChildHome() },
                Tab("study", "문제풀기", R.drawable.ic_dapulgo_study_tint) {
                    if (questions.isNotEmpty()) {
                        showRewardGuide()
                    } else {
                        Toast.makeText(
                            this, "문제를 불러오는 중이에요. 잠시 뒤 다시 눌러 주세요.",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                },
                Tab("history", "이력", R.drawable.ic_dapulgo_history_tint) {
                    showChildStudyHistory()
                },
                Tab("settings", "설정", R.drawable.ic_dapulgo_settings_tint) {
                    showChildSettings()
                },
            )
            else -> return null
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // L11: 하단 탭 배경은 카드 흰색이 아니라 테마 배경.
            setBackgroundColor(COLOR_BG)
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        for (tab in tabs) {
            val active = tab.key == navTab
            val tint = if (active) COLOR_PRIMARY_DARK else COLOR_MUTED
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                // L11: 선택 탭은 테마 selectedBg 알약으로.
                background = if (active) {
                    rounded(COLOR_SELECTED_BG, null, 999)
                } else {
                    null
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                    .apply {
                        leftMargin = dp(2)
                        rightMargin = dp(2)
                    }
                isClickable = true
                isFocusable = true
                contentDescription = tab.label
                setOnClickListener {
                    if (!navDebounced()) {
                        captureRewardDraft()
                        tab.action()
                    }
                }
            }
            cell.addView(
                ImageView(this).apply {
                    setImageResource(tab.iconRes)
                    setColorFilter(tint)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
            )
            cell.addView(
                text(tab.label, 12f, tint, bold = active, center = true),
            )
            bar.addView(cell)
        }
        return bar
    }

    /**
     * Scrollable content with the main action pinned at the bottom.
     * [sticky] (문제 영역) stays fixed above the scroll area like an
     * Excel 틀고정 (2026-12-24 user request).
     */
    private fun screenWithBottom(
        content: LinearLayout,
        bottom: View?,
        sticky: View? = null,
    ): LinearLayout {
        // 홈 포함 모든 화면 뒷배경은 선택한 테마 배경 (위 주석 참조).
        val homeBg = COLOR_BG
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(homeBg)
        }
        if (sticky != null) {
            root.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), 0)
                addView(sticky)
            })
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        root.addView(scroll)
        if (bottom != null) {
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(10), dp(20), dp(12))
                setBackgroundColor(homeBg)
                addView(bottom)
            }
            root.addView(bar)
        }
        bottomNav()?.let { root.addView(it) }
        return root
    }

    /**
     * Quiz/challenge bottom bar: a fixed "정답 ↓" jump button beside
     * the next/submit button. The 풀이노트 canvas consumes every
     * drag on it (drawing), so once the note fills the scroll
     * viewport there is no surface left to scroll with and the
     * answer input below becomes unreachable (2026-12-24 user
     * report). This button is outside the scroll area, so it is
     * always tappable and scrolls straight to the answer area.
     */
    private fun quizBottomBar(next: View, prev: View? = null): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val jump = compactButton("정답 ↓", heightDp = 58) { }
        jump.layoutParams = LinearLayout.LayoutParams(dp(92), dp(58))
            .apply { rightMargin = dp(10) }
        jump.contentDescription = "정답 입력으로 이동"
        jump.setOnClickListener { view -> scrollContentToBottom(view) }
        next.layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f)
        row.addView(jump)
        if (prev != null) {
            prev.layoutParams = LinearLayout.LayoutParams(dp(92), dp(58))
                .apply { rightMargin = dp(10) }
            row.addView(prev)
        }
        row.addView(next)
        return row
    }

    /** Scrolls the screen's ScrollView (found from [from]) to its end. */
    private fun scrollContentToBottom(from: View) {
        var root: View = from
        while (root.parent is View) {
            root = root.parent as View
        }
        fun findScroll(view: View): ScrollView? {
            if (view is ScrollView) return view
            if (view is android.view.ViewGroup) {
                for (i in 0 until view.childCount) {
                    findScroll(view.getChildAt(i))?.let { return it }
                }
            }
            return null
        }
        val scroll = findScroll(root) ?: return
        scroll.post {
            val content = scroll.getChildAt(0)
            if (content != null) {
                scroll.smoothScrollTo(0, content.height)
            }
        }
    }


    /** 확정 시안 흰 카드: radius 26, 옅은 테두리 (큰 섹션 1장). */
    private fun homeCard(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xFFFFFFFF.toInt(), COLOR_BORDER, 26)
            elevation = dp(1).toFloat()
            setPadding(dp(18), dp(16), dp(18), dp(16))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(12)
            }
        }

    /** 테두리 버튼 (벌점=빨강, 아이 화면/지도=파랑). */
    private fun outlineButton(
        label: String,
        color: Int,
        onClick: () -> Unit,
    ): Button = Button(this).apply {
        text = label
        textSize = 15f
        isAllCaps = false
        setTextColor(color)
        setTypeface(typeface, Typeface.BOLD)
        background = ripple(COLOR_CARD, color, 14)
        minHeight = dp(44)
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(-1, dp(52))
        setOnClickListener { onClick() }
    }

    /** "51분" / "1시간 5분" — 홈 큰 숫자·요약용 분 단위 표기. */
    private fun minuteLabel(sec: Int, ceil: Boolean = false): String {
        val totalMin = if (ceil) (sec + 59) / 60 else sec / 60
        return when {
            totalMin >= 60 && totalMin % 60 == 0 -> "${totalMin / 60}시간"
            totalMin >= 60 -> "${totalMin / 60}시간 ${totalMin % 60}분"
            else -> "${totalMin}분"
        }
    }

    private fun childRemainingLabel(sec: Int): String =
        if (sec in 1..59) "${sec}초 남았어요"
        else "${minuteLabel(sec, ceil = true)} 남았어요"

    /**
     * 보너스 출처별 분: [문제, 부모, 도전, 기타] (확정 시안 4열).
     * 문제/부모/도전은 원장 잔액 안에서 나누고, 기타는 지갑의
     * 그 밖 보너스(옛 랜덤)를 분으로 올림한다.
     */
    private fun bonusSourceMinutes(
        childId: String,
        ledger: RewardLedger,
        walletChild: ChildWallet?,
    ): List<Int> {
        val ledgerBalanceMin = ledger.balanceMinutes(childId)
            .coerceAtLeast(0)
        val challengeMin = minOf(
            ledger.entries.filter {
                it.childId == childId &&
                    it.kind == RewardEntryKind.CREDIT &&
                    it.sessionId.startsWith("challenge-")
            }.sumOf { it.creditedMinutes },
            ledgerBalanceMin,
        )
        val parentMin = minOf(
            ledger.entries.filter {
                it.childId == childId &&
                    it.kind == RewardEntryKind.CREDIT &&
                    it.sessionId.startsWith("bonus-")
            }.sumOf { it.creditedMinutes },
            (ledgerBalanceMin - challengeMin).coerceAtLeast(0),
        )
        val quizMin = ledgerBalanceMin - challengeMin - parentMin
        val otherSec = (walletChild?.childWideBonusSec ?: 0)
            .coerceAtLeast(0) +
            (walletChild?.childDeviceBonusSec ?: 0).coerceAtLeast(0)
        return listOf(quizMin, parentMin, challengeMin, (otherSec + 59) / 60)
    }

    /** 자녀 홈 칩 라벨: 0분 출처는 뺀다. */
    private fun bonusChipLabels(
        childId: String,
        ledger: RewardLedger,
        walletChild: ChildWallet?,
    ): List<String> {
        val parts = bonusSourceMinutes(childId, ledger, walletChild)
        val labels = listOf("풀이", "부모", "도전", "기타")
        return labels.zip(parts)
            .filter { it.second > 0 }
            .map { "${it.first} +${it.second}분" }
    }

    /**
     * 홈 카드용 동 단위 주소. 캐시된 좌표에서 100m 안이면 그대로
     * 쓰고, 아니면 비동기로 역지오코딩한 뒤 홈을 다시 그린다.
     * 변환 실패·미지원 기기에서는 null(카드에 '주소 확인 중').
     */
    private fun homeAddressFor(lat: Double, lng: Double): String? {
        // 약 100m 격자 키: 기기가 여러 대여도 서로의 주소를
        // 덮어쓰지 않고, 같은 동네에서는 재변환하지 않는다.
        val key = "%.3f,%.3f".format(Locale.US, lat, lng)
        homeAddressCache[key]?.let { return it }
        if (key in homeAddressPending) return null
        if (!Geocoder.isPresent()) return null
        homeAddressPending += key
        val applyResult = { addresses: List<Address> ->
            val text = addresses.firstOrNull()?.let { shortAddress(it) }
            if (text != null) homeAddressCache[key] = text
            homeAddressPending -= key
            if (text != null && screen == Screen.PARENT_HOME) {
                showParentHome()
            }
        }
        try {
            val geocoder = Geocoder(this, Locale.KOREA)
            if (Build.VERSION.SDK_INT >= 33) {
                geocoder.getFromLocation(
                    lat, lng, 1,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(
                            addresses: MutableList<Address>,
                        ) {
                            runOnUiThread { applyResult(addresses) }
                        }

                        override fun onError(errorMessage: String?) {
                            runOnUiThread { applyResult(emptyList()) }
                        }
                    },
                )
            } else {
                Thread {
                    val results = try {
                        @Suppress("DEPRECATION")
                        geocoder.getFromLocation(lat, lng, 1).orEmpty()
                    } catch (e: Exception) {
                        emptyList()
                    }
                    runOnUiThread { applyResult(results) }
                }.start()
            }
        } catch (e: Exception) {
            homeAddressPending -= key
        }
        return null
    }

    /** 경기도 안양시 호계동 수준으로 축약한 주소. */
    private fun shortAddress(address: Address): String? {
        val parts = listOfNotNull(
            address.adminArea,
            address.locality,
            address.subLocality,
            address.thoroughfare,
        ).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (parts.isNotEmpty()) return parts.joinToString(" ")
        val line = address.getAddressLine(0)?.trim().orEmpty()
        if (line.isEmpty()) return null
        // "대한민국 경기도 안양시 동안구 호계동 ..." -> 앞 4토막.
        return line.removePrefix("대한민국 ").trim()
            .split(" ").take(4).joinToString(" ")
            .ifBlank { null }
    }

    /** 부모 홈 현재 위치 카드용 최신 위치 구독 (기기별 1개 유지). */
    private fun ensureParentLocationListeners(deviceIds: List<String>) {
        if (parentPlacesListener == null) {
            parentPlacesListener =
                LocationSync.listenPlaces(this) { places ->
                    val changed = places != parentPlaces
                    parentPlaces = places
                    if (changed && screen == Screen.PARENT_HOME) {
                        showParentHome()
                    }
                }
        }
        val wanted = deviceIds.toSet()
        parentLocationListeners.keys.filter { it !in wanted }
            .forEach { id ->
                parentLocationListeners.remove(id)?.remove()
                parentLocationLatest = parentLocationLatest - id
            }
        for (id in wanted) {
            if (id in parentLocationListeners) continue
            parentLocationListeners[id] =
                LocationSync.listenLatest(this, id) { latest ->
                    val prev = parentLocationLatest[id]
                    parentLocationLatest = parentLocationLatest + (id to latest)
                    if (prev != latest && screen == Screen.PARENT_HOME) {
                        showParentHome()
                    }
                }
        }
    }

    private fun card(fill: Int = COLOR_CARD, stroke: Int? = null): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(fill, stroke, currentTokens.cardRadiusDp)
            elevation = dp(1).toFloat()
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(10)
            }
        }

    private fun text(
        value: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        center: Boolean = false,
    ): TextView = TextView(this).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        if (center) gravity = Gravity.CENTER
    }

    private fun sectionLabel(value: String): TextView =
        text(value, 15f, COLOR_INK, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(6)
            }
        }

    private fun chip(value: String): TextView = TextView(this).apply {
        text = value
        textSize = 13f
        setTextColor(COLOR_PRIMARY)
        setTypeface(typeface, Typeface.BOLD)
        background = rounded(COLOR_SELECTED_BG, null, 999)
        setPadding(dp(12), dp(5), dp(12), dp(5))
        layoutParams = LinearLayout.LayoutParams(-2, -2)
    }

    private fun infoRow(label: String, value: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
            addView(
                text(label, 14f, COLOR_MUTED).apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                },
            )
            addView(text(value, 14f, COLOR_INK, bold = true))
        }

    private fun progressBar(current: Int, total: Int): LinearLayout {
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(COLOR_TRACK, null, 999)
            layoutParams = LinearLayout.LayoutParams(-1, dp(10))
        }
        val fill = View(this).apply {
            background = rounded(COLOR_PRIMARY, null, 999)
            layoutParams = LinearLayout.LayoutParams(0, -1, current.toFloat())
        }
        val rest = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                -1,
                (total - current).coerceAtLeast(0).toFloat(),
            )
        }
        track.addView(fill)
        track.addView(rest)
        return track
    }

    /** Small centred stat tile used by the redesigned child screens. */
    private fun statBox(label: String, value: String, fill: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = rounded(fill, null, 16)
            setPadding(dp(6), dp(10), dp(6), dp(10))
            addView(text(value, 16f, COLOR_INK, bold = true, center = true))
            addView(text(label, 12f, COLOR_MUTED, bold = true, center = true))
        }

    /** Row of equal-width stat tiles with gaps. [clicks] index별 이동. */
    private fun statRow(
        stats: List<Triple<String, String, Int>>,
        clicks: Map<Int, () -> Unit> = emptyMap(),
    ): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(6)
            }
            stats.forEachIndexed { index, (label, value, fill) ->
                addView(statBox(label, value, fill).apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                        if (index > 0) leftMargin = dp(8)
                    }
                    clicks[index]?.let { onClick ->
                        isClickable = true
                        isFocusable = true
                        contentDescription = "$label 설정으로 이동"
                        setOnClickListener { onClick() }
                    }
                })
            }
        }

    /** One segment per question; filled up to the current question. */
    private fun segmentedProgress(current: Int, total: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, dp(8))
            for (i in 0 until total.coerceAtLeast(1)) {
                addView(View(this@MainActivity).apply {
                    background = rounded(
                        if (i < current) COLOR_PRIMARY else COLOR_TRACK, null, 999,
                    )
                    layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply {
                        if (i > 0) leftMargin = dp(4)
                    }
                })
            }
        }

    /**
     * Read-only status label: coloured bold text only, no filled
     * box (visual grammar 2026-12-25: boxes are for tappable things).
     * [fill] is kept for call-site compatibility and ignored.
     */
    private fun statusPill(label: String, fill: Int, ink: Int): TextView =
        TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(ink)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(2), dp(6), dp(2))
            layoutParams = LinearLayout.LayoutParams(-2, -2)
        }

    // ---------- visual grammar (2026-12-25 UI 개편) ----------
    // Read-only info: no box/background, divider or spacing only.
    // Tappable: filled primary button, or thin-border row with ›.

    /** Plain left-aligned section: no card background or elevation. */
    private fun plainSection(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(14)
            }
        }

    private fun dividerView(): View = View(this).apply {
        setBackgroundColor(COLOR_BORDER)
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(4)
            bottomMargin = dp(14)
        }
    }

    /**
     * Read-only figures as plain columns separated by thin vertical
     * dividers (replaces filled stat tiles). Left-aligned, one row.
     * [clicks] makes that column a 이동 행 (label should carry ›).
     */
    private fun infoColumns(
        stats: List<Pair<String, String>>,
        clicks: Map<Int, () -> Unit> = emptyMap(),
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        }
        stats.forEachIndexed { index, (label, value) ->
            if (index > 0) {
                addView(View(this@MainActivity).apply {
                    setBackgroundColor(COLOR_BORDER)
                    layoutParams = LinearLayout.LayoutParams(dp(1), dp(34))
                        .apply {
                            leftMargin = dp(12)
                            rightMargin = dp(12)
                        }
                })
            }
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                // 2026-12-25 user: stat columns read left-stuck next
                // to the dividers; centre value+label in each column
                // (card titles stay left-aligned).
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                addView(
                    text(value, 17f, COLOR_INK, bold = true, center = true)
                        .apply { maxLines = 1 },
                )
                addView(
                    text(label, 12f, COLOR_MUTED, bold = true, center = true)
                        .apply { maxLines = 1 },
                )
                clicks[index]?.let { onClick ->
                    isClickable = true
                    isFocusable = true
                    contentDescription = "$label 설정으로 이동"
                    setPadding(0, dp(4), 0, dp(4))
                    setOnClickListener { onClick() }
                }
            })
        }
    }

    /** Underline tabs: selected = bold + primary underline, no boxes. */
    private fun underlineTabs(
        labels: List<String>,
        selectedIndex: Int,
        onPick: (Int) -> Unit,
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(12)
        }
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener { if (!selected) onPick(index) }
                addView(
                    text(
                        label, 15f,
                        if (selected) COLOR_PRIMARY_DARK else COLOR_MUTED,
                        bold = selected, center = true,
                    ).apply {
                        maxLines = 1
                        setPadding(dp(2), dp(8), dp(2), dp(6))
                    },
                )
                addView(View(this@MainActivity).apply {
                    setBackgroundColor(
                        if (selected) COLOR_PRIMARY else COLOR_BORDER,
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        -1, if (selected) dp(3) else dp(1),
                    )
                })
            })
        }
    }

    /** Tappable 이동 행: thin border + label/value + ›. */
    private fun moveRow(
        label: String,
        value: String = "",
        onClick: () -> Unit,
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ripple(COLOR_CARD, COLOR_BORDER, 14)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(8)
        }
        isClickable = true
        isFocusable = true
        contentDescription = label
        setOnClickListener { onClick() }
        addView(text(label, 15f, COLOR_INK, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            maxLines = 1
        })
        if (value.isNotEmpty()) {
            addView(text(value, 13f, COLOR_MUTED).apply { maxLines = 1 })
        }
        addView(text(" ›", 17f, COLOR_MUTED, bold = true))
    }

    /** Slim one-line banner (자녀 홈 4원칙): small padding, no card. */
    private fun slimBanner(fill: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(fill, null, 12)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(10)
            }
        }

    /**
     * 설정 상단 탭 시간·문항·보상·위치·공통 (S2, 2026-12-26 user):
     * the tab bar lives on every category screen and switching goes
     * straight to that category, so no list hub in between.
     */
    private fun settingsTabs(childId: String?, selected: String): View {
        val labels = listOf("시간", "문항", "보상", "위치", "공통")
        return underlineTabs(labels, labels.indexOf(selected)) { index ->
            captureRewardDraft()
            policyDraftCapture?.invoke()
            fun needChild() {
                Toast.makeText(
                    this, "먼저 아이를 추가해 주세요.", Toast.LENGTH_LONG,
                ).show()
                showParentHome()
                addChildAfterRestore()
            }
            when (labels[index]) {
                "시간" -> if (childId != null) showChildPolicy(childId)
                    else needChild()
                "문항" -> if (childId != null) showParentQuestions(childId)
                    else needChild()
                "보상" -> if (childId != null) showParent(childId)
                    else needChild()
                "위치" -> showParentLocation(childId, settingsMode = true)
                else -> showCommonSettings(childId)
            }
        }
    }

    private fun primaryButton(label: String, onClick: () -> Unit): Button =
    Button(this).apply {
    text = label
            textSize = 17f
            isAllCaps = false
            setTextColor(COLOR_ON_PRIMARY)
            setTypeface(typeface, Typeface.BOLD)
            background = ripple(
                COLOR_PRIMARY, null, currentTokens.buttonRadiusDp,
            )
            minHeight = dp(58)
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(-1, dp(58))
            setOnClickListener { onClick() }
        }

    private fun secondaryButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 14f
            isAllCaps = false
            setTextColor(COLOR_PRIMARY)
            setTypeface(typeface, Typeface.BOLD)
            background = ripple(COLOR_CARD, COLOR_BORDER, 14)
            minHeight = dp(40)
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(-1, dp(40))
            setOnClickListener { onClick() }
        }

    /** Compact chip button for P02 boxes / C03 (36-44dp, touch-safe). */
    private fun compactButton(
        label: String,
        heightDp: Int = 34,
        onClick: () -> Unit,
    ): Button = Button(this).apply {
        text = label
        textSize = 13f
        isAllCaps = false
        setTextColor(COLOR_PRIMARY_DARK)
        setTypeface(typeface, Typeface.BOLD)
        background = ripple(COLOR_CARD, COLOR_BORDER, 14)
        minWidth = 0; minimumWidth = 0
        setPadding(dp(8), 0, dp(8), 0)
        maxLines = 1
        minHeight = dp(heightDp)
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(-1, dp(heightDp))
        setOnClickListener { onClick() }
    }

    private fun textButton(label: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(COLOR_MUTED)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(12), dp(8), dp(4), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun choiceCard(choice: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            tag = choice
            textSize = 20f
            minHeight = dp(64)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            styleChoice(this, choice, selected = false)
            setOnClickListener { onClick() }
        }

    private fun styleChoice(view: TextView, choice: String, selected: Boolean) {
        view.text = if (selected) " $choice" else "○  $choice"
        view.setTextColor(if (selected) COLOR_PRIMARY else COLOR_INK)
        view.setTypeface(view.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
        view.background = if (selected) {
            rounded(COLOR_SELECTED_BG, COLOR_PRIMARY, 16, strokeDp = 2)
        } else {
            rounded(COLOR_CARD, COLOR_BORDER, 16, strokeDp = 2)
        }
    }

    /**
     * Bounded number as button chips only (user rule 2026-12-23):
     * typing can leave the range, chips cannot. Returns a getter.
     */
    private fun numberChoice(
        parent: LinearLayout,
        label: String,
        values: List<Int>,
        initial: Int,
        last: Boolean = false,
        format: (Int) -> String,
    ): () -> Int {
        var selected = initial.coerceIn(values.first(), values.last())
        parent.addView(text(label, 13f, COLOR_MUTED, bold = true).withBottomMargin(4))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val buttons = mutableMapOf<Int, Button>()
        fun render() {
            for ((value, button) in buttons) {
                val isSelected = value == selected
                button.setTextColor(if (isSelected) Color.WHITE else COLOR_PRIMARY_DARK)
                button.background = ripple(
                    if (isSelected) COLOR_PRIMARY else COLOR_SELECTED_BG, null, 999,
                )
            }
        }
        for ((index, value) in values.withIndex()) {
            val button = compactButton(format(value), heightDp = 36) {
                selected = value
                render()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    if (index > 0) leftMargin = dp(4)
                }
            }
            buttons[value] = button
            row.addView(button)
        }
        render()
        parent.addView(row.withBottomMargin(if (last) 0 else 10))
        return { selected }
    }

    private fun labeledInput(
        parent: LinearLayout,
        label: String,
        value: String,
        numeric: Boolean = true,
        last: Boolean = false,
    ): EditText {
        parent.addView(text(label, 13f, COLOR_MUTED, bold = true).withBottomMargin(4))
        val input = EditText(this).apply {
            setText(value)
            textSize = 15f
            setTextColor(COLOR_INK)
            background = rounded(COLOR_BG, COLOR_BORDER, 12)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            if (numeric) {
                inputType = InputType.TYPE_CLASS_NUMBER or
                    InputType.TYPE_NUMBER_FLAG_DECIMAL
            }
        }
        parent.addView(input.withBottomMargin(if (last) 0 else 10))
        return input
    }
    /**
     * Weekday base-time sheet (design opt1): slider in 10-minute
     * steps over 0..240 minutes (a 24h slider pinned 60 minutes
     * to the left edge, user screenshot 2026-12-24), 60/90/120
     * presets with the current one filled, -/+ fine tune. A
     * stored value over 240 stays intact: the slider only shows
     * it clamped at the right end and +10 keeps raising it.
     * Confirming returns the value, cancelling keeps the row.
     */
    private fun weekdayMinutesSheet(
        dayLabel: String,
        initial: Int,
        onPicked: (Int) -> Unit,
    ) {
        var value = initial.coerceIn(0, 1430)
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        // Keep the TextView type (withBottomMargin returns View,
        // which has no .text -- that broke CI on 80153e2/198b13d).
        val valueText = text("${value}분", 28f, COLOR_PRIMARY, bold = true, center = true)
            .apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(8)
                }
            }
        form.addView(valueText)
        val slider = SeekBar(this).apply {
            max = 24
            progress = value.coerceAtMost(240) / 10
            progressTintList = ColorStateList.valueOf(COLOR_PRIMARY)
            thumbTintList = ColorStateList.valueOf(COLOR_PRIMARY)
            progressBackgroundTintList = ColorStateList.valueOf(COLOR_TRACK)
        }
        val presetButtons = mutableListOf<Pair<Int, Button>>()
        fun render() {
            valueText.text = "${value}분"
            val shown = value.coerceAtMost(240) / 10
            if (slider.progress != shown) slider.progress = shown
            for ((preset, button) in presetButtons) {
                val selected = preset == value
                button.background = ripple(
                    if (selected) COLOR_PRIMARY else COLOR_SELECTED_BG, null, 14,
                )
                button.setTextColor(if (selected) Color.WHITE else COLOR_PRIMARY_DARK)
            }
        }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    value = (progress * 10).coerceIn(0, 1430)
                    valueText.text = "${value}분"
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar?) = Unit
            override fun onStopTrackingTouch(bar: SeekBar?) = Unit
        })
        form.addView(slider.withBottomMargin(2))
        val sliderLabels = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        sliderLabels.addView(
            text("0분", 12f, COLOR_MUTED).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        sliderLabels.addView(text("240분", 12f, COLOR_MUTED))
        form.addView(sliderLabels.withBottomMargin(10))
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((index, preset) in listOf(60, 90, 120).withIndex()) {
            val button = compactButton("${preset}분", heightDp = 40) {
                value = preset
                render()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                    if (index > 0) leftMargin = dp(6)
                }
            }
            presetButtons.add(preset to button)
            presetRow.addView(button)
        }
        render()
        form.addView(presetRow.withBottomMargin(8))
        val stepRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        stepRow.addView(
            compactButton("−10분", heightDp = 40) {
                value = (value - 10).coerceIn(0, 1430)
                render()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) },
        )
        stepRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(6), 1)
        })
        stepRow.addView(
            compactButton("+10분", heightDp = 40) {
                value = (value + 10).coerceIn(0, 1430)
                render()
            }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f) },
        )
        form.addView(stepRow)
        val dialog = AlertDialog.Builder(this, R.style.DapulgoDialog)
            .setTitle("${dayLabel} 기본 시간")
            .setView(form)
            .setPositiveButton("확인") { _, _ -> onPicked(value) }
            .setNegativeButton("취소", null)
            .show()
        dialog.window?.apply {
            setGravity(Gravity.BOTTOM)
            setLayout(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
    }

    /**
     * Thin one-line settings row inside a section card (2026-12-24
     * common-settings unification): label left, optional value and
     * a chevron right, pale divider above every row but the first
     * in the card. Replaces the big full-width pill buttons that
     * floated inside/outside cards. [colorName] renders the label
     * with the child's profile-colour dot.
     */
    private fun settingsRow(
        parent: LinearLayout,
        label: String,
        value: String? = null,
        danger: Boolean = false,
        accent: Boolean = false,
        colorName: String? = null,
        onClick: () -> Unit,
    ) {
        var hasRow = false
        for (i in 0 until parent.childCount) {
            if (parent.getChildAt(i).tag == "settings_row") hasRow = true
        }
        if (hasRow) {
            parent.addView(View(this).apply {
                setBackgroundColor(COLOR_BORDER)
                layoutParams = LinearLayout.LayoutParams(-1, dp(1))
            })
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            tag = "settings_row"
            setPadding(dp(2), dp(13), dp(2), dp(13))
            contentDescription = if (value == null) label else "$label, $value"
            setOnClickListener { onClick() }
        }
        row.addView(
            when {
                colorName != null -> childTitleText(label, colorName, 15f)
                danger -> text(label, 15f, COLOR_DANGER, bold = true)
                accent -> text(label, 15f, COLOR_PRIMARY_DARK, bold = true)
                else -> text(label, 15f, COLOR_INK, bold = true)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        if (value != null) {
            row.addView(text(value, 13f, COLOR_MUTED).apply {
                setPadding(dp(8), 0, dp(4), 0)
            })
        }
        row.addView(text("›", 18f, COLOR_MUTED, bold = true))
        parent.addView(row)
    }

    /**
     * One-line row + tap sheet (design opt1) wrapping
     * [presetStepperInput]: the settings screen shows label and
     * current value only; tapping opens a sheet with the stepper
     * and preset chips. The returned EditText is a detached value
     * holder read by the save button exactly like the expanded
     * input was, so tab switches and unsaved edits behave the
     * same. Cancelling the sheet keeps the old value.
     */
    private fun presetRowInput(
        parent: LinearLayout, label: String, value: String,
        presets: List<Int>, step: Int = 5, min: Int = 0, max: Int = 600,
        suffix: String = "", allowOff: Boolean = false, last: Boolean = false,
        enabled: Boolean = true, disabledText: String = "꺼짐",
    ): EditText {
        val holder = EditText(this).apply { setText(value) }
        fun display(): String {
            if (!enabled) return "$disabledText ›"
            val current = holder.text.toString().trim()
            return when {
                current.isEmpty() && allowOff -> "끔 ›"
                current.isEmpty() -> "미설정 ›"
                else -> "$current$suffix ›"
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = enabled
            isFocusable = enabled
            alpha = if (enabled) 1f else 0.45f
            setPadding(dp(4), dp(14), dp(4), dp(14))
            contentDescription = if (enabled) "$label 바꾸기" else "$label 비활성화"
        }
        row.addView(
            text(label, 15f, if (enabled) COLOR_INK else COLOR_MUTED, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        val valueView = text(
            display(), 15f,
            if (enabled) COLOR_PRIMARY_DARK else COLOR_MUTED, bold = true,
        )
        row.addView(valueView)
        if (enabled) {
            row.setOnClickListener {
                val form = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(8), dp(20), 0)
                }
                val sheetInput = presetStepperInput(
                    form, label, holder.text.toString(),
                    presets = presets, step = step, min = min, max = max,
                    suffix = suffix, allowOff = allowOff, last = true,
                )
                AlertDialog.Builder(this, R.style.DapulgoDialog)
                    .setTitle(label)
                    .setView(form)
                    .setPositiveButton("확인") { _, _ ->
                        holder.setText(sheetInput.text.toString())
                        valueView.text = display()
                    }
                    .setNegativeButton("취소", null)
                    .show()
            }
        }
        parent.addView(row)
        if (!last) {
            parent.addView(View(this).apply {
                setBackgroundColor(COLOR_BORDER)
                layoutParams = LinearLayout.LayoutParams(-1, dp(1))
            })
        }
        return holder
    }

    /** Preset chips + -/+ stepper, value read-only (no typing).
     * Returns the EditText so existing save handlers stay unchanged. */
    private fun presetStepperInput(
        parent: LinearLayout, label: String, value: String,
        presets: List<Int>, step: Int = 5, min: Int = 0, max: Int = 600,
        suffix: String = "", allowOff: Boolean = false, last: Boolean = false,
    ): EditText {
        // One row: label | - | value | +  (v0.10.6), presets below as
        // small chips with the current value filled.
        val input = EditText(this).apply {
            setText(value); textSize = 14f; setTextColor(COLOR_INK)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = rounded(COLOR_BG, COLOR_BORDER, 10)
            setPadding(dp(2), dp(4), dp(2), dp(4))
            // Read-only display: value changes only via -/+ and chips,
            // so it can never be typed out of range (2026-12-23).
            inputType = InputType.TYPE_NULL
            isFocusable = false
            isFocusableInTouchMode = false
            isCursorVisible = false
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(34)).apply {
                leftMargin = dp(4); rightMargin = dp(4)
            }
        }
        fun setVal(v: Int?) { input.setText(v?.coerceIn(min, max)?.toString() ?: "") }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(text(label, 14f, COLOR_INK, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        row.addView(compactButton("−", heightDp = 34) {
            setVal((input.text.toString().toIntOrNull() ?: min) - step)
        }.apply { textSize = 15f; layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)) })
        row.addView(input)
        row.addView(compactButton("+", heightDp = 34) {
            setVal((input.text.toString().toIntOrNull() ?: min) + step)
        }.apply { textSize = 15f; layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)) })
        if (suffix.isNotEmpty()) row.addView(text(suffix, 13f, COLOR_MUTED).apply {
            setPadding(dp(4), 0, 0, 0)
        })
        parent.addView(row.withBottomMargin(4))
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chipViews = mutableListOf<Pair<Int?, Button>>()
        fun renderChips() {
            val cur = input.text.toString().toIntOrNull()
            for ((v, btn) in chipViews) {
                val selected = v == cur
                btn.background = ripple(
                    if (selected) COLOR_PRIMARY else COLOR_BG,
                    if (selected) null else COLOR_BORDER, 999,
                )
                btn.setTextColor(if (selected) Color.WHITE else COLOR_MUTED)
            }
        }
        fun addChip(v: Int?, labelText: String) {
            val btn = compactButton(labelText, heightDp = 28) { setVal(v) }
            btn.textSize = 12f
            btn.layoutParams = LinearLayout.LayoutParams(0, dp(28), 1f).apply {
                if (chipViews.isNotEmpty()) leftMargin = dp(4)
            }
            chipViews.add(v to btn); chips.addView(btn)
        }
        if (allowOff) addChip(null, "끔")
        for (preset in presets) addChip(preset, "$preset$suffix")
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) = renderChips()
            override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
        })
        renderChips()
        parent.addView(chips.withBottomMargin(if (last) 2 else 10))
        return input
    }

    /**
     * Sprout-bear mascot (vector drawables in res/drawable, from the
     * design/mascot originals) on a round pastel badge: default on home,
     * cheer while solving, happy on a good result, retry on wrong/retry.
     */
    private fun mascot(drawableRes: Int, bg: Int, sizeDp: Int = 104): ImageView =
        ImageView(this).apply {
            setImageResource(drawableRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            contentDescription = "새싹 곰돌이 마스코트"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(bg)
                setStroke(dp(3), COLOR_CARD)
            }
            elevation = dp(3).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(14)
            }
        }
    /**
     * 홈 보너스 타일 아래 작은 내역 (2026-12-24): 남은 보너스를
     * 문제풀이 / 도전문제 / 랜덤·부모 지급으로 나눠 보여준다.
     * 원장 잔액(문제풀이+도전문제 적립-사용)에서 도전문제 적립을
     * 먼저 떼고, 정적 풀(부모 지급·랜덤 등)은 마지막 칸이다.
     * 세 칸 합은 보너스 타일 값과 같다.
     */
    private fun bonusBreakdownText(
        childId: String,
        ledger: RewardLedger,
        walletChild: ChildWallet?,
    ): String {
        val ledgerBalanceMin = ledger.balanceMinutes(childId)
            .coerceAtLeast(0)
        val challengeCreditedMin = ledger.entries
            .filter {
                it.childId == childId &&
                    it.kind == RewardEntryKind.CREDIT &&
                    it.sessionId.startsWith("challenge-")
            }
            .sumOf { it.creditedMinutes }
        val challengeMin = minOf(challengeCreditedMin, ledgerBalanceMin)
        // Direct parent grants ride the ledger as bonus-* CREDIT
        // since v0.10.31 so they sync to the child device.
        val parentBonusMin = minOf(
            ledger.entries.filter {
                it.childId == childId &&
                    it.kind == RewardEntryKind.CREDIT &&
                    it.sessionId.startsWith("bonus-")
            }.sumOf { it.creditedMinutes },
            (ledgerBalanceMin - challengeMin).coerceAtLeast(0),
        )
        val quizMin = ledgerBalanceMin - challengeMin - parentBonusMin
        val otherSec = (walletChild?.childWideBonusSec ?: 0)
            .coerceAtLeast(0) +
            (walletChild?.childDeviceBonusSec ?: 0).coerceAtLeast(0)
        // 0분 생략 (자녀 홈 4원칙): only sources that paid anything.
        val parts = mutableListOf<String>()
        if (quizMin > 0) parts += "문제풀이 ${quizMin}분"
        if (challengeMin > 0) parts += "도전문제 ${challengeMin}분"
        if (parentBonusMin > 0) parts += "부모 지급 ${parentBonusMin}분"
        if (otherSec > 0) parts += "기타 ${TimePools.format(otherSec)}"
        return if (parts.isEmpty()) "아직 없어요" else parts.joinToString(" · ")
    }

    /**
     * 풀이노트 section (2026-12-24): 접어두기/펼치기 + 크게보기/
     * 작게보기 toggles, inline height growth (no popup), pen /
     * 일부 지우개 mode toggle and 전체 지우기. Shared by the quiz
     * and 도전 문제 screens; strokes live in [sessionNotes].
     */
    private fun solutionNoteSection(noteKey: String): LinearLayout {
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val noteView = SolutionNoteView(
            this, sessionNotes[noteKey] ?: "", readOnly = false,
        ) { encoded ->
            if (encoded.isBlank()) sessionNotes.remove(noteKey)
            else sessionNotes[noteKey] = encoded
        }
        noteView.background = rounded(COLOR_CARD, COLOR_BORDER, 16)

        // Scroll rail beside the canvas: the canvas itself eats
        // every drag (drawing), so without a non-drawing strip the
        // page cannot be scrolled while the note fills the viewport
        // (2026-12-24 user report). Dragging this strip scrolls.
        val scrollRail = text("↕\n스\n크\n롤", 13f, COLOR_MUTED, bold = true, center = true)
            .apply {
                gravity = Gravity.CENTER
                background = rounded(COLOR_MINT_BG, COLOR_BORDER, 16)
                contentDescription = "이 영역을 위아래로 밀면 화면이 스크롤돼요"
                layoutParams = LinearLayout.LayoutParams(dp(36), -1)
                    .apply { leftMargin = dp(8) }
            }
        val noteRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        noteRow.addView(noteView)
        noteRow.addView(scrollRail)

        val toolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        lateinit var penButton: Button
        lateinit var eraserButton: Button
        fun styleTools() {
            penButton.alpha = if (noteView.eraserMode) 0.45f else 1f
            eraserButton.alpha = if (noteView.eraserMode) 1f else 0.45f
        }
        penButton = compactButton(" 펜", heightDp = 44) {
            noteView.eraserMode = false; styleTools()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                .apply { rightMargin = dp(6) }
        }
        eraserButton = compactButton(" 일부 지우개", heightDp = 44) {
            noteView.eraserMode = true; styleTools()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                .apply { rightMargin = dp(6) }
        }
        toolRow.addView(penButton)
        toolRow.addView(eraserButton)
        toolRow.addView(
            compactButton("전체 지우기", heightDp = 44) {
                noteView.clear()
                sessionNotes.remove(noteKey)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            },
        )
        styleTools()

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            text("풀이노트", 16f, COLOR_INK, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        lateinit var collapseButton: Button
        lateinit var expandButton: Button
        fun renderNote() {
            collapseButton.text = if (noteCollapsed) "펼치기" else "접어두기"
            expandButton.text = if (noteExpanded) "작게보기" else "크게보기"
            expandButton.isEnabled = !noteCollapsed
            expandButton.alpha = if (noteCollapsed) 0.35f else 1f
            noteRow.visibility = if (noteCollapsed) View.GONE else View.VISIBLE
            toolRow.visibility = if (noteCollapsed) View.GONE else View.VISIBLE
            // 크게보기 height is capped by screen height: at a fixed
            // 520dp the canvas alone was taller than the scroll
            // viewport under the sticky prompt, so the tool row and
            // answer input below could never be reached by dragging
            // (2026-12-24 user report). The cap keeps part of what
            // follows visible as a scroll surface on any screen.
            val screenHeightDp = (resources.displayMetrics.heightPixels /
                resources.displayMetrics.density).toInt()
            val expandedDp = minOf(520, maxOf(300, screenHeightDp * 42 / 100))
            val noteHeightDp = if (noteExpanded) expandedDp else 220
            noteView.layoutParams = LinearLayout.LayoutParams(
                0,
                dp(noteHeightDp),
                1f,
            )
            scrollRail.layoutParams = LinearLayout.LayoutParams(
                dp(36),
                dp(noteHeightDp),
            ).apply { leftMargin = dp(8) }
            noteRow.layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { bottomMargin = dp(8) }
        }
        collapseButton = compactButton("접어두기", heightDp = 40) {
            noteCollapsed = !noteCollapsed; renderNote()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(92), dp(40))
                .apply { rightMargin = dp(6) }
        }
        expandButton = compactButton("크게보기", heightDp = 40) {
            noteExpanded = !noteExpanded; renderNote()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(92), dp(40))
        }
        head.addView(collapseButton)
        head.addView(expandButton)
        section.addView(head.withBottomMargin(8))
        section.addView(noteRow)
        section.addView(toolRow.withBottomMargin(12))
        renderNote()
        return section
    }

    /**
     * Big in-app numeric keypad (Todo Math style) so the system keyboard
     * never covers the unit boxes. Taps go to whichever input is focused.
     */
    private fun numericKeypad(target: () -> EditText?): LinearLayout {
        val pad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9"),
            listOf(".", "0", "⌫"),
        )
        for (rowKeys in rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(10)
                }
            }
            for ((index, key) in rowKeys.withIndex()) {
                if (index > 0) {
                    row.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(10), -2)
                    })
                }
                val keyView = TextView(this).apply {
                    text = key
                    textSize = 26f
                    setTextColor(if (key == "⌫") COLOR_PRIMARY_DARK else COLOR_INK)
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    background = ripple(COLOR_CARD, COLOR_BORDER, 20)
                    elevation = dp(2).toFloat()
                    isClickable = true
                    isFocusable = false
                    layoutParams = LinearLayout.LayoutParams(0, dp(60), 1f)
                    setOnClickListener { keyView ->
                        keyView.performHapticFeedback(
                            HapticFeedbackConstants.KEYBOARD_TAP,
                        )
                        val input = target() ?: return@setOnClickListener
                        val current = input.text.toString()
                        input.setText(
                            when {
                                key == "⌫" -> current.dropLast(1)
                                key == "." && current.contains('.') -> current
                                key == "." && current.isEmpty() -> "0."
                                else -> current + key
                            },
                        )
                        input.setSelection(input.text.length)
                        saveQuizDraft()
                    }
                }
                row.addView(keyView)
            }
            pad.addView(row)
        }
        return pad
    }

    /** Focused answer box gets a coral border; system keyboard stays away. */
    private fun styleAnswerInput(input: EditText, focused: Boolean) {
        input.background = rounded(
            if (focused) COLOR_SELECTED_BG else COLOR_CARD,
            if (focused) COLOR_PRIMARY else COLOR_BORDER,
            20,
            strokeDp = 2,
        )
    }

    companion object {
        /** True only while MainActivity is actually resumed (lock flicker fix). */
        @Volatile var isResumed: Boolean = false
            private set
        private const val QUESTIONS_PER_RUN = 10
        private const val LOCATION_PERMISSION_REQUEST = 7101
        private const val LOCATION_BACKGROUND_PERMISSION_REQUEST = 7102
        private const val KEY_QUESTIONS_PER_RUN = "questions_per_run"
        private const val KEY_DEVICE_ROLE = "device_role"
        private const val KEY_CHILD_PROFILE_REGISTERED = "child_profile_registered"
        private const val NEW_PROFILE_ID = "__new_profile__"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_ONBOARDING_STEP = "onboarding_step"
        private const val KEY_ONBOARDING_CHILD_ID = "onboarding_child_id"
        private const val KEY_PARENT_KIND = "parent_kind"
        private const val STEP_CHILD_PROFILE = "child_profile"
        private const val STEP_CHILD_GUIDE = "child_guide"
        private const val STEP_PARENT_LOGIN = "parent_login"
        private const val STEP_PARENT_FAMILY = "parent_family"
        private const val STEP_PARENT_GUIDE = "parent_guide"
        private const val ROLE_PARENT = "parent"
        private const val ROLE_CHILD = "child"
        private const val KEY_PIN_PUBLISHED_MS = "parent_pin_published_ms"
        private const val PREFS = "parent_settings"
        private const val KEY_MODE = "reward_mode"
        private const val KEY_MINUTES_PER_POINT = "minutes_per_point"
        private const val KEY_THRESHOLD_SCORE = "threshold_score"
        private const val KEY_THRESHOLD_MINUTES = "threshold_minutes"
        private const val KEY_SCORE_BANDS = "score_bands"
        private const val KEY_CAP_MINUTES = "cap_minutes_per_attempt"
        private const val KEY_CAP_MINUTES_PER_DAY = "cap_minutes_per_day"
        private const val KEY_REWARD_LEDGER = "reward_ledger_v1"
        private const val KEY_FAMILY_ADMIN = "family_admin_v1"
        private const val KEY_LAST_SELECTED_CHILD = "last_selected_child_id"
        private const val KEY_STUDY_HISTORY = "study_history_v1"
        private const val KEY_PERFECT_ENABLED = "perfect_bonus_enabled"
        private const val KEY_PERFECT_MINUTES = "perfect_bonus_minutes"
        private const val KEY_PERFECT_WON = "perfect_bonus_won"
        private const val KEY_PERFECT_CAP_EXEMPT = "perfect_bonus_cap_exempt"
        private const val KEY_ALLOWANCE_ENABLED = "allowance_enabled"
        private const val KEY_ALLOWANCE_WON_PER_POINT = "allowance_won_per_point"
        private const val KEY_ALLOWANCE_CAP = "allowance_cap_per_attempt"
        private const val KEY_CHALLENGE_ENABLED = "challenge_enabled"
        private const val KEY_CHALLENGE_BONUS_MINUTES = "challenge_bonus_minutes"
        private const val KEY_CHALLENGE_ATTEMPT = "challenge_attempt"
        /** 문항 설정 본체·#203 프롬프트·해석 규칙·반영 상태 직렬화 문자열 (2026-12-27). */
        private const val KEY_QUESTION_SETTINGS = "question_settings"
        private const val PAIRED_DEVICE_FETCH_COOLDOWN_MS = 30_000L

        /**
         * Active design theme (see AppTheme). Views are built in
         * code per screen, so resolving colours through the current
         * token set re-skins every screen without a recreate.
         */
        private var currentTheme: AppTheme = AppTheme.CREAM
        private var currentChildRole: Boolean = false
        private val currentTokens: AppTheme.Tokens
            get() = currentTheme.tokens(currentChildRole)

        private val COLOR_BG get() = currentTokens.bg
        private val COLOR_CARD get() = currentTokens.card
        private val COLOR_INK get() = currentTokens.ink
        private val COLOR_MUTED get() = currentTokens.muted
        private val COLOR_BORDER get() = currentTokens.border
        private val COLOR_PRIMARY get() = currentTokens.primary
        private val COLOR_PRIMARY_DARK get() = currentTokens.primaryDark
        private val COLOR_ON_PRIMARY get() = currentTokens.onPrimary
        private val COLOR_MINT get() = currentTokens.mint
        private val COLOR_MINT_BG get() = currentTokens.mintBg
        private val COLOR_PINK_BG get() = currentTokens.pinkBg
        private val COLOR_SELECTED_BG get() = currentTokens.selectedBg
        private val COLOR_TRACK get() = currentTokens.track
        private val COLOR_RIPPLE
            get() = (currentTokens.primary and 0x00FFFFFF) or 0x33000000
        private val COLOR_SUCCESS get() = currentTokens.success
        private val COLOR_DANGER get() = currentTokens.danger
        private val COLOR_ACCENT_BG get() = currentTokens.accentBg
        private val COLOR_ACCENT_BORDER get() = currentTokens.accentBorder
        private val COLOR_ACCENT_INK get() = currentTokens.accentInk
    }
}

/**
 * 풀이노트 canvas: draws [SolutionNote] strokes and, unless
 * [readOnly], captures finger strokes. X maps to the canvas width;
 * Y maps to a fixed reference height ([refHeightDp], the small
 * note height) so inline 크게보기 reveals more writing area below
 * instead of stretching strokes (2026-12-24). In eraser mode a
 * touch drops the strokes under the finger (일부 지우개). The
 * parent must not scroll while drawing, so touch events ask
 * ancestors to stop intercepting.
 */
private class SolutionNoteView(
    context: Context,
    initialEncoded: String,
    private val readOnly: Boolean,
    private val refHeightDp: Int = 220,
    private val onChange: (String) -> Unit,
) : View(context) {

    var eraserMode: Boolean = false
        set(value) {
            field = value
            eraserPoint = null
            invalidate()
        }

    private var strokes: MutableList<MutableList<Pair<Int, Int>>> =
        SolutionNote.decode(initialEncoded)
            .map { it.toMutableList() }
            .toMutableList()

    private var eraserPoint: Pair<Float, Float>? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x3A, 0x3A, 0x3C)
        strokeWidth = 6f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val eraserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0xE0, 0x6C, 0x5A)
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }

    private val refHeightPx: Float
        get() = refHeightDp * resources.displayMetrics.density
    private val eraserRadiusPx: Float
        get() = 28f * resources.displayMetrics.density

    fun load(encoded: String) {
        strokes = SolutionNote.decode(encoded)
            .map { it.toMutableList() }
            .toMutableList()
        invalidate()
    }

    fun clear() {
        strokes.clear()
        invalidate()
        onChange("")
    }

    private fun toPx(point: Pair<Int, Int>): Pair<Float, Float> =
        point.first / 1000f * width to point.second / 1000f * refHeightPx

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        for (stroke in strokes) {
            if (stroke.size == 1) {
                val (x, y) = toPx(stroke[0])
                canvas.drawPoint(x, y, paint)
                continue
            }
            for (i in 1 until stroke.size) {
                val (x1, y1) = toPx(stroke[i - 1])
                val (x2, y2) = toPx(stroke[i])
                canvas.drawLine(x1, y1, x2, y2, paint)
            }
        }
        eraserPoint?.let { (x, y) ->
            canvas.drawCircle(x, y, eraserRadiusPx, eraserPaint)
        }
    }

    // Two-finger scroll (2026-12-24): one finger draws, two fingers
    // scroll the page, so the canvas can never trap the user even
    // when it fills the viewport. [multiTouchY] is the last
    // centroid Y while a multi-touch gesture is active.
    private var multiTouchY: Float? = null

    private fun centroidY(event: MotionEvent): Float {
        var sum = 0f
        for (i in 0 until event.pointerCount) sum += event.getY(i)
        return sum / event.pointerCount
    }

    private fun ancestorScrollView(): ScrollView? {
        var view = parent
        while (view is View) {
            if (view is ScrollView) return view
            view = view.parent
        }
        return null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (readOnly || width == 0 || height == 0) return false
        val point = ((event.x / width) * 1000).toInt().coerceIn(0, 1000) to
            ((event.y / refHeightPx) * 1000).toInt()
                .coerceIn(0, SolutionNote.MAX_Y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                multiTouchY = null
                if (eraserMode) eraseAt(event.x, event.y, point)
                else strokes.add(mutableListOf(point))
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Second finger: this is a scroll, not a stroke.
                // Drop the partial stroke the first finger started.
                if (!eraserMode && strokes.isNotEmpty()) {
                    strokes.removeAt(strokes.lastIndex)
                }
                eraserPoint = null
                multiTouchY = centroidY(event)
                onChange(SolutionNote.encode(strokes))
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // Re-baseline on the remaining finger(s) so lifting
                // one finger does not make the page jump; drawing
                // does not resume until every finger is up.
                if (multiTouchY != null) {
                    val remaining = (0 until event.pointerCount)
                        .filter { it != event.actionIndex }
                    multiTouchY = if (remaining.isEmpty()) {
                        null
                    } else {
                        remaining.sumOf { event.getY(it).toDouble() }
                            .toFloat() / remaining.size
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val lastY = multiTouchY
                if (lastY != null) {
                    val currentY = centroidY(event)
                    ancestorScrollView()?.scrollBy(
                        0,
                        (lastY - currentY).toInt(),
                    )
                    multiTouchY = currentY
                } else if (eraserMode) {
                    eraseAt(event.x, event.y, point)
                } else {
                    val current = strokes.lastOrNull() ?: return true
                    val last = current.lastOrNull()
                    if (last == null ||
                        kotlin.math.abs(last.first - point.first) >= 4 ||
                        kotlin.math.abs(last.second - point.second) >= 4
                    ) {
                        current.add(point)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                eraserPoint = null
                multiTouchY = null
                onChange(SolutionNote.encode(strokes))
            }
            else -> return false
        }
        invalidate()
        return true
    }

    private fun eraseAt(px: Float, py: Float, point: Pair<Int, Int>) {
        eraserPoint = px to py
        val radiusX = (eraserRadiusPx / width * 1000).toInt()
        val radiusY = (eraserRadiusPx / refHeightPx * 1000).toInt()
        strokes = SolutionNote.eraseNear(
            strokes, point.first, point.second, radiusX, radiusY,
        ).map { it.toMutableList() }.toMutableList()
    }
}