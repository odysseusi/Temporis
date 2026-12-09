# Temporis 皮肤包（Theme Skin）编写说明

当前皮肤包包含 `theme/skins/<id>/{skin.css,skin.js,assets/}` 六套与换肤内核 `skin-core.js`，供原生 TV / Mobile App 与管理后台共用。UI 规范以 `docs/02-设计.md` 为准；下面的三层模型与变量约定适用于编写新皮肤，目录树按现行结构理解。

一句话：**结构层由运行时 `app.css` 提供，视觉全部在 `theme/skins/<id>/`，素材靠 `data-img` 槽位替换。** 加一套新皮肤不用碰页面 HTML。

高保真 demo 见 `../_demo/clay-keep.html`，固化清单见 `../_demo/LOCKED.md`。真机机壳 390×848（对应 1200×2608 竖屏），结构层在运行时为 `app.css` + 适配层 `app-skin.css`。

---

## 1. 为什么这么分层

六个页面（Home / Lesson / Progress / Player / Reader / Me）共用同一套布局：机壳 360×782、内层 457.14×993.5 缩放 0.78752、状态栏、Tab 栏、卡片栅格。这些东西一旦被复制成六份，改一处就要改六遍，而且极容易漏掉 z-index 和 flex 的坑。

所以拆成三层：

| 层 | 文件 | 管什么 | 换皮肤时改不改 |
|---|---|---|---|
| 结构层 | `theme/shell.css` | 布局、尺寸、层级、flex、定位、动画 | **不改**（约 34KB，一次写死） |
| 视觉层 | `theme/skins/<id>/skin.css` | 颜色、渐变、阴影、圆角、字体、间距数值 | 每套皮肤一份 |
| 素材层 | `theme/skins/<id>/assets/` + `skin.js` | 16 件插画与照片的路径映射 | 每套皮肤一份（可部分继承） |

结构层里**没有一处硬编码颜色**，全部走 CSS 变量；连半透明都用 RGB 三元组变量拼，所以换肤只需要改变量表。

---

## 2. 目录结构

```
v2-storybook/
├── index.html / lesson.html / progress.html
├── player.html / reader.html / me.html
├── overview.html          六屏总览
├── switcher.html          皮肤切换台（iframe 实时预览）
├── spec.html              设计规范可视化版
├── 设计规范.md
├── theme/
│   ├── shell.css          结构层（唯一）
│   ├── skin-core.js       换肤内核 TEMPORIS
│   └── skins/
│       ├── cocoa/         皮肤一：奶油糖彩 · 全端新装默认
│       │   ├── skin.css
│       │   ├── skin.js
│       │   └── assets/    16 件素材，自包含 3.14MB
│       └── paper/         皮肤二：米白纸感 · 墨绿主色
│           ├── skin.css
│           ├── skin.js
│           └── assets/    bg-morning.jpg、sun-soft.png（其余 14 件指向 storybook）
└── _legacy-flat-css/      改造前的 tokens/components/screens 备份（可回滚，页面已不引用）
```

---

## 3. 页面里怎么接入

每个页面 `<head>` 固定这三段，写法不要变：

```html
<link rel="stylesheet" href="theme/shell.css">
<link id="skin-css" rel="stylesheet" href="theme/skins/cocoa/skin.css">

<script src="theme/skin-core.js"></script>
<script src="theme/skins/cocoa/skin.js"></script>
<script>TEMPORIS.boot();</script>
```

- `id="skin-css"` 是**约定**，内核靠它换 `<link href>`，不能改名。
- 第一段 `cocoa` 只是首屏兜底；`boot()` 会按 URL / localStorage 立即改成目标皮肤。
- `<html>` 上带 `data-skin="cocoa"` 作为静态默认值。

---

## 4. 四种切换方式

| 方式 | 写法 | 场景 |
|---|---|---|
| URL 参数 | `index.html?skin=paper` | 分享、截图、验收 |
| 本地记忆 | `localStorage['temporis.skin']` | 用户选择后全站延续 |
| HTML 属性 | `<html data-skin="paper">` | 静态写死某个页面 |
| 运行时 API | `TEMPORIS.switchTo('paper')` | 设置页里做开关 |

优先级：`?skin=` > `localStorage` > `data-skin` > 默认 `cocoa`。

内核还提供 `TEMPORIS.list()` 返回所有**已注册**皮肤（含 `id / name / zh / desc / accent / bg / images`），切换台就是用它渲染皮肤卡。

> 切皮肤时 URL 上的 `?skin=` 不会自动带到下一个页面，靠 localStorage 兜底。这是有意的：用户选过一次就该一直生效。

---

## 5. 变量清单

变量定义在 `html[data-skin="<id>"]{ … }` 里。**共 112 个**，按组列，括号内是 storybook 取值供参考。

### 5.1 画布与面板
`--bg-0`(#3B2114) `--bg-1`(#4A2A18) `--bg-2`(#5A3620) `--bg-3`(#6B4026)
`--panel`(#4E2C18) `--panel-2`(#5C3620) `--panel-3`
`--cream-bg`(米白卡兜底色)

### 5.2 文字
`--txt`(主) `--txt-2`(次) `--txt-3`(弱) `--txt-4`(最弱)
`--title-fg`(标题强调) `--txt-on-accent` `--on-accent-btn`(按钮上文字)
`--ink`(米白卡上的深字) `--ink-2`(卡内次字) `--ink-dim`(RGB 三元组) `--card-fg`

> 米白卡里的文字必须用 `--ink` 系，不能用 `--txt`——`--txt` 是给深底用的，放到米白卡上会看不见。

### 5.3 主色（每色三档：本色 / 亮 / 暗）
`--orange` `--orange-hi` `--orange-lo`
`--coral` `--coral-hi` `--coral-lo`
`--gold` `--gold-hi` `--gold-lo`
`--sage` `--sage-lo` `--sky` `--sky-lo` `--rose`

### 5.4 渐变
`--g-page`(页面底) `--g-panel` `--g-panel-hi` `--g-tabbar`
`--g-orange` `--g-coral` `--g-gold` `--g-sage` `--g-sky` `--g-cream`
`--g-cream-deep`(Lesson 米白大卡) `--g-cream-book`(Reader 书页)
`--g-lesson-a/b/c` `--g-cta` `--g-cta-big` `--cta-drop`
`--g-reward`(Total Stars 卡) `--reward-border` `--reward-fg`
`--g-veil`(深底罩层) `--g-veil-plain`(数据页罩层)

### 5.5 线条 / 高光 / 阴影
`--line` `--line-strong` `--line-dark`
`--hi` `--hi-soft` `--hi-bottom`
`--sh-1` `--sh-2` `--sh-3` `--sh-inset`

### 5.6 RGB 三元组（给 rgba 用）
`--rgb-shade` `--rgb-deep` `--rgb-black` `--rgb-cream` `--rgb-white`
`--rgb-orange` `--rgb-gold` `--rgb-brown` `--rgb-wood` `--rgb-wood2` `--rgb-cta`
`--rgb-coral-deep` `--rgb-orange-deep` `--rgb-gold-deep` `--rgb-sage-hi` `--rgb-sky`

结构层里的半透明全部写成 `rgba(var(--rgb-shade),.35)`。换肤色只改三元组，40 多处透明度自动跟着变。

### 5.7 形状与间距（皮肤可以改，但改了要重新验收布局）
`--r-xs` `--r-sm` `--r-md` `--r-lg` `--r-xl` `--r-pill`
`--card-r-lg` `--cream-r` `--btn-r`
`--btn-h`(主按钮高) `--tab-h`(底栏高) `--gutter`(左右安全边) `--thick`(描边粗细)
`--drop-1/2/3`(硬投影台阶，黏土质感靠它)

> **`--gutter` 是必填项**。漏了它，所有 `margin:0 var(--gutter)` 会整条失效，卡片贴边、内容上移、按钮超出屏幕——paper 皮肤第一版就栽在这，表现为"页面像被裁了一块"。

### 5.8 字体与字号
`--f-display`(数字与标题) `--f-ui`(正文) `--f-num`(大数字)
`--fs-display` `--fs-h1` `--fs-h2` `--fs-h3` `--fs-body` `--fs-sm` `--fs-xs` `--fs-micro`

### 5.9 图片
`--img-bg`(页面底图路径，作为 CSS 兜底；实际由 `skin.js` 的 `bg` 字段写内联)

### 5.10 可选专项（浅色皮肤建议都写）
`--bar-track`(柱状图空柱色) — 浅底上用米白会看不见
`--hairline`(分组下划线) — 浅底上白色不可见
`--switch-knob`(开关圆点) — 浅底上会跟卡片同色
`--bg-filter-plain`(数据页底图滤镜)
`--safe-top`(顶部安全区)
---

## 6. 16 个素材槽位

页面里的图片一律写成 `<img data-img="key" src="…">`，`src` 只是兜底，真实路径由皮肤 `skin.js` 覆盖。

| key | 尺寸 | 内容 | 出现在 |
|---|---|---|---|
| `bg-hills` | 720×1280 jpg | 黄昏山丘竖版底图 | 全部页面 `.sb-bg` |
| `fox` | 700×700 png 透明 | 坐姿橘狐 | Home hero、Progress hero |
| `sun` | 420×420 png 透明 | 闭眼发光太阳 | Home hero 右上 |
| `ic-phonics` | 384² png | 珊瑚圆底翻书 | Home 课程卡 / Lesson |
| `ic-numbers` | 384² png | 暖黄圆底 123 | Home 课程卡 |
| `ic-story` | 384² png | 珊瑚圆底金冠书 | Home 课程卡 |
| `badge-star` | 384² png | 星星笑脸徽章 | Progress |
| `badge-reader` | 384² png | 金牌红绶带 | Progress |
| `badge-rocket` | 384² png | 白橙火箭 | Progress |
| `trophy` | 384² png | 金色双耳奖杯 | Progress Total Stars |
| `w-apple` | 384² png | 红苹果 | Lesson 词卡 / Player 迷你卡 |
| `w-ball` | 384² png | 蓝白条纹球 | 同上 |
| `w-cat` | 384² png | 闭眼橘猫 | 同上 |
| `video-cover` | 1024×576 jpg | 狐狸抱书看夕阳 | Player 视频封面 |
| `book-ill-1` | 760×760 jpg | 橘猫坐红垫 | Reader 第 1 页 |
| `book-ill-2` | 760×760 jpg | 小狗追球 | Reader 第 2 页 |

**素材本身不要带文字。** 所有英文句子、单词、音标、数字都写在 HTML 里——AI 出图带字母必错，而且以后接 TTS 高亮跟读时需要文字是可寻址的 DOM。

### 6.1 换一件素材

1. 把新图放进 `theme/skins/<id>/assets/`；
2. 打开该皮肤的 `skin.js`，改对应 key：

```js
images: {
  fox: "assets/fox.png",          // 换成新图
  sun: "../storybook/assets/sun.png"   // 这一张没换，直接继承
}
```

3. 刷新。**只改一个 key，其余全部不动**——这就是"逐件替换、没换的继承"。

### 6.2 为什么底图要单独处理

`--img-bg` 变量理论上能写 `url("assets/bg-hills.jpg")`，实测在 `file://` 下 `.sb-bg` 拿不到图（CSS 内 var 里的相对路径解析位置不确定）。所以底图统一由 `skin.js` 的 `bg` 字段交给 JS 写内联 `background-image`，这条路稳定。

---

## 7. 新建一套皮肤（完整可跑）

假设皮肤 id 为 `mint`。

**第一步：建目录**

```
theme/skins/mint/
├── skin.css
├── skin.js
└── assets/       （至少放一张底图）
```

**第二步：`skin.css`** —— 只改变量，选择器必须是 `html[data-skin="mint"]`

```css
html[data-skin="mint"]{
  /* 画布 */
  --bg-0:#EAF4EF; --bg-1:#F4FAF7; --bg-2:#FFFFFF; --bg-3:#DCEBE3;
  --panel:#FFFFFF; --panel-2:#F5FBF8; --panel-3:#E8F2EC;
  /* 文字 */
  --txt:#12312A; --txt-2:#2C4F45; --txt-3:#4C6F63; --txt-4:#7E9A8F;
  --title-fg:#0E2A24; --ink:#143229; --ink-2:#5D7C71; --ink-dim:20,50,41;
  --card-fg:#143229; --txt-on-accent:#0E2A24; --on-accent-btn:#FFFFFF;
  /* 主色 */
  --orange:#37B98A; --orange-hi:#63D6AC; --orange-lo:#248B67;
  --coral:#E4695C; --coral-hi:#FF8A7C; --coral-lo:#C34B40;
  --gold:#E7BE4E; --gold-hi:#FFDA77; --gold-lo:#C79C2C;
  --sage:#4F8F73; --sage-lo:#3A6E58; --sky:#5FA8C4; --sky-lo:#3F87A3; --rose:#D9738A;
  /* RGB 三元组 */
  --rgb-shade:20,50,41; --rgb-deep:10,34,28; --rgb-black:0,0,0;
  --rgb-cream:255,255,255; --rgb-white:255,255,255;
  --rgb-orange:55,185,138; --rgb-gold:231,190,78; --rgb-brown:90,70,50;
  --rgb-wood:150,120,90; --rgb-wood2:180,150,120; --rgb-cta:36,139,103;
  --rgb-coral-deep:195,75,64; --rgb-orange-deep:36,139,103;
  --rgb-gold-deep:199,156,44; --rgb-sage-hi:95,168,138; --rgb-sky:95,168,196;
  /* 渐变（按需，缺的会被兜底） */
  --g-page:linear-gradient(180deg,#EAF4EF,#F7FBF9 60%,#EAF4EF);
  --g-panel:linear-gradient(180deg,#FFFFFF,#F7FBFA);
  --g-tabbar:linear-gradient(180deg,rgba(255,255,255,.94),rgba(244,250,247,.98));
  --g-cta:linear-gradient(180deg,#4BC495,#37B98A);
  --cta-drop:#248B67;
  --g-veil:linear-gradient(180deg,rgba(234,244,239,.5),rgba(234,244,239,.9));
  --g-veil-plain:linear-gradient(180deg,rgba(247,251,249,.55),rgba(234,244,239,.92));
  /* 线条 / 阴影 */
  --line:rgba(20,50,41,.12); --line-strong:rgba(20,50,41,.2); --line-dark:rgba(20,50,41,.3);
  --hi:inset 0 1px 0 rgba(255,255,255,.9); --hi-soft:inset 0 1px 0 rgba(255,255,255,.6);
  --sh-1:0 1px 2px rgba(20,50,41,.06); --sh-2:0 4px 14px rgba(20,50,41,.08);
  /* 形状（--gutter 必填） */
  --r-xs:8px; --r-sm:12px; --r-md:16px; --r-lg:20px; --r-xl:26px; --r-pill:999px;
  --card-r-lg:20px; --cream-r:24px; --btn-r:16px;
  --btn-h:58px; --tab-h:76px; --gutter:20px; --thick:1px;
  --drop-1:1px; --drop-2:2px; --drop-3:3px;
  /* 字体 */
  --f-display:"Nunito","Segoe UI",system-ui,sans-serif;
  --f-ui:"Nunito","Segoe UI",system-ui,sans-serif;
  --f-num:"Baloo 2","Nunito",system-ui,sans-serif;
  --fs-display:40px; --fs-h1:32px; --fs-h2:23px; --fs-h3:19px;
  --fs-body:16px; --fs-sm:14px; --fs-xs:12px; --fs-micro:10.5px;
  /* 浅色皮肤专项 */
  --bar-track:rgba(20,50,41,.10);
  --hairline:rgba(20,50,41,.12);
  --switch-knob:#FFFFFF;
  --bg-filter-plain:brightness(1.04) saturate(.5);
}
```

**第三步：`skin.js`**

```js
window.TEMPORIS.register({
  id: "mint",
  name: "Mint",
  zh: "薄荷纸",
  desc: "低饱和薄荷绿，适合白天强光环境。",
  accent: "#37B98A",
  bg: "assets/bg.jpg",        // 相对本皮肤目录
  images: {
    "bg-hills": "assets/bg.jpg",
    fox: "../storybook/assets/fox.png",
    sun: "../storybook/assets/sun.png",
    "ic-phonics": "../storybook/assets/ic-phonics.png",
    "ic-numbers": "../storybook/assets/ic-numbers.png",
    "ic-story": "../storybook/assets/ic-story.png",
    "badge-star": "../storybook/assets/badge-star.png",
    "badge-reader": "../storybook/assets/badge-reader.png",
    "badge-rocket": "../storybook/assets/badge-rocket.png",
    trophy: "../storybook/assets/trophy.png",
    "w-apple": "../storybook/assets/w-apple.png",
    "w-ball": "../storybook/assets/w-ball.png",
    "w-cat": "../storybook/assets/w-cat.png",
    "video-cover": "../storybook/assets/video-cover.jpg",
    "book-ill-1": "../storybook/assets/book-ill-1.jpg",
    "book-ill-2": "../storybook/assets/book-ill-2.jpg"
  }
});
```

`bg-hills` 这个 key 与 `bg` 字段要指向同一张图——前者管 `<img>`，后者管 `.sb-bg` 内联背景。

**第四步：注册进切换台**

在 `switcher.html` 底部脚本区补一行：

```html
<script src="theme/skins/mint/skin.js"></script>
```

页面不用改：任何人打开 `index.html?skin=mint` 就能用。

---

## 8. 混血皮肤（只换一部分）

`paper` 就是范例：它只自带 2 件素材（`bg-morning.jpg`、`sun-soft.png`），另外 14 件写 `../storybook/assets/...` 继承。**路径可以跨皮肤目录引用**，只要相对路径正确。

适合做"同一套插画、换配色"的主题包，能省 3MB。

---

## 9. 嵌入模式

给任意页面加 `?embed=1`，会隐藏除机壳以外的一切（标题、说明、参考图），并把机壳贴到 0,0、去掉圆角阴影，适合：

- `switcher.html` 的六屏 iframe 预览；
- `overview.html` 的皮肤对照；
- 嵌进任何文档做实时演示。

实现是 `skin-core.js` 在 `boot()` 里给 `<html>` 加 `class="embed"`，配合 `shell.css` 末尾那组 `html.embed …` 规则。**不需要每页写特殊 CSS。**

---

## 10. 验收清单

改完皮肤，按这 12 条过一遍（用 `?skin=<id>` 逐屏看）：

1. 六屏都能打开，无白屏、无 404 素材；
2. 卡片左右有 `--gutter` 留白（漏定义会全贴边）；
3. 底栏完整显示、不被内容压住（Progress 的 Total Stars 最容易被压）；
4. Lesson 米白大卡里的字是 `--ink` 系，不是 `--txt`；
5. Progress 柱状图空柱可见（浅色皮肤必须给 `--bar-track`）；
6. Me 页分组标题与下划线可见（浅色皮肤必须给 `--hairline`）；
7. 开关圆点与轨道能区分（必须给 `--switch-knob`）；
8. Reader 三个按钮完整在屏内，不被底边裁；
9. Player 三张迷你词卡左右不溢出；
10. 深底皮肤检查白字是否落在深色上（不要白字压橙底，对比度 2.2 不够）；
11. 数据页（Progress / Me）若底图有亮部，考虑 `display:none` 掉 `.sb-bg`；
12. 切回 `storybook` 复查一遍，确认没有把公共样式改坏。

---

## 11. 已知坑

1. **`Copy-Item` 目标目录不存在会把多个文件写成一个同名文件。** 先 `New-Item -ItemType Directory`，再逐个 `-LiteralPath` 复制。
2. **`.sb-screen{height:100%}` 会盖掉 `.screen-in` 的 457.14×993.5。** 必须用 `.phone > .screen-in` 提特异性压过，否则整页只渲染出左上角一块。
3. **不要加全局 `box-sizing:border-box`。** 原设计按 content-box 调的尺寸，加了会整体缩水。
4. **`.sb-veil` 是 `z-index:1` 绝对定位层。** 任何没有 `position+z-index` 的兄弟都会被它盖黑。`.sb-screen` 的直接子项统一 `position:relative;z-index:6`，底栏 8。
5. **flex 子项写 `height:%` 必须同时 `flex:none`**，否则被 `flex-shrink:1` 压扁（Progress 柱子踩过）。
6. **`flex:1` 里再套 `flex:1`，两层都要 `min-height:0`**，否则图片会把父级撑破（Reader 踩过）。
7. **`--gutter` 缺失是"页面像被裁"的头号原因**，症状是卡片贴边 + 内容上移 + 按钮出屏。
8. **浅底上的白色半透明一律不可见。** 柱状图轨道、分隔线、开关圆点、卡片高光，四个地方都要单独给变量。
9. **浅底 + 多层渐变叠白色会出横向色阶带。** 定位办法：`outline` 描边看盒子边界 → 换纯色 `background` 试 → 确认是渐变后拆成单层纯色 + 一层暖光。
10. **CSS 变量值跨行是合法的**，但 `font:` 简写里塞变量一旦解析失败会整条声明失效、字号回退、卡片变高。宁可写成 `font-size/line-height/font-weight` 三个长属性。

---

## 12. 素材"可替代"的硬性保证

要让"所有素材都能替代"真的成立，必须同时满足四条，现在都已落实：

| 条件 | 现状 |
|---|---|
| 页面里每张图都有 `data-img` 槽位 | 六屏共 20 处 `<img>`，**全部带 `data-img`，零例外** |
| 页面里没有内联 `background-image` | 六屏共 0 处（Lesson 上一版残留的一处已改为 `.sb-bg` + `--bg-filter-dim`） |
| `src` 兜底也指向皮肤目录 | 全部 `theme/skins/storybook/assets/…`，旧 `assets/img/` 目录已可整体删除 |
| 每个槽位在两套皮肤里都有映射 | storybook 16/16、paper 16/16（14 个跨目录继承） |

### 12.1 自检命令

在 `v2-storybook` 目录下跑一遍，应输出"无残留"：

```powershell
# 1. 有没有没打槽位的图
Get-ChildItem *.html | ForEach-Object {
  [regex]::Matches((Get-Content $_.FullName -Raw),'<img[^>]*>') |
    Where-Object { $_.Value -notmatch 'data-img' } |
    ForEach-Object { "$($_.Name): $($_.Value)" }
}
# 2. 有没有内联背景
Select-String *.html -Pattern 'background-image'
# 3. 有没有直连旧素材目录
Select-String *.html -Pattern 'assets/img/'
```

三条都没输出即达标。

### 12.2 新增页面时的规矩

任何新页面必须：

1. 图片写成 `<img src="theme/skins/storybook/assets/<file>" data-img="<key>">` —— `src` 只是兜底，`data-img` 才是真实来源；
2. 底图用 `<div class="sb-bg"></div>`，不要写 `style="background-image:…"`；
3. 若底图需要更暗，给屏幕容器加 `class="dim"`（走 `--bg-filter-dim`），不要写死 `filter:brightness()`。

### 12.3 新增素材槽位

如果新页面需要一件现在没有的图，走三步：

1. 在 `shell.css` 里正常引用，页面上写 `data-img="new-key"`；
2. 在两套皮肤的 `skin.js` 里各补一行 `"new-key": "assets/xxx.png"`；
3. 在 `theme/README.md` 第 6 节的槽位表里登记。

漏了第 2 步则该槽位回退到 `src` 兜底（不会空白，但也不会随皮肤变）——这是刻意的设计，宁可显示兜底图，也不让页面出现破图。


---

# 13. 真机接入（backend / frontend/web）

本节只讲**跑在电视/手机上的那套页面**怎么吃皮肤包，与设计稿目录无关。

## 13.1 加载顺序（不能乱）

```html
<link rel="stylesheet" href="app.css?v=22">
<link id="skin-css" rel="stylesheet" href="theme/skins/cocoa/skin.css">  <!-- 当前皮肤 -->
<link rel="stylesheet" href="app-skin.css?v=2">                           <!-- 适配层，必须最后 -->

<script src="theme/skin-core.js"></script>
<script src="theme/skins/cocoa/skin.js"></script>
<script src="theme/skins/storybook/skin.js"></script>
<script src="theme/skins/paper/skin.js"></script>
<script>TEMPORIS.boot();</script>
```

- 顺序错一位就会翻车：`app-skin.css` 必须排在 `skin.css` 之后，它靠同特异性+后加载把 `--ink` 等撞名 token 重新指回皮肤变量。
- 两套 `skin.js` 都要加载（只为预注册），否则 `TEMPORIS.list()` 只返回一项，我的页切不出第二个。

## 13.2 不动的文件

`app.js`、`book.js`、`cover.js`、`tv/read.html` 一行不碰。换肤只走 CSS 变量 + 少量组件覆盖，**结构层不改**。

## 13.3 `--a-*` 命名空间

`app.css` 自带一套旧 token（`--violet/--amber/--blue/--green/--rose/--sh` 等），皮肤包里没有这些名字。做法是**每套 `skin.css` 末尾自己声明 `--a-*` 别名**，`app-skin.css` 只做一次转接：

```css
/* skin.css 里，与皮肤自身的 --orange/--gold 等同源 */
--a-violet:#F2921F; --a-violet-ink:#FFB35C; --a-violet-soft:#40261A;
--a-amber:#F7C948;  --a-blue:#6FBFDF; --a-green:#7FA86A; --a-rose:#F2685A;
--a-line2:rgba(255,231,200,.09); --a-switch-knob:#FFF6E6; --a-sh:...; --a-shl:...;
--a-veil:linear-gradient(180deg, ...);   /* 底图压暗，每套自己定亮度 */
```

新增第三套皮肤时，这两件事必做：`--a-*` 全量别名 + `--a-veil`。少写一个，那一块组件就会掉回旧紫色。

## 13.4 底图为什么走内联

CSS 变量里的 `url()` 在部分内核下解析不到皮肤目录（实测 Chromium 下 `--img-bg:url("assets/bg-hills.jpg")` 被吃成空），所以底图统一交给 `skin-core` 的 `bg` 字段，用内联 `background-image` 写到 `.sb-bg` 上。真机页面 `<body>` 里因此固定有两个空层：

```html
<div class="sb-bg" aria-hidden="true"></div>     <!-- 底图，由内核写内联 -->
<div class="skin-veil" aria-hidden="true"></div> <!-- 遮罩，吃 --a-veil -->
```

## 13.5 素材可替代的验证方式（真机版）

```
1. 搜 index.html 里有没有写死的背景/图片：应只剩 .sb-bg 与 data-img 槽位
2. 翻 theme/skins/<id>/assets：文件名必须与 16 槽位同名
3. 换 skin.css 里 --a-* 与 --a-veil：颜色改完即生效，不需要动 HTML
```

## 13.6 截图尺寸

桌面/电视预览用 `--window-size=740,940`（触发 `@media(min-width:720px)`，430px 手机壳居中）。**不要**配 `--force-device-scale-factor=2` + 小窗口，会把右侧裁掉。