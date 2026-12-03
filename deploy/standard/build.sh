#!/bin/sh
# 用途：将 prepare.sh 准备好的 JAR 制成 ARM64 镜像、归档并导入 tiny-aio。
# 用法：sh deploy/standard/build.sh IMAGE_VERSION
# 前置：先构建 UI 模块、主前端、Maven JAR，再运行 prepare.sh；本脚本不编译源码。
# 依赖：Apple container；可用 TINY_MEDIA_DIR 指定镜像归档根目录。
# 已存在的版本归档拒绝覆盖；不会部署应用、迁移数据库或切换内核。
set -eu
base=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
version=${1:?Usage: build.sh IMAGE_VERSION}
case $version in *[!a-zA-Z0-9_.-]*|'') exit 1;; esac
media=${TINY_MEDIA_DIR:-/Users/bliu/code/sourceCode/tiny-aio-media}
bundle=$media/tiny-platform-$version
test ! -e "$bundle" || { echo 'Version archive already exists; use a new version.' >&2; exit 1; }
container build --cpus 2 --memory 2g --progress plain -f "$base/Containerfile.app" -t "tiny-platform-app:$version" "$base/.local/app"
container builder stop
# 先写临时归档；失败时只清理本次临时文件，不删除已有版本或数据库。
scratch=$(mktemp -d "$media/.tiny-platform.XXXXXX")
trap 'rm -f "$scratch/images.tar" "$scratch/images.json"; rmdir "$scratch"' 0
container image save --platform linux/arm64 -o "$scratch/images.tar" "tiny-platform-app:$version"
container image inspect "tiny-platform-app:$version" > "$scratch/images.json"
# 导入节点内 Kubernetes 使用的 containerd 命名空间，并补齐镜像规范名称。
container exec -i tiny-aio ctr -n k8s.io images import --local --platform linux/arm64 - < "$scratch/images.tar"
if ! container exec tiny-aio ctr -n k8s.io images list -q | grep -Fxq "docker.io/library/tiny-platform-app:$version"; then
    container exec tiny-aio ctr -n k8s.io images tag "tiny-platform-app:$version" "docker.io/library/tiny-platform-app:$version"
fi
mv "$scratch" "$bundle"
# 全部成功后将临时目录转为版本归档，取消退出清理。
trap - 0
echo "Images imported; local archive: $bundle"
