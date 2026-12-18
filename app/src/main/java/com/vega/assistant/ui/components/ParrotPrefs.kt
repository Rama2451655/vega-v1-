package com.vega.assistant.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * User-chosen parrot count and speed (Settings). Backed by Compose state, so every parrot animation
 * (main screens and the floating overlay) updates the moment the value changes.
 */
object ParrotPrefs {
    const val MIN_COUNT = 1
    const val MAX_COUNT = 8
    const val MIN_SPEED = 0.5f
    const val MAX_SPEED = 2.0f

    var count by mutableIntStateOf(2)
        private set
    var speed by mutableFloatStateOf(1f)
        private set

    fun set(newCount: Int, newSpeed: Float) {
        count = newCount.coerceIn(MIN_COUNT, MAX_COUNT)
        speed = newSpeed.coerceIn(MIN_SPEED, MAX_SPEED)
    }

    /** Duration in ms for one animation cycle, shortened when speed is higher. */
    fun ms(baseMs: Int): Int = (baseMs / speed).toInt().coerceAtLeast(200)
}
