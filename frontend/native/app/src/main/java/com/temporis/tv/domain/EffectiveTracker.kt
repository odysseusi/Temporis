package com.temporis.tv.domain

import android.os.SystemClock

/**
 * 有效时长采集（Spike S-C 判定逻辑移植，与 Web 端 app.js onTimeUpdate 同口径）：
 * 单次进度增量 delta 在 0~2s、墙钟间隔 <3s、未发生 seek、倍速 ≤1.5 才计入有效时长。
 * 视频 ≥90% / 音频 ≥80% 的完成判定仍由后端拍板，端上只负责采集与上报。
 */
class EffectiveTracker(startEffectiveSec: Double = 0.0) {
    private var lastPosSec = -1.0
    private var lastWallMs = -1L
    var totalSec: Double = startEffectiveSec
        private set

    /** 播放器每次进度更新时调用（seeked = 上报间隔内发生过拖动）。返回累计有效秒。 */
    fun onTick(positionSec: Double, playbackRate: Float, seeked: Boolean): Double {
        val now = SystemClock.elapsedRealtime()
        if (lastPosSec < 0 || lastWallMs < 0) {
            lastPosSec = positionSec
            lastWallMs = now
            return totalSec
        }
        val delta = positionSec - lastPosSec
        val wallSec = (now - lastWallMs) / 1000.0
        if (delta > 0 && delta <= 2.0 && wallSec < 3.0 && !seeked && playbackRate <= 1.5f) {
            totalSec += delta
        }
        lastPosSec = positionSec
        lastWallMs = now
        return totalSec
    }

    /** 断点续播时以服务端累计值作为起点。 */
    fun reset(positionSec: Double, effectiveSec: Double) {
        lastPosSec = positionSec
        lastWallMs = SystemClock.elapsedRealtime()
        totalSec = effectiveSec
    }
}
