package org.zexnocs.teaneko;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.spi.ToolProvider;

import static java.util.Map.entry;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分别检查生产源码和编译结果的模块与包依赖。分别核对顶层类型和嵌套实现。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.7.0
 */
class ModuleBoundaryTest {
    private static final String BASE = "org.zexnocs.teaneko.";
    private static final String INTERNAL = BASE.replace('.', '/');
    private static final Path OUTPUT = Path.of("build/classes/java/main");
    private static final Pattern DESCRIPTOR = Pattern.compile("L(" + INTERNAL + "[\\w$/]+)[;<]");
    private static final Path ROOT = Path.of("src/main/java/org/zexnocs/teaneko");
    private static final Pattern IMPORT = Pattern.compile("(?m)^\\s*import\\s+(?:static\\s+)?([\\w.*]+);");
    private static final Pattern TYPE = Pattern.compile("\\.(?=[A-Z*])");
    private static final Pattern CLASS_DEPENDENCY = Pattern.compile(
            "(?m)^\\s*" + Pattern.quote(BASE) + "([\\w.$]+)\\s+->\\s+([\\w.$]+)\\s");
    private static final Map<String, List<String>> FORBIDDEN = Map.ofEntries(
            entry("core.", List.of(BASE + "app.", BASE + "mc.", "org.bukkit.", "io.papermc.")),
            entry("core.cache.", List.of(BASE + "core.actuator.")),
            entry("core.framework.", List.of(BASE + "core.actuator.", BASE + "core.utils.")),
            entry("app.", List.of(BASE + "mc.")),
            entry("app.message.", List.of(BASE + "app.client.", BASE + "app.inbound.", BASE + "app.sender.")),
            entry("app.response.", List.of(BASE + "app.client.", BASE + "app.inbound.", BASE + "app.sender.")),
            entry("app.sender.", List.of(BASE + "app.client.", BASE + "app.inbound.")),
            entry("mc.core.", List.of(BASE + "mc.feature.")),
            entry("mc.core.execution.", List.of(BASE + "mc.core.command.")),
            entry("mc.core.content.", List.of(BASE + "mc.core.item.FoliaItemService",
                    BASE + "mc.core.block.FoliaBlockService", BASE + "mc.core.recipe.FoliaRecipeService")),
            entry("mc.core.block.", List.of(BASE + "mc.core.item.FoliaItemService")),
            entry("mc.core.recipe.", List.of(BASE + "mc.core.item.FoliaItemService")),
            entry("mc.core.menu.", List.of(BASE + "mc.core.command.")),
            entry("mc.core.inventory.", List.of(BASE + "mc.core.machine.", BASE + "mc.core.recipe."))
    );

    @Test
    void sourcePathsAndImportsRespectModuleOwnership() throws IOException {
        var dependencies = new Dependencies();
        try (var sources = Files.walk(ROOT)) {
            for (var file : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                var relative = ROOT.relativize(file);
                String type = relative.toString().replace('\\', '.').replace('/', '.');
                type = type.substring(0, type.length() - ".java".length());
                String expected = BASE.substring(0, BASE.length() - 1);
                if (relative.getParent() != null) {
                    expected += "." + relative.getParent().toString().replace('\\', '.').replace('/', '.');
                }
                String source = Files.readString(file);
                if (!source.contains("package " + expected + ";")) {
                    dependencies.violations.add(relative + " 的包名与目录不一致");
                }
                var imports = IMPORT.matcher(source);
                while (imports.find()) {
                    dependencies.add(type, imports.group(1));
                }
            }
        }
        dependencies.verify();
    }

    /** 直接分析本项目编译的类，避免第三方库的依赖和发布包重定位干扰检查。 */
    @Test
    void compiledClassesRespectModuleOwnership() {
        var jdeps = ToolProvider.findFirst("jdeps").orElseThrow(() -> new IllegalStateException("需要完整的 JDK 25"));
        var output = new StringWriter();
        try (var writer = new PrintWriter(output)) {
            int status = jdeps.run(writer, writer, "-verbose:class", "-filter:none", "--ignore-missing-deps",
                    OUTPUT.toString());
            assertEquals(0, status, output::toString);
        }
        var dependencies = new Dependencies();
        var classes = new DependencyGraph();
        var entries = CLASS_DEPENDENCY.matcher(output.toString());
        while (entries.find()) {
            String owner = entries.group(1);
            String target = entries.group(2);
            dependencies.add(owner, target);
            if (target.startsWith(BASE)) {
                // 同一源类型的嵌套类和生成的构建器共享实现，向外的引用仍全部计入。
                String sourceType = topLevel(owner);
                String targetType = topLevel(target.substring(BASE.length()));
                if (!sourceType.equals(targetType)) {
                    classes.add(sourceType, targetType);
                }
            }
        }
        dependencies.verify();
        classes.assertAcyclic();
    }

    /**
     * 嵌套类的归属元数据天然双向。按成员引用、签名和继承关系还原真实调用，
     * 同时保留不同分支之间的类引用。由 Lombok 生成的构建器已随声明类参加顶层检查。
     */
    @Test
    void nestedImplementationsDoNotDependOnTheirOwnersOrEachOtherCyclically() throws IOException {
        var types = new DependencyGraph();
        var reader = ClassFile.of();
        try (var files = Files.walk(OUTPUT.resolve(INTERNAL))) {
            for (var path : files.filter(file -> file.toString().endsWith(".class")).toList()) {
                var model = reader.parse(path);
                String owner = model.thisClass().asInternalName();
                if (owner.contains("$") && model.findAttribute(Attributes.runtimeInvisibleAnnotations())
                        .stream().flatMap(attribute -> attribute.annotations().stream())
                        .anyMatch(annotation -> annotation.className().equalsString("Llombok/Generated;"))) {
                    continue;
                }
                Consumer<String> reference = target -> {
                    if (target.startsWith(INTERNAL) && !owner.equals(target)) {
                        types.add(owner.substring(INTERNAL.length()), target.substring(INTERNAL.length()));
                    }
                };
                model.superclass().ifPresent(parent -> reference.accept(parent.asInternalName()));
                model.interfaces().forEach(contract -> reference.accept(contract.asInternalName()));
                // 可重复注解必须引用其容器，容器的 value 又必须返回原注解数组。
                // 只跳过这条元注解常量，仍检查方法签名、成员调用和全部其他描述符。
                var container = model.findAttribute(Attributes.runtimeVisibleAnnotations()).stream()
                        .flatMap(attribute -> attribute.annotations().stream())
                        .filter(annotation -> annotation.className().equalsString("Ljava/lang/annotation/Repeatable;"))
                        .flatMap(annotation -> annotation.elements().stream())
                        .filter(element -> element.value() instanceof AnnotationValue.OfClass)
                        .map(element -> ((AnnotationValue.OfClass) element.value()).className())
                        .findFirst();
                for (var entry : model.constantPool()) {
                    if (entry instanceof MemberRefEntry member) {
                        reference.accept(member.owner().asInternalName());
                    } else if (entry instanceof Utf8Entry text && container.filter(text::equals).isEmpty()) {
                        var matches = DESCRIPTOR.matcher(text.stringValue());
                        while (matches.find()) {
                            reference.accept(matches.group(1));
                        }
                    } else if (entry instanceof ClassEntry type) {
                        String target = type.asInternalName();
                        if (!owner.startsWith(target + "$") && !target.startsWith(owner + "$")) {
                            reference.accept(target);
                        }
                    }
                }
            }
        }
        types.assertAcyclic();
    }

    private static String topLevel(String type) {
        int nested = type.indexOf('$');
        return nested < 0 ? type : type.substring(0, nested);
    }

    /**
     * 两种输入共用边界规则和循环检测，各自构图以便区分导入和实际编译依赖。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Dependencies {
        private final List<String> violations = new ArrayList<>();
        private final DependencyGraph modules = new DependencyGraph();
        private final DependencyGraph packages = new DependencyGraph();

        private void add(String type, String dependency) {
            FORBIDDEN.forEach((prefix, excluded) -> {
                if (type.startsWith(prefix) && excluded.stream().anyMatch(dependency::startsWith)) {
                    violations.add(type + " 反向依赖 " + dependency);
                }
            });
            if (!dependency.startsWith(BASE)) {
                return;
            }
            String owner = TYPE.split(type, 2)[0];
            String target = TYPE.split(dependency.substring(BASE.length()), 2)[0];
            if (owner.equals(target)) {
                return;
            }
            packages.add(owner, target);
            String module = moduleOf(owner);
            String other = moduleOf(target);
            if (!module.equals(other)) {
                modules.add(module, other);
            }
        }

        private void verify() {
            assertTrue(violations.isEmpty(), () -> String.join("\n", violations));
            modules.assertAcyclic();
            packages.assertAcyclic();
        }
    }

    /** Core 和 App 按直属功能包统计，MC 进一步区分平台与业务各自的功能包。 */
    private static String moduleOf(String packageName) {
        int depth = packageName.startsWith("mc.") ? 3 : 2;
        var parts = packageName.split("\\.", depth + 1);
        return parts.length <= depth ? packageName : String.join(".", List.of(parts).subList(0, depth));
    }
}
