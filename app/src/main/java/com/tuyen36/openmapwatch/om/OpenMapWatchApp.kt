package com.tuyen36.openmapwatch.om

import android.app.Application
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import app.organicmaps.sdk.OrganicMaps
import java.io.IOException

/** Process-wide owner of the Organic Maps SDK instance. */
class OpenMapWatchApp : Application() {
    private val mutableReady = MutableLiveData(false)
    val ready: LiveData<Boolean> = mutableReady

    lateinit var organicMaps: OrganicMaps
        private set

    override fun onCreate() {
        super.onCreate()
        organicMaps = OrganicMaps(
            this,
            "openmapwatch",
            BuildConfig.APPLICATION_ID,
            BuildConfig.VERSION_CODE,
            BuildConfig.VERSION_NAME,
        )
    }

    /** Keeps loading state in the process owner so activity recreation cannot skip a pending load. */
    @Throws(IOException::class)
    fun initialize() {
        organicMaps.init { mutableReady.value = true }
    }
}
