package com.kimsh5725.studyreward

import android.widget.EditText
import android.widget.LinearLayout

/**
 * 부모 보상설정의 공부 보너스 섹션 (2026-12-27 상훈 지시).
 * 시간 보상·용돈 보상 양쪽에 같은 모양으로 붙고, ① 공부 완료
 * 보상과 ② 공부 문제 보상을 각각 정한다. MainActivity가 푸시
 * 파일 크기 제한에 닿아 확장 함수로 분리했다.
 */
internal fun MainActivity.addStudyBonusSection(
    box: LinearLayout,
    won: Boolean,
    completionInitial: String,
    problemInitial: String,
): Pair<EditText, EditText> {
    val unit = if (won) "용돈" else "시간"
    box.addView(
        sectionLabelWithHelp(
            "공부 보너스 · $unit", "공부 보너스 · $unit",
            if (won) {
                "공부 완료 보상은 공부하기를 끝까지 마쳤을 때, 공부 문제 " +
                    "보상은 문제를 풀어 점수를 받아 제출할 때 쌓이는 " +
                    "용돈이에요. 용돈 적립을 켰을 때만 지급되고, 공부 문제 " +
                    "보상은 용돈 상한 안에서 지급돼요. 0으로 두면 그 " +
                    "보너스는 지급되지 않아요."
            } else {
                "공부 완료 보상은 공부하기를 끝까지 마쳤을 때 받는 시간이에요. " +
                    "중간에 나가면 없고, 같은 공부는 처음 마칠 때만 받아요.\n\n" +
                    "공부 문제 보상은 문제를 풀어 점수를 받아 제출할 때마다 " +
                    "기본 보상에 더해지는 시간이에요. 1회·하루 상한 안에서 " +
                    "지급돼요. 0으로 두면 그 보너스는 지급되지 않아요."
            },
        ),
    )
    val bonusCard = card()
    val completion = presetRowInput(
        bonusCard,
        if (won) "① 공부 완료 보상 용돈 (용돈 켰을 때만)" else "① 공부 완료 보상 시간",
        completionInitial,
        presets = if (won) listOf(0, 100, 300, 500, 1000)
        else listOf(0, 5, 10, 15, 20, 30),
        step = if (won) 100 else 5,
        max = if (won) 100000 else 600,
        suffix = if (won) "원" else "분",
    )
    val problem = presetRowInput(
        bonusCard,
        if (won) "② 공부 문제 보상 용돈 (용돈 켰을 때만)" else "② 공부 문제 보상 시간",
        problemInitial,
        presets = if (won) listOf(0, 100, 300, 500, 1000)
        else listOf(0, 5, 10, 15, 20),
        step = if (won) 100 else 5,
        max = if (won) 100000 else 600,
        suffix = if (won) "원" else "분",
        last = true,
    )
    box.addView(bonusCard)
    return completion to problem
}
