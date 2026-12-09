package com.temporis.tv

import android.app.Application
import com.temporis.tv.data.Prefs
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache

class TemporisApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        // debug 包在模拟器里连本机后端；release 行为不变（仍连 CT107）
        if (BuildConfig.DEBUG) Prefs.serverUrl = "http://10.0.2.2:8899"
    }

    /* 封面全部是 HTTP 图片（/api/thumb、/api/books/cover），统一 Coil 配置：
       内存缓存加大 + 磁盘缓存，电视重启后封面不再重拉。 */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .crossfade(180)
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("covers"))
                    .maxSizeBytes(256L * 1024 * 1024)
                    .build()
            }
            .build()
}
