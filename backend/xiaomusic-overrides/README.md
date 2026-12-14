# xiaomusic 前端/性能补丁覆盖

这些文件用于覆盖 `pip install xiaomusic==0.6.1` 安装到
`/usr/local/lib/python3.13/site-packages/xiaomusic/` 下的同名文件，
由 `backend/Dockerfile` 在构建镜像时 COPY 覆盖。

原因：xiaomusic 0.6.1 原生实现对本项目的大曲库（约 2 万首）不友好，
真机验证时浏览器卡死、索引期 CPU 95%。以下改动已在本项目 dev 环境
长时间验证，固化进镜像避免重建容器后补丁丢失。

| 文件 | 覆盖目标 | 改动 |
| --- | --- | --- |
| `md.js` | `static/default/md.js` | `fillSelectOptions` 加 MAX_OPTIONS=800 截断 + 原生转义替代逐项 jQuery DOM |
| `default-index.html` | `static/default/index.html` | `md.js` 加版本号参数破浏览器缓存 |
| `tailwind-index.html` | `static/tailwind/index.html` | 首屏歌曲 MAX_SONGS=800 截断 + 详情查找 Map 化（避免 O(n²)） |
| `tailwind-api.js` | `static/tailwind/api.js` | `getMusicList` 请求加 Promise 缓存，避免首页重复拉 2 万首 |
| `music_library.py` | `music_library.py` | `try_save_tag_cache` 加 10 秒节流，避免大曲库逐首写盘 |

维护提示：升级 xiaomusic 版本时，需基于新版本同名文件重新打上述补丁，
并重新验证，不要直接沿用本目录文件。
