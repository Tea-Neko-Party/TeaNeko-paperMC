"""在临时目录模拟值守凭证与子进程，不读写真实服务。"""
import hashlib
import json
import os
from pathlib import Path
import shutil
import signal
import subprocess
import tempfile
import selectors
import unittest
import zipfile


def fixture(base, name, current=None, kind="init"):
    folder = base / name
    folder.mkdir()
    files = ["fixture.sql", "mc/folia.jar", "mc/start.sh", "mc/server.properties",
             "mc/jvm_args.txt", "mc/bootstrap/TeaNeko-FoliaBootstrap.jar",
             "mc/world/level.dat", "distribution/pack-site.conf", "mc/plugins/TeaNeko-MC-test.jar",
             "mc/plugins/TeaNekoMC/config.yml", "distribution/zips/test.zip",
             "mc/world/players/data/fixture.dat", "mc/.folia-stable.json", "mc/spigot.yml",
             "distribution/nginx.conf", "distribution/mime.types"]
    files.extend("mc/world/dimensions/minecraft/" + d + "/region/example.mca"
                 for d in ("overworld", "the_nether", "the_end"))
    for f in files:
        dest = folder / f
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(b"fixture")
    checksum = hashlib.sha256(b"fixture").hexdigest()
    data = "".join(f"{checksum}  {f}\n" for f in files).encode()
    (folder / "files.sha256").write_bytes(data)
    (folder / "review.json").write_text(json.dumps(dict(
        round=current["round"] if current else "initial", kind=kind, log=(current or {}).get("log"),
        manifest=hashlib.sha256(data).hexdigest(), restored=True, reconciled=True, pending=[], frozen=[])))
    return str(folder)


# 固定的 #31 英文关服证据，不模拟真实玩家或线上插件数据。
BEGIN = """Starting minecraft server version 26.3
This server is running Folia version 26.3-31-ver/26.3.x
[TeaNeko MC] Enabling TeaNekoMC vMC-1.8.0
[TeaNeko MC] TeaNeko MC 插件与 Spring Boot 应用上下文已启用。
Done (1.2s)!
[TeaNeko MC] 猫猫工坊: 已读取 4 台机器，等待核对已加载区块。"""
READY = "[TeaNeko MC] 猫猫工坊: 工坊恢复就绪，区块补扫和观察者初始化完成，生产与物流已开放。"
STORAGE = "已完成 Folia 26.3 Build 31 的存储保护注入。"
DRAINED = "[TeaNeko MC] 猫猫工坊: 停服排空完成，已受理的工坊写入已全部结束。"
END = """[RegionShutdownThread] Awaiting scheduler termination for 60s...
[RegionShutdownThread] Scheduler halted
Stopping server
[TeaNeko MC] Disabling TeaNekoMC vMC-1.8.0
[TeaNeko MC] TeaNeko MC 插件已停用。
[RegionShutdownThread] Saved world data for world 'minecraft:overworld'
[RegionShutdownThread] Saved world data for world 'minecraft:the_nether'
[RegionShutdownThread] Saved world data for world 'minecraft:the_end'
[RegionShutdownThread] Saved all worlds
[RegionShutdownThread] Saved global world data.
[RegionShutdownThread] Saved all player data
Waiting for all RegionFile I/O tasks to complete...
All RegionFile I/O tasks to complete"""
STUB = """#!/usr/bin/env python3
import json
import sys
from pathlib import Path
if '-cp' in sys.argv:
    index = sys.argv.index('-cp')
    cp, main, mode, root, report, *extra = sys.argv[index + 1:]
    assert main == 'org.zexnocs.teaneko.mc.feature.workshop.WorkshopRecovery'
    assert root == str(Path.cwd()) and Path(report).parent == Path(root).parent / '.mc-guard'
    assert cp.split(':')[0].endswith('plugins/TeaNeko-MC-test.jar')
    assert 'versions/26.3/folia-26.3.jar' in cp
    state = Path('ledger.json')
    doc = json.loads(state.read_text()) if state.exists() else {}
    doc = dict(dict(archive='e52bc0e9-d011-4672-85ec-de354066ab17', input='c' * 64, clean=True,
                    pending=[], decisions=[]), **doc, mode=mode)
    doc.setdefault('output', doc['input'])
    assert '-Dspring.profiles.active=prod' in sys.argv
    if mode == 'prepare':
        assert extra == [doc['input']] and doc['archive'] is None
        assert doc.get('fresh') or doc.get('initializing')
        assert json.loads((Path(report).parent / 'state.json').read_text())['phase'] == 'pending'
        if Path('prepare-failure').exists():
            sys.exit(1)
        if Path('ticket-only').exists():
            state.write_text(json.dumps(dict(archive=None, initializing=True, fresh=False, input='b' * 64)))
            sys.exit(1)
        archive = 'e52bc0e9-d011-4672-85ec-de354066ab17'
        state.write_text(json.dumps(dict(archive=archive, initializing=True, fresh=False, input='e' * 64)))
        doc.update(archive=archive, output='e' * 64, initializing=True, fresh=False)
    elif mode != 'inspect':
        assert mode in ('recover', 'migrate') and extra == [doc['input']]
        if not Path('still-pending').exists():
            state.write_text(json.dumps(dict(input='d' * 64)))
            doc.update(output='d' * 64, legacy=False, archive='e52bc0e9-d011-4672-85ec-de354066ab17',
                       clean=True, pending=[], redo=False)
            if Path('changed-after').exists():
                doc.update(output='f' * 64)
    with Path(report).open('x') as out:
        json.dump(doc, out)
    sys.exit(0)
with open('starts', 'a') as f:
    print(' '.join(sys.argv[1:]), file=f)
def log(s):
    for line in s.splitlines():
        print('[2026-12-25 10:23:44 INFO]: ' + line, flush=True)
if 'bootstrap/TeaNeko-FoliaBootstrap.jar' in sys.argv and not Path('no-hook').exists():
    print('已完成 Folia 26.3 Build 31 的连接注入。')
if Path('storage').exists():
    print(%r)
log(%r)
if Path('notice').exists():
    log(Path('notice').read_text())
if Path('scanner-failure').exists():
    print('[03:50:12 ERROR]: [NoLogger] TaskFuture: 执行任务：CacheService-清理缓存任务 时发生未处理的异常。')
    print('-> 异常信息: TaskStageScanner 尚未就绪，请检查首次扫描结果。')
if not Path('no-ready').exists():
    log(%r)
if Path('early-drain').exists():
    log(%r)
print('test-input', flush=True)
cmd = input()
if cmd == 'warn':
    print('[10:23:44 WARN]: Failed to save player data')
if cmd == 'failure':
    print('[10:23:44 ERROR]: [TeaNeko MC] 猫猫工坊: 工坊恢复失败，已保留方块保护并关闭生产与物流。')
if cmd == 'disabled':
    log('[TeaNeko MC] Disabling TeaNekoMC vMC-1.8.0')
if cmd == 'old':
    log(%r)
if cmd in ('drain', 'twice'):
    log(%r)
if cmd == 'twice':
    log(%r)
if cmd != 'cut':
    log(%r)
if cmd == 'late':
    log(%r)
sys.exit(8 if cmd == 'nonzero' else 0)
""" % (STORAGE, BEGIN, READY, DRAINED, BEGIN, DRAINED, DRAINED, END, DRAINED)


class GuardTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.base = Path(directory.name)
        self.mc = self.base / "mc"
        self.storage = self.base / ".mc-guard"
        self.env = dict(os.environ, HOME=str(self.base))
        environment = self.base / "private env"
        environment.write_text(
            "TEANEKO_MC_DATABASE_USERNAME=fixture\nTEANEKO_MC_DATABASE_PASSWORD=''\n")
        source = Path(fixture(self.base, "seed"))
        shutil.copytree(source / "mc", self.mc)
        self.site = self.base / "site"
        shutil.copytree(source / "distribution", self.site)
        (self.site / "sites-available").mkdir()
        (self.site / "pack-site.conf").rename(self.site / "sites-available/pack-site.conf")
        dump = self.base / "mysqldump"
        dump.write_text("#!/bin/sh\nfor arg do last=$arg; done\n[ \"$last\" = fixture ] || exit 1\n"
                        "echo 'CREATE TABLE `general_data` (id int);'\n"
                        "echo '-- Dump completed on 2026-12-25'\n")
        dump.chmod(0o700)
        self.env["PATH"] = str(self.base) + os.pathsep + self.env["PATH"]
        (self.mc / ".folia-stable.json").write_text(json.dumps(
            dict(version="26.3", build=31, sha256=hashlib.sha256(b"stub").hexdigest())))
        self.pair()
        (self.mc / "versions/26.3").mkdir(parents=True)
        (self.mc / "versions/26.3/folia-26.3.jar").write_bytes(b"patched")
        (self.mc / "folia.jar").write_bytes(b"stub")
        java = self.mc / "java"
        java.write_text(STUB)
        java.chmod(0o700)
        here = Path(__file__).parent
        script = (here / "guard.py").read_text()
        self.settings = self.mc / "guard.local.json"
        self.settings.write_text(json.dumps(dict(java=str(java), environment=str(environment),
                                                 site=str(self.site / "sites-available/pack-site.conf"),
                                                 nginx=str(self.site), packs=str(self.site / "zips"),
                                                 database="fixture")))
        script = script.replace("c6c4db65d72cad13f3c6b3ebb994298c787db4b71e849ce44153876b349a086e",
                                hashlib.sha256(b"stub").hexdigest())
        (self.mc / "guard.py").write_text(script)
        shutil.copyfile(here / "start.sh", self.mc / "start.sh")
        (self.mc / "start.sh").chmod(0o700)

    def pair(self, plugin=None, boot=None):
        """分别装入共享接口的模拟字节。旧发布版没有该接口。"""
        key = "org/zexnocs/teaneko/mc/core/storage/bridge/IFoliaStorage.class"
        with zipfile.ZipFile(self.mc / "plugins/TeaNeko-MC-test.jar", "w") as jar:
            jar.writestr("org/zexnocs/teaneko/mc/TeaNekoMCPlugin.class", b"entry")
            if plugin is not None:
                jar.writestr(key, plugin)
                jar.writestr("org/zexnocs/teaneko/mc/feature/workshop/WorkshopRecovery.class", b"recovery")
        with zipfile.ZipFile(self.mc / "bootstrap/TeaNeko-FoliaBootstrap.jar", "w") as jar:
            jar.writestr("org/zexnocs/folia/FoliaBootstrap.class", b"entry")
            if boot is not None:
                jar.writestr(key, boot)

    def command(self, *args, ok=True, sh=False):
        cmd = (["sh"] if sh else []) + ["./start.sh", *args]
        result = subprocess.run(cmd, cwd=self.mc, env=self.env, timeout=5,
                                input="", text=True, capture_output=True)
        self.assertEqual(result.returncode == 0, ok, result.stdout + result.stderr)
        return result

    def state(self):
        return json.loads((self.storage / "state.json").read_text())

    def init(self):
        self.command("init", fixture(self.base, "initial"))
        return self.state()["round"]

    def start(self, *args):
        p = subprocess.Popen(["./start.sh", *args], cwd=self.mc, env=self.env, stdin=subprocess.PIPE,
                             stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        self.addCleanup(self.close, p)
        # 读到 Done 后再登记，防止用固定等待时间掩盖启动竞态。
        with selectors.DefaultSelector() as sel:
            sel.register(p.stdout, selectors.EVENT_READ)
            output = b""
            while b"test-input" not in output:
                self.assertTrue(sel.select(timeout=5))
                data = os.read(p.stdout.fileno(), 65536)
                self.assertTrue(data, output)
                output += data
        return p

    @staticmethod
    def close(p):
        if p.poll() is None:
            p.terminate()
        p.communicate(timeout=5)

    def stop(self, cmd="stop", planned=True):
        number = self.init()
        p = self.start("--offline")
        if planned:
            self.command("plan", number)
        p.communicate(cmd + "\n", timeout=5)
        return number, fixture(self.base, "next", self.state(), "approve")

    def test_normal(self):
        number = self.init()
        before = self.state()
        self.command("--check")
        self.command("--update-only", ok=False)
        self.command(ok=False, sh=True)
        self.assertEqual(before, self.state())
        p = self.start()
        self.command("ready", number)
        self.command(ok=False)
        self.command(sh=True, ok=False)
        self.command("plan", "old", ok=False)
        self.command("plan", number)
        self.command("ready", number, ok=False)
        self.command("plan", number, ok=False)
        p.communicate("stop\n", timeout=5)
        self.assertEqual(p.returncode, 0)
        self.command(sh=True, ok=False)
        self.command(ok=False)
        proof = fixture(self.base, "next", self.state(), "approve")
        self.command("approve", "old", proof, ok=False)
        self.command("approve", number, proof)
        self.command("approve", number, proof, ok=False)
        p = self.start("--plain")
        self.command("--offline", ok=False)
        p.communicate("stop\n", timeout=5)
        lines = (self.mc / "starts").read_text().splitlines()
        self.assertEqual(len(lines), 2)
        self.assertTrue(all("-Dspring.profiles.active=prod" in line for line in lines))
        self.assertIn("TeaNeko-FoliaBootstrap.jar", lines[0])
        self.assertIn("-jar folia.jar nogui", lines[1])

    def test_storage_pair_checked_before_consuming_approval(self):
        self.init()
        for plugin, boot in ((b"v1", None), (b"v1", b"v2"), (None, b"v1")):
            self.pair(plugin, boot)
            self.command("--check", ok=False)
            self.command(ok=False)
        self.pair(b"v1", b"v1")
        self.command("--plain", ok=False)
        self.command("--check")
        self.assertFalse((self.mc / "starts").exists())

    def test_storage_requires_hook_before_ready(self):
        self.pair(b"v1", b"v1")
        n = self.init()
        p = self.start()
        self.command("ready", n, ok=False)
        self.command("plan", n)
        p.communicate("drain\n", timeout=5)
        self.command("routine", n, "--reconciled", ok=False)

    def test_storage_drain_and_restart(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        n = self.init()
        p = self.start()
        self.command("ready", n)
        self.command("plan", n)
        p.communicate("drain\n", timeout=5)
        self.command("routine", n, "--reconciled")
        self.command("--check")
        self.command("--plain", ok=False)

    def test_storage_stays_required_after_recovery(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        n, _ = self.stop("cut")
        self.command("recover", n, fixture(self.base, "restored", self.state(), "recover"))
        self.command("--check")
        self.pair()
        self.command("--check", ok=False)
        self.command("--plain", ok=False)

    def test_handback_covers_protected_saves(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        number, proof = self.stop("drain")
        marker = self.mc / "plugins/TeaNekoMC/workshop-bound-v2.json"
        marker.write_bytes(b"bound")
        self.command("approve", number, proof, ok=False)
        backup = Path(proof)
        manifest = backup / "files.sha256"
        review = backup / "review.json"
        for file in (marker, self.mc / "teaneko-storage/units/unit",
                     self.mc / "world/players/data/second.dat",
                     self.mc / "world/dimensions/minecraft/overworld/region/example.mca.teaneko"):
            if file != marker:
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_bytes(b"save")
                self.command("approve", number, proof, ok=False)
            name = "mc/" + str(file.relative_to(self.mc))
            (backup / name).parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(file, backup / name)
            with manifest.open("a") as out:
                print(hashlib.sha256(file.read_bytes()).hexdigest(), " " + name, file=out)
            data = json.loads(review.read_text())
            data["manifest"] = hashlib.sha256(manifest.read_bytes()).hexdigest()
            review.write_text(json.dumps(data))
        player = self.mc / "world/players/data/second.dat"
        player.write_bytes(b"changed")
        self.command("approve", number, proof, ok=False)
        player.unlink()
        self.command("approve", number, proof, ok=False)
        os.link(backup / "mc/world/players/data/second.dat", player)
        self.command("approve", number, proof, ok=False)
        self.assertEqual("ended", self.state()["phase"])
        player.unlink()
        player.write_bytes(b"save")
        self.command("approve", number, proof)
        self.assertEqual("ready", self.state()["phase"])

    def test_routine_rejects_replaced_pair_before_invoking_it(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        n, _ = self.stop("drain")
        before = set(self.storage.glob("workshop-*.json"))
        self.assertTrue(before)
        self.pair(b"v2", b"v2")
        self.command("routine", n, "--reconciled", ok=False)
        self.assertEqual(before, set(self.storage.glob("workshop-*.json")))
        self.assertEqual("ended", self.state()["phase"])

    def test_workshop_tool_respects_routine_approval(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        n, _ = self.stop("drain")
        self.command("routine", n, "--reconciled")
        n = self.state()["round"]
        self.command("workshop", "inspect", n)
        before = set(self.storage.glob("workshop-*.json"))
        self.pair(b"v2", b"v2")
        self.command("workshop", "inspect", n, ok=False)
        self.assertEqual(before, set(self.storage.glob("workshop-*.json")))
        self.assertEqual("ready", self.state()["phase"])

    def test_storage_drain_before_plan_does_not_count(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        (self.mc / "early-drain").touch()
        n, proof = self.stop()
        self.command("approve", n, proof, ok=False)

    def test_existing_storage_needs_current_writers(self):
        self.init()
        (self.mc / "teaneko-storage").mkdir()
        self.command("--check", ok=False)
        self.command("--plain", ok=False)
        self.assertFalse((self.mc / "starts").exists())

    def test_first_ticket_already_rules_out_old_writer(self):
        n = self.init()
        data = self.mc / "plugins/TeaNekoMC"
        data.mkdir(exist_ok=True)
        for name in ("workshop-initial-v2.json", "workshop-bound-v2.json"):
            marker = data / name
            marker.touch()
            self.command("--check", ok=False)
            self.command("--plain", ok=False)
            self.assertEqual(self.state()["round"], n)
            self.assertFalse((self.mc / "starts").exists())
            marker.unlink()

    def test_workshop_lock_and_dirty_exit(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        number = self.init()
        p = self.start()
        self.command("workshop", "inspect", number, ok=False)
        self.command("plan", number)
        p.communicate("drain\n", timeout=5)
        (self.mc / "ledger.json").write_text(json.dumps(dict(pending=["order"], clean=False)))
        self.command("routine", number, "--reconciled", ok=False)
        self.command("approve", number, fixture(self.base, "next", self.state(), "approve"), ok=False)
        self.assertEqual(self.state()["phase"], "ended")

    def test_workshop_recovery_requires_same_input_and_another_check(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        n, _ = self.stop("cut")
        ledger = self.mc / "ledger.json"
        ledger.write_text(json.dumps(dict(clean=False, pending=["order"], redo=True)))
        before = self.state()
        self.command("workshop", "inspect", "0" * 32, ok=False)
        self.assertIn("c" * 64, self.command("workshop", "inspect", n).stdout)
        self.command("workshop", "recover", n, "a" * 64, ok=False)
        self.command("workshop", "migrate", n, "c" * 64, ok=False)
        hold = self.mc / "still-pending"
        hold.touch()
        self.command("workshop", "recover", n, "c" * 64, ok=False)
        hold.unlink()
        self.command("workshop", "recover", n, "c" * 64)
        self.command("workshop", "recover", n, "c" * 64, ok=False)
        self.assertEqual(self.state(), before)
        self.command("--check", ok=False)
        self.command("recover", n, fixture(self.base, "checked", self.state(), "recover"))
        self.command("--check")
        ledger.write_text(json.dumps(dict(input="e" * 64)))
        self.command("--check", ok=False)
        self.command(ok=False)
        self.assertEqual(self.state()["phase"], "ready")

    def test_workshop_first_baseline_and_migration(self):
        self.pair(b"v1", b"v1")
        n = self.init()
        ledger = self.mc / "ledger.json"
        ledger.write_text(json.dumps(dict(archive=None, fresh=True)))
        self.command("--check")
        ledger.write_text(json.dumps(dict(archive=None, legacy=True, clean=False)))
        self.command("--check", ok=False)
        self.command("workshop", "inspect", n)
        self.command("workshop", "recover", n, "c" * 64, ok=False)
        self.command("workshop", "migrate", n, "c" * 64)
        self.assertEqual(self.state()["round"], n)
        self.command("--check")
        self.command("workshop", "migrate", n, "d" * 64, ok=False)
        ledger.write_text(json.dumps(dict(archive="96aa5c13-439a-47c7-85c9-b3069bf59290", input="d" * 64)))
        self.command("--check", ok=False)

    def test_workshop_rechecks_exact_recovery_result(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        n, _ = self.stop("cut")
        before = self.state()
        (self.mc / "ledger.json").write_text(json.dumps(dict(clean=False, pending=["order"])))
        (self.mc / "changed-after").touch()
        self.command("workshop", "recover", n, "c" * 64, ok=False)
        self.assertEqual(self.state(), before)
        self.command("--check", ok=False)

    def test_existing_database_cannot_be_replaced_by_empty(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        n, _ = self.stop("drain")
        before = self.state()
        self.assertTrue(before["archive"])
        ledger = self.mc / "ledger.json"
        ledger.write_text(json.dumps(dict(fresh=True)))
        self.command("routine", n, "--reconciled", ok=False)
        self.command("recover", n, fixture(self.base, "restored", before, "recover"), ok=False)
        self.assertEqual(before, self.state())

    def test_first_start_cut_only_accepts_the_same_empty_input(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        ledger = self.mc / "ledger.json"
        ledger.write_text(json.dumps(dict(archive=None, fresh=True)))
        n = self.init()
        (self.mc / "prepare-failure").touch()
        self.command(ok=False)
        self.assertEqual("pending", self.state()["phase"])
        self.assertFalse((self.mc / "starts").exists())
        restored = fixture(self.base, "restored", self.state(), "recover")
        ledger.write_text(json.dumps(dict(archive=None, fresh=True, input="a" * 64)))
        self.command("recover", n, restored, ok=False)
        ledger.write_text(json.dumps(dict(archive=None, fresh=True)))
        self.command("recover", n, restored)
        self.command("--check")

    def test_initialization_can_resume_but_not_reissue(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        ledger = self.mc / "ledger.json"
        ledger.write_text(json.dumps(dict(archive=None, fresh=True)))
        n = self.init()
        self.command("--check")
        self.assertFalse(list(self.storage.glob("workshop-*-prepare-*.json")))
        p = self.start()
        p.communicate("cut\n", timeout=5)
        current = self.state()
        self.assertTrue(current["initializing"])
        ticket = ledger.read_bytes()
        self.assertEqual(json.loads(ticket)["input"], current["proof"]["workshop"])
        restored = fixture(self.base, "restored", current, "recover")
        ledger.write_text(json.dumps(dict(archive=None, fresh=True)))
        self.command("recover", n, restored, ok=False)
        ledger.write_bytes(ticket)
        self.command("recover", n, restored)
        second = self.state()["round"]
        p = self.start()
        ledger.write_text(json.dumps(dict(input="d" * 64)))
        self.command("plan", second)
        p.communicate("drain\n", timeout=5)
        self.command("routine", second, "--reconciled")
        self.assertFalse(self.state()["initializing"])
        self.assertTrue(self.state()["archive"])
        self.assertEqual(1, len(list(self.storage.glob("workshop-*-prepare-*.json"))))
        self.command("--check")

    def test_ticket_created_before_archive(self):
        self.pair(b"v1", b"v1")
        (self.mc / "storage").touch()
        ledger = self.mc / "ledger.json"
        ledger.write_text(json.dumps(dict(archive=None, fresh=True)))
        n = self.init()
        mark = self.mc / "ticket-only"
        mark.touch()
        self.command(ok=False)
        self.assertTrue(json.loads(ledger.read_bytes())["initializing"])
        self.assertFalse((self.mc / "starts").exists())
        mark.unlink()
        self.command("recover", n, fixture(self.base, "restored", self.state(), "recover"))
        self.command("--check")
        self.assertIsNone(json.loads(ledger.read_bytes())["archive"])
        p = self.start()
        self.assertTrue(self.state()["archive"])
        self.assertEqual("e" * 64, self.state()["proof"]["workshop"])
        p.communicate("cut\n", timeout=5)

    def test_workshop_invalid_proof_cannot_launch(self):
        self.pair(b"v1", b"v1")
        self.init()
        for bad in (dict(clean="true"), dict(pending=["conflict"]), dict(clean=False),
                    dict(archive=None), dict(fresh=True), dict(initializing=True), dict(redo=True), dict(input="missing"),
                    dict(output="f" * 64)):
            with self.subTest(report=bad):
                (self.mc / "ledger.json").write_text(json.dumps(bad))
                self.command("--check", ok=False)
        self.assertFalse((self.mc / "starts").exists())

    def test_bad_state(self):
        self.command(ok=False)
        self.init()
        (self.mc / "folia.jar").write_bytes(b"wrong")
        self.command(ok=False)
        (self.mc / "folia.jar").write_bytes(b"stub")
        (self.storage / "state.json").write_text("{")
        self.command(ok=False)
        self.command("init", self.base / "initial", ok=False)
        self.assertFalse((self.mc / "starts").exists())

    def test_no_ready(self):
        (self.mc / "no-ready").touch()
        n = self.init()
        p = self.start()
        self.command("ready", n, ok=False)
        self.command("plan", n)
        p.communicate("stop\n", timeout=5)
        proof = fixture(self.base, "next", self.state(), "approve")
        self.command("approve", n, proof, ok=False)

    def test_no_hook(self):
        (self.mc / "no-hook").touch()
        n, proof = self.stop()
        self.command("approve", n, proof, ok=False)

    def test_ready_after_scanner_failure(self):
        (self.mc / "scanner-failure").touch()
        n = self.init()
        p = self.start()
        self.command("ready", n, ok=False)
        self.command("plan", n)
        p.communicate("stop\n", timeout=5)
        self.assertEqual(p.returncode, 0)
        proof = fixture(self.base, "next", self.state(), "approve")
        self.command("approve", n, proof, ok=False)

    def test_lost_backup(self):
        self.init()
        (self.base / "initial/mc/world/level.dat").unlink()
        self.command("--check", ok=False)
        self.command(ok=False)
        self.assertFalse((self.mc / "starts").exists())

    def test_no_intent(self):
        number, proof = self.stop(planned=False)
        self.command("plan", number, ok=False)
        self.command("approve", number, proof, ok=False)
        self.command(ok=False)

    def test_replay(self):
        number = self.init()
        state = self.storage / "state.json"
        old = state.read_bytes()
        self.start().communicate("stop\n", timeout=5)
        state.write_bytes(old)
        self.command(ok=False)
        self.assertTrue((self.storage / number).exists())
        self.command("recover", number, fixture(self.base, "replay", self.state(), "recover"), ok=False)

    def test_loss_after_consuming_directory_before_pending(self):
        number = self.init()
        (self.storage / number).mkdir()
        self.assertIn("pending", self.command("status").stdout)
        self.command("--check", ok=False)
        self.command(ok=False)
        self.command("approve", number, fixture(self.base, "approval", self.state(), "approve"), ok=False)
        self.command("recover", number, fixture(self.base, "rechecked", self.state(), "recover"))
        self.assertNotEqual(self.state()["round"], number)
        self.command("--check")
        self.assertFalse((self.mc / "starts").exists())

    def test_missing_log(self):
        number, proof = self.stop()
        log = self.storage / number / "console.log"
        log.write_bytes(log.read_bytes()[:-8])
        self.command("approve", number, proof, ok=False)

    def test_signal(self):
        n = self.init()
        child = self.start()
        self.command("plan", n)
        child.send_signal(signal.SIGTERM)
        child.communicate(timeout=5)
        self.assertTrue(self.state()["interrupted"])
        self.command(ok=False)

    def test_kill(self):
        n = self.init()
        child = self.start()
        os.kill(json.loads((self.storage / n / "pid").read_text()), signal.SIGKILL)
        child.communicate(timeout=5)
        self.assertEqual(self.state()["code"], -9)
        self.command(sh=True, ok=False)
        self.command(ok=False)
        self.command("recover", n, fixture(self.base, "restored", self.state(), "recover"))
        self.command("--check")

    def test_parent_loss(self):
        n = self.init()
        p = self.start()
        p.kill()
        p.wait(timeout=5)
        self.assertIn("持锁", self.command(ok=False).stderr)
        p.communicate("stop\n", timeout=5)
        self.assertEqual(self.state()["phase"], "pending")
        self.command(ok=False)
        self.assertEqual(n, self.state()["round"])

    def test_incomplete(self):
        number, proof = self.stop()
        (Path(proof) / "fixture.sql").write_bytes(b"")
        self.command("approve", number, proof, ok=False)
        self.command(ok=False)

    def test_regular_chat(self):
        (self.mc / "notice").write_text(
            "<Alex> 结果待核，工坊恢复失败\nSystem chat: [Server] 异常停用，预热放置区域失败\n"
            "[Server] [TeaNeko MC] 猫猫工坊: 存在结果待核的外部交付")
        n = self.init()
        p = self.start()
        self.command("ready", n)
        self.command("plan", n)
        p.communicate("stop\n", timeout=5)
        self.command("routine", n, "--reconciled")

    def test_workshop_notice(self):
        (self.mc / "notice").write_text("[TeaNeko MC] 猫猫工坊: 存在结果待核的外部交付，已冻结原端点和机器")
        n = self.init()
        p = self.start()
        self.command("ready", n, ok=False)
        self.command("plan", n)
        p.communicate("stop\n", timeout=5)
        self.command("routine", n, "--reconciled", ok=False)

    def test_private_settings_required(self):
        self.settings.unlink()
        self.command("init", fixture(self.base, "missing-settings"), ok=False)
        self.assertFalse((self.storage / "state.json").exists())

    def test_invalid_database_name(self):
        config = json.loads(self.settings.read_text())
        config["database"] = "../other"
        self.settings.write_text(json.dumps(config))
        self.command("init", fixture(self.base, "unsafe-name"), ok=False)
        self.assertFalse((self.storage / "state.json").exists())

    def test_routine(self):
        n, _ = self.stop()
        self.command("routine", n, "--unchecked", ok=False)
        self.command("routine", n, "--reconciled")
        self.command("routine", n, "--reconciled", ok=False)
        self.command("--plain", ok=False)
        first = Path(self.state()["proof"]["directory"])
        info = json.loads((first / "review.json").read_text())
        self.assertIs(info["restored"], False)
        self.assertEqual(info["round"], n)
        n = self.state()["round"]
        p = self.start()
        (self.mc / "world/level.dat").write_bytes(b"next")
        self.command("plan", n)
        p.communicate("stop\n", timeout=5)
        self.command("routine", n, "--reconciled")
        second = Path(self.state()["proof"]["directory"])
        self.assertTrue((first / "mc/folia.jar").samefile(second / "mc/folia.jar"))
        self.assertFalse((self.mc / "folia.jar").samefile(second / "mc/folia.jar"))
        self.assertEqual((first / "mc/world/level.dat").read_bytes(), b"fixture")
        self.assertEqual((second / "mc/world/level.dat").read_bytes(), b"next")
        shutil.rmtree(first)
        self.command("--check")
        (self.site / "zips/test.zip").write_bytes(b"changed")
        self.command(ok=False)

    def test_routine_changed_plugin(self):
        n, _ = self.stop()
        (self.mc / "plugins/TeaNeko-MC-test.jar").write_bytes(b"updated")
        self.command("routine", n, "--reconciled", ok=False)
        self.command(ok=False)

    def test_routine_without_plan(self):
        n, _ = self.stop(planned=False)
        self.command("routine", n, "--reconciled", ok=False)
        self.command(ok=False)

    def test_routine_cannot_replace_full_review(self):
        n, folder = self.stop()
        for kind in ("approve", "recover"):
            review = Path(folder) / "review.json"
            record = json.loads(review.read_text())
            review.write_text(json.dumps(dict(record, kind=kind, restored=False)))
            self.command(kind, n, folder, ok=False)
        self.command(ok=False)

    def test_routine_missing_dimension(self):
        n, _ = self.stop()
        (self.mc / "world/dimensions/minecraft/the_end/region/example.mca").unlink()
        self.command("routine", n, "--reconciled", ok=False)
        self.command(ok=False)

    def test_routine_truncated_dump(self):
        n, _ = self.stop()
        (self.base / "mysqldump").write_text("#!/bin/sh\necho 'CREATE TABLE `general_data` (id int);'\n")
        self.command("routine", n, "--reconciled", ok=False)
        self.command(ok=False)

    def test_frozen(self):
        number, proof = self.stop()
        review = Path(proof) / "review.json"
        info = json.loads(review.read_text())
        for key in ("pending", "frozen"):
            review.write_text(json.dumps(dict(info, **{key: ["unresolved"]})))
            self.command("approve", number, proof, ok=False)
        self.command(ok=False)

    def test_dirty_approval(self):
        self.init()
        (self.base / "initial/review.json").write_text("{}")
        self.command(ok=False)
        self.assertFalse((self.mc / "starts").exists())

    def test_broken_state_write(self):
        self.init()
        # 将本测试副本的状态替换改为真实的文件系统异常，确认不进入子进程。
        script = self.mc / "guard.py"
        script.write_text(script.read_text().replace("os.replace(f.name, path)", "os.replace(f.name, BASE)"))
        self.command(ok=False)
        self.assertFalse((self.mc / "starts").exists())
        self.command("--check", ok=False)


def rejection(case):
    def test(self):
        if case in ("stop", "twice", "late"):
            self.pair(b"v1", b"v1")
            (self.mc / "storage").touch()
        number, proof = self.stop(case)
        if case != "nonzero":
            self.assertEqual(self.state()["code"], 0)
        self.command("approve", number, proof, ok=False)
        self.command("routine", number, "--reconciled", ok=False)
        self.command(ok=False)
    return test


for reason in ("warn", "failure", "disabled", "cut", "nonzero", "old", "stop", "twice", "late"):
    setattr(GuardTest, "test_" + reason, rejection(reason))

if __name__ == "__main__":
    unittest.main()
