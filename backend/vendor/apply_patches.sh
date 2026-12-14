#!/bin/sh
# 把 vendor/patches/*.patch 应用到 vendor 原版源码（Docker 构建期执行）。
# 补丁路径基准为 backend/vendor/，所以 -d 指向本脚本所在目录。
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
cd "$HERE"
for patch in patches/*.patch; do
  [ -f "$patch" ] || continue
  echo "applying vendor patch: $patch"
  patch -p1 --forward --batch < "$patch"
done
echo "vendor patches applied"
