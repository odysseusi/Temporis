# 自己编译双端客户端

分发包 `source/frontend/native/` 里有完整 Android 源码。想自己编译（而不是用现成 APK）按下面来。

## 环境

- JDK 17（`JAVA_HOME` 指到 17 的安装目录）
- Android SDK：platform `android-35`、build-tools `35.0.0`、`platform-tools`
- 环境变量 `ANDROID_HOME` / `ANDROID_SDK_ROOT` 指向 SDK 根目录

## 签名密钥（自己生成，不共享）

1. 生成 keystore：
   ```bash
   keytool -genkeypair -v -keystore frontend/native/keys/temporis.jks \
     -alias temporis -keyalg RSA -keysize 2048 -validity 10000 \
     -storepass <你的store口令> -keypass <你的key口令>
   ```
2. 构建时传口令环境变量（不传会用 debug 签名，仅调试用）：
   ```bash
   export TEMPORIS_STORE_PWD=<你的store口令>
   export TEMPORIS_KEY_PWD=<你的key口令>
   ```

> 不需要原作者的签名证书。APK 签名只影响「谁能覆盖安装这个包」，不影响连接后端——后端只认 HTTP 接口。

## 编译

```bash
cd source/frontend/native
bash ./gradlew :app:assembleRelease :app-mobile:assembleRelease --no-daemon --console=plain
```

产物：
- TV：`app/build/outputs/apk/release/app-release.apk`
- 手机：`app-mobile/build/outputs/apk/release/app-mobile-release.apk`

## 版本号

当前正式版 v0.4.3：TV `versionCode=10`、手机 `versionCode=10`、`versionName="v0.4.3"`（在各自 `build.gradle.kts`）。自己编译改版本号记得三端（含后端 `/api/admin/health`）保持一致。

## 连后端

编译出来的 release 包默认服务地址仍是源码里的默认值，装上后请在 App 设置里改成你后端的实际 IP:8899（见 `apk/README.md`）。
