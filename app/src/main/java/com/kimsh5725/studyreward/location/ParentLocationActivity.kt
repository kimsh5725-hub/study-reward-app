package com.kimsh5725.studyreward.location

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Address
import android.location.Geocoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.firestore.ListenerRegistration
import com.kimsh5725.studyreward.BuildConfig
import com.kimsh5725.studyreward.R
import com.kimsh5725.studyreward.SWIPE_HEADER_TAG
import com.kimsh5725.studyreward.SwipePage
import com.kimsh5725.studyreward.SwipePagerLayout
import com.kimsh5725.studyreward.SwipeSnapshots
import com.kimsh5725.studyreward.SwipeSpec
import com.kimsh5725.studyreward.swipePlaceholderPage
import com.kimsh5725.studyreward.diag.AuditLog
import com.kimsh5725.studyreward.domain.AppTheme
import com.kimsh5725.studyreward.domain.FamilyAdminState
import com.kimsh5725.studyreward.domain.LocationPolicy
import com.kimsh5725.studyreward.domain.SwipeTabsPolicy
import com.kimsh5725.studyreward.sync.FirebaseSync
import com.kimsh5725.studyreward.sync.LocationSync
import com.kimsh5725.studyreward.ui.applySystemBarInsets
import com.kimsh5725.studyreward.ui.applyThemeWindowBackground
import com.naver.maps.geometry.LatLng
import com.naver.maps.geometry.LatLngBounds
import com.naver.maps.map.CameraPosition
import com.naver.maps.map.CameraUpdate
import com.naver.maps.map.MapView
import com.naver.maps.map.NaverMap
import com.naver.maps.map.NaverMapOptions
import com.naver.maps.map.NaverMapSdk
import com.naver.maps.map.overlay.CircleOverlay
import com.naver.maps.map.overlay.Marker
import com.naver.maps.map.overlay.OverlayImage
import com.naver.maps.map.overlay.PolylineOverlay
import com.naver.maps.map.util.MarkerIcons
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Parent location tab: Naver map, dated route, per-device
 * collection switch and realtime request (stage 1), plus common
 * places (집·학교·학원) with per-child enter/exit alerts and the
 * recent event list (stage 2).
 */
class ParentLocationActivity : Activity() {

    private var settingsMode: Boolean = false

    // Parent theme tokens (same stored choice MainActivity uses);
    // this screen used to hard-code cream/blue, so a parent who
    // picked TOSS/KIDS saw the location tab ignore their theme.
    private val tokens: AppTheme.Tokens by lazy {
        AppTheme.parse(
            getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
                .getString(AppTheme.storageKey(parentRole = true), null),
        ).tokens(childRole = false)
    }
    private var mapFrame: FrameLayout? = null
    private var mapHome: LinearLayout? = null
    private var mapHomeIndex: Int = -1
    private var mapFullscreen = false
    private var fullscreenButton: Button? = null
    private var mapButtonsRow: LinearLayout? = null
    private var shellFrame: FrameLayout? = null
    // Pager area (above the bottom tab bar): the region the
    // swipe snapshot captures and the arrival cover fills.
    private var swipePager: View? = null
    // Covers over the fresh page/map while tiles load. Kept
    // until the map reports idle (tiles for the seeded camera
    // have had a chance to paint), not just getMapAsync:
    // revealing on ready showed a white, tile-less map for a
    // beat on every entry (2026-12-31 user video).
    private var arrivalCoverView: View? = null
    private var mapCoverView: View? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var realtimeRequestedAtMs: Long = 0L
    private var realtimeTimeout: Runnable? = null
    private var childId: String = ""
    private var childName: String = "자녀"
    // 가족 장소 (2026-12-26): every child, so a family place can
    // be added for all of them together from any child's screen.
    private var allChildIds: List<String> = emptyList()
    private var allChildNames: List<String> = emptyList()
    private var deviceIds: List<String> = emptyList()
    private var deviceNames: List<String> = emptyList()
    private var dayKey: String = LocationPolicy.dayKey(System.currentTimeMillis())

    private var mapView: MapView? = null
    private var naverMap: NaverMap? = null
    private val routeLines = mutableListOf<PolylineOverlay>()
    // RouteCamera (#213): the camera moves only on an explicit
    // request (first load, day change, stay selection), never on a
    // periodic redraw, so a hand-panned map stays where it was put.
    private var cameraMoveRequested = true
    private var routeLoaded = false
    // v0.10.223: load failure must not read as "no records".
    private var routeError: String? = null
    // Same-day route fetch already in flight: coalesce the
    // refresh bursts from latest/event listeners instead of
    // re-reading up to 1,000 points per burst.
    private var routeFetchDay: String? = null
    private var routeFetchPending = false
    // Carry-over routes (previous days) change rarely; reuse
    // each day for 5 minutes. Cache key is "$childId:$day" so
    // switching children never reuses another child's route.
    private val carryRouteCache = mutableMapOf<
        String, Pair<Long, List<LocationSync.Point>>>()
    // Bumped on every refresh so a stale sequential carry walk
    // (day/child changed mid-flight) stops instead of writing
    // into the new screen.
    private var carryWalkToken = 0
    private var selectedStayStartMs: Long = -1L
    // 세션 카드 주소 변환 (v0.10.86): 약 100m 격자 캐시 +
    // 한 번에 하나씩 순차 변환해 지오코더 스로틀을 피한다.
    // 값 ""는 변환 실패 표시(같은 화면에서 무한 재시도 방지).
    private val stayAddressCache = mutableMapOf<String, String>()
    private val stayAddressQueue = mutableListOf<Pair<Double, Double>>()
    private val stayAddressQueued = mutableSetOf<String>()
    private var stayAddressRunning = false
    private val markers = mutableListOf<Marker>()
    // 핀 기본 크기(dp): 줌 배율을 곱해 다시 그릴 때 쓴다.
    private val pinBaseSizes = mutableMapOf<Marker, Pair<Int, Int>>()
    // 장소명만 남길 때 쓰는 1x1 투명 아이콘 (icon=null은
    // 기본 초록 마커로 돌아가서 핀이 다시 생긴다).
    private val transparentIcon: OverlayImage by lazy {
        OverlayImage.fromBitmap(
            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888),
        )
    }
    // Per-device collection config (수집 on/off + 조회 주기·
    // 배터리 설정), loaded by buildSwitches; the location tab
    // reads the interval for its status line and pin numbering.
    private var configsByDevice: Map<String, LocationSync.Config> =
        emptyMap()
    // 기기별 설정 저장 직렬화 (2026-12-28): 저장 중 스위치를
    // 비활성화하면 이동 애니메이션이 저장 끝까지 끊기고 마지막에
    // 진동이 왔다. 비활성화 대신 저장을 한 건씩 순서대로 처리하고,
    // 그 사이 들어온 변경은 최신 설정에 이어서 적용한다.
    private val savingDeviceIds = mutableSetOf<String>()
    private val pendingConfigSaves = mutableMapOf<
        String,
        Pair<
            (LocationSync.Config) -> LocationSync.Config,
            (Boolean) -> Unit,
            >,
        >()
    private val revertingToggleIds = mutableSetOf<String>()
    // 설정을 불러오는 동안 사용자가 먼저 바꾼 기기 (2026-12-28):
    // 뒤늦게 도착한 서버값이 방금 바꾼 값을 되돌리면 안 된다.
    private val dirtyConfigDeviceIds = mutableSetOf<String>()

    /**
     * 마지막으로 확인한 기기별 수집 설정 캐시 (2026-12-28).
     * 서버에서 불러오기 전 기본값(꺼짐)이 먼저 그려졌다가
     * 켜짐으로 바뀌는 깜빡임을 막으려고, 화면을 그릴 때
     * 캐시값을 먼저 보여주고 서버값이 오면 맞춘다.
     */
    private fun cachedConfig(deviceId: String): LocationSync.Config? {
        val prefs = getSharedPreferences(
            "parent_settings", Context.MODE_PRIVATE,
        )
        val prefix = "location_config_cache_$deviceId"
        if (!prefs.contains(prefix + "_enabled")) return null
        val defaults = LocationPolicy.CollectionSettings()
        return LocationSync.Config(
            enabled = prefs.getBoolean(prefix + "_enabled", false),
            settings = LocationPolicy.CollectionSettings(
                intervalMinutes = prefs.getInt(
                    prefix + "_interval", defaults.intervalMinutes,
                ),
                batterySaverEnabled = prefs.getBoolean(
                    prefix + "_battery_saver",
                    defaults.batterySaverEnabled,
                ),
                lowBatteryThresholdPercent = prefs.getInt(
                    prefix + "_battery_threshold",
                    defaults.lowBatteryThresholdPercent,
                ),
                lowBatteryIntervalMinutes = prefs.getInt(
                    prefix + "_battery_interval",
                    defaults.lowBatteryIntervalMinutes,
                ),
            ).normalized(),
        )
    }

    private fun cacheConfig(
        deviceId: String,
        config: LocationSync.Config,
    ) {
        val prefix = "location_config_cache_$deviceId"
        getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
            .edit()
            .putBoolean(prefix + "_enabled", config.enabled)
            .putInt(
                prefix + "_interval", config.settings.intervalMinutes,
            )
            .putBoolean(
                prefix + "_battery_saver",
                config.settings.batterySaverEnabled,
            )
            .putInt(
                prefix + "_battery_threshold",
                config.settings.lowBatteryThresholdPercent,
            )
            .putInt(
                prefix + "_battery_interval",
                config.settings.lowBatteryIntervalMinutes,
            )
            .apply()
    }
    private val circles = mutableListOf<CircleOverlay>()
    private var places: List<LocationSync.Place> = emptyList()
    private var placeEvents: List<LocationSync.PlaceEvent> = emptyList()
    private var pendingCoord: LatLng? = null
    private var routePoints: List<LocationSync.Point> = emptyList()
    // 전날부터 이어진 첫 체류의 시작(달토끼 carryInDays,
    // 최대 14일 역추적). 이전 날짜 경로를 어제부터 하루씩
    // 순차로 읽어 LocationPolicy.carryInDays로 계산한다.
    private var carryStartMs: Long? = null
    private var carryDaysBack = 0
    // Previous days' raw points in walk order (yesterday
    // first), kept so a late places arrival can recompute
    // carryStartMs from the same data without re-reading.
    private var carryPrevPoints: List<List<LocationSync.Point>> =
        emptyList()
    private var latestByDevice: Map<String, LocationSync.Latest?> = emptyMap()
    private val listeners = mutableListOf<ListenerRegistration>()

    private lateinit var statusView: TextView
    private lateinit var dayView: TextView
    private var nextDayArrow: TextView? = null
    private lateinit var routeList: LinearLayout
    private lateinit var switchesBox: LinearLayout
    private lateinit var placesBox: LinearLayout
    private lateinit var eventsBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsMode = intent.getBooleanExtra(EXTRA_SETTINGS_MODE, false)
        // 상태바·하단 시스템 바까지 테마 배경으로 (하단 탭 바와
        // 이어져 보이게, 2026-12-26 하단 버튼 테마 미적용 지적).
        // edge-to-edge에서는 window 배경까지 칠해야 상단바 뒤가
        // 테마 색으로 바뀐다 (2026-12-27).
        applyThemeWindowBackground(tokens.bg)
        // Same system-bar insets as MainActivity: without them
        // this window's pager area was taller than Main's by the
        // status+navigation bar heights, so swipe snapshots of
        // the neighbouring pages never lined up in height with
        // the page on screen (2026-12-30 user report: 업데이트해도
        // 높이 안맞아, 잔상은 없어졌어). The root padding below
        // therefore no longer adds the status-bar height itself.
        applySystemBarInsets()
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        childId = intent.getStringExtra(EXTRA_CHILD_ID).orEmpty()
        childName = intent.getStringExtra(EXTRA_CHILD_NAME) ?: "자녀"
        deviceIds = intent.getStringArrayExtra(EXTRA_DEVICE_IDS)?.toList().orEmpty()
        deviceNames = intent.getStringArrayExtra(EXTRA_DEVICE_NAMES)?.toList().orEmpty()
        allChildIds = intent.getStringArrayExtra(EXTRA_ALL_CHILD_IDS)
            ?.toList()?.filter { it.isNotBlank() }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(childId).filter { it.isNotBlank() }
        allChildNames = intent.getStringArrayExtra(EXTRA_ALL_CHILD_NAMES)
            ?.toList().orEmpty()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // L20: 설정-위치는 다른 설정 분류(MainActivity
            // screenLayout dp14 + subHeader)와 같은 상단 여백·
            // 헤더 높이를 써야 탭 줄이 위아래로 틀어지지 않는다.
            // 상태바 높이는 applySystemBarInsets가 콘텐츠 프레임
            // 패딩으로 이미 반영하므로 여기서 더하지 않는다
            // (2026-12-30 스와이프 높이 불일치 수정).
            setPadding(
                dp(16),
                dp(14),
                dp(16), dp(24),
            )
            setBackgroundColor(tokens.bg)
        }
        if (settingsMode) {
            // L20: 다른 설정 분류와 같은 ‹ + 가운데 '설정' 헤더,
            // 그 아래 상단 탭, 설명은 탭 아래. 예전에는 '위치
            // 설정' 큰 제목 + 설명 + 탭 순서라 위치 탭을 누르면
            // 탭 줄 높이가 다른 분류와 틀어졌다.
            root.addView(settingsHeader())
            root.addView(settingsTopTabs())
            // 설명은 다른 설정 탭처럼 ? 아이콘을 눌렀을 때만
            // 보여준다 (#247). 메뉴에는 제목·스위치만 남긴다.
        } else {
            // 기록·설정 탭과 같은 가운데 타이틀 (2026-12-27:
            // 위치만 왼쪽 큰 제목이라 달라 보였고, 문구도
            // '나은이 위치'로 맞춰 달라는 요청). 뒤로가기 ‹는
            // 하단 탭이 있는 최상위 화면이라 두지 않는다.
            root.addView(locationHeader())
            // 타이틀 아래 설명 문구는 두지 않는다 (2026-12-27 user:
            // '나은이 위치' 아래 텍스트 지워달라는 요청).
        }

        // 기록 탭 날짜 줄과 같은 모양 (2026-12-27 user: 네모 버튼
        // 싫고 기록 탭과 통일감 없음): 배경 없이 ‹ yyyy-MM-dd ›,
        // 우측 작은 오늘 텍스트. 날짜를 누르면 달력.
        val dayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun dayArrow(label: String, desc: String, action: () -> Unit) =
            text(label, 22f, bold = true, center = true).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                contentDescription = desc
                setOnClickListener { action() }
            }
        // Left spacer balances the 오늘 button so the date group
        // sits in the middle, same as the 기록 date bar.
        dayRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(72), 1)
        })
        dayRow.addView(dayArrow("‹", "전날 위치 보기") { shiftDay(-1) })
        dayView = text(dayKey, 17f, bold = true, center = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            gravity = Gravity.CENTER
            maxLines = 1
            isClickable = true
            isFocusable = true
            contentDescription = "날짜를 눌러 달력에서 고르기"
            setOnClickListener { pickDay() }
        }
        dayRow.addView(dayView)
        val nextArrow = dayArrow("›", "다음날 위치 보기") { shiftDay(1) }
        nextDayArrow = nextArrow
        dayRow.addView(nextArrow)
        dayRow.addView(
            text("오늘", 14f, center = true, color = tokens.muted).apply {
                layoutParams = LinearLayout.LayoutParams(dp(72), dp(44))
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                contentDescription = "오늘 위치 보기"
                setOnClickListener {
                    dayKey = LocationPolicy.dayKey(
                        System.currentTimeMillis(),
                    )
                    refreshRoute()
                }
            },
        )
        // L17: 실시간 위치 찾기는 날짜 줄이 아니라 지도 위 플로팅
        // 버튼으로 옮겼다 (addMapView).
        if (!settingsMode) root.addView(dayRow.withBottom(10))

        statusView = text("위치를 불러오는 중…", 15f).withBottom(10)
        if (!settingsMode) root.addView(statusView)

        // 중간 지도: 날짜 줄 아래, 위치 로그 위.
        if (!settingsMode) {
            if (BuildConfig.NAVER_MAP_KEY_ID.isBlank()) {
                root.addView(
                    cardText(
                        "지도 키가 이 빌드에 들어 있지 않아 지도를 표시할 수 없어요. " +
                            "아래 목록과 실시간 요청은 그대로 쓸 수 있어요.",
                    ),
                )
                // 지도가 없으면 플로팅 버튼을 얹을 곳이 없어 여기에 둔다.
                root.addView(
                    smallButton("◎ 실시간 위치 찾기") { requestRealtime() }
                        .withBottom(10),
                )
            } else {
                addMapView(root, savedInstanceState, alreadyStarted = false)
            }
        }

        if (!settingsMode) {
            // Reliable outside-map swipe zone (2026-12-30 user
            // report: 위치 스와이프 미반영으로 보임). The map owns
            // horizontal drags for panning and the header/date
            // strip is thin, so give the page a labelled strip
            // right under the map that always pages.
            root.addView(
                text(
                    "‹  밀어서 탭 이동  ›", 12f,
                    color = tokens.muted, center = true,
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(32))
                    gravity = Gravity.CENTER
                    contentDescription = "밀어서 탭 이동"
                },
            )
        }

        if (settingsMode) root.addView(
            sectionTitleWithHelp(
                "기기별 위치 수집",
                "기기별 위치 수집",
                "기기마다 수집을 켜고 끌 수 있어요. 부모가 여기서 " +
                    "켜고, 자녀 기기 설정에서 위치 공유도 허용해야 " +
                    "기록이 쌓여요. 둘 중 하나라도 끄면 수집이 " +
                    "멈춰요.\n\n" +
                    "위치는 머물 때 기본 15분, 걸을 때 2분, 차량 " +
                    "이동 중 1분, 충전 중 차량은 30초 간격으로 " +
                    "기록돼요. 머물 때 간격은 기기별 조회 주기에서 " +
                    "바꿀 수 있어요.\n\n" +
                    "배터리 잔량 기반 조절: 자녀 기기 배터리 잔량이 " +
                    "기준 이하이고 충전 중이 아니면, 머물 때 조회 " +
                    "주기를 아래 값으로 늘려 배터리를 아껴요. 걸을 " +
                    "때 2분·차량 1분·충전 중 차량 30초 간격은 " +
                    "그대로예요.",
            ),
        )
        switchesBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (settingsMode) View.VISIBLE else View.GONE
        }
        root.addView(switchesBox.withBottom(14))

        if (settingsMode) root.addView(
            sectionTitleWithHelp(
                "장소 · 입출입 알림",
                "장소 · 입출입 알림",
                "'+ 장소 추가'를 누르면 팝업 지도가 열려요. 거기서 " +
                    "좌표를 찍고 반경·이름과 입문·출문 알림을 정해 " +
                    "등록하세요. 표의 행을 누르면 수정할 수 있고, " +
                    "현재 설정은 ON(초록)/OFF(빨강)로 보여요.\n\n" +
                    "가족 장소: 켜면 모든 자녀에게 함께 추가돼, " +
                    "어느 자녀든 그 장소에 도착·출발하면 부모 모두 " +
                    "알림 대상이 돼요. 끄면 지금 보고 있는 자녀만 " +
                    "대상이에요. 집처럼 자녀 모두에게 같은 장소에 " +
                    "쓰면 편해요.\n\n" +
                    "입출입 알림 받기는 부모 각자의 개인 설정이에요. " +
                    "기본으로 켜져 있고, 한쪽 부모가 꺼도 다른 쪽 " +
                    "알림에는 영향이 없어요.",
            ),
        )
        val alertRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(tokens.card)
        }
        // ?는 박스 밖 '장소 · 입출입 알림' 제목 옆 하나로 통합
        // (2026-12-28 사용자 지적: 박스 안 ? 누락).
        alertRow.addView(
            text("입출입 알림 받기", 16f).weighted(1f),
        )
        val alertToggle = Switch(this).apply {
            themeSwitch(this)
            setTextColor(tokens.ink)
            isChecked = ParentPlaceAlerts.enabled(this@ParentLocationActivity)
            contentDescription = "입출입 알림 받기"
        }
        alertToggle.setOnCheckedChangeListener { _, checked ->
            if (checked &&
                android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    7201,
                )
            }
            ParentPlaceAlerts.setEnabled(this, checked)
            audit(
                if (checked) "입출입 알림 켜기" else "입출입 알림 끄기",
                "이 기기에서 장소 도착·출발 알림 받기",
            )
            Toast.makeText(
                this,
                if (checked) {
                    "입출입 알림을 켰어요. 알림 표시가 떠 있는 동안 받아요."
                } else {
                    "입출입 알림을 껐어요."
                },
                Toast.LENGTH_LONG,
            ).show()
        }
        alertRow.addView(alertToggle)
        if (settingsMode) root.addView(alertRow.withBottom(8))
        placesBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (settingsMode) View.VISIBLE else View.GONE
        }
        root.addView(placesBox.withBottom(8))
        if (settingsMode) root.addView(
            button("+ 장소 추가") { showPlacePopup() }.withBottom(14),
        )
        // 입출입 기록은 기록 탭 위치 하위탭으로 옮겼다 (2026-12-26).
        // 위치 탭은 날짜 → 지도 → 위치 로그(세션)만 남긴다.
        eventsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            }
        root.addView(eventsBox)

        if (!settingsMode) root.addView(
            sectionTitleWithHelp(
                "위치 로그",
                "위치 로그",
                "위치는 머물 때 기본 15분, 걸을 때 2분, 차량 " +
                    "이동 중 1분, 충전 중 차량은 30초 간격으로 " +
                    "기록돼요. 머물 때 간격은 설정-위치의 기기별 " +
                    "조회 주기에서 바꿀 수 있어요.\n\n" +
                    "15분 이상 머문 곳은 번호 핀으로 표시되고, " +
                    "아래 목록에서 구간을 누르면 지도가 그 위치로 " +
                    "이동해요.",
            ),
        )
        routeList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (settingsMode) View.GONE else View.VISIBLE
        }
        root.addView(routeList)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(tokens.bg)
        }
        // Swipe between tabs (2026-12-29): neighbours live in
        // MainActivity, so they slide in as labelled placeholders
        // and commit through openMainTab, exactly like the tab
        // taps. Drags starting on the map never page (MapView is
        // a guarded view in SwipePagerLayout); swipe from the
        // header/date/list area instead. Fullscreen map overlays
        // this column, so it is unaffected.
        // Neighbours live in MainActivity, so every commit here
        // leaves this window: keepPreviewOnCommit keeps the
        // settled placeholder up until MainActivity covers this
        // window instead of flashing the location page back
        // (위치 스와이프 깜빡임, 2026-12-29). Skeleton shapes
        // match the real pages' header/tab rows.
        fun placeholder(
            key: String,
            label: String,
            headerLabel: String,
            tabLabels: List<String>,
            selectedTab: Int,
            bodyOnly: Boolean = false,
        ): View =
            // The neighbour's last-seen snapshot slides in
            // with its content, like every in-window tab; the
            // skeleton is only for a page not visited yet in
            // this process (SwipeSnapshots, 2026-12-29 user
            // report: 위치에서 나올 때 빈 페이지에서 다시 그려짐).
            SwipeSnapshots.previewView(
                this, key,
                if (key == SwipeTabsPolicy.SETTINGS_COMMON) {
                    null
                } else {
                    childId
                },
            ) ?: swipePlaceholderPage(
                this, label, "놓으면 열려요",
                bg = tokens.bg, ink = tokens.ink,
                muted = tokens.muted, card = tokens.card,
                // 설정 내부 탭: body-only skeleton under the
                // fixed header/tab bar (2026-12-30 user video).
                tabLabels = if (bodyOnly) null else tabLabels,
                selectedTab = selectedTab,
                headerLabel = if (bodyOnly) "" else headerLabel,
                skeleton = "list",
            )
        val settingsTabs =
            listOf("시간", "문항", "보상", "위치", "공통")
        // 설정-위치 header split (below) needs the title/tab
        // rows on top of root; without them the 내부 탭
        // neighbours preview and slide as whole pages instead
        // of losing their header (2026-12-30 Gemini review).
        val hasFixedHeader = settingsMode && root.childCount > 2
        val swipeSpec = if (settingsMode) {
            SwipeSpec(
                prev = SwipePage(
                    "용돈 보상",
                    {
                        placeholder(
                            SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE,
                            "용돈 보상", "설정", settingsTabs, 2,
                            bodyOnly = hasFixedHeader,
                        )
                    },
                    keepPreviewOnCommit = true,
                    bodyOnly = hasFixedHeader,
                ) { openMainTab("settings_reward_allowance") },
                next = SwipePage(
                    "공통",
                    {
                        placeholder(
                            SwipeTabsPolicy.SETTINGS_COMMON,
                            "공통", "설정", settingsTabs, 4,
                            bodyOnly = hasFixedHeader,
                        )
                    },
                    keepPreviewOnCommit = true,
                    bodyOnly = hasFixedHeader,
                ) { openMainTab("settings_common") },
            )
        } else {
            SwipeSpec(
                prev = SwipePage(
                    "기록",
                    {
                        placeholder(
                            SwipeTabsPolicy.RECORD_LOCATION,
                            "기록", "기록",
                            listOf(
                                "학습·풀이", "보너스·감점",
                                "앱·사용", "위치",
                            ),
                            3,
                        )
                    },
                    keepPreviewOnCommit = true,
                ) { openMainTab("history_location") },
                next = SwipePage(
                    "설정",
                    {
                        placeholder(
                            SwipeTabsPolicy.SETTINGS_TIME,
                            "설정", "설정", settingsTabs, 0,
                        )
                    },
                    keepPreviewOnCommit = true,
                ) { openMainTab("settings_time") },
            )
        }
        // 설정-위치: pin the 설정 header/tab bar above the body
        // like the other 설정 screens, so an 내부 탭 swipe
        // slides only the body (2026-12-30 user video). The
        // 위치 tab itself keeps the whole-page slide.
        val fixedHeader = if (hasFixedHeader) {
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(tokens.bg)
                tag = SWIPE_HEADER_TAG
                setPadding(
                    root.paddingLeft, root.paddingTop,
                    root.paddingRight, 0,
                )
                repeat(2) {
                    val row = root.getChildAt(0)
                    root.removeViewAt(0)
                    addView(row)
                }
            }.also {
                root.setPadding(
                    root.paddingLeft, 0,
                    root.paddingRight, root.paddingBottom,
                )
            }
        } else {
            null
        }
        val scrollColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(tokens.bg)
            addView(
                ScrollView(this@ParentLocationActivity)
                    .apply { addView(root) },
                LinearLayout.LayoutParams(-1, 0, 1f),
            )
        }
        val pager = SwipePagerLayout(
            this, scrollColumn, swipeSpec, tokens.bg, fixedHeader,
        )
        swipePager = pager
        val pagerFrame = FrameLayout(this).apply {
            addView(pager, FrameLayout.LayoutParams(-1, -1))
        }
        // Arrival cover: the last-seen location page stays on
        // screen while the map and route reload underneath,
        // instead of this page redrawing from blank on every
        // entry (2026-12-29 user report). It is cut away once the
        // real content has had a moment to land; the safety
        // delay is the same either way, so a slow load simply
        // reveals the page as it is then.
        SwipeSnapshots.bitmapFor(
            if (settingsMode) {
                SwipeTabsPolicy.SETTINGS_LOCATION
            } else {
                SwipeTabsPolicy.PARENT_LOCATION
            },
            childId,
            this,
        )?.let { bitmap ->
            val cover = SwipeSnapshots.imageView(this, bitmap)
            arrivalCoverView = cover
            pagerFrame.addView(
                cover, FrameLayout.LayoutParams(-1, -1),
            )
            // No fade-out (see SwipeTabs arrival cover):
            // fading showed snapshot and real page doubled.
            // Removed early by removeMapCovers() once the map
            // is idle; this is only the safety timeout. The
            // old fixed 300ms cut revealed the still-blank
            // map underneath (2026-12-31 user video).
            cover.postDelayed({
                (cover.parent as? ViewGroup)?.removeView(cover)
                if (arrivalCoverView === cover) {
                    arrivalCoverView = null
                }
            }, if (settingsMode) 700L else 2500L)
        }
        column.addView(
            pagerFrame,
            LinearLayout.LayoutParams(-1, 0, 1f),
        )
        column.addView(bottomNavBar())
        val shell = FrameLayout(this).apply {
            setBackgroundColor(tokens.bg)
            addView(
                column,
                FrameLayout.LayoutParams(-1, -1),
            )
        }
        shellFrame = shell
        setContentView(shell)

        if (childId.isBlank() || deviceIds.isEmpty()) {
            statusView.text =
                "연결된 자녀 기기가 없어요. 먼저 자녀 기기를 페어링해 주세요."
        } else {
            LocationSync.cleanupOldPoints(this)
            buildSwitches()
            listenLatestAndRequests()
            listenPlacesAndEvents()
            // Restart the alert listener if it was left on (e.g.
            // after an app update or reboot killed the service).
            ParentPlaceAlerts.startIfEnabled(this)
            refreshRoute()
        }
    }

    override fun onStart() {
        super.onStart()
        mapView?.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView?.onResume()
        // Returning to an already-created location screen used
        // to keep the route from when it was first built, so
        // the map lagged behind place alerts (2026-12-30).
        // Re-fetch today's route on every resume.
        if (!settingsMode && childId.isNotBlank() &&
            dayKey == LocationPolicy.dayKey(
                System.currentTimeMillis(),
            )
        ) {
            refreshRoute()
        }
        // Refresh the swipe snapshot once the map tiles and
        // route have landed, and again after slower async
        // lists, so the next entry slides in current content
        // (SwipeSnapshots). Captures are skipped once this
        // window is leaving. The first capture must be early:
        // a quick in-and-out swipe visit (<2s) used to leave
        // no snapshot at all -- onPause capture is skipped
        // while a swipe commit is in flight, and PixelCopy
        // after finish() often never lands -- so the next
        // entry slid the grey skeleton in again (2026-12-31
        // user video). captureSwipeSnapshot itself skips
        // while the tile cover is still up, so an early
        // attempt cannot store a blank map.
        listOf(900L, 1600L, 3000L, 5000L).forEach { delay ->
            window.decorView.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    captureSwipeSnapshot()
                }
            }, delay)
        }
    }

    override fun onPause() {
        // Last chance to snapshot the page as the user leaves
        // it (scroll position, selected day, map camera).
        captureSwipeSnapshot()
        mapView?.onPause()
        super.onPause()
    }

    private fun captureSwipeSnapshot() {
        val pager = swipePager ?: return
        if (childId.isBlank() || mapFullscreen) return
        // Never store the tile-loading cover (solid colour on
        // the first visit) as the page snapshot.
        if (mapCoverView?.parent != null) return
        if (!settingsMode && naverMap == null) return
        if ((pager as? SwipePagerLayout)?.isSwipeInFlight ==
            true
        ) {
            return
        }
        val pageKey = if (settingsMode) {
            SwipeTabsPolicy.SETTINGS_LOCATION
        } else {
            SwipeTabsPolicy.PARENT_LOCATION
        }
        SwipeSnapshots.captureWindow(
            this, pager, pageKey, childId,
        )
        // Map-only snapshot: the next entry covers the fresh
        // MapView with the last-seen map image instead of a
        // solid colour while tiles load (2026-12-31 user:
        // 여전히 지도 늦게떠).
        mapFrame?.let { frame ->
            if (frame.width > 0 && frame.height > 0) {
                SwipeSnapshots.captureWindow(
                    this, frame,
                    SwipeSnapshots.mapKey(pageKey), childId,
                )
            }
        }
    }

    override fun onStop() {
        mapView?.onStop()
        super.onStop()
    }

    override fun onDestroy() {
        realtimeTimeout?.let { mainHandler.removeCallbacks(it) }
        listeners.forEach { it.remove() }
        listeners.clear()
        mapView?.onDestroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        mapView?.onSaveInstanceState(outState)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView?.onLowMemory()
    }

    private fun buildSwitches() {
        switchesBox.removeAllViews()
        deviceIds.forEachIndexed { index, deviceId ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(12))
                background = rounded(tokens.card)
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val label = text(
                deviceNames.getOrNull(index) ?: "자녀 기기 ${index + 1}",
                16f,
            )
            val labelBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            labelBox.addView(label)
            val versionLabel = text(
                "설치 버전 확인 중…", 13f, color = tokens.muted,
            )
            labelBox.addView(versionLabel)
            row.addView(labelBox.weighted(1f))
            FirebaseSync.fetchDeviceAppInfo(this) { info ->
                versionLabel.text = info[deviceId]
                    ?: "설치 버전 정보 없음 (새 버전에서 알려요)"
            }
            val cached = configsByDevice[deviceId] ?: cachedConfig(deviceId)
            if (cached != null) {
                configsByDevice = configsByDevice + (deviceId to cached)
            }
            val toggle = Switch(this).apply {
                themeSwitch(this)
                setTextColor(tokens.ink)
                // 캐시값이 있으면 처음부터 그 값으로 그리고 바로
                // 쓸 수 있게 한다. 없으면 꺼짐 기본값을 보여주지
                // 않도록 불러올 때까지 숨긴다 (2026-12-28).
                isChecked = cached?.enabled ?: false
                jumpDrawablesToCurrentState()
                isEnabled = cached != null
                visibility = if (cached == null) {
                    View.INVISIBLE
                } else {
                    View.VISIBLE
                }
                // 애니메이션 끝 진동 제거 (2026-12-28 사용자 요청).
                isHapticFeedbackEnabled = false
                contentDescription = "${label.text} 위치 수집"
            }
            row.addView(toggle)
            card.addView(row)
            // 조회 주기·배터리 설정 (2026-12-27): 동선과 같은
            // 기본 주기 선택지(10/15/20/30/60분)에, 배터리
            // 잔량이 기준 이하일 때 기본 주기를 늘리는 설정을
            // 더한다. 기기별로 저장돼 자녀 기기 수집에 반영된다.
            val settingsBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (cached == null) {
                    View.GONE
                } else {
                    View.VISIBLE
                }
            }
            card.addView(settingsBox)
            if (cached != null) {
                renderCollectionSettings(settingsBox, deviceId)
            }
            switchesBox.addView(card.withBottom(8))
            LocationSync.fetchConfig(this, deviceId) { config ->
                if (config == null) {
                    if (cached == null) {
                        toggle.isEnabled = false
                    }
                    statusView.text =
                        "수집 설정을 불러오지 못했어요. 네트워크를 확인해 주세요."
                } else if (deviceId in dirtyConfigDeviceIds) {
                    dirtyConfigDeviceIds.remove(deviceId)
                } else {
                    cacheConfig(deviceId, config)
                    configsByDevice = configsByDevice + (deviceId to config)
                    toggle.isChecked = config.enabled
                    toggle.jumpDrawablesToCurrentState()
                    toggle.visibility = View.VISIBLE
                    toggle.isEnabled = true
                    settingsBox.visibility = View.VISIBLE
                    renderCollectionSettings(settingsBox, deviceId)
                    updateLatestStatus()
                    if (routeLoaded) {
                        renderRouteList()
                        drawRoute()
                    }
                }
            }
            toggle.setOnCheckedChangeListener { _, checked ->
                if (!toggle.isEnabled) return@setOnCheckedChangeListener
                // 스위치 이동 애니메이션 없이 바로 바뀐다.
                toggle.jumpDrawablesToCurrentState()
                if (deviceId in revertingToggleIds) {
                    return@setOnCheckedChangeListener
                }
                saveConfig(
                    deviceId,
                    { it.copy(enabled = checked) },
                ) { ok ->
                    if (!ok) {
                        revertingToggleIds.add(deviceId)
                        toggle.isChecked = !checked
                        toggle.jumpDrawablesToCurrentState()
                        revertingToggleIds.remove(deviceId)
                    }
                    if (ok) {
                        audit(
                            if (checked) {
                                "위치 수집 켜기"
                            } else {
                                "위치 수집 끄기"
                            },
                            label.text.toString(),
                        )
                    }
                    if (ok && checked) {
                        statusView.text =
                            "수집을 켰어요. 자녀 기기 설정에서 위치 공유 허용도 켜 주세요."
                    }
                }
            }
        }
    }

    /**
     * Save one device config without disabling the switch.
     * [transform] is applied to the latest saved config when the
     * save actually runs, so a toggle flipped while an earlier
     * save is in flight cannot revert 조회 주기·배터리 설정 (and
     * vice versa). Saves for one device run one at a time;
     * pending changes compose in order, none is dropped.
     */
    private fun saveConfig(
        deviceId: String,
        transform: (LocationSync.Config) -> LocationSync.Config,
        onDone: (Boolean) -> Unit = {},
    ) {
        dirtyConfigDeviceIds.add(deviceId)
        if (deviceId in savingDeviceIds) {
            // Compose with any already-pending change instead of
            // overwriting it: flipping a second setting while a
            // save is in flight must not drop the first pending
            // one (2026-12-28 Gemini review).
            val existing = pendingConfigSaves[deviceId]
            pendingConfigSaves[deviceId] = if (existing == null) {
                transform to onDone
            } else {
                val prevTransform = existing.first
                val prevDone = existing.second
                ({ cfg: LocationSync.Config ->
                    transform(prevTransform(cfg))
                }) to { ok: Boolean ->
                    prevDone(ok)
                    onDone(ok)
                }
            }
            return
        }
        savingDeviceIds.add(deviceId)
        val config = transform(
            configsByDevice[deviceId] ?: LocationSync.Config(),
        )
        LocationSync.setConfig(this, deviceId, config) { result ->
            savingDeviceIds.remove(deviceId)
            if (result.ok) {
                configsByDevice = configsByDevice + (deviceId to config)
                cacheConfig(deviceId, config)
            }
            Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
            onDone(result.ok)
            val pending = pendingConfigSaves.remove(deviceId)
            if (pending != null) {
                val latest = configsByDevice[deviceId]
                    ?: LocationSync.Config()
                if (pending.first(latest) == latest) {
                    pending.second(true)
                } else {
                    saveConfig(deviceId, pending.first, pending.second)
                }
            }
        }
    }

    /**
     * 조회 주기·배터리 잔량 기반 설정 for one device. Every
     * change saves the whole config at once; a failed save
     * re-renders from the last stored config.
     */
    private fun renderCollectionSettings(
        box: LinearLayout,
        deviceId: String,
    ) {
        box.removeAllViews()
        val config = configsByDevice[deviceId] ?: LocationSync.Config()
        val settings = config.settings
        fun save(next: LocationPolicy.CollectionSettings) {
            saveConfig(
                deviceId,
                { it.copy(settings = next.normalized()) },
            ) { ok ->
                if (ok) {
                    val s = next.normalized()
                    audit(
                        "위치 조회 설정 변경",
                        "조회 주기 ${s.intervalMinutes}분 · " +
                            if (s.batterySaverEnabled) {
                                "배터리 ${s.lowBatteryThresholdPercent}% " +
                                    "이하 ${s.lowBatteryIntervalMinutes}분"
                            } else {
                                "배터리 조절 끔"
                            },
                    )
                }
                renderCollectionSettings(box, deviceId)
                if (ok && routeLoaded) {
                    renderRouteList()
                    drawRoute()
                }
            }
        }
        // ?는 박스 밖 '기기별 위치 수집' 제목 옆 하나로 통합.
        box.addView(
            text("자녀 위치 조회 주기", 15f, bold = true)
                .apply { setPadding(0, dp(12), 0, dp(6)) },
        )
        box.addView(
            choiceRow(
                LocationPolicy.INTERVAL_MINUTES.map { "${it}분" },
                LocationPolicy.INTERVAL_MINUTES
                    .indexOf(settings.intervalMinutes),
            ) { picked ->
            save(
                    settings.copy(
                        intervalMinutes =
                            LocationPolicy.INTERVAL_MINUTES[picked],
                    ),
                )
            }.withBottom(10),
        )
        val batteryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val batteryLabelBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        batteryLabelBox.addView(
            text("배터리 잔량 기반 조절", 15f, bold = true),
        )
        batteryRow.addView(batteryLabelBox.weighted(1f))
        val batteryToggle = Switch(this).apply {
            themeSwitch(this)
            setTextColor(tokens.ink)
            isChecked = settings.batterySaverEnabled
            contentDescription = "배터리 잔량 기반 조절"
        }
        batteryToggle.setOnCheckedChangeListener { _, checked ->
            save(settings.copy(batterySaverEnabled = checked))
        }
        batteryRow.addView(batteryToggle)
        box.addView(batteryRow.withBottom(6))
        if (settings.batterySaverEnabled) {
            box.addView(
                text("기준 잔량 (이하일 때)", 13f, color = tokens.muted)
                    .withBottom(4),
            )
            box.addView(
                choiceRow(
                    LocationPolicy.LOW_BATTERY_THRESHOLDS
                        .map { "$it%" },
                    LocationPolicy.LOW_BATTERY_THRESHOLDS
                        .indexOf(settings.lowBatteryThresholdPercent),
                ) { picked ->
                    save(
                        settings.copy(
                            lowBatteryThresholdPercent =
                                LocationPolicy
                                    .LOW_BATTERY_THRESHOLDS[picked],
                        ),
                    )
                }.withBottom(8),
            )
            box.addView(
                text("낮을 때 기본 주기", 13f, color = tokens.muted)
                    .withBottom(4),
            )
            box.addView(
                choiceRow(
                    LocationPolicy.INTERVAL_MINUTES.map { "${it}분" },
                    LocationPolicy.INTERVAL_MINUTES
                        .indexOf(settings.lowBatteryIntervalMinutes),
                ) { picked ->
                    save(
                        settings.copy(
                            lowBatteryIntervalMinutes =
                                LocationPolicy.INTERVAL_MINUTES[picked],
                        ),
                    )
                }.withBottom(4),
            )
            box.addView(
                text(
                    "배터리 ${settings.lowBatteryThresholdPercent}% " +
                        "이하에서는 체류 주기가 " +
                        "${maxOf(
                            settings.intervalMinutes,
                            settings.lowBatteryIntervalMinutes,
                        )}분이 돼요.",
                    13f, color = tokens.muted,
                ),
            )
        }
    }

    /** One row of equal-width choice chips, like the 반경 row. */
    private fun choiceRow(
        labels: List<String>,
        selectedIndex: Int,
        onPick: (Int) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            val btn = smallButton(label) { onPick(index) }.weighted(1f)
            btn.setTextColor(
                if (selected) tokens.primaryDark else tokens.muted,
            )
            btn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(tokens.buttonRadiusDp).toFloat()
                setColor(if (selected) tokens.selectedBg else tokens.card)
                setStroke(
                    dp(if (selected) 2 else 1),
                    if (selected) tokens.primary else tokens.border,
                )
            }
            row.addView(btn)
        }
        return row
    }

    private fun listenLatestAndRequests() {
        deviceIds.forEach { deviceId ->
            LocationSync.listenLatest(this, deviceId) { latest ->
                val previous = latestByDevice[deviceId]
                latestByDevice = latestByDevice + (deviceId to latest)
                updateLatestStatus()
                drawRoute()
                // A newer fix while the screen is open means the
                // route gained a point; refetch so line, pins
                // and list move together instead of only the
                // red pin advancing.
                if (!settingsMode && latest != null &&
                    latest.recordedAtMs >
                    (previous?.recordedAtMs ?: 0L) &&
                    dayKey == LocationPolicy.dayKey(
                        System.currentTimeMillis(),
                    )
                ) {
                    refreshRoute()
                }
            }?.let { listeners += it }
            LocationSync.listenRequest(this, deviceId) { request ->
                if (request == null) return@listenRequest
                when (request.status) {
                    "requested" -> {
                        val elapsedSec = (
                            (System.currentTimeMillis() -
                                request.requestedAtMs) / 1000L
                            ).coerceAtLeast(0L)
                        if (elapsedSec >= 30L) {
                            statusView.text =
                                "실시간 위치 응답이 없어요 (${elapsedSec}초째). " +
                                    "자녀 기기 수집·위치 권한·설치 버전을 " +
                                    "확인해 주세요. ${latestText()}"
                        } else {
                            statusView.text =
                                "실시간 위치 요청 중… (${elapsedSec}초째) " +
                                    "자녀 기기 응답을 기다리고 있어요."
                            armRealtimeTimeout(request.requestedAtMs)
                        }
                    }
                    "done" -> {
                        realtimeTimeout?.let {
                            mainHandler.removeCallbacks(it)
                        }
                        statusView.text =
                            "실시간 위치를 받았어요. ${latestText()}"
                        refreshRoute()
                    }
                    "failed" -> {
                        realtimeTimeout?.let {
                            mainHandler.removeCallbacks(it)
                        }
                        statusView.text = request.message.ifBlank {
                            "자녀 기기가 응답하지 않았어요. ${latestText()}"
                        }
                    }
                }
            }?.let { listeners += it }
        }
    }

    private fun latestText(): String {
        val latest = latestByDevice.values.filterNotNull()
            .maxByOrNull { it.recordedAtMs }
            ?: return "아직 받은 위치가 없어요."
        // RouteStatus line: mode as 체류 중/도보/차량 + 주기.
        val settings = configsByDevice[latest.deviceId]?.settings
            ?: LocationPolicy.CollectionSettings()
        val effective = settings.effectiveIntervalMinutes(
            latest.batteryLevel, latest.batteryCharging,
        )
        // Two tidy lines: when, then mode/interval/accuracy
        // (user request 2026-12-27; one line wrapped mid-phrase).
        return "마지막 위치 ${formatTime(latest.recordedAtMs)}\n" +
            "${LocationPolicy.modeText(latest.mode)}" +
            " · ${LocationPolicy.intervalBadge(
                latest.mode, effective, latest.batteryCharging,
            )}" +
            (latest.accuracyM?.let { " · 정확도 약 ${it.toInt()}m" } ?: "")
    }

    private fun updateLatestStatus() {
        if (routePoints.isEmpty()) {
            statusView.text = latestText()
        }
    }

    private fun listenPlacesAndEvents() {
        LocationSync.listenPlaces(this) { updated ->
            places = updated
            renderPlaces()
            // 체류 병합·장소명이 등록 장소 기준이라, 장소가 늦게
            // 도착해도 동선 목록까지 다시 그린다. 이월 시작도
            // 같은 데이터로 다시 계산한다(재조회 없음).
            if (!settingsMode && routeLoaded) {
                recomputeCarry()
                renderRouteList()
            }
            drawRoute()
        }?.let { listeners += it }
        if (childId.isNotBlank()) {
            LocationSync.listenChildEvents(this, childId) { events ->
                val hadNewer = (events.maxOfOrNull {
                    it.recordedAtMs
                } ?: 0L) > (placeEvents.maxOfOrNull {
                    it.recordedAtMs
                } ?: 0L)
                placeEvents = events
                renderEvents()
                if (hadNewer && !settingsMode &&
                    dayKey == LocationPolicy.dayKey(
                        System.currentTimeMillis(),
                    )
                ) {
                    refreshRoute()
                }
            }?.let { listeners += it }
        }
    }

    /**
     * 장소 목록 표 형태 (2026-12-26 사용자 제안): 한 줄에 장소
     * 하나, 오른쪽에는 입문·출문·가족 현재 설정만 초록/빨간
     * 동그라미 신호등으로 보여준다 (2026-12-28 사용자 정정:
     * 자주 바꾸는 설정이 아니라 토글하지 않고 표시만 한다).
     * 설정 변경은 등록·수정 팝업에서 하고, 행을 누르면 그
     * 팝업이 열린다.
     */
    private fun renderPlaces() {
        if (!::placesBox.isInitialized) return
        placesBox.removeAllViews()
        if (places.isEmpty()) {
            placesBox.addView(
                text(
                    "등록된 장소가 없어요. '+ 장소 추가'로 집·학교·학원을 추가하세요.",
                    14f,
                    color = tokens.muted,
                ).withBottom(4),
            )
            return
        }
        val table = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(tokens.card)
        }
        table.addView(placeTableHeader())
        places.forEach { place -> table.addView(placeTableRow(place)) }
        placesBox.addView(table.withBottom(8))
    }

    private fun placeTableHeader(): LinearLayout {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(6))
        }
        header.addView(
            text("장소", 13f, bold = true, color = tokens.muted)
                .weighted(1f),
        )
        listOf("입문", "출문", "가족").forEach { label ->
            header.addView(
                text(label, 13f, bold = true, center = true, color = tokens.muted)
                    .apply {
                        layoutParams = LinearLayout.LayoutParams(dp(56), -2)
                    },
            )
        }
        return header
    }

    private fun placeTableRow(place: LocationSync.Place): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val nameBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            setOnClickListener { showPlacePopup(place) }
            contentDescription = "${place.name} 수정"
        }
        nameBox.addView(
            text(place.name, 16f, bold = true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
        )
        nameBox.addView(
            text(
                "반경 ${place.radiusM}m" + if (place.alertScheduleEnabled) {
                    " · 알림 " + LocationPolicy
                        .placeAlertScheduleLabel(place.alertSchedule)
                } else {
                    ""
                },
                12f,
                color = tokens.muted,
            ).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
        )
        row.addView(nameBox.weighted(1f))
        row.addView(
            placeStateChip(
                place, "입문 알림",
                on = if (place.familyPlace) {
                    place.alertEnterChildIds.isNotEmpty()
                } else {
                    childId in place.alertEnterChildIds
                },
            ),
        )
        row.addView(
            placeStateChip(
                place, "출문 알림",
                on = if (place.familyPlace) {
                    place.alertExitChildIds.isNotEmpty()
                } else {
                    childId in place.alertExitChildIds
                },
            ),
        )
        row.addView(
            placeStateChip(place, "가족 장소", on = place.familyPlace),
        )
        row.isClickable = true
        row.setOnClickListener { showPlacePopup(place) }
        return row
    }

    /** 표의 현재 설정 신호등: 켜짐 초록 동그라미, 꺼짐 빨간 동그라미. 토글 아님.
     * "●" 글자는 기기에서 컬러 글리프로 그려져 글자색이 무시되므로(전부 파란색),
     * 글자 대신 도형 View로 직접 그린다. */
    private fun placeStateChip(
        place: LocationSync.Place,
        label: String,
        on: Boolean,
    ): FrameLayout = FrameLayout(this).apply {
        isClickable = false
        contentDescription = "${place.name} $label ${if (on) "켜짐" else "꺼짐"}"
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(28)).apply {
            leftMargin = dp(4)
            rightMargin = dp(4)
        }
        addView(
            View(this@ParentLocationActivity).apply {
                isClickable = false
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(
                        Color.parseColor(if (on) "#1E9E4A" else "#D93025"),
                    )
                    setStroke(
                        dp(1),
                        Color.parseColor(if (on) "#146B33" else "#A61E15"),
                    )
                }
            },
            FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER),
        )
    }

    private fun renderEvents() {
        if (!::eventsBox.isInitialized) return
        eventsBox.removeAllViews()
        if (placeEvents.isEmpty()) {
            eventsBox.addView(
                text(
                    "아직 입출입 기록이 없어요. 장소 알림을 켜면 도착·출발이 여기 쌓여요.",
                    14f,
                    color = tokens.muted,
                ),
            )
            return
        }
        // Already-recorded jumped-fix pairs (weak exit +
        // weak re-enter of the same place within 20m) are
        // hidden, not deleted: the child never left.
        val hiddenIds = LocationPolicy.falsePlaceEventPairIds(
            placeEvents.map {
                LocationPolicy.PlaceEventMark(
                    it.id, it.childId, it.placeId, it.type,
                    it.recordedAtMs, it.accuracyM,
                )
            },
        )
        placeEvents.filter { it.id !in hiddenIds }
            .take(20).forEach { event ->
            val verb = if (event.type == "enter") "도착" else "출발"
            eventsBox.addView(
                cardText(
                    "${formatTime(event.recordedAtMs)} · " +
                        "${event.placeName} $verb" +
                        if (event.alertSuppressed) {
                            " · 알림 시간대 밖"
                        } else {
                            ""
                        },
                ),
            )
        }
    }

    private fun armRealtimeTimeout(requestedAtMs: Long) {
        if (requestedAtMs <= 0L) return
        if (realtimeRequestedAtMs == requestedAtMs &&
            realtimeTimeout != null
        ) {
            return
        }
        realtimeRequestedAtMs = requestedAtMs
        realtimeTimeout?.let { mainHandler.removeCallbacks(it) }
        val delay = (requestedAtMs + 30_000L -
            System.currentTimeMillis()).coerceAtLeast(0L)
        val runnable = Runnable {
            statusView.text =
                "실시간 위치 응답이 없어요 (30초째). 자녀 기기 " +
                    "수집·위치 권한·설치 버전을 확인해 주세요. " +
                    latestText()
        }
        realtimeTimeout = runnable
        mainHandler.postDelayed(runnable, delay)
    }

    private fun requestRealtime() {
        if (deviceIds.isEmpty()) {
            Toast.makeText(this, "연결된 자녀 기기가 없어요.", Toast.LENGTH_LONG).show()
            return
        }
        statusView.text = "실시간 위치 요청 중… 자녀 기기 응답을 기다리고 있어요."
        armRealtimeTimeout(System.currentTimeMillis())
        audit("실시간 위치 찾기", childName)
        deviceIds.forEach { deviceId ->
            LocationSync.requestRealtime(this, deviceId) { result ->
                if (!result.ok) {
                    statusView.text = result.message
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun shiftDay(delta: Int) {
        val cal = Calendar.getInstance()
        val parts = dayKey.split("-").mapNotNull { it.toIntOrNull() }
        if (parts.size == 3) cal.set(parts[0], parts[1] - 1, parts[2])
        cal.add(Calendar.DAY_OF_YEAR, delta)
        val picked = SimpleDateFormat("yyyy-MM-dd", Locale.KOREAN).format(cal.time)
        val today = LocationPolicy.dayKey(System.currentTimeMillis())
        dayKey = if (picked > today) today else picked
        refreshRoute()
    }

    private fun pickDay() {
        val parts = dayKey.split("-").mapNotNull { it.toIntOrNull() }
        val cal = Calendar.getInstance()
        if (parts.size == 3) cal.set(parts[0], parts[1] - 1, parts[2])
        DatePickerDialog(
            this,
            { _, year, month, day ->
                dayKey = "%04d-%02d-%02d".format(year, month + 1, day)
                refreshRoute()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH),
        ).apply {
            datePicker.maxDate = System.currentTimeMillis()
        }.also { picker ->
            picker.show()
            themeDialogButtons(picker)
        }
    }

    private fun refreshRoute() {
        cameraMoveRequested = true
        // 날짜를 바꾸면 실패했던 주소도 다시 시도한다.
        stayAddressCache.entries.removeAll { it.value.isEmpty() }
        dayView.text = dayKey
        // 기록 탭처럼 오늘에서는 다음날 화살표를 흐리게.
        val isToday = dayKey ==
            LocationPolicy.dayKey(System.currentTimeMillis())
        nextDayArrow?.alpha = if (isToday) 0.3f else 1f
        nextDayArrow?.isClickable = !isToday
        if (childId.isBlank()) return
        val requestedDay = dayKey
        if (routeFetchDay == requestedDay) {
            routeFetchPending = true
            return
        }
        routeFetchDay = requestedDay
        routeError = null
        statusView.text = "$dayKey 경로를 불러오는 중…"
        carryStartMs = null
        carryDaysBack = 0
        carryPrevPoints = emptyList()
        val token = ++carryWalkToken
        val requestedChild = childId
        LocationSync.fetchRoute(this, childId, dayKey) { points, error ->
            if (routeFetchDay == requestedDay) routeFetchDay = null
            if (dayKey != requestedDay || childId != requestedChild) {
                return@fetchRoute
            }
            routeLoaded = true
            if (points == null) {
                routeError = error ?: "네트워크를 확인해 주세요."
                statusView.text = "경로를 불러오지 못했어요. ${error ?: ""}"
                routePoints = emptyList()
            } else {
                routePoints = points
                statusView.text = if (points.isEmpty()) {
                    "$dayKey 위치 기록이 없어요.\n${latestText()}"
                } else {
                    "$dayKey 위치 ${points.size}건 · ${latestText()}"
                }
            }
            recomputeCarry()
            renderRouteList()
            drawRoute()
            if (routeFetchPending) {
                routeFetchPending = false
                refreshRoute()
            } else if (points != null && points.isNotEmpty()) {
                // 첫 거점이 있을 때만 이전 날짜를 거슬러 읽는다.
                walkCarryBack(
                    requestedDay, requestedChild, token,
                    daysBack = 1,
                    curFirst = currentStays().firstOrNull(),
                    collected = emptyList(),
                )
            }
        }
    }

    /** Recompute carry from already-read previous days. */
    private fun recomputeCarry() {
        val carry = LocationPolicy.carryInDays(
            carryPrevPoints.map { staysFor(it) },
            currentStays(),
        )
        carryStartMs = carry?.startMs
        carryDaysBack = carry?.daysBack ?: 0
    }

    /**
     * 달토끼 carryInDays 역추적 (최대 14일): 어제부터 하루씩
     * 순차로만 읽는다 — 14일을 병렬로 읽으면 날짜 전환 때
     * 최대 14,000건 읽기가 터진다. 빈 날·연결 실패(공백
     * 12시간 초과·거리 80m 초과·시간 겹침)·조회 실패면 즉시
     * 멈추고, 거점 2개 이상인 날은 그날 마지막 거점에서
     * 멈춘다. 거점 1개뿐인 날만 하루 더 거슬러 간다.
     */
    private fun walkCarryBack(
        requestedDay: String,
        requestedChild: String,
        token: Int,
        daysBack: Int,
        curFirst: LocationPolicy.StaySegment?,
        collected: List<List<LocationSync.Point>>,
    ) {
        if (curFirst == null ||
            daysBack > LocationPolicy.MAX_CARRY_DAYS ||
            token != carryWalkToken ||
            dayKey != requestedDay || childId != requestedChild
        ) {
            return
        }
        var prevDay = requestedDay
        repeat(daysBack) { prevDay = prevDayKey(prevDay) }
        val cacheKey = "$requestedChild:$prevDay"
        val cached = carryRouteCache[cacheKey]
        if (cached != null &&
            System.currentTimeMillis() - cached.first < 5 * 60_000L
        ) {
            applyCarryDay(
                requestedDay, requestedChild, token, daysBack,
                curFirst, collected, cached.second,
            )
            return
        }
        LocationSync.fetchRoute(this, requestedChild, prevDay) { prev, _ ->
            if (token != carryWalkToken ||
                dayKey != requestedDay || childId != requestedChild
            ) {
                return@fetchRoute
            }
            if (prev == null) return@fetchRoute
            carryRouteCache[cacheKey] =
                System.currentTimeMillis() to prev
            applyCarryDay(
                requestedDay, requestedChild, token, daysBack,
                curFirst, collected, prev,
            )
        }
    }

    private fun applyCarryDay(
        requestedDay: String,
        requestedChild: String,
        token: Int,
        daysBack: Int,
        curFirst: LocationPolicy.StaySegment,
        collected: List<List<LocationSync.Point>>,
        prevPoints: List<LocationSync.Point>,
    ) {
        val prevStays = staysFor(prevPoints)
        val last = prevStays.lastOrNull() ?: return
        if (!LocationPolicy.carryLinks(last, curFirst)) return
        val nextCollected = collected + listOf(prevPoints)
        carryPrevPoints = nextCollected
        recomputeCarry()
        renderRouteList()
        drawRoute()
        if (prevStays.size != 1) return
        walkCarryBack(
            requestedDay, requestedChild, token,
            daysBack = daysBack + 1,
            curFirst = last,
            collected = nextCollected,
        )
    }

    private fun prevDayKey(key: String): String {
        val parts = key.split("-").mapNotNull { it.toIntOrNull() }
        if (parts.size != 3) return key
        val cal = Calendar.getInstance()
        cal.set(parts[0], parts[1] - 1, parts[2])
        cal.add(Calendar.DAY_OF_YEAR, -1)
        return SimpleDateFormat("yyyy-MM-dd", Locale.KOREAN).format(cal.time)
    }

    /** Registered places as stay-merge areas (같은 집 병합). */
    private fun stayPlaces(): List<LocationPolicy.StayPlace> =
        places.map {
            LocationPolicy.StayPlace(it.lat, it.lng, it.radiusM)
        }

    /** Picked base interval (동선 intervalMinutes) for numbering. */
    private fun baseIntervalMinutes(): Int =
        deviceIds.firstNotNullOfOrNull { configsByDevice[it] }
            ?.settings?.intervalMinutes
            ?: LocationPolicy.DEFAULT_INTERVAL_MINUTES

    /**
     * All stays (RouteLog visits); list/pins filter from here.
     * Built from the same despiked points the line draws, so a
     * jumped fix the line skips cannot still stand as a
     * numbered stay (2026-12-30 user report: the line and the
     * 2번 pin both went through a place never visited).
     */
    private fun staysFor(
        points: List<LocationSync.Point>,
    ): List<LocationPolicy.StaySegment> =
        LocationPolicy.staySegments(
            LocationPolicy.despike(
                points.sortedBy { it.recordedAtMs }.map {
                    LocationPolicy.RoutePoint(
                        it.lat, it.lng, it.recordedAtMs, it.mode,
                        it.accuracyM, it.provider,
                    )
                },
            ).map { Triple(it.lat, it.lng, it.recordedAtMs) },
            stayPlaces(),
        )

    private fun currentStays(): List<LocationPolicy.StaySegment> =
        staysFor(routePoints)

    private fun routePointList(): List<LocationPolicy.RoutePoint> =
        routePoints.map {
            LocationPolicy.RoutePoint(
                it.lat, it.lng, it.recordedAtMs, it.mode,
                it.accuracyM, it.provider,
            )
        }

    /** Registered place (집·학교·학원) covering a stay, if any. */
    private fun placeNameFor(lat: Double, lng: Double): String? =
        places.filter {
            LocationPolicy.distanceM(it.lat, it.lng, lat, lng) <= it.radiusM
        }.minByOrNull {
            LocationPolicy.distanceM(it.lat, it.lng, lat, lng)
        }?.name

    private fun renderRouteList() {
        routeList.removeAllViews()
        if (routePoints.isEmpty()) {
            routeList.addView(
                text(
                    when {
                        routeError != null ->
                            "위치 기록을 불러오지 못했어요. 기록이 " +
                                "없는 게 아니에요. $routeError"
                        !routeLoaded -> "위치 기록을 불러오는 중…"
                        else ->
                            "이 날짜에는 기록이 없어요. 수집을 켜고 " +
                                "자녀 기기에서 위치 권한을 허용하면 " +
                                "경로가 쌓여요."
                    },
                    14f,
                    color = tokens.muted,
                ),
            )
            return
        }
        // 달토끼 동선 목록과 같은 모양 (RouteScreen.renderLog):
        // 요약(오늘/그날 이동 약 · 방문 거점) → 세션 요약 →
        // 대표 거점(최근순, 번호·시간범위·체류시간·좌표·세션) →
        // 그 거점으로 들어온 이동 줄 → 좌표 수·체류 합계.
        val stays = currentStays()
        val points = routePointList()
        val head = if (
            dayKey == LocationPolicy.dayKey(System.currentTimeMillis())
        ) {
            "오늘"
        } else {
            "그날"
        }
        routeList.addView(
            cardText(
                "$head 이동 약 " +
                    "${LocationPolicy.kmText(LocationPolicy.totalDistanceM(points))}" +
                    " · 방문 거점 ${stays.count { it.isPlace }}곳",
            ),
        )
        LocationPolicy.sessionStats(points, stayPlaces()).forEach { stat ->
            routeList.addView(
                text(
                    "${LocationPolicy.sessionLabel(stat.session)} · " +
                        LocationPolicy.sessionText(stat),
                    13f,
                    color = tokens.muted,
                ).withBottom(6),
            )
        }
        val keep = LocationPolicy.representativeStays(stays, baseIntervalMinutes())
        val sessions = LocationPolicy.sessionByStay(stays)
        val showSessions = (sessions.maxOrNull() ?: 0) >= 1
        val shown = stays.indices.filter { keep[it] }
        shown.reversed().forEachIndexed { order, index ->
            val stay = stays[index]
            val number = LocationPolicy.representativeNumber(keep, index)
            val placeName = placeNameFor(stay.lat, stay.lng)
            val selected = stay.startMs == selectedStayStartMs
            val effStart = if (index == 0) {
                carryStartMs ?: stay.startMs
            } else {
                stay.startMs
            }
            val staySec = (stay.endMs - effStart) / 1000L
            // 달토끼 carryInDays 라벨 동일: 하루 전이면
            // "전날 HH:mm~HH:mm · (전날부터)", 이틀 이상
            // 거슬러 가면 "M/d HH:mm~HH:mm · (M/d부터)".
            fun hhmm(ms: Long): String =
                SimpleDateFormat("HH:mm", Locale.KOREAN)
                    .format(Date(ms))
            fun md(ms: Long): String =
                SimpleDateFormat("M/d", Locale.KOREAN)
                    .format(Date(ms))
            val range = when {
                effStart < stay.startMs && carryDaysBack == 1 ->
                    "전날 ${hhmm(effStart)}~${hhmm(stay.endMs)}" +
                        " · (전날부터)"
                effStart < stay.startMs && carryDaysBack >= 2 ->
                    "${md(effStart)} ${hhmm(effStart)}~" +
                        "${hhmm(stay.endMs)} · (${md(effStart)}부터)"
                stay.endMs > effStart ->
                    "${formatTime(effStart)}~${formatTime(stay.endMs)}"
                else -> formatTime(stay.startMs)
            }
            val sub = StringBuilder(range)
            if (staySec > 0L) {
                sub.append(" · ")
                    .append(LocationPolicy.durationText(staySec))
                    .append(" 체류")
            } else if (stay.sampleCount > 1) {
                sub.append(" · ${stay.sampleCount}회 확인")
            }
            sub.append(
                " · 좌표 ${"%.5f".format(stay.lat)}, " +
                    "%.5f".format(stay.lng),
            )
            // 오늘의 동선과 동일하게: 번호 동그라미 + 큰
            // 장소명/주소 + 시간·체류·좌표 보조줄 (v0.10.86).
            // 등록 장소면 장소명, 아니면 동 단위 주소로 바꾸고
            // GPS 좌표만 제목으로 보여주지 않는다.
            val title = placeName
                ?: stayAddressFor(stay.lat, stay.lng)
                ?: "주소 확인 중"
            val card = stayCard(
                number = number,
                title = title,
                sub = sub.toString(),
                selected = selected,
                session = sessions[index],
                onToggle = {
                    // 다시 누르면 선택 해제(RouteScreen):
                    // 카메라는 하루 전체로 돌아간다.
                    selectedStayStartMs =
                        if (selected) -1L else stay.startMs
                    cameraMoveRequested = true
                    renderRouteList()
                    drawRoute()
                },
                onNaverMap = {
                    openNaverMap(stay.lat, stay.lng, title)
                },
            )
            routeList.addView(card)
            // 들어온 이동: 보이는 앞 대표 거점에서 여기까지.
            val prevIndex = shown.getOrNull(shown.size - 2 - order)
            if (prevIndex != null) {
                val prev = stays[prevIndex]
                val modes = routePoints.filter {
                    it.recordedAtMs > prev.endMs &&
                        it.recordedAtMs < stay.startMs
                }.map { it.mode }
                val mode = LocationPolicy.dominantMode(modes, prev, stay)
                val icon = when (mode) {
                    "car" -> "🚗"
                    "walk" -> "🚶"
                    else -> "↔"
                }
                val moveM = LocationPolicy.distanceM(
                    prev.lat, prev.lng, stay.lat, stay.lng,
                )
                val sessionPart = if (showSessions) {
                    "${LocationPolicy.sessionLabel(sessions[index])} · "
                } else {
                    ""
                }
                routeList.addView(
                    text(
                        "$sessionPart$icon 이동 " +
                            "${LocationPolicy.kmText(moveM)} · " +
                            "${formatTime(prev.endMs)}~" +
                            formatTime(stay.startMs),
                        13f,
                        color = tokens.muted,
                    ).withBottom(8),
                )
            }
        }
        val stayTotalSec = stays.withIndex().sumOf { (i, it) ->
            val effStart = if (i == 0) {
                carryStartMs ?: it.startMs
            } else {
                it.startMs
            }
            (it.endMs - effStart).coerceAtLeast(0L)
        } / 1000L
        routeList.addView(
            text(
                "${routePoints.size}개 좌표 · 체류 " +
                    LocationPolicy.durationText(stayTotalSec),
                13f,
                color = tokens.muted,
            ),
        )
    }

    private fun stayAddressKey(lat: Double, lng: Double): String =
        "%.3f,%.3f".format(Locale.US, lat, lng)

    /**
     * 세션 카드용 동 단위 주소. 홈 기기 정보 카드와 같은 방식
     * (약 100m 격자 캐시, 경기도 안양시 호계동 수준 축약)이고,
     * 세션이 많아도 한 번에 하나씩 순차로 변환한다. 변환이
     * 끝나면 목록만 다시 그려 제목을 채운다.
     */
    private fun stayAddressFor(lat: Double, lng: Double): String? {
        val key = stayAddressKey(lat, lng)
        stayAddressCache[key]?.let { return it.ifBlank { null } }
        if (!Geocoder.isPresent()) return null
        if (key !in stayAddressQueued) {
            stayAddressQueued += key
            stayAddressQueue.add(lat to lng)
            pumpStayAddressQueue()
        }
        return null
    }

    private fun pumpStayAddressQueue() {
        if (stayAddressRunning) return
        if (stayAddressQueue.isEmpty()) return
        val next = stayAddressQueue.removeAt(0)
        stayAddressRunning = true
        val (lat, lng) = next
        val key = stayAddressKey(lat, lng)
        val finish = { addresses: List<Address> ->
            stayAddressCache[key] =
                addresses.firstOrNull()?.let { shortAddress(it) } ?: ""
            stayAddressQueued -= key
            stayAddressRunning = false
            if (!settingsMode && routeLoaded) renderRouteList()
            pumpStayAddressQueue()
        }
        try {
            val geocoder = Geocoder(this, Locale.KOREA)
            if (Build.VERSION.SDK_INT >= 33) {
                geocoder.getFromLocation(
                    lat, lng, 1,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(
                            addresses: MutableList<Address>,
                        ) {
                            runOnUiThread { finish(addresses) }
                        }

                        override fun onError(errorMessage: String?) {
                            runOnUiThread { finish(emptyList()) }
                        }
                    },
                )
            } else {
                Thread {
                    val results = try {
                        @Suppress("DEPRECATION")
                        geocoder.getFromLocation(lat, lng, 1).orEmpty()
                    } catch (e: Exception) {
                        emptyList()
                    }
                    runOnUiThread { finish(results) }
                }.start()
            }
        } catch (e: Exception) {
            finish(emptyList())
        }
    }

    /** 경기도 안양시 호계동 수준으로 축약한 주소 (홈 카드와 동일). */
    private fun shortAddress(address: Address): String? {
        val parts = listOfNotNull(
            address.adminArea,
            address.locality,
            address.subLocality,
            address.thoroughfare,
        ).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (parts.isNotEmpty()) return parts.joinToString(" ")
        val line = address.getAddressLine(0)?.trim().orEmpty()
        if (line.isEmpty()) return null
        return line.removePrefix("대한민국 ").trim()
            .split(" ").take(4).joinToString(" ")
            .ifBlank { null }
    }

    /**
     * 오늘의 동선 세션 카드: 번호 동그라미 + 큰 장소명/주소 +
     * 보조줄. 색은 다풀고 테마 토큰으로 통일하고, 선택되면
     * 배경·테두리로 강조하며 네이버 지도/선택 해제 버튼을 연다.
     */
    private fun stayCard(
        number: Int,
        title: String,
        sub: String,
        selected: Boolean,
        session: Int,
        onToggle: () -> Unit,
        onNaverMap: () -> Unit,
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(tokens.cardRadiusDp).toFloat()
                setColor(if (selected) tokens.selectedBg else tokens.card)
                if (selected) setStroke(dp(2), tokens.primary)
            }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(8)
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            contentDescription = "$number $title"
            setOnClickListener { onToggle() }
        }
        row.addView(
            text(
                number.toString(), 15f, bold = true, center = true,
                color = if (selected) Color.WHITE else tokens.primaryDark,
            ).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(
                        if (selected) tokens.primary else tokens.selectedBg,
                    )
                    if (!selected) setStroke(dp(1), tokens.border)
                }
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                    .apply { rightMargin = dp(12) }
            },
        )
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        texts.addView(
            text(title, 17f, bold = true).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
        )
        texts.addView(
            text(sub, 13f, color = tokens.muted).apply {
                setPadding(0, dp(2), 0, 0)
            },
        )
        row.addView(texts)
        // 세션 번호는 타이틀 줄 맨 우측에 동선 경로선과 같은
        // 색의 동그란 원형 배지로 (2026-12-28 사용자 요청).
        // 보조줄의 '· 세션 N' 텍스트는 중복이라 뺐다.
        row.addView(
            text(
                (session + 1).toString(), 14f, bold = true,
                center = true, color = Color.WHITE,
            ).apply {
                gravity = Gravity.CENTER
                contentDescription =
                    LocationPolicy.sessionLabel(session)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(LocationPolicy.sessionColor(session))
                }
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                    .apply { leftMargin = dp(8) }
            },
        )
        card.addView(row)
        if (selected) {
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(48), dp(8), 0, 0)
            }
            buttons.addView(
                smallButton("네이버 지도로 보기") { onNaverMap() }
                    .weighted(1f),
            )
            buttons.addView(
                smallButton("선택 해제") { onToggle() }.weighted(1f),
            )
            card.addView(buttons)
        }
        return card
    }

    /** 네이버 지도 앱 우선, 미설치면 웹 지도로 폴백한다. */
    private fun openNaverMap(lat: Double, lng: Double, label: String) {
        val appUri = Uri.parse(
            "nmap://place?lat=$lat&lng=$lng" +
                "&name=${Uri.encode(label)}&appname=$packageName",
        )
        try {
            startActivity(Intent(Intent.ACTION_VIEW, appUri))
            return
        } catch (e: ActivityNotFoundException) {
            // 네이버 지도 미설치: 웹으로 연다.
        }
        try {
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(
                        "https://map.naver.com/p?c=$lng,$lat,16,0,0,0,dh",
                    ),
                ),
            )
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(
                this, "지도를 열 수 있는 앱이 없어요.", Toast.LENGTH_LONG,
            ).show()
        }
    }

    /**
     * Pin size exactly as 달토끼 동선 RouteScreen draws it
     * (2026-12-27 user: 동선 로직 그대로): numbered visit
     * pins are 26x35dp, the selected one 32x43dp, and the
     * parking-style pin (장소·고른 위치) is 28x38dp. The tall
     * default pin must keep that aspect ratio — forcing it
     * into a square made it look wide and squashed.
     */
    private fun applyVisitPinSize(marker: Marker, selected: Boolean) {
        val w = if (selected) {
            LocationPolicy.MARKER_SELECTED_WIDTH_DP
        } else {
            LocationPolicy.MARKER_WIDTH_DP
        }
        val h = if (selected) {
            LocationPolicy.MARKER_SELECTED_HEIGHT_DP
        } else {
            LocationPolicy.MARKER_HEIGHT_DP
        }
        pinBaseSizes[marker] = w to h
        applyPinZoomScale(marker)
    }

    private fun applyPlacePinSize(
        marker: Marker,
        scaleWithZoom: Boolean = true,
    ) {
        if (scaleWithZoom) {
            pinBaseSizes[marker] =
                LocationPolicy.PLACE_MARKER_WIDTH_DP to
                    LocationPolicy.PLACE_MARKER_HEIGHT_DP
            applyPinZoomScale(marker)
        } else {
            marker.width = dp(LocationPolicy.PLACE_MARKER_WIDTH_DP)
            marker.height = dp(LocationPolicy.PLACE_MARKER_HEIGHT_DP)
        }
    }

    /**
     * 지도 확대·축소에 따라 핀 크기 조정 (2026-12-28 사용자
     * 요청, 동선에도 있음). 멀리서 보면 작게, 가까이서 보면
     * 크게 하되 26:35 비율은 그대로 유지한다.
     */
    private fun pinZoomScale(): Float {
        val zoom = naverMap?.cameraPosition?.zoom ?: 15.0
        return (0.55 + (zoom - 10.0) * 0.07)
            .coerceIn(0.6, 1.4).toFloat()
    }

    private fun applyPinZoomScale(marker: Marker) {
        val (w, h) = pinBaseSizes[marker] ?: return
        val scale = pinZoomScale()
        marker.width = dp((w * scale).toInt().coerceAtLeast(8))
        marker.height = dp((h * scale).toInt().coerceAtLeast(10))
    }

    private fun applyPinZoomScale() {
        markers.forEach { applyPinZoomScale(it) }
    }

    private fun drawRoute() {
        val map = naverMap ?: return
        routeLines.forEach { it.map = null }
        routeLines.clear()
        markers.forEach { it.map = null }
        markers.clear()
        pinBaseSizes.clear()
        circles.forEach { it.map = null }
        circles.clear()
        places.forEach { place ->
            val center = LatLng(place.lat, place.lng)
            circles += CircleOverlay().apply {
                this.center = center
                radius = place.radiusM.toDouble()
                color = (tokens.primary and 0x00FFFFFF) or (40 shl 24)
                outlineWidth = dp(2)
                outlineColor = tokens.primary
                this.map = map
                }
            markers += Marker().apply {
                position = center
                // 장소 핀은 없애고 장소명만 남긴다 (2026-12-28
                // 사용자 요청). icon=null은 기본 초록 마커로
                // 돌아가고 width/height=0은 원본 크기로 그려져서
                // 1x1 투명 아이콘을 쓴다. 반경 원은 그대로 둔다.
                icon = transparentIcon
                width = 1
                height = 1
                captionText = place.name
                captionTextSize = 11f
                captionColor = tokens.ink
                captionHaloColor = tokens.card
                this.map = map
            }
        }
        pendingCoord?.let { coord ->
            markers += Marker().apply {
                position = coord
                icon = MarkerIcons.YELLOW
                captionText = "고른 위치"
                captionTextSize = 11f
                captionColor = tokens.ink
                captionHaloColor = tokens.card
                applyPlacePinSize(this)
                this.map = map
            }
        }

        // RoutePath: session colours, walk dashed, spikes removed,
        // stay interiors collapsed to the numbered pin (15분+).
        val segments = LocationPolicy.drawSegments(
            routePointList(), stayPlaces(),
        )
        segments.forEach { segment ->
            routeLines += PolylineOverlay().apply {
                setCoords(segment.points.map { LatLng(it.lat, it.lng) })
                width = dp(if (segment.mode == "walk") 4 else 5)
                color = LocationPolicy.sessionColor(segment.session)
                if (segment.mode == "walk") {
                    setPattern(dp(10), dp(7))
                }
                setZIndex(3)
                this.map = map
            }
        }
        val stays = currentStays()
        // 빨간 핀은 최종(현재) 위치 하나만이다(2026-12-28 보고:
        // 번호 핀이 전부 빨개서 현재 위치를 구분할 수 없었다).
        // 별도 '현재 위치' 핀이 서는 경우엔 번호 핀 중 어느 것도
        // 빨갛게 하지 않고, 서지 않으면 마지막 번호 핀만 빨갛다.
        // Red pin from the same despiked list as the line: a
        // weak newest fix far from the filtered route end
        // does not drag the pin to the jumped spot.
        val filteredPoints = LocationPolicy.despike(routePointList())
        val lastPoint = filteredPoints.lastOrNull()
        val latest = latestByDevice.values.filterNotNull()
            .maxByOrNull { it.recordedAtMs }
        val latestJumped = latest != null && lastPoint != null &&
            LocationPolicy.weakPlaceFix(
                latest.accuracyM, latest.provider,
            ) &&
            latest.recordedAtMs - lastPoint.recordedAtMs in
            0..LocationPolicy.SCATTER_SPARSE_WINDOW_MS &&
            LocationPolicy.distanceM(
                latest.lat, latest.lng,
                lastPoint.lat, lastPoint.lng,
            ) > 200.0
        val focus = when {
            latest != null && !latestJumped &&
                (lastPoint == null || latest.recordedAtMs >= lastPoint.recordedAtMs) ->
                LatLng(latest.lat, latest.lng)
            lastPoint != null -> LatLng(lastPoint.lat, lastPoint.lng)
            else -> null
        }
        val moving = latest?.mode == "walk" || latest?.mode == "car"
        val isToday = dayKey ==
            LocationPolicy.dayKey(System.currentTimeMillis())
        // RoutePath.pinFilter: representative stays that were
        // stayed at 15m+, plus the selected one; the number is
        // the representative number, same as the list.
        val keep = LocationPolicy.representativeStays(stays, baseIntervalMinutes())
        fun pinDurationMs(i: Int, st: LocationPolicy.StaySegment): Long =
            st.endMs - (if (i == 0) carryStartMs ?: st.startMs else st.startMs)
        val lastPinnedIndex = stays.withIndex().lastOrNull { (i, st) ->
            keep[i] && pinDurationMs(i, st) >= LocationPolicy.PIN_MIN_STAY_MS
        }?.index ?: -1
        // Only the last pinned stay counts: matching any stay
        // from today hid the current pin when returning to a
        // place visited earlier (e.g. home in the morning),
        // leaving the red pin on the previous stay
        // (2026-12-28 user report).
        val pinnedHere = focus != null && lastPinnedIndex >= 0 &&
            stays[lastPinnedIndex].let { st ->
                (LocationPolicy.distanceM(
                    st.lat, st.lng, focus!!.latitude, focus.longitude,
                ) <= LocationPolicy.STAY_RADIUS_M ||
                    // 등록 장소 반경 안이면 실내 GPS 흔들림이
                    // 80m를 넘어도 같은 장소다. 번호 핀 옆에
                    // 현재 위치 핀이 또 서지 않게 한다.
                    places.any { place ->
                        LocationPolicy.distanceM(
                            place.lat, place.lng, st.lat, st.lng,
                        ) <= place.radiusM &&
                            LocationPolicy.distanceM(
                                place.lat, place.lng,
                                focus!!.latitude, focus.longitude,
                            ) <= place.radiusM
                    })
            }
        val showCurrentPin = focus != null && (moving || (isToday && !pinnedHere))
        stays.forEachIndexed { index, stay ->
            val selected = stay.startMs == selectedStayStartMs
            // Draw every representative stay: the list numbers
            // them all, so skipping a <15m one here left a gap
            // in the map numbers (1,3,4,5 — 2026-12-28 report).
            if (!keep[index]) {
                return@forEachIndexed
            }
            val number =
                LocationPolicy.representativeNumber(keep, index)
            markers += Marker().apply {
                position = LatLng(stay.lat, stay.lng)
                // 동선 RouteScreen 그대로: 번호만 캡션으로
                // (11sp, 선택 시 13sp), 시간 범위는 고른
                // 거점에서만 서브캡션으로 보여준다. 평소 핀
                // 아래 시간·장소명 캡션은 겹쳐서 지웠다
                // (2026-12-27 user report).
                // Built-in icons, no tint: the tinted pin came
                // out white against the pale map and was nearly
                // invisible (2026-12-27 report). Only the final
                // position is red; past stays are gray and the
                // selected one yellow (and bigger).
                icon = when {
                    index == lastPinnedIndex && !showCurrentPin ->
                        MarkerIcons.RED
                    selected -> MarkerIcons.YELLOW
                    else -> MarkerIcons.GRAY
                }
                captionText = if (number > 0) number.toString() else ""
                captionTextSize = if (selected) 13f else 11f
                captionColor = tokens.ink
                captionHaloColor = tokens.card
                if (selected) {
                    subCaptionText = if (stay.endMs > stay.startMs) {
                        "${formatTime(stay.startMs)}~" +
                            formatTime(stay.endMs)
                    } else {
                        formatTime(stay.startMs)
                    }
                    subCaptionTextSize = 10f
                    subCaptionColor = tokens.danger
                    subCaptionHaloColor = tokens.card
                }
                // 선택 마커가 다른 핀·경로선 위에 오게 한다.
                setZIndex(if (selected) 10 else 5)
                applyVisitPinSize(this, selected)
                this.map = map
            }
        }
        // 동선 RouteScreen: the live '현재 위치' pin stands
        // only while moving. While staying, the numbered stay
        // pin already marks the place — a second child pin on
        // top of it was the overlapping third pin in the
        // 2026-12-27 report.
        // 짧게 머문 곳(15분 미만)은 번호 핀이 없어 지도 핀이
        // 이전 장소에 남는다(2026-12-28 미술학원 보고). 오늘
        // 날짜에서는 현재 위치 마커를 항상 최종 위치에 세우되,
        // 번호 핀이 이미 그 자리를 표시하면 겹치지 않게 뺀다.
        if (showCurrentPin && focus != null) {

            markers += Marker().apply {
                position = focus
                icon = MarkerIcons.RED
                captionText = "현재 위치"
                captionTextSize = 11f
                captionColor = tokens.ink
                captionHaloColor = tokens.card
                setZIndex(12)
                applyVisitPinSize(this, selected = false)
                this.map = map
            }
        }
        // RouteCamera: periodic redraws keep the user's camera.
        if (!cameraMoveRequested || !routeLoaded) return
        // Seeded entry camera already frames the neighbourhood
        // and its tiles are cached; fitBounds to a slightly
        // different zoom would reload tiles and read as the
        // map taking ~2s to appear (2026-12-31). Keep the
        // seeded camera only while the focus pin is actually
        // inside the visible bounds: a 3km radius kept a
        // zoomed-in camera whose pin sat off-screen when the
        // child was across the neighbourhood (Gemini review
        // 2026-12-31). Unknown bounds fall through to the
        // fitBounds below so the pin always lands on screen.
        val seeded = seededCameraTarget
        if (seeded != null && selectedStayStartMs < 0L &&
            focus != null &&
            map.contentBounds?.contains(focus) == true
        ) {
            cameraMoveRequested = false
            return
        }
        val selectedStay = stays.firstOrNull {
            it.startMs == selectedStayStartMs
        }
        val coords = segments.flatMap { segment ->
            segment.points.map { LatLng(it.lat, it.lng) }
        }
        when {
            selectedStay != null -> {
                map.moveCamera(
                    CameraUpdate.scrollAndZoomTo(
                        LatLng(selectedStay.lat, selectedStay.lng), 16.0,
                    ),
                )
                cameraMoveRequested = false
            }
            coords.size >= 2 -> {
                val bounds = LatLngBounds.Builder().apply {
                    coords.forEach { include(it) }
                    focus?.let { include(it) }
                }.build()
                map.moveCamera(CameraUpdate.fitBounds(bounds, dp(48)))
                cameraMoveRequested = false
            }
            focus != null -> {
                map.moveCamera(CameraUpdate.scrollAndZoomTo(focus, 15.0))
                cameraMoveRequested = false
            }
        }
    }

    private var lastCameraSaveMs: Long = 0L

    /** Camera the map was seeded with on entry, if any. */
    private var seededCameraTarget: LatLng? = null

    /** Last camera shown for this child, or null on first visit. */
    private fun lastMapCamera(): CameraPosition? {
        if (childId.isBlank()) return null
        val prefs = getSharedPreferences(
            "parent_settings", Context.MODE_PRIVATE,
        )
        val prefix = "map_last_camera_$childId"
        if (!prefs.contains(prefix + "_lat")) return null
        val lat = java.lang.Double.longBitsToDouble(
            prefs.getLong(prefix + "_lat", 0L),
        )
        val lng = java.lang.Double.longBitsToDouble(
            prefs.getLong(prefix + "_lng", 0L),
        )
        val zoom = java.lang.Double.longBitsToDouble(
            prefs.getLong(prefix + "_zoom", 0L),
        )
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0 ||
            zoom !in 1.0..21.0
        ) {
            return null
        }
        return CameraPosition(LatLng(lat, lng), zoom)
    }

    /** Remember the camera (throttled) for the next entry. */
    private fun saveMapCamera(
        position: CameraPosition,
        force: Boolean = false,
    ) {
        if (childId.isBlank()) return
        val now = System.currentTimeMillis()
        if (!force && now - lastCameraSaveMs < 1000L) return
        lastCameraSaveMs = now
        val prefix = "map_last_camera_$childId"
        getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
            .edit()
            .putLong(
                prefix + "_lat",
                java.lang.Double.doubleToRawLongBits(
                    position.target.latitude,
                ),
            )
            .putLong(
                prefix + "_lng",
                java.lang.Double.doubleToRawLongBits(
                    position.target.longitude,
                ),
            )
            .putLong(
                prefix + "_zoom",
                java.lang.Double.doubleToRawLongBits(position.zoom),
            )
            .apply()
    }

    /**
     * Creates the Naver map inside [container]. Location mode calls
     * this up front; settings mode only when the parent explicitly
     * opens the place picker, so the settings screen itself carries
     * no map (2026-12-26 user report).
     */
    private fun addMapView(
        container: LinearLayout,
        state: Bundle?,
        alreadyStarted: Boolean,
    ) {
        // #213 지도 401: 구형 CLIENT_ID 메타데이터는 deprecated
        // 경로라 인증이 거부된다. NCP_KEY_ID + setClient 이중 적용.
        NaverMapSdk.getInstance(this).client =
            NaverMapSdk.NcpKeyClient(BuildConfig.NAVER_MAP_KEY_ID)
        // Start the map at the last camera for this child
        // (2026-12-31 user report: 위치 진입마다 지도가 2초 뒤에
        // 뜸). Without this the MapView first loads tiles for
        // the SDK default camera, then drawRoute fitBounds
        // moves it and the real area's tiles load again.
        // Seeding NaverMapOptions.camera at creation loads
        // only the area that will actually be shown, usually
        // straight from the tile cache.
        val initialCamera = lastMapCamera()
        seededCameraTarget = initialCamera?.target
        val map = if (initialCamera != null) {
            MapView(
                this,
                NaverMapOptions().camera(initialCamera),
            )
        } else {
            MapView(this)
        }
        mapView = map
        // 작은 지도도 ScrollView 안이라, 핀치줌아웃 때 부모
        // 스크롤이 두 번째 손가락 터치를 가로채 줌이 거의 안
        // 됐다 (전체화면은 스크롤 밖이라 잘 됨, 2026-12-26
        // 사용자 리포트). 장소 팝업 지도(L19)와 같은 방식으로
        // 지도 위 터치는 부모가 가로채지 않게 막고, 이벤트는
        // 그대로 지도에 넘긴다 (false 반환).
        map.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_POINTER_DOWN,
                MotionEvent.ACTION_MOVE ->
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
        map.onCreate(state)
        // L14: 지도 + 전체화면 버튼을 한 프레임으로 묶어
        // 전체화면 때 프레임째 옮긴다.
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(360)).apply {
                bottomMargin = dp(12)
            }
        }
        frame.addView(
            map,
            FrameLayout.LayoutParams(-1, -1),
        )
        // Tile-loading cover: a fresh MapView paints a white
        // grid until its tiles arrive, which reads as the map
        // appearing late on every entry (2026-12-29, again
        // 2026-12-31 user report). Cover the frame with the
        // last-seen map image when we have one (solid page bg
        // only on the first visit), and cut it away the moment
        // the map is ready — no fade, which read as extra
        // delay. The safety timeout removes it even if
        // getMapAsync never fires.
        val mapBitmap = SwipeSnapshots.bitmapFor(
            SwipeSnapshots.mapKey(
                if (settingsMode) {
                    SwipeTabsPolicy.SETTINGS_LOCATION
                } else {
                    SwipeTabsPolicy.PARENT_LOCATION
                },
            ),
            childId,
            this,
        )
        val mapCover: View = if (mapBitmap != null) {
            ImageView(this).apply {
                setImageBitmap(mapBitmap)
                scaleType = ImageView.ScaleType.FIT_XY
                isClickable = false
                isFocusable = false
            }
        } else {
            View(this).apply {
                setBackgroundColor(tokens.bg)
                isClickable = false
                isFocusable = false
            }
        }
        mapCoverView = mapCover
        frame.addView(
            mapCover,
            FrameLayout.LayoutParams(-1, -1),
        )
        mapCover.postDelayed({
            if (mapCover.parent === frame) frame.removeView(mapCover)
            if (mapCoverView === mapCover) mapCoverView = null
            arrivalCoverView?.let { cover ->
                (cover.parent as? ViewGroup)?.removeView(cover)
                arrivalCoverView = null
            }
        }, 2500)
        // 지도 위 버튼은 글자 없이 아이콘만, 둘 다 우측 상단에
        // 나란히 둔다 (2026-12-26 v0.10.74 리포트: 텍스트 버튼이
        // 길고, 실시간 버튼만 왼쪽에 있어 시선이 갈렸다).
        val buttonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(-2, -2).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = dp(10)
                rightMargin = dp(10)
            }
        }
        // L17: 지도 위에는 실시간 위치 찾기와 전체화면만 둔다.
        if (!settingsMode) {
            buttonsRow.addView(
                mapIconButton("◎", "실시간 위치 찾기") {
                    requestRealtime()
                },
            )
        }
        val fsButton = mapIconButton("⛶", "지도 전체화면") {
            toggleMapFullscreen()
        }
        fullscreenButton = fsButton
        buttonsRow.addView(fsButton)
        mapButtonsRow = buttonsRow
        frame.addView(buttonsRow)
        mapFrame = frame
        container.addView(frame)
        if (alreadyStarted) {
            map.onStart()
            map.onResume()
        }
        map.getMapAsync { ready ->
            naverMap = ready
            // Reveal on camera idle, not on ready: getMapAsync
            // fires before the seeded camera's tiles paint, so
            // cutting the cover here showed a white tile-less
            // map (with only the route overlays) for a beat on
            // every entry (2026-12-31 user video). Idle plus a
            // short beat lets the cached tiles land under the
            // last-seen map image; the safety timeout above
            // still bounds the wait if idle never fires.
            var coversRemoved = false
            fun removeCovers() {
                if (coversRemoved) return
                coversRemoved = true
                if (mapCover.parent === frame) {
                    frame.removeView(mapCover)
                }
                if (mapCoverView === mapCover) {
                    mapCoverView = null
                }
                arrivalCoverView?.let { cover ->
                    (cover.parent as? ViewGroup)
                        ?.removeView(cover)
                    arrivalCoverView = null
                }
                // Snapshot soon after the real tiles show, so
                // even a quick swipe visit leaves a current
                // snapshot for the next entry's preview.
                listOf(400L, 1100L).forEach { delay ->
                    window.decorView.postDelayed({
                        if (!isFinishing && !isDestroyed) {
                            captureSwipeSnapshot()
                        }
                    }, delay)
                }
            }
            if (mapBitmap == null) {
                // First visit: the cover is a solid colour, so
                // holding it only delays the real tiles.
                removeCovers()
            } else {
                ready.addOnCameraIdleListener {
                    // Once revealed, later camera idles must
                    // not keep posting cover-removal work.
                    if (coversRemoved) {
                        return@addOnCameraIdleListener
                    }
                    window.decorView.postDelayed(
                        { removeCovers() }, 350L,
                    )
                }
                // If the camera never moves, idle may not fire
                // promptly; do not hold the cover hostage.
                window.decorView.postDelayed(
                    { removeCovers() }, 1400L,
                )
            }
            // L13: 확대·축소 버튼 제거 (핀치 줌으로 충분).
            ready.uiSettings.isZoomControlEnabled = false
            ready.addOnCameraChangeListener { _, _ ->
                applyPinZoomScale()
                saveMapCamera(ready.cameraPosition)
            }
            // The throttled change listener can leave the
            // camera a step behind where the user stopped;
            // save the settled position on idle as well.
            ready.addOnCameraIdleListener {
                saveMapCamera(ready.cameraPosition, force = true)
            }
            ready.setOnMapClickListener { _, coord ->
                if (!settingsMode) return@setOnMapClickListener
                pendingCoord = coord
                drawRoute()
            }
            drawRoute()
        }
    }

    private fun toggleMapFullscreen() {
        val frame = mapFrame ?: return
        val shell = shellFrame ?: return
        if (!mapFullscreen) {
            val parent = frame.parent as? LinearLayout ?: return
            mapHome = parent
            mapHomeIndex = parent.indexOfChild(frame)
            parent.removeView(frame)
            frame.layoutParams = FrameLayout.LayoutParams(-1, -1)
            shell.addView(frame)
            frame.bringToFront()
            mapFullscreen = true
            fullscreenButton?.apply {
                text = "✕"
                contentDescription = "지도 전체화면 닫기"
                tooltipText = "지도 전체화면 닫기"
            }
            // 전체화면 프레임은 인셋 패딩 안쪽(상태바 아래)까지만
            // 차오르므로 버튼 줄은 기본 여백이면 된다
            // (2026-12-30 인셋 통일; 예전 상태바 높이 가산 제거).
            mapButtonsRow?.let { row ->
                (row.layoutParams as? FrameLayout.LayoutParams)?.let {
                    it.topMargin = dp(10)
                    row.layoutParams = it
                }
            }
        } else {
            (frame.parent as? ViewGroup)?.removeView(frame)
            frame.layoutParams =
                LinearLayout.LayoutParams(-1, dp(360)).apply {
                    bottomMargin = dp(12)
                }
            val home = mapHome
            if (home != null) {
                val index = mapHomeIndex.coerceIn(0, home.childCount)
                home.addView(frame, index)
            }
            mapFullscreen = false
            fullscreenButton?.apply {
                text = "⛶"
                contentDescription = "지도 전체화면"
                tooltipText = "지도 전체화면"
            }
            mapButtonsRow?.let { row ->
                (row.layoutParams as? FrameLayout.LayoutParams)?.let {
                    it.topMargin = dp(10)
                    row.layoutParams = it
                }
            }
        }
    }

    /**
     * 행위 로그 (2026-12-28 사용자 지적): 메뉴 진입만 남고
     * 실제로 뭘 했는지가 로그에 없었다. 장소 추가·수정·삭제와
     * 위치 설정 변경은 행위와 내용을 통합 로그에 남긴다.
     */
    private fun audit(
        title: String,
        detail: String = "",
        status: String = "정상",
    ) {
        val actor = FamilyAdminState.deserialize(
            getSharedPreferences("parent_settings", Context.MODE_PRIVATE)
                .getString("family_admin_v1", null),
        ).parentName.ifBlank { "부모 기기" }
        AuditLog.log(this, actor, "활동", title, detail, status)
    }

    /** 등록·수정 팝업의 ON/OFF 한 줄 (제목·설명 + 스위치). */
    private fun placeOptionRow(
        title: String,
        description: String,
        checked: Boolean,
    ): Pair<LinearLayout, Switch> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(tokens.card)
        }
        val label = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        label.addView(text(title, 16f, bold = true))
        label.addView(text(description, 13f, color = tokens.muted))
        row.addView(label.weighted(1f))
        val toggle = Switch(this).apply {
            themeSwitch(this)
            setTextColor(tokens.ink)
            isChecked = checked
            contentDescription = title
        }
        row.addView(toggle)
        return row to toggle
    }

    /**
     * L15: 장소 추가·수정 팝업. 지도에서 좌표를 찍고 반경·이름을
     * 정해 한 번에 등록한다. 수정도 등록과 같은 화면을 쓰며
     * 기존 좌표·반경·이름을 채워 연다 (2026-12-26 리포트:
     * 수정만 옛 이름·라디오 팝업이라 좌표를 못 바꿨다).
     */
    private fun showPlacePopup(existing: LocationSync.Place? = null) {
        val radii = listOf(100, 150, 200, 300, 500)
        var radiusIndex = radii.indexOf(
            existing?.radiusM ?: LocationPolicy.PLACE_RADIUS_DEFAULT_M,
        ).coerceAtLeast(0)
        var picked: LatLng? = existing?.let { LatLng(it.lat, it.lng) }
        var dialogMap: NaverMap? = null
        var marker: Marker? = null
        var circle: CircleOverlay? = null

        val coordLabel = text(
            "지도를 눌러 좌표를 찍어 주세요.", 14f, color = tokens.muted,
        )
        fun renderPicked() {
            val coord = picked
            coordLabel.text = if (coord == null) {
                "지도를 눌러 좌표를 찍어 주세요."
            } else {
                "찍은 위치 %.5f, %.5f · 반경 %dm".format(
                    coord.latitude, coord.longitude, radii[radiusIndex],
                )
            }
            val map = dialogMap ?: return
            marker?.map = null
            circle?.map = null
            if (coord != null) {
                marker = Marker().apply {
                    position = coord
                    icon = MarkerIcons.RED
                    captionText = "새 장소"
                    applyPlacePinSize(this, scaleWithZoom = false)
                    this.map = map
                }
                circle = CircleOverlay().apply {
                    center = coord
                    radius = radii[radiusIndex].toDouble()
                    color = (tokens.primary and 0x00FFFFFF) or
                        (40 shl 24)
                    outlineWidth = dp(2)
                    outlineColor = tokens.primary
                    this.map = map
                }
            }
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        // 주소·장소 검색을 팝업 맨 위에 둔다. 자녀 위치가 아직
        // 없으면 지도가 서울 기본 위치에서 시작해, 원하는 곳까지
        // 손으로 끌고 가야 했다 (2026-12-26 리포트). 기기 내장
        // 지오코더를 쓰므로 별도 키·서버가 필요 없다.
        val searchInput = EditText(this).apply {
            themeInput(this)
            hint = "주소·장소 검색 (예: ○○초등학교, ○○로 123)"
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        lateinit var searchButton: Button
        fun applySearchResults(results: List<Address>) {
            searchButton.isEnabled = true
            searchButton.text = "검색"
            if (isFinishing || isDestroyed) return
            fun choose(address: Address) {
                picked = LatLng(address.latitude, address.longitude)
                dialogMap?.moveCamera(
                    CameraUpdate.scrollAndZoomTo(picked!!, 16.0),
                )
                renderPicked()
                }
            when {
                results.isEmpty() -> Toast.makeText(
                    this,
                    "검색 결과가 없어요. 주소나 장소명을 " +
                        "더 자세히 입력해 주세요.",
                    Toast.LENGTH_LONG,
                ).show()
                results.size == 1 -> choose(results[0])
                else -> {
                    val labels = results.map { address ->
                        address.getAddressLine(0)
                            ?: address.featureName
                            ?: "%.5f, %.5f".format(
                                address.latitude, address.longitude,
                            )
                    }.toTypedArray()
                    AlertDialog.Builder(this)
                        .setTitle("검색 결과")
                        .setItems(labels) { _, which ->
                            choose(results[which])
                        }
                        .setNegativeButton("취소", null)
                        .show()
                        .also { themeDialogButtons(it) }
                }
            }
        }
        fun runAddressSearch() {
            val query = searchInput.text.toString().trim()
            if (query.isBlank()) {
                Toast.makeText(
                    this, "검색할 주소나 장소명을 입력해 주세요.",
                    Toast.LENGTH_LONG,
                ).show()
                return
            }
            if (!Geocoder.isPresent()) {
                Toast.makeText(
                    this,
                    "이 기기에서는 주소 검색을 쓸 수 없어요. " +
                        "지도를 눌러 좌표를 찍어 주세요.",
                    Toast.LENGTH_LONG,
                ).show()
                return
            }
            searchButton.isEnabled = false
            searchButton.text = "검색 중…"
            val geocoder = Geocoder(this, Locale.KOREA)
            if (Build.VERSION.SDK_INT >= 33) {
                geocoder.getFromLocationName(
                    query, 5,
                    object : Geocoder.GeocodeListener {
                        override fun onGeocode(addresses: MutableList<Address>) {
                            runOnUiThread { applySearchResults(addresses) }
                        }
                        override fun onError(errorMessage: String?) {
                            runOnUiThread { applySearchResults(emptyList()) }
                        }
                    },
                )
            } else {
                Thread {
                    val results = try {
                        @Suppress("DEPRECATION")
                        geocoder.getFromLocationName(query, 5).orEmpty()
                    } catch (e: Exception) {
                        emptyList()
                    }
                    runOnUiThread { applySearchResults(results) }
                }.start()
            }
        }
        searchButton = smallButton("검색") { runAddressSearch() }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                runAddressSearch()
                true
            } else {
                false
            }
        }
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // L19: 검색 버튼이 좁은 폭에 찌그러지지 않게 고정 폭·
        // 입력칸과 같은 높이로 둔다 ('검색 중…'도 한 줄).
        searchButton.apply {
            setSingleLine(true)
            minWidth = dp(76)
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(dp(76), dp(48))
                .apply { leftMargin = dp(8) }
        }
        searchRow.addView(searchInput.weighted(1f).apply {
            (layoutParams as LinearLayout.LayoutParams).height = dp(48)
        })
        searchRow.addView(searchButton)
        box.addView(searchRow.withBottom(8))
        var dialogMapView: MapView? = null
        if (BuildConfig.NAVER_MAP_KEY_ID.isBlank()) {
            box.addView(
                text(
                    "지도 키가 이 빌드에 없어 지도를 열 수 없어요. " +
                        "아래 버튼으로 자녀 마지막 위치에 등록해 주세요.",
                    14f, color = tokens.muted,
                ).withBottom(8),
            )
        } else {
            NaverMapSdk.getInstance(this).client =
                NaverMapSdk.NcpKeyClient(BuildConfig.NAVER_MAP_KEY_ID)
            val map = MapView(this)
            dialogMapView = map
            // L19: 팝업이 ScrollView 안이라 지도 드래그를 부모
            // 스크롤이 가로채 검색 후 지도 이동·선택이 안 됐다.
            // 지도 위 터치는 부모가 가로채지 않게 막는다.
            map.setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
            map.onCreate(null)
            box.addView(
                map,
                LinearLayout.LayoutParams(-1, dp(300)).apply {
                    bottomMargin = dp(8)
                },
            )
            map.onStart()
            map.onResume()
            map.getMapAsync { ready ->
                dialogMap = ready
                ready.uiSettings.isZoomControlEnabled = false
                ready.uiSettings.isScrollGesturesEnabled = true
                ready.uiSettings.isZoomGesturesEnabled = true
                ready.setOnMapClickListener { _, coord ->
                    picked = coord
                    renderPicked()
                }
                val latest = latestByDevice.values.filterNotNull()
                    .maxByOrNull { it.recordedAtMs }
                val start = when {
                    // 검색이 지도 준비보다 먼저 끝났으면 검색
                    // 결과로 바로 이동한다 (L19).
                    picked != null -> picked
                    existing != null -> LatLng(existing.lat, existing.lng)
                    latest != null -> LatLng(latest.lat, latest.lng)
                    places.isNotEmpty() ->
                        LatLng(places[0].lat, places[0].lng)
                    else -> null
                }
                if (start != null) {
                    ready.moveCamera(
                        CameraUpdate.scrollAndZoomTo(start, 15.0),
                    )
                }
                renderPicked()
            }
        }
        box.addView(coordLabel.withBottom(6))
        box.addView(
            smallButton("자녀 마지막 위치로 찍기") {
                val latest = latestByDevice.values.filterNotNull()
                    .maxByOrNull { it.recordedAtMs }
                if (latest == null) {
                    Toast.makeText(
                        this,
                        "아직 받은 자녀 위치가 없어요.",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    picked = LatLng(latest.lat, latest.lng)
                    dialogMap?.moveCamera(
                        CameraUpdate.scrollAndZoomTo(picked!!, 15.0),
                    )
                    renderPicked()
                }
            }.withBottom(8),
        )
        box.addView(text("반경", 14f, bold = true).withBottom(4))
        val radiusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val radiusButtons = mutableListOf<Button>()
        fun renderRadius() {
            radiusButtons.forEachIndexed { index, btn ->
                val selected = index == radiusIndex
                btn.setTextColor(
                    if (selected) tokens.primaryDark else tokens.muted,
                )
                btn.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(tokens.buttonRadiusDp).toFloat()
                    setColor(
                        if (selected) tokens.selectedBg else tokens.card,
                    )
                    setStroke(dp(1), tokens.border)
                }
            }
        }
        radii.forEachIndexed { index, radius ->
            val btn = smallButton("${radius}m") {
                radiusIndex = index
                renderRadius()
                renderPicked()
            }.weighted(1f)
            radiusButtons += btn
            radiusRow.addView(btn)
        }
        renderRadius()
        box.addView(radiusRow.withBottom(8))
        val nameInput = EditText(this).apply {
            themeInput(this)
            setText(existing?.name ?: "")
        }
        box.addView(nameInput.withBottom(8))
        // 알림 ON/OFF는 등록·수정 팝업에서 고른다 (2026-12-26).
        // 표에는 현재값만 ON/OFF 칩으로 보여준다. 새 장소는
        // 입문·출문 기본 ON, 가족 기본 OFF.
        val (enterRow, enterToggle) = placeOptionRow(
            "입문 알림",
            "이 장소에 도착하면 알림을 받아요",
            checked = when {
                existing == null -> true
                existing.familyPlace ->
                    existing.alertEnterChildIds.isNotEmpty()
                else -> childId in existing.alertEnterChildIds
            },
        )
        box.addView(enterRow.withBottom(8))
        val (exitRow, exitToggle) = placeOptionRow(
            "출문 알림",
            "이 장소를 떠나면 알림을 받아요",
            checked = when {
                existing == null -> true
                existing.familyPlace ->
                    existing.alertExitChildIds.isNotEmpty()
                else -> childId in existing.alertExitChildIds
            },
        )
        box.addView(exitRow.withBottom(8))
        // 가족 장소 (2026-12-26): 켜면 모든 자녀에게 함께
        // 추가되고 부모 모두 알림을 받는다. 끄면 지금 보고 있는
        // 자녀만 대상이다.
        val (familyRow, familyToggle) = placeOptionRow(
            "가족 장소",
            if (allChildNames.size > 1) {
                "모든 자녀(${allChildNames.joinToString(", ")})에게 " +
                    "함께 추가 · 부모 모두 알림"
            } else {
                "모든 자녀에게 함께 추가 · 부모 모두 알림"
            },
            checked = existing?.familyPlace ?: false,
        )
        box.addView(familyRow.withBottom(8))
        // 알림 요일·시간 고급설정 (2026-12-28 사용자 요청):
        // 기본은 매일 24시간. 켜면 고른 요일·시간에만 알림을
        // 받고, 시간대 밖 출입은 기록만 남는다. 학원은 평일
        // 오후처럼 좁히면 주말·등교길 오전 통과 알림이 안 뜬다.
        val initialSchedule = existing?.alertSchedule
            ?: LocationPolicy.PlaceAlertSchedule()
        val scheduleDays = initialSchedule.days.toMutableSet()
        var scheduleStart = initialSchedule.startMinute
        var scheduleEnd = initialSchedule.endMinute
        val (scheduleRow, scheduleToggle) = placeOptionRow(
            "알림 요일·시간 고급설정",
            "끄면 매일 24시간 알림 · 켜면 고른 요일·시간에만 " +
                "알림 (이 장소 전체에 적용)",
            checked = initialSchedule.enabled,
        )
        box.addView(scheduleRow.withBottom(8))
        val scheduleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(tokens.card)
        }
        val scheduleSummary = text("", 13f, color = tokens.muted)
        fun currentSchedule() = LocationPolicy.PlaceAlertSchedule(
            enabled = scheduleToggle.isChecked,
            days = scheduleDays.toSet(),
            startMinute = scheduleStart,
            endMinute = scheduleEnd,
        )
        fun renderScheduleSummary() {
            scheduleSummary.text =
                if (scheduleDays.isEmpty()) {
                    "알림 받을 요일을 하나 이상 골라 주세요."
                } else {
                    LocationPolicy.placeAlertScheduleLabel(
                        currentSchedule(),
                    ) + "에만 알림 · 그 밖은 기록만 남아요"
                }
        }
        val dayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val dayButtons = mutableListOf<Pair<Int, Button>>()
        fun renderDays() {
            dayButtons.forEach { (day, btn) ->
                val selected = day in scheduleDays
                btn.setTextColor(
                    if (selected) tokens.primaryDark else tokens.muted,
                )
                btn.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(tokens.buttonRadiusDp).toFloat()
                    setColor(
                        if (selected) tokens.selectedBg else tokens.card,
                    )
                    setStroke(dp(1), tokens.border)
                }
            }
        }
        listOf(
            Calendar.MONDAY to "월", Calendar.TUESDAY to "화",
            Calendar.WEDNESDAY to "수", Calendar.THURSDAY to "목",
            Calendar.FRIDAY to "금", Calendar.SATURDAY to "토",
            Calendar.SUNDAY to "일",
        ).forEach { (day, label) ->
            val btn = smallButton(label) {
                if (day in scheduleDays) {
                    scheduleDays.remove(day)
                } else {
                    scheduleDays.add(day)
                }
                renderDays()
                renderScheduleSummary()
            }.weighted(1f).apply {
                contentDescription = "${label}요일 알림"
            }
            dayButtons += day to btn
            dayRow.addView(btn)
        }
        renderDays()
        scheduleBox.addView(dayRow.withBottom(8))
        fun hhmm(minute: Int) =
            "%02d:%02d".format(minute / 60, minute % 60)
        lateinit var startButton: Button
        lateinit var endButton: Button
        fun renderTimes() {
            startButton.text = "시작 ${hhmm(scheduleStart)}"
            endButton.text = "종료 ${hhmm(scheduleEnd)}"
        }
        fun pickTime(isStart: Boolean) {
            val current = if (isStart) scheduleStart else scheduleEnd
            TimePickerDialog(
                this,
                { _, hour, minute ->
                    if (isStart) {
                        scheduleStart = hour * 60 + minute
                    } else {
                        scheduleEnd = hour * 60 + minute
                    }
                    renderTimes()
                    renderScheduleSummary()
                },
                current / 60, current % 60, true,
            ).also { picker ->
                picker.show()
                themeDialogButtons(picker)
            }
        }
        startButton = smallButton("") { pickTime(isStart = true) }
            .weighted(1f)
        endButton = smallButton("") { pickTime(isStart = false) }
            .weighted(1f)
        renderTimes()
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        timeRow.addView(startButton)
        timeRow.addView(endButton)
        scheduleBox.addView(timeRow.withBottom(6))
        scheduleBox.addView(scheduleSummary)
        renderScheduleSummary()
        scheduleBox.visibility = if (scheduleToggle.isChecked) {
            View.VISIBLE
        } else {
            View.GONE
        }
        scheduleToggle.setOnCheckedChangeListener { _, checked ->
            scheduleBox.visibility =
                if (checked) View.VISIBLE else View.GONE
            renderScheduleSummary()
        }
        box.addView(scheduleBox)

        val builder = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "장소 추가" else "장소 수정")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(
                if (existing == null) "등록" else "저장", null,
            )
            .setNegativeButton("취소", null)
        if (existing != null) {
            builder.setNeutralButton("삭제") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("'${existing.name}' 장소를 지울까요?")
                    .setMessage("이 장소의 입출입 알림도 함께 멈춰요.")
                    .setPositiveButton("삭제") { _, _ ->
                        LocationSync.deletePlace(this, existing) { result ->
                            audit(
                                if (result.ok) {
                                    "장소 삭제"
                                } else {
                                    "장소 삭제 실패"
                                },
                                existing.name,
                                if (result.ok) "정상" else "오류",
                            )
                            Toast.makeText(
                                this, result.message, Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                    .setNegativeButton("취소", null)
                    .show()
                    .also { themeDialogButtons(it) }
            }
        }
        val dialog = builder.create()
        dialog.setOnDismissListener {
            dialogMapView?.onPause()
            dialogMapView?.onStop()
            dialogMapView?.onDestroy()
        }
        dialog.show()
        themeDialogButtons(dialog)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            .setOnClickListener {
                val coord = picked
                val name = nameInput.text.toString().trim()
                when {
                    coord == null -> Toast.makeText(
                        this, "지도를 눌러 좌표를 먼저 찍어 주세요.",
                        Toast.LENGTH_LONG,
                    ).show()
                    name.isBlank() -> Toast.makeText(
                        this, "장소 이름을 입력해 주세요.",
                        Toast.LENGTH_LONG,
                    ).show()
                    scheduleToggle.isChecked &&
                        scheduleDays.isEmpty() -> Toast.makeText(
                        this,
                        "알림 받을 요일을 하나 이상 골라 주세요.",
                        Toast.LENGTH_LONG,
                    ).show()
                    else -> {
                        val familyPlace = familyToggle.isChecked
                        val enterOn = enterToggle.isChecked
                        val exitOn = exitToggle.isChecked
                        fun saveNow() {
                            val enterIds = when {
                                familyPlace && enterOn -> allChildIds
                                familyPlace -> emptyList()
                                existing != null &&
                                    !existing.familyPlace -> {
                                    val others =
                                        existing.alertEnterChildIds -
                                            childId
                                    if (enterOn) {
                                        (others + childId).distinct()
                                            .filter { it.isNotBlank() }
                                    } else {
                                        others
                                    }
                                }
                                enterOn ->
                                    listOf(childId)
                                        .filter { it.isNotBlank() }
                                else -> emptyList()
                            }
                            val exitIds = when {
                                familyPlace && exitOn -> allChildIds
                                familyPlace -> emptyList()
                                existing != null &&
                                    !existing.familyPlace -> {
                                    val others =
                                        existing.alertExitChildIds -
                                            childId
                                    if (exitOn) {
                                        (others + childId).distinct()
                                            .filter { it.isNotBlank() }
                                    } else {
                                        others
                                    }
                                }
                                exitOn ->
                                    listOf(childId)
                                        .filter { it.isNotBlank() }
                                else -> emptyList()
                            }
                            LocationSync.savePlace(
                                this, existing?.id, name,
                                coord.latitude, coord.longitude,
                                radii[radiusIndex],
                                (enterIds + exitIds).distinct(),
                                enterIds, exitIds,
                                familyPlace = familyPlace,
                                alertSchedule = currentSchedule(),
                            ) { result ->
                                audit(
                                    when {
                                        !result.ok -> "장소 저장 실패"
                                        existing == null -> "장소 추가"
                                        else -> "장소 수정"
                                    },
                                    "$name · 반경 ${radii[radiusIndex]}m · " +
                                        "입문 ${if (enterOn) "ON" else "OFF"} · " +
                                        "출문 ${if (exitOn) "ON" else "OFF"} · " +
                                        "가족 ${if (familyPlace) "ON" else "OFF"} · " +
                                        "알림 " + LocationPolicy
                                            .placeAlertScheduleLabel(
                                                currentSchedule(),
                                            ),
                                    if (result.ok) "정상" else "오류",
                                )
                                Toast.makeText(
                                    this, result.message,
                                    Toast.LENGTH_LONG,
                                ).show()
                                if (result.ok) dialog.dismiss()
                            }
                        }
                        if (existing?.familyPlace == true &&
                            !familyPlace
                        ) {
                            // 실수로 끄면 다른 자녀 알림이 빠지므로
                            // 저장 전에 한 번 확인한다.
                            AlertDialog.Builder(this)
                                .setTitle("가족 장소 끄기")
                                .setMessage(
                                    "'${existing.name}'을(를) 가족 " +
                                        "장소에서 빼면 다른 자녀의 " +
                                        "입문·출문 알림 대상에서 " +
                                        "빠져요. 계속할까요?",
                                )
                                .setPositiveButton("끄고 저장") { _, _ ->
                                    saveNow()
                                }
                                .setNegativeButton("취소", null)
                                .show()
                                .also { themeDialogButtons(it) }
                        } else {
                            saveNow()
                        }
                    }
                }
            }
    }

    /** #213: 하단 탭은 위치 화면에서도 항상 유지한다. */
    private fun bottomNavBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // L11: 카드 흰색이 아니라 테마 배경.
            setBackgroundColor(tokens.bg)
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        val tabs = listOf(
            Triple("home", "홈", R.drawable.ic_dapulgo_home_tint),
            Triple("history", "기록", R.drawable.ic_dapulgo_history_tint),
            Triple("location", "위치", R.drawable.ic_dapulgo_location_tint),
            Triple("settings", "설정", R.drawable.ic_dapulgo_settings_tint),
        )
        val active = if (settingsMode) "settings" else "location"
        tabs.forEach { (key, label, iconRes) ->
            val isActive = key == active
            val tint = if (isActive) tokens.primaryDark else tokens.muted
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = if (isActive) {
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(999).toFloat()
                        setColor(tokens.selectedBg)
                    }
                } else {
                    null
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                    .apply {
                        leftMargin = dp(2)
                        rightMargin = dp(2)
                    }
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener {
                    when {
                        key == active -> Unit
                        key == "location" -> {
                            startActivity(
                                Intent(
                                    this@ParentLocationActivity,
                                    ParentLocationActivity::class.java,
                                ).putExtras(intent)
                                    .putExtra(EXTRA_SETTINGS_MODE, false)
                                    .addFlags(
                                        Intent.FLAG_ACTIVITY_NO_ANIMATION,
                                    ),
                            )
                            suppressActivityTransition(close = false)
                            finish()
                            suppressActivityTransition(close = true)
                        }
                        else -> openMainTab(key)
                    }
                }
            }
            cell.addView(
                ImageView(this).apply {
                    setImageResource(iconRes)
                    setColorFilter(tint)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
                    importantForAccessibility =
                        View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
            )
            cell.addView(
                text(label, 12f, bold = isActive, center = true, color = tint),
            )
            bar.addView(cell)
        }
        return bar
    }

    private fun openMainTab(tab: String) {
        // Let MainActivity cover the arriving page with its
        // snapshot until the real content settles
        // (SwipeSnapshots.consumeArrival in screenWithBottom).
        SwipeSnapshots.arrivalKey = when (tab) {
            "history_location" -> SwipeTabsPolicy.RECORD_LOCATION
            "settings_time" -> SwipeTabsPolicy.SETTINGS_TIME
            "settings_reward_allowance" ->
                SwipeTabsPolicy.SETTINGS_REWARD_ALLOWANCE
            "settings_common" -> SwipeTabsPolicy.SETTINGS_COMMON
            else -> null
        }
        val main = Intent().setClassName(
            packageName,
            "com.kimsh5725.studyreward.MainActivity",
        ).apply {
            putExtra(EXTRA_OPEN_PARENT_TAB, tab)
            putExtra(EXTRA_CHILD_ID, childId)
            addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
        }
        startActivity(main)
        suppressActivityTransition(close = false)
        finish()
        suppressActivityTransition(close = true)
    }

    // 뒤로가기로 메인에 돌아갈 때도 슬라이드 없이 즉시 바뀐다.
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        finish()
        suppressActivityTransition(close = true)
    }

    /**
     * Activity 전환 애니메이션 끄기 (MainActivity와 같은 방식):
     * FLAG_ACTIVITY_NO_ANIMATION만으로는 닫힐 때 남을 수 있어
     * 시작·종료 양쪽에서 0으로 막는다.
     */
    private fun suppressActivityTransition(close: Boolean) {
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(
                if (close) {
                    Activity.OVERRIDE_TRANSITION_CLOSE
                } else {
                    Activity.OVERRIDE_TRANSITION_OPEN
                },
                0,
                0,
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    /**
     * 설정 상단 탭 시간-문항-보상-위치-공통 (MainActivity
     * underlineTabs와 같은 모양). 위치가 선택 상태이고, 나머지는
     * open_parent_tab 내부 키로 메인에 넘긴다 (라벨과 분리, S2).
     */
    /** 기록 탭 subHeader와 같은 모양·높이의 위치 타이틀. */
    private fun locationHeader(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(12)
            }
            addView(View(this@ParentLocationActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            })
            addView(
                text("$childName 위치", 18f, bold = true, center = true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    maxLines = 1
                },
            )
            addView(View(this@ParentLocationActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            })
        }

    /** MainActivity subHeader와 같은 모양·높이의 설정 헤더 (L20). */
    private fun settingsHeader(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(12)
            }
            // 최상위 탭 화면이라 뒤로가기 ‹ 없이 가운데 타이틀만
            // (2026-12-27). 여백은 타이틀 가운데 정렬용.
            addView(View(this@ParentLocationActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            })
            addView(
                text("설정", 18f, bold = true, center = true).apply {
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    maxLines = 1
                },
            )
            addView(View(this@ParentLocationActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            })
        }

    private fun settingsTopTabs(): LinearLayout {
        val tabs = listOf(
            "시간" to "settings_time",
            "문항" to "settings_questions",
            "보상" to "settings_reward",
            "위치" to null,
            "공통" to "settings_common",
        )
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(12)
            }
            tabs.forEach { (label, key) ->
                val selected = key == null
                addView(LinearLayout(this@ParentLocationActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    isClickable = true
                    isFocusable = true
                    contentDescription = label
                    setOnClickListener {
                        if (key != null) openMainTab(key)
                    }
                    addView(
                        text(
                            label, 15f, bold = selected, center = true,
                            color = if (selected) {
                                tokens.primaryDark
                            } else {
                                tokens.muted
                            },
                        ).apply {
                            maxLines = 1
                            setPadding(dp(2), dp(8), dp(2), dp(6))
                        },
                    )
                    addView(View(this@ParentLocationActivity).apply {
                        setBackgroundColor(
                            if (selected) tokens.primary else tokens.border,
                        )
                        layoutParams = LinearLayout.LayoutParams(
                            -1, if (selected) dp(3) else dp(1),
                        )
                    })
                })
            }
        }
    }

    // ---- 기본 위젯 테마 ----
    // styles.xml colorAccent가 주황으로 고정돼 있어, 손대지 않은
    // 스위치·라디오·다이얼로그 버튼은 선택한 테마와 무관하게
    // 주황으로 보였다 (설정-위치 하단/기본 버튼 테마 미적용).
    private fun themeSwitch(switch: Switch) {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(),
        )
        switch.thumbTintList = ColorStateList(
            states,
            intArrayOf(tokens.primaryDark, tokens.card),
        )
        switch.trackTintList = ColorStateList(
            states,
            intArrayOf(tokens.primary, tokens.border),
        )
    }

    private fun themeInput(input: EditText) {
        input.setTextColor(tokens.ink)
        input.setHintTextColor(tokens.muted)
        input.hint = "장소 이름 (예: 집, 학교, 학원)"
        input.setSingleLine(true)
        input.setPadding(dp(12), dp(10), dp(12), dp(10))
        input.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(12).toFloat()
            setColor(tokens.bg)
            setStroke(dp(1), tokens.border)
        }
    }

    private fun themeDialogButtons(dialog: AlertDialog) {
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            ?.setTextColor(tokens.primaryDark)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
            ?.setTextColor(tokens.muted)
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            ?.setTextColor(tokens.danger)
    }

    private fun formatTime(ms: Long): String {
        if (ms <= 0L) return "시각 없음"
        val today = LocationPolicy.dayKey(System.currentTimeMillis())
        val pattern = if (LocationPolicy.dayKey(ms) == today) {
            "HH:mm"
        } else {
            "MM/dd HH:mm"
        }
        return SimpleDateFormat(pattern, Locale.KOREAN).format(Date(ms))
    }

    /**
     * Small "?" that opens an explanation popup (#247: 위치 설명은
     * 다른 설정 탭처럼 ?를 눌렀을 때만, 메뉴는 깔끔하게).
     * MainActivity.helpIcon과 같은 모양.
     */
    private fun helpIcon(title: String, body: String): TextView =
        TextView(this).apply {
            text = "?"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(tokens.primaryDark)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(tokens.selectedBg)
                setStroke(dp(1), tokens.border)
            }
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            contentDescription = "$title 설명 보기"
            isClickable = true
            setOnClickListener {
                AlertDialog.Builder(
                    this@ParentLocationActivity,
                    R.style.DapulgoDialog,
                )
                    .setTitle(title)
                    .setMessage(body)
                    .setPositiveButton("알겠어요", null)
                    .show()
                    .also { themeDialogButtons(it) }
            }
        }

    /** Section title row with a trailing "?" help icon. */
    private fun sectionTitleWithHelp(
        title: String,
        helpTitle: String,
        helpBody: String,
        size: Float = 18f,
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(6)
        }
        addView(
            text(title, size, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            },
        )
        addView(helpIcon(helpTitle, helpBody))
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(tokens.cardRadiusDp).toFloat()
            setColor(color)
        }

    private fun text(
        value: String,
        size: Float,
        bold: Boolean = false,
        center: Boolean = false,
        color: Int = tokens.ink,
    ): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        if (center) gravity = Gravity.CENTER
    }

    private fun cardText(value: String): TextView =
        text(value, 15f).apply {
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(tokens.card)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(8)
            }
        }

    private fun button(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 15f
            minHeight = dp(48)
            minWidth = 0
            minimumWidth = 0
            // 안드로이드 기본 버튼 크롬(그림자·대문자·기본 배경 틴트)을
            // 걷어내고 테마 토큰으로만 그린다 (2026-12-26).
            isAllCaps = false
            stateListAnimator = null
            elevation = 0f
            backgroundTintList = null
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setTextColor(tokens.primaryDark)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(tokens.buttonRadiusDp).toFloat()
                setColor(tokens.selectedBg)
                setStroke(dp(1), tokens.border)
            }
            setOnClickListener { action() }
        }

    /** 지도 위 아이콘 전용 버튼. 뜻은 설명·툴팁으로 남긴다. */
    private fun mapIconButton(
        glyph: String,
        description: String,
        action: () -> Unit,
    ): Button = smallButton(glyph, action).apply {
        textSize = 20f
        gravity = Gravity.CENTER
        setPadding(0, 0, 0, 0)
        contentDescription = description
        tooltipText = description
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            leftMargin = dp(8)
        }
    }


    /** L12: 한 줄·같은 높이의 작은 버튼. */
    private fun smallButton(label: String, action: () -> Unit): Button =
        button(label, action).apply {
            textSize = 13f
            minHeight = dp(40)
            setSingleLine(true)
            setPadding(dp(6), dp(4), dp(6), dp(4))
            layoutParams = LinearLayout.LayoutParams(-2, dp(40))
        }

    private fun <T : View> T.withBottom(marginDp: Int): T = apply {
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(marginDp)
        }
    }

    private fun <T : View> T.weighted(weight: Float): T = apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, weight).apply {
            rightMargin = dp(6)
        }
    }

    companion object {
    const val EXTRA_CHILD_ID = "child_id"
        const val EXTRA_CHILD_NAME = "child_name"
        const val EXTRA_DEVICE_IDS = "device_ids"
        const val EXTRA_DEVICE_NAMES = "device_names"
        const val EXTRA_ALL_CHILD_IDS = "all_child_ids"
        const val EXTRA_ALL_CHILD_NAMES = "all_child_names"
        const val EXTRA_SETTINGS_MODE = "settings_mode"
        const val EXTRA_OPEN_PARENT_TAB = "open_parent_tab"
    }
}
