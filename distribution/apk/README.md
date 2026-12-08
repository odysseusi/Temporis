# 客户端 APK

本目录放两个已签名 APK（`apk/` 下的 `*.apk` 被 `.gitignore` 排除，不进源码包，需要单独附上）：

- `Temporis-TV-<时间>-release.apk` —— 电视端（Android TV）
- `Temporis-Mobile-<时间>-release.apk` —— 手机端

## 从哪里拿正式包

优先用 Forgejo Release 的 **v0.1.0** 正式包（需登录私有仓库）：
`http://192.168.91.130:3000/chiao/temporis-v010/releases/tag/v0.1.0`

把页面上的两个 APK 下载下来，放进本目录再分发。文件名里的 `<时间>` 是构建批次，以 Release 页面实际附件为准。

> 打包脚本 `build-dist.sh` 会自动从 `输出文档/APK/` 和当前目录收集 APK；如果没有，分发包里只有本说明，需手动补进去。

## 别人装上后要做的事

1. 安装 TV / Mobile 两个 APK（两个都要装，共用同一后端）。
2. 打开 App → 设置页（TV）/「我的」页（手机）→ 服务地址 → 填 `http://<后端IP>:8899`，保存即生效。
3. 管理台 `http://<后端IP>:8899/admin/` 导入课表 JSON，并在 App 里选同一档案（`profile_id`）。

> App 默认服务地址是 `http://192.168.91.130:8899`，这是原作者的内网地址，别人必须改成自己后端的 IP，否则连不上。

## 别人想自己编译客户端

源码在分发包的 `source/temporis-native/`，步骤见 `docs/BUILD_CLIENT.md`。自己编译用自己生成的签名密钥即可，不影响连后端（后端只认 HTTP 接口，不认 APK 签名）。
