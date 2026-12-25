"""在停服目录中选取 PaperMC 正式构建。由 start.sh 持锁调用，不处理存档或插件。"""

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

API = "https://fill.papermc.io/v3/projects/folia"
USER_AGENT = "TeaNekoMC/1.0.0 (https://github.com/Tea-Neko-Party/TeaNeko-paperMC)"
SERVER = Path("folia.jar")
RECEIPT = Path(".folia-stable.json")
VERSION = re.compile(r"26\.(?:3|4)(?:\.\d+)?")


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def fetch(url, output=None):
    command = [
        "curl", "--fail", "--silent", "--show-error", "--proto", "=https",
        "--connect-timeout", "10", "--max-time", "300" if output else "30",
        "--user-agent", USER_AGENT,
    ]
    if output:
        subprocess.run([*command, "--output", str(output), url], check=True)
    else:
        return json.loads(subprocess.check_output([*command, url]))


def version_key(version):
    return tuple(map(int, version.split(".")))


def latest_stable():
    # 只自动跟进已约定的版本线。上游发布预览版时仍可使用上一条稳定版本线。
    series_by_version = fetch(API)["versions"]
    if not isinstance(series_by_version, dict):
        raise ValueError("Folia 版本列表格式异常。")
    versions = {
        v for series in series_by_version.values()
        for v in series if VERSION.fullmatch(v)
    }
    for version in sorted(versions, key=version_key, reverse=True):
        builds = fetch(f"{API}/versions/{version}/builds")
        stable = [entry for entry in builds if entry["channel"] == "STABLE"]
        if not stable:
            continue
        build = max(stable, key=lambda entry: int(entry["id"]))
        number = int(build["id"])
        file = build["downloads"]["server:default"]
        digest = file["checksums"]["sha256"]
        name = f"folia-{version}-{number}.jar"
        if (number <= 0 or file["name"] != name or not re.fullmatch(r"[0-9a-f]{64}", digest)
                or file["url"] != f"https://fill-data.papermc.io/v1/objects/{digest}/{name}"
                or not isinstance(file["size"], int) or file["size"] <= 0):
            raise ValueError("官方构建的名称、地址、长度或校验值无效。")
        return {"version": version, "build": number, "sha256": digest}, file
    raise ValueError("26.3 和 26.4 系列暂时都没有可用稳定版。")


def verified_local(digest):
    if not SERVER.is_file() or not RECEIPT.is_file():
        return None
    local = json.loads(RECEIPT.read_text(encoding="utf-8"))
    if not VERSION.fullmatch(local["version"]) or not isinstance(local["build"], int):
        raise ValueError("本地稳定版记录异常。")
    return local if local["sha256"] == digest else None


def check_server(path, version):
    with zipfile.ZipFile(path) as jar:
        metadata = json.loads(jar.read("version.json"))
        if (metadata["id"] != version
                or f"{version}/folia-{version}.jar" not in jar.read("META-INF/versions.list").decode().split()):
            raise ValueError("下载内容与目标 Folia 版本不一致。")
        if metadata["java_version"] > 25:
            raise ValueError("目标版本要求更高版本的 Java，需先检查运行环境。")
        return jar.read("META-INF/download-context").decode().strip().split("\t")


def prepare_mojang(path, version, work):
    # 跨版本更新前预取官方核心，避免替换成功后才发现所需文件不可用。
    digest, url, name = check_server(path, version)
    if (name != f"mojang_{version}.jar" or not re.fullmatch(r"[0-9a-f]{64}", digest)
            or not re.fullmatch(r"https://piston-data\.mojang\.com/v1/objects/[0-9a-f]{40}/server\.jar", url)):
        raise ValueError("Folia 包内的 Mojang 下载信息异常。")
    target = Path("cache") / name
    if target.is_file() and sha256(target) == digest:
        return
    target.parent.mkdir(exist_ok=True)
    temp = work / name
    fetch(url, temp)
    if sha256(temp) != digest:
        raise ValueError("Mojang 核心校验失败。")
    os.replace(temp, target)


def update(check_only):
    candidate, file = latest_stable()
    version = candidate["version"]
    number = candidate["build"]
    print(f"可用的 Folia 稳定版为 {version} #{number}。", flush=True)
    digest = sha256(SERVER) if SERVER.is_file() else None
    local = verified_local(digest)
    if local and (version_key(local["version"]), local["build"]) > (version_key(version), number):
        raise ValueError("远端返回的版本低于已安装版本，跳过降级。")
    current = digest == candidate["sha256"]
    if not current and SERVER.exists() and local is None:
        with zipfile.ZipFile(SERVER) as jar:
            previous = json.loads(jar.read("version.json"))["id"]
        if version_key(previous) >= version_key(version):
            raise ValueError("无法确认当前构建号，已拒绝覆盖同版本或更高版本的核心。")
    if check_only:
        print("已是该稳定版。" if current else "可更新，尚未修改服务端。")
        return
    with tempfile.TemporaryDirectory(prefix=".folia-", dir=".") as folder:
        work = Path(folder)
        package = SERVER if current else work / file["name"]
        if not current:
            fetch(file["url"], package)
            digest = sha256(package)
        if package.stat().st_size != file["size"] or digest != candidate["sha256"]:
            raise ValueError("Folia 核心大小或 SHA-256 不匹配。")
        prepare_mojang(package, version, work)
        if current and local == candidate:
            print("当前核心和 Mojang 缓存均已校验。")
            return
        record = work / RECEIPT
        record.write_text(json.dumps(candidate) + "\n", encoding="utf-8")
        replacing = not current and SERVER.exists()
        if replacing:
            shutil.copy2(SERVER, work / "previous.jar")
            os.replace(work / "previous.jar", "folia.jar.bak")
            if local:
                shutil.copy2(RECEIPT, work / "previous.json")
                os.replace(work / "previous.json", ".folia-stable.json.bak")
        if not current:
            os.replace(package, SERVER)
        try:
            os.replace(record, RECEIPT)
        except OSError:
            # 首次接管的旧核心也需要还原，即使当时还没有稳定版记录。
            if replacing:
                os.replace("folia.jar.bak", SERVER)
            raise
        print(f"已校验并安装 Folia {version} #{number}。")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--check", action="store_true", help="仅检查稳定版")
    modes.add_argument("--update-only", action="store_true", help="完成更新后退出")
    modes.add_argument("--offline", action="store_true", help="跳过在线检查，仅验证本地稳定版")
    args = parser.parse_args()
    # 受保护的世界必须先核账并使用同版引导。这里不能走下载失败时的旧核心回退。
    root = Path.cwd()
    guard = root.parent / ("." + root.name + "-guard") / "state.json"
    markers = (guard, "teaneko-storage", "plugins/TeaNekoMC/workshop-initial-v2.json",
               "plugins/TeaNekoMC/workshop-bound-v2.json")
    if any(os.path.lexists(path) for path in markers):
        print("本服已启用存储或启动保护，请使用配套的受保护入口。", file=sys.stderr)
        return 1
    try:
        if args.offline:
            if not verified_local(sha256(SERVER)):
                raise ValueError("本地核心没有匹配的校验记录，请先运行 ./start.sh --update-only。")
        else:
            update(args.check)
    except (OSError, ValueError, TypeError, KeyError, subprocess.CalledProcessError, zipfile.BadZipFile) as exc:
        print(f"Folia 更新检查未完成，原因是 {exc}", file=sys.stderr)
        if args.check or args.update_only or args.offline:
            return 1
        # 只允许回退到以前已用官方校验值确认过的完整包。
        try:
            local = verified_local(sha256(SERVER))
        except (OSError, ValueError, TypeError, KeyError):
            local = None
        if not local:
            print("没有可验证的本地稳定版，停止启动。", file=sys.stderr)
            return 1
        print(f"沿用已验证的 Folia {local['version']} #{local['build']}。", file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
