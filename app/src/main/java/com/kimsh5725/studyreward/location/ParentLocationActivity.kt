package com.kimsh5725.studyreward.location

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.firestore.ListenerRegistration
import com.kimsh5725.studyreward.BuildConfig
import com.kimsh5725.studyreward.domain.AppTheme
import com.kimsh5725.studyreward.domain.LocationPolicy
import com.kimsh5725.studyreward.sync.LocationSync
import com.naver.maps.geometry.LatLng
import com.naver.maps.geometry.LatLngBounds
import com.naver.maps.map.CameraUpdate
import com.naver.maps.map.MapView
import com.naver.maps.map.NaverMap
import com.naver.maps.map.NaverMapSdk
import com.naver.maps.map.overlay.CircleOverlay
import com.naver.maps.map.overlay.Marker
import com.naver.maps.map.overlay.PolylineOverlay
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
    private var mapPickerBox: LinearLayout? = null
    private var childId: String = ""
    private var childName: String = "자녀"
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
    private var selectedStayStartMs: Long = -1L
    private val markers = mutableListOf<Marker>()
    private val circles = mutableListOf<CircleOverlay>()
    private var places: List<LocationSync.Place> = emptyList()
    private var placeEvents: List<LocationSync.PlaceEvent> = emptyList()
    private var pendingCoord: LatLng? = null
    private var routePoints: List<LocationSync.Point> = emptyList()
    private var latestByDevice: Map<String, LocationSync.Latest?> = emptyMap()
    private val listeners = mutableListOf<ListenerRegistration>()

    private lateinit var statusView: TextView
    private lateinit var dayView: TextView
    private lateinit var routeList: LinearLayout
    private lateinit var switchesBox: LinearLayout
    private lateinit var placesBox: LinearLayout
    private lateinit var eventsBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsMode = intent.getBooleanExtra(EXTRA_SETTINGS_MODE, false)
        window.statusBarColor = tokens.bg
        childId = intent.getStringExtra(EXTRA_CHILD_ID).orEmpty()
        childName = intent.getStringExtra(EXTRA_CHILD_NAME) ?: "자녀"
        deviceIds = intent.getStringArrayExtra(EXTRA_DEVICE_IDS)?.toList().orEmpty()
        deviceNames = intent.getStringArrayExtra(EXTRA_DEVICE_NAMES)?.toList().orEmpty()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
            setBackgroundColor(tokens.bg)
        }
        root.addView(text(if (settingsMode) "위치 설정" else "위치", 26f, bold = true))
        root.addView(
            text(
                if (settingsMode) {
                    "수집·장소·입출입 알림 설정이에요. 지도와 동선은 위치 탭에서 봐요."
                } else {
                    "$childName 위치 경로예요. 수집·장소 설정은 설정 탭의 위치 설정에서 바꿔요."
                },
                14f,
                color = tokens.muted,
            ).withBottom(12),
        )

        val dayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        dayRow.addView(button("◀ 전날") { shiftDay(-1) }.weighted(1f))
        dayView = text(dayKey, 16f, bold = true, center = true).apply {
            isClickable = true
            setOnClickListener { pickDay() }
        }
        dayRow.addView(dayView.weighted(1.4f))
        dayRow.addView(button("다음날 ▶") { shiftDay(1) }.weighted(1f))
        dayRow.addView(button("오늘") {
            dayKey = LocationPolicy.dayKey(System.currentTimeMillis())
            refreshRoute()
        }.weighted(0.9f))
        // 동선형 레이아웃 (2026-12-26): 최상단 날짜 줄 오른쪽에
        // 실시간 위치 찾기 (내보내기 버튼 없음).
        dayRow.addView(
            button("실시간 위치 찾기") { requestRealtime() }.weighted(1.3f),
        )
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
            } else {
                addMapView(root, savedInstanceState, alreadyStarted = false)
            }
        }

        if (settingsMode) root.addView(text("기기별 위치 수집", 18f, bold = true).withBottom(6))
        switchesBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (settingsMode) View.VISIBLE else View.GONE
        }
        root.addView(switchesBox.withBottom(14))

        if (settingsMode) root.addView(text("장소 · 입출입 알림", 18f, bold = true).withBottom(6))
        if (settingsMode) root.addView(
            text(
                "자녀 마지막 위치로 집·학교·학원을 등록하거나, 아래 버튼으로 " +
                    "지도를 열어 눌러서 고를 수 있어요. " +
                    "등록하세요. 자녀별로 알림을 켠 장소만 도착·출발을 알려요.",
                14f,
                color = tokens.muted,
            ).withBottom(8),
        )
        val alertRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(tokens.card)
        }
        alertRow.addView(
            text("이 기기에서 입출입 알림 받기", 16f).weighted(1f),
        )
        val alertToggle = Switch(this).apply {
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
        if (settingsMode) {
            val pickerBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
            }
            mapPickerBox = pickerBox
            root.addView(
                button("지도 열어 장소 위치 고르기") {
                    if (mapView == null) {
                        if (BuildConfig.NAVER_MAP_KEY_ID.isBlank()) {
                            Toast.makeText(
                                this,
                                "지도 키가 이 빌드에 없어 지도를 열 수 없어요. " +
                                    "자녀 마지막 위치로 등록해 주세요.",
                                Toast.LENGTH_LONG,
                            ).show()
                        } else {
                            pickerBox.visibility = View.VISIBLE
                            addMapView(pickerBox, null, alreadyStarted = true)
                        }
                    } else {
                        pickerBox.visibility =
                            if (pickerBox.visibility == View.VISIBLE) {
                                View.GONE
                            } else {
                                View.VISIBLE
                            }
                    }
                }.withBottom(8),
            )
            root.addView(pickerBox)
        }
        if (settingsMode) root.addView(
            button("지도에서 고른 곳에 장소 추가") {
                val coord = pendingCoord
                    ?: naverMap?.cameraPosition?.target
                if (coord == null) {
                    Toast.makeText(
                        this,
                        "지도를 눌러 장소 위치를 먼저 골라 주세요.",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    showPlaceDialog(null, coord.latitude, coord.longitude)
                }
            }.withBottom(8),
        )
        if (settingsMode) root.addView(
            button("자녀 마지막 위치에 장소 추가") {
                val latest = latestByDevice.values.filterNotNull()
                    .maxByOrNull { it.recordedAtMs }
                if (latest == null) {
                    Toast.makeText(
                        this,
                        "아직 받은 자녀 위치가 없어요. 지금 위치를 먼저 요청해 주세요.",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    showPlaceDialog(null, latest.lat, latest.lng)
                }
            }.withBottom(14),
        )
        // 입출입 기록은 기록 탭 위치 하위탭으로 옮겼다 (2026-12-26).
        // 위치 탭은 날짜 → 지도 → 위치 로그(세션)만 남긴다.
        eventsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        root.addView(eventsBox)

        if (!settingsMode) root.addView(text("위치 로그", 18f, bold = true).withBottom(6))
        routeList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (settingsMode) View.GONE else View.VISIBLE
        }
        root.addView(routeList)

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(tokens.bg)
        }
        shell.addView(
            ScrollView(this).apply { addView(root) },
            LinearLayout.LayoutParams(-1, 0, 1f),
        )
        shell.addView(bottomNavBar())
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
    }

    override fun onPause() {
        mapView?.onPause()
        super.onPause()
    }

    override fun onStop() {
        mapView?.onStop()
        super.onStop()
    }

    override fun onDestroy() {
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
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = rounded(tokens.card)
            }
            val label = text(
                deviceNames.getOrNull(index) ?: "자녀 기기 ${index + 1}",
                16f,
            )
            row.addView(label.weighted(1f))
            val toggle = Switch(this).apply {
                setTextColor(tokens.ink)
                isEnabled = false
                contentDescription = "${label.text} 위치 수집"
            }
            row.addView(toggle)
            switchesBox.addView(row.withBottom(8))
            LocationSync.fetchEnabled(this, deviceId) { enabled ->
                if (enabled == null) {
                    toggle.isEnabled = false
                    statusView.text = "수집 설정을 불러오지 못했어요. 네트워크를 확인해 주세요."
                } else {
                    toggle.isChecked = enabled
                    toggle.isEnabled = true
                }
            }
            toggle.setOnCheckedChangeListener { _, checked ->
                if (!toggle.isEnabled) return@setOnCheckedChangeListener
                toggle.isEnabled = false
                LocationSync.setEnabled(this, deviceId, checked) { result ->
                    toggle.isEnabled = true
                    if (!result.ok) toggle.isChecked = !checked
                    Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                    if (result.ok && checked) {
                        statusView.text =
                            "수집을 켰어요. 자녀 기기 설정에서 위치 공유 허용도 켜 주세요."
                    }
                }
            }
        }
    }

    private fun listenLatestAndRequests() {
        deviceIds.forEach { deviceId ->
            LocationSync.listenLatest(this, deviceId) { latest ->
                latestByDevice = latestByDevice + (deviceId to latest)
                updateLatestStatus()
                drawRoute()
            }?.let { listeners += it }
            LocationSync.listenRequest(this, deviceId) { request ->
                if (request == null) return@listenRequest
                statusView.text = when (request.status) {
                    "requested" -> "실시간 위치 요청 중… 자녀 기기 응답을 기다리고 있어요."
                    "done" -> "실시간 위치를 받았어요. ${latestText()}"
                    "failed" -> request.message.ifBlank {
                        "자녀 기기가 응답하지 않았어요. ${latestText()}"
                    }
                    else -> statusView.text
                }
                if (request.status == "done") refreshRoute()
            }?.let { listeners += it }
        }
    }

    private fun latestText(): String {
        val latest = latestByDevice.values.filterNotNull()
            .maxByOrNull { it.recordedAtMs }
            ?: return "아직 받은 위치가 없어요."
        return "마지막 위치 ${formatTime(latest.recordedAtMs)}" +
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
            drawRoute()
        }?.let { listeners += it }
        if (childId.isNotBlank()) {
            LocationSync.listenChildEvents(this, childId) { events ->
                placeEvents = events
                renderEvents()
            }?.let { listeners += it }
        }
    }

    private fun renderPlaces() {
        if (!::placesBox.isInitialized) return
        placesBox.removeAllViews()
        if (places.isEmpty()) {
            placesBox.addView(
                text(
                    "등록된 장소가 없어요. 아래 버튼으로 집·학교·학원을 추가하세요.",
                    14f,
                    color = tokens.muted,
                ).withBottom(4),
            )
            return
        }
        places.forEach { place ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = rounded(tokens.card)
            }
            val label = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            label.addView(text(place.name, 16f, bold = true))
            label.addView(
                text(
                    "반경 ${place.radiusM}m · $childName 알림 " +
                        if (childId in place.alertChildIds) "켜짐" else "꺼짐",
                    13f,
                    color = tokens.muted,
                ),
            )
            row.addView(label)
            val toggle = Switch(this).apply {
                setTextColor(tokens.ink)
                isChecked = childId in place.alertChildIds
                contentDescription = "${place.name} $childName 알림"
            }
            toggle.setOnCheckedChangeListener { _, checked ->
                val next = if (checked) {
                    (place.alertChildIds + childId).distinct()
                } else {
                    place.alertChildIds - childId
                }
                toggle.isEnabled = false
                LocationSync.savePlace(
                    this, place.id, place.name, place.lat, place.lng,
                    place.radiusM, next,
                ) { result ->
                    toggle.isEnabled = true
                    if (!result.ok) {
                        toggle.isChecked = !checked
                        Toast.makeText(
                            this, result.message, Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
            row.addView(toggle)
            row.addView(button("수정") {
                showPlaceDialog(place, place.lat, place.lng)
            })
            placesBox.addView(row.withBottom(8))
        }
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
        placeEvents.take(20).forEach { event ->
            val verb = if (event.type == "enter") "도착" else "출발"
            eventsBox.addView(
                cardText(
                    "${formatTime(event.recordedAtMs)} · " +
                        "${event.placeName} $verb",
                ),
            )
        }
    }

    private fun showPlaceDialog(
        existing: LocationSync.Place?,
        lat: Double,
        lng: Double,
    ) {
        val radii = listOf(100, 150, 200, 300, 500)
        var radiusIndex = radii.indexOf(
            existing?.radiusM ?: LocationPolicy.PLACE_RADIUS_DEFAULT_M,
        ).coerceAtLeast(0)
        val nameInput = EditText(this).apply {
            setTextColor(tokens.ink)
            setHintTextColor(tokens.muted)
            hint = "장소 이름 (예: 집, 학교, 학원)"
            setText(existing?.name ?: "")
            setSingleLine(true)
        }
        val radiusGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
        }
        radii.forEachIndexed { index, radius ->
            radiusGroup.addView(RadioButton(this).apply {
                setTextColor(tokens.ink)
                id = index + 1
                text = "반경 ${radius}m"
                isChecked = index == radiusIndex
            })
        }
        radiusGroup.setOnCheckedChangeListener { _, checkedId ->
            if (checkedId > 0) radiusIndex = checkedId - 1
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(nameInput)
            addView(
                text(
                    "반경이 클수록 일찍 알려요. 학교·학원은 150~200m를 권해요.",
                    13f,
                    color = tokens.muted,
                ).withBottom(4),
            )
            addView(radiusGroup)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "장소 추가" else "장소 수정")
            .setView(box)
            .setPositiveButton("저장") { _, _ ->
                val name = nameInput.text.toString().trim()
                if (name.isBlank()) {
                    Toast.makeText(
                        this, "장소 이름을 입력해 주세요.", Toast.LENGTH_LONG,
                    ).show()
                    return@setPositiveButton
                }
                // New places alert for this child by default; the
                // per-place switch can turn it off right away.
                val alertChildIds = existing?.alertChildIds
                    ?: listOf(childId).filter { it.isNotBlank() }
                LocationSync.savePlace(
                    this, existing?.id, name, lat, lng,
                    radii[radiusIndex], alertChildIds,
                ) { result ->
                    Toast.makeText(
                        this, result.message, Toast.LENGTH_LONG,
                    ).show()
                    if (result.ok) pendingCoord = null
                }
            }
            .setNegativeButton("취소", null)
        if (existing != null) {
            dialog.setNeutralButton("삭제") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("'${existing.name}' 장소를 지울까요?")
                    .setMessage("이 장소의 입출입 알림도 함께 멈춰요.")
                    .setPositiveButton("삭제") { _, _ ->
                        LocationSync.deletePlace(this, existing) { result ->
                            Toast.makeText(
                                this, result.message, Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                    .setNegativeButton("취소", null)
                    .show()
            }
        }
        dialog.show()
    }

    private fun requestRealtime() {
        if (deviceIds.isEmpty()) {
            Toast.makeText(this, "연결된 자녀 기기가 없어요.", Toast.LENGTH_LONG).show()
            return
        }
        statusView.text = "실시간 위치 요청 중… 자녀 기기 응답을 기다리고 있어요."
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
        }.show()
    }

    private fun refreshRoute() {
        cameraMoveRequested = true
        dayView.text = dayKey
        if (childId.isBlank()) return
        statusView.text = "$dayKey 경로를 불러오는 중…"
        LocationSync.fetchRoute(this, childId, dayKey) { points, error ->
            routeLoaded = true
            if (points == null) {
                statusView.text = "경로를 불러오지 못했어요. ${error ?: ""}"
                routePoints = emptyList()
            } else {
                routePoints = points
                statusView.text = if (points.isEmpty()) {
                    "$dayKey 위치 기록이 없어요. ${latestText()}"
                } else {
                    "$dayKey 위치 ${points.size}건 · ${latestText()}"
                }
            }
            renderRouteList()
            drawRoute()
        }
    }

    private fun currentStays(): List<LocationPolicy.StaySegment> =
        LocationPolicy.staySegments(
            routePoints.map { Triple(it.lat, it.lng, it.recordedAtMs) },
        ).filter { it.isPlace }

    private fun routePointList(): List<LocationPolicy.RoutePoint> =
        routePoints.map {
            LocationPolicy.RoutePoint(it.lat, it.lng, it.recordedAtMs, it.mode)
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
                    "이 날짜에는 기록이 없어요. 수집을 켜고 자녀 기기에서 " +
                        "위치 권한을 허용하면 경로가 쌓여요.",
                    14f,
                    color = tokens.muted,
                ),
            )
            return
        }
        // 달토끼 체류 기준: 80m 안 연속 기록은 한 체류로 묶고,
        // 목록은 최근 거점이 위로 온다(RouteListOrder). 거점 아래
        // 줄은 그 거점으로 들어온 이동이다.
        val stays = currentStays()
        val distanceKm = LocationPolicy.totalDistanceM(routePointList()) / 1000.0
        routeList.addView(
            cardText(
                "이동 약 ${"%.1f".format(distanceKm)}km · 체류 ${stays.size}곳" +
                    " · 기록 ${routePoints.size}건",
            ),
        )
        var pinNumber = 0
        val pinNumbers = stays.map { stay ->
            if (stay.endMs - stay.startMs >= LocationPolicy.PIN_MIN_STAY_MS) {
                ++pinNumber
            } else {
                0
            }
        }
        stays.indices.reversed().take(20).forEach { index ->
            val stay = stays[index]
            val minutes = ((stay.endMs - stay.startMs) / 60_000L).coerceAtLeast(0L)
            val placeName = placeNameFor(stay.lat, stay.lng)
            val pin = if (pinNumbers[index] > 0) "${pinNumbers[index]}. " else ""
            val selected = stay.startMs == selectedStayStartMs
            val card = cardText(
                "$pin${placeName ?: "체류"} " +
                    "${formatTime(stay.startMs)}~${formatTime(stay.endMs)}" +
                    " · ${minutes}분 · 기록 ${stay.sampleCount}건" +
                    if (selected) " · 선택됨" else "",
            )
            card.isClickable = true
            card.setOnClickListener {
                // 다시 누르면 선택 해제(RouteScreen): 카메라는
                // 하루 전체로 돌아간다.
                selectedStayStartMs =
                    if (selected) -1L else stay.startMs
                cameraMoveRequested = true
                renderRouteList()
                drawRoute()
            }
            routeList.addView(card)
            if (index > 0) {
                val prev = stays[index - 1]
                val moveM = LocationPolicy.distanceM(
                    prev.lat, prev.lng, stay.lat, stay.lng,
                )
                val moveMin = ((stay.startMs - prev.endMs) / 60_000L)
                    .coerceAtLeast(0L)
                val modes = routePoints.filter {
                    it.recordedAtMs in prev.endMs..stay.startMs
                }.map { it.mode }
                val modeLabel = when {
                    "car" in modes -> "차량"
                    "walk" in modes -> "도보"
                    else -> "이동"
                }
                routeList.addView(
                    text(
                        "↑ $modeLabel 약 ${"%.1f".format(moveM / 1000.0)}km" +
                            " · ${moveMin}분",
                        13f,
                        color = tokens.muted,
                    ).withBottom(8),
                )
            }
        }
        routeList.addView(
            text("기록", 16f, bold = true).withBottom(6),
        )
        routePoints.asReversed().take(100).forEach { point ->
            val source = if (point.source == "realtime") "실시간" else "자동"
            val modeLabel = when (point.mode) {
                "car" -> " · 차량"
                "walk" -> " · 도보"
                "stop" -> " · 정지"
                else -> ""
            }
            routeList.addView(
                cardText(
                    "${formatTime(point.recordedAtMs)} · $source$modeLabel" +
                        (point.accuracyM?.let { " · 정확도 약 ${it.toInt()}m" } ?: ""),
                ),
            )
        }
        if (routePoints.size > 100) {
            routeList.addView(text("최근 100건만 목록으로 보여요.", 13f))
        }
    }

    private fun drawRoute() {
        val map = naverMap ?: return
        routeLines.forEach { it.map = null }
        routeLines.clear()
        markers.forEach { it.map = null }
        markers.clear()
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
                captionText = place.name
                this.map = map
            }
        }
        pendingCoord?.let { coord ->
            markers += Marker().apply {
                position = coord
                captionText = "고른 위치"
                this.map = map
            }
        }

        // RoutePath: session colours, walk dashed, spikes removed,
        // stay interiors collapsed to the numbered pin (15분+).
        val segments = LocationPolicy.drawSegments(routePointList())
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
        var pinNumber = 0
        stays.forEach { stay ->
            if (stay.endMs - stay.startMs < LocationPolicy.PIN_MIN_STAY_MS) {
                return@forEach
            }
            pinNumber += 1
            val number = pinNumber
            markers += Marker().apply {
                position = LatLng(stay.lat, stay.lng)
                captionText = "$number ${placeNameFor(stay.lat, stay.lng) ?: "체류"}" +
                    " ${formatTime(stay.startMs)}"
                this.map = map
            }
        }
        val lastPoint = routePoints.lastOrNull()
        val latest = latestByDevice.values.filterNotNull()
            .maxByOrNull { it.recordedAtMs }
        val focus = when {
            latest != null &&
                (lastPoint == null || latest.recordedAtMs >= lastPoint.recordedAtMs) ->
                LatLng(latest.lat, latest.lng)
            lastPoint != null -> LatLng(lastPoint.lat, lastPoint.lng)
            else -> null
        }
        if (focus != null) {
            markers += Marker().apply {
                position = focus
                captionText = childName
                this.map = map
            }
        }
        // RouteCamera: periodic redraws keep the user's camera.
        if (!cameraMoveRequested || !routeLoaded) return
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
        val map = MapView(this)
        mapView = map
        map.onCreate(state)
        map.layoutParams = LinearLayout.LayoutParams(-1, dp(360)).apply {
            bottomMargin = dp(12)
        }
        container.addView(map)
        if (alreadyStarted) {
            map.onStart()
            map.onResume()
        }
        map.getMapAsync { ready ->
            naverMap = ready
            ready.uiSettings.isZoomControlEnabled = true
            ready.setOnMapClickListener { _, coord ->
                if (!settingsMode) return@setOnMapClickListener
                pendingCoord = coord
                Toast.makeText(
                    this,
                    "장소 위치를 골랐어요. 아래 '장소 추가'를 눌러 주세요.",
                    Toast.LENGTH_SHORT,
                ).show()
                drawRoute()
            }
            drawRoute()
        }
    }

    /** #213: 하단 탭은 위치 화면에서도 항상 유지한다. */
    private fun bottomNavBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(tokens.card)
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        val tabs = listOf(
            "home" to "홈", "history" to "기록",
            "location" to "위치", "settings" to "설정",
        )
        val active = if (settingsMode) "settings" else "location"
        tabs.forEach { (key, label) ->
            val cell = text(
                label, 13f, bold = key == active, center = true,
                color = if (key == active) {
                    tokens.primaryDark
                } else {
                    tokens.muted
                },
            ).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
                isClickable = true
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
                                    .putExtra(EXTRA_SETTINGS_MODE, false),
                            )
                            finish()
                        }
                        else -> openMainTab(key)
                    }
                }
            }
            bar.addView(cell)
        }
        return bar
    }

    private fun openMainTab(tab: String) {
        val main = Intent().setClassName(
            packageName,
            "com.kimsh5725.studyreward.MainActivity",
        ).apply {
            putExtra(EXTRA_OPEN_PARENT_TAB, tab)
            putExtra(EXTRA_CHILD_ID, childId)
            addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        }
        startActivity(main)
        finish()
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
        const val EXTRA_SETTINGS_MODE = "settings_mode"
        const val EXTRA_OPEN_PARENT_TAB = "open_parent_tab"
    }
}
