#!/usr/bin/env bash
# 生成分发包 temporis-v0.1.1-dist.tar.gz
# 在仓库根目录的父级运行均可；用 git archive 导出干净源码（.gitignore 里的密钥/DB/APK 自动剔除）
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/.." && pwd)"
OUT_DIR="$REPO/输出文档/分发包"
STAGE="$(mktemp -d)/temporis-v0.1.1-dist"
PKG_NAME="temporis-v0.1.1-dist.tar.gz"
TAG="v0.1.1"

echo "仓库: $REPO"
echo "tag:  $TAG"

# 1. 确认 tag 存在
git -C "$REPO" rev-parse -q --verify "refs/tags/$TAG" >/dev/null \
  || { echo "缺少 tag $TAG" >&2; exit 1; }

# 2. 建 staging
mkdir -p "$STAGE/source" "$STAGE/apk" "$STAGE/docs"
git -C "$REPO" archive --format=tar "$TAG" | tar -x -C "$STAGE/source"

# 3. 拷安装脚本（用工作区最新版，不用 tag 里的旧版）
cp "$HERE/install.sh" "$HERE/install-docker.sh" "$HERE/install-local.sh" \
   "$HERE/compose.yaml" "$HERE/.env.example" "$HERE/README.md" "$STAGE/"
cp "$HERE/apk/README.md" "$STAGE/apk/"
cp "$HERE/docs/BUILD_CLIENT.md" "$STAGE/docs/"

# 4. 收 APK：只收本版本（文件名含 v0.1.1）的包，避免把旧版包误发给别人
#    优先 apk/ 目录，其次 输出文档/APK/；旧版一律不进分发包
APK_SRC="$HERE/apk"
APK_DST="$STAGE/apk"
found_tv=0; found_mob=0
for apk in "$APK_SRC"/*.apk "$REPO/输出文档/APK"/*.apk; do
  [ -f "$apk" ] || continue
  base="$(basename "$apk")"
  case "$base" in
    *v0.1.1*) ;;                       # 只认正式版文件名
    *) continue ;;
  esac
  case "$base" in
    *TV*|*[Tt]v*)   cp "$apk" "$APK_DST/"; found_tv=1 ;;
    *Mobile*|*[Mm]obile*|*[Aa]pp*) cp "$apk" "$APK_DST/"; found_mob=1 ;;
    *) cp "$apk" "$APK_DST/" ;;
  esac
done
if [ "$found_tv" -eq 0 ] || [ "$found_mob" -eq 0 ]; then
  echo "提示: 未收集齐 v0.1.1 的 TV / Mobile 两个 APK；"
  echo "      分发包 apk/ 里暂只有 README.md，请从 Release 下载正式包后手动放入再分发。"
fi

# 5. 打 tar.gz
mkdir -p "$OUT_DIR"
rm -f "$OUT_DIR/$PKG_NAME"
tar -czf "$OUT_DIR/$PKG_NAME" -C "$(dirname "$STAGE")" "$(basename "$STAGE")"

echo "完成: $OUT_DIR/$PKG_NAME ($(du -h "$OUT_DIR/$PKG_NAME" | cut -f1))"
echo "校验: tar -tzf '$OUT_DIR/$PKG_NAME' | head"
