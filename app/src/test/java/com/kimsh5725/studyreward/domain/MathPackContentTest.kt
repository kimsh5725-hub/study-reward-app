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

    private val placeValue = mapOf("천" to 1000, "백" to 100, "십" to 10, "일" to 1)

    private fun placeDigit(value: Int, place: String): Int =
        (Math.abs(value) / placeValue.getValue(place)) % 10

    private fun digitSum(value: Int): Int = Math.abs(value).toString().sumOf { it - '0' }

    /**
     * 프롬프트가 보기의 숫자만으로 정답을 가릴 수 있는 조건이면 그 정답 후보(보기 목록)를 돌려준다.
     * 지원하지 않는 유형이면 null. 지원 조건(2026-12-31, 복수 정답 재발 방지):
     *  - '(천/백/십/일)의 자리 숫자가/숫자는 N' 조건을 모두 만족하는 수 — 복수 정답 신고의 핵심 유형
     *  - '(천/백/십/일)의 자리 숫자가/숫자는 가장 큰/작은 수' (반대 조건 포함)
     *  - '각 자리 숫자의/숫자는 합이 N인 수'
     *  - '가장 큰/작은 수', '세/네 자리 수 중에서 가장 큰/작은 수', 'N에 가장 가까운 세 자리 수'
     *  - 숫자 카드로 만들 수 있는 가장 큰/작은 세/네 자리 수, 가장 큰/작은 세/네 자리 수의 합·차
     *  - 'N보다 큰 수', 'N보다 M 더 큰 수', 'A와/과 B 중(를 비교할 때) 더 큰 수'
     */
    private fun conditionCandidates(prompt: String, labels: List<String>, nums: List<Int>): List<String>? {
        val head = prompt.substringBefore("?")
        Regex("(천|백|십|일)의 자리 (?:숫자가|숫자는) 가장 (큰|작은)").find(head)?.let { m ->
            val place = m.groupValues[1]
            val biggest = m.groupValues[2] == "큰"
            val digits = nums.map { placeDigit(it, place) }
            val best = if (biggest) digits.maxOrNull()!! else digits.minOrNull()!!
            return labels.filterIndexed { i, _ -> digits[i] == best }
        }
        Regex("각 자리(?:의)? (?:숫자의|수의|숫자|수) ?합(?:이|은) (\\d+)인").find(head)?.let { m ->
            val target = m.groupValues[1].toInt()
            return labels.filterIndexed { i, _ -> digitSum(nums[i]) == target }
        }
        Regex("각 자리(?:의)? (?:숫자의|수의|숫자|수) ?합(?:이|은) 가장 (큰|작은)").find(head)?.let { m ->
            val sums = nums.map { digitSum(it) }
            val best = if (m.groupValues[1] == "큰") sums.maxOrNull()!! else sums.minOrNull()!!
            return labels.filterIndexed { i, _ -> sums[i] == best }
        }
        // 숫자 카드 구성: 보기를 비교하는 게 아니라 카드로 만들 수
        // 있는 극값 자체가 정답이다. #299 스킵 실패 처리가 이 유형을
        // 조건형으로 잡는데 파서가 판정하지 못해 CI가 막혔다(v0.10.225).
        Regex("숫자 카드 ([0-9, ]+)(?:을|를|로)? ?(?:한 번씩 )?(?:사용하여 |사용해 |이용하여 |이용해 )?만들 수 있는 가장 (큰|작은) (세|네) 자리 수")
            .find(head)?.let { m ->
                val cards = m.groupValues[1].filter { it.isDigit() }.map { it - '0' }
                val width = if (m.groupValues[3] == "세") 3 else 4
                if (cards.size != width) return null
                val target = if (m.groupValues[2] == "큰") {
                    cards.sortedDescending().joinToString("").toInt()
                } else {
                    val asc = cards.sorted().toMutableList()
                    if (asc.first() == 0) {
                        val swap = asc.indexOfFirst { it != 0 }
                        if (swap < 0) return null
                        asc[0] = asc[swap]; asc[swap] = 0
                    }
                    asc.joinToString("").toInt()
                }
                return labels.filterIndexed { i, _ -> nums[i] == target }
            }
        Regex("가장 큰 (세|네) 자리 수(?:와|과) 가장 작은 (세|네) 자리 수의 (합|차)")
            .find(head)?.let { m ->
                fun extreme(word: String, biggest: Boolean): Int =
                    if (word == "세") (if (biggest) 999 else 100)
                    else (if (biggest) 9999 else 1000)
                val big = extreme(m.groupValues[1], true)
                val small = extreme(m.groupValues[2], false)
                val target = if (m.groupValues[3] == "합") big + small else big - small
                return labels.filterIndexed { i, _ -> nums[i] == target }
            }
        Regex("가장 큰 수(?:와|과) 가장 작은 수의 (합|차)").find(head)?.let { m ->
            val target = if (m.groupValues[1] == "합") nums.max() + nums.min()
                else nums.max() - nums.min()
            return labels.filterIndexed { i, _ -> nums[i] == target }
        }
        val placeConds = Regex("(천|백|십|일)의 자리 (?:숫자가|숫자는|에는)\\s*(\\d+)").findAll(head)
            .map { it.groupValues[1] to it.groupValues[2].toInt() }
            .toList()
        if (placeConds.isNotEmpty()) {
            // '~보다 1 작습니다'·'합이'처럼 다른 관계 조건이 섞인 문장은 이 검사기가 판정하지 않는다.
            if (listOf("보다", "작습니다", "큽니다", "합이", "나머지", "바꾸").any { it in head }) return null
            return labels.filterIndexed { i, _ ->
                val n = nums[i]
                placeConds.all { (place, d) -> placeDigit(n, place) == d } &&
                    (!head.contains("세 자리 수") || n in 100..999) &&
                    (!head.contains("네 자리 수") || n in 1000..9999)
            }
        }
        Regex("^(?:다음 수 )?(?:중에서 |중 )?가장 (큰|작은) 수는 어느").find(head)?.let { m ->
            val biggest = m.groupValues[1] == "큰"
            val best = if (biggest) nums.maxOrNull()!! else nums.minOrNull()!!
            return labels.filterIndexed { i, _ -> nums[i] == best }
        }
        Regex("^네 수 가운데 가장 큰 수는 어느").find(head)?.let {
            val best = nums.maxOrNull()!!
            return labels.filterIndexed { i, _ -> nums[i] == best }
        }
        Regex("^가장 (큰|작은) (세|네) 자리 수는").find(head)?.let { m ->
            val biggest = m.groupValues[1] == "큰"
            val range = if (m.groupValues[2] == "세") 100..999 else 1000..9999
            val pool = nums.filter { it in range }
            if (pool.isEmpty()) return emptyList()
            val best = if (biggest) pool.max() else pool.min()
            return labels.filterIndexed { i, _ -> nums[i] in range && nums[i] == best }
        }
        Regex("^(세|네) 자리 수 (?:중에서|중) 가장 (큰|작은) 수는").find(head)?.let { m ->
            val range = if (m.groupValues[1] == "세") 100..999 else 1000..9999
            val biggest = m.groupValues[2] == "큰"
            val pool = nums.filter { it in range }
            if (pool.isEmpty()) return emptyList()
            val best = if (biggest) pool.max() else pool.min()
            return labels.filterIndexed { i, _ -> nums[i] in range && nums[i] == best }
        }
        Regex("^(\\d+)에 가장 가까운 세 자리 수는 어느").find(head)?.let { m ->
            val target = m.groupValues[1].toInt()
            val diffs = nums.map { Math.abs(it - target) }
            val best = diffs.minOrNull()!!
            return labels.filterIndexed { i, _ -> diffs[i] == best }
        }
        Regex("^다음 중 (\\d+)보다 큰 수는 어느").find(head)?.let { m ->
            val target = m.groupValues[1].toInt()
            return labels.filterIndexed { i, _ -> nums[i] > target }
        }
        Regex("^(\\d+)보다 (\\d+) 더 큰 수는 어느").find(head)?.let { m ->
            val target = m.groupValues[1].toInt() + m.groupValues[2].toInt()
            return labels.filterIndexed { i, _ -> nums[i] == target }
        }
        Regex("^(\\d+)\\s*(?:과|와) (\\d+) .*더 큰 수는 어느").find(head)?.let { m ->
            val target = maxOf(m.groupValues[1].toInt(), m.groupValues[2].toInt())
            return labels.filterIndexed { i, _ -> nums[i] == target }
        }
        return null
    }

    @Test
    fun `자리 조건과 숫자 비교 choice 문항은 조건을 만족하는 보기가 정답 하나뿐이다`() {
        val packs = packFiles()
        assertTrue(packs.isNotEmpty())
        val failures = mutableListOf<String>()
        // #299: condition-shaped prompts the parser cannot judge
        // used to be skipped silently, so a new phrasing (반대 조건·
        // 자릿수·조사 변형) could ship unverified. Collect them and
        // fail with the list instead of continuing past them.
        val skipped = mutableListOf<String>()
        var checked = 0
        for (file in packs) {
            val root = JSONObject(file.readText())
            val questions = root.optJSONArray("questions") ?: continue
            for (i in 0 until questions.length()) {
                val q = questions.getJSONObject(i)
                if (q.optString("kind") != "choice") continue
                val arr = q.optJSONArray("choices") ?: continue
                val labels = (0 until arr.length()).map { arr.optString(it) }
                val nums = labels.map { it.replace(",", "").trim().toIntOrNull() ?: return@map null }
                if (nums.any { it == null }) continue
                val values = nums.filterNotNull()
                val prompt = q.optString("prompt")
                val candidates = conditionCandidates(prompt, labels, values)
                if (candidates == null) {
                    // Only flag prompts that look like the supported
                    // condition family; mixed-relation prompts
                    // (보다/작습니다/큽니다/나머지/바꾸) are a
                    // deliberate non-goal of this checker.
                    val head = prompt.substringBefore("?")
                    val conditionShaped =
                        Regex("(천|백|십|일)의 자리 (?:숫자가|숫자는|에는)")
                            .containsMatchIn(head) ||
                            "각 자리" in head ||
                            Regex("가장 (큰|작은) (?:(?:세|네) 자리 )?수")
                                .containsMatchIn(head)
                    val mixedRelation = listOf(
                        "보다", "작습니다", "큽니다", "나머지", "바꾸",
                    ).any { it in head }
                    if (conditionShaped && !mixedRelation) {
                        skipped += "${file.name} ${q.optString("id")} | $prompt"
                    }
                    continue
                }
                checked++
                val answer = q.optString("answer")
                if (candidates != listOf(answer)) {
                    failures += "${file.name} ${q.optString("id")} 조건 만족=${candidates} 정답=$answer | $prompt"
                }
            }
        }
        assertTrue("조건 검사 대상 문항이 없습니다", checked > 0)
        assertTrue(
            "조건형인데 파서가 판정하지 못해 건너뛴 문항 ${skipped.size}건" +
                "(검사 ${checked}문항):\n" + skipped.take(20).joinToString("\n"),
            skipped.isEmpty(),
        )
        assertTrue(
            "복수 정답·조건 불일치 ${failures.size}건(검사 ${checked}문항):\n" + failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
