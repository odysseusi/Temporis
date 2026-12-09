# Temporis

> **Learn in rhythm, grow with time.**
> 学习遵循时序节奏，与时间一同生长。

**Temporis** 是一套全本地部署的家庭学习系统。以英语学习为起点，把「学什么、看哪集、哪天休息」交给人的一次编排，把「何时复习、漏学怎么补、每天播什么」交给系统自动执行。

名字源自拉丁语 *temporis*（时序、光阴）：学习不是零散任务堆积，而是一条有节奏的时间线——课表编排新课，间隔引擎安排复习，漏学任务自动顺延。素材留在家里，内容在电视与手机之间流转，声音通过智能音箱落到生活中。现行学习计划覆盖 2026.12–2030.09 共 195 周（约 3.75 年），课表可随时重新编排。

## 核心能力

- **课表驱动**：导入一份课表 JSON，自动展开为每日任务；默认从导入当天起按中国工作日排程，跳过周末与法定假日、遵守调休补班。
- **间隔复习与自愈**：内置 1 / 2 / 4 / 7 / 15 / 30 / 60 / 120 天复习序列，按「记得 / 模糊 / 忘记」调整；「已会跳过」进入 7 / 30 / 120 天长期复习池，并将后续新学任务整体前移一天。漏学按容量顺延、机动日、自动延期三级策略处理。
- **本地素材库**：四类媒体路径独立配置、后台可视化修改、保存即生效；媒体目录只读挂载，学习数据不出内网。

| 类别 | 内容 |
| --- | --- |
| 学习视频 | 主线课程视频，含真实抽帧封面、断点续播 |
| 学习音频 | 听力素材，按集匹配封面与有效时长判定完成 |
| 学习绘本 | PDF 绘本，内嵌阅读器，按有效页占比与停留时长判定 |
| 课外视频 | 自由观看的扩展内容 |

- **双端播放**：电视端 Android TV APK（遥控器焦点导航、4K、全屏）与手机端 APK（storybook / paper / forest / night / cocoa / ocean 六套皮肤，今日计划 / 日历 / 记录 / 个人中心），共用同一后端，进度实时同步。
- **音箱联动**：内置 Songloft 协议适配层，可把音频推送到小爱生态音箱，支持播放组、音量与状态回读；不需要可关闭。
- **账号隔离**：手机 / TV / 后台三个网页登录入口，注册即用、角色隔离、首启引导设置管理员；原生 App 启动强制登录。

一句话记住：**本地文件管媒体，Temporis 管学习，规则只在后端。**

## 系统组成

| 组件 | 技术 | 说明 |
| --- | --- | --- |
| 后端服务 | FastAPI + SQLite | 规则引擎、任务编排、进度与复习、媒体流、音箱控制 |
| 部署 | Docker 单容器 | 后端 + 管理台静态页；Songloft 同容器运行 |
| 电视端 | Kotlin + Jetpack Compose | Android TV 应用 |
| 手机端 | Kotlin + Jetpack Compose | Android 应用 |
| 媒体存储 | 本地目录 / NAS 只读挂载 | 视频、音频、绘本、课外素材 |

当前正式版本：**v0.1.1**。后端 `APP_VERSION`、两端 `versionName`、`contracts/openapi.json` 的 `info.version` 与 GHCR 镜像 tag 均为 `v0.1.1`。

## 快速开始

已有 Docker 的 Linux 机器 + 一个媒体目录，最快三步：

```bash
# 1) 准备媒体目录
mkdir -p /srv/temporis/media/{1.0\ Video,2.0\ Audio,3.0\ Book,4.0\ Movie}

# 2) 一键拉 GHCR 镜像并启动后端
curl -fsSL https://raw.githubusercontent.com/odysseusi/Temporis/main/distribution/install-ghcr.sh -o install-ghcr.sh
chmod +x install-ghcr.sh
./install-ghcr.sh

# 3) 从 Releases 下载 TV / Mobile 两个 APK 安装，App 里填服务地址
#    http://<后端IP>:8899
# 然后打开管理台 http://<后端IP>:8899/admin/ 设置管理员、导入课表
```

看到 `http://<后端IP>:8899/api/admin/health` 返回 `"version": "v0.1.1"` 即安装成功。

---

## 安装与部署

### 准备媒体目录

在一台 Linux 机器上准备一个绝对路径，例如 `/srv/temporis/media`，按四类建子目录：

```
/srv/temporis/media/
├── 1.0 Video/     # 学习视频（主线课程）
├── 2.0 Audio/     # 学习音频 / 听力
├── 3.0 Book/      # 绘本 PDF
└── 4.0 Movie/     # 课外视频（没有就留空）
```

目录名可以不同，但建议保持一致。安装脚本会把这个目录**只读挂载**到容器内固定路径 `/vol00/HGST HTS541010A9E680/kids`。课表 JSON 里的 `resource_ref` / `book_path` 要写**容器内路径**，不要把宿主机路径写进课表，否则 App 会找不到文件。

### 方式 A：GHCR 一键安装（推荐）

无需 clone 仓库，只需一个脚本。它会自动拉取 `ghcr.io/odysseusi/temporis`、生成 `.env` 与 `compose.yaml`、建媒体目录骨架、启动服务并做健康检查。

```bash
curl -fsSL https://raw.githubusercontent.com/odysseusi/Temporis/main/distribution/install-ghcr.sh -o install-ghcr.sh
chmod +x install-ghcr.sh
./install-ghcr.sh
```

按提示填写：媒体根目录绝对路径、镜像版本（回车用 `latest`，锁定版本填 `v0.1.1`）、HTTP 端口（默认 `8899`）、管理台令牌（内网可信可留空；新安装走账号登录，不需要令牌）、小爱音箱联动（不需要回车选 N）。

免交互批量安装：

```bash
MEDIA_DIR=/srv/temporis/media VERSION=v0.1.1 QUIET=1 ./install-ghcr.sh
```

可用参数：`--version`、`--dir`（安装目录，默认 `./temporis`）、`--media-dir`、`--port`、`--token`、`--quiet`。安装后文件布局：

```
./temporis/
├── .env           # 端口、版本、媒体目录、令牌等
├── compose.yaml   # 由 GHCR 镜像启动的 compose 配置
└── data/          # 学习库、令牌、备份（升级不丢）
```

镜像是公开的，拉取不需要登录 GitHub：

```bash
docker pull ghcr.io/odysseusi/temporis:v0.1.1
docker pull ghcr.io/odysseusi/temporis:latest
```

### 方式 B：手动用镜像启动

已 clone 仓库时可直接使用分发模板：

```bash
git clone https://github.com/odysseusi/Temporis.git
cd Temporis/distribution
cp compose-ghcr.yaml compose.yaml
cat > .env <<'EOF'
VERSION=v0.1.1
MEDIA_DIR=/srv/temporis/media
HTTP_PORT=8899
EOF
docker compose --env-file .env -f compose.yaml pull
docker compose --env-file .env -f compose.yaml up -d
```

完整环境变量见 `distribution/.env.example` 与 `distribution/README.md`。

### 方式 C：从源码构建（无镜像 / 离线环境）

仓库自带 `backend/Dockerfile`，本地构建不依赖 GHCR：

```bash
git clone https://github.com/odysseusi/Temporis.git
cd Temporis/distribution
chmod +x install.sh install-docker.sh install-local.sh
./install.sh --mode docker       # 或 --mode local（Python 直接跑，无需 Docker）
```

适合内网隔离、需要改代码或想审计镜像内容的场景。

### 验证安装

```bash
curl http://127.0.0.1:8899/api/admin/health
# 期望：{"ok": true, "service": "mvp-backend", "version": "v0.1.1", "admin_auth": false}

docker compose -f temporis/compose.yaml ps
docker compose -f temporis/compose.yaml logs -f
```

`/api/admin/health` 是公开的，健康接口正常不代表写接口鉴权也通过。

---

## 首次配置

### 安装客户端

从 GitHub Releases 下载正式包：

```
https://github.com/odysseusi/Temporis/releases/tag/v0.1.1
```

- `Temporis-TV-<构建时间>-release.apk` — 电视端
- `Temporis-Mobile-<构建时间>-release.apk` — 手机端
- `SHA256SUMS.txt` — 校验文件

```bash
sha256sum -c SHA256SUMS.txt --ignore-missing
```

两端安装后分别设置服务地址：电视「设置页 → 服务地址」、手机「我的 → 服务地址」，都填 `http://<后端IP>:8899`。APK 使用正式签名证书 `CN=Temporis TV Reader`（SHA-256 `4bb1dea7…4024f`），可直接覆盖安装。

### 账号登录

打开 `http://<后端IP>:8899/` 会**强制跳转到管理员登录页** `/admin/login-admin.html`；未登录时 `/admin/` 也会回到登录页。设置管理员或登录成功后直接进入 `/admin/`。

三个网页入口：

- `/admin/login-phone.html`：手机端，可注册（账号 / 密码 / 重新输入密码），**注册即用，不需要管理员审核**；
- `/admin/login-tv.html`：TV 端，只登录，与手机共用普通账号；
- `/admin/login-admin.html`：后台管理，**仅管理员**登录，无公开注册入口。

管理员账号**首次打开后台登录页时引导设置**，成功后入口永久关闭；服务端保证最多一个管理员。若不希望内网其他人抢先设置，可在后端配置 `TEMPORIS_SETUP_TOKEN`，首启表单会多出「设置口令」一栏。无页面环境下可用脚本初始化或应急改密：

```bash
docker compose exec mvp-backend python3 scripts/create_admin.py \
  --username admin --password '换成强密码'
```

也可设置 `TEMPORIS_ADMIN_USER` / `TEMPORIS_ADMIN_PASSWORD` 后执行脚本；重复执行同一账号是改密，不会重复建号。

原生手机 / TV App 已接入登录：启动先验证会话，未登录只显示登录页（手机可注册、TV 只登录），登录后才能进主界面，「我的 / 系统设置」中可退出。角色隔离在服务端执行：管理员账号不能登录手机 / TV，普通账号不能登录后台；普通用户会话强制绑定自己的 `profile_id`，请求里带别人的 `profile_id` 也会被忽略。登录状态用 HttpOnly Cookie 保存（默认 7 天）；全站 HTTPS 时可设 `TEMPORIS_COOKIE_SECURE=1`。

`X-Admin-Token` 通道作为兼容保留，新安装不需要填写；令牌文件位于 `./temporis/data/admin_token.txt`（容器内 `/app/data/admin_token.txt`）。已接入登录的客户端无需填写令牌。

### 导入课表

打开管理台 `http://<后端IP>:8899/admin/`，在「课表管理」导入 JSON。仓库模板：

```
backend/plans/plan_template_minimal.json
backend/plans/plan_template_full.json
backend/plans/plan_example_all_types.json
```

要点：

- `resource_ref` / `book_path` 用上文的**容器内路径**；
- 一个课表有 `profile_id` 和 `version`，同一课表可导入给多个档案，不会报「版本已存在」；
- 导入后 App 里要选同一个 `profile_id` 才能看到任务。

**排程日期（默认开启「从导入当天排程」）**：无需在 JSON 里规定具体日期，程序按 `days` 顺序从导入当天起依次排到工作日——

- 周六、周日自动跳过；
- 国家法定假日自动跳过（元旦、春节、清明、劳动节、端午、中秋、国庆等）；
- 按国务院调休规定排课：补班的周末算工作日；法定假日即便落在工作日也跳过；
- 跳过的日期写入休息日列表，日历、顺延和前移逻辑一致处理；
- JSON 里的 `start_date` / `end_date` / `rest_dates` / `hard_deadline` 和每一天的 `date` 会被忽略，**课表文件无需修改**，`end_date` 由实际排程结果自动算出。

节假日数据来自 `chinese-calendar`（覆盖 2004–2027，随后端镜像安装）。每年 11 月国务院公布次年安排后升级该依赖即可；库缺失或年份超范围时降级为「周一至周五」排课，不会阻断导入。需要精确指定某一天时，把开关关掉回到固定日期导入（使用每个 `day.date`，并要求填写开始 / 结束日期、休息日不排任务）。

管理台可建多个档案，每人一套进度。导入新版本前先确认当前档案，避免覆盖正在使用的计划。

---

## 日常使用

- **今日计划**：展开当天新学与复习任务，视频 / 音频 / 绘本点击即播 / 即读。
- **日历**：按天查看任务安排。
- **复习反馈**：记得 / 模糊 / 忘记会调整后续间隔。
- **已会跳过**：确认已掌握的单词点「跳过」，进入 7 / 30 / 120 天长期复习池；后续新学任务整体前移一天，其他复习不动。

管理台常用功能：

| 功能 | 位置 | 说明 |
| --- | --- | --- |
| 媒体路径 | 系统与服务 | 四类根目录可视化修改，保存即生效 |
| 课表导入 | 课表管理 | 导入 / 更新 JSON 课表 |
| 格式化课表 | 课表维护 | 一次清空课表与复习计划（会先备份数据库） |
| 课表锁 | 课表维护 | 一键锁定后，导入 / 重算 / 延期 / 进度等写操作被拒绝（HTTP 423） |

锁定适合计划定稿后防误触；要再改先在管理台解锁。

---

## 运维

### 备份

最值钱的是 `data/learning.db`（课表、进度、复习、统计都在里面）：

```bash
# 方式 1：直接备份目录
tar -czf temporis-data-$(date +%F).tar.gz ./temporis/data

# 方式 2：容器内脚本备份到 /app/data/backups
docker compose -f ./temporis/compose.yaml exec -T mvp-backend \
  python /app/scripts/backup_db.py
```

格式化课表操作前系统也会自动备份数据库。

### 升级

镜像版本与版本号绑定，升级不碰数据：

```bash
cd temporis
sed -i 's/^VERSION=.*/VERSION=0.1.1/' .env    # 换成目标版本
docker compose --env-file .env -f compose.yaml pull
docker compose --env-file .env -f compose.yaml up -d
curl http://127.0.0.1:8899/api/admin/health
```

客户端 APK 从对应 tag 的 Release 下载后覆盖安装即可。**前端（手机 / TV APK）与后端生产环境必须同步更新**，不允许只出包不改后端，也不允许只热补丁后端而不更新客户端。

### 常用命令

```bash
# 在 ./temporis 目录下
docker compose --env-file .env -f compose.yaml ps
docker compose --env-file .env -f compose.yaml logs -f
docker compose --env-file .env -f compose.yaml down      # 停服务，数据保留
docker compose --env-file .env -f compose.yaml restart
```

### 排错

| 现象 | 处理 |
| --- | --- |
| health 起不来 | 看 `logs -f`；确认媒体目录存在且可读 |
| 写接口 401 | 登录会话失效，或管理台令牌不是当前 `data/admin_token.txt` 内容 |
| 写接口 423 | 课表被锁定，去管理台「课表维护」解锁 |
| 视频 / 绘本 404 | 课表 `resource_ref` 路径不对；`GET /api/media/status` 看生效路径 |
| App 连不上 | 服务地址没改成后端 IP、端口不对，或防火墙没放 8899 |
| 今日无任务 | `profile_id` 不对，或导入的课表版本不是最新 |
| 封面不显示 | 缺 ffmpeg，重装后重新进页面 |
| 端口被占 | 改 `.env` 的 `HTTP_PORT`，App 服务地址同步改 |

---

## 开发与发布

### 仓库分工

- **Forgejo（内部主库）**：`http://forgejo.lan/chiao/temporis`。日常只推这里；`.forgejo/` 下的 CI、运维脚本和 guard 服务只在 Forgejo 保留。
- **GitHub（公开镜像）**：`https://github.com/odysseusi/Temporis`。由 Forgejo 单向同步公开文件，再触发 GitHub Actions 发版。

Forgejo Actions：

| 事件 | 行为 |
| --- | --- |
| push 到 `main` | 构建双端 release 包 → 覆盖滚动预发布 `ci-latest`；后端 pytest / ruff 检查；同步干净提交到 GitHub |
| push tag `v*` | 构建双端 release 包 → 挂到该 tag 的 Release；同步 tag 到 GitHub |
| 手动触发 | 同 `main`；注意手动触发的 `ref_type` 是 branch，不会出正式 Release |

正式版必须推送真实 tag：

```bash
git add -A && git commit -m "改动说明"
git push origin main

git tag -a v0.1.1 -m "发版说明"
git push origin v0.1.1
```

若远端 tag 已存在且需要重触发 CI，先 `git push origin :refs/tags/v0.1.1` 删除再推（直接推会显示 up-to-date 而不触发事件）。

### 本地开发

```bash
git clone http://forgejo.lan/chiao/temporis.git
cd temporis

# 后端测试（已装依赖时）
cd backend && python -m pytest -q

# 双端 APK
cd ../frontend/native
./gradlew :app:assembleRelease :app-mobile:assembleRelease
```

接口契约快照在 `contracts/openapi.json`。CI runner 上预装了 Android 构建工具链；本地开发需要 JDK 17、Android SDK 35 与 build-tools 35.0.0。

### 自动发布

Forgejo 同步 tag 到 GitHub 后，`.github/workflows/release.yml` 自动：

1. 校验 tag 与后端 `APP_VERSION`、TV / 手机 `versionName` 一致；
2. 构建双端正式签名 APK，校验签名证书指纹；
3. 构建后端镜像并推送到 GHCR：`<版本号>` 与 `latest`；
4. 创建 GitHub Release，上传 APK 与 `SHA256SUMS.txt`。

GitHub 仓库需配置 3 个 Secrets：`KEYSTORE_B64`、`TEMPORIS_STORE_PWD`、`TEMPORIS_KEY_PWD`（`GITHUB_TOKEN` 由 Actions 自动提供，需 `contents: write` / `packages: write`）。Forgejo 仓库还需 `GH_PAT`（GitHub PAT，供同步使用）与上述 3 个签名 Secrets。

发布地址：

- Forgejo Release：`https://forgejo.lan/chiao/temporis/releases/tag/v0.1.1`
- GitHub Release：`https://github.com/odysseusi/Temporis/releases/tag/v0.1.1`
- GHCR：`ghcr.io/odysseusi/temporis:v0.1.1`、`:latest`

### 版本约定

采用 SemVer（`MAJOR.MINOR.PATCH`），版本号统一为三段数字，tag 为 `vX.Y.Z`。

| 变更类型 | 递增位 | 示例 |
| --- | --- | --- |
| 向后兼容的 bug 修复、文档、CI、重构 | PATCH | `v0.1.1` → `v0.1.2` |
| 新增向后兼容功能，或 0.x 阶段的不兼容变更 | MINOR | `v0.1.1` → `v0.2.0` |
| 进入 1.0 或重大架构变更 | MAJOR | → `v1.0.0` |

切版时三端必须同步：后端 `backend/app/state.py` 的 `APP_VERSION`、TV / 手机各自 `build.gradle.kts` 的 `versionName`、`contracts/openapi.json` 的 `info.version`、compose 镜像 tag、CI Release 说明；`versionCode` 两端各自递增（当前均为 `1`）。后续改动先在 `main` 验证，拍板后统一切版本号并打 `v*` tag。

当前基线为 v0.1.1：账号密码登录（手机 / TV / 后台三页、注册即用、角色隔离、首启设置管理员）、原生 App 启动强制登录、后端根路径直达登录页、课表导入从导入当天起按中国工作日自动排程（跳过周末与法定假日、按国家调休补班）。Forgejo 上的 `ci-latest` 滚动预发布持续可用。

---

## 目录结构

仓库内前后端按职责分为两大目录，业务上完全分离，但共用同一版本号、同一镜像与同一套发布流水线。

```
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
├── Logo/                 # 品牌资产（定稿图标源文件，不得改大小）
├── .forgejo/             # 内部 CI / 运维脚本 / runner guard（仅 Forgejo）
└── .github/workflows/    # tag 触发的 Release 与 GHCR 发布流水线
```

构建时以仓库根为 context，Dockerfile 将 `frontend/web` 组装进后端镜像的 `app/static`，页面 URL（`/admin/`、`/theme/` 等）保持不变；本地开发时后端自动回退读取 `frontend/web` 源码目录。

## 文档索引

| 文档 | 内容 |
| --- | --- |
| [docs/01-产品需求.md](docs/01-产品需求.md) | 功能范围与业务规则 |
| [docs/02-设计.md](docs/02-设计.md) | 视觉语言、组件与三端适配规范 |
| [docs/03-实施运维.md](docs/03-实施运维.md) | 部署、配置、备份与发布 |
| [docs/04-资源与计划.md](docs/04-资源与计划.md) | 195 周学习计划与资源口径 |
| [distribution/README.md](distribution/README.md) | 分发与一键安装说明 |
| [contracts/openapi.json](contracts/openapi.json) | 接口契约快照 |
| [.forgejo/README.md](.forgejo/README.md) | 内部 CI / runner / Secrets 维护说明 |
| `frontend/web/theme/README-app.md` | 皮肤包编写说明 |
| `frontend/web/_demo/LOCKED.md` | 冻结的 demo 与组件 / 素材槽位 |

品牌资产定稿见 `Logo/` 内图标源文件与各尺寸 PNG；双端 mipmap 参数已固化在 `frontend/native/app*/src/main/res/` 中。

## 安全与隐私

- 媒体目录以**只读**方式挂载进容器，系统不会修改原始素材。
- 学习库、令牌、备份都在本机 `./temporis/data/`，不上传云端。
- 管理台仅管理员可登录；`X-Admin-Token` 兼容通道建议仅在可信内网使用，并给管理台设置随机令牌。
- 公开仓库不存放密钥、数据库、APK 等二进制交付物；正式包走 Releases，镜像走 GHCR。
