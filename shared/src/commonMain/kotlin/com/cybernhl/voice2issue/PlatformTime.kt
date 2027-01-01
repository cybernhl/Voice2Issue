package com.cybernhl.voice2issue

/** 平台 epoch millis（common 沒有 System.currentTimeMillis）。 */
expect fun epochMillis(): Long

/** 現在時間，Asia/Taipei（UTC+8，無日光節約）ISO 格式，如 2027-01-02T03:34:00+08:00。 */
fun nowTaipeiIso(): String = formatTaipeiIso(epochMillis())

fun formatTaipeiIso(epochMillis: Long): String {
    val local = epochMillis + 8L * 60 * 60 * 1000
    val days = floorDiv(local, 86_400_000L)
    val dayMillis = local - days * 86_400_000L
    val hour = dayMillis / 3_600_000
    val minute = dayMillis % 3_600_000 / 60_000
    val second = dayMillis % 60_000 / 1000
    // civil-from-days（Howard Hinnant 演算法）
    val z = days + 719_468
    val era = floorDiv(z, 146_097)
    val doe = z - era * 146_097
    val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
    val y = yoe + era * 400
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = if (mp < 10) mp + 3 else mp - 9
    val year = if (month <= 2) y + 1 else y
    fun p(v: Long, w: Int = 2) = v.toString().padStart(w, '0')
    return "${p(year, 4)}-${p(month)}-${p(day)}T${p(hour)}:${p(minute)}:${p(second)}+08:00"
}

private fun floorDiv(a: Long, b: Long): Long {
    val q = a / b
    return if (a % b != 0L && (a < 0) != (b < 0)) q - 1 else q
}
