package com.kimsh5725.studyreward.guard

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.PowerManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.kimsh5725.studyreward.domain.GuardPolicy as Policy
import com.kimsh5725.studyreward.domain.GuardAction
import com.kimsh5725.studyreward.domain.GuardPolicy
import com.kimsh5725.studyreward.domain.LockEventType
import com.kimsh5725.studyreward.domain.RemoteHeartbeatThrottle
import com.kimsh5725.studyreward.domain.RewardEntryKind
import com.kimsh5725.studyreward.domain.RewardDayKey
import com.kimsh5725.studyreward.diag.DiagLog
import com.kimsh5725.studyreward.widget.WidgetUpdater
import com.kimsh5725.studyreward.sync.DeviceAppPolicySync
import com.kimsh5725.studyreward.sync.DeviceCommands
import com.kimsh5725.studyreward.sync.FamilyAuth
import com.kimsh5725.studyreward.sync.FirebaseSync
import com.kimsh5725.studyreward.sync.TimeRequests
import com.google.firebase.firestore.ListenerRegistration

/**
 * Soft-lock watchdog (DESIGN.md §9.10, SCREEN_PLAN.md §6.8).
 *
 * Three layers, fastest first:
 *  1. Accessibility window-state events: react to an actual foreground
 *     switch within ~300ms.
 *  2. An 8-second poll of the active window package, in case an event was
 *     missed (also refreshes the heartbeat the parent timeline reads).
 *     Battery (v0.10.32): while the screen is off the poll pauses
 *     entirely; ACTION_SCREEN_ON restarts lock check + heartbeat at
 *     once, and the local heartbeat write is throttled to 1/minute.
 *  3. (Later step) alarm-based checks for when this service is killed;
 *     the heartbeat gap itself is shown as "확인 불가 구간" meanwhile.
 *
 * A notification arriving never reaches this service as a lock trigger:
 * only foreground transitions are judged, via [GuardPolicy].
 */
class LockGuardService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastForegroundPkg: String? = null
    private var gracePkg: String? = null
    private var graceStartedAtMs = 0L
    private var lastMeterElapsedMs = 0L
    private var lastWallMs = 0L
    /** Package that was foreground during the elapsed interval. */
    private var lastMeterPkg: String? = null
    /**
     * Last non-exempt package that actually accumulated seconds
     * into the sub-minute remainder. [lastMeterPkg] is overwritten
     * by every foreground package (allowed/safety/launcher too),
     * so the 06:00 settlement must attribute the pending
     * remainder to this package instead -- otherwise a restricted
     * app's remainder is dropped as "exempt" or misattributed to
     * whatever was foreground at the boundary (2027-01-02 review).
     */
    private var lastChargedMeterPkg: String? = null
    /** Sub-second metering carry so 1s polls do not lose fractions. */
    private var meterCarryMs = 0L
    private var screenOff = false
    private var lastHeartbeatWriteMs = 0L
    /** Last SUCCESSFUL remote heartbeat; failures never move this. */
    private var lastRemoteHeartbeatMs = 0L
    private var lastRemoteHeartbeatFailureMs = 0L
    private var remoteHeartbeatInFlight = false
    private var lastLockShownAtMs = 0L
    private var lastPipPauseAtMs = 0L
    private var pipPausedPackages: Set<String> = emptySet()
    private var pipAudioFocus: AudioFocusRequest? = null
    private val lockOverlay by lazy { LockOverlay(this) }
    /** Device-finder ring commands (#191); app-closed delivery path. */
    private var ringListener: ListenerRegistration? = null
    /** v0.10.48 realtime parent bonus/penalty ledger listener. */
    private var ledgerListener: ListenerRegistration? = null
    /** Per-device lock switch listener (2026-12-31 기기관리 토글). */
    private var devicePolicyListener: ListenerRegistration? = null
    private var requestListener: ListenerRegistration? = null
    /** Last ledger-listener (re)registration attempt (v0.10.211). */
    private var lastLedgerEnsureMs = 0L
    /** Last device-policy listener (re)registration attempt. */
    private var lastDevicePolicyEnsureMs = 0L
    /**
     * Last non-transient foreground package and when the current
     * transient surface (shade/chooser/picker) first appeared
     * (2027-01-02 전수점검 전화·문자 재잠금).
     */
    private var lastStablePkg: String? = null
    private var transientSinceMs = 0L
    /** Last locked-state ledger fallback fetch (v0.10.211). */
    private var lastLockedLedgerFetchMs = 0L
    /** Launcher package, resolved once for PiP metering. */
    private val homePackages: Set<String> by lazy {
        runCatching {
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
            packageManager.resolveActivity(intent, 0)
                ?.activityInfo?.packageName
        }.getOrNull()?.let { setOf(it) } ?: emptySet()
    }

    /** Lock released while an overlay is up (bonus/reward): drop it now, not next tick. */
    private val lockStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != LockReconciler.ACTION_LOCK_STATE_CHANGED) return
            handler.post {
                if (GuardState.isLocked(this@LockGuardService)) {
                    tick()
                } else {
                    lockOverlay.hide()
                    // Release PiP audio focus the moment the lock
                    // lifts, not on the next tick (2026-12-31 review).
                    abandonPipAudioFocus()
                    pipPausedPackages = emptySet()
                }
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> pauseForScreenOff()
                Intent.ACTION_SCREEN_ON -> resumeFromScreenOn()
            }
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            // Screen off: no metering, no heartbeat writes. The
            // SCREEN_ON receiver restarts us; this slow re-check is
            // only a fallback if that broadcast was missed.
            if (screenOff || !isScreenInteractive()) {
                screenOff = true
                // #207: liveness must not depend on opening the app
                // (or the screen being on). The guard service is
                // alive, so it reports that, throttled.
                maybeSendRemoteHeartbeat(System.currentTimeMillis())
                handler.postDelayed(this, SCREEN_OFF_RECHECK_MS)
                return
            }
            tick()
            handler.postDelayed(this, Policy.DEFAULT_CONFIG.pollMs)
        }
    }

    /**
     * #207: independent of the lock poll, which pauses while the
     * screen is off. Runs every [REMOTE_HEARTBEAT_MS] so a powered
     * child device keeps reporting liveness even if the app is
     * never opened. Doze may defer it; SCREEN_ON forces a send.
     */
    private val heartbeatPoll = object : Runnable {
        override fun run() {
            maybeSendRemoteHeartbeat(System.currentTimeMillis())
            // Installed list + 앱별 사용시간 publish must not wait
            // for the child to open the app home (2026-12-27);
            // throttled inside publishAndApply.
            FamilyAuth.pairedDeviceId(this@LockGuardService)?.let { pairedId ->
                DeviceAppPolicySync.publishAndApply(this@LockGuardService, pairedId)
            }
            handler.postDelayed(this, REMOTE_HEARTBEAT_MS)
        }
    }

    private fun isScreenInteractive(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.isInteractive ?: true

    /** One guard pass: throttled heartbeat, reconcile, foreground, metering. */
    private fun tick(forceHeartbeat: Boolean = false) {
        val now = System.currentTimeMillis()
        if (forceHeartbeat || now - lastHeartbeatWriteMs >= HEARTBEAT_WRITE_MS) {
            lastHeartbeatWriteMs = now
            GuardState.heartbeat(this, now)
            GuardState.recordHeartbeatApplied(
                this, GuardState.heartbeatIntervalMinutes(this), now,
            )
            maybeSendRemoteHeartbeat(now, force = forceHeartbeat)
        }
        // v0.10.211: a parent bonus must land even if the ledger
        // listener never registered (quota gate at service start)
        // or died on error. Retry registration throttled, and while
        // locked also pull the ledger periodically as a fallback,
        // so unlocking never depends on opening the app.
        ensureLedgerListener(now)
        ensureDevicePolicyListener(now)
        if (GuardState.isLocked(this)) maybeFetchLedgerWhileLocked(now)
        // Single lock source of truth (#1 P0-1): derive the flag from
        // the remaining time before judging the foreground window.
        LockReconciler.reconcile(this, now)
        val pkg = rootInActiveWindow?.packageName?.toString()
        val pipPkgs = pictureInPicturePackages()
        // A PiP video over this app / the launcher / an allowed
        // app still drains time (2026-12-31 review): charge the
        // PiP package when the foreground itself would not drain.
        val meterPkg = GuardPolicy.pictureInPictureMeterPackage(
            foregroundPkg = pkg,
            pipPackages = pipPkgs,
            ownPkg = packageName,
            allowedPackages = GuardState.effectiveAllowedPackages(this),
            launcherPackages = homePackages,
        )
        if (GuardState.lockDisabled(this)) {
            // Lock off (emergency PIN or parent's per-device
            // toggle): no lock and no time deduction, but usage
            // records keep accumulating (2026-12-31 user choice).
            abandonPipAudioFocus()
            lockOverlay.hide()
            meterUsage(meterPkg, now, charge = false, pipPackages = pipPkgs)
            return
        }
        if (pkg != null && pkg != lastForegroundPkg) {
            onForeground(pkg)
        }
        meterUsage(meterPkg, now, pipPackages = pipPkgs)
        // Enforcement keeps running while a restricted app stays in
        // front (#2 P0-2): every tick re-shows the overlay and retries
        // the lock screen, no matter whether the package changed.
        if (GuardState.isLocked(this)) enforceLock(pkg, now) else lockOverlay.hide()
        // PiP floats above the lock screen and never becomes the
        // active window, so it needs its own check every tick.
        pausePictureInPictureIfLocked(now, pipPkgs)
    }

    /** Packages currently showing a PiP window (root may be null
     *  transiently for some players; those ticks just skip). */
    private fun pictureInPicturePackages(): List<String> =
        runCatching {
            windows.orEmpty()
                .filter { it.isInPictureInPictureMode }
                .mapNotNull { it.root?.packageName?.toString() }
        }.getOrDefault(emptyList())

    /**
     * Remote heartbeat from the guard service (#207). Before this,
     * only MainActivity auto-sync sent it, so a child device that
     * was on and locked but never opened the app showed 확인필요
     * on the parent phone for hours. Throttled to
     * [REMOTE_HEARTBEAT_MS]; only the paired child device sends.
     */
    private fun maybeSendRemoteHeartbeat(now: Long, force: Boolean = false) {
        // Gemini review 2026-12-25: record success only in the
        // completion callback. Stamping the attempt here silenced
        // retries for 15 minutes after one offline failure; now a
        // failure retries after RemoteHeartbeatThrottle.RETRY_MS.
        if (!RemoteHeartbeatThrottle.shouldSend(
                now, lastRemoteHeartbeatMs,
                lastRemoteHeartbeatFailureMs, remoteHeartbeatInFlight,
                force,
            )
        ) return
        val pairedId = FamilyAuth.pairedDeviceId(this) ?: return
        remoteHeartbeatInFlight = true
        FirebaseSync.sendHeartbeat(
            this, pairedId, "guard",
            GuardState.heartbeatIntervalMinutes(this),
        ) { ok ->
            remoteHeartbeatInFlight = false
            if (ok) {
                lastRemoteHeartbeatMs = now
                lastRemoteHeartbeatFailureMs = 0L
            } else {
                lastRemoteHeartbeatFailureMs = System.currentTimeMillis()
            }
        }
    }

    private fun pauseForScreenOff() {
        screenOff = true
        handler.removeCallbacks(poll)
        lockOverlay.hide()
        // Screen-off time must never be metered on wake.
        lastMeterElapsedMs = 0L
        lastWallMs = 0L
        lastMeterPkg = null
        DiagLog.log("screen_off_pause", role = "child")
        DiagLog.flush()
    }

    private fun resumeFromScreenOn() {
        val wasOff = screenOff
        screenOff = false
        lastMeterElapsedMs = 0L
        lastWallMs = 0L
        lastMeterPkg = null
        // Force the foreground re-judge: whatever is up now is
        // checked against the lock immediately, not next poll.
        lastForegroundPkg = null
        handler.removeCallbacks(poll)
        FamilyAuth.pairedDeviceId(this)?.let { pairedId ->
            DeviceAppPolicySync.publishAndApply(this, pairedId)
        }
        if (wasOff) DiagLog.log("screen_on_resume", role = "child")
        tick(forceHeartbeat = true)
        handler.postDelayed(poll, Policy.DEFAULT_CONFIG.pollMs)
    }

    /**
     * v0.10.48/v0.10.211: parent bonus/penalty must land in real
     * time even with the app closed. Registration is retried
     * (throttled) from tick()/screen-on instead of only once in
     * onServiceConnected: a quota-gated or error-killed listener
     * used to stay dead until the child opened the app, so a bonus
     * given after time expired never unlocked the device.
     */
    private fun ensureLedgerListener(now: Long = System.currentTimeMillis()) {
        if (ledgerListener != null) return
        if (now - lastLedgerEnsureMs < LEDGER_ENSURE_RETRY_MS) return
        lastLedgerEnsureMs = now
        ledgerListener = FirebaseSync.listenLedger(
            this,
            onFresh = { fresh -> onFreshLedgerEntries(fresh) },
            onError = {
                handler.post {
                    ledgerListener?.remove()
                    ledgerListener = null
                    // Keep the 30s cooldown (2027-01-02
                    // 전수점검): resetting it here re-registered
                    // every 1s tick on a persistent error
                    // (PERMISSION_DENIED 등), and each initial
                    // snapshot burned the local quota meter.
                }
            },
        )
    }

    /**
     * Device-doc listener (lock switch + allowed list), retried
     * throttled from tick() like the ledger listener. Before
     * 2027-01-02 this registered once in onServiceConnected and
     * applied only the lock switch: a quota-gated or pre-pairing
     * start (or a listener error) left it dead for the service
     * lifetime, and allowed-list changes waited for the
     * publishAndApply fallback get (15분 하트비트 + 쿼터 스킵),
     * so a newly allowed app kept draining time.
     */
    private fun ensureDevicePolicyListener(
        now: Long = System.currentTimeMillis(),
    ) {
        if (devicePolicyListener != null) return
        if (now - lastDevicePolicyEnsureMs < LEDGER_ENSURE_RETRY_MS) {
            return
        }
        lastDevicePolicyEnsureMs = now
        val pairedId = FamilyAuth.pairedDeviceId(this) ?: return
        devicePolicyListener = DeviceAppPolicySync.listen(
            this,
            pairedId,
            onChange = { policy ->
                handler.post {
                    // Allowed list first: metering reads it every
                    // tick, so applying here stops the drain
                    // within a second of the parent's change.
                    DeviceAppPolicySync.applyAllowedPolicy(this, policy)
                    if (DeviceAppPolicySync.applyLockPolicy(
                            this, policy,
                        )
                    ) {
                        LockReconciler.reconcile(this)
                        if (!GuardState.isLocked(this)) {
                            lockOverlay.hide()
                            abandonPipAudioFocus()
                            pipPausedPackages = emptySet()
                        }
                        // Publish the applied state back so
                        // the parent toggle shows 반영 완료.
                        DeviceAppPolicySync.publishAndApply(
                            this, pairedId,
                        )
                    }
                }
            },
            onError = {
                handler.post {
                    devicePolicyListener?.remove()
                    devicePolicyListener = null
                    // Cooldown stays: tick retries after 30s.
                }
            },
        )
    }

    /** Fresh ledger entries already merged: re-derive lock + notify. */
    private fun onFreshLedgerEntries(
        fresh: List<com.kimsh5725.studyreward.domain.RewardEntry>,
    ) {
        handler.post {
            LockReconciler.reconcile(this)
            if (!GuardState.isLocked(this)) lockOverlay.hide()
            FamilyAuth.pairedDeviceId(this)?.let { pairedId ->
                DeviceAppPolicySync.publishWalletNow(
                    this, pairedId, force = true,
                )
            }
            RemainingTimeNotification.refresh(this)
            WidgetUpdater.refreshAll(this)
            val profile = ActiveProfileResolver.resolve(this)
            val today = RewardDayKey.of(System.currentTimeMillis())
            for (entry in fresh) {
                if (profile != null && entry.childId != profile.childId) {
                    continue
                }
                if (entry.dayKey != today) continue
                when {
                    entry.kind == RewardEntryKind.PENALTY ->
                        RemainingTimeNotification.notifyBonusPenalty(
                            this, entry.sessionId, isBonus = false,
                            minutes = if (entry.hasPenaltyBreakdown) {
                                (entry.penaltyTotalSec + 59) / 60
                            } else {
                                entry.creditedMinutes
                            },
                        )
                    entry.kind == RewardEntryKind.CREDIT &&
                        entry.sessionId.startsWith("bonus-") ->
                        RemainingTimeNotification.notifyBonusPenalty(
                            this, entry.sessionId, isBonus = true,
                            minutes = entry.creditedMinutes,
                        )
                }
            }
        }
    }

    /**
     * v0.10.211 fallback while locked: even if the realtime
     * listener is dead (Doze/OEM kill, quota), pull the ledger
     * incrementally so a parent bonus unlocks within a minute
     * without opening the app. Incremental cursor keeps this to
     * the new entries only; merge dedupes by sessionId.
     */
    private fun maybeFetchLedgerWhileLocked(now: Long) {
        if (now - lastLockedLedgerFetchMs < LOCKED_LEDGER_FETCH_MS) return
        lastLockedLedgerFetchMs = now
        FirebaseSync.fetchLedgerEntries(this) { entries ->
            if (entries.isNullOrEmpty()) return@fetchLedgerEntries
            val fresh = UsageMeter.mergeRemoteLedger(this, entries)
            if (fresh.isNotEmpty()) onFreshLedgerEntries(fresh)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        DiagLog.init(this)
        // Needed to enumerate all windows (incl. PiP) instead of
        // only the active one. Set programmatically as well as in
        // accessibility_service_config.xml so an already-enabled
        // service picks it up without being toggled off/on.
        runCatching {
            val info = serviceInfo ?: return@runCatching
            info.flags = info.flags or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            serviceInfo = info
        }
        try {
            registerReceiver(
                screenReceiver,
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                },
            )
        } catch (e: Exception) {
            // Poll fallback still pauses via PowerManager check.
        }
        screenOff = !isScreenInteractive()
        GuardState.heartbeat(this, System.currentTimeMillis())
        try {
            val lockFilter = IntentFilter(LockReconciler.ACTION_LOCK_STATE_CHANGED)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(lockStateReceiver, lockFilter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(lockStateReceiver, lockFilter)
            }
        } catch (_: Exception) {
            // Poll/enforcement still runs every tick.
        }
        LockReconciler.reconcile(this)
        // Ring commands must land even with the app closed (#191).
        // If pairing finishes after this service connected, the
        // listener is null here and MainActivity's copy covers the
        // foreground until the service restarts.
        if (ringListener == null) {
            ringListener = DeviceCommands.listenForRing(this)
        }
        ensureLedgerListener()
        // Per-device lock switch + allowed list: a parent change
        // must land at once, not on the 15-minute sync. Retried
        // from tick() so quota-gated / pre-pairing / error-killed
        // registration recovers (2027-01-02 전수점검).
        ensureDevicePolicyListener()
        // 16: request-granted bonus must land while another app
        // is foreground, not only in MainActivity/LockActivity.
        if (requestListener == null) {
            FamilyAuth.pairedDeviceId(this)?.let { pairedId ->
                requestListener =
                    TimeRequests.listenForChild(this, pairedId) {
                        handler.post {
                            LockReconciler.reconcile(this)
                            if (!GuardState.isLocked(this)) {
                                lockOverlay.hide()
                                abandonPipAudioFocus()
                                pipPausedPackages = emptySet()
                            }
                            DeviceAppPolicySync.publishWalletNow(
                                this, pairedId, force = true,
                            )
                            RemainingTimeNotification.refresh(this)
                            WidgetUpdater.refreshAll(this)
                        }
                    }
            }
        }
        handler.removeCallbacks(poll)
        handler.post(poll)
        handler.removeCallbacks(heartbeatPoll)
        maybeSendRemoteHeartbeat(System.currentTimeMillis(), force = true)
        FamilyAuth.pairedDeviceId(this)?.let { pairedId ->
            DeviceAppPolicySync.publishAndApply(this, pairedId)
        }
        handler.postDelayed(heartbeatPoll, REMOTE_HEARTBEAT_MS)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (screenOff || !isScreenInteractive()) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val now = System.currentTimeMillis()
        // While locked, a same-package event is NEVER skipped (#2 P0-2):
        // the launcher stays the same package when the home button is
        // tapped repeatedly, which used to leave no re-lock attempt.
        if (pkg != lastForegroundPkg) {
            onForeground(pkg)
        }
        if (GuardState.isLocked(this)) enforceLock(pkg, now) else lockOverlay.hide()
        pausePictureInPictureIfLocked(now)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        ringListener?.remove()
        ringListener = null
        ledgerListener?.remove()
        ledgerListener = null
        devicePolicyListener?.remove()
        devicePolicyListener = null
        requestListener?.remove()
        requestListener = null
        handler.removeCallbacks(poll)
        handler.removeCallbacks(heartbeatPoll)
        abandonPipAudioFocus()
        lockOverlay.hide()
        try {
            unregisterReceiver(screenReceiver)
        } catch (e: Exception) {
            // Already unregistered; nothing to clean up.
        }
        try {
            unregisterReceiver(lockStateReceiver)
        } catch (e: Exception) {
            // Never registered.
        }
        DiagLog.flush()
        super.onDestroy()
    }

    /**
     * Transient-surface deferral (2027-01-02 전수점검): shade /
     * chooser / permission / file-picker packages flashing over
     * an allowed (or own) app must not re-lock or log an escape.
     * Returns true while enforcement should wait: the previous
     * stable app was allowed/own and the transient surface has
     * been up for under [TRANSIENT_DEFER_MS] total (chained
     * transient packages share the same deadline; repeated
     * events never extend it). A restricted stable app gets no
     * deferral, so escaping to a real app still locks at once.
     */
    private fun deferTransient(pkg: String, now: Long): Boolean {
        if (!GuardPolicy.isTransientPackage(pkg)) {
            lastStablePkg = pkg
            transientSinceMs = 0L
            return false
        }
        if (transientSinceMs == 0L) transientSinceMs = now
        val stable = lastStablePkg ?: return false
        val stableAllowed = stable == packageName ||
            stable in GuardState.effectiveAllowedPackages(this)
        return stableAllowed &&
            now - transientSinceMs < TRANSIENT_DEFER_MS
    }

    private fun onForeground(pkg: String) {
        if (GuardState.lockDisabled(this)) return
        val now = System.currentTimeMillis()
        val previous = lastForegroundPkg
        lastForegroundPkg = pkg

        // Leaving the grace app in time is a normal cancel, not an escape.
        if (gracePkg != null && pkg != gracePkg) {
            gracePkg = null
            handler.removeCallbacksAndMessages(GRACE_TOKEN)
        }
        // Track stable/transient even for own-package events so
        // a shade over our screen defers like one over 전화·문자.
        val transientDeferred = deferTransient(pkg, now)
        if (pkg == packageName || pkg == previous) return
        // Critical fix (2026-12-28): while MainActivity is resumed, a
        // non-own package here is a transient window over our own
        // screen (keyboard/IME, system UI, dialogs), not the child
        // leaving to another app -- a real app switch pauses
        // MainActivity first. Judging it as an escape re-locked the
        // child mid-quiz at 0 minutes and logged a false escape.
        if (com.kimsh5725.studyreward.MainActivity.isResumed) return
        // Shade/chooser/picker over an allowed app: not an escape.
        if (transientDeferred) return

        val (clickPkg, clickAt) = GuardState.lastNotificationClick(this)
        val trigger = GuardPolicy.estimateTrigger(pkg, clickPkg, clickAt, now)
        val decision = GuardPolicy.onForeground(
            pkg = pkg,
            ownPkg = packageName,
            locked = GuardState.isLocked(this),
            allowedPackages = GuardState.effectiveAllowedPackages(this),
            // No per-app expiry list: time is one shared pool, so
            // while locked everything except allowed apps is blocked
            // and while time remains every app may run (2026-12-24).
            expiredPackages = emptySet(),
            recentEscapeAtMs = GuardState.recentEscapes(this),
            nowMs = now,
            trigger = trigger,
        )
        when (decision.action) {
            GuardAction.RELOCK_NOW -> {
                GuardState.recordEscape(this, now)
                GuardState.appendEvent(
                    this, LockEventType.GUARD_ESCAPED, pkg, decision.trigger,
                    recoverMs = 0, atMs = now,
                )
                enforceLock(pkg, now)
            }
            GuardAction.RECOVER_NOW -> {
                GuardState.recordEscape(this, now)
                GuardState.appendEvent(
                    this, LockEventType.GUARD_ESCAPED, pkg, decision.trigger,
                    recoverMs = 0, atMs = now,
                )
                enforceLock(pkg, now)
            }
            GuardAction.GRACE_THEN_RECOVER -> {
                Toast.makeText(
                    this,
                    "시간이 끝난 앱이에요 · 잠시 뒤 잠금으로 돌아가요",
                    Toast.LENGTH_SHORT,
                ).show()
                gracePkg = pkg
                graceStartedAtMs = now
                handler.postAtTime(
                    {
                        val still = rootInActiveWindow?.packageName?.toString() == pkg
                        val expiry = GuardPolicy.onGraceExpired(still, decision.trigger)
                        gracePkg = null
                        if (expiry.action == GuardAction.RECOVER_NOW) {
                            val recoveredAt = System.currentTimeMillis()
                            GuardState.recordEscape(this, recoveredAt)
                            GuardState.appendEvent(
                                this, LockEventType.GUARD_ESCAPED, pkg, expiry.trigger,
                                recoverMs = recoveredAt - graceStartedAtMs,
                                atMs = recoveredAt,
                            )
                            showLock()
                        }
                    },
                    GRACE_TOKEN,
                    android.os.SystemClock.uptimeMillis() + decision.graceMs,
                )
            }
            GuardAction.ALLOW, GuardAction.IGNORE -> Unit
        }
    }

    /**
     * Usage metering (SCREEN_PLAN §6.1, v0.10.39): every 1s tick
     * attributes the elapsed interval to the package that was
     * actually foreground during it. Elapsed seconds accumulate in
     * the meter remainder (displayed per second) and each full 60s
     * delta is charged through the waterfall, so sync deltas stay
     * 1-minute records. Parent-allowed apps (and safety
     * phone/pay packages) never consume time, locked or not
     * (2027-01-01 user report: an allowed class app drained
     * the pool while time remained); this app never consumes
     * time either. Hitting
     * exactly zero flushes the remainder and engages the lock.
     */
    private fun meterUsage(
        pkg: String?,
        nowMs: Long,
        charge: Boolean = true,
        pipPackages: List<String> = emptyList(),
    ) {
        // Monotonic clock: wall-clock jumps must not over/under-charge.
        val elapsedNowMs = android.os.SystemClock.elapsedRealtime()
        val previousElapsed = lastMeterElapsedMs
        val previousWall = lastWallMs
        lastMeterElapsedMs = elapsedNowMs
        lastWallMs = nowMs
        if (previousElapsed != 0L && previousWall != 0L) {
            val expectedWall = previousWall + (elapsedNowMs - previousElapsed)
            if (kotlin.math.abs(nowMs - expectedWall) > 5 * 60 * 1000L) {
                GuardState.appendEvent(this, LockEventType.CLOCK_JUMP, atMs = nowMs)
            }
        }
        // 06:00 reset boundary: flush the sub-minute remainder against
        // the previous reward day before today's pool is touched.
        // Monotonic (#13 P1-9): only a forward day change triggers it;
        // a clock rolled back keeps the later day key.
        val todayKey = RewardDayKey.of(nowMs)
        val meterDayKey = GuardState.meterDayKey(this)
        val effectiveDayKey =
            if (meterDayKey != null && todayKey < meterDayKey) meterDayKey else todayKey
        if (meterDayKey != null && todayKey > meterDayKey) {
            val pending = GuardState.meterRemainderSec(this)
            val pendingPkg = lastChargedMeterPkg ?: lastMeterPkg ?: pkg ?: ""
            if (!charge || GuardPolicy.isChargeExempt(
                    pendingPkg, GuardState.effectiveAllowedPackages(this),
                )
            ) {
                // Lock off across the 06:00 boundary, or the pending
                // remainder belongs to a charge-exempt (allowed /
                // safety) app: dropped, never charged.
            } else if (pending > 0 && ActiveProfileResolver.resolve(this) != null) {
                UsageMeter.drawDelta(
                    context = this,
                    pkg = pendingPkg,
                    windowStartMs = nowMs - pending * 1000L,
                    windowEndMs = nowMs,
                    seconds = pending,
                    chargeDayKey = meterDayKey,
                )
                // #195: upload the flushed delta immediately.
                FirebaseSync.uploadPendingNow(this)
            }
            GuardState.setMeterRemainderSec(this, 0, todayKey)
            lastChargedMeterPkg = null
            // 06:00 settlement/refill may have created time while the
            // lock was up: reconcile derives the lock from the new
            // remaining time (#1 P0-1).
            LockReconciler.reconcile(this, nowMs)
        }
        // Attribute the interval to the previous foreground package,
        // not the one that just appeared (v0.10.39).
        val chargePkg = lastMeterPkg
        lastMeterPkg = pkg
        if (chargePkg == null || previousElapsed == 0L) return
        if (chargePkg == packageName) {
            meterCarryMs = 0L
            return
        }
        if (com.kimsh5725.studyreward.MainActivity.isResumed &&
            chargePkg !in pipPackages
        ) {
            // Transient window (keyboard/system UI) over our resumed
            // screen: never meter it. Charging it while locked built
            // up a remainder that ate the minutes the quiz then earned.
            // A PiP package is a real video over our screen, not a
            // transient window, so it still meters.
            meterCarryMs = 0L
            return
        }
        val rawElapsedMs = (elapsedNowMs - previousElapsed + meterCarryMs)
            .coerceAtLeast(0L)
        val rawElapsedSec = (rawElapsedMs / 1000).toInt()
        meterCarryMs = rawElapsedMs % 1000
        if (rawElapsedSec <= 0) return
        val maxCatchUp = UsageMeter.config.maxCatchUpSec
        val elapsedSec = if (rawElapsedSec > maxCatchUp) {
            DiagLog.log("meter_gap_clamped", role = "child", count = rawElapsedSec)
            maxCatchUp
        } else {
            rawElapsedSec
        }
        // 앱별 사용시간 (2026-12-27): every foreground interval
        // counts as usage, including lock-allowed apps while locked
        // (free of charge, but still used). Own package returned
        // above; charging below is unchanged.
        AppUsageStore.record(this, chargePkg, elapsedSec.toLong())
        if (!charge) {
            // Lock off: usage record only, no time deduction.
            // Drop any sub-minute remainder so re-enabling the
            // lock never charges the free interval retroactively.
            meterCarryMs = 0L
            lastChargedMeterPkg = null
            if (GuardState.meterRemainderSec(this) != 0) {
                GuardState.setMeterRemainderSec(this, 0, effectiveDayKey)
            }
            return
        }
        // #3 P0-3: metering continues while locked for restricted
        // apps (clamped at 0). Parent-allowed and safety packages
        // are charge-exempt in every state (2027-01-01): allowed
        // means free, not merely reachable while locked. The
        // sub-minute remainder from a preceding restricted app is
        // kept -- it belongs to that app, not to this interval.
        if (GuardPolicy.isChargeExempt(
                chargePkg, GuardState.effectiveAllowedPackages(this),
            )
        ) {
            meterCarryMs = 0L
            return
        }
        val gatedSec = com.kimsh5725.studyreward.domain.ChargeGate
            .chargeableSeconds(elapsedNowMs, elapsedSec)
        if (gatedSec <= 0) return
        // This interval's seconds join the remainder, so this
        // package owns it for the 06:00 settlement.
        lastChargedMeterPkg = chargePkg
        var remainder = GuardState.meterRemainderSec(this) + gatedSec
        while (remainder > 0) {
            // Flush a full 60s delta, or the exact remainder when it
            // reaches the usable total so the lock engages at zero
            // instead of up to a minute late.
            val usable = ActiveProfileResolver.resolve(this)?.let { profile ->
                val snap = UsageMeter.snapshot(this, nowMs)
                snap.wallet.usableRemainingSec(
                    childId = profile.childId,
                    deviceId = profile.deviceId,
                    rewardBalanceMinutes =
                        snap.ledger.balanceMinutes(profile.childId),
                    deviceCommonUsable =
                        UsageMeter.deviceCommonUsable(
                            snap, profile.childId, profile.deviceId,
                        ),
                )
            }
            val flush = remainder >= UsageMeter.config.deltaSec ||
                (usable != null && usable in 1..remainder)
            if (!flush) break
            val chargeSec = minOf(remainder, UsageMeter.config.deltaSec)
            val remaining = UsageMeter.drawDelta(
                context = this,
                pkg = chargePkg,
                windowStartMs = nowMs - chargeSec * 1000L,
                windowEndMs = nowMs,
                seconds = chargeSec,
            )
            if (remaining == null) {
                // Profile unresolved: keep the remainder instead of
                // silently dropping it; fail-closed reconcile locks (#4).
                DiagLog.log("meter_no_profile", role = "child")
                break
            }
            // #195: the deduction must reach the parent screen in
            // near-real time. Before this the delta/SPEND stayed on
            // this device until the child app was next opened or
            // resumed, so the parent home showed stale remaining
            // time while the child kept using apps. Coalesced inside
            // uploadPendingNow for catch-up flushes.
            FirebaseSync.uploadPendingNow(this)
            remainder -= chargeSec
            GuardState.setMeterRemainderSec(this, remainder, effectiveDayKey)
            // Parent screen moves with this charge (2026-12-31),
            // not on the 15-minute heartbeat publish.
            FamilyAuth.pairedDeviceId(this)?.let { pairedId ->
                DeviceAppPolicySync.publishWalletNow(this, pairedId)
            }
            // Charged change: keep home widgets honest (#16 P2-16).
            WidgetUpdater.refreshAll(this)
            val wasLocked = GuardState.isLocked(this)
            val lockedNow = LockReconciler.reconcile(this, nowMs)
            if (lockedNow && !wasLocked) {
                FamilyAuth.pairedDeviceId(this)?.let { pairedId ->
                    DeviceAppPolicySync.publishWalletNow(
                        this, pairedId, force = true,
                    )
                }
            }
            if (lockedNow) {
                GuardState.setMeterRemainderSec(this, 0, effectiveDayKey)
                lastChargedMeterPkg = null
                RemainingTimeNotification.refresh(this)
                if (!wasLocked) {
                    Toast.makeText(
                        this, "오늘 시간을 다 썼어요", Toast.LENGTH_LONG,
                    ).show()
                }
                showLock()
                return
            }
        }
        GuardState.setMeterRemainderSec(this, remainder, effectiveDayKey)
        if (remainder == 0) lastChargedMeterPkg = null
        // Per-second visible deduction in the shade (v0.10.39).
        RemainingTimeNotification.refresh(this)
    }

    /**
     * Enforcement loop while locked (#2 P0-2): the overlay covers any
     * restricted foreground app/launcher immediately, and the lock
     * screen is (re)launched at most once per [LOCK_RETRY_MS] in case
     * the Activity launch is delayed or blocked. Own package and allowed
     * apps release the overlay.
     */
    private fun enforceLock(pkg: String?, now: Long) {
        if (!GuardState.isLocked(this)) {
            lockOverlay.hide()
            return
        }
        // Critical fix (2026-12-28): our own screen is resumed (e.g.
        // mid-quiz at 0 minutes). A transient package on top of it
        // (keyboard/system UI) must never re-show the lock screen.
        if (com.kimsh5725.studyreward.MainActivity.isResumed) {
            lockOverlay.hide()
            return
        }
        if (pkg == null) {
            // Unknown foreground: keep the current overlay state instead
            // of toggling it (flicker).
            return
        }
        if (pkg == packageName) {
            // Own package alone does not mean our screen is up: the
            // accessibility overlay itself reports as ownPkg on some
            // devices, and hiding on that event made the lock flicker
            // (hide -> restricted app visible -> show -> ...). Only
            // release when LockActivity/MainActivity is really resumed.
            if (LockActivity.isResumed ||
                com.kimsh5725.studyreward.MainActivity.isResumed
            ) {
                lockOverlay.hide()
            }
            return
        }
        if (pkg in GuardState.effectiveAllowedPackages(this)) {
            lockOverlay.hide()
            return
        }
        // Transient surface over an allowed app: wait out the
        // short deferral instead of covering 전화·문자 with the
        // overlay. Past the deadline this falls through and
        // locks, so the shade cannot be lived in.
        if (deferTransient(pkg, now)) {
            lockOverlay.hide()
            return
        }
        lockOverlay.show(GuardState.lockReason(this))
        if (now - lastLockShownAtMs >= LOCK_RETRY_MS) {
            lastLockShownAtMs = now
            showLock()
        }
    }

    private fun showLock() {
        // Already on the lock screen: re-launching every 500ms only
        // churns window events (flicker loop fuel).
        if (LockActivity.isResumed) return
        // Never cover our own resumed screen (mid-quiz re-lock bug,
        // 2026-12-28); leaving to another app pauses it and the
        // enforcement loop locks from there.
        if (com.kimsh5725.studyreward.MainActivity.isResumed) return
        runCatching {
            startActivity(
                Intent(this, LockActivity::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                    ),
            )
        }
    }

    /**
     * Pause playback in picture-in-picture windows while locked
     * (2026-12-31 report). A PiP window is drawn by the system
     * above the lock screen and the overlay, and it never becomes
     * [rootInActiveWindow], so enforceLock alone cannot cover it:
     * the video kept playing over "시간을 다 썼어요". The window
     * itself cannot be closed from another app, so playback is
     * paused instead -- a media-pause key for the active session
     * plus a transient audio-focus request, which together pause
     * the common video players. Re-sent on every tick while the
     * PiP window stays up, so tapping play in the PiP controls
     * only buys a second; expanding it to full screen hands it
     * back to enforceLock. Focus is abandoned as soon as the PiP
     * window is gone or the lock lifts.
     */
    private fun pausePictureInPictureIfLocked(
        now: Long,
        pipPackages: List<String> = pictureInPicturePackages(),
    ) {
        if (!GuardState.isLocked(this) || GuardState.lockDisabled(this)) {
            abandonPipAudioFocus()
            pipPausedPackages = emptySet()
            return
        }
        val toPause = GuardPolicy.pictureInPicturePackagesToPause(
            locked = true,
            pipPackages = pipPackages,
            ownPkg = packageName,
            allowedPackages = GuardState.effectiveAllowedPackages(this),
        )
        if (toPause.isEmpty()) {
            abandonPipAudioFocus()
            pipPausedPackages = emptySet()
            return
        }
        if (now - lastPipPauseAtMs < PIP_PAUSE_RETRY_MS) return
        lastPipPauseAtMs = now
        if (toPause != pipPausedPackages) {
            pipPausedPackages = toPause
            DiagLog.log("pip_paused_while_locked", role = "child")
        }
        val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return
        runCatching {
            audio.dispatchMediaKeyEvent(
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE),
            )
            audio.dispatchMediaKeyEvent(
                KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE),
            )
        }
        if (pipAudioFocus == null) {
            // GAIN, not GAIN_TRANSIENT: a transient loss lets some
            // players auto-resume the moment focus is abandoned
            // (2026-12-31 review). We abandon explicitly on unlock.
            val request = AudioFocusRequest.Builder(
                AudioManager.AUDIOFOCUS_GAIN,
            )
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build(),
                )
                .setOnAudioFocusChangeListener { }
                .build()
            if (runCatching { audio.requestAudioFocus(request) }
                    .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED) ==
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            ) {
                pipAudioFocus = request
            }
        }
    }

    private fun abandonPipAudioFocus() {
        val request = pipAudioFocus ?: return
        pipAudioFocus = null
        val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return
        runCatching { audio.abandonAudioFocusRequest(request) }
    }

    companion object {
        private const val GRACE_TOKEN = "guard_grace"
        private const val SCREEN_OFF_RECHECK_MS = 30_000L
        private const val HEARTBEAT_WRITE_MS = 60_000L
        private const val REMOTE_HEARTBEAT_MS = 15 * 60_000L
        private const val LOCK_RETRY_MS = 500L
        private const val PIP_PAUSE_RETRY_MS = 1_500L
        private const val LEDGER_ENSURE_RETRY_MS = 30_000L
        private const val TRANSIENT_DEFER_MS = 2_000L
        private const val LOCKED_LEDGER_FETCH_MS = 60_000L
    }
}
