/* paper 皮肤：只替换了背景与太阳，其余素材继承 storybook——
   这正是「素材可逐件替换、没换的沿用」的用法示范。 */
window.TEMPORIS.register({
  id: "paper",
  name: "Paper",
  zh: "晨光纸感",
  desc: "米白底 + 墨绿主色，扁平柔和；背景换成晨雾山丘",
  accent: "#4F7A63",
  preview: "assets/bg-morning.jpg",
  bg: "assets/bg-morning.jpg",
  images: {
    "bg-hills":      "assets/bg-morning.jpg",
    "sun":           "assets/sun-soft.png",
    "fox":           "../storybook/assets/fox.png",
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