import groovy.json.JsonSlurper
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties

plugins {
    java
}

group = "org.zexnocs"
val versions = Properties().apply {
    file("../version.properties").inputStream().use { load(it) }
}
version = "1.0.0"
val game = versions.getProperty("foliaVersion")
val loader = "0.20.1"
val api = "0.170.0+26.3"
val home = file(providers.gradleProperty("clientHome").orElse(
    System.getenv("APPDATA")?.let { "$it/.minecraft" } ?: "${System.getProperty("user.home")}/.minecraft"
).get())
val vanilla = home.resolve("versions/$game/$game.jar")
val fabric = home.resolve("libraries/net/fabricmc/fabric-loader/$loader/fabric-loader-$loader.jar")
val bundle = home.resolve("mods/fabric-api-$api.jar")

java.toolchain.languageVersion.set(JavaLanguageVersion.of(25))
repositories {
    mavenCentral()
}

// 26.3 的客户端类可以直接编译。只读取本地安装的原版及加载器，不将游戏或其依赖打入 Mod。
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
    inputs.files(vanilla, fabric, bundle)
    doFirst {
        for ((jar, hash) in mapOf(
            vanilla to "4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d",
            fabric to "d0c5a082e07410aaff9de7ab196aa6b4236002870f9ba3ad5c1260fcce5110ad",
            bundle to "b09d2387498d66f1abaf68a88ad7d26e9f59d2a3eb75e6f7c4cd25b4972ce63b"
        )) {
            val actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(jar.readBytes()))
            require(actual == hash) { "客户端依赖与锁定版本不符：" + jar.name }
        }
    }
    from(zipTree(bundle)) { include("META-INF/jars/*.jar") }
    into(apiDir)
}
val clientApi = files(vanilla, fabric, clientLibraries, fileTree(apiDir) { include("**/*.jar") }).builtBy(prepareApi)
sourceSets.main { java.srcDir("../src/renderProtocol/java") }
dependencies {
    compileOnly(clientApi)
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
    val metadata = mapOf("version" to project.version.toString(), "game" to game, "loader" to loader, "api" to api)
    inputs.properties(metadata)
    filesMatching("fabric.mod.json") { expand(metadata) }
}
tasks.test { useJUnitPlatform() }
tasks.jar {
    archiveFileName.set("TeaNeko-Render-$game-${project.version}.jar")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
