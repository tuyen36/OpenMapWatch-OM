package com.tuyen36.openmapwatch.om

import android.Manifest
import android.app.PendingIntent
import android.app.UiModeManager
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.location.Location
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.format.Formatter
import android.util.Log
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.os.BundleCompat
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
import app.organicmaps.sdk.Router
import app.organicmaps.sdk.bookmarks.data.MapObject
import app.organicmaps.sdk.downloader.CountryItem
import app.organicmaps.sdk.downloader.MapManager
import app.organicmaps.sdk.location.LocationListener
import app.organicmaps.sdk.location.LocationState
import app.organicmaps.sdk.location.LocationUtils
import app.organicmaps.sdk.location.SensorListener
import app.organicmaps.sdk.routing.CarDirection
import app.organicmaps.sdk.routing.PedestrianDirection
import app.organicmaps.sdk.routing.ResultCodes
import app.organicmaps.sdk.routing.RoutingController
import app.organicmaps.sdk.routing.RoutingInfo
import app.organicmaps.sdk.search.MapSearchListener
import app.organicmaps.sdk.search.SearchEngine
import app.organicmaps.sdk.search.SearchListener
import app.organicmaps.sdk.search.SearchResult
import app.organicmaps.sdk.sound.TtsPlayer
import app.organicmaps.sdk.util.Config
import app.organicmaps.sdk.util.Distance
import app.organicmaps.sdk.widget.placepage.PlacePageData
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.snackbar.Snackbar
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * OpenMapWatch-OM — Bước 1 + 2 + 3: bản đồ ngoại tuyến Organic Maps, tải vùng bản đồ, tìm kiếm offline,
 * chỉ đường/dẫn đường offline kèm đọc hướng dẫn bằng TTS tiếng Việt.
 *
 * - Khởi tạo native core (OrganicMaps), hiển thị bản đồ thế giới có sẵn (offline).
 * - Kéo/phóng bản đồ, nút vị trí của tôi (xin quyền vị trí), chạm vào địa điểm để xem thông tin.
 * - Nút 🔍: tìm địa điểm/danh mục trong các vùng bản đồ đã tải (SearchEngine, offline).
 * - Nút ⬇: tìm vùng bản đồ (ví dụ "Việt Nam") rồi tải/hủy/cập nhật (MapManager + StorageCallback).
 * - Chạm địa điểm → "Chỉ đường": lập lộ trình từ vị trí hiện tại (đi bộ / xe đạp / ô tô), tự tải
 *   bản đồ còn thiếu nếu cần, hiển thị hướng dẫn rẽ và đọc bằng TTS tiếng Việt.
 *
 * Bước sau: màn hình phụ HTTP cho BlackBerry 9800 (port từ OpenMapWatch v1.3).
 */
class MainActivity :
    AppCompatActivity(),
    MapRenderingListener,
    PlacePageActivationListener,
    LocationState.ModeChangeListener,
    LocationListener,
    SensorListener,
    MapSearchListener,
    SearchListener,
    MapManager.StorageCallback,
    RoutingController.Container {

    private lateinit var organicMaps: OrganicMaps
    private lateinit var mapView: LongPressMapView
    private var mapController: MapController? = null
    private val onMapsReady = Runnable {
        if (!isFinishing && !isDestroyed && mapController == null) onCoreInitialized()
    }
    private lateinit var myPositionFab: FloatingActionButton
    private var placeSnackbar: Snackbar? = null
    private var pendingLocationResult = false

    // --- Nhấn giữ trên bản đồ, vị trí đã lưu (★), chế độ sáng/tối ---
    private lateinit var savedPlaces: SavedPlacesStore
    private var pendingLongPress = false
    private var pendingLongPressUntil = 0L
    private val pendingLongPressTimeout = Runnable {
        pendingLongPress = false
        pendingLongPressUntil = 0L
    }
    private var placeActionsDialog: BottomSheetDialog? = null
    private var placeActionsPlace: MapObject? = null
    private var savedPlacesDialog: BottomSheetDialog? = null
    private var savedPlacesAdapter: SavedPlacesAdapter? = null
    private var savedPlacesStatus: TextView? = null
    private var savedPlacesList: ListView? = null
    private var appliedMapDark: Boolean? = null

    // --- Tìm kiếm địa điểm & tải vùng bản đồ ---
    private var placesDialog: BottomSheetDialog? = null
    private var placesAdapter: ArrayAdapter<String>? = null
    private var placesStatus: TextView? = null
    private var mapsDialog: BottomSheetDialog? = null
    private var mapsAdapter: ArrayAdapter<String>? = null
    private var mapsStatus: TextView? = null
    private var mapsInfo: TextView? = null
    private var mapsDownloadButton: Button? = null
    private var mapsCancelButton: Button? = null

    private var regions = emptyList<MapSearchListener.Result>()
    private var places = emptyList<Pair<Int, SearchResult>>()
    private var selectedRegion: String? = null
    private var regionRequest = -1L
    private var placeRequest = -1L
    private var storageSlot = -1
    private var searchReady = false
    private var requestCounter = 0L
    private var lastProgress: MapManager.Progress? = null

    // --- Chỉ đường / dẫn đường ---
    private val routing = RoutingController.get()
    private val profiles = listOf(Router.Pedestrian, Router.Bicycle, Router.Vehicle)
    private lateinit var routePanel: View
    private lateinit var routePlanSection: View
    private lateinit var routeNavSection: View
    private lateinit var routeEndpoints: TextView
    private lateinit var routeProfileSpinner: Spinner
    private lateinit var routeStatus: TextView
    private lateinit var routeDownloadButton: Button
    private lateinit var routeStartButton: Button
    private lateinit var routeCloseButton: ImageButton
    private lateinit var routeVoiceButton: Button
    private lateinit var routeNavTurnIcon: ImageView
    private lateinit var routeNavDistance: TextView
    private lateinit var routeNavInstruction: TextView
    private lateinit var routeNavSummary: TextView
    private lateinit var routeNavCurrent: TextView
    private lateinit var routeStopButton: Button

    private var origin: MapObject? = null
    private var destination: MapObject? = null
    private var pendingDestination: MapObject? = null
    private var missingMaps = emptyList<String>()
    private var waitingForMaps = false
    private var selectedProfile = -1
    private var buildError: Int? = null
    private var buildProgress = 0
    private var routeMessage = 0
    private var updatingProfileSpinner = false
    private var profileSpinnerReady = false
    private var arrivalPending = false
    private var insetLeft = 0
    private var insetRight = 0
    private var insetBottom = 0

    // --- TTS tiếng Việt ---
    private var ttsConfigured = false
    private var configuringTts = false
    private val ttsStateListener = Runnable { onTtsStateChanged() }

    // --- Dẫn đường nền / tắt màn hình ---
    private val navHandler = Handler(Looper.getMainLooper())
    private val navigationUpdateRunnable = Runnable { processNavigationUpdate() }
    private val verifyNavigationServiceRunnable = Runnable {
        // Nếu service không vào được foreground (bị hệ thống từ chối), quay lại giữ màn hình sáng.
        if (searchReady && routing.isNavigating && navigationServiceStarted && !NavigationService.running) {
            navigationServiceStarted = false
            updateKeepScreenOn()
        }
    }
    private var activityStarted = false
    private var locationListenerAttached = false
    // Nếu Activity được tạo lại khi đang dẫn đường nền, service vẫn đang chạy: tiếp quản thay vì khởi động lại.
    private var navigationServiceStarted = NavigationService.running
    private val navigationNotificationPermissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    // --- Màn hình phụ (HTTP + Bluetooth SPP cho BlackBerry 9800) ---
    private val companionHandler = Handler(Looper.getMainLooper())
    private var companionDialogRunnable: Runnable? = null
    private var companionDialogRefresh: Runnable? = null
    private var companionDialog: AlertDialog? = null
    private var companionDialogKey: String? = null
    private var companionDialogAttempt = 0
    private var captureRunning = false
    private var captureInFlight = false
    private var lastCaptureAt = 0L
    private var lastCaptureVersion = -1L
    private var pendingBluetoothAction = BT_ACTION_NONE
    private var companionPromptInFlight = false

    private val bluetoothPermissionsRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
            companionPromptInFlight = false
            onBluetoothPermissionRequestFinished(showDeniedToast = true)
        }

    private val bluetoothSettingsRequest =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            companionPromptInFlight = false
            // Người dùng có thể vừa bật quyền "Thiết bị lân cận" trong Cài đặt ứng dụng.
            onBluetoothPermissionRequestFinished(showDeniedToast = false)
        }

    private val bluetoothEnableRequest =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            companionPromptInFlight = false
            if (result.resultCode == RESULT_OK) {
                retryCompanionBluetooth()
            } else {
                Toast.makeText(this, R.string.companion_bt_enable_failed, Toast.LENGTH_SHORT).show()
            }
            refreshCompanionDialogSoon()
        }

    private val bluetoothDiscoverableRequest =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            companionPromptInFlight = false
            if (result.resultCode != RESULT_CANCELED) {
                Toast.makeText(this, R.string.companion_bt_discoverable_started, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, R.string.companion_bt_discoverable_failed, Toast.LENGTH_SHORT).show()
            }
            refreshCompanionDialogSoon()
        }

    private val notificationPermissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            companionPromptInFlight = false
            // Xin quyền Bluetooth sau khi hộp thoại quyền thông báo đóng để không chồng 2 yêu cầu.
            // Đăng lại qua handler để một số ROM không bỏ qua yêu cầu quyền thứ hai gọi ngay trong callback.
            companionHandler.post {
                if (!isFinishing && !isDestroyed) {
                    requestBluetoothPermissionsIfNeeded(allowSettingsDialog = false)
                }
            }
        }

    // Chụp MapView (SurfaceView) bằng PixelCopy theo nhịp, nén JPEG 480×360 cho /map.jpg.
    private val captureRunnable = object : Runnable {
        override fun run() {
            if (!captureRunning) return
            // Nếu service bị tắt từ thông báo, nhả cờ giữ màn hình sáng.
            updateKeepScreenOn()
            if (!CompanionScreen.running) {
                captureRunning = false
                return
            }
            val now = SystemClock.uptimeMillis()
            val navigating = searchReady && routing.isNavigating
            val minSpacing = if (navigating) CAPTURE_NAV_MIN_MS else CAPTURE_IDLE_MIN_MS
            val maxAge = if (navigating) CAPTURE_NAV_MAX_MS else CAPTURE_IDLE_MAX_MS
            val version = CompanionScreen.state.version
            if (!captureInFlight && now - lastCaptureAt >= minSpacing &&
                (version != lastCaptureVersion || now - lastCaptureAt >= maxAge)
            ) {
                lastCaptureVersion = version
                lastCaptureAt = now
                captureInFlight = true
                captureMapFrame()
            }
            companionHandler.postDelayed(this, CAPTURE_TICK_MS)
        }
    }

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

    // Chạm Back khi đang có bảng lộ trình: đóng lộ trình (hoặc nhắc dùng nút Kết thúc khi đang dẫn đường).
    private val closeRouteOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (routing.isNavigating) {
                Toast.makeText(this@MainActivity, R.string.route_stop_hint, Toast.LENGTH_SHORT).show()
            } else {
                closeRoute()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedPlaces = SavedPlacesStore(this)
        savedInstanceState?.let {
            origin = BundleCompat.getParcelable(it, "route_origin", MapObject::class.java)
            destination = BundleCompat.getParcelable(it, "route_destination", MapObject::class.java)
            missingMaps = it.getStringArrayList("route_missing_maps").orEmpty()
            waitingForMaps = it.getBoolean("route_waiting_for_maps")
            selectedProfile = it.getInt("route_profile", -1)
            if (it.containsKey("route_build_error")) buildError = it.getInt("route_build_error")
            buildProgress = it.getInt("route_build_progress", 0)
            routeMessage = it.getInt("route_message", 0)
        }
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

        // Chọn style bản đồ theo lựa chọn sáng/tối thủ công (hoặc theo hệ thống nếu chưa chọn).
        applyMapStyle(ThemeSettings.isDarkMode(this), force = true)

        setContentView(R.layout.activity_main)

        // MapController gắn MapView với vòng đời activity và quản lý rendering engine.
        mapView = findViewById(R.id.map)
        mapView.onMapLongPress = { x, y -> onMapLongPress(x, y) }
        val controller =
            MapController(mapView, organicMaps.locationHelper, this, ::onUnsupportedGraphics, false)
        lifecycle.addObserver(controller)
        mapController = controller

        myPositionFab = findViewById(R.id.my_position)
        // Chuyển chế độ vị trí: NOT_FOLLOW -> FOLLOW -> FOLLOW_AND_ROTATE -> ...
        myPositionFab.setOnClickListener { LocationState.nativeSwitchToNextMode() }
        findViewById<View>(R.id.zoom_in).setOnClickListener { OMMap.zoomIn() }
        findViewById<View>(R.id.zoom_out).setOnClickListener { OMMap.zoomOut() }
        findViewById<View>(R.id.btn_search).setOnClickListener { openPlacesDialog() }
        findViewById<View>(R.id.btn_maps).setOnClickListener { openMapsDialog() }
        findViewById<View>(R.id.btn_companion).setOnClickListener { onCompanionClicked() }
        findViewById<View>(R.id.btn_saved).setOnClickListener { openSavedPlacesDialog() }
        findViewById<View>(R.id.btn_theme).setOnClickListener { toggleTheme() }
        updateThemeButton()
        bindRouteUi()

        // Bản đồ vẽ full màn hình: đẩy widget (la bàn, thước tỉ lệ, bản quyền) và nút ra khỏi system bar.
        val mapButtons = findViewById<View>(R.id.map_buttons)
        val topButtons = findViewById<View>(R.id.top_buttons)
        val routePanelView = findViewById<View>(R.id.route_panel)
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
            (topButtons.layoutParams as ViewGroup.MarginLayoutParams).apply {
                topMargin = fabMargin + insets.top
                rightMargin = fabMargin + insets.right
            }
            topButtons.requestLayout()
            (routePanelView.layoutParams as ViewGroup.MarginLayoutParams).apply {
                leftMargin = fabMargin / 2 + insets.left
                rightMargin = fabMargin / 2 + insets.right
                bottomMargin = fabMargin / 2 + insets.bottom
            }
            routePanelView.requestLayout()
            findViewById<View>(R.id.txt_hint).apply {
                (layoutParams as ViewGroup.MarginLayoutParams).apply {
                    topMargin = fabMargin / 2 + insets.top
                    leftMargin = fabMargin + insets.left
                }
                requestLayout()
            }
            insetLeft = insets.left
            insetRight = insets.right
            insetBottom = insets.bottom
            updateMapWidgetOffset()
            windowInsets
        }
        ViewCompat.requestApplyInsets(findViewById(R.id.root))

        // Vị trí nút la bàn phụ thuộc kích thước thực của cụm nút bản đồ / bảng lộ trình.
        mapButtons.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
                updateCompassPosition()
            }
        }
        mapView.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                updateMapWidgetOffset()
            }
        }
        findViewById<View>(R.id.root).post { updateMapWidgetOffset() }

        // Callback thêm sau được gọi trước: khi có cả thẻ địa điểm và bảng lộ trình, Back đóng thẻ địa điểm trước.
        onBackPressedDispatcher.addCallback(this, closeRouteOnBack)
        onBackPressedDispatcher.addCallback(this, closePlacePageOnBack)

        Framework.nativePlacePageActivationListener(this)
        LocationState.nativeSetListener(this)
        if (OMMap.isEngineCreated()) onMyPositionModeChanged(LocationState.getMode())
        processPendingLocationResult()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) resumeLocation()

        // Bản đồ đã nạp xong: đăng ký nhận kết quả tìm kiếm, tiến trình tải vùng và trạng thái lộ trình.
        searchReady = true
        subscribeSearch()
        onTtsStateChanged()
    }

    override fun onStart() {
        super.onStart()
        activityStarted = true
        TtsPlayer.addStateChangedListener(ttsStateListener)
        if (searchReady) {
            subscribeSearch()
            onTtsStateChanged()
        }
    }

    override fun onResume() {
        super.onResume()
        if (mapController != null) {
            resumeLocation()
            processPendingLocationResult()
        }
        if (CompanionScreen.running) {
            // Tự thử lại Bluetooth khi quay lại app (vd. vừa bật Bluetooth từ Cài đặt / thanh thông báo).
            retryCompanionBluetooth()
            startCaptureLoop()
        }
        if (searchReady && routing.isNavigating) {
            // Quay lại từ nền / màn hình tắt: đồng bộ ngay HUD với tiến độ hiện tại.
            updateRouteUi()
            val info = Framework.nativeGetRouteFollowingInfo() ?: routing.cachedRoutingInfo
            if (info != null) updateNavigationViews(info)
        }
        updateKeepScreenOn()
    }

    @Suppress("DEPRECATION") // WindowManager cung cấp display của activity trên API 21+ trước khi view gắn vào window.
    private fun resumeLocation() {
        organicMaps.sensorHelper.setRotation(windowManager.defaultDisplay.rotation)
        organicMaps.sensorHelper.addListener(this)
        attachLocationListener()
        organicMaps.locationHelper.resumeLocationInForeground()
    }

    /** Gắn listener vị trí một lần duy nhất (kể cả khi đang dẫn đường ở nền). */
    private fun attachLocationListener() {
        if (locationListenerAttached) return
        organicMaps.locationHelper.addListener(this)
        locationListenerAttached = true
    }

    private fun detachLocationListener() {
        if (!locationListenerAttached) return
        organicMaps.locationHelper.removeListener(this)
        locationListenerAttached = false
    }

    override fun onPause() {
        stopCaptureLoop()
        if (mapController != null) {
            organicMaps.sensorHelper.removeListener(this)
            // Khi đang dẫn đường: giữ listener vị trí để tiếp tục HUD/TTS lúc màn hình tắt hoặc app ở nền.
            if (!routing.isNavigating) detachLocationListener()
        }
        super.onPause()
    }

    override fun onStop() {
        activityStarted = false
        val navigating = searchReady && routing.isNavigating
        TtsPlayer.removeStateChangedListener(ttsStateListener)
        // Khi đang dẫn đường: không hủy đăng ký tìm kiếm / không detach routing để lộ trình tiếp tục chạy nền.
        if (searchReady && !navigating) unsubscribeSearch()
        super.onStop()
        // Màn hình phụ cần MapView đang vẽ nên chỉ chạy khi app ở foreground: rời app thì tắt server.
        // Ngoại lệ: đang mở hộp thoại hệ thống (quyền / bật Bluetooth / tìm thấy) để không tự tắt giữa chừng.
        if (CompanionScreen.running && !companionPromptInFlight) {
            stopService(Intent(this, CompanionScreenService::class.java))
        }
        // Khi đang dẫn đường, NavigationService (foreground service location + wake lock) giữ việc định vị chạy tiếp.
        if (mapController != null && !isChangingConfigurations && !navigating) {
            organicMaps.locationHelper.stop()
        }
    }

    override fun onDestroy() {
        activityStarted = false
        navHandler.removeCallbacksAndMessages(null)
        companionHandler.removeCallbacksAndMessages(null)
        if (::mapView.isInitialized) mapView.removeCallbacks(pendingLongPressTimeout)
        pendingLongPress = false
        pendingLongPressUntil = 0L
        // Nếu Activity được tạo lại (vd. đổi cỡ chữ / kích thước hiển thị) khi đang dẫn đường:
        // chuyển giao lộ trình cho Activity mới thay vì hủy; FGS + wake lock vẫn chạy liên tục.
        val handoffNavigation = isChangingConfigurations && searchReady && routing.isNavigating
        if (CompanionScreen.running) {
            stopService(Intent(this, CompanionScreenService::class.java))
        }
        if (searchReady) {
            if (handoffNavigation) {
                // Gỡ listener/container của instance cũ; Activity mới sẽ attach + restore và nhận GPS tiếp.
                TtsPlayer.removeStateChangedListener(ttsStateListener)
                detachLocationListener()
                unsubscribeSearch()
            } else {
                // Không còn Activity để xử lý GPS/TTS: luôn kết thúc lộ trình khi Activity bị hủy.
                if (routing.isPlanning || routing.isNavigating) routing.cancel()
                TtsPlayer.INSTANCE.stop()
            }
        }
        if (!handoffNavigation) stopNavigationService()
        super.onDestroy()
        companionDialog?.dismiss()
        companionDialog = null
        placesDialog?.dismiss()
        mapsDialog?.dismiss()
        placeActionsDialog?.let { dialog ->
            dialog.setOnDismissListener(null)
            placeActionsDialog = null
            placeActionsPlace = null
            dialog.dismiss()
        }
        savedPlacesDialog?.let { dialog ->
            dialog.setOnDismissListener(null)
            savedPlacesDialog = null
            savedPlacesAdapter = null
            savedPlacesStatus = null
            savedPlacesList = null
            dialog.dismiss()
        }
        organicMaps.mapsReadiness.cancel(onMapsReady)
        if (mapController != null) {
            detachLocationListener()
            if (!handoffNavigation) organicMaps.locationHelper.stop()
            LocationState.nativeRemoveListener()
            Framework.nativeRemovePlacePageActivationListener(this)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
        if (mapController == null) return
        val dark = ThemeSettings.isDarkMode(this, newConfig)
        applyMapStyle(dark)
        updateThemeButton(dark)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putParcelable("route_origin", origin)
        outState.putParcelable("route_destination", destination)
        outState.putStringArrayList("route_missing_maps", ArrayList(missingMaps))
        outState.putBoolean("route_waiting_for_maps", waitingForMaps)
        outState.putInt("route_profile", selectedProfile)
        buildError?.let { outState.putInt("route_build_error", it) }
        outState.putInt("route_build_progress", buildProgress)
        outState.putInt("route_message", routeMessage)
        if (searchReady) routing.onSaveState(this)
        super.onSaveInstanceState(outState)
    }

    // ---------------------------------------------------------------------------------------------
    // Tìm kiếm offline & tải vùng bản đồ
    // ---------------------------------------------------------------------------------------------

    private fun nextRequestId(): Long {
        val now = System.nanoTime()
        requestCounter = if (now > requestCounter) now else requestCounter + 1
        return requestCounter
    }

    private fun subscribeSearch() {
        if (!searchReady || storageSlot >= 0) return
        SearchEngine.INSTANCE.addMapListener(this)
        SearchEngine.INSTANCE.addListener(this)
        storageSlot = MapManager.nativeSubscribe(this)
        routing.attach(this)
        routing.restore()
        refreshRegion()
        refreshMissingMaps()
    }

    private fun unsubscribeSearch() {
        if (storageSlot < 0) return
        // Không có foreground service: rời app khi đang dẫn đường thì dừng dẫn đường (tránh GPS chạy ngầm vô ích).
        if (!isChangingConfigurations && routing.isNavigating) routing.cancel()
        routing.detach(this)
        // Hủy hiệu lực request trước khi hủy native: callback đã xếp hàng trên main thread vẫn có thể tới.
        regionRequest = -1
        placeRequest = -1
        regions = emptyList()
        places = emptyList()
        placesAdapter?.clear()
        mapsAdapter?.clear()
        SearchEngine.INSTANCE.removeMapListener(this)
        SearchEngine.INSTANCE.removeListener(this)
        SearchEngine.INSTANCE.cancel()
        MapManager.nativeUnsubscribe(storageSlot)
        storageSlot = -1
    }

    private fun openPlacesDialog() {
        placesDialog?.let {
            it.show()
            return
        }
        val dialog = BottomSheetDialog(this)
        val content = layoutInflater.inflate(R.layout.dialog_places, null)
        dialog.setContentView(content)
        dialog.behavior.skipCollapsed = true

        val query = content.findViewById<EditText>(R.id.place_query)
        val status = content.findViewById<TextView>(R.id.place_status)
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf<String>())
        val list = content.findViewById<ListView>(R.id.place_results)
        list.adapter = adapter

        // Mở lại hộp thoại: hiển thị lại kết quả của lần tìm gần nhất (nếu còn).
        if (places.isNotEmpty()) {
            adapter.addAll(places.map { it.second.getTitle(this) })
            status.text = resources.getQuantityString(R.plurals.places_found, places.size, places.size)
        }

        val runSearch = {
            val text = query.text.toString().trim()
            if (text.isEmpty()) {
                status.text = getString(R.string.query_empty)
            } else {
                places = emptyList()
                adapter.clear()
                status.text = getString(R.string.searching)
                val request = nextRequestId()
                placeRequest = request
                if (!SearchEngine.INSTANCE.search(this, text, false, request, false, 0.0, 0.0)) {
                    placeRequest = -1
                    status.text = getString(R.string.search_not_started)
                }
            }
        }
        content.findViewById<Button>(R.id.btn_find_places).setOnClickListener { runSearch() }
        query.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                runSearch()
                true
            } else {
                false
            }
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val result = places.getOrNull(position) ?: return@setOnItemClickListener
            // Đưa bản đồ tới địa điểm và mở thẻ địa điểm (PlacePageActivationListener sẽ báo về).
            SearchEngine.INSTANCE.showResult(result.first)
            dialog.dismiss()
        }
        content.findViewById<Button>(R.id.btn_open_maps).setOnClickListener {
            dialog.dismiss()
            openMapsDialog()
        }

        placesAdapter = adapter
        placesStatus = status
        dialog.setOnDismissListener {
            placesDialog = null
            placesAdapter = null
            placesStatus = null
            placeRequest = -1
            places = emptyList()
        }
        placesDialog = dialog
        dialog.show()
    }

    private fun openMapsDialog() {
        mapsDialog?.let {
            it.show()
            return
        }
        val dialog = BottomSheetDialog(this)
        val content = layoutInflater.inflate(R.layout.dialog_maps, null)
        dialog.setContentView(content)
        dialog.behavior.skipCollapsed = true

        val query = content.findViewById<EditText>(R.id.region_query)
        val status = content.findViewById<TextView>(R.id.region_status)
        val info = content.findViewById<TextView>(R.id.region_info)
        val downloadButton = content.findViewById<Button>(R.id.btn_download_region)
        val cancelButton = content.findViewById<Button>(R.id.btn_cancel_region)
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf<String>())
        val list = content.findViewById<ListView>(R.id.region_results)
        list.adapter = adapter

        mapsAdapter = adapter
        mapsStatus = status
        mapsInfo = info
        mapsDownloadButton = downloadButton
        mapsCancelButton = cancelButton

        if (regions.isNotEmpty()) {
            adapter.addAll(regions.map { it.matchedString() })
            status.text = resources.getQuantityString(R.plurals.regions_found, regions.size, regions.size)
        }

        val runSearch = {
            val text = query.text.toString().trim()
            if (text.isEmpty()) {
                status.text = getString(R.string.query_empty)
            } else {
                regions = emptyList()
                selectedRegion = null
                lastProgress = null
                adapter.clear()
                info.text = ""
                status.text = getString(R.string.searching_regions)
                val request = nextRequestId()
                regionRequest = request
                SearchEngine.searchMaps(this, text, request)
            }
        }
        content.findViewById<Button>(R.id.btn_find_regions).setOnClickListener { runSearch() }
        query.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                runSearch()
                true
            } else {
                false
            }
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val region = regions.getOrNull(position) ?: return@setOnItemClickListener
            selectedRegion = region.countryId()
            lastProgress = null
            refreshRegion()
        }
        downloadButton.setOnClickListener {
            val id = selectedRegion ?: return@setOnClickListener
            status.text = if (downloadRegion(id)) {
                getString(R.string.download_started)
            } else {
                getString(R.string.storage_full)
            }
            refreshRegion()
        }
        cancelButton.setOnClickListener {
            val id = selectedRegion ?: return@setOnClickListener
            MapManager.cancel(id)
            lastProgress = null
            status.text = getString(R.string.download_cancelled)
            refreshRegion()
        }

        dialog.setOnDismissListener {
            mapsDialog = null
            mapsAdapter = null
            mapsStatus = null
            mapsInfo = null
            mapsDownloadButton = null
            mapsCancelButton = null
            regionRequest = -1
        }
        mapsDialog = dialog
        refreshRegion()
        dialog.show()
    }

    /** Cập nhật dòng thông tin vùng đã chọn và trạng thái các nút Tải/Hủy. */
    private fun refreshRegion() {
        val info = mapsInfo
        val download = mapsDownloadButton
        val cancel = mapsCancelButton
        val id = selectedRegion
        if (id == null) {
            info?.text = ""
            download?.apply {
                isEnabled = false
                setText(R.string.download_region)
            }
            cancel?.isEnabled = false
            return
        }
        val region = CountryItem.fill(id)
        val state = regionStateText(region, lastProgress)
        val showInstalledSize = region.status == CountryItem.STATUS_DONE || region.status == CountryItem.STATUS_PARTLY
        val size = region.getDisplaySize(showInstalledSize)
        val name = region.name?.takeIf { it.isNotBlank() } ?: id
        info?.text = if (size > 0) {
            getString(R.string.region_info, name, state, Formatter.formatShortFileSize(this, size))
        } else {
            getString(R.string.region_info_no_size, name, state)
        }

        download?.apply {
            text = when (region.status) {
                CountryItem.STATUS_DOWNLOADABLE -> getString(R.string.download_region)
                CountryItem.STATUS_UPDATABLE -> getString(R.string.update_region)
                CountryItem.STATUS_FAILED -> getString(R.string.retry_download)
                CountryItem.STATUS_DONE -> getString(R.string.downloaded_done)
                CountryItem.STATUS_ENQUEUED,
                CountryItem.STATUS_PROGRESS,
                CountryItem.STATUS_APPLYING,
                -> getString(R.string.download_in_progress)

                else -> getString(R.string.download_region)
            }
            isEnabled = region.status == CountryItem.STATUS_DOWNLOADABLE ||
                region.status == CountryItem.STATUS_UPDATABLE ||
                region.status == CountryItem.STATUS_FAILED
        }
        cancel?.isEnabled = region.status == CountryItem.STATUS_ENQUEUED ||
            region.status == CountryItem.STATUS_PROGRESS
    }

    private fun regionStateText(region: CountryItem, progress: MapManager.Progress?): String = when (region.status) {
        CountryItem.STATUS_DONE -> getString(R.string.map_ready)
        CountryItem.STATUS_UPDATABLE -> getString(R.string.map_updatable)
        CountryItem.STATUS_FAILED -> getString(R.string.download_failed, region.errorCode)
        CountryItem.STATUS_ENQUEUED -> getString(R.string.enqueued)
        CountryItem.STATUS_PROGRESS -> if (progress != null && progress.totalBytes > 0) {
            val percent = (progress.downloadedBytes * 100 / progress.totalBytes).coerceIn(0, 100).toInt()
            getString(
                R.string.download_progress,
                percent,
                Formatter.formatShortFileSize(this, progress.downloadedBytes),
                Formatter.formatShortFileSize(this, progress.totalBytes),
            )
        } else {
            getString(R.string.downloading)
        }
        CountryItem.STATUS_APPLYING -> getString(R.string.applying)
        CountryItem.STATUS_DOWNLOADABLE -> getString(R.string.map_available)
        CountryItem.STATUS_PARTLY -> getString(R.string.partly)
        else -> getString(R.string.map_unknown)
    }

    /**
     * Bắt đầu tải/cập nhật/thử lại vùng. Trả về false khi kiểm tra dung lượng trống thất bại;
     * lỗi mạng và tiến trình sẽ được báo qua [MapManager.StorageCallback].
     */
    private fun downloadRegion(id: String): Boolean {
        when (CountryItem.fill(id).status) {
            CountryItem.STATUS_DONE,
            CountryItem.STATUS_ENQUEUED,
            CountryItem.STATUS_PROGRESS,
            CountryItem.STATUS_APPLYING,
            -> Unit

            CountryItem.STATUS_UPDATABLE -> {
                if (!MapManager.nativeHasSpaceToUpdate(id)) return false
                MapManager.startUpdate(id)
            }

            // Downloader tự nhớ lần trước là tải mới hay cập nhật.
            CountryItem.STATUS_FAILED -> MapManager.retryDownload(id)

            else -> {
                if (!MapManager.nativeHasSpaceToDownloadCountry(id)) return false
                MapManager.startDownload(id)
            }
        }
        return true
    }

    override fun onMapSearchResults(results: Array<MapSearchListener.Result>, timestamp: Long, isLast: Boolean) {
        if (timestamp != regionRequest) return
        regions = results.toList()
        // Tự chọn vùng đầu tiên (hoặc giữ vùng đang chọn nếu vẫn nằm trong kết quả mới).
        if (selectedRegion == null || regions.none { it.countryId() == selectedRegion }) {
            selectedRegion = regions.firstOrNull()?.countryId()
            lastProgress = null
        }
        val adapter = mapsAdapter
        if (adapter != null) {
            adapter.clear()
            adapter.addAll(regions.map { it.matchedString() })
        }
        if (isLast) {
            mapsStatus?.text = if (regions.isEmpty()) {
                getString(R.string.regions_not_found)
            } else {
                resources.getQuantityString(R.plurals.regions_found, regions.size, regions.size)
            }
        }
        refreshRegion()
    }

    override fun onResultsUpdate(results: Array<SearchResult>, timestamp: Long) {
        if (timestamp != placeRequest) return
        // Giữ nguyên chỉ số gốc của native (bỏ qua gợi ý) để showResult(index) chọn đúng địa điểm.
        places = results.mapIndexedNotNull { index, result ->
            if (result.type == SearchResult.TYPE_RESULT) index to result else null
        }
        val adapter = placesAdapter ?: return
        adapter.clear()
        adapter.addAll(places.map { it.second.getTitle(this) })
    }

    override fun onResultsEnd(timestamp: Long) {
        if (timestamp != placeRequest) return
        placesStatus?.text = if (places.isEmpty()) {
            getString(R.string.places_not_found)
        } else {
            resources.getQuantityString(R.plurals.places_found, places.size, places.size)
        }
    }

    override fun onStatusChanged(data: List<MapManager.StorageCallbackData>) {
        // Có thể là thay đổi của vùng con; luôn làm mới thông tin vùng đang chọn.
        if (selectedRegion != null) refreshRegion()
        refreshMissingMaps()
    }

    override fun onProgress(countryId: String, progress: MapManager.Progress) {
        if (countryId == selectedRegion) {
            lastProgress = progress
            refreshRegion()
        }
        if (waitingForMaps && countryId in missingMaps) updateRouteUi()
    }

    // ---------------------------------------------------------------------------------------------
    // Chỉ đường / dẫn đường ngoại tuyến + TTS
    // ---------------------------------------------------------------------------------------------

    private fun bindRouteUi() {
        routePanel = findViewById(R.id.route_panel)
        routePlanSection = findViewById(R.id.route_plan_section)
        routeNavSection = findViewById(R.id.route_nav_section)
        routeEndpoints = findViewById(R.id.route_endpoints)
        routeProfileSpinner = findViewById(R.id.route_profile)
        routeStatus = findViewById(R.id.route_status)
        routeDownloadButton = findViewById(R.id.btn_route_download)
        routeStartButton = findViewById(R.id.btn_route_start)
        routeCloseButton = findViewById(R.id.btn_route_close)
        routeVoiceButton = findViewById(R.id.btn_route_voice)
        routeNavTurnIcon = findViewById(R.id.route_nav_turn_icon)
        routeNavDistance = findViewById(R.id.route_nav_distance)
        routeNavInstruction = findViewById(R.id.route_nav_instruction)
        routeNavSummary = findViewById(R.id.route_nav_summary)
        routeNavCurrent = findViewById(R.id.route_nav_current)
        routeStopButton = findViewById(R.id.btn_route_stop)

        routeProfileSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            listOf(
                getString(R.string.profile_walking),
                getString(R.string.profile_cycling),
                getString(R.string.profile_driving),
            ),
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        if (selectedProfile !in profiles.indices) {
            selectedProfile = profiles.indexOf(routing.lastRouterType)
            if (selectedProfile < 0) selectedProfile = profiles.indexOf(Router.Vehicle)
        }
        // Đặt selection trước khi gắn listener; chỉ bật listener sau khi Spinner hoàn tất callback khởi tạo.
        routeProfileSpinner.setSelection(selectedProfile, false)
        routeProfileSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!profileSpinnerReady || updatingProfileSpinner || position == selectedProfile) return
                selectedProfile = position
                if (pendingDestination == null && origin != null && destination != null &&
                    routing.isPlanning && !routing.isNavigating
                ) {
                    buildRoute()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        routeProfileSpinner.post { profileSpinnerReady = true }

        routeNavTurnIcon.setImageResource(CarDirection.GoStraight.getTurnRes(0))
        routeCloseButton.setOnClickListener { closeRoute() }
        routeStartButton.setOnClickListener { startNavigation() }
        routeStopButton.setOnClickListener { stopNavigation() }
        routeVoiceButton.setOnClickListener { toggleVoice() }
        routeDownloadButton.setOnClickListener { downloadMissingMaps() }
        // Chiều cao / vị trí bảng đổi (đang tính đường / đang dẫn đường / xuống dòng) thì dời widget bản đồ theo.
        routePanel.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
                updateMapWidgetOffset()
            }
        }
        updateVoiceButton()
    }

    private fun snackbarAnchor(): View {
        val panelVisible = ::routePanel.isInitialized && routePanel.visibility == View.VISIBLE
        return if (panelVisible) routePanel else findViewById(R.id.map_buttons)
    }

    private fun syncProfileSpinner() {
        if (!::routeProfileSpinner.isInitialized || selectedProfile !in profiles.indices) return
        if (routeProfileSpinner.selectedItemPosition == selectedProfile) return
        updatingProfileSpinner = true
        routeProfileSpinner.setSelection(selectedProfile, false)
        updatingProfileSpinner = false
    }

    private fun clearRouteBuildState(feedback: Int = 0) {
        missingMaps = emptyList()
        waitingForMaps = false
        buildError = null
        buildProgress = 0
        routeMessage = feedback
    }

    /** Người dùng chọn "Chỉ đường" từ thẻ địa điểm: lập lộ trình từ vị trí hiện tại tới địa điểm đó. */
    private fun startRouteTo(place: MapObject) {
        if (!searchReady) return
        placeSnackbar?.dismiss()
        placeSnackbar = null
        Framework.nativeDeactivatePopup()
        if (routing.isPlanning || routing.isNavigating) routing.cancel()
        pendingDestination = place
        origin = null
        destination = place
        clearRouteBuildState()

        if (!LocationUtils.checkLocationPermission(this)) {
            routeMessage = R.string.route_need_location_permission
            updateRouteUi()
            locationPermissionsRequest.launch(
                arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
            )
            return
        }
        val myPosition = organicMaps.locationHelper.myPosition
        if (myPosition == null) {
            // Chưa có fix GPS: hiện bảng "đang định vị"; onLocationUpdated sẽ tự lập lộ trình khi có vị trí.
            updateRouteUi()
            if (LocationState.getMode() == LocationState.NOT_FOLLOW_NO_POSITION) {
                LocationState.nativeSwitchToNextMode()
            } else {
                organicMaps.locationHelper.resumeLocationInForeground()
            }
            return
        }
        prepareRouteTo(place, myPosition)
    }

    private fun prepareRouteTo(place: MapObject, from: MapObject) {
        pendingDestination = null
        if (routing.isPlanning || routing.isNavigating) routing.cancel()
        origin = from
        destination = place
        clearRouteBuildState()
        if (selectedProfile !in profiles.indices) {
            val best = profiles.indexOf(Router.getBest(from.lat, from.lon, place.lat, place.lon))
            selectedProfile = if (best >= 0) best else profiles.indexOf(Router.Vehicle)
        }
        if (from.lat == place.lat && from.lon == place.lon) {
            origin = null
            destination = null
            updateRouteUi()
            Toast.makeText(this, R.string.route_same_endpoints, Toast.LENGTH_LONG).show()
            return
        }
        syncProfileSpinner()
        routing.prepare(from, place, profiles[selectedProfile])
        updateRouteUi()
    }

    /** Lập lại lộ trình với điểm đi/điểm đến/phương tiện hiện tại (đổi phương tiện hoặc sau khi tải bản đồ). */
    private fun buildRoute() {
        val from = origin
        val to = destination
        when {
            from == null || to == null -> {
                routeMessage = R.string.route_need_endpoints
                updateRouteUi()
            }
            from.lat == to.lat && from.lon == to.lon -> {
                routeMessage = R.string.route_same_endpoints
                updateRouteUi()
            }
            selectedProfile !in profiles.indices -> {
                selectedProfile = profiles.indexOf(Router.Vehicle)
                syncProfileSpinner()
                buildRoute()
            }
            else -> {
                if (routing.isPlanning || routing.isNavigating) routing.cancel()
                origin = from
                destination = to
                clearRouteBuildState()
                routing.prepare(from, to, profiles[selectedProfile])
                updateRouteUi()
            }
        }
    }

    private fun downloadMissingMaps() {
        if (missingMaps.isEmpty() || waitingForMaps) return
        // Chụp lại danh sách vì enqueue có thể bắn callback StorageCallback ngay lập tức.
        val requestedMaps = missingMaps
        waitingForMaps = true
        routeMessage = 0
        var storageOk = true
        for (id in requestedMaps) {
            if (!downloadRegion(id)) {
                storageOk = false
                break
            }
        }
        if (!storageOk) {
            waitingForMaps = false
            routeMessage = R.string.storage_full
        }
        refreshMissingMaps()
    }

    private fun refreshMissingMaps() {
        if (!searchReady || !::routePanel.isInitialized) return
        if (waitingForMaps && missingMaps.isNotEmpty() &&
            missingMaps.all { MapManager.nativeGetStatus(it) == CountryItem.STATUS_DONE }
        ) {
            waitingForMaps = false
            missingMaps = emptyList()
            if (routing.isPlanning) buildRoute()
        }
        updateRouteUi()
    }

    private fun startNavigation() {
        if (!searchReady || !routing.isBuilt || !routing.isPlanning) return
        if (!LocationUtils.checkLocationPermission(this)) {
            routeMessage = R.string.route_need_location_permission
            updateRouteUi()
            locationPermissionsRequest.launch(
                arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION),
            )
            return
        }
        routeMessage = 0
        requestNavigationNotificationPermissionIfNeeded()
        routing.start()
        organicMaps.locationHelper.restartWithNewMode()
        updateRouteUi()
    }

    private fun stopNavigation() {
        if (routing.isNavigating) routing.cancel()
    }

    private fun closeRoute() {
        pendingDestination = null
        if (routing.isPlanning || routing.isNavigating) routing.cancel()
        clearRouteBuildState()
        origin = null
        destination = null
        updateKeepScreenOn()
        TtsPlayer.INSTANCE.stop()
        updateRouteUi()
    }

    /** Cập nhật toàn bộ bảng lộ trình / dẫn đường theo trạng thái RoutingController hiện tại. */
    private fun updateRouteUi() {
        if (!::routePanel.isInitialized) return
        if (searchReady && pendingDestination == null) {
            routing.startPoint?.let { origin = it }
            routing.endPoint?.let { destination = it }
        }
        val navigating = routing.isNavigating
        val planning = routing.isPlanning
        val pending = pendingDestination != null
        val visible = navigating || planning || pending
        closeRouteOnBack.isEnabled = visible
        if (!visible) {
            if (routePanel.visibility != View.GONE) {
                routePanel.visibility = View.GONE
                findViewById<View>(R.id.map_buttons).visibility = View.VISIBLE
                routePanel.post { updateMapWidgetOffset() }
            }
            publishCompanionState()
            return
        }

        if (routePanel.visibility != View.VISIBLE) {
            routePanel.visibility = View.VISIBLE
            findViewById<View>(R.id.map_buttons).visibility = View.GONE
            placeSnackbar?.dismiss()
            placeSnackbar = null
        }
        routePanel.post { updateMapWidgetOffset() }

        routePlanSection.visibility = if (planning || pending) View.VISIBLE else View.GONE
        routeNavSection.visibility = if (navigating) View.VISIBLE else View.GONE
        routeCloseButton.visibility = if (navigating) View.INVISIBLE else View.VISIBLE
        routeStopButton.isEnabled = navigating

        fun pointTitle(point: MapObject?): String = when {
            point == null -> getString(R.string.route_locating)
            point.isMyPosition -> getString(R.string.my_position)
            else -> point.title?.takeIf { it.isNotBlank() }
                ?: String.format(Locale.US, "%.5f, %.5f", point.lat, point.lon)
        }
        routeEndpoints.text = getString(R.string.route_endpoints, pointTitle(origin), pointTitle(destination))

        val missingItems = missingMaps.map { CountryItem.fill(it) }
        val failedMissing = missingItems.firstOrNull { it.status == CountryItem.STATUS_FAILED }
        routeDownloadButton.visibility = if (planning && missingMaps.isNotEmpty()) View.VISIBLE else View.GONE
        if (routeDownloadButton.visibility == View.VISIBLE) {
            routeDownloadButton.setText(if (failedMissing != null) R.string.retry_download else R.string.route_download_missing)
            routeDownloadButton.isEnabled = !waitingForMaps && missingItems.any {
                when (it.status) {
                    CountryItem.STATUS_DONE,
                    CountryItem.STATUS_ENQUEUED,
                    CountryItem.STATUS_PROGRESS,
                    CountryItem.STATUS_APPLYING,
                    -> false
                    else -> true
                }
            }
        }
        routeStartButton.visibility = if (planning || pending) View.VISIBLE else View.GONE
        routeStartButton.isEnabled = planning && routing.isBuilt

        routeStatus.text = when {
            pending -> if (routeMessage != 0) {
                getString(routeMessage)
            } else {
                getString(
                    if (LocationUtils.checkLocationPermission(this)) R.string.route_waiting_my_position
                    else R.string.route_need_location_permission,
                )
            }
            routeMessage != 0 -> getString(routeMessage)
            waitingForMaps && failedMissing != null -> getString(R.string.download_failed, failedMissing.errorCode)
            waitingForMaps -> {
                val percent = if (missingMaps.isNotEmpty()) {
                    MapManager.getOverallProgress(missingMaps.toTypedArray()).coerceIn(0, 100)
                } else {
                    0
                }
                if (percent > 0) getString(R.string.route_download_waiting, percent)
                else getString(R.string.route_downloading_missing)
            }
            routing.isBuilding -> getString(R.string.route_building, buildProgress.coerceIn(0, 100))
            routing.isBuilt -> {
                val info = routing.cachedRoutingInfo
                val distance = formatDistance(info?.distToTarget)
                if (info != null && distance.isNotEmpty()) {
                    getString(R.string.route_ready_summary, distance, formatDuration(info.totalTimeInSeconds))
                } else {
                    getString(R.string.route_ready)
                }
            }
            buildError != null -> routeBuildErrorText(buildError!!, missingMaps)
            routing.isPlanning -> getString(R.string.route_starting)
            else -> ""
        }
        updateVoiceButton()
        publishCompanionState()
    }

    private fun routeBuildErrorText(code: Int, missing: List<String>): String = when (code) {
        ResultCodes.NO_POSITION -> getString(R.string.route_error_no_position)
        ResultCodes.START_POINT_NOT_FOUND,
        ResultCodes.END_POINT_NOT_FOUND,
        ResultCodes.INTERMEDIATE_POINT_NOT_FOUND,
        -> getString(R.string.route_error_point_not_found)

        ResultCodes.DIFFERENT_MWM -> getString(R.string.route_error_different_maps)
        ResultCodes.ROUTE_NOT_FOUND -> getString(R.string.route_error_not_found)
        ResultCodes.NEED_MORE_MAPS -> if (missing.isNotEmpty()) {
            getString(
                R.string.route_error_need_maps_list,
                missing.joinToString(", ") { id ->
                    CountryItem.fill(id).name?.takeIf { it.isNotBlank() } ?: id
                },
            )
        } else {
            getString(R.string.route_error_need_maps)
        }
        ResultCodes.FILE_TOO_OLD -> getString(R.string.route_error_file_too_old)
        ResultCodes.INTERNAL_ERROR -> getString(R.string.route_error_internal, code)
        else -> getString(R.string.route_error_unknown, code)
    }

    private fun updateNavigationViews(info: RoutingInfo) {
        val isPedestrian = routing.lastRouterType == Router.Pedestrian || Router.getRender() == Router.Pedestrian
        val turnIcon = if (isPedestrian) {
            info.pedestrianDirection?.getTurnRes()
        } else {
            info.carDirection?.getTurnRes(info.exitNum)
        }
        if (turnIcon != null && turnIcon != 0) routeNavTurnIcon.setImageResource(turnIcon)

        val turnDistance = formatDistance(info.distToTurn).ifEmpty { formatDistance(info.distToTarget) }
        routeNavDistance.text = turnDistance.ifEmpty { "…" }
        routeNavInstruction.text = navigationInstructionText(info, isPedestrian)

        val remaining = formatDistance(info.distToTarget)
        val seconds = info.totalTimeInSeconds.coerceAtLeast(0)
        val arrival = SimpleDateFormat("HH:mm", Locale.getDefault())
            .format(Date(System.currentTimeMillis() + seconds * 1000L))
        routeNavSummary.text = getString(
            R.string.nav_summary,
            remaining.ifEmpty { "--" },
            formatDuration(seconds),
            arrival,
        )
        val currentStreet = info.currentStreet?.trim().orEmpty()
        routeNavCurrent.text = if (currentStreet.isNotEmpty()) getString(R.string.nav_current_street, currentStreet) else ""
        NavigationService.updateStatus(
            instruction = routeNavInstruction.text?.toString().orEmpty(),
            distance = routeNavDistance.text?.toString().orEmpty(),
            summary = routeNavSummary.text?.toString().orEmpty(),
        )
        publishCompanionState()
    }

    private fun showNavigationWaiting() {
        routeNavTurnIcon.setImageResource(CarDirection.GoStraight.getTurnRes(0))
        routeNavDistance.text = "…"
        routeNavInstruction.text = getString(R.string.route_nav_waiting_gps)
        routeNavSummary.text = ""
        routeNavCurrent.text = ""
        NavigationService.updateStatus(
            instruction = getString(R.string.nav_notification_waiting),
            distance = "",
            summary = "",
        )
        publishCompanionState()
    }

    private fun navigationInstructionText(info: RoutingInfo, isPedestrian: Boolean): String {
        val street = info.nextStreet?.trim().orEmpty()
        var arrived = false
        val base: String
        if (isPedestrian) {
            base = when (info.pedestrianDirection) {
                PedestrianDirection.TurnRight -> getString(R.string.nav_turn_right)
                PedestrianDirection.TurnLeft -> getString(R.string.nav_turn_left)
                PedestrianDirection.ReachedYourDestination -> {
                    arrived = true
                    getString(R.string.nav_arrived)
                }
                PedestrianDirection.GoStraight, PedestrianDirection.NoTurn -> getString(R.string.nav_straight)
                else -> getString(R.string.nav_follow)
            }
        } else {
            val exit = info.exitNum
            base = when (info.carDirection) {
                CarDirection.TurnRight -> getString(R.string.nav_turn_right)
                CarDirection.TurnSharpRight -> getString(R.string.nav_turn_sharp_right)
                CarDirection.TurnSlightRight -> getString(R.string.nav_turn_slight_right)
                CarDirection.TurnLeft -> getString(R.string.nav_turn_left)
                CarDirection.TurnSharpLeft -> getString(R.string.nav_turn_sharp_left)
                CarDirection.TurnSlightLeft -> getString(R.string.nav_turn_slight_left)
                CarDirection.UTurnLeft, CarDirection.UTurnRight -> getString(R.string.nav_uturn)
                CarDirection.EnterRoundAbout -> if (exit > 0) {
                    getString(R.string.nav_roundabout_exit, exit)
                } else {
                    getString(R.string.nav_roundabout)
                }
                CarDirection.LeaveRoundAbout -> if (exit > 0) {
                    getString(R.string.nav_roundabout_exit, exit)
                } else {
                    getString(R.string.nav_leave_roundabout)
                }
                CarDirection.StayOnRoundAbout -> getString(R.string.nav_stay_roundabout)
                CarDirection.StartAtEndOfStreet -> getString(R.string.nav_straight)
                CarDirection.ReachedYourDestination -> {
                    arrived = true
                    getString(R.string.nav_arrived)
                }
                CarDirection.ExitHighwayToLeft -> getString(R.string.nav_exit_left)
                CarDirection.ExitHighwayToRight -> getString(R.string.nav_exit_right)
                CarDirection.GoStraight, CarDirection.NoTurn -> getString(R.string.nav_straight)
                else -> getString(R.string.nav_follow)
            }
        }
        if (arrived) return base
        return if (street.isNotEmpty()) getString(R.string.nav_with_street, base, street) else base
    }

    private fun formatDistance(distance: Distance?): String =
        if (distance != null && distance.isValid()) distance.toString(this) else ""

    private fun formatDuration(seconds: Int): String {
        val total = seconds.coerceAtLeast(0)
        if (total < 60) return getString(R.string.duration_less_than_minute)
        val hours = total / 3600
        val minutes = ((total % 3600) + 59) / 60
        return if (hours > 0) {
            getString(R.string.duration_hours_minutes, hours, minutes)
        } else {
            getString(R.string.duration_minutes, minutes)
        }
    }

    /** Gọi sau khi native đã nhận fix GPS mới (post từ onLocationUpdated): đọc TTS, kiểm tra đến nơi, cập nhật HUD. */
    private fun processNavigationUpdate() {
        if (!routing.isNavigating || isFinishing || isDestroyed) return
        val notifications = Framework.nativeGenerateNotifications(Config.TTS.getAnnounceStreets())
        if (!notifications.isNullOrEmpty() && TtsPlayer.isEnabled()) {
            TtsPlayer.INSTANCE.playTurnNotifications(notifications)
        }
        if (Framework.nativeIsRouteFinished()) {
            arrivalPending = true
            routing.cancel()
            arrivalPending = false
            Toast.makeText(this, R.string.route_arrived, Toast.LENGTH_LONG).show()
            return
        }
        val info = Framework.nativeGetRouteFollowingInfo() ?: routing.cachedRoutingInfo
        if (info != null) updateNavigationViews(info)
    }

    /** Xử lý khi lộ trình/dẫn đường kết thúc (đến nơi, người dùng dừng, hoặc hủy lập lộ trình). */
    private fun handleRouteEnded() {
        val arrived = arrivalPending
        stopNavigationService()
        if (!arrived) TtsPlayer.INSTANCE.stop()
        clearRouteBuildState()
        routeMessage = if (arrived) R.string.route_arrived else R.string.route_stopped
        origin = null
        destination = null
        updateRouteUi()
        if (!activityStarted && searchReady) {
            // Lộ trình kết thúc lúc app đang ở nền / màn hình tắt: dọn vị trí + tìm kiếm như onStop vẫn làm.
            detachLocationListener()
            organicMaps.locationHelper.stop()
            unsubscribeSearch()
        }
    }

    // --- RoutingController.Container callbacks ---

    override fun showRoutePlan(show: Boolean) {
        updateRouteUi()
    }

    override fun showNavigation(show: Boolean) {
        updateKeepScreenOn()
        updateRouteUi()
    }

    override fun updateMenu() {
        updateRouteUi()
    }

    override fun onStartRouteBuilding() {
        clearRouteBuildState()
        updateRouteUi()
    }

    override fun updateBuildProgress(progress: Int, router: Router) {
        buildProgress = progress
        if (routing.isBuilding) updateRouteUi()
    }

    override fun onBuiltRoute() {
        buildError = null
        routeMessage = 0
        updateRouteUi()
    }

    override fun onPlanningStarted() {
        updateRouteUi()
    }

    override fun onPlanningCancelled() {
        handleRouteEnded()
    }

    override fun onNavigationStarted() {
        routeMessage = 0
        updateRouteUi()
        val info = routing.cachedRoutingInfo
        if (info != null) updateNavigationViews(info) else showNavigationWaiting()
        // Giữ tiến trình + CPU thức khi màn hình tắt / app ở nền (foreground service + wake lock).
        startNavigationService()
        updateKeepScreenOn()
        // Đọc ngay hướng dẫn đầu tiên và cập nhật HUD sau khi native xử lý fix GPS gần nhất.
        navHandler.removeCallbacks(navigationUpdateRunnable)
        navHandler.post(navigationUpdateRunnable)
    }

    override fun onNavigationCancelled() {
        handleRouteEnded()
    }

    override fun onNavigationStartFailed() {
        updateKeepScreenOn()
        buildError = null
        routeMessage = R.string.route_nav_start_failed
        updateRouteUi()
    }

    override fun onCommonBuildError(lastResultCode: Int, lastMissingMaps: Array<String>) {
        buildError = lastResultCode
        missingMaps = lastMissingMaps.toList()
        waitingForMaps = false
        routeMessage = 0
        updateRouteUi()
    }

    // --- TTS tiếng Việt ---

    private fun onTtsStateChanged() {
        if (!::routeVoiceButton.isInitialized) return
        val state = TtsPlayer.getState()
        if (state == TtsPlayer.State.INITIALIZING || state == TtsPlayer.State.UNAVAILABLE) {
            updateVoiceButton()
            return
        }
        if (!ttsConfigured && !configuringTts) {
            configuringTts = true
            try {
                val languages = TtsPlayer.INSTANCE.refreshLanguages()
                val vietnamese = languages.firstOrNull { it.downloaded && it.locale.language.equals("vi", true) }
                val fallback = languages.firstOrNull { it.downloaded }
                if (vietnamese != null) {
                    // Chọn giọng tiếng Việt cho cả câu thông báo native lẫn TextToSpeech.
                    TtsPlayer.INSTANCE.setLanguage(vietnamese)
                    ttsConfigured = true
                } else if (fallback != null) {
                    Toast.makeText(this, R.string.tts_no_vietnamese, Toast.LENGTH_LONG).show()
                    ttsConfigured = true
                }
                // Không có giọng nào dùng được (NEEDS_LANGUAGE): để lần sau thử lại khi đổi engine/cài giọng.
            } finally {
                configuringTts = false
            }
        }
        updateVoiceButton()
    }

    private fun updateVoiceButton() {
        if (!::routeVoiceButton.isInitialized) return
        when (TtsPlayer.getState()) {
            TtsPlayer.State.READY_ON -> {
                routeVoiceButton.isEnabled = true
                routeVoiceButton.setText(R.string.voice_on)
            }
            TtsPlayer.State.READY_OFF -> {
                routeVoiceButton.isEnabled = true
                routeVoiceButton.setText(R.string.voice_off)
            }
            TtsPlayer.State.INITIALIZING -> {
                routeVoiceButton.isEnabled = false
                routeVoiceButton.setText(R.string.voice_loading)
            }
            else -> {
                routeVoiceButton.isEnabled = false
                routeVoiceButton.setText(R.string.voice_unavailable)
            }
        }
    }

    private fun toggleVoice() {
        val state = TtsPlayer.getState()
        if (state != TtsPlayer.State.READY_ON && state != TtsPlayer.State.READY_OFF) {
            Toast.makeText(this, R.string.voice_unavailable, Toast.LENGTH_SHORT).show()
            return
        }
        TtsPlayer.setEnabled(state == TtsPlayer.State.READY_OFF)
        updateVoiceButton()
    }

    // ---------------------------------------------------------------------------------------------
    // Màn hình phụ: HTTP server cho BB 9800 / trình duyệt cũ + chụp MapView bằng PixelCopy
    // ---------------------------------------------------------------------------------------------

    /**
     * Chỉ giữ màn hình sáng khi đang bật màn hình phụ (cần MapView vẽ liên tục để chụp ảnh).
     * Khi dẫn đường, NavigationService giữ tiến trình + wake lock nên màn hình được phép tự tắt;
     * nếu không khởi động được service thì giữ màn hình sáng như hành vi cũ.
     */
    private fun updateKeepScreenOn() {
        val navigatingNeedsScreen = searchReady && routing.isNavigating && !navigationServiceStarted
        val keepOn = CompanionScreen.running || navigatingNeedsScreen
        if (keepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Dẫn đường nền / tắt màn hình (NavigationService)
    // ---------------------------------------------------------------------------------------------

    private fun requestNavigationNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            navigationNotificationPermissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
        } catch (e: Exception) {
            // Không bắt buộc: foreground service vẫn chạy dù thông báo không hiện trên thanh kéo.
        }
    }

    private fun startNavigationService() {
        if (!searchReady || !routing.isNavigating) return
        if (navigationServiceStarted && NavigationService.running) {
            updateKeepScreenOn()
            return
        }
        navHandler.removeCallbacks(verifyNavigationServiceRunnable)
        try {
            NavigationService.start(this)
            navigationServiceStarted = true
            navHandler.postDelayed(verifyNavigationServiceRunnable, 1500L)
        } catch (e: Exception) {
            navigationServiceStarted = false
            Log.w(TAG, "Cannot start navigation foreground service", e)
            Toast.makeText(this, R.string.nav_background_unavailable, Toast.LENGTH_LONG).show()
        }
        updateKeepScreenOn()
    }

    private fun stopNavigationService() {
        navHandler.removeCallbacks(verifyNavigationServiceRunnable)
        val wasStarted = navigationServiceStarted
        navigationServiceStarted = false
        if (wasStarted) {
            try {
                NavigationService.stop(this)
            } catch (e: Exception) {
                Log.w(TAG, "Cannot stop navigation service", e)
            }
        }
        updateKeepScreenOn()
    }

    /** Đẩy nội dung HUD hiện tại (hướng dẫn rẽ / trạng thái lộ trình) sang server màn hình phụ. */
    private fun publishCompanionState() {
        if (!::routeNavInstruction.isInitialized || !::routeNavSummary.isInitialized) return
        val navigating = searchReady && routing.isNavigating
        val instruction: String
        val detail: String
        val footer: String
        if (navigating) {
            instruction = routeNavInstruction.text?.toString().orEmpty()
                .ifBlank { getString(R.string.route_nav_waiting_gps) }
            val turnDistance = routeNavDistance.text?.toString().orEmpty()
            val summary = routeNavSummary.text?.toString().orEmpty()
            detail = listOf(turnDistance, summary).filter { it.isNotBlank() }.joinToString(" • ")
            footer = routeNavCurrent.text?.toString().orEmpty()
                .ifBlank { getString(R.string.companion_footer_ready) }
        } else {
            instruction = destination?.let { point ->
                if (point.isMyPosition) {
                    getString(R.string.my_position)
                } else {
                    point.title?.takeIf { it.isNotBlank() }
                        ?: String.format(Locale.US, "%.5f, %.5f", point.lat, point.lon)
                }
            } ?: getString(R.string.app_name)
            detail = if (::routePanel.isInitialized && routePanel.visibility == View.VISIBLE) {
                routeStatus.text?.toString().orEmpty().ifBlank { getString(R.string.route_starting) }
            } else {
                getString(R.string.companion_idle_detail)
            }
            footer = if (organicMaps.locationHelper.myPosition != null) {
                getString(R.string.companion_footer_ready)
            } else {
                getString(R.string.companion_footer_no_location)
            }
        }
        CompanionScreen.publish(navigating, instruction, detail, footer)
    }

    private fun onCompanionClicked() {
        if (CompanionScreen.running) {
            retryCompanionBluetooth()
            startCaptureLoop()
            showCompanionDialog()
            refreshCompanionDialogSoon()
            return
        }
        CompanionScreen.lastError = null
        val notificationRequested = requestNotificationPermissionIfNeeded()
        if (!notificationRequested) requestBluetoothPermissionsIfNeeded(allowSettingsDialog = false)
        try {
            ContextCompat.startForegroundService(this, Intent(this, CompanionScreenService::class.java))
        } catch (e: Exception) {
            Toast.makeText(
                this,
                getString(R.string.companion_start_failed, e.message ?: getString(R.string.companion_error_unknown)),
                Toast.LENGTH_LONG,
            ).show()
            return
        }
        companionDialogAttempt = 0
        scheduleCompanionDialog()
    }

    private fun requestNotificationPermissionIfNeeded(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return try {
                companionPromptInFlight = true
                notificationPermissionRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
                true
            } catch (e: Exception) {
                // Không bắt buộc — service vẫn chạy dù chưa có quyền thông báo.
                companionPromptInFlight = false
                false
            }
        }
        return false
    }

    private fun hasBluetoothConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasBluetoothAdvertisePermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) ==
            PackageManager.PERMISSION_GRANTED

    private fun missingBluetoothPermissions(): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return emptyList()
        val missing = ArrayList<String>(4)
        if (!hasBluetoothConnectPermission()) missing.add(Manifest.permission.BLUETOOTH_CONNECT)
        if (!hasBluetoothAdvertisePermission()) missing.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        // MIUI 13 (Android 12) vẫn đòi quyền legacy BLUETOOTH/BLUETOOTH_ADMIN (normal, tự cấp khi cài).
        // Thường đã granted sau khi bỏ maxSdkVersion trong manifest; nếu chưa thì xin kèm để MIUI cấp.
        for (legacy in LEGACY_BLUETOOTH_PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(this, legacy) != PackageManager.PERMISSION_GRANTED) {
                missing.add(legacy)
            }
        }
        return missing
    }

    private fun wasBluetoothPermissionRequested(permission: String): Boolean =
        getSharedPreferences(BT_PERMISSION_PREFS, MODE_PRIVATE)
            .getBoolean(BT_PERMISSION_ASKED_PREFIX + permission, false)

    private fun markBluetoothPermissionsRequested(permissions: List<String>) {
        val editor = getSharedPreferences(BT_PERMISSION_PREFS, MODE_PRIVATE).edit()
        for (permission in permissions) {
            editor.putBoolean(BT_PERMISSION_ASKED_PREFIX + permission, true)
        }
        editor.apply()
    }

    /**
     * Android chỉ hiện lại hộp thoại quyền khi lần trước người dùng từ chối tạm thời
     * (shouldShowRequestPermissionRationale = true). Nếu đã "Không hỏi lại" / từ chối vĩnh viễn
     * thì phải đưa người dùng sang Cài đặt ứng dụng, nếu không bấm nút sẽ không có tác dụng.
     */
    private fun canRequestBluetoothPermission(permission: String): Boolean =
        !wasBluetoothPermissionRequested(permission) ||
            ActivityCompat.shouldShowRequestPermissionRationale(this, permission)

    /**
     * Trả về true nếu đã mở hộp thoại xin quyền Bluetooth (hoặc hộp thoại hướng dẫn mở Cài đặt
     * khi allowSettingsDialog = true).
     */
    private fun requestBluetoothPermissionsIfNeeded(allowSettingsDialog: Boolean = true): Boolean {
        val missing = missingBluetoothPermissions()
        if (missing.isEmpty()) return false
        val toRequest = missing.filter { canRequestBluetoothPermission(it) }
        if (toRequest.isEmpty()) {
            if (allowSettingsDialog) showBluetoothPermissionSettingsDialog()
            return allowSettingsDialog
        }
        return try {
            companionPromptInFlight = true
            markBluetoothPermissionsRequested(toRequest)
            bluetoothPermissionsRequest.launch(toRequest.toTypedArray())
            true
        } catch (e: Exception) {
            companionPromptInFlight = false
            if (allowSettingsDialog) showBluetoothPermissionSettingsDialog()
            allowSettingsDialog
        }
    }

    private fun onBluetoothPermissionRequestFinished(showDeniedToast: Boolean) {
        val connectGranted = hasBluetoothConnectPermission()
        if (showDeniedToast && !connectGranted) {
            Toast.makeText(this, R.string.companion_bt_permission_denied, Toast.LENGTH_SHORT).show()
        }
        if (CompanionScreen.running) retryCompanionBluetooth()
        val pending = pendingBluetoothAction
        var launched = false
        if (pending != BT_ACTION_NONE) {
            val canRun = when (pending) {
                BT_ACTION_ENABLE -> connectGranted
                BT_ACTION_DISCOVERABLE -> connectGranted && hasBluetoothAdvertisePermission()
                else -> false
            }
            if (canRun) {
                launchPendingBluetoothAction()
                launched = true
            } else {
                pendingBluetoothAction = BT_ACTION_NONE
                if (showDeniedToast && pending == BT_ACTION_DISCOVERABLE && connectGranted) {
                    Toast.makeText(this, R.string.companion_bt_permission_denied, Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (!launched) refreshCompanionDialogSoon()
    }

    private fun showBluetoothPermissionSettingsDialog() {
        if (isFinishing || isDestroyed) return
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.companion_bt_permission_title)
            .setMessage(R.string.companion_bt_permission_settings_message)
            .setPositiveButton(R.string.companion_bt_open_settings) { _, _ -> openAppSettingsForBluetooth() }
            .setNegativeButton(R.string.offline_close, null)
            .show()
    }

    private fun openAppSettingsForBluetooth() {
        try {
            companionPromptInFlight = true
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"),
            )
            bluetoothSettingsRequest.launch(intent)
        } catch (e: Exception) {
            companionPromptInFlight = false
            Toast.makeText(this, R.string.companion_bt_open_settings_failed, Toast.LENGTH_LONG).show()
            refreshCompanionDialogSoon()
        }
    }

    private fun retryCompanionBluetooth() {
        if (!CompanionScreen.running) return
        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, CompanionScreenService::class.java)
                    .setAction(CompanionScreenService.ACTION_RETRY_BLUETOOTH),
            )
        } catch (e: Exception) {
            // Bỏ qua — Wi-Fi vẫn hoạt động.
        }
    }

    private fun startBluetoothAction(action: Int) {
        pendingBluetoothAction = action
        val needConnect = !hasBluetoothConnectPermission()
        val needAdvertise = action == BT_ACTION_DISCOVERABLE && !hasBluetoothAdvertisePermission()
        if (needConnect || needAdvertise) {
            if (!requestBluetoothPermissionsIfNeeded()) {
                launchPendingBluetoothAction()
            }
        } else {
            launchPendingBluetoothAction()
        }
    }

    private fun launchPendingBluetoothAction() {
        val action = pendingBluetoothAction
        pendingBluetoothAction = BT_ACTION_NONE
        when (action) {
            BT_ACTION_ENABLE -> launchBluetoothEnable()
            BT_ACTION_DISCOVERABLE -> launchBluetoothDiscoverable()
            else -> {
                // Không có hành động chờ.
            }
        }
    }

    private fun launchBluetoothEnable() {
        try {
            companionPromptInFlight = true
            bluetoothEnableRequest.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (e: Exception) {
            companionPromptInFlight = false
            Toast.makeText(this, R.string.companion_bt_enable_failed, Toast.LENGTH_SHORT).show()
            refreshCompanionDialogSoon()
        }
    }

    private fun launchBluetoothDiscoverable() {
        try {
            companionPromptInFlight = true
            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
            bluetoothDiscoverableRequest.launch(intent)
        } catch (e: Exception) {
            companionPromptInFlight = false
            Toast.makeText(this, R.string.companion_bt_discoverable_failed, Toast.LENGTH_SHORT).show()
            refreshCompanionDialogSoon()
        }
    }

    private fun refreshCompanionDialogSoon() {
        scheduleCompanionDialogRefresh(350L, requireShowing = false)
    }

    /**
     * requireShowing = false: mở lại hộp thoại sau khi hộp thoại hệ thống (quyền / bật Bluetooth) đóng.
     * requireShowing = true: nhịp tự cập nhật trạng thái khi hộp thoại còn đang mở; tự dừng khi đã đóng.
     */
    private fun scheduleCompanionDialogRefresh(delayMs: Long, requireShowing: Boolean) {
        companionDialogRefresh?.let { companionHandler.removeCallbacks(it) }
        val runnable = Runnable {
            companionDialogRefresh = null
            if (isFinishing || isDestroyed) return@Runnable
            if (!CompanionScreen.running) {
                companionDialogKey = null
                if (companionDialog?.isShowing == true) companionDialog?.dismiss()
                return@Runnable
            }
            if (requireShowing && companionDialog?.isShowing != true) return@Runnable
            showCompanionDialog()
        }
        companionDialogRefresh = runnable
        companionHandler.postDelayed(runnable, delayMs)
    }

    /** Đợi service mở cổng HTTP xong (thường < 100ms) rồi mới hiện hộp thoại URL. */
    private fun scheduleCompanionDialog() {
        companionDialogRunnable?.let { companionHandler.removeCallbacks(it) }
        val attempt = companionDialogAttempt
        val runnable = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            if (!CompanionScreen.running && CompanionScreen.lastError == null &&
                attempt < COMPANION_DIALOG_MAX_ATTEMPTS
            ) {
                companionDialogAttempt = attempt + 1
                scheduleCompanionDialog()
                return@Runnable
            }
            if (CompanionScreen.running) {
                publishCompanionState()
                startCaptureLoop()
            }
            showCompanionDialog()
        }
        companionDialogRunnable = runnable
        companionHandler.postDelayed(
            runnable,
            if (attempt == 0) COMPANION_DIALOG_DELAY_MS else COMPANION_DIALOG_RETRY_MS,
        )
    }

    private fun showCompanionDialog() {
        if (isFinishing || isDestroyed) return
        if (!CompanionScreen.running) {
            companionDialogKey = null
            val error = CompanionScreen.lastError ?: getString(R.string.companion_error_unknown)
            companionDialog?.dismiss()
            companionDialog = MaterialAlertDialogBuilder(this)
                .setTitle(R.string.companion_dialog_title_error)
                .setMessage(getString(R.string.companion_start_failed, error))
                .setPositiveButton(R.string.offline_close, null)
                .show()
            return
        }
        updateKeepScreenOn()
        val urls = CompanionScreen.urls()
        val btState = CompanionScreen.bluetoothState
        val phoneName = CompanionScreen.bluetoothAdapterName?.takeIf { it.isNotBlank() }
            ?: getString(R.string.companion_bt_phone_name_unknown)
        val key = urls.joinToString("|") + "|" + btState.name + "|" +
            (CompanionScreen.bluetoothClientName ?: "") + "|" +
            (CompanionScreen.bluetoothError ?: "") + "|" + phoneName
        if (companionDialog?.isShowing == true && companionDialogKey == key) {
            scheduleCompanionDialogRefresh(COMPANION_DIALOG_TICK_MS, requireShowing = true)
            return
        }
        val wifiPart = if (urls.isEmpty()) {
            getString(R.string.companion_dialog_no_network)
        } else {
            getString(R.string.companion_dialog_wifi_urls, urls.joinToString("\n"))
        }
        val message = getString(
            R.string.companion_dialog_message,
            wifiPart,
            CompanionScreen.bluetoothStatusText(this),
            phoneName,
        )
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.companion_dialog_title_on)
            .setMessage(message)
            .setPositiveButton(R.string.offline_close, null)
            .setNegativeButton(R.string.companion_stop) { _, _ -> stopCompanionScreen() }
        when (btState) {
            CompanionBluetoothState.NO_PERMISSION -> builder.setNeutralButton(R.string.companion_bt_permission_button) { _, _ ->
                if (!requestBluetoothPermissionsIfNeeded()) {
                    retryCompanionBluetooth()
                    refreshCompanionDialogSoon()
                }
            }
            CompanionBluetoothState.OFF -> builder.setNeutralButton(R.string.companion_bt_enable_button) { _, _ ->
                startBluetoothAction(BT_ACTION_ENABLE)
            }
            CompanionBluetoothState.ERROR -> builder.setNeutralButton(R.string.companion_bt_retry_button) { _, _ ->
                retryCompanionBluetooth()
                refreshCompanionDialogSoon()
            }
            CompanionBluetoothState.LISTENING, CompanionBluetoothState.CONNECTED ->
                builder.setNeutralButton(R.string.companion_bt_discoverable_button) { _, _ ->
                    startBluetoothAction(BT_ACTION_DISCOVERABLE)
                }
            CompanionBluetoothState.UNSUPPORTED -> {
                // Không có nút Bluetooth.
            }
        }
        companionDialog?.dismiss()
        companionDialog = builder.show()
        companionDialogKey = key
        scheduleCompanionDialogRefresh(COMPANION_DIALOG_TICK_MS, requireShowing = true)
    }

    private fun stopCompanionScreen() {
        stopService(Intent(this, CompanionScreenService::class.java))
        stopCaptureLoop()
        CompanionScreen.running = false
        CompanionScreen.port = 0
        CompanionScreen.bluetoothState = CompanionBluetoothState.OFF
        CompanionScreen.bluetoothClientName = null
        companionDialogKey = null
        updateKeepScreenOn()
        Toast.makeText(this, R.string.companion_stopped, Toast.LENGTH_SHORT).show()
    }

    private fun startCaptureLoop() {
        if (captureRunning || !CompanionScreen.running || !::mapView.isInitialized) return
        captureRunning = true
        captureInFlight = false
        lastCaptureAt = 0L
        lastCaptureVersion = -1L
        companionHandler.removeCallbacks(captureRunnable)
        companionHandler.post(captureRunnable)
    }

    private fun stopCaptureLoop() {
        captureRunning = false
        companionHandler.removeCallbacks(captureRunnable)
    }

    private fun captureMapFrame() {
        if (!CompanionScreen.running || !::mapView.isInitialized) {
            captureInFlight = false
            return
        }
        val w = mapView.width
        val h = mapView.height
        if (w <= 0 || h <= 0) {
            failCapture()
            captureInFlight = false
            return
        }
        // Chụp toàn bộ surface theo đúng tỉ lệ màn hình (tối đa 960px cạnh dài) rồi tự cắt 4:3.
        val scale = CAPTURE_SOURCE_MAX_PX.toFloat() / maxOf(w, h).toFloat()
        val copyW = (w * scale).toInt().coerceAtLeast(4)
        val copyH = (h * scale).toInt().coerceAtLeast(4)
        val source = try {
            Bitmap.createBitmap(copyW, copyH, Bitmap.Config.ARGB_8888)
        } catch (e: Exception) {
            Log.w(TAG, "capture: cannot allocate bitmap", e)
            failCapture()
            captureInFlight = false
            return
        }
        try {
            PixelCopy.request(mapView, source, { result ->
                if (result == PixelCopy.SUCCESS) {
                    publishCapturedFrame(source)
                } else {
                    // Surface chưa có khung hình (vd. mới resume): thử lại ở nhịp kế tiếp.
                    Log.w(TAG, "PixelCopy failed: $result")
                    source.recycle()
                    failCapture()
                }
                captureInFlight = false
            }, companionHandler)
        } catch (e: Exception) {
            Log.w(TAG, "PixelCopy request failed", e)
            source.recycle()
            failCapture()
            captureInFlight = false
        }
    }

    private fun failCapture() {
        // Đặt lại mốc để captureRunnable thử lại ngay ở tick kế tiếp (300ms).
        lastCaptureAt = 0L
        lastCaptureVersion = -1L
    }

    private fun publishCapturedFrame(source: Bitmap) {
        try {
            val srcW = source.width
            val srcH = source.height
            if (srcW <= 0 || srcH <= 0) return
            // Cắt vùng giữa theo tỉ lệ 4:3 (480×360) để ảnh không bị méo.
            val cropW: Int
            val cropH: Int
            if (srcW * 3 > srcH * 4) {
                cropH = srcH
                cropW = (srcH * 4 / 3).coerceAtMost(srcW)
            } else {
                cropW = srcW
                cropH = (srcW * 3 / 4).coerceAtMost(srcH)
            }
            val left = (srcW - cropW) / 2
            val top = (srcH - cropH) / 2
            val frame = Bitmap.createBitmap(CAPTURE_OUT_WIDTH, CAPTURE_OUT_HEIGHT, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(frame)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(
                    source,
                    Rect(left, top, left + cropW, top + cropH),
                    Rect(0, 0, CAPTURE_OUT_WIDTH, CAPTURE_OUT_HEIGHT),
                    paint,
                )
                val out = ByteArrayOutputStream(64 * 1024)
                frame.compress(Bitmap.CompressFormat.JPEG, CAPTURE_JPEG_QUALITY, out)
                val bytes = out.toByteArray()
                if (CompanionScreen.running && bytes.isNotEmpty()) {
                    CompanionScreen.updateMapJpeg(bytes)
                }
            } finally {
                frame.recycle()
            }
        } catch (e: Exception) {
            Log.w(TAG, "capture: encode failed", e)
        } finally {
            source.recycle()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Nhấn giữ trên bản đồ, vị trí đã lưu (★), chế độ sáng/tối
    // ---------------------------------------------------------------------------------------------

    /** LongPressMapView báo khi người dùng giữ một điểm ~0.4s; mô phỏng cú chạm native tại đúng điểm đó. */
    private fun onMapLongPress(x: Float, y: Float) {
        if (!searchReady || isFinishing || isDestroyed) return
        pendingLongPress = true
        pendingLongPressUntil = SystemClock.uptimeMillis() + LONG_PRESS_ACTIVATION_TIMEOUT_MS
        // Nếu vì lý do nào đó native không mở thẻ địa điểm, tự hủy cờ để cú chạm thường sau đó không bị nhận nhầm.
        mapView.removeCallbacks(pendingLongPressTimeout)
        mapView.postDelayed(pendingLongPressTimeout, LONG_PRESS_ACTIVATION_TIMEOUT_MS)
        // Native tự tính toạ độ/địa điểm tại (x, y) rồi gọi onPlacePageActivated như một cú chạm thường.
        OMMap.onClick(x, y)
    }

    /** Mở bảng hành động cho điểm vừa nhấn giữ: “Chỉ đường” hoặc “Lưu / Bỏ lưu vị trí này”. */
    private fun showPlaceActions(place: MapObject) {
        if (isFinishing || isDestroyed) return
        placeSnackbar?.dismiss()
        placeSnackbar = null
        val previous = placeActionsDialog
        if (previous != null) {
            previous.setOnDismissListener(null)
            previous.dismiss()
        }

        val dialog = BottomSheetDialog(this)
        val content = layoutInflater.inflate(R.layout.dialog_place_actions, null)
        dialog.setContentView(content)
        dialog.behavior.skipCollapsed = true

        val coordinates = SavedPlace.formatCoordinates(place.lat, place.lon)
        val title = place.title?.takeIf { it.isNotBlank() } ?: getString(R.string.saved_place_unknown_title)
        val subtitle = place.subtitle?.trim().orEmpty()
        content.findViewById<TextView>(R.id.place_actions_title).text = title
        content.findViewById<TextView>(R.id.place_actions_coords).text = coordinates
        content.findViewById<TextView>(R.id.place_actions_subtitle).apply {
            text = subtitle
            visibility = if (subtitle.isNotBlank()) View.VISIBLE else View.GONE
        }
        val star = content.findViewById<ImageView>(R.id.place_actions_star)
        val saveButton = content.findViewById<MaterialButton>(R.id.btn_place_save)

        fun refreshSaveState() {
            val saved = savedPlaces.findNear(place.lat, place.lon) != null
            star.visibility = if (saved) View.VISIBLE else View.GONE
            saveButton.setText(if (saved) R.string.unsave_place else R.string.save_place)
            saveButton.setIconResource(if (saved) R.drawable.ic_star else R.drawable.ic_star_outline)
        }
        refreshSaveState()

        saveButton.setOnClickListener {
            val existing = savedPlaces.findNear(place.lat, place.lon)
            if (existing != null) {
                savedPlaces.remove(existing.id)
                Toast.makeText(this, R.string.saved_place_removed_toast, Toast.LENGTH_SHORT).show()
            } else {
                savedPlaces.add(place)
                Toast.makeText(this, R.string.saved_place_saved_toast, Toast.LENGTH_SHORT).show()
            }
            refreshSaveState()
            refreshSavedPlacesUi()
        }
        content.findViewById<Button>(R.id.btn_place_directions).setOnClickListener {
            dialog.dismiss()
            startRouteTo(place)
        }

        placeActionsDialog = dialog
        placeActionsPlace = place
        dialog.setOnDismissListener {
            if (placeActionsDialog === dialog) {
                placeActionsDialog = null
                placeActionsPlace = null
            }
            if (!isFinishing) {
                Framework.nativeDeactivatePopup()
                closePlacePageOnBack.isEnabled = false
            }
        }
        dialog.show()
    }

    private fun openSavedPlacesDialog() {
        savedPlacesDialog?.let {
            refreshSavedPlacesUi()
            it.show()
            return
        }
        val dialog = BottomSheetDialog(this)
        val content = layoutInflater.inflate(R.layout.dialog_saved_places, null)
        dialog.setContentView(content)
        dialog.behavior.skipCollapsed = true

        val status = content.findViewById<TextView>(R.id.saved_places_status)
        val list = content.findViewById<ListView>(R.id.saved_places_list)
        val adapter = SavedPlacesAdapter(
            context = this,
            onOpen = { saved -> onSavedPlaceSelected(saved) },
            onRoute = { saved -> onRouteToSavedPlace(saved) },
            onDelete = { saved -> deleteSavedPlace(saved) },
        )
        list.adapter = adapter
        savedPlacesDialog = dialog
        savedPlacesAdapter = adapter
        savedPlacesStatus = status
        savedPlacesList = list
        dialog.setOnDismissListener {
            if (savedPlacesDialog === dialog) {
                savedPlacesDialog = null
                savedPlacesAdapter = null
                savedPlacesStatus = null
                savedPlacesList = null
            }
        }
        refreshSavedPlacesUi()
        dialog.show()
    }

    private fun refreshSavedPlacesUi() {
        val adapter = savedPlacesAdapter ?: return
        val status = savedPlacesStatus ?: return
        val list = savedPlacesList ?: return
        val items = savedPlaces.all()
        adapter.submit(items)
        if (items.isEmpty()) {
            status.setText(R.string.saved_places_empty)
            list.visibility = View.GONE
        } else {
            status.text = getString(R.string.saved_places_count, items.size)
            list.visibility = View.VISIBLE
        }
    }

    /** Chạm một vị trí đã lưu: đóng danh sách, đưa bản đồ tới đó và hiện thông tin kèm nút Chỉ đường. */
    private fun onSavedPlaceSelected(saved: SavedPlace) {
        savedPlacesDialog?.dismiss()
        if (!searchReady) return
        placeSnackbar?.dismiss()
        placeSnackbar = null
        Framework.nativeDeactivatePopup()
        Framework.nativeZoomToPoint(saved.lat, saved.lon, SAVED_PLACE_ZOOM, true)
        val description = buildString {
            append(saved.displayTitle)
            if (saved.details.isNotBlank()) {
                append('\n')
                append(saved.details)
            }
        }
        val snackbar = Snackbar.make(findViewById(R.id.root), description, Snackbar.LENGTH_INDEFINITE)
            .setTextMaxLines(3)
            .setAnchorView(snackbarAnchor())
        if (!routing.isNavigating) {
            snackbar.setAction(R.string.route_to_here) { startRouteTo(saved.toMapObject()) }
        }
        placeSnackbar = snackbar.also { it.show() }
    }

    private fun onRouteToSavedPlace(saved: SavedPlace) {
        savedPlacesDialog?.dismiss()
        startRouteTo(saved.toMapObject())
    }

    private fun deleteSavedPlace(saved: SavedPlace) {
        if (savedPlaces.remove(saved.id) != null) {
            Toast.makeText(this, R.string.saved_place_deleted_toast, Toast.LENGTH_SHORT).show()
            refreshSavedPlacesUi()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Vị trí, rendering, địa điểm
    // ---------------------------------------------------------------------------------------------

    private fun updateMapWidgetOffset() {
        val extra = if (::routePanel.isInitialized && routePanel.visibility == View.VISIBLE) routePanel.height else 0
        mapController?.updateBottomWidgetsOffset(insetLeft, insetBottom + extra)
        updateCompassPosition()
    }

    /**
     * Đưa la bàn native xuống gần cụm nút zoom (bên trái nút zoom in) thay vì nằm dưới nút tìm kiếm.
     * SDK tự cộng thêm margin_compass + nav_frame_padding (32dp ngang, 34dp dọc) vào offset.
     */
    private fun updateCompassPosition() {
        val controller = mapController ?: return
        if (!::mapView.isInitialized) return
        val mapWidth = mapView.width
        val mapHeight = mapView.height
        if (mapWidth <= 0 || mapHeight <= 0) return

        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density + 0.5f).toInt()

        val fabMargin = resources.getDimensionPixelOffset(R.dimen.fab_margin)
        val compassRadius = dp(20) // biểu tượng la bàn ~40×40dp
        // SDK: pivotX = mWidth - offsetX - (24dp + 8dp); pivotY = offsetY + (26dp + 8dp).
        val sdkMarginX = dp(32)
        val sdkMarginY = dp(34)

        val routeVisible = ::routePanel.isInitialized && routePanel.visibility == View.VISIBLE
        val centerX: Int
        val centerY: Int
        if (routeVisible) {
            // Đang có bảng lộ trình (che cụm nút zoom): đặt la bàn ngay trên góc phải bảng lộ trình.
            if (routePanel.height <= 0) return
            centerX = mapWidth - insetRight - fabMargin - compassRadius
            centerY = routePanel.top - dp(12) - compassRadius
        } else {
            val mapButtons = findViewById<View>(R.id.map_buttons)
            if (mapButtons.visibility == View.VISIBLE && mapButtons.height > 0) {
                val zoomIn = mapButtons.findViewById<View>(R.id.zoom_in)
                // Cùng hàng với nút zoom in, cách mép trái nút zoom in 8dp.
                centerX = mapButtons.left + zoomIn.left - dp(8) - compassRadius
                centerY = mapButtons.top + zoomIn.top + zoomIn.height / 2
            } else {
                // Chưa layout xong: tính theo kích thước chuẩn của cụm nút
                // (cột rộng 56dp do nút vị trí của tôi; zoom in 40dp căn giữa nên cách trái cột 8dp).
                val clusterHeight = dp(40 + 8 + 40 + 24 + 56)
                centerX = mapWidth - insetRight - fabMargin - dp(56) - compassRadius
                centerY = mapHeight - insetBottom - fabMargin - clusterHeight + dp(20)
            }
        }
        val offsetX = (mapWidth - centerX - sdkMarginX).coerceAtLeast(0)
        val offsetY = (centerY - sdkMarginY).coerceAtLeast(0)
        controller.updateCompassOffset(offsetX, offsetY)
    }

    private fun applyMapStyle(dark: Boolean, force: Boolean = false) {
        if (!force && appliedMapDark == dark) return
        val style = if (dark) MapStyle.Dark else MapStyle.Clear
        if (OMMap.isEngineCreated()) {
            if (force || MapStyle.get() != style) MapStyle.set(style)
        } else {
            MapStyle.mark(style)
        }
        appliedMapDark = dark
    }

    private fun updateThemeButton(dark: Boolean = ThemeSettings.isDarkMode(this)) {
        if (!::mapView.isInitialized) return
        val button = findViewById<FloatingActionButton>(R.id.btn_theme) ?: return
        button.setImageResource(if (dark) R.drawable.ic_light_mode else R.drawable.ic_dark_mode)
        button.contentDescription = getString(
            if (dark) R.string.theme_switch_to_light else R.string.theme_switch_to_dark,
        )
    }

    /** Bật/tắt thủ công chế độ sáng/tối cho cả giao diện ứng dụng và style bản đồ. */
    private fun toggleTheme() {
        if (isFinishing || isDestroyed) return
        val dark = !ThemeSettings.isDarkMode(this)
        ThemeSettings.saveDarkMode(this, dark)
        // Đổi style bản đồ trước khi đổi giao diện để onConfigurationChanged không phải vẽ lại lần hai.
        applyMapStyle(dark, force = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
                if (dark) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO,
            )
        }
        AppCompatDelegate.setDefaultNightMode(
            if (dark) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO,
        )
        updateThemeButton(dark)
        enableEdgeToEdge()
        Toast.makeText(
            this,
            if (dark) R.string.theme_dark_on else R.string.theme_light_on,
            Toast.LENGTH_SHORT,
        ).show()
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
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            LocationUtils.checkLocationPermission(this)
        if (!granted) {
            if (pendingDestination != null) {
                pendingDestination = null
                origin = null
                destination = null
                routeMessage = 0
                updateRouteUi()
                Toast.makeText(this, R.string.route_need_location_permission, Toast.LENGTH_LONG).show()
                return
            }
        } else {
            if (pendingDestination != null || routeMessage == R.string.route_need_location_permission) {
                routeMessage = 0
                updateRouteUi()
            }
        }
        pendingLocationResult = true
        processPendingLocationResult()
    }

    override fun onLocationUpdated(location: Location) {
        // Đang chờ vị trí hiện tại để lập lộ trình tới địa điểm người dùng đã chọn.
        if (pendingDestination != null && !routing.isNavigating && searchReady &&
            LocationUtils.checkLocationPermission(this)
        ) {
            val target = pendingDestination
            val myPosition = organicMaps.locationHelper.myPosition
            if (target != null && myPosition != null) prepareRouteTo(target, myPosition)
        }
        if (routing.isNavigating) {
            // LocationHelper báo listener trước khi chuyển fix cho native core; post để chạy sau bước đó.
            // Dùng Handler gắn main looper (không dùng view.post) để vẫn chạy khi Activity đã dừng / màn hình tắt.
            navHandler.removeCallbacks(navigationUpdateRunnable)
            navHandler.post(navigationUpdateRunnable)
        }
    }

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

    // Native gọi khi người dùng chạm vào một địa điểm trên bản đồ (hoặc sau cú chạm mô phỏng của nhấn giữ).
    override fun onPlacePageActivated(data: PlacePageData) {
        val place = data as? MapObject ?: return
        val now = SystemClock.uptimeMillis()
        mapView.removeCallbacks(pendingLongPressTimeout)
        if (pendingLongPress && now <= pendingLongPressUntil) {
            pendingLongPress = false
            pendingLongPressUntil = 0L
            closePlacePageOnBack.isEnabled = true
            showPlaceActions(place)
            return
        }
        pendingLongPress = false
        pendingLongPressUntil = 0L
        val coordinates = String.format(Locale.US, "%.5f, %.5f", place.lat, place.lon)
        val description = listOf(place.title.orEmpty(), place.subtitle.orEmpty(), coordinates)
            .filter { it.isNotBlank() }
            .joinToString("\n")
        closePlacePageOnBack.isEnabled = true
        placeActionsDialog?.let { dialog ->
            dialog.setOnDismissListener(null)
            placeActionsDialog = null
            placeActionsPlace = null
            dialog.dismiss()
        }
        val snackbar = Snackbar.make(findViewById(R.id.root), description, Snackbar.LENGTH_INDEFINITE)
            .setTextMaxLines(3)
            .setAnchorView(snackbarAnchor())
        if (!routing.isNavigating) {
            snackbar.setAction(R.string.route_to_here) { startRouteTo(place) }
        }
        placeSnackbar?.dismiss()
        placeSnackbar = snackbar.also { it.show() }
    }

    override fun onPlacePageDeactivated() {
        closePlacePageOnBack.isEnabled = false
        placeSnackbar?.dismiss()
        placeSnackbar = null
    }

    companion object {
        private const val TAG = "MainActivity"

        // Màn hình phụ: nhịp chụp MapView + kích thước ảnh gửi sang BlackBerry 9800.
        private const val CAPTURE_TICK_MS = 300L
        private const val CAPTURE_NAV_MIN_MS = 900L
        private const val CAPTURE_NAV_MAX_MS = 1200L
        private const val CAPTURE_IDLE_MIN_MS = 1500L
        private const val CAPTURE_IDLE_MAX_MS = 3000L
        private const val CAPTURE_SOURCE_MAX_PX = 960
        private const val CAPTURE_OUT_WIDTH = 480
        private const val CAPTURE_OUT_HEIGHT = 360
        private const val CAPTURE_JPEG_QUALITY = 72

        private const val COMPANION_DIALOG_DELAY_MS = 700L
        private const val COMPANION_DIALOG_RETRY_MS = 150L
        private const val COMPANION_DIALOG_MAX_ATTEMPTS = 20
        private const val COMPANION_DIALOG_TICK_MS = 1000L

        private const val BT_ACTION_NONE = 0
        private const val BT_ACTION_ENABLE = 1
        private const val BT_ACTION_DISCOVERABLE = 2

        private const val LONG_PRESS_ACTIVATION_TIMEOUT_MS = 1500L
        private const val SAVED_PLACE_ZOOM = 17

        private const val BT_PERMISSION_PREFS = "companion_bluetooth_permissions"
        private const val BT_PERMISSION_ASKED_PREFIX = "asked:"
        private val LEGACY_BLUETOOTH_PERMISSIONS = arrayOf(
            Manifest.permission.BLUETOOTH,
            Manifest.permission.BLUETOOTH_ADMIN,
        )
    }
}
