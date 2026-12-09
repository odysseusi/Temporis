/* forest 皮肤：色板 / 渐变 / 明暗走本包 skin.css；
   主视觉恐龙、太阳、小鸟、猫头鹰与森林壁纸为本包自有素材，
   其余分类图标 / 徽章 / 单词卡 / 绘本封面暂继承 storybook，后续逐件替换。 */
window.TEMPORIS.register({
  id: "forest",
  name: "Forest",
  zh: "森林薄荷",
  desc: "深墨绿森林底 + 薄荷青主色，暗色玻璃质感；点缀紫 / 蓝 / 金 / 珊瑚",
  accent: "#3FD9B4",
  preview: "assets/bg-forest.jpg",
  bg: "assets/bg-forest.jpg",       /* 手机竖版背景，写入 .sb-bg 内联 */
  bgWide: "assets/bg-forest-wide.jpg", /* TV 大屏横版背景；内核在 html.tv 下优先取此槽 */
  images: {
    /* 本包自有素材 */
    "fox":           "assets/dino.png",
    "sun":           "assets/sun-mint.png",
    "bird":          "assets/bird.png",
    "owl":           "assets/owl.png",
    "bg-hills":      "assets/bg-forest.jpg",
    "bg-hills-wide": "assets/bg-forest-wide.jpg",

    /* 以下暂继承 storybook，待森林版逐件替换 */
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
