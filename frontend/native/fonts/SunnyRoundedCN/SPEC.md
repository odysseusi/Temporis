# 暖阳圆体 Sunny Rounded CN — 字体改造规格书（路线 A）

## 1. 定位
面向低龄儿童英语启蒙 App 的圆润圆体。基于开源圆体底库程序化改造，输出 Regular / Bold 两档可安装 TTF。

- 新家族名：**Sunny Rounded CN**（中文别名：暖阳圆体）
- 字重：Regular 400（正文/注释）、Bold 700（标题/卡片强调）
- em-square：1000（沿用底库）
- 适用：标题、卡片口号、字母数字启蒙展示、界面正文

## 2. 底库（来源）
- 项目：Resource Han Rounded（资源圆体），作者 Cyano Hao，基于 Source Han Sans 程序化圆化
- 仓库：https://github.com/CyanoHao/Resource-Han-Rounded ，Release v0.990
- 授权：SIL Open Font License 1.1（可修改、可嵌入 App、可商用；衍生作品须继续以 OFL 发布，不得单独售卖字体文件）
- 选用字重：`ResourceHanRoundedCN-Regular.ttf`(400)、`ResourceHanRoundedCN-Bold.ttf`(700)
- 底库元数据：unitsPerEm=1000，cmap 字形 30887

## 3. 继承的字形特征（来自样张板与底库）
- 笔画粗细均匀，转角与起收笔圆润，字面方正饱满，字腔开阔
- 中文、拉丁字母、数字保持同一套圆润语言
- 配色属于界面层，不写入字体文件：暖橙 #FF8A5C / 柔粉 #F2789C / 薰紫 #8B7FD9 / 墨灰 #3A3A3A

## 4. 本次脚本化改造范围（可稳定自动化）
| 项目 | 处理方式 |
|---|---|
| 家族/子族/全名/PostScript 名 | 改为 Sunny Rounded CN 系列，规避底库保留名称 |
| 版权字段 | 保留底库原始版权，追加二创说明 |
| 字符集 | 子集化：ASCII 可打印 + 常用标点/符号 + GB2312 全部简体汉字 + 启蒙核心词 |
| 字重 | 直接复用底库 400 / 700，不做轮廓级加粗 |
| 拉丁与数字 | 暂保留底库圆体字形；如需替换为 Varela Round，走后续合并步骤 |
| 输出 | TTF（Regular / Bold），置于 fonts/dist |

## 5. 字符集构成
1. ASCII 可打印：U+0020 – U+007E
2. 通用标点与符号：引号、破折号、省略号、间隔号、箭头、实心圆点、爱心 U+2665 / U+2605、不间断空格等
3. GB2312 全部简体汉字（约 6763 字）
4. 启蒙核心词补字（界面常见）：今天学这小步伐大进步每一天都更喜欢自己楚阔预算儿童模式复习新学完成绘本阅读自然拼读字母连续分钟听力项

## 6. 名称映射
| nameID | Regular | Bold |
|---|---|---|
| 1 / 16 Family | Sunny Rounded CN | Sunny Rounded CN |
| 2 / 17 Subfamily | Regular | Bold |
| 4 Full Name | Sunny Rounded CN Regular | Sunny Rounded CN Bold |
| 6 PostScript | SunnyRoundedCN-Regular | SunnyRoundedCN-Bold |
| 3 Unique | SunnyRoundedCN-Regular 1.000 | SunnyRoundedCN-Bold 1.000 |
| 0 Copyright | 底库版权原文 + 二创声明 | 同左 |

## 7. 已知限制（非脚本可稳定完成）
- 本路线未对中文轮廓做重新绘制或几何倒圆；外观以底库 Resource Han Rounded 为准。
- 若要更胖、更卡通、圆角更大的标题字形，需在 FontForge / Glyphs 中对轮廓人工调整，或走路线 B（逐字生成 → 矢量化 → 入库）。
- 拉丁/数字若要换成另一款圆体，需另行下载 OFL 拉丁字体并按 cmap 合并。

## 8. 合规随包文件
- `OFL.txt`：SIL Open Font License 1.1 全文
- `FONTLOG.txt`：记录本次二创改动与底库归属
- 版权声明保留在字体 nameID 0 与随包文档中
