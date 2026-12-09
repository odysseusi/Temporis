# Temporis v0.3.0 分发安装说明

一整套家庭学习系统：一个后端服务 + 电视端 APK + 手机端 APK，素材放在你自己的 NAS/本地盘，学习数据不出内网。

---

## 一、准备

1. 一台 Linux 机器（物理机 / 虚拟机 / 小主机都行），**或**一台已装 Docker 的机器。
2. 一个放媒体资料的目录，例如 `/srv/temporis/media`，里面按四类建好子目录：
   ```
   /srv/temporis/media/
   ├── 1.0 Video/     # 学习视频（主线课程）
   ├── 2.0 Audio/     # 学习音频/听力
   ├── 3.0 Book/      # 绘本 PDF
   └── 4.0 Movie/     # 课外视频（可选，没有就留空目录）
   ```
   目录名可以不同，但**建议就按这个名字**，这样导入示例课表不用改路径；若不同，在课表 JSON 里把 `resource_ref` 写成你自己的实际路径即可。
3. 分发包（本目录的 tar.gz），已含后端源码 + 安装脚本；APK 在 `apk/`（若有）。

---

## 二、一键安装

### 方式 A：从 GitHub 拉镜像（推荐，无需源码）

一台装了 Docker + Compose v2 的机器上，只需下载一个脚本：

```bash
curl -fsSL https://raw.githubusercontent.com/odysseusi/Temporis/main/distribution/install-ghcr.sh -o install-ghcr.sh
chmod +x install-ghcr.sh
./install-ghcr.sh
```

按提示填媒体根目录、端口；脚本自动从 `ghcr.io/odysseusi/temporis` 拉镜像、写 `.env` 与 `compose.yaml`、起服务并做健康检查。首次启动后打开管理台按引导设置管理员账号。免交互：

```bash
MEDIA_DIR=/srv/temporis/media VERSION=v0.3.0 QUIET=1 ./install-ghcr.sh
```

默认安装到 `./temporis/`，数据在 `./temporis/data/`。升级只改 `.env` 的 `VERSION` 后执行：

```bash
cd temporis
docker compose --env-file .env -f compose.yaml pull
docker compose --env-file .env -f compose.yaml up -d
```

### 方式 B：用分发包本地构建（无外网镜像时）

```bash
tar -xzf temporis-v0.3.0-dist.tar.gz
cd temporis-v0.3.0-dist
chmod +x *.sh
./install.sh
```

按提示回答三件事：
- **安装模式**：`docker`（推荐，有 Docker 就用这个）或 `local`（没有 Docker，用 Python 直接跑）
- **媒体根目录**：第一步准备的绝对路径，如 `/srv/temporis/media`
- **端口 / 音箱**：端口默认 8899 回车即可；没有小爱音箱选 N

脚本会自动生成配置、建媒体目录骨架、起后端并做健康检查。看到 `health` 返回 `"version": "v0.3.0"` 就成功了。

### 免交互（写脚本批量装）

```bash
MODE=docker MEDIA_DIR=/srv/temporis/media QUIET=1 ./install.sh
```

### 想自己配

`install.sh` 生成的 `.env` 可参考 `.env.example`；改完重新跑对应安装脚本。

---

## 三、安装后配置（必做）

### 1. 双端 App 填服务地址

装上 `apk/` 里的 TV 和 Mobile 两个 APK（**两个都要装**）：

- 电视：设置页 →「服务地址」→ 填 `http://<后端IP>:8899`
- 手机：「我的」页 →「服务地址」→ 填同样地址

> 默认地址 `192.168.91.130:8899` 是原作者的内网，一定要改成你自己的后端 IP。

### 2. 导入课表

打开管理台 `http://<后端IP>:8899/admin/`，导入一份课表 JSON。

- 目录里有示例模板可参考：Docker 模式在 `source/backend/plans/`，如 `plan_template_minimal.json`、`plan_template_full.json`、`plan_example_all_types.json`
- 课表里的 `resource_ref` / `book_path` 要指向你真实存在的媒体文件；用示例模板时把路径前缀 `/vol00/HGST HTS541010A9E680/kids/` 替换成你的媒体根目录（local 模式）或保持原样（docker 模式已挂载映射）
- 导入后在 App 里选同一个档案（`profile_id`），才能看到任务

### 3. 档案

管理台可建多个档案（`profile_id`），每人一套进度。同一课表可导入给多个档案，不会报「版本已存在」。

### 4. 登录入口

访问 `http://<后端IP>:8899/` 会跳转到管理员登录页，首次打开时按引导创建管理员。手机网页端 `/admin/login-phone.html` 可注册即用，TV 网页端 `/admin/login-tv.html` 只登录；原生 App 启动强制登录。角色隔离在服务端执行，写操作需要登录会话。

### 5. 晨间播报（可选）

在管理台「音箱与播报」开启定时播报，设置时间、档案、音箱、音量与文案模板。模板一行一句，可用占位符：`{date}`、`{theme}`、`{words}`、`{review_words}`、`{tasks}`、`{reviews}`；占位符无值时整行跳过。页面会直接显示今日播报文案，保存时整段覆盖旧模板。

要让播报读出主题和单词，需要课表 JSON 含 `theme` / `words` / `review_words`。旧课表可用 `backend/scripts/enrich_plan_words.py` 从 xlsx 富化后重新导入。

---

## 四、两种模式的区别

| | Docker 模式（推荐） | 本地模式 |
|---|---|---|
| 前提 | 装了 Docker + compose 插件 | Python 3.11+，自动建 venv |
| 媒体 | 挂载你的目录到容器固定路径 | 直接读你的目录 |
| 运行 | `docker compose up -d`，容器名 `temporis` | systemd 服务 `temporis` 或 `./start.sh` |
| 端口 | 8899（可改） | 8899（可改） |
| 日志 | `docker logs temporis` | `journalctl -u temporis` 或 `data/backend.log` |
| 小爱音箱 | 支持（需在 .env 配账号） | 支持（同上） |

两种模式业务功能完全一致，选一个即可。

---

## 五、常用操作

```bash
# 健康检查
curl http://127.0.0.1:8899/api/admin/health

# Docker 模式
docker compose ps
docker compose logs -f
docker compose down          # 停服务，数据保留在 ./data

# 本地模式
systemctl status temporis
./start.sh                    # 手动前台启动
```

**备份**：学习库 `data/learning.db` 是最值钱的东西（课表、进度、复习、统计都在里面）。Docker 模式进容器跑 `python /app/scripts/backup_db.py`，或直接备份 `data/` 目录；本地模式同样备份 `data/learning.db`。

---

## 六、排错

| 现象 | 处理 |
|---|---|
| health 起不来 | 看日志（见上）；确认媒体目录存在且可读 |
| 视频/绘本 404 | 课表 `resource_ref` 路径不对；`GET /api/media/status` 看生效路径 |
| App 连不上 | 服务地址没改成后端 IP，或端口不对，或防火墙没放 8899 |
| 今日无任务 | 档案 `profile_id` 不对，或课表导入的 version 不是最新 |
| 封面不显示 | 缺 ffmpeg，装完后重新进页面 |
| 端口被占 | `install.sh` 时改端口，App 服务地址同步改 |

更多排错说明见仓库根目录 `README.md` 与 `distribution/docs/BUILD_CLIENT.md`；后端接口契约见 `contracts/openapi.json`。

---

## 七、客户端自己编译

用 `apk/` 里的现成包最省事；想自己编译见 `docs/BUILD_CLIENT.md`。源码在 `source/frontend/native/`。

---

一句话：**解压 → `./install.sh` 填媒体路径 → App 填服务地址 → 管理台导课表**，就能用。
