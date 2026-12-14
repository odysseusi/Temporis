@echo off
chcp 65001 >nul
set "SDK=C:\Users\chiao\tv-reader-build\android-sdk"
echo 启动 Android 15 模拟器 TemporisPhone...
echo 开机后运行 dev-run-mobile.bat 即可编译+安装+启动
"%SDK%\emulator\emulator.exe" -avd TemporisPhone -no-snapshot -gpu swiftshader_indirect -memory 2048
