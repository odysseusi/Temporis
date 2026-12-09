# Temporis

> **Learn in rhythm, grow with time.**
> 学习遵循时序节奏，与时间一同生长。

**Temporis** 是一套全本地部署的家庭学习系统。以英语学习为起点，把「学什么、看哪集、哪天休息」交给人的一次编排，把「何时复习、漏学怎么补、每天播什么」交给系统自动执行。

名字源自拉丁语 *temporis*（时序、光阴）：学习不是零散任务堆积，而是一条有节奏的时间线——课表编排新课，间隔引擎安排复习，漏学任务自动顺延。素材留在家里，内容在电视与手机之间流转，声音通过智能音箱落到生活中。现行学习计划覆盖 2026.12–2030.09 共 195 周（约 3.75 年），课表可随时重新编排。

当前正式版本：**v0.3.0**。后端 `APP_VERSION`、TV / 手机 `versionName`、`contracts/openapi.json` 的 `info.version`、GHCR 镜像 tag 与发布文档保持一致。

---

## 一、目前功能

| 模块 | 现在能做什么 | 主要入口 |
| --- | --- | --- |
| 课表与排程 | 导入 JSON 课表，从导入当天起按中国工作日展开；跳过周末与法定假日，遵守调休补班 | 管理台「课表管理」 |
| 每日任务 | 今日新学与复习任务集中展示；视频、音频、绘本点击即播 / 即读；支持断点续播 | TV / 手机「今日计划」 |
| 间隔复习 | 1 / 2 / 4 / 7 / 15 / 30 / 60 / 120 天八档复习；「记得 / 模糊 / 忘记」调整后续间隔 | 播放器 / 阅读器反馈 |
| 已会跳过 | 单词确认已掌握后进入 7 / 30 / 120 天长期复习池，后续新学任务整体前移一天 | 任务详情 |
| 漏学自愈 | 按容量顺延 → 机动日 → 自动延期三级策略处理漏学，界面只告知结果 | 日历 / 今日计划 |
| 本地媒体 | 学习视频、学习音频、绘本 PDF、课外视频四类目录独立配置，可视化修改，保存即生效 | 管理台「系统与服务」 |
| 资料库 | 浏览本地视频 / 音频 / 绘本，查看真实抽帧封面与文件路径 | 管理台「资料库」 |
| 音箱联动 | 通过 Songloft 适配小爱生态音箱，支持播放组、试听、音量、状态回读；不需要时可关闭 | 管理台「音箱与播报」 |
| 晨间播报 | 每天定时播报当天主题、学习词、复习词与任务；文案模板可编辑，页面直接显示今日文案 | 管理台「音箱与播报」 |
| 账号与档案 | 手机注册即用、TV 只登录、管理员首启引导；角色隔离在服务端；多档案独立进度 | 三个网页登录页 / 原生 App |
| 双端客户端 | Android TV APK 与手机 APK 共用同一后端，进度实时同步；六套皮肤可切换 | TV / 手机 App |

一句话记住：**本地文件管媒体，Temporis 管学习，规则只在后端。**

### 完成判定

- 视频：有效播放比例 ≥ 90%，且倍速 ≤ 1.5x，自动完成；支持断点续播。
- 音频：有效收听比例 ≥ 80%，自动完成；按集数匹配同集封面。
- 绘本：单页停留 ≥ 3000ms 计为有效页，有效页占比 ≥ 80% 自动完成。

### 皮肤

手机与 TV 共用六套皮肤：`cocoa`（可可糖彩）、`storybook`（暖橙黏土）、`paper`（晨光纸感）、`forest`（森林薄荷）、`night`（星空夜话）、`ocean`（深蓝夜鲸）。可可糖彩是全端新装默认皮肤；只有用户主动切换后才会保存偏好。

---

## 二、使用方式

### 1. 安装后端并设置管理员

后端启动后访问：

```text
http://<后端IP>:8899/
```

根路径会跳转到管理员登录页 `/admin/login-admin.html`。首次打开时按引导创建管理员，成功后入口关闭；服务端保证最多一个管理员。

三个网页入口：

| 地址 | 用途 |
| --- | --- |
| `/admin/login-admin.html` | 后台管理，仅管理员，无公开注册 |
| `/admin/login-phone.html` | 手机网页端，注册即用 |
| `/admin/login-tv.html` | TV 网页端，只登录，与手机共用普通账号 |

若担心内网其他人抢先设置管理员，可在后端配置 `TEMPORIS_SETUP_TOKEN`，首启表单会多出「设置口令」一栏；日常登录只用账号密码。无页面环境可初始化或改密：

```bash
docker compose exec mvp-backend python3 scripts/create_admin.py \
  --username admin --password '换成强密码'
```

角色隔离在服务端执行：管理员账号不能登录手机 / TV，普通账号不能登录后台；普通用户会话绑定自己的 `profile_id`。登录状态用 HttpOnly Cookie 保存，默认 7 天；全站 HTTPS 时可设 `TEMPORIS_COOKIE_SECURE=1`。

### 2. 安装客户端并填服务地址

从 Release 下载两个 APK 并安装：

```text
https://github.com/odysseusi/Temporis/releases/tag/v0.3.0
```

- `Temporis-TV-<构建时间>-release.apk` — 电视端
- `Temporis-Mobile-<构建时间>-release.apk` — 手机端
- `SHA256SUMS.txt` — 校验文件

两端设置同一个后端地址：

- 电视：设置页 → 服务地址 → `http://<后端IP>:8899`
- 手机：我的 → 服务地址 → `http://<后端IP>:8899`

原生 App 启动强制登录；未登录只显示登录页，登录后才能进入主界面。

### 3. 导入课表

打开管理台 `http://<后端IP>:8899/admin/`，在「课表管理」导入 JSON。仓库模板：

```text
backend/plans/plan_template_minimal.json
backend/plans/plan_template_full.json
backend/plans/plan_example_all_types.json
```

要点：

- `resource_ref` / `book_path` 写**容器内路径**，不要写宿主机路径。
- 一个课表有 `profile_id` 和 `plan_version`，同一课表可导入给多个档案。
- 默认开启「从导入当天排程」：按 `days` 顺序排到工作日，跳过周末与法定假日，遵守国务院调休补班；JSON 里的 `start_date` / `end_date` / `rest_dates` / `hard_deadline` 与各天的 `date` 会被忽略。
- 节假日数据来自 `chinese-calendar`（覆盖 2004–2027）；库缺失或年份超范围时降级为周一至周五排课，不阻断导入。
- 需要精确指定日期时，关闭相对排程，改按课表内 `day.date` 固定日期导入。
- 管理台可建多个档案，每人一套进度；导入新版本前先确认当前档案。

### 4. 每日使用

TV / 手机端：

- **今日计划**：展开当天新学与复习任务，点击进入播放或阅读。
- **日历**：按天查看新学、复习、完成与休息日。
- **学习记录**：查看连续天数、时长、完成率与系统调整日志。
- **复习反馈**：记得 / 模糊 / 忘记会调整后续间隔。
- **已会跳过**：确认已掌握的单词点「跳过」，进入长期复习池。

管理台常用位置：

| 功能 | 位置 | 说明 |
| --- | --- | --- |
| 媒体路径 | 系统与服务 | 四类根目录可视化修改，保存即生效 |
| 课表导入 / 格式化 / 课表锁 | 课表管理 | 导入 JSON；格式化前自动备份；锁定后写操作返回 423 |
| 档案 | 儿童档案 | 新建、切换、删除（至少保留一个） |
| 资料库 | 资料库 | 浏览视频 / 音频 / 绘本与封面 |
| 音箱与播报 | 音箱与播报 | 播放组、播放队列、晨间播报 |
| 统计 / 备份 / 缓存 | 系统与服务 | 统计、备份、缓存清理、服务地址信息 |

### 5. 晨间播报

在管理台「音箱与播报 → 晨间播报」设置：

1. 打开「启用晨间播报」，选择播报时间、档案、音箱与音量。
2. 编辑文案模板，一行一句；点击「保存设置」。
3. 页面下方「今日播报文案」会直接显示系统按当天数据生成的句子。
4. 需要立即验证时可点「试播一次」。

可用占位符：

| 占位符 | 含义 |
| --- | --- |
| `{date}` | 日期，如 `12月9日` |
| `{theme}` | 当天主题 |
| `{words}` | 当天学习词 |
| `{review_words}` | 当天复习词 |
| `{tasks}` | 当天任务 |
| `{reviews}` | 当天复习任务 |

模板规则：

- 一行一句；某个占位符没有值时，整行跳过，不会播出「今天学习的主题是」这类空句。
- 模板上限 800 字，只认上表占位符；其他 `{xxx}` 会拒绝保存。
- 保存时整段覆盖旧模板；清空后再保存会恢复默认模板。
- 模板存在 SQLite 的 `app_settings` 表中，键为 `broadcast_template`；旧文案不会保留多版本，重新保存即替换。
- TV 端保存播报配置不会覆盖后台模板；后台模板以管理台为准。

要让播报读出主题和单词，需要课表 JSON 中含 `theme` / `words` / `review_words`。若使用旧课表，先用脚本富化并重新导入：

```bash
python backend/scripts/enrich_plan_words.py \
  --plan 原课表.json \
  --xlsx "可可英语三年课表.xlsx" \
  --out 课表_带词.json
```

脚本按排程顺序读取 xlsx 的 D 列主题、G 列今日词（带「复现」标记的词进入复习词），默认 `plan_version + 1`；把输出 JSON 在后台重新导入即可。到期复习词由后端按复习任务的源任务回查，不写死在课表里。

---

## 三、部署方式

### 1. 准备媒体目录

在一台 Linux 机器上准备绝对路径，例如 `/srv/temporis/media`：

```text
/srv/temporis/media/
├── 1.0 Video/     # 学习视频（主线课程）
├── 2.0 Audio/     # 学习音频 / 听力
├── 3.0 Book/      # 绘本 PDF
└── 4.0 Movie/     # 课外视频（没有就留空）
```

目录名可以不同，但建议保持一致。安装脚本会把它**只读挂载**到容器内 `/vol00/HGST HTS541010A9E680/kids`。课表里的 `resource_ref` / `book_path` 必须写容器内路径。

### 2. 方式 A：GHCR 一键安装（推荐）

无需 clone 仓库，只需一个脚本。它会自动拉取 `ghcr.io/odysseusi/temporis`、生成 `.env` 与 `compose.yaml`、建媒体目录骨架、启动服务并做健康检查。

```bash
curl -fsSL https://raw.githubusercontent.com/odysseusi/Temporis/main/distribution/install-ghcr.sh -o install-ghcr.sh
chmod +x install-ghcr.sh
./install-ghcr.sh
```

按提示填写：媒体根目录、镜像版本（回车用 `latest`，锁定版本填 `v0.3.0`）、HTTP 端口（默认 `8899`）、是否启用小爱音箱联动。

免交互批量安装：

```bash
MEDIA_DIR=/srv/temporis/media VERSION=v0.3.0 QUIET=1 ./install-ghcr.sh
```

可用参数：`--version`、`--dir`（安装目录，默认 `./temporis`）、`--media-dir`、`--port`、`--quiet`。安装后文件布局：

```text
./temporis/
├── .env           # 端口、版本、媒体目录、音箱配置
├── compose.yaml   # GHCR 镜像启动配置
├── data/          # 学习库、设置与备份（升级不丢）
├── songloft-data/ # 音箱联动数据
└── songloft-music/
```

镜像是公开的，拉取不需要登录 GitHub：

```bash
docker pull ghcr.io/odysseusi/temporis:v0.3.0
docker pull ghcr.io/odysseusi/temporis:latest
```

### 3. 方式 B：手动用镜像启动

已 clone 仓库时可直接使用分发模板：

```bash
git clone https://github.com/odysseusi/Temporis.git
cd Temporis/distribution
cp compose-ghcr.yaml compose.yaml
cat > .env <<'EOF'
VERSION=v0.3.0
MEDIA_DIR=/srv/temporis/media
HTTP_PORT=8899
EOF
docker compose --env-file .env -f compose.yaml pull
docker compose --env-file .env -f compose.yaml up -d
```

完整环境变量见 `distribution/.env.example` 与 `distribution/README.md`。

### 4. 方式 C：从源码构建（无镜像 / 离线环境）

```bash
git clone https://github.com/odysseusi/Temporis.git
cd Temporis/distribution
chmod +x install.sh install-docker.sh install-local.sh
./install.sh --mode docker       # 或 --mode local（Python 直接跑，无需 Docker）
```

适合内网隔离、需要改代码或想审计镜像内容的场景。Docker 构建以仓库根为 context，使用 `backend/Dockerfile`，把 `frontend/web` 组装进后端镜像的 `app/static`，页面 URL 不变。

### 5. 验证安装

```bash
curl http://127.0.0.1:8899/api/admin/health
# {"ok": true, "service": "mvp-backend", "version": "v0.3.0"}

docker compose -f ./temporis/compose.yaml ps
docker compose -f ./temporis/compose.yaml logs -f
```

`/api/admin/health` 是公开健康接口；健康接口正常不代表写接口鉴权也通过，写操作需要登录会话。

### 6. 升级、回滚与同步原则

```bash
cd temporis
sed -i 's/^VERSION=.*/VERSION=v0.3.0/' .env    # 换成目标版本
docker compose --env-file .env -f compose.yaml pull
docker compose --env-file .env -f compose.yaml up -d
curl http://127.0.0.1:8899/api/admin/health
```

回滚时把 `.env` 的 `VERSION` 改回上一版镜像 tag，重新 `pull` + `up -d`，客户端安装对应 tag 的 APK。

**前端（手机 / TV APK）与后端生产必须同步更新**：不允许只出包不改后端，也不允许只热补丁后端而不更新客户端。

### 7. 备份

最值钱的是 `data/learning.db`（课表、任务、进度、复习、统计与设置都在里面）：

```bash
tar -czf temporis-data-$(date +%F).tar.gz ./temporis/data

docker compose -f ./temporis/compose.yaml exec -T mvp-backend \
  python /app/scripts/backup_db.py
```

格式化课表操作前系统也会自动备份数据库。恢复时停服务，替换 `data/learning.db` 后启动服务。

### 8. 排错

| 现象 | 处理 |
| --- | --- |
| health 起不来 | 看 `logs -f`；确认媒体目录存在且可读 |
| 写接口 401 | 登录会话失效，请重新登录 |
| 写接口 423 | 课表被锁定，去管理台「课表管理」解锁 |
| 视频 / 绘本 404 | 课表 `resource_ref` 路径不对；`GET /api/media/status` 看生效路径 |
| App 连不上 | 服务地址没改成后端 IP、端口不对，或防火墙没放 8899 |
| 今日无任务 | `profile_id` 不对，或导入的课表版本不是最新 |
| 封面不显示 | 缺 ffmpeg，重装后重新进页面 |
| 端口被占 | 改 `.env` 的 `HTTP_PORT`，App 服务地址同步改 |
| 节假日判定不对 | 确认 `chinese-calendar` 版本覆盖目标年份 |
| 播报没有主题 / 单词 | 课表 JSON 未富化；用 `enrich_plan_words.py` 处理后重新导入 |

---

## 四、开发与发布

### 仓库分工

- **Forgejo（内部主库）**：`http://192.168.91.130:3000/chiao/temporis`。日常只推这里；`.forgejo/` 下的 CI、运维脚本和 guard 服务只在 Forgejo 保留。
- **GitHub（公开镜像）**：`https://github.com/odysseusi/Temporis`。由 Forgejo 单向同步公开文件，再触发 GitHub Actions 发版。

Forgejo Actions：

| 事件 | 行为 |
| --- | --- |
| push 到 `main` | 构建双端 release 包 → 覆盖滚动预发布 `ci-latest`；后端 pytest / ruff 检查；同步干净提交到 GitHub |
| push tag `v*` | 构建双端 release 包 → 挂到该 tag 的 Release；同步 tag 到 GitHub |
| 手动触发 | 同 `main`；不会出正式 Release |

发正式版的命令：

```bash
git add -A && git commit -m "改动说明"
git push origin main

git tag -a v0.3.0 -m "发版说明"
git push origin v0.3.0
```

若远端 tag 已存在且需要重触发 CI，先删除远端 tag 再推；直接推会显示 up-to-date 而不触发事件。

### 本地开发

```bash
git clone http://192.168.91.130:3000/chiao/temporis.git
cd temporis

cd backend && python -m pytest -q

cd ../frontend/native
./gradlew :app:assembleRelease :app-mobile:assembleRelease
```

接口契约快照在 `contracts/openapi.json`。CI runner 上预装 Android 构建工具链；本地开发需要 JDK 17、Android SDK 35 与 build-tools 35.0.0。

### 自动发布

Forgejo 同步 tag 到 GitHub 后，`.github/workflows/release.yml` 自动：

1. 校验 tag 与后端 `APP_VERSION`、TV / 手机 `versionName` 一致；
2. 构建双端正式签名 APK，校验签名证书指纹；
3. 构建后端镜像并推送到 GHCR：`<版本号>` 与 `latest`；
4. 创建 GitHub Release，上传 APK 与 `SHA256SUMS.txt`。

GitHub 仓库需配置签名 Secrets：`KEYSTORE_B64`、`TEMPORIS_STORE_PWD`、`TEMPORIS_KEY_PWD`；Forgejo 仓库还需 `GH_PAT`（GitHub PAT，供同步使用）。具体维护说明见 `.forgejo/README.md`。

发布地址：

- Forgejo Release：`http://192.168.91.130:3000/chiao/temporis/releases/tag/v0.3.0`
- GitHub Release：`https://github.com/odysseusi/Temporis/releases/tag/v0.3.0`
- GHCR：`ghcr.io/odysseusi/temporis:v0.3.0`、`:latest`

### 版本约定

采用 SemVer（`MAJOR.MINOR.PATCH`），tag 为 `vX.Y.Z`。

| 变更类型 | 递增位 | 示例 |
| --- | --- | --- |
| 向后兼容的 bug 修复、文档、CI、重构 | PATCH | `v0.3.0` → `v0.3.1` |
| 新增向后兼容功能，或 0.x 阶段的不兼容变更 | MINOR | `v0.3.0` → `v0.4.0` |
| 进入 1.0 或重大架构变更 | MAJOR | `v0.3.0` → `v1.0.0` |

切版时三端必须同步：后端 `backend/app/state.py` 的 `APP_VERSION`、TV / 手机各自 `build.gradle.kts` 的 `versionName`、`contracts/openapi.json` 的 `info.version`、compose 镜像 tag、CI Release 说明；两端 `versionCode` 各自递增（当前均为 `4`）。后续改动先在 `main` 验证，拍板后统一切版本号并打 `v*` tag。

---

## 五、目录结构

```text
.
├── backend/              # 后端服务：FastAPI、路由、数据库、脚本、Docker 配置
├── frontend/             # 前台（统一版本、随后端一起打包发布）
│   ├── web/              # 后台管理页 + 主题 + 头像 + 字体 + TV 网页 + 设计稿
│   │   ├── admin/        # 后台管理页面
│   │   ├── theme/        # 六套皮肤
│   │   ├── avatars/      # 头像
│   │   ├── fonts/        # 字体
│   │   ├── tv/           # TV 端网页
│   │   └── _demo/        # 冻结的设计稿与组件
│   └── native/           # 电视端 app/ 与手机端 app-mobile/ 的 Android 源码
├── distribution/         # 一键安装脚本、compose 模板、分发说明
├── contracts/            # openapi.json 接口契约快照
├── docs/                 # 现行文档（每类一份）
├── Logo/                 # 品牌资产
├── .forgejo/             # 内部 CI / 运维脚本 / runner guard（仅 Forgejo）
└── .github/workflows/    # tag 触发的 Release 与 GHCR 发布流水线
```

`mvp-backend` 是容器名 / compose service / health 字段值，不是目录名。

## 六、文档索引

| 文档 | 内容 |
| --- | --- |
| [docs/01-产品需求.md](docs/01-产品需求.md) | 功能范围与业务规则 |
| [docs/02-设计.md](docs/02-设计.md) | 视觉语言、组件与三端适配规范 |
| [docs/03-实施运维.md](docs/03-实施运维.md) | 部署、配置、备份、升级与发布 |
| [docs/04-资源与计划.md](docs/04-资源与计划.md) | 195 周学习计划与资源口径 |
| [distribution/README.md](distribution/README.md) | 分发与一键安装说明 |
| [contracts/openapi.json](contracts/openapi.json) | 接口契约快照 |
| [.forgejo/README.md](.forgejo/README.md) | 内部 CI / runner / Secrets 维护说明 |
| `frontend/web/theme/README-app.md` | 皮肤包编写说明 |
| `frontend/web/_demo/LOCKED.md` | 冻结的 demo 与组件 / 素材槽位 |

## 七、安全与隐私

- 媒体目录以**只读**方式挂载进容器，系统不会修改原始素材。
- 学习库、会话与备份都在本机 `./temporis/data/`，不上传云端。
- 管理台仅管理员可登录；写操作必须持有登录会话。
- 公开仓库不存放密钥、数据库、APK 等二进制交付物；正式包走 Releases，镜像走 GHCR。
