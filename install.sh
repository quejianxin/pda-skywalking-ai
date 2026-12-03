#!/usr/bin/env bash
# 一键安装 Horizon 融合栈：自动选择离线镜像或 Git 源码模式，启动后等待健康检查。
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
  ./install.sh --images <目录>          使用已解压的离线镜像目录安装
  ./install.sh --source                 使用 Git 源码构建并安装
  ./install.sh                          自动识别当前目录的 images.json 或源码环境变量

可选参数：
  --instance <名称>   多套实例名（小写字母、数字、连字符，最多 20 字符）
  --port <端口>       Horizon 本机端口，默认 18081
  -h, --help          显示本帮助

源码模式需要：
  PDA_HORIZON_REF                   Horizon 40 位提交号
  PDA_HORIZON_REPO                  可访问的 Horizon Git 地址
  或 PDA_HORIZON_CHECKOUT           已有的 Horizon Git 检出绝对路径

示例：
  ./install.sh --images ./pda-horizon-fusion-arm64
  PDA_HORIZON_REPO=https://github.com/you/skywalking-horizon-ui-pda.git \
    PDA_HORIZON_REF=<40 位提交> ./install.sh --source
EOF
}

die() {
  printf '安装失败：%s\n' "$*" >&2
  exit 1
}

need_value() {
  [ "$#" -ge 2 ] && [ -n "$2" ] || die "$1 需要一个值"
}

mode=""
images_dir=""
instance="${PDA_HORIZON_INSTANCE:-}"
port="${PDA_HORIZON_HORIZON_PORT:-18081}"

while [ "$#" -gt 0 ]; do
  case "$1" in
    --images)
      need_value "$@"
      mode="images"
      images_dir="$2"
      shift 2
      ;;
    --source)
      mode="source"
      shift
      ;;
    --instance)
      need_value "$@"
      instance="$2"
      shift 2
      ;;
    --port)
      need_value "$@"
      port="$2"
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

if [ -z "$mode" ]; then
  if [ -f "$ROOT/images.json" ]; then
    mode="images"
    images_dir="$ROOT"
  elif [ -n "${PDA_HORIZON_REF:-}" ] && { [ -n "${PDA_HORIZON_REPO:-}" ] || [ -n "${PDA_HORIZON_CHECKOUT:-}" ]; }; then
    mode="source"
  else
    usage >&2
    die "无法判断安装方式：请指定 --images 或 --source"
  fi
fi

if [ -n "$instance" ] && ! [[ "$instance" =~ ^[a-z0-9][a-z0-9-]{0,19}$ ]]; then
  die "实例名只能包含小写字母、数字和连字符，首字符不能为连字符，最多 20 字符"
fi
if ! [[ "$port" =~ ^[0-9]{1,5}$ ]] || [ "$port" -lt 1 ] || [ "$port" -gt 65535 ]; then
  die "端口必须是 1-65535 的整数"
fi

command -v node >/dev/null 2>&1 || die "未找到 node，请先安装 Node.js 24.7 或更新的 24.x"
command -v docker >/dev/null 2>&1 || die "未找到 docker，请先启动 Docker 并确认当前 context 指向本机"
node -e 'const [maj, min] = process.versions.node.split(".").map(Number);
  if (!(maj > 24 || (maj === 24 && min >= 7))) {
    console.error(`需要 Node.js 24.7 或更新的 24.x，当前为 ${process.versions.node}`); process.exit(1);
  }' || die "Node.js 版本不满足要求"
docker info >/dev/null 2>&1 || die "Docker 服务端不可用"
docker compose version >/dev/null 2>&1 || die "未找到 docker compose 插件"
docker version --format '{{.Server.Os}}/{{.Server.Arch}}' >/dev/null 2>&1 || die "无法读取 Docker 服务端平台"

printf '安装方式：%s\n' "$mode"
printf 'Docker 平台：%s\n' "$(docker version --format '{{.Server.Os}}/{{.Server.Arch}}')"
printf 'Horizon 端口：%s\n' "$port"

if [ -n "$instance" ]; then
  export PDA_HORIZON_INSTANCE="$instance"
fi
export PDA_HORIZON_HORIZON_PORT="$port"

if [ "$mode" = "images" ]; then
  [ -d "$images_dir" ] || die "镜像目录不存在：$images_dir"
  [ -f "$images_dir/images.json" ] || die "镜像目录缺少 images.json：$images_dir"
  [ -f "$images_dir/images.tar" ] || die "镜像目录缺少 images.tar：$images_dir"
  printf '\n[1/2] 校验并导入离线镜像，然后启动服务…\n'
  node deploy/local.mjs --images "$images_dir"
else
  [ -n "${PDA_HORIZON_REF:-}" ] || die "源码模式需要 PDA_HORIZON_REF（40 位提交号）"
  if [ -n "${PDA_HORIZON_REPO:-}" ] && [ -n "${PDA_HORIZON_CHECKOUT:-}" ]; then
    die "PDA_HORIZON_REPO 与 PDA_HORIZON_CHECKOUT 只能设置一个"
  fi
  if [ -z "${PDA_HORIZON_REPO:-}" ] && [ -z "${PDA_HORIZON_CHECKOUT:-}" ]; then
    die "源码模式需要 PDA_HORIZON_REPO 或 PDA_HORIZON_CHECKOUT"
  fi
  printf '\n[1/3] 检查部署仓提交…\n'
  if ! node --input-type=module -e "import { projectRevision } from './deploy/project-source.mjs';
    try { projectRevision(); } catch (error) { console.error(error.message); process.exit(1); }"; then
    die "部署仓状态检查未通过；请使用干净的交付提交"
  fi
  printf '\n[2/3] 构建 Horizon 镜像…\n'
  node deploy/horizon-source.mjs
  printf '\n[3/3] 构建其余镜像并启动服务…\n'
  node deploy/local.mjs
fi

health_url="http://127.0.0.1:${port}/api/health"
printf '\n等待健康检查：%s\n' "$health_url"
ready=0
for _ in $(seq 1 90); do
  if command -v curl >/dev/null 2>&1; then
    if curl -fsS -o /dev/null "$health_url" 2>/dev/null; then
      ready=1
      break
    fi
  elif node -e "fetch(process.argv[1]).then((r) => process.exit(r.ok ? 0 : 1)).catch(() => process.exit(1))" "$health_url" 2>/dev/null; then
    ready=1
    break
  fi
  sleep 2
done

if [ "$ready" -ne 1 ]; then
  printf '健康检查未通过。查看容器状态：\n' >&2
  printf '  docker ps -a --filter label=com.docker.compose.project\n' >&2
  die "服务未在 180 秒内就绪"
fi

printf '\n安装完成。\n'
printf 'Horizon：http://127.0.0.1:%s/login\n' "$port"
printf '首次安装账号：admin / admin（仅本机演示；已有状态时沿用原账号）\n'
if [ -n "$instance" ]; then
  printf '停止服务：PDA_HORIZON_INSTANCE=%s node deploy/local.mjs stop\n' "$instance"
else
  printf '停止服务：node deploy/local.mjs stop\n'
fi
