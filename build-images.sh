#!/usr/bin/env bash
# 生产镜像安装包：校验镜像与提交，导出带校验和的离线部署包。
set -euo pipefail

if [ -z "${BASH_VERSION:-}" ]; then
  printf "请使用 bash 运行：./%s\n" "$(basename "$0")" >&2
  exit 1
fi

ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

usage() {
  cat <<'EOF'
用法：
  ./build-images.sh                    使用已构建的镜像生成离线部署包
  ./build-images.sh --build           先构建 Horizon 与业务镜像，再生成离线部署包
  ./build-images.sh --output <目录>   指定输出目录，默认 $HOME/Downloads

要求：
  - Docker 服务端可用，且与目标机平台一致
  - Node.js 24.7 或更新的 24.x
  - PDA_HORIZON_REF 指向 40 位 Horizon 提交号
  - 部署配置与构建源码已提交；工作区有未提交改动时脚本会停止

产物：
  pda-horizon-fusion-<平台>.tar.gz
  pda-horizon-fusion-<平台>.tar.gz.sha256

把这两个文件交给接收方；接收方解压后运行 ./install.sh --images .。
EOF
}

die() {
  printf '构建失败：%s\n' "$*" >&2
  exit 1
}

need_value() {
  [ "$#" -ge 2 ] && [ -n "$2" ] || die "$1 需要一个值"
}

output="${HOME}/Downloads"
build=0

while [ "$#" -gt 0 ]; do
  case "$1" in
    --build)
      build=1
      shift
      ;;
    --output)
      need_value "$@"
      output="$2"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      die "未知参数：$1（用 --help 查看用法）"
      ;;
  esac
done

command -v node >/dev/null 2>&1 || die "未找到 node，请先安装 Node.js 24.7 或更新的 24.x"
command -v docker >/dev/null 2>&1 || die "未找到 docker，请先启动 Docker"
node -e 'const [maj, min] = process.versions.node.split(".").map(Number);
  if (!(maj > 24 || (maj === 24 && min >= 7))) {
    console.error(`需要 Node.js 24.7 或更新的 24.x，当前为 ${process.versions.node}`); process.exit(1);
  }' || die "Node.js 版本不满足要求"
docker info >/dev/null 2>&1 || die "Docker 服务端不可用"
docker compose version >/dev/null 2>&1 || die "未找到 docker compose 插件"
[ -n "${PDA_HORIZON_REF:-}" ] || die "需要 PDA_HORIZON_REF（40 位 Horizon 提交号）"

if [ -z "${PDA_HORIZON_REPO:-}" ] && [ -z "${PDA_HORIZON_CHECKOUT:-}" ]; then
  export PDA_HORIZON_REPO="https://github.com/quejianxin/skywalking-horizon-ui-pda.git"
fi

mkdir -p "$output"

printf '检查部署仓提交…\n'
if ! node --input-type=module -e "import { projectRevision } from './deploy/project-source.mjs';
  try { projectRevision(); } catch (error) { console.error(error.message); process.exit(1); }"; then
  die "部署仓状态检查未通过；请使用干净的交付提交"
fi

printf 'Docker 平台：%s\n' "$(docker version --format '{{.Server.Os}}/{{.Server.Arch}}')"

if [ "$build" -eq 1 ]; then
  printf '\n[1/3] 构建 Horizon 镜像…\n'
  node deploy/horizon-source.mjs
  printf '\n[2/3] 构建业务镜像并启动验证…\n'
  node deploy/local.mjs
  printf '\n[3/3] 导出离线部署包…\n'
else
  image="$(node --input-type=module -e "import { HORIZON_IMAGE } from './deploy/release-images.mjs'; process.stdout.write(HORIZON_IMAGE)")"
  docker image inspect "$image" >/dev/null 2>&1 \
    || die "未找到 $image；请先运行 node deploy/horizon-source.mjs，或加 --build 自动构建"
  printf '\n使用已有镜像导出离线部署包…\n'
fi

mkdir -p "$output"
node deploy/package.mjs "$output"

archive="$(ls -1t "$output"/pda-horizon-fusion-*.tar.gz 2>/dev/null | head -n 1 || true)"
[ -n "$archive" ] || die "未找到刚生成的部署包"
printf '\n完成。请把以下两个文件一起交付给接收方：\n'
printf '  %s\n' "$archive"
printf '  %s.sha256\n' "$archive"
printf '\n接收方解压后执行：\n'
printf '  ./install.sh --images .\n'
