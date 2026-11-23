package com.alpr.platesdk

import android.util.Log

/** Detailed intermediate logs (raw OCR passes, region reads, detector scores) are off unless [AlprSdkConfig.verboseLogging] is set. */
object AlprLog {
    @Volatile
    var verbose: Boolean = false

    fun d(tag: String, message: String) {
        if (verbose) Log.d(tag, message)
    }
}
