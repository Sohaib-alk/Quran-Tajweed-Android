package com.qurantajweed.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Small display / behaviour preferences that many screens read (Compose state, so changes show up at once). */
object UiPrefs {
    /** Show 0-9 digits even when the interface is Arabic. */
    var westernDigits by mutableStateOf(false)
        private set
    /** Keep following the recitation (with a notification) when the app goes to the background. */
    var backgroundTracking by mutableStateOf(false)
        private set

    private var repo: QuranRepository? = null
    /** Called when background tracking is switched on (the activity asks for the notification permission). */
    var onBackgroundEnabled: (() -> Unit)? = null

    fun init(r: QuranRepository) {
        repo = r
        westernDigits = r.isWesternDigits()
        backgroundTracking = r.isBackgroundTracking()
    }

    fun updateWesternDigits(v: Boolean) { westernDigits = v; repo?.saveWesternDigits(v) }

    fun updateBackgroundTracking(v: Boolean) {
        backgroundTracking = v
        repo?.saveBackgroundTracking(v)
        if (v) onBackgroundEnabled?.invoke()
    }
}
