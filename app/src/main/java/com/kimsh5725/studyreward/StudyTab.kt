package com.kimsh5725.studyreward

import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.Toast
import android.speech.tts.TextToSpeech
import com.kimsh5725.studyreward.domain.LessonCatalog
import com.kimsh5725.studyreward.domain.RewardLedger
import com.kimsh5725.studyreward.domain.Screen
import com.kimsh5725.studyreward.domain.StudyRecord
import com.kimsh5725.studyreward.guard.LockReconciler
import com.kimsh5725.studyreward.widget.WidgetUpdater
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 공부하기 탭·레슨 플레이어 (2026-12-27). MainActivity가 MCP 푸시
 * 파일 크기 제한(512KB)에 닿아, 화면 코드는 MainActivityViews와
 * 같은 확장 함수 방식으로 분리했다.
 */

// ---------- 공부하기 탭 (레슨, 2026-12-27) ----------

/** index.json이 있으면 겹치고, 자산에 파일이 있는 레슨만 실행 가능. */
internal fun MainActivity.loadLessonUnits(): List<LessonCatalog.Unit> {
    val json = try {
        assets.open("lessons/index.json").bufferedReader()
            .use { it.readText() }
    } catch (e: Exception) {
        null
    }
    val englishJson = try {
        assets.open("lessons/index-eng-g2.json")
            .bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        null
    }
    return LessonCatalog.withIndexJson(json) +
        LessonCatalog.withEnglishIndexJson(englishJson)
}

internal fun MainActivity.lessonAssetExists(assetPath: String): Boolean = try {
    assets.open(assetPath).close()
    true
} catch (e: Exception) {
    false
}

/**
 * 공부하기 상단 과목 탭 선택 (2026-12-30 사용자 지시: 수학·영어
 * 탭을 상단에 나눠 달라). 단원 펼침 상태(expandedStudyUnits)와
 * 같은 수명으로, 화면을 다시 그려도 고른 과목이 유지된다.
 * 자녀별로 따로 기억하고, 처음 열 때 지금 풀 차례인 레슨의
 * 과목으로 정한다.
 */
private val selectedStudySubjectByChild =
    mutableMapOf<String, LessonCatalog.Subject>()

/** 단원 표시 이름: 영어는 내부 번호(101~) 대신 영어 1단원처럼 쓴다. */
private fun studyUnitLabel(
    subject: LessonCatalog.Subject,
    number: Int,
): String = if (subject == LessonCatalog.Subject.ENGLISH) {
    "영어 ${number - 100}단원"
} else {
    "${number}단원"
}

/**
 * 공부하기 탭: 상단 수학/영어 탭으로 과목을 나누고, 고른 과목의
 * 단원만 보인다. 단원을 펼치면 레슨이 보이고, 앞 레슨(과목별
 * 순서, 단원 경계 포함)을 완료해야 다음이 열린다. 완료한 레슨은
 * 완료 표시와 함께 다시 볼 수 있다. 파일이 아직 없는 레슨은
 * 준비 중으로 표시하고 실행할 수 없다.
 */
internal fun MainActivity.showStudyTab() {
    backStack.clear()
    navTab = "learn"
    screen = Screen.CHILD_STUDY
    stopSpeaking(); onHome = false
    val child = activeChild()
    val units = loadLessonUnits()
    val allLessons = units.flatMap { it.lessons }
    val completed = LessonCatalog.completedLessonIds(
        loadRewardLedger(), child.id,
    )
    if (!studyUnitsTouched) {
        // 처음 열면 지금 풀 차례인 레슨이 있는 단원을 펼쳐 둔다.
        val recommended = LessonCatalog.recommendedOrder()
            .filter { rec -> allLessons.any { it.id == rec.id } }
        val current = recommended.firstOrNull {
            it.id !in completed &&
                LessonCatalog.isUnlocked(it, completed)
        } ?: allLessons.first()
        expandedStudyUnits.clear()
        expandedStudyUnits.add(current.unit)
        if (selectedStudySubjectByChild[child.id] == null) {
            selectedStudySubjectByChild[child.id] =
                units.firstOrNull {
                    it.number == current.unit
                }?.subject ?: LessonCatalog.Subject.MATH
        }
    }
    val subjects = listOf(
        LessonCatalog.Subject.MATH,
        LessonCatalog.Subject.ENGLISH,
    )
    val selectedSubject = selectedStudySubjectByChild[child.id]
        ?.takeIf { subject -> units.any { it.subject == subject } }
        ?: subjects.firstOrNull { subject ->
            units.any { it.subject == subject }
        }
        ?: LessonCatalog.Subject.MATH
    selectedStudySubjectByChild[child.id] = selectedSubject
    val visibleUnits = units.filter { it.subject == selectedSubject }
    val visibleLessons = visibleUnits.flatMap { it.lessons }
    val visibleDone = visibleLessons.count { it.id in completed }
    val layout = screenLayout()
    layout.addView(subHeader("공부하기"))
    // 상단 과목 탭: 수학/영어를 나눠 한 과목 단원만 보여 준다.
    // 탭 이름에 과목별 완료 편수를 함께 적어 진도가 한눈에 보인다.
    val subjectTabRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    for ((index, subject) in subjects.withIndex()) {
        if (index > 0) {
            subjectTabRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(8), 1)
            })
        }
        val subjectLessons = units
            .filter { it.subject == subject }
            .flatMap { it.lessons }
        val subjectDone = subjectLessons.count { it.id in completed }
        val subjectName = when (subject) {
            LessonCatalog.Subject.MATH -> "수학"
            LessonCatalog.Subject.ENGLISH -> "영어"
        }
        val isSelected = subject == selectedSubject
        val tabButton = secondaryButton(
            "$subjectName $subjectDone/${subjectLessons.size}",
        ) {
            if (!navDebounced() && !isSelected) {
                selectedStudySubjectByChild[child.id] = subject
                // 고른 과목에 펼쳐진 단원이 없으면 지금 풀 차례인
                // 단원(없으면 첫 단원)을 펼쳐 둔다.
                val subjectUnits = units.filter {
                    it.subject == subject
                }
                if (subjectUnits.none {
                        it.number in expandedStudyUnits
                    }
                ) {
                    val nextUnit = subjectUnits.firstOrNull { unit ->
                        unit.lessons.any { lesson ->
                            lesson.id !in completed &&
                                LessonCatalog.isUnlocked(
                                    lesson, completed,
                                )
                        }
                    } ?: subjectUnits.firstOrNull()
                    if (nextUnit != null) {
                        expandedStudyUnits.add(nextUnit.number)
                    }
                }
                showStudyTab()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            textSize = 16f
            contentDescription = "$subjectName 탭" +
                if (isSelected) " (선택됨)" else ""
            setTextColor(
                if (isSelected) {
                    MainActivity.COLOR_ON_PRIMARY
                } else {
                    MainActivity.COLOR_PRIMARY_DARK
                },
            )
            background = ripple(
                if (isSelected) {
                    MainActivity.COLOR_PRIMARY
                } else {
                    MainActivity.COLOR_SELECTED_BG
                },
                null, 14,
            )
        }
        subjectTabRow.addView(tabButton)
    }
    layout.addView(subjectTabRow.withBottomMargin(12))
    layout.addView(
        text(
            "${selectedSubject.label} · 완료 " +
                "$visibleDone/${visibleLessons.size}편\n" +
                "앞 레슨을 끝까지 보면 다음 레슨이 열려요. " +
                "중간에 나가면 보상이 없어요.",
            15f, MainActivity.COLOR_MUTED,
        ).apply { setLineSpacing(0f, 1.35f) }.withBottomMargin(12),
    )
    for (unit in visibleUnits) {
        val doneInUnit = unit.lessons.count { it.id in completed }
        val expanded = unit.number in expandedStudyUnits
        val unitCard = card()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription =
                "${studyUnitLabel(unit.subject, unit.number)} " +
                    "${unit.title} " +
                    if (expanded) "접기" else "펼치기"
            setOnClickListener {
                if (navDebounced()) return@setOnClickListener
                studyUnitsTouched = true
                if (expanded) {
                    expandedStudyUnits.remove(unit.number)
                } else {
                    expandedStudyUnits.add(unit.number)
                }
                showStudyTab()
            }
        }
        header.addView(
            text(
                "${if (unit.subject ==
                    LessonCatalog.Subject.ENGLISH
                ) {
                    unit.number - 100
                } else {
                    unit.number
                }}단원 · ${unit.title}",
                18f, MainActivity.COLOR_INK, bold = true,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        header.addView(
            text(
                "완료 $doneInUnit/${unit.lessons.size}  " +
                    if (expanded) "▾" else "▸",
                15f, MainActivity.COLOR_MUTED, bold = true,
            ),
        )
        unitCard.addView(header)
        if (expanded) {
            for (lesson in unit.lessons) {
                unitCard.addView(
                    lessonRow(lesson, completed),
                )
            }
        }
        layout.addView(unitCard)
    }
    pendingSwipeKey = "child-learn"
    setContentView(screenWithBottom(layout, null))
}

/** 레슨 한 줄: 완료/열림/잠김/준비 중 상태와 실행 버튼. */
internal fun MainActivity.lessonRow(
    lesson: LessonCatalog.Lesson,
    completed: Set<String>,
): LinearLayout {
    val done = lesson.id in completed
    val unlocked = LessonCatalog.isUnlocked(lesson, completed)
    val ready = lessonAssetExists(lesson.assetPath)
    val status = when {
        done -> "완료했어요"
        !ready -> "준비 중이에요"
        !unlocked -> "앞 레슨을 먼저 끝내요"
        else -> "볼 수 있어요"
    }
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(10), 0, 0)
    }
    val labels = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }
    labels.addView(
        text(
            lesson.title, 16f,
            if (unlocked || done) MainActivity.COLOR_INK else MainActivity.COLOR_MUTED,
            bold = true,
        ),
    )
    labels.addView(
        text(
            status, 14f,
            if (done) MainActivity.COLOR_SUCCESS else MainActivity.COLOR_MUTED,
        ),
    )
    row.addView(labels)
    if (ready && unlocked) {
        row.addView(
            compactButton(
                if (done) "다시 보기" else "시작하기", heightDp = 44,
            ) {
                if (!navDebounced()) showLessonPlayer(lesson)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(96), dp(44))
            },
        )
    }
    return row
}

/**
 * 레슨 플레이어: 단일 HTML을 WebView로 실행한다. 완료는 브리지
 * onLessonComplete 신호를 받았을 때만 기록되며, 중간에 나가면
 * 완료도 보상도 없다.
 */
internal fun MainActivity.showLessonPlayer(lesson: LessonCatalog.Lesson) {
    screen = Screen.CHILD_LESSON
    navTab = "learn"
    stopSpeaking(); onHome = false
    currentLessonId = lesson.id
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(MainActivity.COLOR_BG)
    }
    val topBar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(8), dp(12), dp(8))
    }
    topBar.addView(
        compactButton("나가기", heightDp = 44) {
            confirmLeaveLesson()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(44))
        },
    )
    topBar.addView(
        text(
            "${studyUnitLabel(lesson.subject, lesson.unit)} · " +
                lesson.title,
            16f, MainActivity.COLOR_INK, bold = true, center = true,
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            maxLines = 1
        },
    )
    topBar.addView(View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(84), dp(44))
    })
    root.addView(topBar)
    val webView = WebView(this).apply {
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        // 레슨은 앱 자산 안에서만 돈다. 외부 주소 이동은 막는다.
        @Suppress("DEPRECATION")
        settings.allowFileAccessFromFileURLs = false
        @Suppress("DEPRECATION")
        settings.allowUniversalAccessFromFileURLs = false
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val url = request?.url?.toString().orEmpty()
                return !url.startsWith("file:///android_asset/")
            }
        }
        addJavascriptInterface(LessonBridge(this@showLessonPlayer), "DapulgoBridge")
    }
    lessonWebView = webView
    root.addView(webView)
    setContentView(root)
    // AI 음성 대사를 미리 받아 첫 대사부터 끊기지 않게 한다.
    LessonVoice.prefetch(this, lesson.id)
    webView.loadUrl("file:///android_asset/${lesson.assetPath}")
}

/** 중간 이탈 확인: 나가면 완료·보상 없이 목록으로 돌아간다. */
internal fun MainActivity.confirmLeaveLesson() {
    if (screen != Screen.CHILD_LESSON) {
        showStudyTab()
        return
    }
    AlertDialog.Builder(this, R.style.DapulgoDialog)
        .setTitle("그만 볼까요?")
        .setMessage("끝까지 보지 않고 나가면 완료도 보상도 없어요.")
        .setPositiveButton("나가기") { _, _ ->
            closeLessonPlayer()
            showStudyTab()
        }
        .setNegativeButton("계속 보기", null)
        .show()
}

internal fun MainActivity.closeLessonPlayer() {
    currentLessonId = null
    LessonVoice.stop()
    stopSpeaking()
    lessonWebView?.let { webView ->
        webView.stopLoading()
        webView.removeJavascriptInterface("DapulgoBridge")
        (webView.parent as? android.view.ViewGroup)
            ?.removeView(webView)
        webView.destroy()
    }
    lessonWebView = null
}

/**
 * 레슨 완료 처리. 실행 중인 레슨과 ID가 다르고, 순차 잠금이 풀리지
 * 않았으면 무시한다. 보상은 부모 보상설정의 공부 완료 보상(시간·
 * 용돈)을 따르고, 원장 항목(lesson-{childId}-{lessonId})이 멱등
 * 키라 최초 완료 때만 지급된다. 용돈은 공부 기록에 함께 남겨
 * 잔액·동기화에 반영한다. 다시 보기는 기록도 보상도 늘지 않는다.
 * 부모 미리보기에서는 아무것도 남기지 않는다.
 */
internal fun MainActivity.handleLessonComplete(rawLessonId: String?) {
    val lessonId = LessonCatalog.normalizeLessonId(rawLessonId)
        ?: return
    if (screen != Screen.CHILD_LESSON) return
    if (lessonId != currentLessonId) return
    val lesson = LessonCatalog.lesson(lessonId) ?: return
    // 중복 신호 방지: 먼저 닫고 처리한다.
    closeLessonPlayer()
    if (previewChildId != null) {
        showStudyTab()
        return
    }
    val child = activeChild()
    val ledgerBefore = loadRewardLedger()
    val completedBefore = LessonCatalog.completedLessonIds(
        ledgerBefore, child.id,
    )
    if (!LessonCatalog.isUnlocked(lesson, completedBefore)) {
        showStudyTab()
        return
    }
    val bonus = loadStudyBonusSettings(child.id)
    val allowanceEnabled = loadAllowanceSettings(child.id).enabled
    // A completion recorded while the reward was 0 minutes must not
    // consume the one-time reward (2026-12-28 제보): once the parent
    // sets a reward, finishing the same lesson again pays it via a
    // "-reward" entry. Already-paid lessons stay one-time.
    val entryId = LessonCatalog.completionEntryId(child.id, lesson.id)
    val rewardEntryId = "$entryId-reward"
    val existing = ledgerBefore.entries.firstOrNull {
        it.sessionId == entryId
    }
    val alreadyRewarded =
        (existing?.creditedMinutes ?: 0) > 0 ||
            ledgerBefore.entries.any { it.sessionId == rewardEntryId } ||
            loadStudyHistory().records.any {
                (it.sessionId == entryId ||
                    it.sessionId == rewardEntryId) &&
                    it.allowanceWon > 0
            }
    val reward = bonus.completionReward(
        firstCompletion = !alreadyRewarded &&
            (lesson.id !in completedBefore || existing != null),
        allowanceEnabled = allowanceEnabled,
    )
    val outcome = ledgerBefore.credit(
        sessionId = if (existing != null &&
            (reward.minutes > 0 || reward.won > 0)
        ) {
            rewardEntryId
        } else {
            entryId
        },
        childId = child.id,
        computedMinutes = reward.minutes,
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
        if (reward.won > 0) {
            saveStudyHistory(
                loadStudyHistory().add(
                    StudyRecord(
                        sessionId = outcome.entry.sessionId,
                        childId = child.id,
                        dayKey = todayKey(),
                        createdAtMs = System.currentTimeMillis(),
                        score = 0,
                        totalQuestions = 0,
                        firstCorrect = 0,
                        retryCorrect = 0,
                        creditedMinutes = outcome.entry.creditedMinutes,
                        allowanceWon = reward.won,
                        perfectBonusMinutes = 0,
                        perfectBonusWon = 0,
                        wrongQuestionIds = emptyList(),
                        firstAnswers = emptyMap(),
                        retryAnswers = emptyMap(),
                    ),
                ),
            )
        }
        WidgetUpdater.refreshAll(this)
        LockReconciler.reconcile(this)
        lastAutoSyncMs = 0L
        autoSyncNow("lesson")
        val minutes = outcome.entry.creditedMinutes
        val parts = mutableListOf<String>()
        if (minutes > 0) parts += "보상 +${minutes}분"
        if (reward.won > 0) parts += "용돈 +${"%,d".format(reward.won)}원"
        Toast.makeText(
            this,
            if (parts.isEmpty()) {
                "레슨 완료! 공부 완료 보상이 0분으로 설정돼 있어 " +
                    "시간은 추가되지 않았어요."
            } else {
                "레슨 완료! " + parts.joinToString(" · ") + " 받았어요."
            },
            Toast.LENGTH_LONG,
        ).show()
    } else {
        Toast.makeText(
            this,
            if (reward.minutes <= 0 && reward.won <= 0 &&
                !alreadyRewarded
            ) {
                "레슨 완료! 공부 완료 보상이 0분으로 설정돼 있어 " +
                    "시간은 추가되지 않았어요. 보상 시간을 정한 뒤 " +
                    "다시 마치면 그때 받아요."
            } else {
                "다시 보기 완료! 보상은 처음 한 번만 받아요."
            },
            Toast.LENGTH_LONG,
        ).show()
    }
    showStudyTab()
}

/**
 * 레슨 HTML ↔ 앱 브리지 (2026-12-27 피클과 확정):
 * window.DapulgoBridge.speak(text) / stopSpeak() /
 * onLessonComplete(lessonId).
 */
internal class LessonBridge(private val activity: MainActivity) {
    @JavascriptInterface
    fun speak(text: String?) {
        val raw = text.orEmpty()
        val spoken = raw.trim().take(500)
        if (spoken.isEmpty()) return
        // AI 음성(manifest 키)이 있으면 그걸 재생하고, 없거나
        // 실패하면 기존 기기 TTS로 읽는다 (2026-12-28).
        // 키는 자르기 전 원문 대사 기준이라 raw를 넘긴다.
        LessonVoice.speak(
            activity,
            raw,
            voice = LessonVoice.voiceForText(raw),
        ) {
            // @JavascriptInterface 스레드에서 불리므로 TTS 호출은
            // UI 스레드로 넘긴다. 한글 없는 영문 구간(영어 레슨의
            // 어휘·예문)은 미국 영어 음성으로 읽어야 발음이 산다
            // (2026-12-30 상훈 요청). 미국 영어 음성이 없으면
            // tuneTts가 영어 음성 중 가장 좋은 것으로 폴백한다.
            activity.runOnUiThread {
                val engine = activity.tts
                if (engine != null && activity.ttsReady) {
                    val hasHangul = spoken.any {
                        it in '가'..'힣' || it in 'ㄱ'..'ㆎ'
                    }
                    activity.tuneTts(
                        if (hasHangul) Locale.KOREA else Locale.US,
                    )
                    engine.speak(
                        spoken, TextToSpeech.QUEUE_FLUSH, null, "lesson",
                    )
                }
            }
        }
    }

    @JavascriptInterface
    fun stopSpeak() {
        activity.runOnUiThread {
            LessonVoice.stop()
            activity.stopSpeaking()
        }
    }

    @JavascriptInterface
    fun onLessonComplete(lessonId: String?) {
        activity.runOnUiThread { activity.handleLessonComplete(lessonId) }
    }
}

/**
 * 자녀 홈 "오늘의 공부" 카드 (v0.10.5): 풀기 전 기대 보상 범위,
 * 오늘 이력, 틀린 문제 보기. 기록은 로컬 저장이라 재시작 후에도
 * 남는다. 부모 미리보기에서는 버튼 없이 보기만 한다.     */
internal fun MainActivity.todayStudyCard(childId: String, ledger: RewardLedger): LinearLayout {
    val card = homeCard()
    val history = loadStudyHistory()
    val today = history.today(childId, todayKey()).filter { it.totalQuestions > 0 }
    card.addView(
        text("오늘의 공부", 19f, MainActivity.COLOR_INK, bold = true)
            .withBottomMargin(10),
    )

    // 연초록 요약 배너 1장 (확정 시안): 기대 보상 + 만점 스페셜/
    // 용돈 잔액을 중복 없이 최대 2줄로.
    val settings = loadRewardSettings(childId)
    val studyBonus = loadStudyBonusSettings(childId)
    val earnedToday = ledger.creditedOn(childId, todayKey())
    val (minMin, maxMin) = settings.expectedRangeMinutes(earnedToday, studyBonus.problemMinutes)
    val banner = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(MainActivity.COLOR_MINT_BG, null, 16)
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
            17f, MainActivity.COLOR_MINT, bold = true,
        ).apply { maxLines = 1 },
    )
    val subParts = mutableListOf<String>()
    if (settings.perfectBonusEnabled && settings.perfectBonusMinutes > 0) {
        subParts += "만점 스페셜 +${settings.perfectBonusMinutes}분"
    }
    if (studyBonus.problemMinutes > 0) subParts += "공부 문제 보너스 +${studyBonus.problemMinutes}분"
    if (studyBonus.completionMinutes > 0) subParts += "공부 완료 보상 +${studyBonus.completionMinutes}분"
    val allowance = loadAllowanceSettings(childId)
    if (allowance.enabled) {
        val balance = history.allowanceBalanceWon(childId)
        if (balance > 0) subParts += "용돈 잔액 ${"%,d".format(balance)}원"
    }
    if (subParts.isNotEmpty()) {
        banner.addView(
            text(subParts.joinToString(" · "), 13f, MainActivity.COLOR_MUTED)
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
                setBackgroundColor(MainActivity.COLOR_BORDER)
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
                    14f, MainActivity.COLOR_MUTED,
                ).apply { maxLines = 1 }.withBottomMargin(4),
            )
        }
    }
    return card
}