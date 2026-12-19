package com.gydlab.gydfile.data

import android.content.Context
import com.gydlab.gydfile.core.analyze.UsagePoint
import com.gydlab.gydfile.core.transfer.Conflict
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class SortBy { NAME, DATE, SIZE, TYPE }

class Settings(context: Context) {
    private val p = context.getSharedPreferences("gydfile", Context.MODE_PRIVATE)

    private val _showHidden = MutableStateFlow(p.getBoolean("hidden", false))
    val showHidden: StateFlow<Boolean> = _showHidden
    fun setShowHidden(v: Boolean) { p.edit().putBoolean("hidden", v).apply(); _showHidden.value = v }

    private val _sortBy = MutableStateFlow(runCatching { SortBy.valueOf(p.getString("sort", "NAME")!!) }.getOrDefault(SortBy.NAME))
    val sortBy: StateFlow<SortBy> = _sortBy
    fun setSortBy(v: SortBy) { p.edit().putString("sort", v.name).apply(); _sortBy.value = v }

    var verifyCopies: Boolean
        get() = p.getBoolean("verify", true)
        set(v) = p.edit().putBoolean("verify", v).apply()

    var conflict: Conflict
        get() = runCatching { Conflict.valueOf(p.getString("conflict", "KEEP_BOTH")!!) }.getOrDefault(Conflict.KEEP_BOTH)
        set(v) = p.edit().putString("conflict", v.name).apply()

    var sorterOn: Boolean
        get() = p.getBoolean("sorter", true)
        set(v) = p.edit().putBoolean("sorter", v).apply()

    /** The slow background check that keeps Insights, duplicates and photo tools ready. */
    var backgroundChecks: Boolean
        get() = p.getBoolean("bgchecks", true)
        set(v) = p.edit().putBoolean("bgchecks", v).apply()

    /** File types the person asked not to flag with "No app". */
    var quietTypes: Set<String>
        get() = p.getStringSet("quiet", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("quiet", v).apply()

    /** Files already offered to the Download sorter, so each is asked about once. */
    var askedDownloads: Set<String>
        get() = p.getStringSet("asked", emptySet()) ?: emptySet()
        set(v) = p.edit().putStringSet("asked", v.toList().takeLast(500).toSet()).apply()

    /** Daily used-space readings for the forecast, oldest first. */
    fun usage(): List<UsagePoint> = (p.getString("usage", "") ?: "").split(';').mapNotNull {
        val (t, u) = it.split(',').takeIf { x -> x.size == 2 } ?: return@mapNotNull null
        UsagePoint(t.toLongOrNull() ?: return@mapNotNull null, u.toLongOrNull() ?: return@mapNotNull null)
    }

    fun recordUsage(used: Long, now: Long = System.currentTimeMillis()) {
        val list = usage().toMutableList()
        if (list.isNotEmpty() && now - list.last().time < 12 * 3_600_000L) list[list.size - 1] = UsagePoint(list.last().time, used)
        else list += UsagePoint(now, used)
        p.edit().putString("usage", list.takeLast(120).joinToString(";") { "${it.time},${it.usedBytes}" }).apply()
    }
}
