package com.kimsh5725.studyreward

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.kimsh5725.studyreward.data.ProblemPackLoader
import com.kimsh5725.studyreward.domain.ParentRewardSettings
import com.kimsh5725.studyreward.domain.Question
import com.kimsh5725.studyreward.domain.QuestionKind
import com.kimsh5725.studyreward.domain.QuizSession
import com.kimsh5725.studyreward.domain.RewardCalculator
import com.kimsh5725.studyreward.domain.Subject
import com.kimsh5725.studyreward.update.AppUpdater
import java.util.Locale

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
    private var queue: List<Question> = emptyList()
    private var queueIndex = 0
    private var retryPhase = false
    private var selectedChoice: String? = null
    private var onHome = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = COLOR_BG
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        questions = ProblemPackLoader.load(this)
        tts = TextToSpeech(this) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) tts?.language = Locale.KOREAN
        }
        showHome()
        // Silent update check on launch; only speaks up when a newer
        // GitHub Release exists (docs/RELEASE.md).
        checkForUpdate(manual = false)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (onHome) {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        } else {
            showHome()
        }
    }

    private fun checkForUpdate(manual: Boolean) {
        AppUpdater.check(this) { result ->
            when (result) {
                is AppUpdater.CheckResult.Available -> {
                    val info = result.info
                    AlertDialog.Builder(this)
                        .setTitle("새 버전이 있어요")
                        .setMessage(
                            "풀고놀이 ${info.version.versionName} 버전으로 업데이트할 수 있어요. " +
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
                    Toast.makeText(this, "이미 최신 버전이에요.", Toast.LENGTH_SHORT).show()
                }
                is AppUpdater.CheckResult.Failed -> if (manual) {
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }

    // ---------- screens ----------

    private fun showHome() {
        stopSpeaking()
        onHome = true
        val layout = screenLayout()

        layout.addView(mascot(R.drawable.mascot_default, COLOR_PINK_BG, sizeDp = 140))
        layout.addView(text("풀고놀이", 36f, COLOR_INK, bold = true, center = true))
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

        layout.addView(secondaryButton("👨‍👩‍👧  부모 모드") { showParent() }.withBottomMargin(12))
        layout.addView(
            secondaryButton("🔄  업데이트 확인") { checkForUpdate(manual = true) }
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

    private fun startQuiz() {
        val picked = questions.shuffled().take(QUESTIONS_PER_RUN)
        session = QuizSession(picked)
        queue = picked
        queueIndex = 0
        retryPhase = false
        showQuestion()
    }

    private fun showQuestion() {
        stopSpeaking()
        onHome = false
        val question = queue[queueIndex]
        selectedChoice = null
        val layout = screenLayout()

        // Header: phase + position + quit.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val phaseLabel = if (retryPhase) "다시 풀기" else "문제 풀기"
        header.addView(
            text("$phaseLabel  ${queueIndex + 1} / ${queue.size}", 16f, COLOR_MUTED, bold = true)
                .apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                },
        )
        header.addView(
            mascot(R.drawable.mascot_cheer, COLOR_MINT_BG, sizeDp = 54).apply {
                layoutParams = LinearLayout.LayoutParams(dp(54), dp(54)).apply {
                    rightMargin = dp(10)
                }
            },
        )
        header.addView(textButton("그만하기") { confirmQuit() })
        layout.addView(header.withBottomMargin(10))
        layout.addView(progressBar(queueIndex + 1, queue.size).withBottomMargin(20))

        // Prompt card.
        val promptCard = card()
        if (question.unit.isNotBlank()) {
            promptCard.addView(chip(question.unit).withBottomMargin(12))
        }
        promptCard.addView(
            text(question.prompt, 26f, COLOR_INK, bold = true).apply {
                setLineSpacing(0f, 1.3f)
            },
        )
        layout.addView(promptCard)
        layout.addView(
            secondaryButton("🔊  문제 읽어주기") { speak(question) }.withBottomMargin(24),
        )

        // Answer area.
        val shortInput = EditText(this).apply {
            hint = "답을 입력하세요"
            textSize = 24f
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
                for (choice in question.choices) {
                    val choiceView = choiceCard(choice) {
                        selectedChoice = choice
                        for (other in choiceViews) {
                            val label = other.tag as String
                            styleChoice(other, label, selected = label == choice)
                        }
                    }
                    choiceViews.add(choiceView)
                    layout.addView(choiceView.withBottomMargin(12))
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
                        textSize = 28f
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

        val last = queueIndex == queue.size - 1
        val next = primaryButton(if (last) "제출하기" else "다음 문제 ▶") {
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
            if (last) {
                finishPass()
            } else {
                queueIndex++
                showQuestion()
            }
        }
        setContentView(screenWithBottom(layout, next))
    }

    private fun confirmQuit() {
        AlertDialog.Builder(this)
            .setTitle("그만할까요?")
            .setMessage("지금까지 푼 문제는 저장되지 않아요.")
            .setPositiveButton("그만하기") { _, _ -> showHome() }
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
                    queue = wrong
                    queueIndex = 0
                    retryPhase = true
                    showQuestion()
                }
                setContentView(screenWithBottom(layout, retry))
                return
            }
        }
        showResult()
    }

    private fun showResult() {
        stopSpeaking()
        onHome = false
        val current = session ?: return
        val result = current.result()
        val settings = loadRewardSettings()
        val rewardEligible = current.questions.all { it.isRewardEligible }
        val rewardMinutes = if (rewardEligible) settings.earnedMinutes(result.score) else 0

        val layout = screenLayout()
        val encouragement = when {
            result.score >= 90 -> "정말 잘했어요!"
            result.score >= 70 -> "잘했어요!"
            result.score >= 40 -> "조금만 더 힘내요!"
            else -> "다음엔 더 잘할 수 있어요!"
        }
        layout.addView(
            mascot(
                if (result.score >= 70) R.drawable.mascot_happy else R.drawable.mascot_retry,
                COLOR_PINK_BG,
                sizeDp = 132,
            ),
        )
        layout.addView(
            text(encouragement, 24f, COLOR_INK, bold = true, center = true)
                .withBottomMargin(16),
        )

        val scoreCard = card()
        scoreCard.addView(text("${result.score}점", 56f, COLOR_PRIMARY, bold = true, center = true))
        scoreCard.addView(
            text(
                "처음에 맞힌 문제 ${result.firstCorrect}개" +
                    if (result.retryCorrect > 0) {
                        " · 다시 풀어 맞힌 문제 ${result.retryCorrect}개 (절반 인정)"
                    } else {
                        ""
                    } +
                    " / 모두 ${result.total}개",
                16f,
                COLOR_MUTED,
                center = true,
            ),
        )
        layout.addView(scoreCard)

        val rewardCard = card(fill = COLOR_ACCENT_BG, stroke = COLOR_ACCENT_BORDER)
        rewardCard.addView(
            text("⏰ 보상 시간 ${rewardMinutes}분", 26f, COLOR_ACCENT_INK, bold = true, center = true),
        )
        when {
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
        }
        layout.addView(rewardCard)

        layout.addView(sectionLabel("문항별 정답과 풀이"))
        for ((index, question) in current.questions.withIndex()) {
            val first = current.firstAnswer(question.id)
            val retry = current.retryAnswer(question.id)
            val status = when {
                QuizSession.isCorrect(question, first) -> "✅ 처음에 맞혔어요"
                QuizSession.isCorrect(question, retry) -> "🔁 다시 풀어 맞혔어요"
                else -> "❌ 틀렸어요"
            }
            val item = card()
            item.addView(text(status, 15f, COLOR_MUTED, bold = true).withBottomMargin(6))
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

        val home = primaryButton("처음으로") { showHome() }
        setContentView(screenWithBottom(layout, home))
    }

    /** Unit-split answers are stored joined with "|"; show them with labels. */
    private fun formatAnswer(question: Question, answer: String): String {
        if (question.kind != QuestionKind.UNIT_SPLIT || !answer.contains('|')) {
            return answer
        }
        val parts = answer.split('|')
        if (parts.size != question.unitFields.size) return answer
        return question.unitFields.indices.joinToString(" ") { index ->
            "${parts[index].ifBlank { "0" }}${question.unitFields[index].label}"
        }
    }

    private fun showParent() {
        stopSpeaking()
        onHome = false
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val layout = screenLayout()

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            text("부모 모드", 28f, COLOR_INK, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        header.addView(textButton("처음으로") { showHome() })
        layout.addView(header.withBottomMargin(8))
        layout.addView(
            text(
                "보상 방식은 네 가지 중 하나만 선택해 사용해요. " +
                    "변경은 다음 채점부터 적용돼요. (PIN 잠금은 다음 단계)",
                15f,
                COLOR_MUTED,
            ).apply { setLineSpacing(0f, 1.35f) }.withBottomMargin(20),
        )

        layout.addView(sectionLabel("보상 방식"))
        val modeCard = card()
        val modeGroup = RadioGroup(this)
        val modes = listOf(
            RewardCalculator.RewardMode.PER_POINT to "① 점수 비례 시간 (1점당 몇 분)",
            RewardCalculator.RewardMode.THRESHOLD to "② 최소 점수 시간 (기준 이상이면 정해진 시간)",
            RewardCalculator.RewardMode.SCORE_BANDS to "③ 점수 구간별 시간",
            RewardCalculator.RewardMode.MIXED_LONGEST to "④ 혼합 (①②③ 중 가장 긴 시간)",
        )
        val savedMode = prefs.getString(KEY_MODE, RewardCalculator.RewardMode.PER_POINT.name)
        for ((mode, label) in modes) {
            val radio = RadioButton(this).apply {
                text = label
                textSize = 16f
                setTextColor(COLOR_INK)
                tag = mode.name
                isChecked = mode.name == savedMode
                minHeight = dp(52)
                setPadding(dp(8), dp(10), dp(8), dp(10))
            }
            modeGroup.addView(radio)
        }
        modeCard.addView(modeGroup)
        layout.addView(modeCard)

        layout.addView(sectionLabel("보상 값"))
        val valuesCard = card()
        val minutesPerPoint = labeledInput(
            valuesCard,
            "1점당 분 (예: 1)",
            prefs.getString(KEY_MINUTES_PER_POINT, "") ?: "",
        )
        val thresholdScore = labeledInput(
            valuesCard,
            "기준 점수 (예: 70)",
            prefs.getString(KEY_THRESHOLD_SCORE, "") ?: "",
        )
        val thresholdMinutes = labeledInput(
            valuesCard,
            "기준 도달 시 분 (예: 60)",
            prefs.getString(KEY_THRESHOLD_MINUTES, "") ?: "",
        )
        val scoreBands = labeledInput(
            valuesCard,
            "구간 표 (예: 90:60,70:30)",
            prefs.getString(KEY_SCORE_BANDS, "") ?: "",
            numeric = false,
        )
        val capMinutes = labeledInput(
            valuesCard,
            "1회 최대 분 (비우면 제한 없음)",
            prefs.getString(KEY_CAP_MINUTES, "") ?: "",
            last = true,
        )
        layout.addView(valuesCard)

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

        val save = primaryButton("보상 설정 저장") {
            val checkedId = modeGroup.checkedRadioButtonId
            val checked = if (checkedId >= 0) {
                modeGroup.findViewById<RadioButton>(checkedId)?.tag as? String
            } else {
                null
            }
            prefs.edit()
                .putString(KEY_MODE, checked ?: RewardCalculator.RewardMode.PER_POINT.name)
                .putString(KEY_MINUTES_PER_POINT, minutesPerPoint.text.toString().trim())
                .putString(KEY_THRESHOLD_SCORE, thresholdScore.text.toString().trim())
                .putString(KEY_THRESHOLD_MINUTES, thresholdMinutes.text.toString().trim())
                .putString(KEY_SCORE_BANDS, scoreBands.text.toString().trim())
                .putString(KEY_CAP_MINUTES, capMinutes.text.toString().trim())
                .apply()
            Toast.makeText(this, "저장했어요. 다음 채점부터 적용돼요.", Toast.LENGTH_SHORT).show()
        }
        setContentView(screenWithBottom(layout, save))
    }

    // ---------- reward settings ----------

    private fun loadRewardSettings(): ParentRewardSettings {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val mode = try {
            RewardCalculator.RewardMode.valueOf(
                prefs.getString(KEY_MODE, RewardCalculator.RewardMode.PER_POINT.name)
                    ?: RewardCalculator.RewardMode.PER_POINT.name,
            )
        } catch (e: IllegalArgumentException) {
            RewardCalculator.RewardMode.PER_POINT
        }
        val bands = (prefs.getString(KEY_SCORE_BANDS, "") ?: "")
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
            minutesPerPoint = prefs.getString(KEY_MINUTES_PER_POINT, "")
                ?.toDoubleOrNull()?.takeIf { it >= 0 },
            thresholdScore = prefs.getString(KEY_THRESHOLD_SCORE, "")
                ?.toIntOrNull()?.takeIf { it >= 0 },
            thresholdMinutes = prefs.getString(KEY_THRESHOLD_MINUTES, "")
                ?.toIntOrNull()?.takeIf { it >= 0 },
            scoreBands = bands,
            capMinutesPerAttempt = prefs.getString(KEY_CAP_MINUTES, "")
                ?.toIntOrNull()?.takeIf { it >= 0 },
        )
    }

    // ---------- TTS ----------

    private fun speak(question: Question) {
        val engine = tts
        if (engine == null || !ttsReady) {
            Toast.makeText(this, "음성 읽기를 준비 중이에요. 잠시 후 다시 눌러 주세요.", Toast.LENGTH_SHORT).show()
            return
        }
        engine.language = if (question.subject == Subject.ENGLISH) Locale.US else Locale.KOREAN
        val spoken = buildString {
            append(question.prompt.replace("×", " 곱하기 ").replace("÷", " 나누기 "))
            if (question.choices.isNotEmpty()) {
                append(". 보기: ")
                append(question.choices.joinToString(", "))
            }
        }
        engine.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "question-${question.id}")
    }

    private fun stopSpeaking() {
        tts?.stop()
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

    private fun View.withBottomMargin(marginDp: Int): View {
        val params = (layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(-1, -2)
        params.bottomMargin = dp(marginDp)
        layoutParams = params
        return this
    }

    private fun screenLayout(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(24), dp(20), dp(24))
    }

    /** Scrollable content with the main action pinned at the bottom. */
    private fun screenWithBottom(content: LinearLayout, bottom: View?): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BG)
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
                setPadding(dp(20), dp(10), dp(20), dp(18))
                setBackgroundColor(COLOR_BG)
                addView(bottom)
            }
            root.addView(bar)
        }
        return root
    }

    private fun card(fill: Int = COLOR_CARD, stroke: Int = COLOR_BORDER): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(fill, stroke, 24)
            elevation = dp(2).toFloat()
            setPadding(dp(20), dp(18), dp(20), dp(18))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(16)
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
        text(value, 16f, COLOR_MUTED, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(10)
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
                text(label, 16f, COLOR_MUTED).apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                },
            )
            addView(text(value, 16f, COLOR_INK, bold = true))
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

    private fun primaryButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 20f
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            background = ripple(COLOR_PRIMARY, COLOR_PRIMARY_DARK, 999)
            minHeight = dp(64)
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(-1, dp(64))
            setOnClickListener { onClick() }
        }

    private fun secondaryButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 17f
            isAllCaps = false
            setTextColor(COLOR_PRIMARY)
            setTypeface(typeface, Typeface.BOLD)
            background = ripple(COLOR_CARD, COLOR_BORDER, 999)
            minHeight = dp(56)
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(-1, dp(56))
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
            setPadding(dp(18), dp(16), dp(18), dp(16))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            styleChoice(this, choice, selected = false)
            setOnClickListener { onClick() }
        }

    private fun styleChoice(view: TextView, choice: String, selected: Boolean) {
        view.text = if (selected) "●  $choice" else "○  $choice"
        view.setTextColor(if (selected) COLOR_PRIMARY else COLOR_INK)
        view.setTypeface(view.typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
        view.background = if (selected) {
            rounded(COLOR_SELECTED_BG, COLOR_PRIMARY, 20, strokeDp = 2)
        } else {
            rounded(COLOR_CARD, COLOR_BORDER, 20, strokeDp = 2)
        }
    }

    private fun labeledInput(
        parent: LinearLayout,
        label: String,
        value: String,
        numeric: Boolean = true,
        last: Boolean = false,
    ): EditText {
        parent.addView(text(label, 15f, COLOR_MUTED, bold = true).withBottomMargin(6))
        val input = EditText(this).apply {
            setText(value)
            textSize = 18f
            setTextColor(COLOR_INK)
            background = rounded(COLOR_BG, COLOR_BORDER, 12)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            if (numeric) {
                inputType = InputType.TYPE_CLASS_NUMBER or
                    InputType.TYPE_NUMBER_FLAG_DECIMAL
            }
        }
        parent.addView(input.withBottomMargin(if (last) 0 else 16))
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
                    setOnClickListener {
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
        private const val QUESTIONS_PER_RUN = 10
        private const val PREFS = "parent_settings"
        private const val KEY_MODE = "reward_mode"
        private const val KEY_MINUTES_PER_POINT = "minutes_per_point"
        private const val KEY_THRESHOLD_SCORE = "threshold_score"
        private const val KEY_THRESHOLD_MINUTES = "threshold_minutes"
        private const val KEY_SCORE_BANDS = "score_bands"
        private const val KEY_CAP_MINUTES = "cap_minutes_per_attempt"

        private val COLOR_BG = Color.parseColor("#FFF8F0")
        private val COLOR_CARD = Color.WHITE
        private val COLOR_INK = Color.parseColor("#1F2937")
        private val COLOR_MUTED = Color.parseColor("#6B7280")
        private val COLOR_BORDER = Color.parseColor("#F3E2D3")
        private val COLOR_PRIMARY = Color.parseColor("#FF7A59")
        private val COLOR_PRIMARY_DARK = Color.parseColor("#E85D3D")
        private val COLOR_MINT = Color.parseColor("#2FBFA5")
        private val COLOR_MINT_BG = Color.parseColor("#E6F7F3")
        private val COLOR_PINK_BG = Color.parseColor("#FFE9EC")
        private val COLOR_SELECTED_BG = Color.parseColor("#FFF0E8")
        private val COLOR_TRACK = Color.parseColor("#FFE3D3")
        private val COLOR_RIPPLE = Color.parseColor("#33FF7A59")
        private val COLOR_SUCCESS = Color.parseColor("#15803D")
        private val COLOR_DANGER = Color.parseColor("#DC2626")
        private val COLOR_ACCENT_BG = Color.parseColor("#FFFBEB")
        private val COLOR_ACCENT_BORDER = Color.parseColor("#FDE68A")
        private val COLOR_ACCENT_INK = Color.parseColor("#92400E")
    }
}
