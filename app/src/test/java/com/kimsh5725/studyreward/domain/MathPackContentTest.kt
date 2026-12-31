package com.kimsh5725.studyreward.domain

import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 번들 문제팩 전수 품질 검사(2026-12-31).
 *
 * - 한국어 수 읽기: 만 이하 자리(만·천·백·십)의 숫자가 1이면 '일'을 읽지 않는다.
 *   10=십, 100=백, 1000=천, 517=오백십칠, 1111=천백십일, 8916=팔천구백십육,
 *   10000=만, 11000=만천, 100000=십만. 억·조의 1은 일억·일조처럼 '일'을 남긴다.
 *   따라서 일십/일백/일천/일만이 문제·보기·해설에 남아 있으면 실패한다.
 *   해설의 자릿값 표기 1십/1백/1천도 같은 이유로 막는다(11십처럼
 *   앞자리가 숫자인 경우는 제외).
 * - 생성기 템플릿 결함(에서 더면, 길이의 길이, 자릿수 표기 뒤 숫자+일, -1에서)도 막는다.
 * - 문항 ID·보기 중복과 정답이 보기에 정확히 한 번 없는 경우도 검사한다.
 */
class MathPackContentTest {

    private fun assetsDir(): File =
        listOf(File("src/main/assets"), File("app/src/main/assets"))
            .first { it.isDirectory }

    private fun packFiles(): List<File> =
        assetsDir().listFiles { f -> f.name.startsWith("pack-") && f.name.endsWith(".json") }
            ?.sortedBy { it.name }
            .orEmpty()

    private val forbidden = listOf(
        "일십/일백/일천/일만 수 읽기 오류" to Regex("일십|일백|일천|일만"),
        "1십/1백/1천 자릿값 표기 오류" to Regex("(?<!\\d)1(?:천|백|십)"),
        "'에서 더면' 템플릿 오류" to Regex("에서 더면"),
        "'길이의 길이' 단어 중복" to Regex("길이의 길이"),
        "자릿수 표기 뒤 '숫자+일' 오타" to Regex("(?:천|백|십)\\s*\\d+일"),
        "받아내림 '-1에서' 표기 오류" to Regex("-1에서"),
    )

    private fun questionTexts(q: JSONObject): List<String> {
        val texts = mutableListOf(q.optString("prompt"), q.optString("answer"))
        q.optJSONArray("choices")?.let { c ->
            for (j in 0 until c.length()) texts += c.optString(j)
        }
        q.optJSONArray("solutionSteps")?.let { s ->
            for (j in 0 until s.length()) texts += s.optString(j)
        }
        return texts
    }

    @Test
    fun `번들 문제팩에 수 읽기 오류와 생성기 템플릿 결함이 없다`() {
        val packs = packFiles()
        assertTrue(packs.isNotEmpty())
        val failures = mutableListOf<String>()
        for (file in packs) {
            val root = JSONObject(file.readText())
            val questions = root.optJSONArray("questions") ?: continue
            for (i in 0 until questions.length()) {
                val q = questions.getJSONObject(i)
                val id = q.optString("id")
                for (text in questionTexts(q)) {
                    for ((label, regex) in forbidden) {
                        if (regex.containsMatchIn(text)) {
                            failures += "${file.name} $id [$label] $text"
                        }
                    }
                }
            }
        }
        assertTrue(
            "문제팩 품질 오류 ${failures.size}건:\n" + failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun `모든 문제팩은 문항 ID와 보기가 중복 없고 정답이 보기에 정확히 한 번 있다`() {
        val packs = packFiles()
        assertTrue(packs.isNotEmpty())
        val failures = mutableListOf<String>()
        for (file in packs) {
            val root = JSONObject(file.readText())
            val questions = root.optJSONArray("questions") ?: continue
            val ids = mutableSetOf<String>()
            for (i in 0 until questions.length()) {
                val q = questions.getJSONObject(i)
                val id = q.optString("id")
                if (!ids.add(id)) failures += "${file.name} 중복 문항 ID: $id"
                val choices = q.optJSONArray("choices") ?: continue
                val list = (0 until choices.length()).map { choices.optString(it) }
                if (list.size != list.toSet().size) {
                    failures += "${file.name} $id 보기 중복: $list"
                }
                val answer = q.optString("answer")
                if (list.count { it == answer } != 1) {
                    failures += "${file.name} $id 정답이 보기에 정확히 1번 없음: answer=$answer choices=$list"
                }
            }
        }
        assertTrue(
            "보기·정답 무결성 오류 ${failures.size}건:\n" + failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}