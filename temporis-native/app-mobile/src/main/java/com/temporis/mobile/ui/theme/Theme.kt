package com.temporis.mobile.ui.theme

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.temporis.mobile.R

/**
 * 手机端皮肤系统：六套皮肤包（storybook / paper / forest / night / ocean / cocoa），
 * 结构不动、只换 token 与素材槽位。当前皮肤存在 SharedPreferences，重启后延续。
 * cocoa「可可糖彩」为手机端专属新装默认皮肤；TV 端与后台仍是五套。
 *
 * 旧的 token 名（Violet / Amber / Paper / DemoC.* 等）全部保留，改为 composable getter，
 * 切换皮肤时引用处自动重组，页面代码不需要逐处改。
 */
/** 任务卡四色语义（桃=复习 / 金=视频 / 蓝=听力 / 粉=绘本）随皮肤换色。 */
data class TaskTone(
    val from: Color,
    val to: Color,
    val ink: Color,
    val accent: Color,
    val bubble: Color,
)

data class TaskTones(
    val review: TaskTone,
    val video: TaskTone,
    val audio: TaskTone,
    val book: TaskTone,
)

data class SkinPalette(
    val id: String,
    val zh: String,
    val desc: String,
    val isLight: Boolean,
    // 画布与面板
    val bg0: Color,
    val bg1: Color,
    val bg2: Color,
    val bg3: Color,
    val panel: Color,
    val panel2: Color,
    val cream: Color,
    val cream2: Color,
    val peach: Color,
    // 文字：深底用 txt 系，奶油卡用 ink 系
    val txt: Color,
    val txt2: Color,
    val txt3: Color,
    val ink: Color,
    val ink2: Color,
    val white: Color,
    val sub: Color,
    val dim: Color,
    val foot: Color,
    // 主色
    val orange: Color,
    val orangeHi: Color,
    val coral: Color,
    val coral2: Color,
    val gold: Color,
    val sage: Color,
    val sky: Color,
    val rose: Color,
    val line: Color,
    // 渐变（卡片 / streak 卡）
    val panelA: Color,
    val panelB: Color,
    val streakA: Color,
    val streakB: Color,
    // dock
    val dockBg: Color,
    val dockInk: Color,
    // 任务卡四色（桃/金/蓝/粉），每套皮肤自带一套明度适配
    val taskTones: TaskTones,
    // 素材槽位：壁纸 / 主视觉 / 太阳（月亮）
    val wallpaperRes: Int,
    val foxRes: Int,
    val sunRes: Int,
    val readFoxRes: Int,
    val scrimTop: Float,
    val scrimBottom: Float,
)

object Skins {
    const val STORYBOOK = "storybook"
    const val PAPER = "paper"
    const val FOREST = "forest"
    const val NIGHT = "night"
    const val OCEAN = "ocean"
    const val COCOA = "cocoa"

    val ids = listOf(STORYBOOK, PAPER, FOREST, NIGHT, OCEAN, COCOA)
    val names = mapOf(
        STORYBOOK to "黏土故事",
        PAPER to "晨光纸感",
        FOREST to "森林薄荷",
        NIGHT to "星空夜话",
        OCEAN to "深蓝夜鲸",
        COCOA to "可可糖彩",
    )
    val descs = mapOf(
        STORYBOOK to "深棕暖橙 · 黏土插画",
        PAPER to "米白纸感 · 晨光山丘",
        FOREST to "深林薄荷 · 小恐龙陪伴",
        NIGHT to "星月紫夜 · 安静睡前",
        OCEAN to "夜空蓝鲸 · 青绿微光",
        COCOA to "奶油糖彩 · 手机新装默认",
    )
}

private fun C(argb: Long) = Color(argb and 0xFFFFFFFF)

private fun tone(from: Long, to: Long, ink: Long, accent: Long, bubble: Long = 0x8CFFFFFF) =
    TaskTone(C(from), C(to), C(ink), C(accent), C(bubble))

/** 黏土故事：demo 原色，不动。 */
private val tonesStorybook = TaskTones(
    review = tone(0xFFFFDCC0, 0xFFFFB98E, 0xFF4A2513, 0xFFE87A2E),
    video  = tone(0xFFEFE3AE, 0xFFD8C583, 0xFF4A2513, 0xFFC98A18),
    audio  = tone(0xFFCFE9F3, 0xFF9FD2E4, 0xFF4A2513, 0xFF439FC4),
    book   = tone(0xFFFFC9CB, 0xFFF79EA1, 0xFF4A2513, 0xFFE55A6A),
)

/** 晨光纸感：降饱和的暖纸色 + 深棕字。 */
private val tonesPaper = TaskTones(
    review = tone(0xFFFFE8D6, 0xFFFFC9A5, 0xFF3A2415, 0xFFB45620),
    video  = tone(0xFFFFF0CD, 0xFFEBD79F, 0xFF3A2415, 0xFF96690F),
    audio  = tone(0xFFDDEEF3, 0xFFB3D9E6, 0xFF3A2415, 0xFF2F7F9E),
    book   = tone(0xFFFBDEDE, 0xFFF2BDBE, 0xFF3A2415, 0xFFAF4B54),
)

/** 森林薄荷：深绿系卡 + 浅字，四类只留色相线索（砖棕/橄榄/湖蓝/紫）。 */
private val tonesForest = TaskTones(
    review = tone(0xFF3E3225, 0xFF5B4632, 0xFFEAF3E7, 0xFFFFB98E, 0x33FFFFFF),
    video  = tone(0xFF303C22, 0xFF4C5C32, 0xFFEAF3E7, 0xFFD8C583, 0x33FFFFFF),
    audio  = tone(0xFF1F3E3B, 0xFF32615B, 0xFFEAF3E7, 0xFF9FD2E4, 0x33FFFFFF),
    book   = tone(0xFF352C3C, 0xFF504059, 0xFFEAF3E7, 0xFFF5A8D0, 0x33FFFFFF),
)

/** 星空夜话：深色卡 + 浅字，四色只留色相线索（桃/金/蓝/粉）。 */
private val tonesNight = TaskTones(
    review = tone(0xFF5A3230, 0xFF8A4A3E, 0xFFF3EEFC, 0xFFFFB08C, 0x33FFFFFF),
    video  = tone(0xFF4A3D2C, 0xFF6D5736, 0xFFF3EEFC, 0xFFFFD86B, 0x33FFFFFF),
    audio  = tone(0xFF253E52, 0xFF38627B, 0xFFF3EEFC, 0xFF8AD8F5, 0x33FFFFFF),
    book   = tone(0xFF492B47, 0xFF6B3F63, 0xFFF3EEFC, 0xFFF5A8D0, 0x33FFFFFF),
)

/** 深蓝夜鲸：深蓝紫渐变卡 + 浅字，左侧圆钮按类别发柔光（紫/蓝/青/粉）。 */
private val tonesOcean = TaskTones(
    review = tone(0xFF252149, 0xFF463465, 0xFFEDF4FF, 0xFFB38BFF, 0x33FFFFFF),
    video  = tone(0xFF1B2B50, 0xFF35578C, 0xFFEDF4FF, 0xFF7FB7FF, 0x33FFFFFF),
    audio  = tone(0xFF12353D, 0xFF1C6668, 0xFFEDF4FF, 0xFF4FE3D0, 0x33FFFFFF),
    book   = tone(0xFF352345, 0xFF613660, 0xFFEDF4FF, 0xFFF5A8D0, 0x33FFFFFF),
)

/** 可可糖彩：高饱和橙/金/紫/粉糖彩渐变 + 白字，序号钮白底描边。 */
private val tonesCocoa = TaskTones(
    review = tone(0xFFFF9A7A, 0xFFFF7A59, 0xFFFFFFFF, 0xFFFF7A59),
    video  = tone(0xFFFFC069, 0xFFFF8A4C, 0xFFFFFFFF, 0xFFFF9A4C),
    audio  = tone(0xFF847CDB, 0xFF6B63C9, 0xFFFFFFFF, 0xFF6B63C9),
    book   = tone(0xFFE483B9, 0xFFCE5B99, 0xFFFFFFFF, 0xFFD96AA5),
)

private val palettes: Map<String, SkinPalette> = mapOf(
    Skins.STORYBOOK to SkinPalette(
        id = Skins.STORYBOOK, zh = "黏土故事", desc = Skins.descs[Skins.STORYBOOK]!!, isLight = false,
        bg0 = C(0xFF3B2114), bg1 = C(0xFF4A2A18), bg2 = C(0xFF5A3620), bg3 = C(0xFF6B4026),
        panel = C(0xFF4E2C18), panel2 = C(0xFF5C3620),
        cream = C(0xFFFFF3E0), cream2 = C(0xFFFFE6C9), peach = C(0xFFFFD9BF),
        txt = C(0xFFFFF6E6), txt2 = C(0xFFF3D9B8), txt3 = C(0xFFC9A17A),
        ink = C(0xFF4A2513), ink2 = C(0xFFA5825C),
        white = C(0xFFFFFBF2), sub = C(0xFFE7C9A3), dim = C(0xFFC9A17A), foot = C(0xFFC08A5E),
        orange = C(0xFFF2921F), orangeHi = C(0xFFFFB35C), coral = C(0xFFF2685A), coral2 = C(0xFFFF8C74),
        gold = C(0xFFF7C948), sage = C(0xFF7FA86A), sky = C(0xFF6FBFDF), rose = C(0xFFEF6E7E),
        line = C(0x14FFE1BE),
        panelA = C(0xFF683C1E), panelB = C(0xFF3C2010), streakA = C(0xFF78421E), streakB = C(0xFF4A2612),
        dockBg = C(0xF22A1709), dockInk = C(0xFFB08A66),
        taskTones = tonesStorybook,
        wallpaperRes = R.drawable.skin_wallpaper_storybook_m,
        foxRes = R.drawable.fox, sunRes = R.drawable.sun,
        readFoxRes = R.drawable.fox_read,
        scrimTop = 0.88f, scrimBottom = 0.90f,
    ),
    Skins.PAPER to SkinPalette(
        id = Skins.PAPER, zh = "晨光纸感", desc = Skins.descs[Skins.PAPER]!!, isLight = true,
        bg0 = C(0xFFF4EAD8), bg1 = C(0xFFFBF3E5), bg2 = C(0xFFF1E7D6), bg3 = C(0xFFE8DCCA),
        panel = C(0xFFFFFFFF), panel2 = C(0xFFF7EFE1),
        cream = C(0xFFFFFBF2), cream2 = C(0xFFF3E4C9), peach = C(0xFFFFE0C8),
        txt = C(0xFF3A2415), txt2 = C(0xFF7A5B3C), txt3 = C(0xFF9C7A57),
        ink = C(0xFF3A2415), ink2 = C(0xFF8A6B4C),
        white = C(0xFF3A2415), sub = C(0xFF7A5B3C), dim = C(0xFF9C7A57), foot = C(0xFFB08A66),
        orange = C(0xFFD9761A), orangeHi = C(0xFFE89040), coral = C(0xFFC9614F), coral2 = C(0xFFE07B63),
        gold = C(0xFFC9961F), sage = C(0xFF5E8452), sky = C(0xFF439FC4), rose = C(0xFFD9453C),
        line = C(0x1A3A2415),
        panelA = C(0xFFFFFFFF), panelB = C(0xFFF2E7D6), streakA = C(0xFFFFEFD8), streakB = C(0xFFE8D5BB),
        dockBg = C(0xF2FFFBF2), dockInk = C(0xFF7A5B3C),
        taskTones = tonesPaper,
        wallpaperRes = R.drawable.skin_wallpaper_paper_m,
        foxRes = R.drawable.fox, sunRes = R.drawable.skin_sun_paper,
        readFoxRes = R.drawable.fox_read,
        scrimTop = 0.90f, scrimBottom = 0.94f,
    ),
    Skins.FOREST to SkinPalette(
        id = Skins.FOREST, zh = "森林薄荷", desc = Skins.descs[Skins.FOREST]!!, isLight = false,
        bg0 = C(0xFF0B211C), bg1 = C(0xFF0E2A24), bg2 = C(0xFF16382F), bg3 = C(0xFF1C463B),
        panel = C(0xFF16382F), panel2 = C(0xFF1C463B),
        cream = C(0xFFF0FFF8), cream2 = C(0xFFDCF5E9), peach = C(0xFFCFF0E0),
        txt = C(0xFFF1FBF6), txt2 = C(0xFFC2E2D6), txt3 = C(0xFF93BDAC),
        ink = C(0xFF14322A), ink2 = C(0xFF5F8477),
        white = C(0xFFF7FFFB), sub = C(0xFFB7DBCB), dim = C(0xFF93BDAC), foot = C(0xFF6F9C8B),
        orange = C(0xFF3FD9B4), orangeHi = C(0xFF6BE7CC), coral = C(0xFFF2786B), coral2 = C(0xFFFF9587),
        gold = C(0xFFF2C14E), sage = C(0xFF9CCB7A), sky = C(0xFF6FB3D9), rose = C(0xFFE56B97),
        line = C(0x29A7EED6),
        panelA = C(0xFF1D4A3D), panelB = C(0xFF0C2620), streakA = C(0xFF235648), streakB = C(0xFF12332B),
        dockBg = C(0xF20A1D19), dockInk = C(0xFF7FA99A),
        taskTones = tonesForest,
        wallpaperRes = R.drawable.skin_wallpaper_forest_m,
        foxRes = R.drawable.skin_fox_forest, sunRes = R.drawable.skin_sun_forest,
        readFoxRes = R.drawable.skin_fox_forest,
        scrimTop = 0.86f, scrimBottom = 0.90f,
    ),
    Skins.NIGHT to SkinPalette(
        id = Skins.NIGHT, zh = "星空夜话", desc = Skins.descs[Skins.NIGHT]!!, isLight = false,
        bg0 = C(0xFF151026), bg1 = C(0xFF191331), bg2 = C(0xFF221A3C), bg3 = C(0xFF2A204C),
        panel = C(0xFF221A3C), panel2 = C(0xFF2A204C),
        cream = C(0xFFF6F1FF), cream2 = C(0xFFE5DCF9), peach = C(0xFFDCD2F5),
        txt = C(0xFFF3EEFC), txt2 = C(0xFFC9BDE6), txt3 = C(0xFF9888C4),
        ink = C(0xFF2A204C), ink2 = C(0xFF6C5D92),
        white = C(0xFFF3EEFC), sub = C(0xFFC2B4E0), dim = C(0xFF9888C4), foot = C(0xFF71609A),
        orange = C(0xFFA78BFA), orangeHi = C(0xFFC2ADFF), coral = C(0xFFE56B97), coral2 = C(0xFFF08BAD),
        gold = C(0xFFFFD86B), sage = C(0xFF5FE6B8), sky = C(0xFF6FB3D9), rose = C(0xFFE56B97),
        line = C(0x29C2ADFF),
        panelA = C(0xFF2C2150), panelB = C(0xFF120D22), streakA = C(0xFF342959), streakB = C(0xFF1A1338),
        dockBg = C(0xF2100B1F), dockInk = C(0xFF8B7BB5),
        taskTones = tonesNight,
        wallpaperRes = R.drawable.skin_wallpaper_night_m,
        foxRes = R.drawable.skin_fox_night, sunRes = R.drawable.skin_sun_night,
        readFoxRes = R.drawable.skin_fox_night,
        scrimTop = 0.88f, scrimBottom = 0.92f,
    ),
    Skins.OCEAN to SkinPalette(
        id = Skins.OCEAN, zh = "深蓝夜鲸", desc = Skins.descs[Skins.OCEAN]!!, isLight = false,
        bg0 = C(0xFF0A1024), bg1 = C(0xFF0E1934), bg2 = C(0xFF162248), bg3 = C(0xFF1E2C5C),
        panel = C(0xFF1A2145), panel2 = C(0xFF242C5A),
        cream = C(0xFFF0F6FF), cream2 = C(0xFFDCE9FF), peach = C(0xFFC8DCFF),
        txt = C(0xFFEDF4FF), txt2 = C(0xFFB8C9E8), txt3 = C(0xFF8AA0C8),
        ink = C(0xFF0A1024), ink2 = C(0xFF5E76A8),
        white = C(0xFFFFFFFF), sub = C(0xFFB8C9E8), dim = C(0xFF8AA0C8), foot = C(0xFF6E86B0),
        orange = C(0xFF2FD4C4), orangeHi = C(0xFF6FE7D6), coral = C(0xFFF2789F), coral2 = C(0xFFFF9DBA),
        gold = C(0xFFFFC248), sage = C(0xFF4FE3D0), sky = C(0xFF6FB3D9), rose = C(0xFFF2789F),
        line = C(0x2A8CE8FF),
        panelA = C(0xFF202A55), panelB = C(0xFF0E1630), streakA = C(0xFFB84C3C), streakB = C(0xFF4B3D95),
        dockBg = C(0xF20C1430), dockInk = C(0xFF7E93C4),
        taskTones = tonesOcean,
        wallpaperRes = R.drawable.skin_wallpaper_ocean_m,
        foxRes = R.drawable.skin_whale_ocean, sunRes = R.drawable.skin_moon_ocean,
        readFoxRes = R.drawable.skin_whale_read_ocean,
        scrimTop = 0.78f, scrimBottom = 0.82f,
    ),
    Skins.COCOA to SkinPalette(
        id = Skins.COCOA, zh = "可可糖彩", desc = Skins.descs[Skins.COCOA]!!, isLight = true,
        bg0 = C(0xFFFBF3EE), bg1 = C(0xFFFFF8F2), bg2 = C(0xFFF7E9DE), bg3 = C(0xFFF1E2D7),
        panel = C(0xFFFFFFFF), panel2 = C(0xFFFFF8F2),
        cream = C(0xFFFFFFFF), cream2 = C(0xFFFBF0E8), peach = C(0xFFFFE6D5),
        txt = C(0xFF2E2420), txt2 = C(0xFF8C7B72), txt3 = C(0xFFB5A39A),
        ink = C(0xFF2E2420), ink2 = C(0xFF8C7B72),
        // 浅底皮肤里 White token 是可读前景色（同 paper），不是纯白
        white = C(0xFF2E2420), sub = C(0xFF8C7B72), dim = C(0xFFB5A39A), foot = C(0xFFC0A99C),
        orange = C(0xFFFF7A59), orangeHi = C(0xFFFF9A7A), coral = C(0xFFD96AA5), coral2 = C(0xFFE483B9),
        gold = C(0xFFFFB35C), sage = C(0xFF6B63C9), sky = C(0xFF6B63C9), rose = C(0xFFD96AA5),
        line = C(0x18FFF7F2),
        panelA = C(0xFFFFFFFF), panelB = C(0xFFF7E9DE),
        streakA = C(0xFFFF9A7A), streakB = C(0xFFF58D88),
        dockBg = C(0xF2FFFFFF), dockInk = C(0xFF8C7B72),
        taskTones = tonesCocoa,
        wallpaperRes = R.drawable.skin_wallpaper_cocoa_m,
        foxRes = R.drawable.skin_t_cocoa, sunRes = R.drawable.skin_sun_cocoa,
        readFoxRes = R.drawable.skin_t_read_cocoa,
        scrimTop = 0.86f, scrimBottom = 0.90f,
    ),
)

/** 全局当前皮肤：改这里 + 写 SP，整棵 UI 树重组即时换肤。 */
object CurrentSkin {
    private const val SP_NAME = "temporis_mobile"
    private const val KEY_SKIN = "skin_id"

    // 新装默认「可可糖彩」；init 时若已有保存偏好则以旧值为准，老用户不被强制换肤。
    private val _id = mutableStateOf(Skins.COCOA)
    private var sp: android.content.SharedPreferences? = null

    val id: String get() = _id.value
    val palette: SkinPalette get() = palettes[_id.value] ?: palettes[Skins.STORYBOOK]!!

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
        sp?.getString(KEY_SKIN, null)?.let { saved ->
            if (saved in Skins.ids) _id.value = saved
        }
    }

    fun set(id: String) {
        if (id !in Skins.ids) return
        _id.value = id
        sp?.edit()?.putString(KEY_SKIN, id)?.apply()
    }

    /** 顺序切到下一套（头像长按等旧入口用）。 */
    fun next(): String {
        val i = Skins.ids.indexOf(_id.value)
        val next = Skins.ids[(i + 1) % Skins.ids.size]
        set(next)
        return next
    }
}

val skin: SkinPalette get() = CurrentSkin.palette

/** 取任意皮肤的调色板（「我的」页做色卡预览用）。 */
fun paletteOf(id: String): SkinPalette = palettes[id] ?: palettes[Skins.STORYBOOK]!!

/** 任务类型 → 当前皮肤下的卡片配色：1=视频(金) / 2=听力(蓝) / 3=绘本(粉) / 其余=复习(桃)。 */
@Composable
fun taskTone(type: Int): TaskTone = when (type) {
    1 -> skin.taskTones.video
    2 -> skin.taskTones.audio
    3 -> skin.taskTones.book
    else -> skin.taskTones.review
}

/* ---------- 旧主题开关 API：映射到皮肤（保持调用处不改） ---------- */
fun isDarkTheme(): Boolean = !skin.isLight
fun setDarkTheme(dark: Boolean) = CurrentSkin.set(if (dark) Skins.STORYBOOK else Skins.PAPER)

/* ---------- 旧 token：名字保留，值改为当前皮肤 ---------- */
val Violet: Color @Composable get() = skin.orange
val VioletSoft: Color @Composable get() = skin.bg2
val Amber: Color @Composable get() = skin.gold
val Green: Color @Composable get() = skin.sage
val Blue: Color @Composable get() = skin.sky
val Rose: Color @Composable get() = skin.rose
val Paper: Color @Composable get() = skin.bg0
val CardBg: Color @Composable get() = skin.panel
val CardBg2: Color @Composable get() = skin.panel2
val Ink: Color @Composable get() = skin.txt
val Ink2: Color @Composable get() = skin.txt2
val Line: Color @Composable get() = skin.line
val Cream: Color @Composable get() = skin.cream
val Cream2: Color @Composable get() = skin.cream2
val InkOnCream: Color @Composable get() = skin.ink
val Ink2OnCream: Color @Composable get() = skin.ink2
val Txt3: Color @Composable get() = skin.txt3
val OrangeHi: Color @Composable get() = skin.orangeHi
val Coral: Color @Composable get() = skin.coral
val BgHills: Color @Composable get() = skin.bg1
val DockBg: Color @Composable get() = skin.dockBg
val DockInk: Color @Composable get() = skin.dockInk

/* ---------- 渐变 ---------- */
val VioletPinkGradient: Brush @Composable get() =
    Brush.horizontalGradient(listOf(skin.orange, skin.gold))
val AmberVioletGradient: Brush @Composable get() =
    Brush.horizontalGradient(listOf(skin.gold, skin.orange))
val AmberOrangeGradient: Brush @Composable get() =
    Brush.horizontalGradient(listOf(skin.orangeHi, skin.orange))
val WarmProgressGradient: Brush @Composable get() =
    Brush.horizontalGradient(0f to skin.gold, 0.45f to skin.orangeHi, 1f to skin.orange)
val GoldOrangeGradient: Brush @Composable get() =
    Brush.horizontalGradient(listOf(skin.orange, skin.orangeHi))

/* ---------- Material colorScheme ---------- */
@Composable
private fun colorScheme() = if (skin.isLight) {
    lightColorScheme(
        primary = skin.orange, onPrimary = Color.White, secondary = skin.gold,
        background = skin.bg1, onBackground = skin.txt, surface = skin.panel,
        onSurface = skin.ink, surfaceVariant = skin.panel2, onSurfaceVariant = skin.ink2,
        outline = skin.line, error = skin.rose,
    )
} else {
    darkColorScheme(
        primary = skin.orange, onPrimary = skin.cream, secondary = skin.gold,
        background = skin.bg0, onBackground = skin.txt, surface = skin.panel,
        onSurface = skin.txt, surfaceVariant = skin.panel2, onSurfaceVariant = skin.txt2,
        outline = skin.line, error = skin.rose,
    )
}

@Composable
fun MobileTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = colorScheme(),
        typography = SunnyRoundedTypography,
        content = content,
    )
}

/**
 * 背景：皮肤壁纸（竖版）+ 顶部/底部按皮肤底色遮罩。
 * 深色皮肤壁纸只在中段若隐若现；浅色皮肤用米白遮罩压成晨光纸感。
 */
@Composable
fun NightSkyBackground(modifier: Modifier = Modifier) {
    val p = skin
    Box(modifier) {
        Image(
            painter = painterResource(p.wallpaperRes),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        Box(
            Modifier.fillMaxSize().drawBehind {
                val c = p.bg0
                drawRect(
                    Brush.verticalGradient(
                        0f to c.copy(alpha = p.scrimTop),
                        0.30f to c.copy(alpha = p.scrimTop * 0.38f),
                        0.58f to c.copy(alpha = p.scrimTop * 0.18f),
                        1f to c.copy(alpha = p.scrimBottom),
                    )
                )
            },
        )
    }
}
