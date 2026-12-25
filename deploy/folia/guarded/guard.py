"""Linux 前台启动器。待核状态位于服务器目录之外，任何不确定性均拒绝再次启动。"""
import fcntl
from functools import cache
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import uuid
import zipfile

ROOT = Path(__file__).resolve().parent
BASE = ROOT.parent / ("." + ROOT.name + "-guard")
STATE = BASE / "state.json"
CORE = "c6c4db65d72cad13f3c6b3ebb994298c787db4b71e849ce44153876b349a086e"
BOOT = "bootstrap/TeaNeko-FoliaBootstrap.jar"
RECOVERY = "org.zexnocs.teaneko.mc.feature.workshop.WorkshopRecovery"
STORAGE_PATHS = ("teaneko-storage", "plugins/TeaNekoMC/workshop-initial-v2.json",
                 "plugins/TeaNekoMC/workshop-bound-v2.json")
WITH_ENV = 'set -eu; set +x; source "$1"; shift; exec "$@"'
WORKSHOP = "[TeaNeko MC] 猫猫工坊: 工坊恢复就绪，区块补扫和观察者初始化完成，生产与物流已开放。"
STORAGE = "已完成 Folia 26.3 Build 31 的存储保护注入。"
DRAINED = "[TeaNeko MC] 猫猫工坊: 停服排空完成，已受理的工坊写入已全部结束。"


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def sync_dir(path):
    fd = os.open(path, os.O_DIRECTORY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def persist(path, record):
    """状态机只有持锁者写入。先同步内容，替换后再同步目录。"""
    if path == STATE:
        record = dict(record, checksum=hashlib.sha256(json.dumps(record, sort_keys=True).encode()).hexdigest())
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        f.write(json.dumps(record, sort_keys=True).encode())
        f.flush()
        os.fsync(f.fileno())
    os.replace(f.name, path)
    sync_dir(path.parent)


def load(path):
    return json.loads(path.read_bytes())


@cache
def installation():
    """实例路径和专库名称只由本地安装提供。凭据仍由子进程从私有环境文件读取。"""
    config = load(ROOT / "guard.local.json")
    for key in ("java", "environment", "packs", "nginx", "site"):
        require(isinstance(config[key], str) and Path(config[key]).is_absolute()
                and ".." not in Path(config[key]).parts, "安装路径须为绝对路径：" + key)
    require(re.fullmatch(r"[a-zA-Z0-9_]+", config["database"]), "无效的专库名")
    name = Path(config["site"]).name
    require(name and name not in {"nginx.conf", "mime.types", "zips"}, "无效的站点文件名")
    return config


def state():
    data = load(STATE)
    checksum = data.pop("checksum")
    require(checksum == hashlib.sha256(json.dumps(data, sort_keys=True).encode()).hexdigest(), "状态校验失败")
    require(re.fullmatch("[0-9a-f]{32}", data["round"]), "轮次损坏")
    require(data["phase"] in ("ready", "pending", "ended"), "状态损坏")
    run = BASE / data["round"]
    if data["phase"] == "ready" and os.path.lexists(run):
        # 许可目录已同步、待核状态尚未替换时断电。只允许为空的本轮目录走异常核验。
        require(not run.is_symlink() and run.is_dir() and not any(run.iterdir()), "已有运行痕迹，禁止重放旧许可")
        data["phase"] = "pending"
    return data


def checkpoint(folder, number, kind, log_hash):
    """复核值守员签认的外部回退点。恢复演练和业务核账由值守员完成。"""
    root = Path(folder).resolve(strict=True)
    require(not root.is_relative_to(ROOT) and not root.is_relative_to(BASE), "回退点必须独立")
    review = root / "review.json"
    manifest = root / "files.sha256"
    proof = load(review)
    require(proof["round"] == number and proof["kind"] == kind and proof["log"] == log_hash,
            "回退点与本轮、操作或日志不符")
    require(proof["restored"] is True and proof["reconciled"] is True
            and proof["pending"] == [] and proof["frozen"] == [], "未完成恢复验证或仍有未决、冻结项")
    require(proof["manifest"] == digest(manifest), "清单摘要不符")
    manifest_files = verify_backup(root)
    # 仅在停写点签认时比对现场。之后迁移可生成新绑定，消费许可时验证原件即可。
    remaining = {name: checksum for name, checksum in manifest_files.items()
                 if name.startswith(("mc/world/", "mc/teaneko-storage/"))
                 or name[3:] in STORAGE_PATHS}
    paths = [ROOT / sub for sub in ("world", *STORAGE_PATHS) if os.path.lexists(ROOT / sub)]
    while paths:
        source = paths.pop()
        require(source.resolve(strict=True) == source, "停写存档不支持符号链接")
        if source.is_dir():
            paths.extend(source.iterdir())
            continue
        name = "mc/" + str(source.relative_to(ROOT))
        require(source.is_file() and remaining.pop(name, None) == digest(source)
                and not source.samefile(root / name), "回退点缺失、不同代或链接到现场：" + name)
    require(not remaining, "回退点包含现场没有的世界或存储保护文件")
    return {"directory": str(root), "review": digest(review), "manifest": proof["manifest"]}


def verify_backup(root):
    """批准和消费前均检查，不接受核账后又损坏或丢失的备份。"""
    config = installation()
    sql = config["database"] + ".sql"
    site = "distribution/" + Path(config["site"]).name
    manifest = root / "files.sha256"
    names = {}
    for line in manifest.read_text().splitlines():
        checksum, name = line.split("  ", 1)
        path = root / name
        require(name not in names and (name == sql or name.startswith(("mc/", "distribution/")))
                and ".." not in Path(name).parts
                and path.resolve(strict=True).is_relative_to(root) and path.is_file() and not path.is_symlink(),
                "清单路径无效")
        require(digest(path) == checksum, "备份内容与摘要不符")
        names[name] = checksum
    for name in (sql, "mc/folia.jar", "mc/start.sh", "mc/server.properties",
                 "mc/.folia-stable.json", "mc/spigot.yml", "mc/jvm_args.txt", "mc/" + BOOT,
                 "mc/world/level.dat", site,
                 "distribution/nginx.conf", "distribution/mime.types"):
        require(name in names and (root / name).stat().st_size, "缺少必要备份文件：" + name)
    for prefix in ("mc/plugins/TeaNeko-MC-", "mc/plugins/TeaNekoMC/", "distribution/zips/"):
        require(any(n.startswith(prefix) for n in names), "缺少备份范围：" + prefix)
    for dim in ("overworld", "the_nether", "the_end"):
        require(any(n.startswith("mc/world/dimensions/minecraft/" + dim + "/region/")
                    and n.endswith(".mca") for n in names), "缺少维度：" + dim)
    require(any(n.startswith("mc/world/players/data/") and n.endswith(".dat") for n in names),
            "缺少玩家存档")
    for tree in ("mc", "distribution"):
        for p in (root / tree).rglob("*"):
            require(not p.is_symlink() and (p.is_dir() or str(p.relative_to(root)) in names),
                    "备份有清单外文件或链接")
    return names


def release_files():
    """只把程序与分发列为静态文件。启动时记录身份，例行核准及消费前复核。"""
    config = installation()
    site = Path(config["site"])
    nginx = Path(config["nginx"])
    files = {"distribution/" + site.name: site,
             "distribution/nginx.conf": nginx / "nginx.conf",
             "distribution/mime.types": nginx / "mime.types"}
    for path in Path(config["packs"]).glob("*.zip"):
        files["distribution/zips/" + path.name] = path
    for pattern in ("start.sh", "guard.py", "guard.local.json", "folia.jar", "jvm_args.txt", ".folia-stable.json",
                    "bootstrap/**/*.jar", "plugins/*.jar", "plugins/update/*.jar",
                    "libraries/**/*.jar", "versions/**/*.jar"):
        for path in ROOT.glob(pattern):
            files["mc/" + str(path.relative_to(ROOT))] = path
    hashes = {name: digest(path) for name, path in files.items()}
    # 服务端会重写 properties 的日期注释，只比较分发相关的有效行。
    hashes["pack"] = sorted(line for line in Path("server.properties").read_text().splitlines()
                            if line.startswith(("resource-pack", "require-resource-pack=")))
    return files, hashlib.sha256(json.dumps(hashes, sort_keys=True).encode()).hexdigest()


def storage_release(plain, required):
    """消费许可前核对插件与引导共用的存储契约。已启用保护的存档不能退回旧写者。"""
    prefix = "org/zexnocs/teaneko/mc/core/storage/bridge/"

    def bridge(jar):
        entries = [i for i in jar.infolist() if i.filename.startswith(prefix) and i.filename.endswith(".class")]
        classes = {i.filename: jar.read(i) for i in entries}
        require(len(classes) == len(entries) and all(classes.values()), "存储契约重复或为空")
        return classes

    plugin = None
    source = None
    for path in [*ROOT.glob("plugins/*.jar"), *ROOT.glob("plugins/update/*.jar")]:
        with zipfile.ZipFile(path) as jar:
            if "org/zexnocs/teaneko/mc/TeaNekoMCPlugin.class" in jar.namelist():
                require(path.parent == ROOT / "plugins", "请先核清待替换的 TeaNekoMC 插件")
                require(plugin is None, "存在多个 TeaNekoMC 插件")
                plugin = bridge(jar)
                source = path
                require(not plugin or RECOVERY.replace(".", "/") + ".class" in jar.namelist(),
                        "插件缺少工坊离线核账入口")
    require(plugin is not None, "找不到 TeaNekoMC 插件入口")
    require(plugin or not (required or any(os.path.lexists(ROOT / path) for path in STORAGE_PATHS)),
            "已启用存储保护，禁止降级到旧写者")
    if plain:
        require(not plugin, "工坊持久交付依赖独立引导，禁止普通模式")
    else:
        with zipfile.ZipFile(BOOT) as jar:
            require(plugin == bridge(jar), "插件与引导的存储契约不一致")
    return source if plugin else None


def workshop_report(lock, current, plugin, mode="inspect", expected=None):
    """在停写锁内运行同版工坊工具。子进程继承锁，不把应用配置或数据库输出转给控制台。"""
    require(plugin is not None, "本版没有存储保护和离线核账入口")
    patched = ROOT / "versions/26.3/folia-26.3.jar"
    require(patched.is_file() and digest(Path("folia.jar")) == CORE, "需先核对 #31 解包目录和启动核心")
    classpath = [plugin, ROOT / BOOT, patched, *sorted(ROOT.glob("bootstrap/lib/*.jar")),
                 *sorted(ROOT.glob("libraries/**/*.jar"))]
    path = BASE / f"workshop-{current['round']}-{mode}-{secrets.token_hex(8)}.json"
    args = [installation()["java"], "-Dfile.encoding=UTF-8", "-Dspring.profiles.active=prod",
            "-cp", os.pathsep.join(map(str, classpath)), RECOVERY,
            mode, str(ROOT), str(path)]
    if expected is not None:
        args.append(expected)
    result = subprocess.run(["/bin/bash", "-c", WITH_ENV, "workshop", installation()["environment"], *args], pass_fds=(lock.fileno(),),
                            stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    require(result.returncode == 0 and path.is_file() and not path.is_symlink(),
            f"工坊 {mode} 未完成，退出码 {result.returncode}。请检查离线运行环境和报告 {path.name}")
    doc = load(path)
    require(doc["mode"] == mode and type(doc["clean"]) is bool and isinstance(doc["pending"], list)
            and isinstance(doc["decisions"], list) and re.fullmatch("[0-9a-f]{64}", doc["input"])
            and re.fullmatch("[0-9a-f]{64}", doc["output"]),
            "工坊报告不完整")
    if mode == "inspect":
        require(doc["input"] == doc["output"], "只读核账的输入和输出不一致")
    else:
        require(doc["input"] == expected and doc["clean"] and not doc["pending"] and not doc.get("redo")
                and not doc.get("legacy") and not doc.get("fresh"), "恢复结果未核清或与批准的输入不符")
        if mode == "prepare":
            require(doc.get("initializing") is True and doc.get("archive"), "尚未取得首次初始化凭据和世代")
        else:
            require(doc.get("archive") and not doc.get("initializing"), "未取得完成绑定的存档世代")
    archive = doc.get("archive")
    if archive is not None:
        require(str(uuid.UUID(archive)) == archive, "无效的工坊存档世代")
    require(not current.get("archive") or current["archive"] == archive, "工坊存档世代已改变")
    with path.open("rb") as stream:
        os.fsync(stream.fileno())
    sync_dir(BASE)
    print("工坊核账", mode, path.name, "输入", doc["input"], "未决", len(doc["pending"]),
          "已核清" if doc["clean"] else "待处理", flush=True)
    return doc


def checked_workshop(lock, current, plugin):
    """重新读取实际存档与数据库，已有批准时还要核对批准后内容没有变化。"""
    doc = workshop_report(lock, current, plugin)
    require(doc["clean"] and not doc["pending"] and not doc.get("legacy") and not doc.get("redo"),
            "工坊未核清，请保全现场并按报告处理")
    if doc.get("initializing") is True:
        require(current.get("initializing") is True and not doc.get("fresh"), "未登记本次初始化，禁止续办")
    elif doc.get("fresh") is True:
        require(not doc.get("archive") and not current.get("archive") and
                (not current.get("storage") or current["proof"].get("workshop") == doc["input"]),
                "已有存档世代或初次输入不符，不可将空库当作新服")
    else:
        require(doc.get("archive"), "未核实工坊存档世代")
    if current["phase"] == "ready" and "workshop" in current["proof"]:
        require(doc["input"] == current["proof"]["workshop"], "批准后工坊账目或原版存档已变化")
    return doc


def offline_workshop(lock, current, args):
    """单独运行核账、恢复或旧档迁移。不会创建新许可，也不会替代外部核准。"""
    require(len(args) in (2, 3) and args[1] == current["round"], "需指定操作和当前工坊轮次")
    mode = args[0]
    require((mode == "inspect" and len(args) == 2)
            or (mode in ("recover", "migrate") and len(args) == 3 and re.fullmatch("[0-9a-f]{64}", args[2])),
            "只读核账使用 inspect，恢复或迁移还需提供本轮现场摘要")
    if current["phase"] == "ready" and "release" in current["proof"]:
        require(release_files()[1] == current["proof"]["release"],
                "例行批准只允许原程序和分发，禁止调用替换后的离线工具")
    if mode == "migrate":
        require(current["phase"] == "ready" and not current.get("storage") and "release" not in current["proof"],
                "仅可在已核准升级的旧版停写点迁移")
        verify_checkpoint(current["proof"])
    elif mode == "recover":
        require(current["phase"] != "ready" and current.get("storage"), "需先隔离待核的受保护轮次")
    plugin = storage_release(False, True)
    doc = workshop_report(lock, current, plugin)
    if mode == "inspect":
        return
    require(doc["input"] == args[2], "现场已变化，需重新保全和核账")
    if mode == "migrate":
        require(doc.get("legacy") is True, "只可迁移核实过的旧档")
    completed = workshop_report(lock, current, plugin, mode, args[2])
    verified = checked_workshop(lock, current, plugin)
    require(completed["output"] == verified["input"] and completed["archive"] == verified["archive"],
            "独立复读结果与刚完成的恢复不一致，请保全现场")
    if mode == "migrate":
        proof = dict(current["proof"], workshop=verified["input"])
        persist(STATE, dict(current, storage=True, archive=verified["archive"], proof=proof))
    print("已重新核查工坊，未签发新许可")


def verify_checkpoint(proof):
    """核对签认后的回退点，迁移和启动均需使用原件。"""
    folder = Path(proof["directory"])
    require(digest(folder / "review.json") == proof["review"]
            and digest(folder / "files.sha256") == proof["manifest"], "检查点已变更")
    verify_backup(folder)


def dump_database(path):
    """专库只读一致性导出。认证只在子进程中使用，不回显环境或 SQL。"""
    script = """set -eu
set +x
source "$1"
export MYSQL_PWD="$TEANEKO_MC_DATABASE_PASSWORD"
exec mysqldump --no-defaults -h127.0.0.1 -u"$TEANEKO_MC_DATABASE_USERNAME" \
    --single-transaction --no-tablespaces --set-gtid-purged=OFF --hex-blob --order-by-primary "$2"
"""
    with path.open("xb") as output:
        config = installation()
        result = subprocess.run(["/bin/bash", "-c", script, "dump", config["environment"], config["database"]],
                                stdout=output, stderr=subprocess.DEVNULL)
        require(result.returncode == 0, "专库导出失败")
        os.fsync(output.fileno())
    found = False
    last = b""
    with path.open("rb") as sql:
        for line in sql:
            found |= line.startswith(b"CREATE TABLE `general_data`")
            if line.strip():
                last = line
    require(found and last.startswith(b"-- Dump completed on "), "专库缺少数据表或导出结束标记")


def routine(current, fixed, release):
    """只在正常计划停服并人工核账后执行。每份快照可独立使用，不链接线上文件。"""
    previous = Path(current["proof"]["directory"])
    root = Path(tempfile.mkdtemp(prefix="routine-" + current["round"] + "-", dir=previous.parent))
    print("本轮恢复点", root, flush=True)
    sql = installation()["database"] + ".sql"
    dump_database(root / sql)
    reused = 0
    sources = fixed.copy()
    for path in ROOT.rglob("*"):
        require(not path.is_symlink(), "例行快照不支持符号链接")
        name = "mc/" + str(path.relative_to(ROOT))
        if path.is_dir():
            (root / name).mkdir(parents=True, exist_ok=True)
        else:
            require(path.is_file(), "例行快照只接受普通文件")
            sources[name] = path
    with (root / "files.sha256").open("x") as manifest:
        print(digest(root / sql), " " + sql, file=manifest)
        for name, source in sorted(sources.items()):
            dest = root / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            checksum = digest(source)
            old = previous / name
            if (name in fixed and old.is_file() and not old.is_symlink()
                    and old.stat().st_dev == root.stat().st_dev and old.stat().st_mode == source.stat().st_mode
                    and not old.samefile(source) and digest(old) == checksum):
                os.link(old, dest)
                reused += 1
            else:
                shutil.copy2(source, dest)
            print(checksum, " " + name, file=manifest)
    verify_backup(root)
    # 先落盘数据、目录与清单，最后才允许发放下一次许可。
    for path in root.rglob("*"):
        if path.is_dir():
            sync_dir(path)
        else:
            with path.open("rb") as stream:
                os.fsync(stream.fileno())
    sync_dir(root.parent)
    review = dict(round=current["round"], kind="routine", log=current["log"], release=release,
                  restored=False, reconciled=True, pending=[], frozen=[], manifest=digest(root / "files.sha256"),
                  reused=reused, checks=["planned-stop", "dump-complete", "file-digests"])
    persist(root / "review.json", review)
    return dict(directory=str(root), review=digest(root / "review.json"), manifest=review["manifest"],
                release=release, plain=current["plain"])


def verify_log(path, plain, storage, offset=None):
    """只接受本轮独占捕获的 #31 控制台，按顺序验证一次完整关闭。"""
    stages = [
        r"Starting minecraft server version 26\.3",
        r"This server is running Folia version 26\.3-31-.*",
        r"\[TeaNeko MC\] Enabling TeaNekoMC vMC-[\d.]+",
        r"\[TeaNeko MC\] TeaNeko MC 插件与 Spring Boot 应用上下文已启用。",
        r"Done \(.*",
        r"\[RegionShutdownThread\] Awaiting scheduler termination for .*",
        r"\[RegionShutdownThread\] Scheduler halted",
        r"Stopping server",
        r"\[TeaNeko MC\] Disabling TeaNekoMC vMC-[\d.]+",
        r"\[TeaNeko MC\] TeaNeko MC 插件已停用。",
        r"\[RegionShutdownThread\] Saved all worlds",
        r"\[RegionShutdownThread\] Saved global world data\.",
        r"\[RegionShutdownThread\] Saved all player data",
        r"Waiting for all RegionFile I/O tasks to complete\.\.\.",
        r"All RegionFile I/O tasks to complete",
    ]
    step = 0
    ready = False
    injected = False
    protected = False
    drained = False
    worlds = set()
    with path.open("rb") as stream:
        for raw in stream:
            line = re.sub(r"\x1b\[[0-9;]*m", "", raw.decode(errors="replace")).strip()
            if line == "已完成 Folia 26.3 Build 31 的连接注入。":
                require(not injected and step == 0, "引导证据重复或位置异常")
                injected = True
            if line == STORAGE:
                require(storage and not protected and step == 0, "存储保护注入证据重复或位置异常")
                protected = True
            match = re.fullmatch(r"\[(?:\d{4}-\d\d-\d\d )?\d\d:\d\d:\d\d (INFO|WARN|ERROR|FATAL)\]: (.*)", line)
            if not match:
                require(not re.search(r"Exception|Caused by:|OutOfMemoryError|^ERROR|^FATAL", line),
                        "有异常堆栈或启动失败")
                continue
            level, msg = match.groups()
            require(level not in ("ERROR", "FATAL") and (level != "WARN" or
                    (step < 6 and not re.search(r"sav|player data|regionfile|watchdog|timed? ?out|"
                                                r"timeout|工坊|保存|失败|超时", msg, re.I))),
                    "有错误、保存告警或运行期警告")
            if msg.startswith("[TeaNeko MC] 猫猫工坊: "):
                require(not re.search(r"工坊恢复失败|工坊恢复未完成|预热放置区域失败|结果待核|异常停用", msg),
                        "工坊状态异常")
            if msg == WORKSHOP:
                require(level == "INFO" and not ready and step in (3, 4, 5), "工坊就绪证据异常")
                ready = True
            if msg == DRAINED:
                require(storage and ready and level == "INFO" and step == 5 and not drained
                        and offset is not None and stream.tell() - len(raw) >= offset,
                        "工坊排空证据重复、早于计划或晚于调度关闭")
                drained = True
            world = re.fullmatch(r"\[RegionShutdownThread\] Saved world data for world 'minecraft:(\w+)'", msg)
            if world:
                require(step == 10, "维度保存次序错误")
                worlds.add(world[1])
            for i, pattern in enumerate(stages):
                if re.fullmatch(pattern, msg):
                    require(i == step, "本轮日志缺段、重复或次序错误")
                    if i == 4 and offset is not None:
                        require(stream.tell() <= offset, "启动完成前不可计划停服")
                    if i == 5:
                        require(offset is not None and stream.tell() - len(raw) >= offset, "已关服或计划晚于关服")
                        require(not storage or drained, "停止调度前未确认工坊写入已排空")
                    step += 1
                    break
    require(plain or injected, "缺少独立引导连接注入证据")
    require(not storage or protected, "缺少存储保护注入证据")
    require(ready, "未确认工坊恢复就绪，禁止对外开放")
    if offset is None:
        require(step == 5, "启动未完成或插件已停用")
        return
    require(step == len(stages) and worlds == {"overworld", "the_nether", "the_end"},
            "缺少完整停服证据或维度")


def launch(lock, current, plain, release, plugin, initial):
    number = current["round"]
    run = BASE / number
    # 独占目录是批准的消费凭据。即使恢复了旧 state.json 也不能再次使用。
    run.mkdir()
    sync_dir(BASE)
    pending = dict(current, phase="pending", started=time.time_ns(), plain=plain, release=release,
                   storage=plugin is not None)
    persist(STATE, pending)
    print("已登记待核轮次", number, flush=True)
    if initial is not None:
        # 首次凭据也是一次写入。先消费启动许可，再创建凭据。失败后仅能按原轮次核查。
        prepared = workshop_report(lock, pending, plugin, "prepare", initial)
        checked = checked_workshop(lock, pending, plugin)
        require(checked.get("initializing") and checked["input"] == prepared["output"]
                and checked.get("archive") == prepared.get("archive"), "复读首次凭据不一致，禁止启动")
        pending["proof"] = dict(pending["proof"], workshop=checked["input"])
        pending["archive"] = checked.get("archive")
        persist(STATE, pending)
    args = [installation()["java"], "@jvm_args.txt", "-Dspring.profiles.active=prod"]
    if not plain:
        args += ["-Dteaneko.render=auto", "-Dteaneko.render.merge=fixed",
                 "-Dteaneko.render.width=4", "-Dteaneko.render.client=true", "-jar", BOOT]
    else:
        args += ["-jar"]
    args += ["folia.jar", "nogui"]
    # 仅在登记成功后由子进程读取原有环境。exec 保留真实 PID 和前台标准输入。
    log = run / "console.log"
    caught = []
    child = None

    def forward(sig, frame):
        caught.append(sig)
        if child is not None:
            child.send_signal(sig)

    for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        signal.signal(sig, forward)
    with log.open("xb", buffering=0) as output:
        sync_dir(run)
        child = subprocess.Popen(["/bin/bash", "-c", WITH_ENV, "start", installation()["environment"], *args],
                                 stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                 pass_fds=(lock.fileno(),))
        try:
            persist(run / "pid", child.pid)
            if caught:
                child.send_signal(caught[-1])
            written = hashlib.sha256()
            with child.stdout:
                for line in child.stdout:
                    require(output.write(line) == len(line), "本轮日志写入不完整")
                    written.update(line)
                    sys.stdout.buffer.write(line)
                    sys.stdout.buffer.flush()
            code = child.wait()
            os.fsync(output.fileno())
        finally:
            if child.poll() is None:
                child.terminate()
                child.wait()
    require(digest(log) == written.hexdigest(), "本轮日志已变化")
    plan = run / "plan"
    intent = load(plan) if plan.exists() else None
    if intent is not None:
        require(intent["round"] == number and intent["pid"] == child.pid, "停服计划与当前进程不符")
    persist(STATE, dict(pending, phase="ended", finished=time.time_ns(), code=code, interrupted=bool(caught),
                        offset=intent["offset"] if intent else None, log=written.hexdigest()))
    print("轮次结束，仍待核", number, "退出码", code)
    return code or int(bool(caught))


def main(argv):
    os.chdir(ROOT)
    os.umask(0o077)
    with Path(".folia.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            busy = False
        except BlockingIOError:
            busy = True
        if argv == ["status"]:
            current = state()
            print(current["phase"], current["round"], "锁占用" if busy else "锁空闲",
                  "退出码", current.get("code"), "日志摘要", current.get("log"))
            return 0
        if argv[:1] in (["plan"], ["ready"]) and len(argv) == 2:
            current = state()
            require(busy and current["phase"] == "pending" and argv[1] == current["round"],
                    "没有匹配的在运行轮次")
            run = BASE / current["round"]
            pid = load(run / "pid")
            os.kill(pid, 0)
            if argv[0] == "ready":
                require(not (run / "plan").exists(), "已计划停服")
                verify_log(run / "console.log", current["plain"], current.get("storage", False))
                require(state() == current, "检查中运行状态已变化")
                print("本轮工坊恢复就绪，请继续核对引导与业务验收")
                return 0
            # 独占，不允许事后补记或用旧计划覆盖本轮。半写入也不能放行。
            with (run / "plan").open("x") as plan:
                json.dump(dict(round=current["round"], pid=pid, planned=time.time_ns(),
                               offset=(run / "console.log").stat().st_size), plan)
                plan.flush()
                os.fsync(plan.fileno())
            sync_dir(run)
            print("计划已登记，请在原控制台输入 stop")
            return 0
        require(not busy, "服务端正在运行或有另一操作持锁")
        if argv[:1] == ["init"] and len(argv) == 2:
            proof = checkpoint(argv[1], "initial", "init", None)
            BASE.mkdir()
            sync_dir(BASE.parent)
            current = {"round": "initial"}
        else:
            current = state()
            number = current["round"]
            run = BASE / number
            if argv[:1] == ["workshop"]:
                offline_workshop(lock, current, argv[1:])
                return 0
            if argv[:1] in (["approve"], ["recover"], ["routine"]) and len(argv) == 3:
                require(number == argv[1] and current["phase"] != "ready" and run.is_dir(),
                        "轮次不符或已核准")
                if argv[0] != "recover":
                    require(current["phase"] == "ended" and current["code"] == 0
                            and not current["interrupted"] and current["offset"] is not None,
                            "非计划退出或未正常结束，需保全现场并核账")
                    log = run / "console.log"
                    require(digest(log) == current["log"], "日志与退出记录不符")
                    verify_log(log, current["plain"], current.get("storage", False), current["offset"])
                if argv[0] == "routine":
                    require(argv[2] == "--reconciled", "请先完成本轮核账并确认全程停写")
                    fixed, release = release_files()
                    require(release == current["release"], "本轮程序或分发有变，请走完整核验")
                if current.get("storage"):
                    ledger = checked_workshop(lock, current, storage_release(False, True))
                    current["initializing"] = bool(ledger.get("fresh") or ledger.get("initializing"))
                    require(not current["initializing"] or argv[0] == "recover", "正常停服后必须已有正式绑定")
                    current["archive"] = ledger.get("archive")
                if argv[0] == "routine":
                    proof = routine(current, fixed, release)
                else:
                    proof = checkpoint(argv[2], number, argv[0], current.get("log"))
                if current.get("storage"):
                    proof["workshop"] = ledger["input"]
                require(proof["directory"] != current["proof"]["directory"], "不可复用上轮回退点")
                if current["phase"] == "pending" and "started" not in current:
                    # 在新证据进入空目录前补齐待核状态，签认中再断电仍能按原轮次复核。
                    persist(STATE, current)
                persist(run / "decision.json", dict(current, decision=argv[0], evidence=proof))
            else:
                require(argv in ([], ["--offline"], ["--plain"], ["--check"]),
                        "禁止自动重启、自动更新或未知参数")
                require(current["phase"] == "ready" and not run.exists(), "上轮未核或批准已消费")
                proof = current["proof"]
                verify_checkpoint(proof)
                require(digest(Path("folia.jar")) == CORE, "核心不是锁定的 Folia 26.3 #31")
                stable = load(Path(".folia-stable.json"))
                require((stable["version"], stable["build"], stable["sha256"]) == ("26.3", 31, CORE),
                        "本机稳定版记录不匹配")
                config = installation()
                require(Path(config["java"]).is_file() and os.access(config["java"], os.X_OK)
                        and Path("jvm_args.txt").is_file()
                        and Path(config["environment"]).is_file(), "缺少运行环境")
                if argv != ["--plain"]:
                    require(Path(BOOT).is_file(), "缺少独立引导")
                plugin = storage_release(argv == ["--plain"], current.get("storage", False))
                _, release = release_files()
                if "release" in proof:
                    require(release == proof["release"] and
                            (argv == ["--check"] or proof["plain"] == (argv == ["--plain"])),
                            "例行批准只允许原程序、分发与启动模式")
                initial = None
                if plugin is not None:
                    ledger = checked_workshop(lock, current, plugin)
                    current["archive"] = ledger.get("archive")
                    if not current["archive"] and (ledger.get("fresh") or ledger.get("initializing")):
                        initial = ledger["input"]
                        current["initializing"] = True
                        current["proof"] = dict(proof, workshop=initial)
                if argv == ["--check"]:
                    print("允许启动", number)
                    return 0
                return launch(lock, current, argv == ["--plain"], release, plugin, initial)
        ready = dict(phase="ready", round=secrets.token_hex(16), previous=current["round"], proof=proof,
                     storage=current.get("storage", False), archive=current.get("archive"),
                     initializing=current.get("initializing", False))
        persist(STATE, ready)
        print("已批准一次启动", ready["round"])
        return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except (OSError, KeyError, TypeError, ValueError, AttributeError, zipfile.BadZipFile) as exc:
        print("保护入口拒绝操作：", exc if isinstance(exc, ValueError) else type(exc).__name__, file=sys.stderr)
        sys.exit(1)
