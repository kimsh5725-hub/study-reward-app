package com.kimsh5725.studyreward

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.kimsh5725.studyreward.domain.AppUsage
import com.kimsh5725.studyreward.domain.DeviceAppPolicy
import com.kimsh5725.studyreward.domain.LocationPolicy
import com.kimsh5725.studyreward.domain.ManagedDevice
import com.kimsh5725.studyreward.domain.ParentHomeModel
import com.kimsh5725.studyreward.domain.RecordFilter
import com.kimsh5725.studyreward.sync.LocationSync
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Parent-home child device card body, split out of MainActivity
 * (2026-12-29): MainActivity.kt is at the 512KB push limit of the
 * dalto-chat-mcp route, and the redesigned card (location/battery
 * columns with a battery gauge, top-3 + other app-usage stacked
 * gauge with legend) would push it over. Data arrives as
 * parameters so no private MainActivity state is touched here.
 */
internal fun MainActivity.addHomeDeviceCardBody(
    deviceCard: LinearLayout,
    linked: List<ManagedDevice>,
    pairedCount: Int,
    locationLatest: Map<String, LocationSync.Latest?>,
    devicePolicies: Map<String, DeviceAppPolicy>,
    places: List<LocationSync.Place>,
    heartbeats: Map<String, Long>,
    deviceAppInfo: Map<String, String>,
    addressFor: (Double, Double) -> String?,
    onRing: (ManagedDevice) -> Unit,
) {
    // 기기 카드 본문 (2026-12-29 사용자 지적): 글자 줄만
    // 이어 붙이지 않는다. 제목·상단 헤더와 겹치는 기기
    // 이름 줄은 기기가 여럿일 때만 두고, 위치·배터리는
    // 나란한 두 칸(배터리는 게이지), 오늘 앱 사용은
    // 탑3+기타 누적 게이지와 범례로 보여준다. v0.10.129
    // 릴리즈 노트에 적힌 모습이 실제 코드에 없던 것을
    // 이번에 맞춘다.
    // The sync-delay badge lives at the top of the parent
    // home (showParentHome), not in this child device card:
    // the quota guard trips on the parent phone.
    linked.forEach { linkedDevice ->
        val fix = locationLatest[linkedDevice.id]
        // Battery comes from the device doc now (separate from
        // location, 2026-12-27); the location doc's copy is only
        // a fallback for a child build that predates the split.
        val devicePolicy = devicePolicies[linkedDevice.id]
        val batteryLevel = devicePolicy?.batteryLevel
            ?: fix?.batteryLevel
        val batteryCharging = if (devicePolicy?.batteryLevel != null) {
            devicePolicy.batteryCharging
        } else {
            fix?.batteryCharging ?: false
        }
        val batteryAtMs = if (devicePolicy?.batteryLevel != null) {
            devicePolicy.batteryUpdatedAtMs.takeIf { it > 0L }
                ?: fix?.recordedAtMs ?: 0L
        } else {
            fix?.recordedAtMs ?: 0L
        }
        fun clockLabel(atMs: Long): String {
            val sameDay = LocationPolicy.dayKey(atMs) ==
                LocationPolicy.dayKey(System.currentTimeMillis())
            return SimpleDateFormat(
                if (sameDay) "HH:mm" else "MM/dd HH:mm",
                Locale.KOREAN,
            ).format(Date(atMs))
        }
        if (linked.size > 1 || !linkedDevice.isPaired) {
            deviceCard.addView(
                text(
                    "${linkedDevice.name} · " +
                        (if (linkedDevice.deviceType == "tablet") {
                            "태블릿"
                        } else {
                            "휴대폰"
                        }) +
                        (if (linkedDevice.isPaired) {
                            ""
                        } else {
                            " · 연결 안 됨"
                        }),
                    13f, MainActivity.COLOR_INK, bold = true,
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                        .apply { topMargin = dp(10) }
                },
            )
        }
        // 위치 | 배터리 두 칸.
        val columns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { topMargin = dp(10) }
        }
        val placeName = fix?.let { f ->
            places.firstOrNull { place ->
                LocationPolicy.distanceM(
                    place.lat, place.lng, f.lat, f.lng,
                ) <= place.radiusM
            }?.name
        }
        // 장소 안이면 장소명, 밖이면 동 단위 주소. 주소는
        // 비동기 변환이라 처음엔 '주소 확인 중'으로 두고
        // 변환이 끝나면 홈을 다시 그린다.
        val where = when {
            fix == null -> "아직 없음"
            placeName != null -> placeName
            else -> addressFor(fix.lat, fix.lng) ?: "주소 확인 중"
        }
        val locationColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        locationColumn.addView(
            text("위치", 12f, MainActivity.COLOR_MUTED, bold = true),
        )
        locationColumn.addView(
            text(where, 16f, MainActivity.COLOR_INK, bold = true).apply {
                maxLines = 2
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { topMargin = dp(2) }
            },
        )
        locationColumn.addView(
            text(
                if (fix != null) {
                    "${clockLabel(fix.recordedAtMs)} 확인"
                } else {
                    "자녀 앱 업데이트·위치 수집 확인"
                },
                12f, MainActivity.COLOR_MUTED,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { topMargin = dp(2) }
            },
        )
        columns.addView(locationColumn)
        columns.addView(
            View(this).apply {
                setBackgroundColor(MainActivity.COLOR_BORDER)
                layoutParams = LinearLayout.LayoutParams(dp(1), -1)
                    .apply {
                        leftMargin = dp(14)
                        rightMargin = dp(14)
                    }
            },
        )
        val batteryColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        batteryColumn.addView(
            text("배터리", 12f, MainActivity.COLOR_MUTED, bold = true),
        )
        batteryColumn.addView(
            text(
                batteryLevel?.let { level ->
                    "$level%" + if (batteryCharging) " ⚡" else ""
                } ?: "아직 없음",
                16f, MainActivity.COLOR_INK, bold = true,
            ).apply {
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { topMargin = dp(2) }
            },
        )
        if (batteryLevel != null) {
            val level = batteryLevel.coerceIn(0, 100)
            val gauge = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = rounded(MainActivity.COLOR_TRACK, null, 999)
                layoutParams = LinearLayout.LayoutParams(-1, dp(10))
                    .apply { topMargin = dp(6) }
            }
            gauge.addView(
                View(this).apply {
                    background = rounded(
                        when {
                            level <= 20 -> MainActivity.COLOR_DANGER
                            level <= 50 -> 0xFFFF8A3D.toInt()
                            else -> MainActivity.COLOR_SUCCESS
                        },
                        null, 999,
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        0, -1, level.toFloat(),
                    )
                },
            )
            gauge.addView(
                View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0, -1, (100 - level).toFloat(),
                    )
                },
            )
            batteryColumn.addView(gauge)
        }
        batteryColumn.addView(
            text(
                listOfNotNull(
                    if (batteryCharging) "충전 중" else null,
                    if (batteryAtMs > 0L) {
                        "${clockLabel(batteryAtMs)} 확인"
                    } else {
                        null
                    },
                ).joinToString(" · ").ifBlank { "확인 기록 없음" },
                12f, MainActivity.COLOR_MUTED,
            ).apply {
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { topMargin = dp(4) }
            },
        )
        columns.addView(batteryColumn)
        deviceCard.addView(columns)
        // 마지막 확인·설치 버전·위치 권한/공유는 짧은 메타
        // 한 줄로. 잘리지 않게 줄바꿈을 허용한다.
        val lastBeatLabel = ParentHomeModel.lastHeartbeatLabel(
            heartbeats[linkedDevice.id],
            System.currentTimeMillis(),
        )
        val deviceInfoLine = listOfNotNull(
            if (lastBeatLabel != null) {
                "마지막 확인 $lastBeatLabel"
            } else if (linkedDevice.isPaired) {
                "마지막 확인 기록 없음"
            } else {
                null
            },
            deviceAppInfo[linkedDevice.id]
                ?.replace("설치 ", "")
                ?.replace("공유 허용 ", "공유 "),
        ).joinToString(" · ")
        if (deviceInfoLine.isNotBlank()) {
            deviceCard.addView(
                text(deviceInfoLine, 12f, MainActivity.COLOR_MUTED).apply {
                    maxLines = 3
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                        .apply { topMargin = dp(8) }
                },
            )
        }
        // 오늘 앱별 사용시간: 탑3+기타 누적 게이지 + 범례.
        // 탑3 영역 전체를 누르면 기록 탭 앱·사용으로 바로
        // 이동한다 (2026-12-29 사용자 요청). 자녀는 홈에서
        // 선택된 자녀(prefs)가 이 기기에 연결된 경우 그 자녀,
        // 아니면 이 기기에 연결된 첫 자녀로 정한다. 다자녀
        // 공유 기기에서 선택값이 비었을 때 singleOrNull()이
        // null이라 '기록 보기'가 눌러도 무반응이던 엣지 수정
        // (2026-12-29 제미나이 리뷰).
        val usageSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2)
            isClickable = true
            isFocusable = true
            contentDescription = "오늘 앱 사용 기록 보기"
            setOnClickListener {
                val selectedChildId = prefs().getString(
                    MainActivity.KEY_LAST_SELECTED_CHILD, null,
                )
                val childId = selectedChildId
                    ?.takeIf { it in linkedDevice.childIds }
                    ?: linkedDevice.childIds.firstOrNull()
                if (childId != null && !navDebounced()) {
                    goTab {
                        showChildHistory(
                            childId, filter = RecordFilter.USAGE,
                        )
                    }
                }
            }
        }
        deviceCard.addView(usageSection)
        val policy = devicePolicies[linkedDevice.id]
        val topUsage = policy?.let {
            AppUsage.top(it.appUsageSec, it.usageLabels(), limit = 3)
        }.orEmpty()
        val totalSec = policy?.appUsageSec?.values?.sum() ?: 0L
        val usageHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { topMargin = dp(12) }
        }
        usageHead.addView(
            text("오늘 앱 사용", 13f, MainActivity.COLOR_INK, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                maxLines = 1
            },
        )
        if (totalSec > 0L) {
            usageHead.addView(
                text(
                    "합계 ${AppUsage.durationLabel(totalSec)}",
                    12f, MainActivity.COLOR_MUTED,
                ).apply { maxLines = 1 },
            )
        }
        usageHead.addView(
            text(
                " 기록 보기 ›", 12f, MainActivity.COLOR_PRIMARY,
                bold = true,
            ).apply { maxLines = 1 },
        )
        usageSection.addView(usageHead)
        if (topUsage.isEmpty() || totalSec <= 0L) {
            usageSection.addView(
                text(
                    "앱별 사용시간은 자녀 기기 업데이트 후 쌓여요.",
                    12f, MainActivity.COLOR_MUTED,
                ).apply {
                    maxLines = 2
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                        .apply { topMargin = dp(4) }
                },
            )
        } else {
            val otherSec = (totalSec -
                topUsage.sumOf { it.seconds }).coerceAtLeast(0L)
            val segments = topUsage.map { it.label to it.seconds } +
                if (otherSec > 0L) {
                    listOf("기타" to otherSec)
                } else {
                    emptyList()
                }
            val segmentColors = listOf(
                0xFF3182F6.toInt(),
                0xFF00B386.toInt(),
                0xFFFF8A3D.toInt(),
                0xFFB0B8C1.toInt(),
            )
            val usageBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                background = rounded(MainActivity.COLOR_TRACK, null, 999)
                layoutParams = LinearLayout.LayoutParams(-1, dp(14))
                    .apply { topMargin = dp(6) }
            }
            segments.forEachIndexed { index, (_, seconds) ->
                usageBar.addView(
                    View(this).apply {
                        background = rounded(
                            segmentColors[
                                index % segmentColors.size
                            ],
                            null, 999,
                        )
                        layoutParams = LinearLayout.LayoutParams(
                            0, -1, seconds.toFloat(),
                        ).apply {
                            if (index > 0) leftMargin = dp(2)
                        }
                    },
                )
            }
            usageSection.addView(usageBar)
            segments.forEachIndexed { index, (label, seconds) ->
                val legendRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2)
                        .apply { topMargin = dp(4) }
                }
                legendRow.addView(
                    View(this).apply {
                        background = rounded(
                            segmentColors[
                                index % segmentColors.size
                            ],
                            null, 999,
                        )
                        layoutParams = LinearLayout.LayoutParams(
                            dp(10), dp(10),
                        ).apply { rightMargin = dp(8) }
                    },
                )
                legendRow.addView(
                    text(label, 12f, MainActivity.COLOR_INK).apply {
                        maxLines = 1
                        ellipsize =
                            android.text.TextUtils.TruncateAt.END
                        layoutParams =
                            LinearLayout.LayoutParams(0, -2, 1f)
                    },
                )
                legendRow.addView(
                    text(
                        AppUsage.durationLabel(seconds),
                        12f, MainActivity.COLOR_MUTED,
                    ).apply { maxLines = 1 },
                )
                usageSection.addView(legendRow)
            }
        }
        if (linkedDevice.isPaired && pairedCount != 1) {
            deviceCard.addView(
                compactButton("벨소리 울리기", heightDp = 44) {
                    onRing(linkedDevice)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(dp(118), dp(44))
                        .apply {
                            topMargin = dp(8)
                            gravity = Gravity.END
                        }
                },
            )
        }
    }
}
