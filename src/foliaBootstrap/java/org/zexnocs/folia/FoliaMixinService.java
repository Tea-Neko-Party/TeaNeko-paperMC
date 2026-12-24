package org.zexnocs.folia;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.launch.platform.container.ContainerHandleVirtual;
import org.spongepowered.asm.launch.platform.container.IContainerHandle;
import org.spongepowered.asm.logging.ILogger;
import org.spongepowered.asm.logging.LoggerAdapterConsole;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.Mixins;
import org.spongepowered.asm.mixin.transformer.IMixinTransformerFactory;
import org.spongepowered.asm.service.IAdviceProvider;
import org.spongepowered.asm.service.IClassBytecodeProvider;
import org.spongepowered.asm.service.IClassProvider;
import org.spongepowered.asm.service.IClassTracker;
import org.spongepowered.asm.service.IFeatureValidator;
import org.spongepowered.asm.service.IMixinAuditTrail;
import org.spongepowered.asm.service.ITransformerProvider;
import org.spongepowered.asm.service.MixinService;
import org.spongepowered.asm.service.MixinServiceAbstract;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Collection;
import java.util.List;

/**
 * 为独立引导提供 Mixin 的类查询和字节码读取服务。由服务端类加载器发现，无须启动客户端或 Mod 加载器。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public final class FoliaMixinService extends MixinServiceAbstract implements IClassProvider, IClassBytecodeProvider {
    private final ClassLoader loader = FoliaMixinService.class.getClassLoader();
    private final IContainerHandle container = new ContainerHandleVirtual("TeaNeko-FoliaBootstrap");

    /**
     * 唯一转换入口，在服务端加载器内调用，避免从系统加载器传递任何 NMS 或 Mixin 类型。
     *
     * @param name 待定义类的名称
     * @param original 未修改的服务端字节码
     * @return 已完成强制注入的字节码
     * @throws IllegalStateException 当前 Mixin 服务与独立引导不匹配
     */
    public static byte[] weave(String name, byte[] original) {
        MixinBootstrap.init();
        if (!(MixinService.getService() instanceof FoliaMixinService service)) {
            throw new IllegalStateException("未启用 Folia 独立 Mixin 服务。");
        }
        var environment = MixinEnvironment.getCurrentEnvironment();
        environment.setSide(MixinEnvironment.Side.SERVER);
        Mixins.addConfiguration("teaneko.folia.mixins.json");
        var factory = service.getInternal(IMixinTransformerFactory.class);
        return factory.createTransformer().transformClass(environment, name, original);
    }

    @Override
    public String getName() {
        return "TeaNeko Folia";
    }

    @Override
    public boolean isValid() {
        return loader instanceof URLClassLoader;
    }

    @Override
    public MixinEnvironment.CompatibilityLevel getMaxCompatibilityLevel() {
        return MixinEnvironment.CompatibilityLevel.JAVA_25;
    }

    @Override
    public IClassProvider getClassProvider() {
        return this;
    }

    @Override
    public IClassBytecodeProvider getBytecodeProvider() {
        return this;
    }

    /** 独立加载器没有额外的转换链或类跟踪扩展。 */
    @Override
    public ITransformerProvider getTransformerProvider() {
        return null;
    }

    @Override
    public IClassTracker getClassTracker() {
        return null;
    }

    @Override
    public IMixinAuditTrail getAuditTrail() {
        return null;
    }

    @Override
    public IFeatureValidator getFeatureValidator() {
        return IFeatureValidator.ALLOW_ALL;
    }

    @Override
    public IAdviceProvider getAdviceProvider() {
        return IAdviceProvider.GENERIC;
    }

    @Override
    public Collection<String> getPlatformAgents() {
        return List.of();
    }

    @Override
    public IContainerHandle getPrimaryContainer() {
        return container;
    }

    @Override
    protected ILogger createLogger(String name) {
        return new LoggerAdapterConsole(name);
    }

    @Override
    public InputStream getResourceAsStream(String name) {
        return loader.getResourceAsStream(name);
    }

    /** 所用版本的 Mixin 仍要求实现此查询。 */
    @Deprecated
    @Override
    public URL[] getClassPath() {
        return ((URLClassLoader) loader).getURLs();
    }

    @Override
    public Class<?> findClass(String name) throws ClassNotFoundException {
        return loader.loadClass(name);
    }

    @Override
    public Class<?> findClass(String name, boolean initialize) throws ClassNotFoundException {
        return Class.forName(name, initialize, loader);
    }

    @Override
    public Class<?> findAgentClass(String name, boolean initialize) throws ClassNotFoundException {
        return Class.forName(name, initialize, loader);
    }

    @Override
    public ClassNode getClassNode(String name) throws ClassNotFoundException, IOException {
        return getClassNode(name, false, 0);
    }

    @Override
    public ClassNode getClassNode(String name, boolean transform) throws ClassNotFoundException, IOException {
        return getClassNode(name, transform, 0);
    }

    /** 直接读原字节码，不在分析目标继承关系时递归触发目标类定义。 */
    @Override
    public ClassNode getClassNode(String name, boolean transform, int flags) throws ClassNotFoundException, IOException {
        try (var input = getResourceAsStream(name.replace('.', '/') + ".class")) {
            if (input == null) {
                throw new ClassNotFoundException("引导期间找不到类：" + name);
            }
            var node = new ClassNode();
            new ClassReader(input).accept(node, flags);
            return node;
        }
    }
}
