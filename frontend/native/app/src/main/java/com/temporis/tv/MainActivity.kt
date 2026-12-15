package com.temporis.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.temporis.tv.auth.AuthGate
import com.temporis.tv.ui.RootNav
import com.temporis.tv.ui.theme.SkinResources
import com.temporis.tv.ui.theme.TemporisTheme
import com.temporis.tv.ui.theme.provideSkinResources

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 皮肤素材映射（壁纸 + 主视觉 + 太阳槽），theme 层通过 id 取用。
        provideSkinResources(
            SkinResources(
                storybookWallpaper = R.drawable.skin_wallpaper_storybook,
                storybookFox = R.drawable.bunny,
                storybookSun = R.drawable.sun,
                paperWallpaper = R.drawable.skin_wallpaper_paper,
                paperFox = R.drawable.bunny,
                paperSun = R.drawable.skin_sun_paper,
                forestWallpaper = R.drawable.skin_wallpaper_forest,
                forestFox = R.drawable.skin_fox_forest,
                forestSun = R.drawable.skin_sun_forest,
                nightWallpaper = R.drawable.skin_wallpaper_night,
                nightFox = R.drawable.skin_fox_night,
                nightSun = R.drawable.skin_sun_night,
                oceanWallpaper = R.drawable.skin_wallpaper_ocean,
                oceanFox = R.drawable.skin_whale_ocean,
                oceanSun = R.drawable.skin_moon_ocean,
                cocoaWallpaper = R.drawable.skin_wallpaper_cocoa,
                cocoaFox = R.drawable.skin_t_cocoa,
                cocoaSun = R.drawable.skin_sun_cocoa,
            ),
        )
        // TV 全屏：隐藏系统状态栏，顶部状态栏位置由应用自绘（时间置于右上角）
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            // 只隐藏状态栏：隐藏导航栏会触发 Android 的「全屏模式」系统确认弹窗
            hide(WindowInsetsCompat.Type.statusBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent {
            TemporisTheme {
                AuthGate(tv = true) { onLogout -> RootNav(onLogout = onLogout) }
            }
        }
    }
}
