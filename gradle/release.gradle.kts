import groovy.json.JsonSlurper
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties
import java.util.zip.ZipFile

// 仅显式发布检查读取本地标签。普通构建、补做旧版和离线开发都不占号、不改号。
val pluginVersion = project.version.toString()
val versions = Properties().apply {
    file("version.properties").inputStream().use { load(it) }
}
val batch = providers.gradleProperty("releaseTargets").orElse("plugin,26.3,26.2").map { selected ->
    selected.split(',').associate { target ->
        require(target in setOf("plugin", "26.3", "26.2")) { "未知的发布目标「$target」，可选 plugin、26.3、26.2。" }
        val key = if (target == "plugin") "version" else "renderVersion.$target"
        target to requireNotNull(versions.getProperty(key)) { "version.properties 缺少 $key。" }
    }
}
val pluginTags = providers.exec {
    commandLine("git", "--no-optional-locks", "tag", "--list", "MC-*")
}.standardOutput.asText

val verifyReleaseVersions = tasks.register("verifyReleaseVersions") {
    group = "verification"
    description = "按本地标签和已发布链接检查本批插件与 Render 版本，不联网、不写入。"
    doLast {
        // 只认发布链接，避免把尚未发布的说明草稿、文件示例和育种规则当成发布记录。
        val link = Regex(
            """https://github\.com/Tea-Neko-Party/(TeaNeko-paperMC|TeaNeko-MC-Render)/releases/(?:tag|download)/([a-zA-Z0-9.-]+)"""
        )
        val published = fileTree("docs/changelog") { include("MC-*.md") }.files
            .flatMap { link.findAll(it.readText()).toList() }
            .groupBy({ it.groupValues[1] }, { it.groupValues[2] })
        val part = "(0|[1-9][0-9]*)"
        val base = """$part\.$part\.$part"""
        for ((target, version) in batch.get()) {
            val plugin = target == "plugin"
            val format = Regex(when (target) {
                "plugin" -> "MC-$base"
                "26.2" -> """v$base-beta\.$part"""
                else -> "v$base"
            })
            val tag = if (plugin) version else "v$version"
            val candidate = requireNotNull(format.matchEntire(tag)) {
                "发布目标 $target 的版本格式无效：$version。插件用 MC-X.Y.Z，26.3 用 X.Y.Z，26.2 用 X.Y.Z-beta.N。"
            }
            val tags = if (plugin) {
                val local = if (file(".git").exists()) pluginTags.get().lines() else emptyList()
                (published["TeaNeko-paperMC"].orEmpty() + local).map { it.replace(Regex("""-r\d+$"""), "") }
            } else {
                published["TeaNeko-MC-Render"].orEmpty()
            }
            // 分段作数值比较，补丁 10 高于 9，测试版的序号只在同一基础版本内比较。
            val order = compareBy<MatchResult>({ it.groupValues[1].toBigInteger() },
                { it.groupValues[2].toBigInteger() }, { it.groupValues[3].toBigInteger() },
                { it.groupValues.getOrElse(4) { "0" }.toBigInteger() })
            val latest = requireNotNull(tags.mapNotNull(format::matchEntire).maxWithOrNull(order)) {
                "找不到 $target 的已发版本，请核对本地标签与 docs/changelog 中的发布链接。"
            }
            require(order.compare(candidate, latest) > 0) {
                "$target 的发布标签 $tag 必须高于已占用的 ${latest.value}，禁止重号或回退。"
            }
            logger.lifecycle("$target 发布号核对通过，已发 ${latest.value}，本批 $tag。")
        }
    }
}

fun ZipFile.entryBytes(path: String): ByteArray {
    val entry = requireNotNull(getEntry(path)) { "$name 缺少 $path。" }
    return getInputStream(entry).use { it.readBytes() }
}

tasks.register("verifyRelease") {
    group = "verification"
    description = "只读核对已构建的发布件，按版本精确选取，不重建或选择其他旧文件。"
    dependsOn(verifyReleaseVersions)
    mustRunAfter("shadowJar", "resourcePack", "foliaBootstrap")
    doLast {
        val targets = batch.get()
        fun artifact(path: String): File {
            val output = file(path)
            require(output.isFile) { "未找到 $path，请先构建本批成品。" }
            return output
        }
        val pack = artifact("build/resourcepack/TeaNeko-$pluginVersion.zip")
        val sha1 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(pack.readBytes()))
        require(sha1 == artifact("$pack.sha1").readText().trim()) { "资源包与 SHA-1 文件不一致。" }
        // 单看同源索引无法发现 JAR 打包时漏掉或替换了目录，按本次所选目标逐件比较原始字节。
        val npcPath = "assets/teaneko/npc/catalog.json"
        val (assets, npcCatalog) = ZipFile(pack).use {
            it.entryBytes("teaneko-assets.index") to it.entryBytes(npcPath)
        }
        if ("plugin" in targets) {
            val game = versions.getProperty("foliaVersion")
            val build = versions.getProperty("foliaBuild")
            val plugin = artifact("build/libs/TeaNeko-$pluginVersion.jar")
            require(pluginVersion == targets["plugin"]) { "插件版本已改变，请重新构建。" }
            ZipFile(plugin).use { jar ->
                val descriptor = jar.entryBytes("plugin.yml").decodeToString().lines()
                val main = "org.zexnocs.teaneko.mc.TeaNekoMCPlugin"
                for (line in listOf("name: 'TeaNekoMC'", "main: '$main'", "version: '$pluginVersion'",
                    "api-version: '$game'", "folia-supported: true")) {
                    require(line in descriptor) { "${plugin.name} 的 plugin.yml 未匹配 $line。" }
                }
                require(jar.getEntry(main.replace('.', '/') + ".class") != null) { "缺少插件入口类。" }
                require(jar.getEntry("application-dev.properties") == null) { "插件误含开发配置。" }
                require(jar.entryBytes("teaneko-render.sha1").decodeToString().trim() == sha1 &&
                    jar.entryBytes("teaneko-assets.index").contentEquals(assets)) { "插件与资源包不匹配。" }
                require(jar.entryBytes(npcPath).contentEquals(npcCatalog)) { "插件的 NPC 姿势目录与资源包不一致。" }
            }
            val bootstrap = artifact("build/distributions/TeaNeko-FoliaBootstrap-$game-$build-$pluginVersion.zip")
            ZipFile(bootstrap).use { zip ->
                val launcher = artifact("build/folia-bootstrap/TeaNeko-FoliaBootstrap.jar")
                require(zip.entryBytes("bootstrap/${launcher.name}").contentEquals(launcher.readBytes())) {
                    "独立引导与本次构建不符。"
                }
                // 部署时解压的是整套引导。复用编译所用的锁定清单，防止漏包或混用旧依赖。
                val pins = Properties().apply {
                    file("src/foliaBootstrap/resources/folia-bootstrap.properties").inputStream().use { load(it) }
                }
                val digest = MessageDigest.getInstance("SHA-256")
                for (name in pins.stringPropertyNames().filter { it.endsWith(".jar") }) {
                    val hash = digest.digest(zip.entryBytes("bootstrap/lib/$name"))
                    require(HexFormat.of().formatHex(hash) == pins.getProperty(name)) { "引导依赖摘要不符：$name。" }
                }
            }
            logger.lifecycle("已核对 ${plugin.name} 和 ${bootstrap.name}。")
        }
        // 仅在验收 Render 时读取同批的播种材料，不将这份构建输入作为服务器发布件。
        val starters by lazy { artifact("$pack.starters").readBytes() }
        for ((game, version) in targets.filterKeys { it != "plugin" }) {
            val mod = artifact("client-mod/build/$game/libs/TeaNeko-Render-$game-$version.jar")
            ZipFile(mod).use { jar ->
                val metadata = JsonSlurper().parse(jar.entryBytes("fabric.mod.json")) as Map<*, *>
                val depends = metadata["depends"] as Map<*, *>
                require(metadata["id"] == "teaneko_render" && metadata["version"] == version &&
                    depends["minecraft"] == game) { "${mod.name} 内置标识、版本或游戏版本不匹配。" }
                require(jar.entryBytes("teaneko-assets.index").contentEquals(assets)) {
                    "${mod.name} 与资源包不是同一套素材。"
                }
                require(jar.entryBytes(npcPath).contentEquals(npcCatalog)) {
                    "${mod.name} 的 NPC 姿势目录与资源包不一致。"
                }
                require(starters.isNotEmpty() && jar.entryBytes("teaneko-starters.txt").contentEquals(starters)) {
                    "${mod.name} 的原版播种材料与同批清单不一致。"
                }
            }
            logger.lifecycle("已核对 ${mod.name}。原版播种材料与同批清单逐字节一致。")
        }
        logger.lifecycle("已核对 ${pack.name}，SHA-1 为 $sha1。发布前仍需核对各远端标签和 Release。")
    }
}
