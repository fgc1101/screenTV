package com.gc.castscreen.util

import android.util.Log

object Logger {
    private const val TAG = "GCCast"
    var verbose = true

    fun d(msg: String) {
        if (verbose) Log.d(TAG, msg)
    }

    fun i(msg: String) = Log.i(TAG, msg)

    fun w(msg: String, tr: Throwable? = null) = Log.w(TAG, msg, tr)

    fun e(msg: String, tr: Throwable? = null) = Log.e(TAG, msg, tr)
}
