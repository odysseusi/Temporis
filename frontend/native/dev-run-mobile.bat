@echo off
chcp 65001 >nul
setlocal EnableDelayedExpansion

REM ===================================================================
REM Temporis 手机端桌面调试：编译 -> 找设备 -> 安装 -> 启动
REM 用法：
REM   dev-run-mobile.bat            编译并装到第一个可用设备（模拟器优先）
REM   dev-run-mobile.bat -e         只找模拟器
REM   dev-run-mobile.bat -d         只找真机
REM   dev-run-mobile.bat -s         跳过编译，只装现有 APK
REM ===================================================================

set "ROOT=%~dp0"
set "SDK=C:\Users\chiao\tv-reader-build\android-sdk"
set "ADB=%SDK%\platform-tools\adb.exe"
set "JAVA_HOME=C:\Users\chiao\tv-reader-build\jdk-17.0.21.1+2"
set "APK=%ROOT%app-mobile\build\outputs\apk\debug\app-mobile-debug.apk"
set "TMP=C:\temp\temporis-dev"
set "PKG=com.temporis.mobile"

if not exist "%TMP%" mkdir "%TMP%" >nul 2>&1

set "PREFER=any"
set "SKIP_BUILD=0"
for %%A in (%*) do (
    if /I "%%A"=="-e" set "PREFER=emu"
    if /I "%%A"=="-d" set "PREFER=device"
    if /I "%%A"=="-s" set "SKIP_BUILD=1"
)

if "%SKIP_BUILD%"=="0" (
    echo [1/4] 编译手机端...
    pushd "%ROOT%" >nul
    call gradlew.bat :app-mobile:assembleDebug --offline -q
    if errorlevel 1 (
        echo 编译失败，先修代码
        popd >nul
        exit /b 1
    )
    popd >nul
) else (
    echo [1/4] 跳过编译
)

if not exist "%APK%" (
    echo 找不到 APK：%APK%
    exit /b 1
)
REM PowerShell/adb 对中文路径支持差，先复制到纯 ASCII 临时路径
copy /Y "%APK%" "%TMP%\app-mobile.apk" >nul

echo [2/4] 查找设备...
"%ADB%" start-server >nul 2>&1
set "TARGET="
set "emu="
set "dev="
for /f "tokens=1,2" %%a in ('"%ADB%" devices ^| findstr /r "^emulator-[^ ]* *device$"') do set "emu=%%a"
for /f "tokens=1,2" %%a in ('"%ADB%" devices ^| findstr /r "^[^e][^ ]* *device$"') do set "dev=%%a"
for /f "tokens=1,2" %%a in ('"%ADB%" devices ^| findstr /r "^e[^m][^ ]* *device$"') do set "dev=%%a"

if "%PREFER%"=="emu" (
    set "TARGET=%emu%"
) else if "%PREFER%"=="device" (
    set "TARGET=%dev%"
) else (
    if defined emu (set "TARGET=%emu%") else (set "TARGET=%dev%")
)

if not defined TARGET (
    echo 没有找到设备。
    echo   - 模拟器：运行 start-emulator.bat 或在 Android Studio 启动 AVD
    echo   - 真机：插 USB 开调试，或 adb connect ^<手机IP^>:5555
    exit /b 1
)
echo       目标：%TARGET%

echo [3/4] 安装 APK（保留数据）...
"%ADB%" -s %TARGET% install -r "%TMP%\app-mobile.apk"
if errorlevel 1 (
    echo 安装失败
    exit /b 1
)

echo [4/4] 启动 App...
"%ADB%" -s %TARGET% shell am start -n %PKG%/com.temporis.mobile.MainActivity
echo 完成。看日志：
echo   "%ADB%" -s %TARGET% logcat -s AndroidRuntime:E Temporis:*
endlocal
