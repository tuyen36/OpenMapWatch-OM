package com.tuyen36.openmapwatch.om

import android.Manifest
import android.app.PendingIntent
import android.content.res.Configuration
import android.location.Location
import android.os.Bundle
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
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
import app.organicmaps.sdk.downloader.CountryItem
import app.organicmaps.sdk.downloader.MapManager
import app.organicmaps.sdk.location.LocationListener
import app.organicmaps.sdk.location.LocationState
import app.organicmaps.sdk.location.LocationUtils
import app.organicmaps.sdk.location.SensorListener
import app.organicmaps.sdk.search.MapSearchListener
import app.organicmaps.sdk.search.SearchEngine
import app.organicmaps.sdk.search.SearchListener
import app.organicmaps.sdk.search.SearchResult
import app.organicmaps.sdk.widget.placepage.PlacePageData
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.snackbar.Snackbar
import java.io.IOException
import java.util.Locale

/**
 * OpenMapWatch-OM — Bước 1 + 2: bản đồ ngoại tuyến Organic Maps, tải vùng bản đồ, tìm kiếm offline.
 *
 * - Khởi tạo native core (OrganicMaps), hiển thị bản đồ thế giới có sẵn (offline).
 * - Kéo/phóng bản đồ, nút vị trí của tôi (xin quyền vị trí), chạm vào địa điểm để xem thông tin.
 * - Nút 🔍: tìm địa điểm/danh mục trong các vùng bản đồ đã tải (SearchEngine, offline).
 * - Nút ⬇: tìm vùng bản đồ (ví dụ "Việt Nam") rồi tải/hủy/cập nhật (MapManager + StorageCallback).
 *
 * Các bước sau sẽ bổ sung: chỉ đường/dẫn đường và màn hình phụ HTTP cho BlackBerry 9800.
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
    MapManager.StorageCallback {

    private lateinit var organicMaps: OrganicMaps
    private var mapController: MapController? = null
    private val onMapsReady = Runnable {
        if (!isFinishing && !isDestroyed && mapController == null) onCoreInitialized()
    }
    private lateinit var myPositionFab: FloatingActionButton
    private var placeSnackbar: Snackbar? = null
    private var pendingLocationResult = false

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
        findViewById<View>(R.id.btn_search).setOnClickListener { openPlacesDialog() }
        findViewById<View>(R.id.btn_maps).setOnClickListener { openMapsDialog() }

        // Bản đồ vẽ full màn hình: đẩy widget (la bàn, thước tỉ lệ, bản quyền) và nút ra khỏi system bar.
        val mapButtons = findViewById<View>(R.id.map_buttons)
        val topButtons = findViewById<View>(R.id.top_buttons)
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
            findViewById<View>(R.id.txt_hint).apply {
                (layoutParams as ViewGroup.MarginLayoutParams).apply {
                    topMargin = fabMargin / 2 + insets.top
                    leftMargin = fabMargin + insets.left
                }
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

        // Bản đồ đã nạp xong: đăng ký nhận kết quả tìm kiếm và tiến trình tải vùng.
        searchReady = true
        subscribeSearch()
    }

    override fun onStart() {
        super.onStart()
        if (searchReady) subscribeSearch()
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
        if (searchReady) unsubscribeSearch()
        super.onStop()
        // Tiết kiệm pin khi app ở nền.
        if (mapController != null && !isChangingConfigurations) {
            organicMaps.locationHelper.stop()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        placesDialog?.dismiss()
        mapsDialog?.dismiss()
        organicMaps.mapsReadiness.cancel(onMapsReady)
        if (mapController != null) {
            LocationState.nativeRemoveListener()
            Framework.nativeRemovePlacePageActivationListener(this)
        }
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
        refreshRegion()
    }

    private fun unsubscribeSearch() {
        if (storageSlot < 0) return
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
    }

    override fun onProgress(countryId: String, progress: MapManager.Progress) {
        if (countryId == selectedRegion) {
            lastProgress = progress
            refreshRegion()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Vị trí, rendering, địa điểm
    // ---------------------------------------------------------------------------------------------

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
