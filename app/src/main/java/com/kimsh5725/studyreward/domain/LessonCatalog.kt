package com.kimsh5725.studyreward.domain

import org.json.JSONObject

/**
 * 공부하기 탭 레슨 카탈로그 (2026-12-27 사용자 지시).
 *
 * 초등학교 2학년 2학기 수학 6단원 × 단원별 3편 = 18편. 레슨 본체는
 * 피클이 제작하는 단일 HTML 파일이며, 앱은 assets/lessons/ 아래에서
 * 찾는다. 파일이 아직 없는 레슨은 '준비 중'으로 표시하고 실행할 수
 * 없다. 피클이 함께 넘기는 index.json(assets/lessons/index.json)이
 * 있으면 그 목록의 제목·파일명을 우선하고, 없으면 기본 규칙
 * (lessons/g2s2_u{단원}_l{편}.html)을 쓴다.
 *
 * 순서 잠금: 전체 순서(단원 경계 포함)에서 앞 레슨을 완료해야 다음
 * 레슨이 열린다. 완료 기록은 보상 원장의 항목
 * (sessionId = lesson-{childId}-{lessonId})이 기준이라 자녀별로
 * 저장되고 기존 원장 동기화를 그대로 탄다. 완료한 레슨은 다시 볼
 * 수 있지만 보상은 최초 완료 때만 지급된다(원장 멱등성).
 */
object LessonCatalog {

    /**
     * 과목 구분 (#248): 지금은 수학만 있지만, 영어 레슨이 들어와도
     * ID 접두·제목 하드코딩 없이 과목별로 묶을 수 있게 둔다.
     * [idPrefix]는 레슨 ID의 과목 접두(g2s2 = 2학년 2학기 수학),
     * [label]은 화면 표시명이다.
     */
    enum class Subject(val idPrefix: String, val label: String) {
        MATH("g2s2", "2학년 2학기 수학"),
        ENGLISH("eng_g2", "2학년 영어"),
    }

    data class Lesson(
        val id: String,
        val subject: Subject = Subject.MATH,
        val unit: Int,
        val part: Int,
        val title: String,
        /** assets 기준 상대 경로. 파일이 없으면 준비 중. */
        val assetPath: String,
    )

    data class Unit(
        val subject: Subject = Subject.MATH,
        val number: Int,
        val title: String,
        val lessons: List<Lesson>,
    )

    /** 단원 제목 (초2 2학기 수학, 2026-12-27 확정 순서). */
    val unitTitles: List<String> = listOf(
        "네 자리 수",
        "곱셈구구",
        "길이 재기",
        "시각과 시간",
        "표와 그래프",
        "규칙 찾기",
    )

    /** 편 구성: ①기초 ②생활 응용 ③실수 잡기·도전 ④⑤심화 (피클 제작). */
    val partTitles: List<String> = listOf(
        "기초 개념",
        "생활 응용",
        "실수 잡기·도전",
        "심화 1",
        "심화 2",
    )

    const val PARTS_PER_UNIT = 5
    /** 기본 체인 편 수. 심화(l4·l5)는 별도 체인이다. */
    const val BASIC_PARTS_PER_UNIT = 3

    fun lessonId(unit: Int, part: Int): String = "g2s2_u${unit}_l$part"

    /**
     * 브리지로 들어온 lessonId를 카탈로그 ID로 정규화한다.
     * 확정 규격은 g2s2_u{단원}_l{편}이며, 하이픈 표기
     * (g2s2-u1-l1)도 같은 레슨으로 받아준다.
     */
    fun normalizeLessonId(raw: String?): String? {
        val cleaned = raw?.trim()?.lowercase()?.replace('-', '_')
            ?: return null
        return cleaned.takeIf { id -> lessons.any { it.id == id } }
    }

    /** 기본 카탈로그 (index.json이 없을 때의 제목·파일 규칙). */
    val units: List<Unit> = unitTitles.mapIndexed { index, title ->
        val unit = index + 1
        Unit(
            number = unit,
            title = title,
            lessons = (1..PARTS_PER_UNIT).map { part ->
                Lesson(
                    id = lessonId(unit, part),
                    unit = unit,
                    part = part,
                    title = "${part}편 · ${partTitles[part - 1]}",
                    assetPath = "lessons/${lessonId(unit, part)}.html",
                )
            },
        )
    }

    /** 영어 기본 카탈로그 (index-eng-g2.json이 없을 때). */
    val englishUnits: List<Unit> = listOf(
        Unit(
            subject = Subject.ENGLISH,
            number = 101,
            title = "매일 쓰는 영어",
            lessons = listOf(
                "everyday" to "기분과 학교",
                "home" to "집과 하루 일과",
                "play" to "친구·놀이와 움직임",
                "weather" to "날씨·외출과 옷차림",
                "food" to "음식·식당과 부탁 표현",
                "place" to "방향·위치와 정리",
            ).mapIndexed { index, (slug, title) ->
                val part = index + 1
                Lesson(
                    id = "eng_g2_u1_l$part",
                    subject = Subject.ENGLISH,
                    unit = 101,
                    part = part,
                    title = "${part}편 · $title",
                    assetPath =
                        "lessons/dapulgo-eng-g2-u1-l$part-$slug.html",
                )
            },
        ),
        Unit(
            subject = Subject.ENGLISH,
            number = 102,
            title = "영어 문법",
            lessons = listOf(
                "pronouns" to "인칭 대명사",
                "he-his-him" to "he·his·him",
                "singular-plural" to "단수와 복수",
                "do-does" to "do와 does",
                "prepositions" to "위치 전치사",
                "ing-and-can" to "-ing와 can",
                "past-tense" to "과거형",
                "there-and-compare" to "there와 비교",
            ).mapIndexed { index, (slug, title) ->
                val part = index + 1
                Lesson(
                    id = "eng_g2_u2_l$part",
                    subject = Subject.ENGLISH,
                    unit = 102,
                    part = part,
                    title = "${part}편 · $title",
                    assetPath =
                        "lessons/dapulgo-eng-g2-u2-l$part-$slug.html",
                )
            },
        ),
    )

    val englishLessons: List<Lesson> =
        englishUnits.flatMap { it.lessons }

    /** 전체 순서로 펼친 레슨 목록 (순차 잠금 기준). */
    val lessons: List<Lesson> =
        units.flatMap { it.lessons } + englishLessons

    fun lesson(id: String): Lesson? = lessons.firstOrNull { it.id == id }

    /**
     * 피클 index.json을 기본 카탈로그에 겹친다. 형식:
     * {"lessons":[{"id":"g2s2_u1_l1","title":"...","file":"...html"}]}
     * 모르는 ID·빈 값은 무시하고, 파싱 실패 시 기본 카탈로그를 쓴다.
     * 파일명은 lessons/ 아래 이름만 허용한다(경로 탈출 방지).
     */
    fun withIndexJson(json: String?): List<Unit> {
        if (json.isNullOrBlank()) return units
        val overrides = try {
            val array = JSONObject(json).optJSONArray("lessons")
                ?: return units
            buildMap<String, Pair<String, String>> {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = normalizeLessonId(
                        if (item.isNull("id")) {
                            item.optString("lessonId")
                        } else {
                            item.optString("id")
                        },
                    ) ?: continue
                    val title = if (item.isNull("title")) {
                        ""
                    } else {
                        item.optString("title").trim()
                    }
                    // file:null(준비 중)은 문자열 "null"이 되지 않게 막는다.
                    val file = if (item.isNull("file")) {
                        ""
                    } else {
                        item.optString("file").trim()
                            .substringAfterLast('/')
                    }
                    if (title.isNotEmpty() || file.isNotEmpty()) {
                        put(id, title to file)
                    }
                }
            }
        } catch (e: Exception) {
            return units
        }
        if (overrides.isEmpty()) return units
        return units.map { unit ->
            unit.copy(
                lessons = unit.lessons.map { lesson ->
                    val (title, file) = overrides[lesson.id]
                        ?: return@map lesson
                    lesson.copy(
                        title = title.ifEmpty { lesson.title },
                        assetPath = if (file.isEmpty()) {
                            lesson.assetPath
                        } else {
                            "lessons/$file"
                        },
                    )
                },
            )
        }
    }

    /**
     * 영어 index-eng-g2.json을 영어 기본 카탈로그에 겹친다.
     * 수학 withIndexJson과 같은 규칙(모르는 ID 무시, 파일명만).
     */
    fun withEnglishIndexJson(json: String?): List<Unit> {
        if (json.isNullOrBlank()) return englishUnits
        val overrides = try {
            val array = JSONObject(json).optJSONArray("lessons")
                ?: return englishUnits
            buildMap<String, Pair<String, String>> {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = normalizeLessonId(
                        item.optString("id"),
                    ) ?: continue
                    val title = if (item.isNull("title")) {
                        ""
                    } else {
                        item.optString("title").trim()
                    }
                    val file = if (item.isNull("file")) {
                        ""
                    } else {
                        item.optString("file").trim()
                            .substringAfterLast('/')
                    }
                    if (title.isNotEmpty() || file.isNotEmpty()) {
                        put(id, title to file)
                    }
                }
            }
        } catch (e: Exception) {
            return englishUnits
        }
        if (overrides.isEmpty()) return englishUnits
        return englishUnits.map { unit ->
            unit.copy(
                lessons = unit.lessons.map { lesson ->
                    val (title, file) = overrides[lesson.id]
                        ?: return@map lesson
                    lesson.copy(
                        title = title.ifEmpty { lesson.title },
                        assetPath = if (file.isEmpty()) {
                            lesson.assetPath
                        } else {
                            "lessons/$file"
                        },
                    )
                },
            )
        }
    }

    /** 완료 기록의 원장 sessionId (자녀별·레슨별 멱등 키). */
    fun completionEntryId(childId: String, lessonId: String): String =
        "lesson-$childId-$lessonId"

    /** 원장에서 이 자녀가 완료한 레슨 ID 집합을 읽는다. */
    fun completedLessonIds(
        ledger: RewardLedger,
        childId: String,
    ): Set<String> {
        val prefix = "lesson-$childId-"
        return ledger.entries
            .filter {
                it.childId == childId &&
                    it.kind == RewardEntryKind.CREDIT &&
                    it.sessionId.startsWith(prefix)
            }
            .mapNotNull { normalizeLessonId(it.sessionId.removePrefix(prefix)) }
            .toSet()
    }

    /**
     * 열려 있는 레슨인지. 기본(l1~l3)은 기존 전체 순차 체인 그대로라
     * 심화 추가로 이미 진행 중인 자녀가 재잠금되지 않는다. 심화
     * l4는 해당 단원 l3 완료, l5는 l4 완료 시 열린다. 완료한
     * 레슨은 다시 볼 수 있다.
     */
    fun isUnlocked(lesson: Lesson, completedIds: Set<String>): Boolean {
        if (lesson.id in completedIds) return true
        if (lesson.subject == Subject.ENGLISH) {
            val index = englishLessons.indexOfFirst {
                it.id == lesson.id
            }
            return index == 0 ||
                (index > 0 &&
                    englishLessons[index - 1].id in completedIds)
        }
        return when {
            lesson.part > BASIC_PARTS_PER_UNIT ->
                lessonId(lesson.unit, lesson.part - 1) in completedIds
            else -> {
                val basic = lessons.filter {
                    it.subject == Subject.MATH &&
                        it.part <= BASIC_PARTS_PER_UNIT
                }
                val index = basic.indexOfFirst { it.id == lesson.id }
                if (index <= 0) index == 0
                else basic[index - 1].id in completedIds
            }
        }
    }

    /** 추천 순서: 기본 체인 전체 먼저, 그다음 심화. */
    fun recommendedOrder(): List<Lesson> =
        lessons.filter {
            it.subject == Subject.MATH &&
                it.part <= BASIC_PARTS_PER_UNIT
        } + lessons.filter {
            it.subject == Subject.MATH &&
                it.part > BASIC_PARTS_PER_UNIT
        } + englishLessons
}
