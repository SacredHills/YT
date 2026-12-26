package io.github.sacredhills.mytube.core

/** How long ago something was posted, in words. */
fun age(timestamp: Long?, nowSeconds: Long = System.currentTimeMillis() / 1000): String? {
    if (timestamp == null || timestamp <= 0) return null
    val seconds = (nowSeconds - timestamp).coerceAtLeast(0)
    val (size, unit) = listOf(
        31_536_000L to "year", 2_592_000L to "month", 604_800L to "week",
        86_400L to "day", 3_600L to "hour", 60L to "minute",
    ).firstOrNull { seconds >= it.first } ?: return "just now"
    val count = seconds / size
    return "$count $unit${if (count == 1L) "" else "s"} ago"
}
