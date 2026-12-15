# xiaomusic 0.6.1 内化源码（vendor）

xiaomusic 上游已停止维护。**本项目以 0.6.1 为最终冻结版本**，将源码纳入本仓库，
作为 Temporis 系统的一部分维护，不再从 PyPI 安装。

## 目录结构

- `xiaomusic/` — xiaomusic 0.6.1 官方 wheel 原版源码（LF 换行），**不含任何本地改动**。
- `plugins/` — 官方 wheel 自带的示例插件，原版。
- `patches/` — 本项目在真机验证后累积的补丁，统一为 unified diff（路径基准为 `backend/vendor/`）。
- `apply_patches.sh` — 构建时把 `patches/*.patch` 应用到 vendor 源码。
- `LICENSE` — 上游许可证。

## 补丁清单

| 补丁 | 目标 | 改动原因 |
| --- | --- | --- |
| `music_library.patch` | `xiaomusic/music_library.py` | `try_save_tag_cache` 加 10 秒节流，避免 2 万首曲库逐首写盘导致 CPU 95% |
| `md-js.patch` | `static/default/md.js` | `fillSelectOptions` 限 800 项 + 原生转义，避免默认主题渲染数万个 `<option>` 卡死 |
| `default-index-html.patch` | `static/default/index.html` | `md.js` 加版本号参数破浏览器缓存 |
| `tailwind-api-js.patch` | `static/tailwind/api.js` | `getMusicList` 加 Promise 缓存，避免首页重复拉 6.5MB 列表 |
| `tailwind-index-html.patch` | `static/tailwind/index.html` | 首屏限 800 首 + 详情查找 Map 化，避免 O(n²) 卡顿 |

这些补丁源于 dev 环境约 2 万首曲库的真机验证，已在生产镜像中运行。

## 铁律（务必遵守）

1. **绝不在 `xiaomusic/` 原版源码里直接改认证相关文件**（`auth.py` / `xiaomusic.py` /
   `qrcode_login.py` 等）。曾因补丁破坏原生扫码登录流程，导致设备列表归零且无法恢复。
2. 任何新改动都写成 `patches/*.patch`，并在此表登记；构建时由 `apply_patches.sh` 应用。
3. 上游已停更，原则上**不升级版本**。如有安全补丁必须升级，需重新生成全部 patch 并全量回归。

## 重建补丁的方法

从 PyPI 下载 `xiaomusic==0.6.1` wheel，解压后与原版对比：

```sh
python -c "import zipfile; zipfile.ZipFile('xiaomusic-0.6.1-py3-none-any.whl').extractall('/tmp/xm')"
diff -u /tmp/xm/xiaomusic/<file> backend/vendor/xiaomusic/<file> > backend/vendor/patches/<name>.patch
```

生成 patch 前先把两边换行符统一为 LF，避免产生整文件级别的伪 diff。
