#!/bin/sh
# vendor 源码为 Temporis 内化的裁剪版，所有修改已固化进源码本体，
# 不再有构建期补丁。此脚本保留为空操作，兼容既有 Dockerfile 调用点。
set -e
echo "vendor is source-of-truth (no build-time patches)"
