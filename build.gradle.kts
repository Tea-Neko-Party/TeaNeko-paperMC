import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar
import groovy.json.JsonSlurper
import xyz.jpenilla.runtask.service.DownloadsAPIService
import xyz.jpenilla.runtask.task.AbstractRun
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Path
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.*
import java.util.zip.ZipFile
import javax.inject.Inject

plugins {
    java
    id("com.gradleup.shadow") version "9.6.1"
    id("xyz.jpenilla.run-paper") version "3.1.0"
}

group = "org.zexnocs"
val versionProperties = Properties().apply {
    file("version.properties").inputStream().use { load(it) }
}
version = versionProperties.getProperty("version")
val foliaVersion: String = versionProperties.getProperty("foliaVersion")
val foliaBuild = versionProperties.getProperty("foliaBuild").toInt()
val foliaApi = "dev.folia:folia-api:${foliaVersion}.build.${foliaBuild}-stable"
val viaApi = "com.viaversion:viaversion-api:5.13.2"
description = "TeaNeko MC core utilities for Folia"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/") {
        name = "papermc"
    }
    exclusiveContent {
        forRepository { maven("https://repo.viaversion.com") }
        filter { includeModule("com.viaversion", "viaversion-api") }
    }
}

dependencies {
    // Folia 在运行时提供服务器 API，禁止将其打入插件 JAR。
    compileOnly(foliaApi)
    // 仅在服务器安装 ViaVersion 时读取转换前的客户端协议，插件不携带其实现。
    compileOnly(viaApi) {
        isTransitive = false
    }
    // Folia API 的 Maven Resolver 传递引入该依赖；升级以修复 CVE-2025-67030。
    compileOnly("org.codehaus.plexus:plexus-utils:3.6.1") {
        because("修复 Expand.extractFile 的目录穿越漏洞")
    }

    // 保留的 core 依赖 Spring 注解，并提供可选的数据库与 HTTP 能力。
    // 以下依赖会打入插件，使其不依赖服务端全局安装的 Spring。
    implementation(platform("org.springframework.boot:spring-boot-dependencies:4.1.0"))
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-websocket")
    implementation("org.springframework.boot:spring-boot-starter-webflux")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("tools.jackson.core:jackson-databind")
    implementation("tools.jackson.dataformat:jackson-dataformat-yaml")
    // 当 dev 或 prod 明确指定 H2 驱动时，提供对应的运行时实现。
    runtimeOnly("com.h2database:h2")
    runtimeOnly("com.mysql:mysql-connector-j")

    compileOnly("org.projectlombok:lombok:1.18.42")
    annotationProcessor("org.projectlombok:lombok:1.18.42")

    // 测试代码独立编译，需要单独声明 Lombok 及其注解处理器。
    testCompileOnly("org.projectlombok:lombok:1.18.42")
    testAnnotationProcessor("org.projectlombok:lombok:1.18.42")
    // 提供 Spring Boot 测试上下文、JUnit Jupiter、Mockito 等测试基础设施。
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // 测试代码需要直接引用 Bukkit/Folia 类型，主源集的 compileOnly 不会自动传递至此。
    testImplementation(foliaApi)
    testImplementation(viaApi) {
        isTransitive = false
    }
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// 注解生成器只借用编译依赖。它的类和源文件不进入插件、资源包或启动引导。
val cropGenerator = sourceSets.create("cropGenerator") {
    compileClasspath = sourceSets.main.get().compileClasspath
    java.srcDir("src/main/java")
    java.include("GenerateCropItems.java")
    java.include(listOf(
        "HybridConfig", "HybridReader", "HybridFormula", "HybridMath", "HybridNode", "HybridValidationException"
    ).map {
        "org/zexnocs/teaneko/mc/feature/breeding/config/$it.java"
    })
}
val cropSources = layout.buildDirectory.dir("generated/sources/crops")
val cropMessages = layout.buildDirectory.dir("generated/resources/crops")
val hybridRules = file("src/main/resources/breeding/hybrid.json")
val cropBundles = listOf("breeding", "breeding-panel").map { "i18n/zh_cn/$it.json" }
val generateCropItems = tasks.register<JavaExec>("generateCropItems") {
    group = "构建"
    description = "按育种登记生成通用种袋、收成的模型声明和语言键。"
    classpath = files(cropGenerator.output, cropGenerator.compileClasspath)
    mainClass.set("GenerateCropItems")
    jvmArgs("-Dstderr.encoding=UTF-8")
    inputs.file(hybridRules)
    inputs.files(cropBundles.map { file("src/main/resources/$it") })
    outputs.dirs(cropSources, cropMessages)
    args(hybridRules, cropSources.get().asFile, cropMessages.get().asFile)
}

sourceSets {
    main {
        java.srcDir("src/renderProtocol/java")
        java.srcDir(cropSources)
        resources.exclude(cropBundles)
    }
    test {
        // 只排除启动完整应用或访问真实数据库的旧集成测试及其夹具，保留同模块的单元测试。
        java.exclude(
            "org/zexnocs/teaneko/core/database/ItemDataTest.java",
            "org/zexnocs/teaneko/core/file_config/DefaultTestFileConfig.java",
            "org/zexnocs/teaneko/core/file_config/TestFileTest.java"
        )
    }
}

tasks.compileJava {
    dependsOn(generateCropItems)
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-parameters")
    options.release.set(25)
}

val mainClasses = sourceSets.main.get().output.classesDirs

// 生成器先于 processResources 运行，直接读取内置语言表，不依赖服主覆盖或上次构建的输出。
fun JavaExec.configureFoliaGenerator(entryPoint: String, bundle: String) {
    group = "构建"
    dependsOn(tasks.compileJava)
    classpath = files(mainClasses, "src/main/resources", sourceSets.main.get().compileClasspath,
        configurations.runtimeClasspath)
    mainClass.set("org.zexnocs.teaneko.mc.build.$entryPoint")
    jvmArgs("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
    inputs.files(mainClasses)
    inputs.file("src/main/resources/i18n/zh_cn/$bundle.json").withPathSensitivity(PathSensitivity.RELATIVE)
}

val packDirectory = layout.buildDirectory.dir("resourcepack")
val packFileName = "TeaNeko-${project.version}.zip"

// 验证器和运行时共用装配入口，但验证代码、输出和测试目录都不随插件分发。
val hybridVerifier = sourceSets.create("hybridVerifier") {
    compileClasspath = files(mainClasses, sourceSets.main.get().compileClasspath)
}
val verifyHybridRules = tasks.register<JavaExec>("verifyHybridRules") {
    group = "构建"
    mainClass.set("org.zexnocs.teaneko.mc.feature.breeding.HybridRulesVerifier")
    description = "校验共享育种配置，按实际登记的物种导出客户端构建用的原版播种材料清单。"
    inputs.dir("resourcepack/assets")
    inputs.file(hybridRules)
    val channel = providers.gradleProperty("hybridChannel").getOrElse("official")
    inputs.property("hybridChannel", channel)
    systemProperty("teaneko.hybrid.channel", channel)
    classpath = files(hybridVerifier.output, hybridVerifier.compileClasspath,
        configurations.runtimeClasspath, cropMessages, "src/main/resources")
    jvmArgs("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-Djava.awt.headless=true")
    val starters = packDirectory.get().file("$packFileName.starters").asFile
    outputs.file(starters)
    args(file("resourcepack/assets"), temporaryDir, starters)
}

val generatedPluginResourcesDirectory = layout.buildDirectory.dir("generated/resources/pluginYml")
val generatedPluginYmlFile = generatedPluginResourcesDirectory.map { it.file("plugin.yml") }
val generatePluginYml = tasks.register<JavaExec>("generatePluginYml") {
    configureFoliaGenerator("TeaNekoPluginDescriptorGenerator", "commands")
    description = "扫描 @TeaNekoMCCommand 并自动生成 Folia plugin.yml。"
    inputs.property("version", project.version)
    inputs.property("foliaVersion", foliaVersion)
    outputs.file(generatedPluginYmlFile)

    args(listOf(
        generatedPluginYmlFile.get().asFile.absolutePath,
        project.version.toString(),
        foliaVersion
    ) + mainClasses.files.map { it.absolutePath })
}

val resourcePackAssets = layout.projectDirectory.dir("resourcepack/assets")
// 每个角色只登记一个工程前缀，显式追踪配套导出件，不扫描同标识的历史稿和预览图。
val npcProjects = listOf("docs/schema/sketches/npc/chachamao-small/chachamao")
// 只追踪生产使用的 16 像素部件、色板和定位表，审图横排及 32 档原稿不参与构建。
val elementArt = layout.projectDirectory.dir("docs/schema/sketches/element-seed")
val elementInputs = elementArt.asFileTree.matching {
    include("16/evolved.png", "growth/anchors.json", "growth/tiers/anchors.json", "ratios/palette.json")
    for (stage in 0..6) include("16/stages/$stage.png")
    for (name in listOf("calyx_4", "calyx_5", "calyx_6", "bud_heart", "point", "evolved_dim",
            "evolved_heart", "evolved_tips", "evolved_vein")) include("growth/16/$name.png")
    for (name in listOf("fan", "low", "high")) include("growth/tiers/16/$name.png")
    for (name in listOf("base", "balanced", "heart", "vein")) include("ratios/16/$name.png")
    for (element in listOf("wind", "water", "fire", "earth", "order", "change")) {
        include("ratios/16/crown/$element.png", "ratios/16/side/$element.png")
    }
}
val generatedPackDirectory = layout.buildDirectory.dir("generated/resourcepack")
val packFormat: String = versionProperties.getProperty("resourcePackFormat")
val generateResourcePack = tasks.register<JavaExec>("generateResourcePack") {
    configureFoliaGenerator("TeaNekoResourcePackGenerator", "render")
    description = "校验物品和 NPC 源件，生成资源包、姿势目录、物品模型与贴图。"
    inputs.files(resourcePackAssets.asFileTree).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(elementInputs).withPropertyName("elementArt").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(npcProjects.flatMap { prefix ->
        listOf("bbmodel", "png", "geo.json", "animation.json").map { file("$prefix.$it") }
    }).withPropertyName("npcProjects").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.property("resourcePackFormat", packFormat)
    outputs.dir(generatedPackDirectory)
    jvmArgs("-Djava.awt.headless=true")
    args(listOf(
        resourcePackAssets.asFile.absolutePath,
        generatedPackDirectory.get().asFile.absolutePath,
        packFormat
    ) + npcProjects.map { "--npc=" + file("$it.bbmodel").absolutePath }
        + listOf("--element=" + elementArt.asFile.absolutePath) + mainClasses.files.map { it.absolutePath })
}

val resourcePackZip = tasks.register<Zip>("resourcePackZip") {
    group = "构建"
    description = "将生成目录内的最终贴图和模型打成可复现的客户端资源包。"
    archiveFileName.set(packFileName)
    destinationDirectory.set(packDirectory)
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    includeEmptyDirs = false
    duplicatesStrategy = DuplicatesStrategy.FAIL
    from(generateResourcePack) {
        // 生成器只向该目录输出已登记的资源，并移除失去来源的图像和模型。
        include("pack.mcmeta", "teaneko-assets.index", "assets/**/*.json", "assets/**/*.png")
    }
}

val packChecksum = resourcePackZip.flatMap { it.archiveFile }.map { it.asFile.resolveSibling(it.asFile.name + ".sha1") }
val resourcePack = tasks.register("resourcePack") {
    group = "构建"
    description = "生成客户端资源包、SHA-1 和同批原版播种材料清单。"
    dependsOn(verifyHybridRules)
    val archive = resourcePackZip.flatMap { it.archiveFile }
    inputs.file(archive)
    outputs.file(packChecksum)
    doLast {
        val digest = MessageDigest.getInstance("SHA-1")
        DigestInputStream(archive.get().asFile.inputStream(), digest).use {
            it.transferTo(OutputStream.nullOutputStream())
        }
        val sha1 = HexFormat.of().formatHex(digest.digest())
        packChecksum.get().writeText("$sha1\n")
        logger.lifecycle("资源包 SHA-1 为 $sha1")
    }
}

tasks.check {
    dependsOn(generateResourcePack)
}

tasks.processResources {
    dependsOn(generatePluginYml, resourcePack)
    inputs.property("version", project.version)
    // 本地开发数据库配置可能包含凭据，禁止将其写入可部署的插件包。
    exclude("application-dev.properties")
    from(cropMessages)
    from(generatedPluginResourcesDirectory)
    from(generatedPackDirectory) {
        include("teaneko-render.json", "teaneko-assets.index", "assets/teaneko/render/catalog.json",
            "assets/teaneko/npc/catalog.json")
    }
    from(packChecksum) {
        rename { "teaneko-render.sha1" }
    }
}

tasks.withType<ShadowJar>().configureEach {
    dependsOn(resourcePack)
    archiveClassifier.set("")
    archiveFileName.set("TeaNeko-${project.version}.jar")
    // 插件描述和资源包生成器只在构建时使用。
    exclude("org/zexnocs/teaneko/mc/build/**")
    // Spring Boot 依赖 META-INF 中的自动配置资源，不能重定位其包名。
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    mergeServiceFiles()
    append("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports")
    filesNotMatching(listOf(
        "META-INF/services/**",
        "META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
        // 保留 Kotlin 模块元数据给 Shadow 内置转换器处理，避免构建时静默丢弃。
        "META-INF/*.kotlin_module"
    )) {
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }
}

tasks.jar {
    archiveClassifier.set("dev")
    exclude("org/zexnocs/teaneko/mc/build/**")
}

tasks.assemble {
    dependsOn(tasks.shadowJar)
}

val debugServerDirectory = layout.projectDirectory.dir("run")
val debugPluginDataDirectory = debugServerDirectory.dir("plugins/TeaNekoMC")
val debugSpringProfileFile = debugPluginDataDirectory.file("spring-profile.properties")
val localSpringProfile = providers.gradleProperty("springProfile")
    .orElse("prod")
    .get()
check(localSpringProfile in setOf("dev", "prod")) {
    "springProfile 只能为 dev 或 prod；数据库类型请在对应 Profile 中通过驱动类配置。"
}
val acceptMinecraftEula = providers.gradleProperty("acceptMinecraftEula")
    .map(String::toBoolean)
    .orElse(false)

val prepareDebugServer = tasks.register("prepareDebugServer") {
    group = "Folia 本地服务器"
    description = "准备使用 25565 端口的本地 Folia 调试服务器。"

    // 每次启动前检查 EULA 状态，同时保留开发者手动修改的服务器配置。
    outputs.upToDateWhen { false }

    doLast {
        val runDirectory = debugServerDirectory.asFile
        val eulaFile = runDirectory.resolve("eula.txt")
        val serverPropertiesFile = runDirectory.resolve("server.properties")
        val eulaAccepted = eulaFile.isFile && eulaFile.readLines()
            .any { it.trim().equals("eula=true", ignoreCase = true) }

        check(eulaAccepted || acceptMinecraftEula.get()) {
            "首次启动本地 Minecraft 服务器前，请确认并接受 EULA：" +
                    ".\\gradlew.bat runFolia -PacceptMinecraftEula=true"
        }

        runDirectory.mkdirs()
        if (!eulaAccepted) {
            eulaFile.writeText("eula=true\n")
        }
        if (!serverPropertiesFile.isFile) {
            serverPropertiesFile.writeText(
                """
                # TeaNeko MC 本地调试服务器配置
                server-port=25565
                enable-rcon=false
                motd=TeaNeko MC Folia 本地调试服务器
                """.trimIndent() + "\n"
            )
        }
    }
}

val prepareLocalSpringConfiguration = tasks.register("prepareLocalSpringConfiguration") {
    group = "Folia 本地服务器"
    description = "仅在手动启用 dev Profile 时复制未提交的本地数据库配置。"

    val configurationFile = file("src/main/resources/application-dev.properties")
    onlyIf { localSpringProfile == "dev" }

    doLast {
        check(configurationFile.isFile) {
            "缺少本地 Profile 配置文件：${configurationFile.path}"
        }
        val targetFile = debugPluginDataDirectory.file(configurationFile.name).asFile
        if (!targetFile.exists()) {
            targetFile.parentFile.mkdirs()
            configurationFile.copyTo(targetFile, overwrite = false)
        }
    }
}

val prepareLocalSpringProfile = tasks.register("prepareLocalSpringProfile") {
    group = "Folia 本地服务器"
    description = "将本次本地启动选择的 Spring Profile 写入插件数据目录。"
    inputs.property("springProfile", localSpringProfile)
    outputs.file(debugSpringProfileFile)

    doLast {
        val profileFile = debugSpringProfileFile.asFile
        profileFile.parentFile.mkdirs()
        profileFile.writeText("spring.profiles.active=$localSpringProfile\n")
    }
}

apply(from = "gradle/folia-bootstrap.gradle.kts")
apply(from = "gradle/release.gradle.kts")

// run-task 在启动前才解析官方包。在执行任何 Paperclip 代码之前先校验本项目锁定的摘要。
abstract class UnpackFolia : AbstractRun() {
    @get:Input
    abstract val sha256: Property<String>

    override fun preExec(workingDir: Path) {
        // Paperclip 仅解包，标准输入留给随后启动的游戏控制台。
        standardInput = InputStream.nullInputStream()
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(classpath.singleFile.inputStream(), digest).use {
            it.transferTo(OutputStream.nullOutputStream())
        }
        check(HexFormat.of().formatHex(digest.digest()) == sha256.get()) {
            "Folia 启动包与独立引导锁定的构建不匹配。"
        }
    }
}

val unpackFolia = tasks.register<UnpackFolia>("unpackFolia") {
    dependsOn(prepareDebugServer)
    displayName.set("Folia Paperclip")
    downloadsApiService.set(DownloadsAPIService.folia(project))
    version(foliaVersion)
    build(foliaBuild)
    runDirectory(debugServerDirectory.asFile)
    systemProperty("paperclip.patchonly", true)
    val pins = Properties().apply {
        file("src/foliaBootstrap/resources/folia-bootstrap.properties").inputStream().use { load(it) }
    }
    sha256.set(pins.getProperty("folia.sha256"))
}

// 独立引导单独构建时仍允许使用已有的解包目录。
tasks.named("compileFoliaBootstrapJava") {
    mustRunAfter(unpackFolia)
}
val debugBootstrap = tasks.named<Jar>("foliaBootstrapJar")
val debugLibraries = tasks.register<Copy>("prepareDebugLibraries") {
    from(configurations.named("foliaBootstrapLibraries"))
    into(debugBootstrap.flatMap { it.destinationDirectory.dir("lib") })
}
val debugBundle = unpackFolia.map { it.classpath.singleFile }

// 使用刚刚核验的服务端索引，避免旧版本残留的依赖参与离线读取。
val debugStorageClasspath = files(
    tasks.shadowJar.flatMap { it.archiveFile },
    debugBootstrap.flatMap { it.archiveFile },
    configurations.named("foliaBootstrapLibraries"),
    debugBundle.map { bundle ->
        ZipFile(bundle).use { archive ->
            listOf("versions", "libraries").flatMap { directory ->
                val index = archive.getEntry("META-INF/$directory.list")
                archive.getInputStream(index).bufferedReader().useLines { lines ->
                    lines.filter(String::isNotBlank).map { line ->
                        debugServerDirectory.file("$directory/${line.substringAfterLast('\t')}").asFile
                    }.toList()
                }
            }
        }
    }
)

/** 本地启动前按同一个 Profile 读取真实存档。只有首次空库可以在启动时申请初始化凭据。 */
abstract class LocalWorkshopStartup @Inject constructor(private val processes: ExecOperations) {
    fun verify(root: File, reports: File, java: File, jars: FileCollection, profile: String) {
        fun inspect(mode: String, input: String? = null): Map<*, *> {
            val report = reports.resolve("workshop-$mode-${UUID.randomUUID()}.json")
            val result = processes.javaexec {
                executable = java.absolutePath
                workingDir = root
                classpath = jars
                mainClass.set("org.zexnocs.teaneko.mc.feature.workshop.WorkshopRecovery")
                systemProperty("spring.profiles.active", profile)
                systemProperty("file.encoding", "UTF-8")
                // 离线核账只交付脱敏报告，不向构建日志转发数据库初始化输出。
                standardOutput = OutputStream.nullOutputStream()
                errorOutput = OutputStream.nullOutputStream()
                args(mode, root.absolutePath, report.absolutePath)
                if (input != null) {
                    args(input)
                }
                isIgnoreExitValue = true
            }
            check(result.exitValue == 0 && report.isFile) {
                "工坊核账失败，退出码 ${result.exitValue}。请检查运行环境和报告 $report"
            }
            val data = JsonSlurper().parse(report, "UTF-8") as Map<*, *>
            check(data["mode"] == mode && data["clean"] == true && data["pending"] == emptyList<Any>()
                    && data["redo"] != true && data["legacy"] != true
                    && data["input"].toString().matches(Regex("[a-f0-9]{64}"))
                    && (input ?: data["output"]) == data["input"]) {
                "工坊需要先离线核账、恢复或迁移，请保留现场并查看报告 $report"
            }
            return data
        }
        var checked = inspect("inspect")
        val fresh = checked["fresh"] == true
        val initializing = checked["initializing"] == true
        check(!fresh || (checked["archive"] == null && !initializing)) { "已有工坊世代，不能按空库启动。" }
        if (checked["archive"] == null && (fresh || initializing)) {
            val prepared = inspect("prepare", checked["input"].toString())
            checked = inspect("inspect")
            check(prepared["initializing"] == true && checked["initializing"] == true
                    && prepared["output"] == checked["input"] && prepared["archive"] == checked["archive"]) {
                "工坊首次初始化凭据复读不一致。"
            }
        }
        check(checked["fresh"] != true && checked["archive"] != null) {
            "未核实工坊存档世代。"
        }
    }
}

val localWorkshop = objects.newInstance(LocalWorkshopStartup::class.java)
runPaper.folia.registerTask {
    minecraftVersion(foliaVersion)
    runDirectory(debugServerDirectory.asFile)
    dependsOn(unpackFolia, debugLibraries, tasks.shadowJar, prepareLocalSpringConfiguration, prepareLocalSpringProfile)
    serverJar(debugBootstrap.flatMap { it.archiveFile })
    mainClass.set("org.zexnocs.folia.FoliaBootstrap")
    systemProperty("spring.profiles.active", localSpringProfile)
    doFirst {
        localWorkshop.verify(debugServerDirectory.asFile, temporaryDir, javaLauncher.get().executablePath.asFile,
            debugStorageClasspath, localSpringProfile)
        // --args 只替换服务端参数，引导始终先收到本次解包的官方包路径。
        setArgs(listOf(debugBundle.get().absolutePath) + args.orEmpty())
    }
    // 将本次构建复制到 run/plugins 后再加载，避免服务器运行期间重新构建胖包破坏延迟类加载。
    legacyPluginLoading()
    jvmArgs(
        "-Xms4G",
        "-Xmx8G",
        "-Dfile.encoding=UTF-8",
        "-Dsun.stdout.encoding=UTF-8",
        "-Dsun.stderr.encoding=UTF-8")
}

tasks.named("runServer") {
    enabled = false
    doFirst {
        throw GradleException("TeaNeko MC 仅支持 Folia，请改用 runFolia 任务。")
    }
}

tasks.register<Copy>("deployPlugin") {
    group = "发布"
    description = "将插件 JAR 复制到 -PserverDirectory 指定服务器的 plugins 目录。"
    dependsOn(tasks.shadowJar)
    from(tasks.shadowJar)

    doFirst {
        val serverDirectory = providers.gradleProperty("serverDirectory").orNull
            ?: throw GradleException("请通过 -PserverDirectory 指定目标 Folia 服务器目录。")
        into(file(serverDirectory).resolve("plugins"))
    }
}

tasks.test {
    useJUnitPlatform()
    inputs.dir("docs/plan/hybrid-probabilities")
    inputs.files(
        "docs/schema/crop-diversity/adopted-29.csv",
        "docs/schema/crop-diversity/boundaries.json",
        "docs/schema/crop-diversity/extension-cases.json",
        "docs/schema/crop-diversity/wood-35.csv",
        "docs/schema/crop-diversity/wood-35-best.csv"
    )
    outputs.dir(layout.buildDirectory.dir("reports/hybrid"))
    // 分批释放前一轮的游戏注册表、育种快照和模拟对象，给工坊恢复测试的 Spring 上下文留出空间。
    maxHeapSize = "1g"
    forkEvery = 64
}
