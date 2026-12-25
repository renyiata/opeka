package app.opeka.core.ride

/** Measures how long a condition has been true without a break. */
internal class HeldFor {
    private var sinceMs: Long? = null

    fun update(condition: Boolean, nowMs: Long) {
        sinceMs = if (condition) sinceMs ?: nowMs else null
    }

    fun atLeast(durationMs: Long, nowMs: Long): Boolean = sinceMs?.let { nowMs - it >= durationMs } ?: false

    fun reset() {
        sinceMs = null
    }
}
