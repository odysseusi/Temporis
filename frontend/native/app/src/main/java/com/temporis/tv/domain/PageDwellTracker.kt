package com.temporis.tv.domain

import android.os.SystemClock

/**
 * 有效页停留采集：单页停留 ≥3000ms 记一个有效页；
 * page_ms 上报的是「每页累计停留」快照（不是增量），与 Web 端 book.js 同口径。
 */
class PageDwellTracker(
    private val effectiveMinMs: Long = 3000,
    initial: Map<Int, Long> = emptyMap(), // 续读时并入历史累计
) {
    private val dwell = LinkedHashMap<Int, Long>()
    private var currentPages = emptyList<Int>()
    private var currentStart = 0L

    init {
        dwell.putAll(initial)
    }

    /** 单页模式（手机端沿用）。 */
    fun onPage(page: Int) = onPages(listOf(page))

    /** 跨页模式：一屏同时可见多页时，每页都累计同一段停留时间。 */
    fun onPages(pages: List<Int>) {
        flush()
        currentPages = pages.distinct().filter { it > 0 }
        currentStart = SystemClock.elapsedRealtime()
    }

    /** 取当前累计快照（page -> 累计毫秒），并保证当前页已计入。 */
    fun snapshot(): Map<Int, Long> {
        flush()
        return LinkedHashMap(dwell)
    }

    /** 当前有效页数（累计停留 ≥ effectiveMinMs 的页）。 */
    fun effectivePages(): Int = snapshot().count { it.value >= effectiveMinMs }

    /** 并入历史累计（续读恢复），键为页码。 */
    fun merge(historical: Map<Int, Long>) {
        for ((k, v) in historical) {
            if (k > 0) dwell[k] = (dwell[k] ?: 0L) + v
        }
    }

    private fun flush() {
        if (currentPages.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        val delta = now - currentStart
        for (p in currentPages) dwell[p] = (dwell[p] ?: 0L) + delta
        currentStart = now
    }
}
