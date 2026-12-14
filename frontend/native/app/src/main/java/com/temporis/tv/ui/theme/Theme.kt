package com.temporis.tv.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import com.temporis.tv.data.Prefs
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 皮肤调色板：与 Web 皮肤包（skin.css 的 token）一一对应。
 * 页面沿用旧 token 名（Bg/Violet/... 改成 composable getter），不逐处改引用。
 */
data class SkinPalette(
    val id: String,
    val zh: String,
    // 画布
    val bg: Color,
    val bgDeep: Color,          // 背景遮罩底部色
    val railBg: Color,          // 左侧导航栏底色
    val cardBg: Color,
    val panel2: Color,
    val panel3: Color,
    val cardBorder: Color,
    // 主色（Violet=主色橙/薄荷/紫；OrangeHi=主色亮端；主色暗端）
    val violet: Color,
    val violetDeep: Color,
    val orangeHi: Color,
    val amber: Color,
    val blue: Color,
    val green: Color,
    val rose: Color,
    // 文字
    val textPrimary: Color,
    val textSecondary: Color,
    val txt3: Color,
    val txt4: Color,
    val ink: Color,
    // 焦点环
    val focus: Color,
    // 主按钮渐变两端（补足旧代码硬编码的暖橙 #FFC173/#E8871A）
    val ctaHi: Color,
    val ctaLo: Color,
    // 素材槽位
    val wallpaperRes: Int,      // 横版壁纸
    val foxRes: Int,            // 主视觉角色（今日页兔兔位）
    val sunRes: Int,            // 太阳/月亮
)

/** 六套皮肤，id 与 Web/Mobile skin.js 保持一致 */
object Skins {
    const val STORYBOOK = "storybook"
    const val PAPER = "paper"
    const val FOREST = "forest"
    const val NIGHT = "night"
    const val OCEAN = "ocean"
    const val COCOA = "cocoa"

    val ids = listOf(COCOA, STORYBOOK, PAPER, FOREST, NIGHT, OCEAN)
    val names = mapOf(
        STORYBOOK to "黏土故事",
        PAPER to "晨光纸感",
        FOREST to "森林薄荷",
        NIGHT to "星空夜话",
        OCEAN to "深蓝夜鲸",
        COCOA to "可可糖彩",
    )
}

/** 由各皮肤模块提供的资源 id 延迟注入，避免 theme 层直接依赖 R（循环依赖）。 */
private var skinResources: SkinResources? = null
internal fun provideSkinResources(res: SkinResources) { skinResources = res }

data class SkinResources(
    val storybookWallpaper: Int,
    val storybookFox: Int,
    val storybookSun: Int,
    val paperWallpaper: Int,
    val paperFox: Int,
    val paperSun: Int,
    val forestWallpaper: Int,
    val forestFox: Int,
    val forestSun: Int,
    val nightWallpaper: Int,
    val nightFox: Int,
    val nightSun: Int,
    val oceanWallpaper: Int,
    val oceanFox: Int,
    val oceanSun: Int,
    val cocoaWallpaper: Int,
    val cocoaFox: Int,
    val cocoaSun: Int,
)

private fun C(argb: Long) = Color(argb and 0xFFFFFFFF)

/** 六套调色板：storybook 保持现有观感，其余按各皮肤 skin.css token 映射。 */
fun palettes(): Map<String, SkinPalette> {
    val r = skinResources ?: error("SkinResources not provided")
    return mapOf(
        Skins.STORYBOOK to SkinPalette(
            id = Skins.STORYBOOK, zh = Skins.names[Skins.STORYBOOK]!!,
            bg = C(0xFF1A1009), bgDeep = C(0xFF1A1009), railBg = C(0xB826150C),
            cardBg = C(0xFF4E2C18), panel2 = C(0xFF5C3620), panel3 = C(0xFF6B4026),
            cardBorder = C(0x29FFE7C8),
            violet = C(0xFFF2921F), violetDeep = C(0xFFE8791A), orangeHi = C(0xFFFFB35C),
            amber = C(0xFFF7C948), blue = C(0xFF6FBFDF), green = C(0xFF7FA86A), rose = C(0xFFF2685A),
            textPrimary = C(0xFFFFF6E6), textSecondary = C(0xFFF3D9B8),
            txt3 = C(0xFFC9A17A), txt4 = C(0xFF9C7A57), ink = C(0xFF1F1410),
            focus = C(0xFFFFAB5E), ctaHi = C(0xFFFFC173), ctaLo = C(0xFFE8871A),
            wallpaperRes = r.storybookWallpaper, foxRes = r.storybookFox, sunRes = r.storybookSun,
        ),
        Skins.PAPER to SkinPalette(
            id = Skins.PAPER, zh = Skins.names[Skins.PAPER]!!,
            bg = C(0xFFF4EDE2), bgDeep = C(0xFFEDE2D1), railBg = C(0xE8D8C4B0),
            cardBg = C(0xFFFFFFFF), panel2 = C(0xFFFBF6EE), panel3 = C(0xFFF3E9DA),
            cardBorder = C(0x1A3A2A1E),
            violet = C(0xFFE8A65B), violetDeep = C(0xFFC9873C), orangeHi = C(0xFFF5C083),
            amber = C(0xFFE5B84B), blue = C(0xFF6E9BB5), green = C(0xFF4F7A63), rose = C(0xFFC9614F),
            textPrimary = C(0xFF3A2A1E), textSecondary = C(0xFF5E4C3B),
            txt3 = C(0xFF7A6754), txt4 = C(0xFF95826C), ink = C(0xFF2E2118),
            focus = C(0xFFC9873C), ctaHi = C(0xFFF5C083), ctaLo = C(0xFFE8A65B),
            wallpaperRes = r.paperWallpaper, foxRes = r.paperFox, sunRes = r.paperSun,
        ),
        Skins.FOREST to SkinPalette(
            id = Skins.FOREST, zh = Skins.names[Skins.FOREST]!!,
            bg = C(0xFF0B211C), bgDeep = C(0xFF081713), railBg = C(0xD80B211C),
            cardBg = C(0xFF16382F), panel2 = C(0xFF1C463B), panel3 = C(0xFF235648),
            cardBorder = C(0x29A7EED6),
            violet = C(0xFF3FD9B4), violetDeep = C(0xFF23B393), orangeHi = C(0xFF6BE7CC),
            amber = C(0xFFF2C14E), blue = C(0xFF6FB3D9), green = C(0xFF9CCB7A), rose = C(0xFFF2786B),
            textPrimary = C(0xFFF1FBF6), textSecondary = C(0xFFC2E2D6),
            txt3 = C(0xFF93BDAC), txt4 = C(0xFF6F9C8B), ink = C(0xFF14322A),
            focus = C(0xFF6BE7CC), ctaHi = C(0xFF7CEDD3), ctaLo = C(0xFF35D6B0),
            wallpaperRes = r.forestWallpaper, foxRes = r.forestFox, sunRes = r.forestSun,
        ),
        Skins.NIGHT to SkinPalette(
            id = Skins.NIGHT, zh = Skins.names[Skins.NIGHT]!!,
            bg = C(0xFF151026), bgDeep = C(0xFF0D0919), railBg = C(0xD8151026),
            cardBg = C(0xFF221A3C), panel2 = C(0xFF2A204C), panel3 = C(0xFF342959),
            cardBorder = C(0x29C2ADFF),
            violet = C(0xFFA78BFA), violetDeep = C(0xFF8266E0), orangeHi = C(0xFFC2ADFF),
            amber = C(0xFFFFD86B), blue = C(0xFF6FB3D9), green = C(0xFF5FE6B8), rose = C(0xFFE56B97),
            textPrimary = C(0xFFF3EEFC), textSecondary = C(0xFFC9BDE6),
            txt3 = C(0xFF9888C4), txt4 = C(0xFF71609A), ink = C(0xFF2A204C),
            focus = C(0xFFC2ADFF), ctaHi = C(0xFFC2ADFF), ctaLo = C(0xFF8B74F2),
            wallpaperRes = r.nightWallpaper, foxRes = r.nightFox, sunRes = r.nightSun,
        ),
        Skins.OCEAN to SkinPalette(
            id = Skins.OCEAN, zh = Skins.names[Skins.OCEAN]!!,
            bg = C(0xFF0A1024), bgDeep = C(0xFF080D1C), railBg = C(0xD80A1024),
            cardBg = C(0xFF1A2145), panel2 = C(0xFF242C5A), panel3 = C(0xFF2E3868),
            cardBorder = C(0x2A8CE8FF),
            violet = C(0xFF2FD4C4), violetDeep = C(0xFF1FB5A8), orangeHi = C(0xFF6FE7D6),
            amber = C(0xFFFFC248), blue = C(0xFF6FB3D9), green = C(0xFF4FE3D0), rose = C(0xFFF2789F),
            textPrimary = C(0xFFEDF4FF), textSecondary = C(0xFFB8C9E8),
            txt3 = C(0xFF8AA0C8), txt4 = C(0xFF6E86B0), ink = C(0xFF0A1024),
            focus = C(0xFF6FE7D6), ctaHi = C(0xFF6FE7D6), ctaLo = C(0xFF2FD4C4),
            wallpaperRes = r.oceanWallpaper, foxRes = r.oceanFox, sunRes = r.oceanSun,
        ),
        Skins.COCOA to SkinPalette(
            id = Skins.COCOA, zh = Skins.names[Skins.COCOA]!!,
            bg = C(0xFFFBF3EE), bgDeep = C(0xFFF7E9DE), railBg = C(0xE8FBF3EE),
            cardBg = C(0xFFFFFFFF), panel2 = C(0xFFFFF8F2), panel3 = C(0xFFF7E9DE),
            cardBorder = C(0x182E2420),
            violet = C(0xFFFF7A59), violetDeep = C(0xFFE86A4A), orangeHi = C(0xFFFF9A7A),
            amber = C(0xFFFFB35C), blue = C(0xFF6B63C9), green = C(0xFF6B63C9), rose = C(0xFFD96AA5),
            textPrimary = C(0xFF2E2420), textSecondary = C(0xFF8C7B72),
            txt3 = C(0xFFB5A39A), txt4 = C(0xFFC0A99C), ink = C(0xFF2E2420),
            focus = C(0xFFFF7A59), ctaHi = C(0xFFFF9A7A), ctaLo = C(0xFFFF7A59),
            wallpaperRes = r.cocoaWallpaper, foxRes = r.cocoaFox, sunRes = r.cocoaSun,
        ),
    )
}

val LocalSkin = staticCompositionLocalOf { Skins.COCOA }

/** 全局当前皮肤状态：切换时改这里并写 Prefs，正棵 UI 树重组即时换肤。 */
object CurrentSkin {
    private val _id = mutableStateOf(Prefs.skinId)
    val id: String get() = _id.value

    fun set(id: String) {
        if (id !in Skins.ids) return
        _id.value = id
        Prefs.skinId = id
    }
}

/** 当前皮肤调色板（composable）。 */
@Composable
fun skin(): SkinPalette = palettes()[LocalSkin.current] ?: palettes()[Skins.COCOA]!!

// ---- 旧 token 名：保留引用，改为 composable getter，切换皮肤即时生效 ----
val Bg: Color @Composable get() = skin().bg
val RailBg: Color @Composable get() = skin().railBg
val CardBg: Color @Composable get() = skin().cardBg
val Panel2: Color @Composable get() = skin().panel2
val Panel3: Color @Composable get() = skin().panel3
val CardBorder: Color @Composable get() = skin().cardBorder

/** 今日词包卡片：加深暖桃底，与手机 / 后台同色系；浅色皮深一档，深色皮仍保留暖调。 */
val WordPackBrush: Brush @Composable get() = Brush.linearGradient(
    listOf(skin().panel3, skin().orangeHi.copy(alpha = 0.32f))
)

/** 橙 = 新学 / 重点，金 = 复习，蓝 = 音频，绿 = 完成，珊瑚 = 绘本/异常 */
val Violet: Color @Composable get() = skin().violet
val VioletDeep: Color @Composable get() = skin().violetDeep
val OrangeHi: Color @Composable get() = skin().orangeHi
val Amber: Color @Composable get() = skin().amber
val Blue: Color @Composable get() = skin().blue
val Green: Color @Composable get() = skin().green
val Rose: Color @Composable get() = skin().rose

val TextPrimary: Color @Composable get() = skin().textPrimary
val TextSecondary: Color @Composable get() = skin().textSecondary
val Txt3: Color @Composable get() = skin().txt3
val Txt4: Color @Composable get() = skin().txt4
val Ink: Color @Composable get() = skin().ink

/** 焦点环专用色，规范 §13.3 */
val FocusOrange: Color @Composable get() = skin().focus
val FocusRing: Dp @Composable get() = d(6)

/** 主按钮/进度渐变两端（替换旧代码硬编码的 #FFC173/#E8871A） */
val CtaHi: Color @Composable get() = skin().ctaHi
val CtaLo: Color @Composable get() = skin().ctaLo

val CardCorner = RoundedCornerShape(12.dp)

/**
 * 设计稿 1920×1080 逻辑画布 → 实际屏幕。
 * 用屏宽 dp 做等比换算：1080p@320dpi 时 56px→28dp，4K@320dpi 时 56px→56dp，
 * 两者物理占比一致；不能写死 dp，否则 4K 上会整体缩小一半。
 */
@Composable
fun d(px: Number): Dp = (LocalConfiguration.current.screenWidthDp * px.toFloat() / 1920f).dp

/** 设计稿字号 px → sp（TemporisTheme 已锁 fontScale=1，sp 与 dp 等价） */
@Composable
fun t(px: Number) = (LocalConfiguration.current.screenWidthDp * px.toFloat() / 1920f).sp

@Composable
fun TemporisTheme(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val skinId = CurrentSkin.id
    val p = palettes()[skinId] ?: palettes()[Skins.COCOA]!!
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, fontScale = 1f),
        LocalSkin provides skinId,
    ) {
        MaterialTheme(
            colorScheme = darkColorScheme(
                primary = p.violet,
                background = p.bg,
                surface = p.cardBg,
                onBackground = p.textPrimary,
                onSurface = p.textPrimary,
                secondary = p.amber,
            ),
            typography = SunnyRoundedTypography,
            content = content,
        )
    }
}
