package app.opeka.core.workout

/**
 * Converts a target stored as % of FTP to watts.
 *
 * The result is not rounded: whole watts are used only when sending or displaying.
 */
fun percentOfFtpToWatts(percent: Double, ftpWatts: Int): Double = percent * ftpWatts / 100.0
