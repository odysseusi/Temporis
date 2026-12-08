# Temporis 锁定 UI · 固化清单

| 项目 | 内容 |
| --- | --- |
| 冻结日期 | 2026-12-04 |
| 锁定 demo | `clay-keep.html`（本目录，唯一现行高保真参考） |
| 设计规范 | 本文件 + `clay-keep.html`（早期独立设计规范稿已随历史文档清理移除） |
| 默认运行皮肤 | `theme/skins/storybook/`；备选 `theme/skins/paper/` |
| 机壳 | 1200×2608 竖屏；demo 390×848（比例 2.173） |

## 一、锁定内容（只准沿用，不准自创组件）

12 屏：8 今日任务 / 9 学习记录 / 10 家庭档案 / 11 偏好与外观 / 12 音箱播放组 / 13 晨间播报 / 14 设备与服务 / 15 绘本书架 / 16 阅读器 / 17 播放面板 / 18 计划明细 / 19 全屏横屏播放。

组件块：页头 head、主视觉 hero、连续天数 streak、任务胶囊 pill、学习大卡 learn-card、周进度 weekcard、徽章 badgecard、奖励 trophy、进度轨 prog、主按钮 continue/cta、分组行 set-item、开关 switch、日历 calx、底部 dock tabbar、阅读器 stage、全屏覆盖层 fs。

素材槽位 16 件：`bg-hills / fox / sun / ic-phonics / ic-numbers / ic-story / badge-star / badge-reader / badge-rocket / trophy / w-apple / w-ball / w-cat / video-cover / book-ill-1 / book-ill-2`。

## 二、锁定规则（已修正项，不得回退）

- dock 图标居中、通宽贴底；整页单层滚动，dock 常驻。
- 卡片左右 `--gutter:20px` 对齐，不留负边距贴边。
- 去掉 ±10s 快进快退，只留倍速。
- 日历分段配色：新学橙、复习金、已完成绿、休息灰；顺序固定。
- 阅读器竖屏 PDF `object-fit:contain` 铺满可用区；点画面或 ⤢ 进全屏，← 退出。
- 播放页全屏覆盖层支持横竖屏；横屏整屏铺满。
- 图一律 `data-img` 槽位，底图走 `.sb-bg`，不写内联 `background-image`。

## 三、落地对应

| demo 屏 | 真机落点 |
| --- | --- |
| 8 / 15 / 17 / 18 / 16 | 今日、绘本书架、播放面板、计划、阅读器（app.css + app-skin.css + storybook 皮肤） |
| 9 / 10–14 / 19 | 记录、我的各分组、全屏播放（对应 tab 与覆盖层） |

## 四、归档对照

- 旧四屏基线稿：`archive/index-old-baseline.html`
- 旧 7 屏稿：`archive/clay-keep-old.html`
- 早期废弃草稿：`archive/clay-app.html`、`archive/clay-layout.html`、`archive/clay-layout-preview.png`、`archive/clay-preview.png`
- 文档侧旧稿已随历史文档清理移除，不再保留引用。
