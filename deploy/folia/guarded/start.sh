#!/usr/bin/env bash
# #31 的自动重启走同一把锁，但不能消费值守员的启动许可。
set -eu
cd -P "$(dirname "$0")"
if [ -z "${BASH_VERSION-}" ] || [ "${POSIXLY_CORRECT+x}" = x ]; then
    exec python3 -I ./guard.py hook
fi
exec python3 -I ./guard.py "$@"
