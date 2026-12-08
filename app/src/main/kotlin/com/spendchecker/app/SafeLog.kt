package com.spendchecker.app

import android.util.Log
import com.spendchecker.core.model.Masking

/**
 * The only logging entry point in the app. Logs in debug builds only, and scrubs phone numbers,
 * UPI ids and long digit runs. Never pass SMS bodies here — log counts and decisions only.
 */
object SafeLog {
    private const val TAG = "SpendChecker"

    fun d(message: String) {
        if (BuildConfig.DEBUG) Log.d(TAG, format(message))
    }

    fun format(message: String): String = Masking.scrub(message).take(300)
}
