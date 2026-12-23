package com.kimsh5725.studyreward

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        val layout = screenLayout()
        layout.addView(title("풀고놀이"))
        layout.addView(body("문제를 풀면 보상 시간을 받을 수 있어요."))
        if (questions.isEmpty()) {
            layout.addView(body("문제팩을 불러오지 못했어요. assets 문제팩 JSON을 확인해 주세요."))
        } else {
            layout.addView(body("준비된 문제 ${questions.size}개 중 최대 ${QUESTIONS_PER_RUN}개를 풀어요."))
            layout.addView(button("문제 풀기 시작") { startQuiz() })
        }
        layout.addView(button("부모 모드") { showParent() })
        layout.addView(body("버전 ${AppUpdater.currentVersionName(this)}"))
        layout.addView(button("업데이트 확인") { checkForUpdate(manual = true) })
        setContentView(scroll(layout))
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
        val question = queue[queueIndex]
        selectedChoice = null
        val layout = screenLayout()
        val phaseLabel = if (retryPhase) "다시 풀기" else "문제 풀기"
        layout.addView(body("$phaseLabel ${queueIndex + 1} / ${queue.size}"))
        layout.addView(title(question.prompt))
        layout.addView(button("🔊 문제 읽어주기") { speak(question) })

        val shortInput = EditText(this).apply {
            hint = "답을 입력하세요"
            textSize = 20f
        }
        val unitInputs = mutableListOf<EditText>()
        when (question.kind) {
            QuestionKind.CHOICE -> {
                val choiceButtons = mutableListOf<Button>()
                for (choice in question.choices) {
                    val choiceButton = button("○ $choice") {
                        selectedChoice = choice
                        for (other in choiceButtons) {
                            val label = other.text.toString().substring(2)
                            other.text = if (label == choice) "● $label" else "○ $label"
                        }
                    }
                    choiceButtons.add(choiceButton)
                    layout.addView(choiceButton)
                }
            }
            QuestionKind.SHORT -> layout.addView(shortInput)
            QuestionKind.UNIT_SPLIT -> {
                for (field in question.unitFields) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val input = EditText(this).apply {
                        hint = "0"
                        textSize = 20f
                        inputType = InputType.TYPE_CLASS_NUMBER or
                            InputType.TYPE_NUMBER_FLAG_DECIMAL or
                            InputType.TYPE_NUMBER_FLAG_SIGNED
                        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    }
                    unitInputs.add(input)
                    row.addView(input)
                    row.addView(body(field.label))
                    layout.addView(row)
                }
            }
        }

        val last = queueIndex == queue.size - 1
        layout.addView(button(if (last) "제출" else "다음 문제") {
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
                return@button
            }
            if (QuizSession.needsCarryHint(question, answer)) {
                // Equivalent but un-normalized (e.g. 1시간 90분): hint and
                // let the child fix the form; the attempt is not recorded.
                Toast.makeText(
                    this,
                    "값은 맞는데 단위 환산이 필요해요. 큰 단위로 올려서 다시 써 보세요.",
                    Toast.LENGTH_LONG,
                ).show()
                return@button
            }
            val current = session ?: return@button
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
        })
        setContentView(scroll(layout))
    }

    private fun finishPass() {
        stopSpeaking()
        val current = session ?: return
        if (!retryPhase) {
            val wrong = current.wrongQuestions()
            if (wrong.isNotEmpty()) {
                // Score stays hidden until after the retry decision (DESIGN 9.4).
                val layout = screenLayout()
                layout.addView(title("틀린 문제가 ${wrong.size}개 있어요"))
                layout.addView(body("다시 풀면 그 문제는 절반 점수로 인정돼요."))
                layout.addView(button("다시 풀기") {
                    queue = wrong
                    queueIndex = 0
                    retryPhase = true
                    showQuestion()
                })
                layout.addView(button("바로 결과 보기") { showResult() })
                setContentView(scroll(layout))
                return
            }
        }
        showResult()
    }

    private fun showResult() {
        stopSpeaking()
        val current = session ?: return
        val result = current.result()
        val settings = loadRewardSettings()
        val rewardEligible = current.questions.all { it.isRewardEligible }
        val rewardMinutes = if (rewardEligible) settings.earnedMinutes(result.score) else 0

        val layout = screenLayout()
        layout.addView(title("${result.score}점"))
        layout.addView(
            body(
                "처음에 맞힌 문제 ${result.firstCorrect}개" +
                    if (result.retryCorrect > 0) {
                        ", 다시 풀어 맞힌 문제 ${result.retryCorrect}개 (절반 인정)"
                    } else {
                        ""
                    } +
                    " / 모두 ${result.total}개",
            ),
        )
        layout.addView(title("보상 시간 ${rewardMinutes}분"))
        if (!rewardEligible) {
            layout.addView(body("검수되지 않은 문제가 있어 이번에는 연습 모드예요. 보상 시간은 지급되지 않아요."))
        } else if (rewardMinutes == 0) {
            layout.addView(body("부모 모드에서 보상 규칙을 설정하면 보상 시간이 계산돼요."))
        }
        for ((index, question) in current.questions.withIndex()) {
            layout.addView(body("${index + 1}. ${question.prompt}"))
            layout.addView(body("정답: ${question.answer}"))
            for (step in question.solutionSteps) {
                layout.addView(body("· $step"))
            }
        }
        layout.addView(button("처음으로") { showHome() })
        setContentView(scroll(layout))
    }

    private fun showParent() {
        stopSpeaking()
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val layout = screenLayout()
        layout.addView(title("부모 모드"))
        layout.addView(body("보상 방식은 네 가지 중 하나만 선택해 사용해요. 변경은 다음 채점부터 적용돼요. (PIN 잠금은 다음 단계)"))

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
                tag = mode.name
                isChecked = mode.name == savedMode
            }
            modeGroup.addView(radio)
        }
        layout.addView(modeGroup)

        val minutesPerPoint = labeledInput(layout, "1점당 분 (예: 1)", prefs.getString(KEY_MINUTES_PER_POINT, "") ?: "")
        val thresholdScore = labeledInput(layout, "기준 점수 (예: 70)", prefs.getString(KEY_THRESHOLD_SCORE, "") ?: "")
        val thresholdMinutes = labeledInput(layout, "기준 도달 시 분 (예: 60)", prefs.getString(KEY_THRESHOLD_MINUTES, "") ?: "")
        val scoreBands = labeledInput(layout, "구간 표 (예: 90:60,70:30)", prefs.getString(KEY_SCORE_BANDS, "") ?: "")
        val capMinutes = labeledInput(layout, "1회 최대 분 (비우면 제한 없음)", prefs.getString(KEY_CAP_MINUTES, "") ?: "")

        layout.addView(button("보상 설정 저장") {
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
        })

        layout.addView(title("문항 출처 태그 (부모 전용)"))
        layout.addView(body("아이 화면에는 표시되지 않아요."))
        for (question in questions) {
            layout.addView(
                body(
                    "${question.id} · ${question.source.wireName} · " +
                        "L${question.level} · ${question.unit}" +
                        (question.sourceNote?.let { " · $it" } ?: ""),
                ),
            )
        }
        layout.addView(button("처음으로") { showHome() })
        setContentView(scroll(layout))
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

    private fun screenLayout(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(48, 48, 48, 48)
    }

    private fun scroll(layout: LinearLayout): ScrollView = ScrollView(this).apply {
        addView(layout)
    }

    private fun title(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 26f
        setPadding(0, 24, 0, 16)
    }

    private fun body(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 17f
        setPadding(0, 8, 0, 8)
    }

    private fun button(text: String, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text
        textSize = 18f
        setOnClickListener { onClick() }
    }

    private fun labeledInput(layout: LinearLayout, label: String, value: String): EditText {
        layout.addView(body(label))
        val input = EditText(this).apply {
            setText(value)
            textSize = 17f
        }
        layout.addView(input)
        return input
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
    }
}
