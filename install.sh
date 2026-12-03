#!/usr/bin/env bash
# 从零安装 Horizon 融合栈：自动克隆 Git 仓库、构建镜像、启动并等待健康检查。
set -euo pipefail

if [ -z "${BASH_VERSION:-}" ]; then
  printf "请使用 bash 运行：bash %s\n" "$(basename "$0")" >&2
  exit 1
fi

script_path="${BASH_SOURCE[0]:-}"
if [ -n "$script_path" ] && [ -f "$script_path" ]; then
  ROOT="$(cd -- "$(dirname -- "$script_path")" && pwd)"
else
  ROOT="$(pwd)"
fi
cd "$ROOT"

DEFAULT_PROJECT_REPO="${PDA_PROJECT_REPO:-https://github.com/quejianxin/pda-skywalking-ai.git}"
DEFAULT_PROJECT_REF="${PDA_PROJECT_REF:-main}"
DEFAULT_HORIZON_REPO="${PDA_HORIZON_REPO:-https://github.com/quejianxin/skywalking-horizon-ui-pda.git}"
DEFAULT_HORIZON_REF="${PDA_HORIZON_REF:-main}"

usage() {
  cat <<'EOF'
用法：
  ./install.sh                          从零安装：克隆 Git 仓库、构建并启动
  ./install.sh --source                 在当前部署仓中从 Git 源码构建并安装
  ./install.sh --images <目录>          使用已解压的离线镜像目录安装

从零安装参数：
  --repo <地址>          部署仓地址，默认 pda-skywalking-ai
  --ref <分支/标签/提交> 部署仓版本，默认 main
  --horizon-repo <地址>  Horizon 源码仓地址
  --horizon-ref <版本>   Horizon 版本，默认 main
  --dir <目录>           克隆目录，默认 ./pda-horizon-fusion

通用参数：
  --instance <名称>      多套实例名（小写字母、数字、连字符，最多 20 字符）
  --port <端口>          Horizon 本机端口，默认 18081
  --dry-run              只打印将执行的步骤，不下载、不构建、不启动
  -h, --help             显示本帮助

从零安装示例：
  curl -fsSL https://raw.githubusercontent.com/quejianxin/pda-skywalking-ai/main/install.sh | bash
  ./install.sh --dir "$HOME/horizon" --ref main --horizon-ref main

镜像安装示例：
  ./install.sh --images ./pda-horizon-fusion-arm64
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
project_repo="$DEFAULT_PROJECT_REPO"
project_ref="$DEFAULT_PROJECT_REF"
horizon_repo="$DEFAULT_HORIZON_REPO"
horizon_ref="$DEFAULT_HORIZON_REF"
target_dir=""
instance="${PDA_HORIZON_INSTANCE:-}"
port="${PDA_HORIZON_HORIZON_PORT:-18081}"
dry_run=0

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
    --repo)
      need_value "$@"
      project_repo="$2"
      shift 2
      ;;
    --ref)
      need_value "$@"
      project_ref="$2"
      shift 2
      ;;
    --horizon-repo)
      need_value "$@"
      horizon_repo="$2"
      shift 2
      ;;
    --horizon-ref)
      need_value "$@"
      horizon_ref="$2"
      shift 2
      ;;
    --dir)
      need_value "$@"
      target_dir="$2"
      shift 2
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
    --dry-run)
      dry_run=1
      shift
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

if [ -n "$instance" ] && ! [[ "$instance" =~ ^[a-z0-9][a-z0-9-]{0,19}$ ]]; then
  die "实例名只能包含小写字母、数字和连字符，首字符不能为连字符，最多 20 字符"
fi
if ! [[ "$port" =~ ^[0-9]{1,5}$ ]] || [ "$port" -lt 1 ] || [ "$port" -gt 65535 ]; then
  die "端口必须是 1-65535 的整数"
fi

if [ -z "$mode" ]; then
  if [ -f "$ROOT/images.json" ]; then
    mode="images"
    images_dir="$ROOT"
  elif [ -f "$ROOT/deploy/local.mjs" ]; then
    mode="source"
  else
    mode="bootstrap"
  fi
fi
if [ "$mode" = "source" ] && [ ! -f "$ROOT/deploy/local.mjs" ]; then
  mode="bootstrap"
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

if [ "$mode" = "images" ]; then
  [ -d "$images_dir" ] || die "镜像目录不存在：$images_dir"
  [ -f "$images_dir/images.json" ] || die "镜像目录缺少 images.json：$images_dir"
  [ -f "$images_dir/images.tar" ] || die "镜像目录缺少 images.tar：$images_dir"
fi
if [ "$mode" = "bootstrap" ] || [ "$mode" = "source" ]; then
  command -v git >/dev/null 2>&1 || die "源码安装需要 git，请先安装 Git"
fi

printf '安装方式：%s\n' "$mode"
printf 'Docker 平台：%s\n' "$(docker version --format '{{.Server.Os}}/{{.Server.Arch}}')"
printf 'Horizon 端口：%s\n' "$port"

if [ -n "$instance" ]; then
  export PDA_HORIZON_INSTANCE="$instance"
fi
export PDA_HORIZON_HORIZON_PORT="$port"

if [ "$dry_run" -eq 1 ]; then
  if [ "$mode" = "images" ]; then
    printf '将执行：node deploy/local.mjs --images %s\n' "$images_dir"
  elif [ "$mode" = "source" ]; then
    printf '将执行：node deploy/horizon-source.mjs，然后 node deploy/local.mjs\n'
  else
    printf '将克隆 %s（%s）到 %s\n' "$project_repo" "$project_ref" "${target_dir:-$PWD/pda-horizon-fusion}"
    printf '将克隆 %s（%s）到 <部署目录>/.m0/horizon-bootstrap\n' "$horizon_repo" "$horizon_ref"
    printf '将执行：bash <部署目录>/install.sh --source --port %s\n' "$port"
  fi
  exit 0
fi

if [ "$mode" = "bootstrap" ]; then
  if [ -z "$target_dir" ]; then
    target_dir="$PWD/pda-horizon-fusion"
  fi
  mkdir -p "$target_dir"
  target_dir="$(cd -- "$target_dir" && pwd)"

  clone_or_update() {
    local directory="$1" repository="$2" reference="$3" label="$4"
    if [ -e "$directory/.git" ]; then
      [ -z "$(git -C "$directory" status --porcelain)" ] || die "$label 目录有未提交改动：$directory"
      git -C "$directory" remote set-url origin "$repository"
      git -C "$directory" fetch --depth 1 origin "$reference"
      git -C "$directory" checkout --detach FETCH_HEAD
    else
      [ -z "$(ls -A "$directory" 2>/dev/null)" ] || die "$label 目录非空且不是 Git 检出：$directory"
      git -C "$directory" init -q
      git -C "$directory" remote add origin "$repository"
      git -C "$directory" fetch --depth 1 origin "$reference"
      git -C "$directory" checkout --detach FETCH_HEAD
    fi
  }

  printf '\n[1/3] 克隆部署仓…\n'
  clone_or_update "$target_dir" "$project_repo" "$project_ref" "部署仓"

  horizon_dir="$target_dir/.m0/horizon-bootstrap"
  mkdir -p "$horizon_dir"
  printf '\n[2/3] 克隆 Horizon 源码…\n'
  clone_or_update "$horizon_dir" "$horizon_repo" "$horizon_ref" "Horizon"

  horizon_commit="$(git -C "$horizon_dir" rev-parse HEAD)"
  export PDA_HORIZON_CHECKOUT="$horizon_dir"
  export PDA_HORIZON_REF="$horizon_commit"
  unset PDA_HORIZON_REPO

  printf '\n[3/3] 开始构建并启动…\n'
  printf '部署提交：%s\n' "$(git -C "$target_dir" rev-parse HEAD)"
  printf 'Horizon 提交：%s\n' "$horizon_commit"
  child_args=(--source --port "$port")
  if [ -n "$instance" ]; then
    child_args+=(--instance "$instance")
  fi
  exec bash "$target_dir/install.sh" "${child_args[@]}"
fi

if [ "$mode" = "images" ]; then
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
  printf '停止服务：cd %s && PDA_HORIZON_INSTANCE=%s node deploy/local.mjs stop\n' "$ROOT" "$instance"
else
  printf '停止服务：cd %s && node deploy/local.mjs stop\n' "$ROOT"
fi
