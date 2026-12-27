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
import com.kimsh5725.studyreward.guard.LockReconciler
import com.kimsh5725.studyreward.widget.WidgetUpdater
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
    return LessonCatalog.withIndexJson(json)
}

internal fun MainActivity.lessonAssetExists(assetPath: String): Boolean = try {
    assets.open(assetPath).close()
    true
} catch (e: Exception) {
    false
}

/**
 * 공부하기 탭: 초2 2학기 6단원을 펼치면 단원별 레슨 3개가 보인다.
 * 앞 레슨(전체 순서, 단원 경계 포함)을 완료해야 다음이 열리고,
 * 완료한 레슨은 완료 표시와 함께 다시 볼 수 있다. 파일이 아직
 * 없는 레슨은 준비 중으로 표시하고 실행할 수 없다.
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
        val current = allLessons.firstOrNull {
            it.id !in completed &&
                LessonCatalog.isUnlocked(it, completed)
        } ?: allLessons.first()
        expandedStudyUnits.clear()
        expandedStudyUnits.add(current.unit)
    }
    val layout = screenLayout()
    layout.addView(subHeader("공부하기"))
    layout.addView(
        text(
            "2학년 2학기 수학 · 완료 ${completed.size}/${allLessons.size}편\n" +
                "앞 레슨을 끝까지 보면 다음 레슨이 열려요. " +
                "중간에 나가면 보상이 없어요.",
            15f, MainActivity.COLOR_MUTED,
        ).apply { setLineSpacing(0f, 1.35f) }.withBottomMargin(12),
    )
    for (unit in units) {
        val doneInUnit = unit.lessons.count { it.id in completed }
        val expanded = unit.number in expandedStudyUnits
        val unitCard = card()
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription =
                "${unit.number}단원 ${unit.title} " +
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
                "${unit.number}단원 · ${unit.title}",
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
            "${lesson.unit}단원 · ${lesson.title}",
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
        addJavascriptInterface(LessonBridge(this), "DapulgoBridge")
    }
    lessonWebView = webView
    root.addView(webView)
    setContentView(root)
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
 * 레슨 완료 처리. 실행 중인 레슨과 ID가 다르면 무시한다. 보상은
 * 기존 문제 보상 설정의 100점 기준(상한 포함)으로 계산하고,
 * 원장 항목(lesson-{childId}-{lessonId})이 멱등 키라 최초
 * 완료 때만 지급된다. 다시 보기는 기록도 보상도 늘지 않는다.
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
    val computed = loadRewardSettings(child.id).breakdown(
        score = 100,
        alreadyEarnedTodayMinutes =
            ledgerBefore.creditedOn(child.id, todayKey()),
        firstCorrect = 1,
        totalQuestions = 1,
    ).totalMinutes
    val outcome = ledgerBefore.credit(
        sessionId = LessonCatalog.completionEntryId(child.id, lesson.id),
        childId = child.id,
        computedMinutes = computed,
        score = 100,
        totalQuestions = 1,
        firstCorrect = 1,
        retryCorrect = 0,
        practice = false,
        createdAtMs = System.currentTimeMillis(),
        dayKey = todayKey(),
    )
    if (outcome is RewardLedger.CreditResult.Credited) {
        saveRewardLedger(outcome.ledger)
        WidgetUpdater.refreshAll(this)
        LockReconciler.reconcile(this)
        lastAutoSyncMs = 0L
        autoSyncNow("lesson")
        val minutes = outcome.entry.creditedMinutes
        Toast.makeText(
            this,
            if (minutes > 0) {
                "레슨 완료! 보상 +${minutes}분을 받았어요."
            } else {
                "레슨 완료! 잘했어요."
            },
            Toast.LENGTH_LONG,
        ).show()
    } else {
        Toast.makeText(
            this,
            "다시 보기 완료! 보상은 처음 한 번만 받아요.",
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
internal inner class LessonBridge(private val activity: MainActivity)
    @JavascriptInterface
    fun speak(text: String?) {
        val spoken = text?.trim()?.take(500).orEmpty()
        if (spoken.isEmpty()) return
        activity.runOnUiThread {
            val engine = activity.tts
            if (engine == null || !activity.ttsReady) return@runOnUiThread
            activity.tuneTts(Locale.KOREA)
            engine.speak(
                spoken, TextToSpeech.QUEUE_FLUSH, null, "lesson",
            )
        }
    }

    @JavascriptInterface
    fun stopSpeak() {
        activity.runOnUiThread { activity.stopSpeaking() }
    }

    @JavascriptInterface
    fun onLessonComplete(lessonId: String?) {
        activity.runOnUiThread { activity.handleLessonComplete(lessonId) }
    }
}
