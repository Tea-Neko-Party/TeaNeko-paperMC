package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridValidationException;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;
import tools.jackson.core.JacksonException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 负责育种配置的管理员操作。只在抢占检查名额及全局域提交时同步，不让磁盘读取或编译阻塞田间。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(required = true, priority = 690, dependsOn = {FoliaExecutionService.class, IFoliaItemRegistry.class})
public final class HybridReloadService implements ITeaNekoInitializer {
    private static final Logger LOGGER = Logger.getLogger(HybridReloadService.class.getName());
    private final CropBreeding breeding;
    private final NekoCrops crops;
    private final IFoliaItemRegistry items;
    private final FoliaExecutionService execution;
    private final Path file;
    private final FoliaMessages messages;

    private boolean enabled;
    private @Nullable StageScope pending;
    private String last;

    HybridReloadService(CropBreeding breeding, NekoCrops crops, IFoliaItemRegistry items, FoliaExecutionService execution,
                        @Value("${teaneko.mc.data-directory}") String dataDirectory) {
        this.breeding = breeding;
        this.crops = crops;
        this.items = items;
        this.execution = execution;
        var directory = Path.of(dataDirectory);
        file = directory.resolve(HybridConfig.RESOURCE);
        messages = FoliaMessages.load(directory, "hybrid");
        last = messages.text("hybrid.started");
    }

    /** 等实物注册完成再验证通用作物的收成，失败时禁止带错误绑定的田块开始工作。 */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        crops.validateProducts(items);
        enabled = true;
    }

    /** @return 固定命令用法，不接收任意文件路径 */
    public String usage() {
        return messages.text("hybrid.usage");
    }

    /** @return 当前内存版本和最近操作的摘要，不读取外部文件 */
    public synchronized String status() {
        var snapshot = breeding.snapshot();
        var config = snapshot.config();
        return messages.format("hybrid.status", Map.of(
                "channel", config.channel(), "release", config.release(), "generation", snapshot.generation(),
                "algorithm", config.rules().formula().algorithm(),
                "digest", config.rulesSha256(), "result", last,
                "state", messages.text(!enabled ? "hybrid.stopped" : pending != null ? "hybrid.busy" : "hybrid.ready"),
                "scope", messages.text(snapshot.portable() ? "hybrid.shared" : "hybrid.extended")));
    }

    /**
     * 同摘要只读一次并复用当前规则。重载和检查互斥，取消或停用会撤销未交付的调度任务。
     *
     * @param apply 是否在校验通过后发布新规则
     * @return 检查或切换的完整反馈
     */
    public CompletionStage<String> inspect(boolean apply) {
        StageScope work;
        HybridSnapshot before;
        synchronized (this) {
            if (!enabled || pending != null) {
                return CompletableFuture.completedFuture(messages.text(enabled ? "hybrid.busy" : "hybrid.stopped"));
            }
            work = new StageScope();
            pending = work;
            before = breeding.snapshot();
        }
        try {
            var preparation = work.track(execution.supplyAsync(() -> {
                try {
                    return before.prepare(Files.readAllBytes(file));
                } catch (IOException failure) {
                    throw new UncheckedIOException("无法读取育种配置。", failure);
                }
            }));
            var result = work.bind(ScopedStage.from(preparation)
                    .thenCompose(next -> work.track(execution.supplyGlobal(() -> finish(work, before, next, apply))))
                    .exceptionally(failure -> failed(work, failure)));
            result.whenComplete((ignored, failure) -> release(work));
            return ScopedStage.from(result);
        } catch (RuntimeException | Error failure) {
            release(work);
            work.close();
            throw failure;
        }
    }

    /** 在全局域对照组件生命周期、申请者和原代次。只有完整发布才会触发菜单失效。 */
    private synchronized String finish(StageScope work, HybridSnapshot before, HybridSnapshot next, boolean apply) {
        if (!enabled || pending != work || work.isClosed()) {
            throw new CancellationException("育种配置操作已撤销。");
        }
        if (breeding.snapshot() != before) {
            throw new IllegalStateException("检查期间育种规则已改变。");
        }
        if (next == before) {
            last = messages.text("hybrid.same");
        } else if (apply) {
            breeding.publish(before, next);
            last = messages.text("hybrid.applied");
        } else {
            last = messages.format("hybrid.checked", Map.of(
                    "release", next.config().release(), "digest", next.config().rulesSha256()));
        }
        return statusAfterOperation();
    }

    /** 只把可定位的校验问题回给管理员，文件系统异常不带出宿主路径。 */
    private synchronized String failed(StageScope work, Throwable failure) {
        while (failure instanceof CompletionException && failure.getCause() != null) {
            failure = failure.getCause();
        }
        if (!enabled || pending != work || work.isClosed() || failure instanceof CancellationException) {
            throw new CancellationException("育种配置操作已撤销。");
        }
        if (failure instanceof UncheckedIOException) {
            LOGGER.log(Level.WARNING, "读取育种配置失败，异常类型：{0}", failure.getCause().getClass().getName());
            last = messages.text("hybrid.unreadable");
        } else if (failure instanceof IllegalArgumentException) {
            // 配对预检会在原校验异常外补充亲本与数值上下文，仅使用其中的结构化位置。
            var problem = failure instanceof HybridValidationException ? failure : failure.getCause();
            String reason;
            if (problem instanceof HybridValidationException field && field.changedId() != null) {
                LOGGER.log(Level.WARNING, "育种配置的实物或名称已变化，首个变化标识：{0}", field.changedId());
                reason = messages.format("hybrid.invalid.binding", Map.of("id", field.changedId()));
            } else if (problem instanceof HybridValidationException field
                    && field.path().matches("[a-zA-Z0-9_.$:\\[\\]-]+")) {
                // 未知字段名来自外部文件，只公开常规字段、命名空间标识和数组索引。
                LOGGER.log(Level.WARNING, "育种配置校验未通过，字段位置：{0}", field.path());
                reason = messages.format("hybrid.invalid.field", Map.of("path", field.path()));
            } else if (problem instanceof JacksonException syntax && syntax.getLocation() != null) {
                var location = syntax.getLocation();
                LOGGER.log(Level.WARNING, "育种配置 JSON 无效，第 {0} 行、第 {1} 列。",
                        new Object[]{location.getLineNr(), location.getColumnNr()});
                reason = messages.format("hybrid.invalid.json",
                        Map.of("line", location.getLineNr(), "column", location.getColumnNr()));
            } else {
                LOGGER.log(Level.WARNING, "育种配置校验未通过，异常类型：{0}", failure.getClass().getName());
                reason = messages.text("hybrid.invalid.other");
            }
            last = messages.format("hybrid.invalid", Map.of("reason", reason));
        } else {
            last = messages.text("hybrid.failed");
            throw new CompletionException(failure);
        }
        return statusAfterOperation();
    }

    private String statusAfterOperation() {
        pending = null;
        return status();
    }

    /** 取消回调可能在后一次请求到达后才返回，不能代替新请求让出名额。 */
    private synchronized void release(StageScope work) {
        if (pending == work) {
            pending = null;
        }
    }

    /** 在锁内先禁止发布，锁外取消未结束的阶段并释放所有菜单订阅。 */
    @Override
    public void close() {
        StageScope work;
        synchronized (this) {
            enabled = false;
            work = pending;
            pending = null;
        }
        if (work != null) {
            work.close();
        }
        breeding.close();
    }
}
