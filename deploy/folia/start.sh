#!/usr/bin/env bash
# 在服务端目录中执行。更新和运行共用同一把锁，防止并发启动或替换正在使用的核心。
set -euo pipefail
umask 077
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
exec 9>.folia.lock
if ! flock -n 9; then
    echo '已有 Folia 实例或更新进程在使用此目录。' >&2
    exit 1
fi

case "${1:-}" in
    --check|--update-only)
        exec python3 -I ./update_folia.py "$@"
        ;;
    --offline)
        python3 -I ./update_folia.py --offline
        shift
        ;;
    *)
        python3 -I ./update_folia.py
        ;;
esac

# 更新进程不需要数据库凭据。外部配置已提供连接信息的部署可以省略此文件。
config="${TEANEKO_ENV_FILE:-}"
if [[ -n "$config" ]]; then
    set +x
    source "$config"
fi
exec java @jvm_args.txt -jar folia.jar nogui "$@"
