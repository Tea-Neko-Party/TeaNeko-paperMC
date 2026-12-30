package org.zexnocs.folia;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Properties;
import java.util.jar.JarFile;

/**
 * 在独立类加载器中启动原版 Folia 主入口。仅读取经过校验的 Paperclip 解包结果，
 * 所有转换只发生在内存中，存档读写在已核验的保护层下运行。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.3.2
 * @version MC-1.13.0
 */
public final class FoliaBootstrap {
    // 能力清单独立于 Mixin 配置校验，漏列、改名或另一个构建均必须在游戏读取世界前失败。
    private static final Map<String, String> TARGETS = Map.ofEntries(
            Map.entry("net.minecraft.world.level.block.ChestBlock", "FoliaChestMixin"),
            Map.entry("ca.spottedleaf.moonrise.patches.chunk_system.io.datacontroller.ChunkDataController",
                    "FoliaChunkControllerMixin"),
            Map.entry("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder", "FoliaChunkHolderMixin"),
            Map.entry("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.task.ChunkLoadTask$ChunkDataLoadTask", "FoliaChunkLoadMixin"),
            Map.entry("net.minecraft.world.level.chunk.storage.SerializableChunkData", "FoliaChunkSnapshotMixin"),
            Map.entry("net.minecraft.world.level.chunk.storage.RegionFileStorage", "FoliaChunkStorageMixin"),
            Map.entry("net.minecraft.network.Connection", "FoliaConnectionMixin"),
            Map.entry("net.minecraft.server.network.ServerConfigurationPacketListenerImpl", "FoliaPackConfigurationMixin"),
            Map.entry("net.minecraft.server.level.ServerPlayerGameMode", "FoliaContainerBreakMixin"),
            Map.entry("net.minecraft.world.item.BlockItem", "FoliaBlockItemMixin"),
            Map.entry("net.minecraft.world.item.BucketItem", "FoliaBucketRefillMixin"),
            Map.entry("net.minecraft.world.item.FireChargeItem", "FoliaFireRefillMixin"),
            Map.entry("net.minecraft.world.item.FlintAndSteelItem", "FoliaFireRefillMixin"),
            Map.entry("net.minecraft.core.dispenser.FlintAndSteelDispenseItemBehavior", "FoliaFlintDispenserRefillMixin"),
            Map.entry("net.minecraft.core.dispenser.DispenseItemBehavior$7", "FoliaGolemRefillMixin"),
            Map.entry("net.minecraft.core.dispenser.DispenseItemBehavior$8", "FoliaGolemRefillMixin"),
            Map.entry("net.minecraft.world.level.block.DragonEggBlock", "FoliaDragonEggRefillMixin"),
            Map.entry("net.minecraft.world.level.block.piston.PistonBaseBlock", "FoliaPistonRefillMixin"),
            Map.entry("net.minecraft.world.item.ItemStack", "FoliaPlacementStackMixin"),
            Map.entry("net.minecraft.world.item.SolidBucketItem", "FoliaSolidBucketPlacementMixin"),
            Map.entry("org.bukkit.craftbukkit.event.CraftEventFactory", "FoliaPlacementEventMixin"),
            Map.entry("net.minecraft.world.level.chunk.LevelChunk", "FoliaContainerChunkMixin"),
            Map.entry("net.minecraft.world.level.block.entity.BlockEntity", "FoliaContainerDataMixin"),
            Map.entry("net.minecraft.world.level.block.state.BlockBehaviour", "FoliaContainerExplosionMixin"),
            Map.entry("org.bukkit.craftbukkit.inventory.CraftInventory", "FoliaContainerInventoryMixin"),
            Map.entry("net.minecraft.server.commands.item.BlockItemAccessor", "FoliaContainerItemCommandMixin"),
            Map.entry("net.minecraft.world.level.Level", "FoliaContainerLevelMixin"),
            Map.entry("net.minecraft.world.level.block.entity.BaseContainerBlockEntity", "FoliaContainerMixin"),
            Map.entry("net.minecraft.world.entity.ai.behavior.TransportItemsBetweenContainers", "FoliaCopperGolemMixin"),
            Map.entry("net.minecraft.world.level.block.DropperBlock", "FoliaDropperMixin"),
            Map.entry("net.minecraft.server.MinecraftServer", "FoliaFinalSaveMixin"),
            Map.entry("net.minecraft.world.level.block.entity.HopperBlockEntity", "FoliaHopperMixin"),
            Map.entry("net.minecraft.world.entity.projectile.arrow.AbstractArrow", "FoliaPlayerArrowMixin"),
            Map.entry("org.bukkit.craftbukkit.inventory.CraftInventoryPlayer", "FoliaPlayerCraftInventoryMixin"),
            Map.entry("org.bukkit.craftbukkit.entity.CraftPlayer", "FoliaPlayerCraftMixin"),
            Map.entry("net.minecraft.server.commands.EnchantCommand", "FoliaPlayerEnchantMixin"),
            Map.entry("net.minecraft.server.level.ServerPlayer", "FoliaPlayerEntityMixin"),
            Map.entry("net.minecraft.world.entity.EntityEquipment", "FoliaPlayerEquipmentMixin"),
            Map.entry("net.minecraft.world.entity.ExperienceOrb", "FoliaPlayerExperienceMixin"),
            Map.entry("net.minecraft.server.commands.GiveCommand", "FoliaPlayerGiveMixin"),
            Map.entry("net.minecraft.world.entity.player.Inventory", "FoliaPlayerInventoryMixin"),
            Map.entry("net.minecraft.server.commands.item.EntityItemAccessor", "FoliaPlayerItemCommandMixin"),
            Map.entry("net.minecraft.world.entity.item.ItemEntity", "FoliaPlayerItemMixin"),
            Map.entry("net.minecraft.server.players.PlayerList", "FoliaPlayerListMixin"),
            Map.entry("net.minecraft.world.entity.LivingEntity", "FoliaPlayerLivingMixin"),
            Map.entry("net.minecraft.server.commands.LootCommand", "FoliaPlayerLootMixin"),
            Map.entry("net.minecraft.world.inventory.AbstractContainerMenu", "FoliaPlayerMenuMixin"),
            Map.entry("net.minecraft.server.network.ServerGamePacketListenerImpl", "FoliaPlayerPacketMixin"),
            Map.entry("io.papermc.paper.threadedregions.RegionizedWorldData", "FoliaPlayerRegionMixin"),
            Map.entry("net.minecraft.world.level.storage.PlayerDataStorage", "FoliaPlayerStorageMixin"),
            Map.entry("net.minecraft.world.level.chunk.storage.RegionFile", "FoliaRegionFileMixin"),
            Map.entry("org.bukkit.craftbukkit.CraftServer", "FoliaServerStopMixin"),
            Map.entry("net.minecraft.server.commands.StopCommand", "FoliaStopCommandMixin")
    );

    private FoliaBootstrap() {
    }

    /**
     * @param args 首项为 Folia 官方启动包，其余参数传给服务端
     * @throws Throwable 构建、依赖或早期注入不符合锁定条件时禁止继续启动
     */
    public static void main(String[] args) throws Throwable {
        if (args.length == 0) {
            throw new IllegalArgumentException("请提供已完成 Paperclip 解包的 Folia 启动包路径。");
        }
        var pins = new Properties();
        try (var input = FoliaBootstrap.class.getResourceAsStream("/folia-bootstrap.properties")) {
            if (input == null) {
                throw new IllegalStateException("缺少 Folia 引导版本清单。");
            }
            pins.load(input);
        }
        var bootstrap = Path.of(FoliaBootstrap.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var paths = new ArrayList<URL>();
        paths.add(bootstrap.toUri().toURL());
        for (String name : pins.stringPropertyNames().stream().sorted().toList()) {
            if (name.endsWith(".jar")) {
                paths.add(verify(bootstrap.resolveSibling("lib").resolve(name), pins.getProperty(name)));
            }
        }
        var bundle = Path.of(args[0]);
        verify(bundle, pins.getProperty("folia.sha256"));
        String main;
        URL server;
        try (var archive = new JarFile(bundle.toFile())) {
            main = read(archive, "main-class").strip();
            server = append(archive, "versions", paths);
            append(archive, "libraries", paths);
        }
        var loader = new ServerLoader(paths.toArray(URL[]::new), server);
        var thread = Thread.currentThread();
        var parent = thread.getContextClassLoader();
        thread.setContextClassLoader(loader);
        thread.setName("ServerMain");
        try {
            var service = Class.forName("org.zexnocs.folia.FoliaMixinService", false, loader);
            loader.transform = MethodHandles.publicLookup().findStatic(service, "weave",
                    MethodType.methodType(byte[].class, String.class, String.class, byte[].class));
            for (var target : TARGETS.keySet().stream().sorted().toList()) {
                Class.forName(target, false, loader);
            }
            if (!loader.installed.equals(TARGETS.keySet())) {
                throw new IllegalStateException("部分必需目标在保护注入前已被定义。");
            }
            System.out.println("已完成 Folia " + pins.getProperty("foliaVersion") + " Build "
                    + pins.getProperty("foliaBuild") + " 的连接注入。");
            var storage = Class.forName("org.zexnocs.folia.storage.FoliaStorageRuntime", false, loader);
            var start = MethodHandles.publicLookup().findStatic(storage, "start", MethodType.methodType(void.class));
            start.invokeExact();
            System.out.println("已完成 Folia 26.3 Build 31 的存储保护注入。");
            var entry = MethodHandles.publicLookup().findStatic(Class.forName(main, false, loader), "main",
                    MethodType.methodType(void.class, String[].class));
            // 服务端主入口返回后，区域线程仍在使用此加载器，其生命周期与服务端进程相同。
            entry.invokeExact(Arrays.copyOfRange(args, 1, args.length));
        } catch (Throwable failure) {
            thread.setContextClassLoader(parent);
            try {
                loader.close();
            } catch (IOException close) {
                failure.addSuppressed(close);
            }
            throw failure;
        }
    }

    private static String read(JarFile archive, String name) throws IOException {
        try (var stream = archive.getInputStream(archive.getJarEntry("META-INF/" + name))) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** 只使用官方清单中的文件，不把服务器目录的其他 JAR 自动加入类路径。 */
    private static URL append(JarFile archive, String directory, List<URL> paths) throws Exception {
        int first = paths.size();
        for (var row : read(archive, directory + ".list").lines().toList()) {
            var columns = row.split("\t", 3);
            paths.add(verify(Path.of(directory, columns[2]), columns[0]));
        }
        return paths.get(first);
    }

    /** 入口、适配层依赖和服务端类路径均固定摘要，防止切换构建后误用旧注入点。 */
    private static URL verify(Path file, String expected) throws Exception {
        if (!Files.isRegularFile(file)) {
            throw new IOException("缺少启动文件，请先完整解压引导包并在服务器目录执行 Paperclip 解包：" + file);
        }
        var digest = MessageDigest.getInstance("SHA-256");
        try (var input = new DigestInputStream(Files.newInputStream(file), digest)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        if (!HexFormat.of().formatHex(digest.digest()).equals(expected)) {
            throw new IllegalStateException("文件与锁定的 Folia 构建或引导依赖不匹配：" + file);
        }
        return file.toUri().toURL();
    }

    /**
     * 与 Paperclip 一样使用平台加载器作为父级。只拦截锁定目标，其他类走标准的 URL 加载。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.3.2
     * @version MC-1.8.0
     */
    private static final class ServerLoader extends URLClassLoader {
        static {
            // 与 URLClassLoader 保持并行加载，避免所有区域线程共享一把加载锁。
            registerAsParallelCapable();
        }

        private final CodeSource source;
        private MethodHandle transform;
        private final Set<String> installed = ConcurrentHashMap.newKeySet();

        private ServerLoader(URL[] paths, URL server) {
            super(paths, ClassLoader.getPlatformClassLoader());
            source = new CodeSource(server, (Certificate[]) null);
        }

        /** 目标类定义前必须收到转换结果，防止注入未命中时悄悄继续。 */
        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            var mixin = TARGETS.get(name);
            if (mixin == null) {
                return super.findClass(name);
            }
            try (InputStream input = getResourceAsStream(name.replace('.', '/') + ".class")) {
                if (input == null) {
                    throw new ClassNotFoundException("Folia 必需目标不存在：" + name);
                }
                byte[] original = input.readAllBytes();
                byte[] bytes = (byte[]) transform.invokeExact(name, mixin, original);
                if (Arrays.equals(bytes, original)) {
                    throw new IllegalStateException("Folia 必需注入未命中：" + name);
                }
                var type = defineClass(name, bytes, 0, bytes.length, source);
                installed.add(name);
                return type;
            } catch (Throwable failure) {
                throw new ClassNotFoundException("Folia 必需注入失败，禁止加载存档：" + name, failure);
            }
        }
    }
}
