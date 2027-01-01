package com.kimsh5725.studyreward.domain

/**
 * Per-device allowed-app policy (user direction 2026-12-24).
 *
 * Installed apps differ per device, so the allowed list belongs to a
 * device, never to the family-common settings: 공통 설정 → 기기 관리 →
 * 기기별 설정. The child device publishes its launcher-app list; the
 * parent picks allowed apps from that device's own list; the child
 * device applies the result to its local guard state.
 *
 * There is deliberately no separate "만료 차단" (expired-app) list:
 * study time is one shared pool, not a per-app quota. While time
 * remains every app may run (and drains the pool); once it ends the
 * lock allows only [allowedPackages] and blocks everything else.
 */
data class InstalledApp(
    val label: String,
    val packageName: String,
)

data class DeviceAppPolicy(
    val installedApps: List<InstalledApp> = emptyList(),
    val allowedPackages: Set<String> = emptySet(),
    /** When the child device last published its installed list. */
    val installedAppsUpdatedAtMs: Long = 0L,
    /** When a parent last changed the allowed list. */
    val policyUpdatedAtMs: Long = 0L,
    /** Reward day the usage map belongs to (yyyy-MM-dd, 06:00 rollover). */
    val appUsageDayKey: String = "",
    /** Today foreground seconds per package, published by the child. */
    val appUsageSec: Map<String, Long> = emptyMap(),
    /** Display labels for usage packages not in [installedApps]. */
    val appUsageLabels: Map<String, String> = emptyMap(),
    /** When the child device last published usage. */
    val appUsageUpdatedAtMs: Long = 0L,
    /**
     * Battery percent published on the device doc, separate from
     * location (2026-12-27 user: 위치와 배터리는 분리). Null until
     * the child build that publishes it has run once.
     */
    val batteryLevel: Int? = null,
    val batteryCharging: Boolean = false,
    /** When the child device last published battery. */
    val batteryUpdatedAtMs: Long = 0L,
    /**
     * Last installed-list publish failure on the child device
     * (exception class name only, no message/PII), cleared on the
     * next successful publish. Parent screen shows it instead of
     * a bare "아직 안 올라왔어요" (2026-12-27).
     */
    val installedAppsPublishError: String = "",
    val installedAppsPublishErrorAtMs: Long = 0L,
    /**
     * Carried-time (이월) balance published by the child device
     * (#256, 2026-12-28). The wallet is local-only and each device
     * ran the 06:00 settlement on its own snapshot, so the parent
     * could overstate carried time when yesterday's usage deltas
     * had not arrived before it settled (parent 2시간2분 vs child
     * 1시간29분). The child device owns the real draw, so its
     * carried balance for [walletDayKey] is authoritative and the
     * parent adopts it. Empty child id = nothing published yet.
     */
    val walletChildId: String = "",
    val walletDayKey: String = "",
    val walletCarriedSec: Int = 0,
    val walletUpdatedAtMs: Long = 0L,
    /**
     * Child-home snapshot published by the child device itself
     * (2026-12-28 user: the parent '아이 화면' must show the
     * numbers actually on the child's phone, even when sync is
     * behind — never a parent-side recalculation dressed up as the
     * child screen). One snapshot, rendered verbatim by the parent
     * preview with [childHomeUpdatedAtMs] shown; mixing in parent
     * values would reintroduce the mismatch. Zero updatedAt =
     * nothing published yet (old child build).
     */
    val childHomeRemainingSec: Int = 0,
    val childHomeUsedTodaySec: Int = 0,
    val childHomeBaseSec: Int = 0,
    val childHomeBaseGrantedSec: Int = 0,
    val childHomeSplitVersion: Int = 0,
    val childHomeSeq: Long = 0L,
    val childHomeBonusSec: Int = 0,
    /**
     * Bonus split behind [childHomeBonusSec] (2026-12-31): a parent
     * penalty planned from this snapshot must name the ledger part
     * separately, or the child device deducts that part twice or
     * not at all. All zero on child builds that predate the split.
     */
    val childHomeDeviceBonusSec: Int = 0,
    val childHomeStaticBonusSec: Int = 0,
    val childHomeLedgerSec: Int = 0,
    val childHomePenaltySec: Int = 0,
    val childHomePlannedCarryMin: Int = 0,
    /** Today bonus minutes by source [공부·문제, 부모, 도전, 기타]. */
    val childHomeTodayBonusMin: List<Int> = emptyList(),
    val childHomeUpdatedAtMs: Long = 0L,
    /**
     * Per-device lock switch (2026-12-31 user: 공통옵션 > 기기관리
     * 에서 기기별로 잠금 활성화/비활성화). Parent writes the desired
     * state; default true so a device doc that predates the field
     * stays locked as before. Off means lock AND time metering
     * stop on that device, usage records still accumulate. Kept
     * separate from the offline PIN emergency release: either one
     * being off keeps the lock off, and the parent toggle never
     * silently clears an emergency release (or vice versa).
     */
    val lockEnabled: Boolean = true,
    /** When a parent last flipped [lockEnabled] (0 = never). */
    val lockEnabledUpdatedAtMs: Long = 0L,
    /**
     * What the child device itself last published as its actual
     * lock state (emergency release included). Null until a child
     * build that publishes it has run, so the parent screen can
     * tell "반영 대기" from "반영 확인 전" instead of guessing.
     */
    val lockAppliedEnabled: Boolean? = null,
    val lockAppliedUpdatedAtMs: Long = 0L,
) {
    /** Labels for usage display: installed list first, then published. */
    fun usageLabels(): Map<String, String> =
        appUsageLabels + installedApps.associate { it.packageName to it.label }

    /**
     * Allowed entries that are no longer installed on this device are
     * dropped from display, but kept out of the effective set so a
     * reinstalled app does not silently become allowed again without
     * the parent seeing it in the list first.
     */
    fun prunedToInstalled(): DeviceAppPolicy {
        if (installedApps.isEmpty()) return this
        val installed = installedApps.map { it.packageName }.toSet()
        // Safety packages (전화·삼성페이 등) survive pruning even
        // when the published installed list misses them: they are
        // always allowed anyway, and dropping 삼성페이 here hid
        // its lock-screen shortcut (2027-01-02 전수점검).
        return copy(
            allowedPackages = (allowedPackages intersect installed) +
                (allowedPackages intersect GuardPolicy.SAFETY_PACKAGES),
        )
    }

    /**
     * The lock switch value a child device should apply, or null
     * when this policy is not newer than what it already applied.
     * Timestamp-gated so a stale snapshot (or the field's absence
     * on an old doc) can never override a newer parent flip or a
     * local emergency release.
     */
    fun lockEnabledToApply(appliedAtMs: Long): Boolean? =
        if (lockEnabledUpdatedAtMs > appliedAtMs) lockEnabled else null

    fun withAllowed(packageName: String, allowed: Boolean, nowMs: Long): DeviceAppPolicy =
        copy(
            allowedPackages = if (allowed) {
                allowedPackages + packageName
            } else {
                allowedPackages - packageName
            },
            policyUpdatedAtMs = nowMs,
        )

    companion object {
        /**
         * Pick the child-home snapshot the parent renders when a
         * child has several devices (2026-12-31): the device that
         * actually accumulated today's usage wins, so an idle
         * tablet publishing a fresher but emptier snapshot cannot
         * rewind the parent numbers (372 -> 332분). Same-day only;
         * ties go to the newest publish.
         */
        fun selectRemoteChildHome(
            candidates: List<DeviceAppPolicy>,
            childId: String,
            dayKey: String,
        ): DeviceAppPolicy? = candidates
            .filter {
                it.walletChildId == childId &&
                    it.childHomeUpdatedAtMs > 0L &&
                    it.walletDayKey == dayKey
            }
            .maxWithOrNull(
                compareBy<DeviceAppPolicy> { it.childHomeUsedTodaySec }
                    .thenBy { it.childHomeUpdatedAtMs },
            )

        /**
         * A cached/older device snapshot must never rewind the
         * child-home numbers the parent already saw (372 -> 332분,
         * 2026-12-31): keep the newer snapshot fields, take
         * everything else from the incoming doc.
         */
        fun mergeRemoteSnapshot(
            prev: DeviceAppPolicy?,
            incoming: DeviceAppPolicy,
        ): DeviceAppPolicy =
            if (prev != null &&
                prev.walletChildId == incoming.walletChildId &&
                ((prev.childHomeSeq > 0L &&
                    incoming.childHomeSeq > 0L &&
                    prev.childHomeSeq > incoming.childHomeSeq) ||
                    prev.childHomeUpdatedAtMs >
                    incoming.childHomeUpdatedAtMs)
            ) {
                incoming.copy(
                    walletDayKey = prev.walletDayKey,
                    walletCarriedSec = prev.walletCarriedSec,
                    walletUpdatedAtMs = prev.walletUpdatedAtMs,
                    childHomeRemainingSec = prev.childHomeRemainingSec,
                    childHomeUsedTodaySec = prev.childHomeUsedTodaySec,
                    childHomeBaseSec = prev.childHomeBaseSec,
                    childHomeBaseGrantedSec = prev.childHomeBaseGrantedSec,
                    childHomeSplitVersion = prev.childHomeSplitVersion,
                    childHomeSeq = prev.childHomeSeq,
                    childHomeBonusSec = prev.childHomeBonusSec,
                    childHomeDeviceBonusSec =
                        prev.childHomeDeviceBonusSec,
                    childHomeStaticBonusSec =
                        prev.childHomeStaticBonusSec,
                    childHomeLedgerSec = prev.childHomeLedgerSec,
                    childHomePenaltySec = prev.childHomePenaltySec,
                    childHomePlannedCarryMin =
                        prev.childHomePlannedCarryMin,
                    childHomeTodayBonusMin =
                        prev.childHomeTodayBonusMin,
                    childHomeUpdatedAtMs = prev.childHomeUpdatedAtMs,
                )
            } else {
                incoming
            }

        /** Cap the published list so a device doc stays small. */
        const val MAX_INSTALLED_APPS = 300

        /**
         * Default/system apps that must appear in the allowed-app
         * search even when they have no launcher entry on the child
         * device (2026-12-30 user: 전화·메시지·삼성페이가 허용 앱
         * 검색에 안 뜸 — the published list was launcher apps only,
         * 47개). The child device checks each package directly and
         * merges the ones actually installed; AndroidManifest
         * <queries> declares the same packages for Android 11+
         * package visibility. Keep the two lists in sync.
         */
        val DEFAULT_APP_PACKAGES = listOf(
            // 전화
            "com.samsung.android.dialer",
            "com.google.android.dialer",
            "com.android.dialer",
            // 메시지
            "com.samsung.android.messaging",
            "com.google.android.apps.messaging",
            "com.android.mms",
            // 삼성페이 / 삼성월렛 (보조 패키지 포함: 본체가
            // 비활성·숨김이어도 이쪽이 실제 실행 패키지일 수
            // 있다 — 제미나이 보완 2026-12-30)
            "com.samsung.android.spay",
            "com.samsung.android.spayfw",
            "com.samsung.android.samsungpass",
            // 연락처
            "com.samsung.android.contacts",
            "com.google.android.contacts",
            "com.android.contacts",
            // 카메라·갤러리
            "com.sec.android.app.camera",
            "com.google.android.GoogleCamera",
            "com.android.camera2",
            "com.sec.android.gallery3d",
            "com.google.android.apps.photos",
            // 시계·캘린더
            "com.sec.android.app.clockpackage",
            "com.google.android.deskclock",
            "com.samsung.android.calendar",
            "com.google.android.calendar",
            // 파일·브라우저·이메일
            "com.samsung.android.myfiles",
            "com.sec.android.app.myfiles",
            "com.google.android.documentsui",
            "com.sec.android.app.sbrowser",
            "com.android.chrome",
            "com.samsung.android.email.provider",
            "com.google.android.gm",
        )

        /**
         * Korean search aliases for default packages whose system
         * label may be English ("Samsung Wallet") or a variant
         * name, so searching 삼성페이/전화/메시지 finds them even
         * on a stale published list (2026-12-31 user: 기기 허용
         * 앱에 기본앱이 표시도 안 됨, 삼성페이 못 씀).
         */
        val DEFAULT_APP_ALIASES: Map<String, List<String>> = mapOf(
            "com.samsung.android.dialer" to listOf("전화", "통화"),
            "com.google.android.dialer" to listOf("전화", "통화"),
            "com.android.dialer" to listOf("전화", "통화"),
            "com.samsung.android.messaging" to listOf("메시지", "문자"),
            "com.google.android.apps.messaging" to listOf("메시지", "문자"),
            "com.android.mms" to listOf("메시지", "문자"),
            "com.samsung.android.spay" to
                listOf("삼성페이", "삼성월렛", "Samsung Pay", "Samsung Wallet"),
            "com.samsung.android.spayfw" to
                listOf("삼성페이", "삼성월렛", "Samsung Pay", "Samsung Wallet"),
            "com.samsung.android.samsungpass" to
                listOf("삼성패스", "삼성페이", "삼성월렛"),
            "com.samsung.android.contacts" to listOf("연락처"),
            "com.google.android.contacts" to listOf("연락처"),
            "com.android.contacts" to listOf("연락처"),
            "com.sec.android.app.camera" to listOf("카메라"),
            "com.sec.android.gallery3d" to listOf("갤러리"),
            "com.google.android.apps.photos" to listOf("갤러리", "사진"),
            "com.sec.android.app.clockpackage" to listOf("시계"),
            "com.samsung.android.calendar" to listOf("캘린더", "일정"),
            "com.google.android.calendar" to listOf("캘린더", "일정"),
            "com.samsung.android.myfiles" to listOf("내 파일", "파일"),
            "com.sec.android.app.myfiles" to listOf("내 파일", "파일"),
            "com.sec.android.app.sbrowser" to listOf("인터넷", "브라우저"),
            "com.android.chrome" to listOf("크롬", "브라우저"),
            "com.google.android.gm" to listOf("메일", "Gmail"),
        )

        /** First Korean alias for [packageName], or null. */
        fun defaultAlias(packageName: String): String? =
            DEFAULT_APP_ALIASES[packageName]?.firstOrNull()

        /**
         * 기본 허용 앱 (2026-12-31 user correction): 전화·메시지·
         * 삼성페이 딱 셋만 허용 목록에 미리 등록돼 있고 빼기가
         * 비활성화된다. 카메라·갤러리 등 나머지 기본앱을 목록으로
         * 보여주는 게 아니다 — 그건 검색해서 추가할 때만 나온다.
         * Each group lists candidate packages in preference order;
         * the first one installed on the device represents the
         * group (e.g. 삼성페이 본체 spay, 없으면 spayfw). 보조
         * 패키지(spayfw·삼성패스 인증)는 잠금에서만 통과하고
         * 목록에는 따로 뜨지 않는다 (GuardPolicy SAFETY).
         */
        val DEFAULT_ALLOWED_GROUPS: List<Pair<String, List<String>>> =
            listOf(
                "전화" to listOf(
                    "com.samsung.android.dialer",
                    "com.google.android.dialer",
                    "com.android.dialer",
                ),
                "메시지" to listOf(
                    "com.samsung.android.messaging",
                    "com.google.android.apps.messaging",
                    "com.android.mms",
                ),
                "삼성페이" to listOf(
                    "com.samsung.android.spay",
                    "com.samsung.android.spayfw",
                    // 삼성패스만 있는 기기에서도 행이 생기게
                    // 마지막 후보로 둔다 (본체 있으면 기존대로 숨음).
                    "com.samsung.android.samsungpass",
                ),
            )

        /** True for any 전화·메시지·삼성페이 candidate package. */
        fun isDefaultAllowedPackage(packageName: String): Boolean =
            DEFAULT_ALLOWED_GROUPS.any { packageName in it.second }

        /**
         * The 기본 허용 entries present in [apps]: at most one per
         * group, labelled 전화/메시지/삼성페이 whatever the system
         * label is ("월렛" reads as 삼성페이 here).
         */
        fun defaultAllowedAppsIn(apps: List<InstalledApp>): List<InstalledApp> {
            val byPackage = apps.associateBy { it.packageName }
            return DEFAULT_ALLOWED_GROUPS.mapNotNull { (label, pkgs) ->
                pkgs.firstNotNullOfOrNull { byPackage[it] }
                    ?.copy(label = label)
            }
        }

        /**
         * Pre-register the 기본 허용 apps into [allowed]; returns
         * true when the set changed and the caller should save.
         */
        fun seedDefaultAllowed(
            apps: List<InstalledApp>,
            allowed: MutableSet<String>,
        ): Boolean = allowed.addAll(
            defaultAllowedAppsIn(apps).map { it.packageName },
        )

        /**
         * Allowed-list display rows: 기본 허용 (전화·메시지·
         * 삼성페이) first, then the parent's own picks. Other
         * candidate packages of a default group (second dialer,
         * spayfw) never show as separate rows.
         */
        fun allowedDisplayApps(
            apps: List<InstalledApp>,
            allowed: Set<String>,
        ): List<InstalledApp> = defaultAllowedAppsIn(apps) + apps.filter {
            it.packageName in allowed &&
                !isDefaultAllowedPackage(it.packageName)
        }

        /** One allowed-app search pass over a device's installed list. */
        data class AppSearchResult(
            /** Not-yet-allowed matches, best first, capped at the limit. */
            val matches: List<InstalledApp>,
            /** All not-yet-allowed matches before the cap. */
            val totalMatches: Int,
            /** Matches hidden only because they are already allowed. */
            val alreadyAllowedMatches: Int,
        )

        private val CHOSEONG = listOf(
            'ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ', 'ㅅ',
            'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ',
        )

        /**
         * Search key: NFC, lower-case, and with spaces/separators
         * removed, so "카카오 톡", "카카오톡" and "kakao-talk" all
         * compare the same way against a label or package name.
         * The old plain `label.contains(query)` missed every one of
         * those spellings and silently reported "찾지 못했어요".
         */
        private fun searchKey(value: String): String =
            java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFC)
                .lowercase()
                .filter { it.isLetterOrDigit() }

        /** Initial-consonant (초성) sequence of the Hangul in [value]. */
        private fun choseongKey(value: String): String =
            java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFC)
                .mapNotNull { ch ->
                    if (ch in '가'..'힣') {
                        CHOSEONG[(ch - '가') / 588]
                    } else {
                        null
                    }
                }.joinToString("")

        /**
         * Allowed-app search (2026-12-29): space/punctuation-
         * insensitive label+package match, 초성 match when the query
         * is only initial consonants (e.g. "ㅋㅋㅇ" for 카카오톡),
         * label-prefix matches ranked first, and an honest count so
         * the UI can say when the cap hid results or the only match
         * is already allowed instead of "not found".
         */
        fun searchInstalled(
            apps: List<InstalledApp>,
            allowedPackages: Set<String>,
            query: String,
            limit: Int = 20,
        ): AppSearchResult {
            val q = searchKey(query)
            if (q.isEmpty()) return AppSearchResult(emptyList(), 0, 0)
            // 초성-only ("ㅋㅋㅇ") and mixed ("카ㅋ") queries both
            // compare against the label's initial-consonant sequence.
            val choseongQuery = if (q.any { it in CHOSEONG } &&
                q.all { it in CHOSEONG || it in '가'..'힣' }
            ) {
                q.map { ch ->
                    if (ch in '가'..'힣') CHOSEONG[(ch - '가') / 588] else ch
                }.joinToString("")
            } else {
                null
            }
            fun rank(app: InstalledApp): Int? {
                val label = searchKey(app.label)
                // Korean aliases (삼성페이 for a "Samsung Wallet"
                // label etc.) rank like a label match.
                val aliases = DEFAULT_APP_ALIASES[app.packageName]
                    .orEmpty().map { searchKey(it) }
                return when {
                    label.startsWith(q) ||
                        aliases.any { it.startsWith(q) } -> 0
                    label.contains(q) ||
                        aliases.any { it.contains(q) } -> 1
                    choseongQuery != null &&
                        (choseongKey(app.label).contains(choseongQuery) ||
                            DEFAULT_APP_ALIASES[app.packageName]
                                .orEmpty().any {
                                    choseongKey(it).contains(choseongQuery)
                                }) -> 2
                    searchKey(app.packageName).contains(q) -> 3
                    else -> null
                }
            }
            val ranked = apps.mapNotNull { app ->
                rank(app)?.let { app to it }
            }.sortedWith(
                compareBy({ it.second }, { it.first.label.lowercase() }),
            )
            // 기본 허용(전화·메시지·삼성페이)은 미리 등록돼 있어
            // 검색 추가 후보가 아니다 (중복 전화 행 방지).
            val fresh = ranked.filter {
                it.first.packageName !in allowedPackages &&
                    !isDefaultAllowedPackage(it.first.packageName)
            }
            return AppSearchResult(
                matches = fresh.take(limit.coerceAtLeast(0)).map { it.first },
                totalMatches = fresh.size,
                alreadyAllowedMatches = ranked.size - fresh.size,
            )
        }

        fun normalizeInstalled(apps: List<InstalledApp>, ownPackage: String): List<InstalledApp> {
            val cleaned = apps.asSequence()
                .filter { it.packageName.isNotBlank() && it.packageName != ownPackage }
                .map {
                    InstalledApp(
                        label = it.label.trim().ifBlank { it.packageName }.take(60),
                        packageName = it.packageName.trim(),
                    )
                }
                .distinctBy { it.packageName }
                .toList()
            // 기본 허용(전화·메시지·삼성페이) 후보는 300개 절단에
            // 밀려나면 안 된다: 라벨 정렬 절단은 한글 라벨 앱을
            // 먼저 잘라 삼성페이가 목록에서 사라질 수 있었다
            // (2027-01-02 전수점검). 기본 후보를 먼저 확보한다.
            val defaults = cleaned.filter {
                isDefaultAllowedPackage(it.packageName)
            }
            val rest = cleaned
                .filter { !isDefaultAllowedPackage(it.packageName) }
                .sortedBy { it.label.lowercase() }
            return (defaults + rest).take(MAX_INSTALLED_APPS)
        }
    }
}
