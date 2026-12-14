/* night 皮肤：色板 / 渐变 / 明暗走本包 skin.css。
   自有素材：紫星冠猫头鹰（主视觉）、弯月、紫条纹猫、眼镜抱书猫头鹰 + 夜空竖/横壁纸；
   其余分类图标 / 徽章 / 单词卡 / 绘本封面暂继承 storybook，后续逐件替换。 */
window.TEMPORIS.register({
  id: "night",
  name: "Night",
  zh: "星空夜话",
  desc: "午夜深紫夜空底 + 薰衣草紫主色，梦幻软糖质感；点缀青绿 / 暖黄 / 玫粉 / 天蓝",
  accent: "#A78BFA",
  preview: "assets/bg-night.jpg",
  bg: "assets/bg-night.jpg",          /* 手机竖版背景，写入 .sb-bg 内联 */
  bgWide: "assets/bg-night-wide.jpg", /* TV 大屏横版背景；内核在 html.tv 下优先取此槽 */
  images: {
    /* 本包自有素材 */
    "fox":           "assets/owl-star.png",
    "sun":           "assets/moon.png",
    "bird":          "assets/cat-night.png",
    "owl":           "assets/owl-glasses.png",
    "bg-hills":      "assets/bg-night.jpg",
    "bg-hills-wide": "assets/bg-night-wide.jpg",

    /* 以下暂继承 storybook，待夜空版逐件替换 */
    "ic-phonics":    "../storybook/assets/ic-phonics.png",
    "ic-numbers":    "../storybook/assets/ic-numbers.png",
    "ic-story":      "../storybook/assets/ic-story.png",
    "badge-star":    "../storybook/assets/badge-star.png",
    "badge-reader":  "../storybook/assets/badge-reader.png",
    "badge-rocket":  "../storybook/assets/badge-rocket.png",
    "trophy":        "../storybook/assets/trophy.png",
    "w-apple":       "../storybook/assets/w-apple.png",
    "w-ball":        "../storybook/assets/w-ball.png",
    "w-cat":         "../storybook/assets/w-cat.png",
    "video-cover":   "../storybook/assets/video-cover.jpg",
    "book-ill-1":    "../storybook/assets/book-ill-1.jpg",
    "book-ill-2":    "../storybook/assets/book-ill-2.jpg"
  }
});
