package com.kimsh5725.studyreward.location

import android.app.Activity
import android.app.DatePickerDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.firestore.ListenerRegistration
import com.kimsh5725.studyreward.BuildConfig
import com.kimsh5725.studyreward.domain.LocationPolicy
import com.kimsh5725.studyreward.sync.LocationSync
import com.naver.maps.geometry.LatLng
import com.naver.maps.geometry.LatLngBounds
import com.naver.maps.map.CameraUpdate
import com.naver.maps.map.MapView
import com.naver.maps.map.NaverMap
import com.naver.maps.map.overlay.Marker
import com.naver.maps.map.overlay.PathOverlay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Parent location tab (위치 MVP 1단계): Naver map, dated route,
 * per-device collection switch and realtime request. Places,
 * radius and enter/exit alerts are stage 2.
 */
class ParentLocationActivity : Activity() {

    private var childId: String = ""
    private var childName: String = "자녀"
    private var deviceIds: List<String> = emptyList()
    private var deviceNames: List<String> = emptyList()
    private var dayKey: String = LocationPolicy.dayKey(System.currentTimeMillis())

    private var mapView: MapView? = null
    private var naverMap: NaverMap? = null
    private var routePath: PathOverlay? = null
    private val markers = mutableListOf<Marker>()
    private var routePoints: List<LocationSync.Point> = emptyList()
    private var latestByDevice: Map<String, LocationSync.Latest?> = emptyMap()
    private val listeners = mutableListOf<ListenerRegistration>()

    private lateinit var statusView: TextView
    private lateinit var dayView: TextView
    private lateinit var routeList: LinearLayout
    private lateinit var switchesBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        childId = intent.getStringExtra(EXTRA_CHILD_ID).orEmpty()
        childName = intent.getStringExtra(EXTRA_CHILD_NAME) ?: "자녀"
        deviceIds = intent.getStringArrayExtra(EXTRA_DEVICE_IDS)?.toList().orEmpty()
        deviceNames = intent.getStringArrayExtra(EXTRA_DEVICE_NAMES)?.toList().orEmpty()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
            setBackgroundColor(Color.rgb(255, 248, 240))
        }
        root.addView(text("위치", 26f, bold = true))
        root.addView(
            text(
                "$childName 위치 경로예요. 수집은 기기별로 켜고, " +
                    "자녀 기기에서도 위치 권한을 허용해야 동작해요.",
                14f,
                color = Color.rgb(107, 114, 128),
            ).withBottom(12),
        )

        if (BuildConfig.NAVER_MAP_KEY_ID.isBlank()) {
            root.addView(
                cardText(
                    "지도 키가 이 빌드에 들어 있지 않아 지도를 표시할 수 없어요. " +
                        "아래 목록과 실시간 요청은 그대로 쓸 수 있어요.",
                ),
            )
        } else {
            val map = MapView(this)
            mapView = map
            map.onCreate(savedInstanceState)
            map.layoutParams = LinearLayout.LayoutParams(-1, dp(360)).apply {
                bottomMargin = dp(12)
            }
            root.addView(map)
            map.getMapAsync { ready ->
                naverMap = ready
                ready.uiSettings.isZoomControlEnabled = true
                drawRoute()
            }
        }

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
        root.addView(dayRow.withBottom(10))

        statusView = text("위치를 불러오는 중…", 15f).withBottom(10)
        root.addView(statusView)

        root.addView(
            button("지금 위치 요청") { requestRealtime() }.withBottom(14),
        )

        root.addView(text("기기별 위치 수집", 18f, bold = true).withBottom(6))
        switchesBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(switchesBox.withBottom(14))

        root.addView(text("날짜별 경로", 18f, bold = true).withBottom(6))
        routeList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(routeList)

        setContentView(ScrollView(this).apply { addView(root) })

        if (childId.isBlank() || deviceIds.isEmpty()) {
            statusView.text =
                "연결된 자녀 기기가 없어요. 먼저 자녀 기기를 페어링해 주세요."
        } else {
            LocationSync.cleanupOldPoints(this)
            buildSwitches()
            listenLatestAndRequests()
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
                background = rounded(Color.WHITE)
            }
            val label = text(
                deviceNames.getOrNull(index) ?: "자녀 기기 ${index + 1}",
                16f,
            )
            row.addView(label.weighted(1f))
            val toggle = Switch(this).apply {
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
        dayView.text = dayKey
        if (childId.isBlank()) return
        statusView.text = "$dayKey 경로를 불러오는 중…"
        LocationSync.fetchRoute(this, childId, dayKey) { points, error ->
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

    private fun renderRouteList() {
        routeList.removeAllViews()
        if (routePoints.isEmpty()) {
            routeList.addView(
                text(
                    "이 날짜에는 기록이 없어요. 수집을 켜고 자녀 기기에서 " +
                        "위치 권한을 허용하면 경로가 쌓여요.",
                    14f,
                    color = Color.rgb(107, 114, 128),
                ),
            )
            return
        }
        // 달토끼 체류 기준: 80m 안 연속 기록은 한 체류로 묶는다.
        val stays = LocationPolicy.staySegments(
            routePoints.map { Triple(it.lat, it.lng, it.recordedAtMs) },
        ).filter { it.isPlace }
        stays.asReversed().take(20).forEach { stay ->
            val minutes = ((stay.endMs - stay.startMs) / 60_000L).coerceAtLeast(0L)
            routeList.addView(
                cardText(
                    "체류 ${formatTime(stay.startMs)}~${formatTime(stay.endMs)}" +
                        " · ${minutes}분 · 기록 ${stay.sampleCount}건",
                ),
            )
        }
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
        routePath?.map = null
        routePath = null
        markers.forEach { it.map = null }
        markers.clear()

        val coords = routePoints.map { LatLng(it.lat, it.lng) }
        if (coords.size >= 2) {
            routePath = PathOverlay().apply {
                this.coords = coords
                width = dp(5)
                color = Color.rgb(255, 107, 107)
                outlineWidth = dp(1)
                outlineColor = Color.WHITE
                this.map = map
            }
        }
        coords.firstOrNull()?.let { first ->
            markers += Marker().apply {
                position = first
                captionText = "시작"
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
        when {
            coords.size >= 2 -> {
                val bounds = LatLngBounds.Builder().apply {
                    coords.forEach { include(it) }
                    focus?.let { include(it) }
                }.build()
                map.moveCamera(CameraUpdate.fitBounds(bounds, dp(48)))
            }
            focus != null -> {
                map.moveCamera(CameraUpdate.scrollAndZoomTo(focus, 15.0))
            }
        }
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
            cornerRadius = dp(14).toFloat()
            setColor(color)
        }

    private fun text(
        value: String,
        size: Float,
        bold: Boolean = false,
        center: Boolean = false,
        color: Int = Color.rgb(31, 41, 55),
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
            background = rounded(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(8)
            }
        }

    private fun button(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 15f
            minHeight = dp(48)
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
    }
}
