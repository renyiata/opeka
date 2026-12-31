package app.opeka.core.load

/** A duration such as "1 hr, 5 min", or "45 min" below an hour (UI-12). Rounded to whole minutes. */
fun durationText(seconds: Long): String {
    val minutes = (seconds + 30) / 60
    val hours = minutes / 60
    return when {
        hours == 0L -> "$minutes min"
        minutes % 60 == 0L -> "$hours hr"
        else -> "$hours hr, ${minutes % 60} min"
    }
}
