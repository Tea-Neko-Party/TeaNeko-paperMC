import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    java
}

group = "org.zexnocs"
val versions = Properties().apply {
    file("../version.properties").inputStream().use { load(it) }
}
val game = providers.gradleProperty("clientGame").getOrElse(versions.getProperty("foliaVersion"))
val loader = "0.20.1"
val (api, gameHash, apiHash) = when (game) {
    "26.2" -> Triple(
        "0.161.2+26.2",
        "40896ee9f1e2bec3c934daac7e93d41e9e3d9c2f8ae0ca366d52ffbfd1afa290",
        "4bedc5106b3d27aa77f55a2c496249279e8051ce206935a7e30dba2c9bac040f"
    )
    "26.3" -> Triple(
        "0.170.0+26.3",
        "4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d",
        "b09d2387498d66f1abaf68a88ad7d26e9f59d2a3eb75e6f7c4cd25b4972ce63b"
    )
    else -> error("不支持的客户端版本：$game。请选择 26.2 或 26.3。")
}
version = requireNotNull(versions.getProperty("renderVersion.$game")?.takeIf { it.isNotBlank() }) {
    "version.properties 缺少客户端版本 renderVersion.$game。"
}
// 两个版本分别编译，避免切换时复用另一版的 API、字节码或着色器。
layout.buildDirectory.set(layout.projectDirectory.dir("build/$game"))
val home = file(providers.gradleProperty("clientHome").orElse(
    System.getenv("APPDATA")?.let { "$it/.minecraft" } ?: "${System.getProperty("user.home")}/.minecraft"
).get())
val vanilla = home.resolve("versions/$game/$game.jar")
val fabric = home.resolve("libraries/net/fabricmc/fabric-loader/$loader/fabric-loader-$loader.jar")
val bundle = home.resolve("mods/fabric-api-$api.jar")
val mixinVersion = "0.17.5+mixin.0.8.7"
val mixin = providers.gradleProperty("clientMixin").orNull?.let { file(it) }
    ?: home.resolve("libraries/net/fabricmc/sponge-mixin/$mixinVersion/sponge-mixin-$mixinVersion.jar")
// 只编译链接 Iris 的公开查询接口。无光影的玩家不依赖 Iris，Mod 也不打入第三方类。
val (irisVersion, irisHash) = if (game == "26.2") {
    "1.11.4" to "f1f7ab57c974d193ba33aa285864a0ded949216f402116fceaf4dc7739b4dd7c"
} else {
    "1.12.3" to "b05f37e8820296bdfcedd79951bc2ed47703289a9c6752d41ec2b533423b15b9"
}
val iris = providers.gradleProperty("clientIris").orNull?.let { file(it) }
    ?: home.resolve("mods/iris-fabric-$irisVersion+mc$game.jar")
// 仅 JEI 自己加载适配入口。编译与测试取对应游戏版本的公开接口，运行包由玩家选装。
val (jeiVersion, jeiHash) = if (game == "26.2") {
    "30.48.0.244" to "39f89a5c8d3176f69138a2b24370d3206ba3e39b111e97bc3be30079cc9b56ae"
} else {
    "31.25.0.136" to "d72a0429d951329e9d10412e79ab33453e4a932ae50dae31f7ef24b4fe5f2f69"
}
val jeiApi = configurations.create("jeiApi") {
    isCanBeConsumed = false
    isTransitive = false
}
val pack = file(providers.gradleProperty("clientPack").getOrElse(
    "../build/resourcepack/TeaNeko-${versions.getProperty("version")}.zip"
))
val checksum = pack.resolveSibling(pack.name + ".sha1")
val starters = pack.resolveSibling(pack.name + ".starters")
val readerRoot = "assets/teaneko/textures/reader/"
val plates = Properties().apply {
    file("src/main/resources/assets/teaneko/reader/plates.properties").reader(Charsets.UTF_8).use { load(it) }
}
// 图文页的方图始终取自同一版物品。宽图只由非配方章节显式声明。
val readerImages = plates.stringPropertyNames().map { key ->
    val folder = if (key.startsWith("wide.")) "wide/" else ""
    readerRoot + folder + plates.getProperty(key) + ".png"
}.toSet()
val readerItems = readerImages.filterNot { it.startsWith(readerRoot + "wide/") }.map { it.substringAfterLast('/') }.toSet()

java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))
repositories {
    mavenCentral()
    exclusiveContent {
        forRepository {
            maven {
                name = "Jei"
                url = uri(providers.gradleProperty("jeiRepo").getOrElse("https://maven.blamejared.com/"))
            }
        }
        filter { includeGroup("mezz.jei") }
    }
}

// 只读取本地安装的原版及加载器，不将游戏或其依赖打入 Mod。
val clientLibraries = providers.provider {
    val manifest = JsonSlurper().parse(home.resolve("versions/$game/$game.json")) as Map<*, *>
    require(manifest["id"] == game) { "客户端清单版本与项目不符，需要 $game。" }
    (manifest["libraries"] as List<*>).mapNotNull {
        val lib = it as Map<*, *>
        if ("natives" in lib["name"].toString()) return@mapNotNull null
        val downloads = lib["downloads"] as Map<*, *>
        val artifact = downloads["artifact"] as Map<*, *>
        home.resolve("libraries/" + artifact["path"].toString())
    }
}
val apiDir = layout.buildDirectory.dir("fabric-api")
val prepareApi = tasks.register<Sync>("prepareApi") {
    inputs.files(vanilla, fabric, mixin, iris, bundle, jeiApi)
    doFirst {
        for ((jar, hash) in mapOf(
            vanilla to gameHash,
            fabric to "d0c5a082e07410aaff9de7ab196aa6b4236002870f9ba3ad5c1260fcce5110ad",
            mixin to "03f0065023bfc3045d71bfb99872451d9ad5a0800a5a0dac34ab8c7d5c134f5d",
            iris to irisHash,
            jeiApi.singleFile to jeiHash,
            bundle to apiHash
        )) {
            val actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar.readBytes()))
            require(actual == hash) { "客户端依赖与锁定版本不符：" + jar.name }
        }
    }
    from(zipTree(bundle)) { include("META-INF/jars/*.jar") }
    into(apiDir)
}
val clientApi = files(vanilla, fabric, mixin, clientLibraries, fileTree(apiDir) { include("**/*.jar") }).builtBy(prepareApi)
sourceSets.main {
    java.srcDirs("../src/renderProtocol/java", "src/$game/java")
    resources.srcDir("src/$game/resources")
}
sourceSets.test {
    java.srcDir("src/$game/test")
}
dependencies {
    add(jeiApi.name, "mezz.jei:jei-$game-common-api:$jeiVersion")
    compileOnly(files(jeiApi))
    testImplementation(files(jeiApi))
    compileOnly(clientApi)
    compileOnly(files(iris))
    testImplementation(clientApi)
    testImplementation("org.junit.jupiter:junit-jupiter:6.1.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.1.3")
}
tasks.withType<JavaCompile>().configureEach {
    options.release.set(25)
    options.encoding = "UTF-8"
    options.compilerArgs.add("-proc:none")
}
tasks.processResources {
    val language = file("src/main/resources/assets/teaneko/i18n/zh_cn/render.properties")
    val messages = Properties().apply { language.reader(Charsets.UTF_8).use { load(it) } }
    val description = requireNotNull(messages.getProperty("render.mod.description")?.takeIf { it.isNotBlank() }) {
        "缺少 Mod 介绍文案 render.mod.description。"
    }
    // 模板保留 JSON 引号，只插入编码后的正文，避免引号、换行或反斜杠破坏元数据。
    val metadata = mapOf("version" to project.version.toString(), "game" to game, "loader" to loader, "api" to api,
        "description" to JsonOutput.toJson(description).removeSurrounding("\""))
    inputs.properties(metadata)
    inputs.property("readerImages", readerImages)
    filesMatching("fabric.mod.json") { expand(metadata) }
    // Copy 只覆盖现有文件。跨包增量构建也要剔除已退役的素材，保留本地资源和教程重映射。
    val currentAssets = readerImages.toMutableSet()
    filesMatching("assets/**") { currentAssets.add(path) }
    inputs.files(pack, checksum)
    inputs.file(starters).withPropertyName("原版播种材料清单")
    duplicatesStrategy = DuplicatesStrategy.FAIL
    doFirst {
        val lines = starters.readText(Charsets.UTF_8).split('\n')
        val ids = lines.dropLast(1)
        // 按育种配置 HybridNode 的标识语法校验，不解析成文件路径。
        val itemKey = Regex("minecraft:[a-z0-9._-]+(?:/[a-z0-9._-]+)*")
        require(lines.last().isEmpty() && ids.isNotEmpty() && ids.all(itemKey::matches)) {
            "原版播种材料清单须以 UTF-8 和 LF 逐行记录完整的 minecraft: 物品标识。"
        }
        require(ids.all { id -> id.substringAfter(':').split('/').none { it == "." || it == ".." } }) {
            "原版播种材料标识中不可包含单独的 . 或 .. 段。"
        }
        require(ids.zipWithNext().all { (a, b) -> a < b }) { "原版播种材料清单存在重复标识或未按升序排列。" }
        val sha1 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(pack.readBytes()))
        require(sha1 == checksum.readText().trim()) { "客户端资源包摘要不符，请先执行主工程 resourcePack。" }
        ZipFile(pack).use { zip ->
            val index = requireNotNull(zip.getEntry("teaneko-assets.index")) { "缺少同源资源清单，请重新生成资源包。" }
            val rows = zip.getInputStream(index).bufferedReader().use { it.readLines() }
            require(rows.first() == "teaneko-assets-v1") { "不支持的资源清单版本。" }
            val assets = zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("assets/") }
                .sortedBy { it.name }.map {
                    val bytes = zip.getInputStream(it).use { stream -> stream.readBytes() }
                    HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)) + " " + it.name
                }.toList()
            require(assets.isNotEmpty() && rows.drop(1) == assets) { "资源文件和同源清单不一致。" }
            // 旧版 ZIP 的清单也能自洽。两版 Render 都必须带同批的 NPC 目录，图模仍由共用清单逐项核对。
            require(zip.getEntry("assets/teaneko/npc/catalog.json") != null) {
                "资源包缺少 NPC 姿势目录，请先执行本版主工程 resourcePack。"
            }
            val icons = zip.entries().asSequence()
                .filter { !it.isDirectory && it.name.startsWith("assets/teaneko/textures/item/") }
                .groupingBy { it.name.substringAfterLast('/') }.eachCount()
            for (icon in readerItems) {
                require(icons[icon] == 1) { "教程方图必须对应唯一的正式物品贴图：$icon" }
            }
        }
    }
    from(starters) { rename { "teaneko-starters.txt" } }
    // 只共用素材。两版使用各自的 Fabric 元数据，不加载服务端 ZIP 的 pack.mcmeta。
    from(zipTree(pack)) { include("assets/**", "teaneko-assets.index") }
    from(zipTree(pack)) {
        include("assets/teaneko/textures/item/**/*.png")
        includeEmptyDirs = false
        eachFile {
            if (name in readerItems) {
                path = readerRoot + name
            } else {
                exclude()
            }
        }
    }
    doLast {
        val root = destinationDir.toPath()
        Files.walk(root.resolve("assets")).use { paths ->
            paths.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                .filter { root.relativize(it).toFile().invariantSeparatorsPath !in currentAssets }
                .forEach(Files::delete)
        }
    }
}
tasks.test {
    useJUnitPlatform()
    systemProperty("java.awt.headless", "true")
}
tasks.jar {
    // 旧构建目录中可能残留已经退役的示意图，禁止它们进入下一次分发。
    inputs.property("readerImages", readerImages)
    filesMatching("$readerRoot**") {
        if (path !in readerImages) exclude()
    }
    includeEmptyDirs = false
    archiveFileName.set("TeaNeko-Render-$game-${project.version}.jar")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
