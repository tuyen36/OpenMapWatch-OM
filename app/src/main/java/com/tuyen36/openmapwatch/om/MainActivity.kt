package com.tuyen36.openmapwatch.om

import android.Manifest
import android.app.PendingIntent
import android.content.res.Configuration
import android.location.Location
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import app.organicmaps.sdk.Framework
import app.organicmaps.sdk.Map as OMMap
import app.organicmaps.sdk.MapController
import app.organicmaps.sdk.MapRenderingListener
import app.organicmaps.sdk.MapStyle
import app.organicmaps.sdk.OrganicMaps
import app.organicmaps.sdk.PlacePageActivationListener
import app.organicmaps.sdk.bookmarks.data.MapObject
import app.organicmaps.sdk.location.LocationListener
import app.organicmaps.sdk.location.LocationState
import app.organicmaps.sdk.location.LocationUtils
import app.organicmaps.sdk.location.SensorListener
import app.organicmaps.sdk.widget.placepage.PlacePageData
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.snackbar.Snackbar
import java.io.IOException
import java.util.Locale

/**
 * OpenMapWatch-OM — Bước 1: nền tảng bản đồ ngoại tuyến bằng Organic Maps SDK.
 *
 * - Khởi tạo native core (OrganicMaps), hiển thị bản đồ thế giới có sẵn (offline).
 * - Kéo/phóng bản đồ, nút vị trí của tôi (xin quyền vị trí), chạm vào địa điểm để xem thông tin.
 *
 * Các bước sau sẽ bổ sung: tải vùng bản đồ, tìm kiếm offline, chỉ đường/dẫn đường,
 * và màn hình phụ HTTP cho BlackBerry 9800.
 */
class MainActivity :
    AppCompatActivity(),
    MapRenderingListener,
    PlacePageActivationListener,
    LocationState.ModeChangeListener,
    LocationListener,
    SensorListener {

    private lateinit var organicMaps: OrganicMaps
    private var mapController: MapController? = null
    private val onMapsReady = Runnable {
        if (!isFinishing && !isDestroyed && mapController == null) onCoreInitialized()
    }
    private lateinit var myPositionFab: FloatingActionButton
    private var placeSnackbar: Snackbar? = null
    private var pendingLocationResult = false

    private val locationPermissionsRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions(), ::onLocationPermissionsResult)

    private val locationResolutionRequest =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                pendingLocationResult = true
                processPendingLocationResult()
            } else {
                onLocationDisabled()
            }
        }

    // Chạm nút Back để đóng thẻ địa điểm đang chọn (chỉ bật khi đang có địa điểm được chọn).
    private val closePlacePageOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            Framework.nativeDeactivatePopup()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as OpenMapWatchApp
        organicMaps = app.organicMaps
        try {
            app.initialize()
        } catch (e: IOException) {
            Toast.makeText(this, getString(R.string.init_failed, e.message), Toast.LENGTH_LONG).show()
            finish()
        }
        // SDK nạp bản đồ bất đồng bộ; chỉ dựng MapView và dùng API native khi mapsReadiness sẵn sàng.
        app.mapsReadiness.runWhenReady(onMapsReady)
    }

    private fun onCoreInitialized() {
        if (isFinishing || isDestroyed) return

        // Chọn style bản đồ theo chế độ sáng/tối của hệ thống.
        val isNightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val mapStyle = if (isNightMode) MapStyle.Dark else MapStyle.Clear
        if (OMMap.isEngineCreated()) {
            MapStyle.set(mapStyle)
        } else {
            MapStyle.mark(mapStyle)
        }

        setContentView(R.layout.activity_main)

        // MapController gắn MapView với vòng đời activity và quản lý rendering engine.
        val controller =
            MapController(findViewById(R.id.map), organicMaps.locationHelper, this, ::onUnsupportedGraphics, false)
        lifecycle.addObserver(controller)
        mapController = controller

        myPositionFab = findViewById(R.id.my_position)
        // Chuyển chế độ vị trí: NOT_FOLLOW -> FOLLOW -> FOLLOW_AND_ROTATE -> ...
        myPositionFab.setOnClickListener { LocationState.nativeSwitchToNextMode() }
        findViewById<View>(R.id.zoom_in).setOnClickListener { OMMap.zoomIn() }
        findViewById<View>(R.id.zoom_out).setOnClickListener { OMMap.zoomOut() }

        // Bản đồ vẽ full màn hình: đẩy widget (la bàn, thước tỉ lệ, bản quyền) và nút ra khỏi system bar.
        val mapButtons = findViewById<View>(R.id.map_buttons)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, windowInsets ->
            val insets =
                windowInsets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val fabMargin = resources.getDimensionPixelOffset(R.dimen.fab_margin)
            (mapButtons.layoutParams as ViewGroup.MarginLayoutParams).apply {
                leftMargin = fabMargin + insets.left
                rightMargin = fabMargin + insets.right
                bottomMargin = fabMargin + insets.bottom
            }
            mapButtons.requestLayout()
            findViewById<View>(R.id.txt_hint).apply {
                (layoutParams as ViewGroup.MarginLayoutParams).topMargin = fabMargin / 2 + insets.top
                requestLayout()
            }
            mapController?.updateCompassOffset(insets.right, insets.top)
            mapController?.updateBottomWidgetsOffset(insets.left, insets.bottom)
            windowInsets
        }
        ViewCompat.requestApplyInsets(findViewById(R.id.root))

        onBackPressedDispatcher.addCallback(this, closePlacePageOnBack)
        Framework.nativePlacePageActivationListener(this)
        LocationState.nativeSetListener(this)
        if (OMMap.isEngineCreated()) onMyPositionModeChanged(LocationState.getMode())
        processPendingLocationResult()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resumeLocation()
    }

    override fun onResume() {
        super.onResume()
        if (mapController != null) {
            resumeLocation()
            processPendingLocationResult()
        }
    }

    @Suppress("DEPRECATION") // WindowManager cung cấp display của activity trên API 21+ trước khi view gắn vào window.
    private fun resumeLocation() {
        organicMaps.sensorHelper.setRotation(windowManager.defaultDisplay.rotation)
        organicMaps.sensorHelper.addListener(this)
        organicMaps.locationHelper.addListener(this)
        organicMaps.locationHelper.resumeLocationInForeground()
    }

    override fun onPause() {
        if (mapController != null) {
            organicMaps.sensorHelper.removeListener(this)
            organicMaps.locationHelper.removeListener(this)
        }
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        // Tiết kiệm pin khi app ở nền.
        if (mapController != null && !isChangingConfigurations) {
            organicMaps.locationHelper.stop()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        organicMaps.mapsReadiness.cancel(onMapsReady)
        if (mapController != null) {
            LocationState.nativeRemoveListener()
            Framework.nativeRemovePlacePageActivationListener(this)
        }
    }

    /** Native gọi mỗi khi chế độ vị trí đổi (bấm nút hoặc khi rendering engine khởi động). */
    override fun onMyPositionModeChanged(newMode: Int) {
        myPositionFab.setImageResource(
            when (newMode) {
                LocationState.FOLLOW, LocationState.FOLLOW_AND_ROTATE -> R.drawable.ic_my_location
                else -> R.drawable.ic_location_searching
            },
        )

        val locationHelper = organicMaps.locationHelper
        if (newMode == LocationState.NOT_FOLLOW_NO_POSITION) {
            if (locationHelper.isActive) locationHelper.stop()
            return
        }

        if (!LocationUtils.checkLocationPermission(this)) {
            LocationState.nativeOnLocationError(LocationState.ERROR_DENIED)
            locationPermissionsRequest.launch(
                arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
            )
            return
        }
        locationHelper.restartWithNewMode()
    }

    private fun onLocationPermissionsResult(grants: Map<String, Boolean>) {
        pendingLocationResult = true
        processPendingLocationResult()
    }

    override fun onLocationUpdated(location: Location) = Unit

    override fun onLocationDisabled() {
        Toast.makeText(this, R.string.location_services_off, Toast.LENGTH_LONG).show()
    }

    override fun onLocationResolutionRequired(pendingIntent: PendingIntent) {
        locationResolutionRequest.launch(IntentSenderRequest.Builder(pendingIntent).build())
    }

    override fun onRenderingCreated() {
        updateCompass()
        processPendingLocationResult()
    }

    override fun onRenderingRestored() {
        updateCompass()
        processPendingLocationResult()
    }

    override fun onCompassUpdated(north: Double) {
        if (OMMap.isEngineCreated()) OMMap.onCompassUpdated(north, false)
    }

    private fun updateCompass() {
        val north = organicMaps.sensorHelper.savedNorth
        if (!north.isNaN()) onCompassUpdated(north)
    }

    private fun onUnsupportedGraphics() {
        Toast.makeText(this, R.string.unsupported_graphics, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun processPendingLocationResult() {
        if (!pendingLocationResult || mapController == null || !OMMap.isEngineCreated() ||
            isFinishing || isDestroyed
        ) {
            return
        }
        pendingLocationResult = false
        if (!LocationUtils.checkLocationPermission(this)) {
            Snackbar.make(findViewById(R.id.root), R.string.location_denied, Snackbar.LENGTH_LONG).show()
            return
        }
        if (LocationState.getMode() == LocationState.NOT_FOLLOW_NO_POSITION) {
            LocationState.nativeSwitchToNextMode()
        } else {
            organicMaps.locationHelper.resumeLocationInForeground()
        }
    }

    // Native gọi khi người dùng chạm vào một địa điểm trên bản đồ.
    override fun onPlacePageActivated(data: PlacePageData) {
        val place = data as? MapObject ?: return
        val coordinates = String.format(Locale.US, "%.5f, %.5f", place.lat, place.lon)
        val description = listOf(place.title, place.subtitle, coordinates)
            .filter { it.isNotBlank() }
            .joinToString("\n")
        closePlacePageOnBack.isEnabled = true
        placeSnackbar = Snackbar.make(findViewById(R.id.root), description, Snackbar.LENGTH_INDEFINITE)
            .setTextMaxLines(3)
            .setAnchorView(findViewById(R.id.map_buttons))
            .also { it.show() }
    }

    override fun onPlacePageDeactivated() {
        closePlacePageOnBack.isEnabled = false
        placeSnackbar?.dismiss()
        placeSnackbar = null
    }
}
