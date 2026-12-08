package com.temporis.mobile.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.temporis.mobile.R

/**
 * 暖阳圆体（Sunny Rounded CN）：Regular 400 用于正文/说明，Bold 700 用于标题/数字/按钮。
 * 字体基于 Resource Han Rounded CN，SIL OFL 1.1，授权文件见 temporis-native/fonts/SunnyRoundedCN/。
 */
val SunnyRoundedFontFamily = FontFamily(
    Font(R.font.sunny_rounded_cn_regular, FontWeight.Normal),
    Font(R.font.sunny_rounded_cn_bold, FontWeight.Bold),
)

private fun TextStyle.sunny(weight: FontWeight) = copy(
    fontFamily = SunnyRoundedFontFamily,
    fontWeight = weight,
)

/** 全局排版：不逐页改 Text，MaterialTheme 的 LocalTextStyle 统一带上字体。 */
val SunnyRoundedTypography = Typography().let { base ->
    base.copy(
        displayLarge = base.displayLarge.sunny(FontWeight.Bold),
        displayMedium = base.displayMedium.sunny(FontWeight.Bold),
        displaySmall = base.displaySmall.sunny(FontWeight.Bold),
        headlineLarge = base.headlineLarge.sunny(FontWeight.Bold),
        headlineMedium = base.headlineMedium.sunny(FontWeight.Bold),
        headlineSmall = base.headlineSmall.sunny(FontWeight.Bold),
        titleLarge = base.titleLarge.sunny(FontWeight.Bold),
        titleMedium = base.titleMedium.sunny(FontWeight.Bold),
        titleSmall = base.titleSmall.sunny(FontWeight.Bold),
        bodyLarge = base.bodyLarge.sunny(FontWeight.Normal),
        bodyMedium = base.bodyMedium.sunny(FontWeight.Normal),
        bodySmall = base.bodySmall.sunny(FontWeight.Normal),
        labelLarge = base.labelLarge.sunny(FontWeight.Bold),
        labelMedium = base.labelMedium.sunny(FontWeight.Bold),
        labelSmall = base.labelSmall.sunny(FontWeight.Bold),
    )
}
