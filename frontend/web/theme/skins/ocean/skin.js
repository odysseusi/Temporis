/* ocean 皮肤：深蓝夜鲸。配色 / 渐变 / 明暗走本包 skin.css。
   自有素材：TV 横版夜鲸壁纸、手机竖版壁纸、鲸鱼与月亮插画。
   其余分类图标 / 徽章 / 单词卡 / 绘本封面暂继承 storybook，与 night 等皮肤一致。 */
window.TEMPORIS.register({
  id: "ocean",
  name: "Ocean",
  zh: "深蓝夜鲸",
  desc: "深蓝夜海底 + 青绿主色，柔紫与暖金点缀；与 TV / 手机端 ocean 同款",
  accent: "#2FD4C4",
  preview: "assets/bg-tv.jpg",
  bg: "assets/bg-ocean.jpg",          /* 手机竖版背景 */
  bgWide: "assets/bg-tv.jpg",         /* TV / 后台横版背景 */
  images: {
    "fox":           "assets/whale.png",
    "sun":           "assets/moon.png",
    "bg-hills":      "assets/bg-ocean.jpg",
    "bg-hills-wide": "assets/bg-tv.jpg",

    /* 暂继承 storybook，待逐件替换 */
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
