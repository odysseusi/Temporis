/* cocoa 皮肤：可可糖彩。奶油底 + 橙/粉/靛紫糖彩渐变，白色大圆角卡。
   与 TV / 手机端 Skins.COCOA 同款；主视觉糖彩T、暖金星光为自有素材。
   其余分类图标 / 徽章 / 单词卡 / 绘本封面暂继承 storybook。 */
window.TEMPORIS.register({
  id: "cocoa",
  name: "Cocoa",
  zh: "可可糖彩",
  desc: "奶油底 + 橙粉紫糖彩渐变，白色圆角卡；与 TV / 手机端 cocoa 同款",
  accent: "#FF7A59",
  preview: "assets/bg-tv.jpg",
  bg: "assets/bg-cocoa.jpg",          /* 手机竖版背景 */
  bgWide: "assets/bg-tv.jpg",         /* TV / 后台横版背景 */
  images: {
    "fox":           "assets/t-cocoa.png",
    "sun":           "assets/sun-cocoa.png",
    "bg-hills":      "assets/bg-cocoa.jpg",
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
