"""使用隔离目录与模拟下载响应，验证稳定版选择、原子替换和存档隔离。"""

import hashlib
import io
import json
import os
import subprocess
import tempfile
import unittest
import zipfile
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest.mock import patch

import update_folia as updater


def published(version, number, channel="STABLE"):
    """模拟发布服务的元数据与包含下载声明的 Folia 核心。"""
    mojang = f"Mojang {version}".encode()
    with io.BytesIO() as buffer:
        with zipfile.ZipFile(buffer, "w") as jar:
            jar.writestr("version.json", json.dumps({"id": version, "java_version": 25}))
            jar.writestr("META-INF/versions.list", f"checksum\t{version}\t{version}/folia-{version}.jar\n")
            jar.writestr("META-INF/download-context", (
                f"{hashlib.sha256(mojang).hexdigest()}\t"
                f"https://piston-data.mojang.com/v1/objects/{'a' * 40}/server.jar\tmojang_{version}.jar"
            ))
            jar.writestr("build", str(number))
        payload = buffer.getvalue()
    digest = hashlib.sha256(payload).hexdigest()
    name = f"folia-{version}-{number}.jar"
    package = {
        "url": f"https://fill-data.papermc.io/v1/objects/{digest}/{name}",
        "name": name,
        "size": len(payload),
        "checksums": {"sha256": digest},
    }
    return {"id": number, "channel": channel, "downloads": {"server:default": package}}, payload, mojang


class StableFoliaTest(unittest.TestCase):
    """测试不连接网络，不使用开发服或生产存档。"""

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.addCleanup(os.chdir, Path.cwd())
        os.chdir(temp.name)
        self.enterContext(redirect_stdout(io.StringIO()))
        self.enterContext(redirect_stderr(io.StringIO()))
        self.enterContext(patch.object(updater, "fetch", side_effect=self.fetch))
        self.builds = {}
        self.files = {}
        self.publish("26.3", 31)
        self.publish("26.3", 9)
        self.publish("26.3", 32, "BETA")
        self.publish("26.4", 80, "ALPHA")
        self.publish("26.5", 1)
        self.world = Path("world/level.dat")
        self.world.parent.mkdir()
        self.world.write_bytes(b"world")

    def publish(self, version, number, channel="STABLE"):
        meta, data, vanilla = published(version, number, channel)
        self.builds.setdefault(version, []).append(meta)
        self.files[meta["downloads"]["server:default"]["url"]] = data
        self.files[f"mojang_{version}.jar"] = vanilla

    def fetch(self, url, output=None):
        if url == updater.API:
            return {"versions": {"test": list(self.builds)}}
        if output is None:
            return self.builds[url.split("/")[-2]]
        if url.startswith("https://piston-data.mojang.com/"):
            output.write_bytes(self.files[output.name])
        else:
            output.write_bytes(self.files[url])

    def test_check_skips_preview_builds_and_does_not_install(self):
        updater.update(True)
        self.assertFalse(updater.SERVER.exists())
        self.assertFalse(updater.RECEIPT.exists())
        self.assertEqual(31, updater.latest_stable()[0]["build"])

    def test_protected_server_cannot_update_or_fall_back_to_plain(self):
        Path("mc").mkdir()
        os.chdir("mc")
        updater.update(False)
        original = updater.SERVER.read_bytes()
        self.publish("26.4", 1)
        with patch.object(updater, "fetch") as request:
            for marker in (Path("teaneko-storage"), Path("../.mc-guard/state.json"),
                           Path("plugins/TeaNekoMC/workshop-initial-v2.json"),
                           Path("plugins/TeaNekoMC/workshop-bound-v2.json")):
                marker.parent.mkdir(exist_ok=True, parents=True)
                marker.touch()
                for args in ([], ["--offline"], ["--update-only"], ["--check"]):
                    with self.subTest(marker=marker, args=args), patch("sys.argv", ["update_folia.py", *args]):
                        self.assertEqual(1, updater.main())
                        self.assertEqual(original, updater.SERVER.read_bytes())
                marker.unlink()
            request.assert_not_called()

    def test_release_and_patch_upgrade_do_not_change_world(self):
        updater.update(False)
        original = updater.SERVER.read_bytes()
        original_receipt = updater.RECEIPT.read_bytes()
        self.publish("26.4", 1)
        self.publish("26.4.2", 6)
        self.publish("26.4.10", 2)
        self.publish("26.4.11", 9, "BETA")
        updater.update(False)
        self.assertEqual("26.4.10", json.loads(updater.RECEIPT.read_text())["version"])
        self.assertEqual(original, Path("folia.jar.bak").read_bytes())
        self.assertEqual(original_receipt, Path(".folia-stable.json.bak").read_bytes())
        updater.update(False)
        self.assertEqual(original, Path("folia.jar.bak").read_bytes())
        self.assertEqual(b"world", self.world.read_bytes())

    def test_bad_download_keeps_last_good_files(self):
        updater.update(False)
        core = updater.SERVER.read_bytes()
        record = updater.RECEIPT.read_bytes()
        self.publish("26.4", 1)
        package = self.builds["26.4"][-1]["downloads"]["server:default"]
        for key in (package["url"], "mojang_26.4.jar"):
            with self.subTest(key=key):
                data = self.files[key]
                self.files[key] = b"x" * len(data)
                with self.assertRaises(ValueError):
                    updater.update(False)
                self.files[key] = data
                self.assertEqual(core, updater.SERVER.read_bytes())
                self.assertEqual(record, updater.RECEIPT.read_bytes())
                self.assertEqual(b"world", self.world.read_bytes())

    def test_downgrade_is_rejected(self):
        updater.update(False)
        del self.builds["26.3"][0]
        with self.assertRaisesRegex(ValueError, "降级"):
            updater.update(False)

    def test_network_failure_can_start_only_verified_local_build(self):
        updater.update(False)
        with patch.object(updater, "fetch", side_effect=subprocess.CalledProcessError(28, "curl")):
            with patch("sys.argv", ["update_folia.py"]):
                self.assertEqual(0, updater.main())
            with patch("sys.argv", ["update_folia.py", "--update-only"]):
                self.assertEqual(1, updater.main())
            updater.SERVER.write_bytes(b"broken")
            with patch("sys.argv", ["update_folia.py"]):
                self.assertEqual(1, updater.main())

    def test_failed_record_write_restores_legacy_core_without_receipt(self):
        # 首次接管已有目录时，旧版没有本脚本生成的校验记录。
        _, legacy, _ = published("26.2", 1)
        updater.SERVER.write_bytes(legacy)
        self.fail_receipt_write()
        self.assertEqual(legacy, updater.SERVER.read_bytes())
        self.assertFalse(updater.RECEIPT.exists())
        self.assertEqual(b"world", self.world.read_bytes())

    def test_failed_record_write_restores_installed_core(self):
        updater.update(False)
        original = updater.SERVER.read_bytes()
        self.publish("26.4", 2)
        self.fail_receipt_write()
        self.assertEqual(original, updater.SERVER.read_bytes())
        self.assertTrue(updater.verified_local(updater.sha256(updater.SERVER)))

    def fail_receipt_write(self):
        replace = os.replace

        def fail_record(source, destination):
            if destination == updater.RECEIPT:
                raise OSError("模拟校验记录发布失败")
            replace(source, destination)

        with patch("update_folia.os.replace", side_effect=fail_record):
            with self.assertRaises(OSError):
                updater.update(False)
