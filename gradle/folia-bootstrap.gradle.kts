import java.util.Properties

// 可选启动层只读取 Paperclip 已校验解出的编译依赖，不让 NMS 或 Mixin 进入常规插件。
val sources = the<SourceSetContainer>()
val mainOutput = sources.getByName("main").output.classesDirs
val bootstrap = sources.create("foliaBootstrap")
val pins = Properties().apply {
    file("src/foliaBootstrap/resources/folia-bootstrap.properties").inputStream().use { load(it) }
}
val projectVersions = file("version.properties")
val serverVersion = pins.getProperty("foliaVersion")
val home = providers.gradleProperty("foliaHome").orElse("run").map { file(it) }
val libraries = configurations.create("foliaBootstrapLibraries") {
    isCanBeConsumed = false
    isTransitive = false
}

repositories {
    maven("https://maven.fabricmc.net/") {
        content { includeModule("net.fabricmc", "sponge-mixin") }
    }
}
val offlineDirectory = providers.gradleProperty("renderLibraries").orNull
dependencies {
    if (offlineDirectory == null) {
        add(libraries.name, "net.fabricmc:sponge-mixin:0.17.5+mixin.0.8.7")
        add(libraries.name, "org.ow2.asm:asm-analysis:9.11.1")
        add(libraries.name, "org.ow2.asm:asm-util:9.11.1")
    } else {
        add(libraries.name, files(pins.stringPropertyNames().filter { it.endsWith(".jar") }
            .map { file(offlineDirectory).resolve(it) }))
    }
}

val patched = home.map { it.resolve("versions/$serverVersion/folia-$serverVersion.jar") }
val serverLibraries = home.map { fileTree(it.resolve("libraries")) { include("**/*.jar") } }
bootstrap.compileClasspath = files(mainOutput, patched, serverLibraries, libraries)
tasks.named<JavaCompile>(bootstrap.compileJavaTaskName) {
    dependsOn("compileJava")
    options.compilerArgs.addAll(listOf("-proc:none", "-Xlint:deprecation"))
    inputs.file(projectVersions)
    inputs.file("src/foliaBootstrap/resources/folia-bootstrap.properties")
    doFirst {
        val current = Properties().apply {
            projectVersions.inputStream().use { load(it) }
        }
        for (key in listOf("foliaVersion", "foliaBuild")) {
            require(current.getProperty(key) == pins.getProperty(key)) { "Folia 已升级，请先重新核实引导版本与注入点。" }
        }
        require(patched.get().isFile) { "请用 -PfoliaHome 指向已完成 Paperclip 解包的 Folia 目录。" }
        libraries.files.forEach { jar ->
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(jar.readBytes())
            require(java.util.HexFormat.of().formatHex(hash) == pins.getProperty(jar.name)) {
                "引导依赖与锁定摘要不一致：${jar.name}"
            }
        }
    }
}

// 只在显式验证或打包独立引导时加载原生服务端协议。普通插件测试不要求解包服务端。
// 复用现有测试工具，保留 Folia 自己的日志与网络依赖，避免加载 Spring 的反向日志桥。
fun Configuration.bootstrapTestTools() = incoming.artifactView {
    componentFilter { id ->
        id is org.gradle.api.artifacts.component.ModuleComponentIdentifier && id.group in setOf(
            "org.junit.jupiter", "org.junit.platform", "org.apiguardian", "org.opentest4j",
            "org.mockito", "org.objenesis", "net.bytebuddy"
        )
    }
}.files
val bootstrapTest = sources.create("foliaBootstrapTest") {
    val protocol = files(bootstrap.output, bootstrap.compileClasspath)
    compileClasspath = files(protocol, configurations["testCompileClasspath"].bootstrapTestTools())
    runtimeClasspath = files(output, protocol, configurations["testRuntimeClasspath"].bootstrapTestTools())
}
tasks.named<JavaCompile>(bootstrapTest.compileJavaTaskName) {
    options.compilerArgs.add("-proc:none")
}
val verifyBootstrap = tasks.register<Test>("testFoliaBootstrap") {
    group = "verification"
    description = "使用锁定构建的原版数据包验证连接、存储保护与停服接管。"
    testClassesDirs = bootstrapTest.output.classesDirs
    classpath = bootstrapTest.runtimeClasspath
    useJUnitPlatform()
    workingDir = temporaryDir
}

val bootstrapJar = tasks.register<Jar>("foliaBootstrapJar") {
    archiveFileName.set("TeaNeko-FoliaBootstrap.jar")
    destinationDirectory.set(layout.buildDirectory.dir("folia-bootstrap"))
    manifest.attributes("Main-Class" to "org.zexnocs.folia.FoliaBootstrap")
    from(bootstrap.output)
    from(mainOutput) {
        include("org/zexnocs/teaneko/mc/core/render/bridge/**", "org/zexnocs/teaneko/mc/core/storage/bridge/**",
            "org/zexnocs/teaneko/mc/core/npc/bridge/**",
            "org/zexnocs/teaneko/mc/core/recipe/bridge/**",
            "org/zexnocs/teaneko/mc/core/placement/bridge/**", "org/zexnocs/teaneko/view/EarlyPack*.class")
    }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}

tasks.register<Zip>("foliaBootstrap") {
    dependsOn(verifyBootstrap)
    group = "构建"
    description = "构建锁定版本的独立 Folia 启动层，不含服务端、插件或存档。"
    // 发行包按插件版本区分，启动脚本使用的包内入口和 Folia 锁定值不变。
    archiveFileName.set("TeaNeko-FoliaBootstrap-${serverVersion}-${pins.getProperty("foliaBuild")}-${project.version}.zip")
    destinationDirectory.set(layout.buildDirectory.dir("distributions"))
    from(bootstrapJar) { into("bootstrap") }
    from(libraries) { into("bootstrap/lib") }
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
