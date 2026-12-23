package org.zexnocs.teaneko.core.reload;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.reload.api.IScanner;

import java.util.Objects;
import java.util.Optional;

/**
 * 串行构建扫描结果，读取方只看见最后一次成功发布的完整快照。
 *
 * @param <S> 模块定义的不可变快照类型
 * @author zExNocs
 * @date 2026/12/20
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
public abstract class AbstractScanner<S> implements IScanner {
    private volatile @Nullable S published;
    private boolean scanning;

    /**
     * 在局部变量中完成发现、校验和冻结，不修改已发布的集合。
     *
     * @return 本轮完整快照
     */
    protected abstract S scan();

    /**
     * 读取当前快照，不在请求线程触发扫描。
     *
     * @return 最近一次成功的扫描结果
     * @throws IllegalStateException 尚未成功扫描时抛出
     */
    protected final S snapshot() {
        S current = published;
        if (current == null) {
            throw new IllegalStateException(getClass().getSimpleName() + " 尚未就绪，请检查首次扫描结果。");
        }
        return current;
    }

    /** @return 供启动计划等允许检查未就绪状态的入口读取的最近一次成功结果 */
    protected final Optional<S> lastSuccessfulScan() {
        return Optional.ofNullable(published);
    }

    /** 首次成功后重复初始化不再扫描。 */
    @Override
    public void init() {
        if (published == null) {
            scanAndPublish(true);
        }
    }

    /** 构建失败时传播异常，保留此前可用的快照。 */
    @Override
    public void reload() {
        scanAndPublish(false);
    }

    /** 只在锁内认领扫描权。互相触发的扫描器不会在持有对方所需的锁时执行扩展。 */
    private void scanAndPublish(boolean initial) {
        synchronized (this) {
            if (initial && published != null) {
                return;
            }
            if (scanning) {
                throw new IllegalStateException(getClass().getSimpleName() + " 正在扫描，不能重复进入。");
            }
            scanning = true;
        }
        try {
            published = Objects.requireNonNull(scan(), "扫描器必须返回完整快照。");
        } finally {
            synchronized (this) {
                scanning = false;
            }
        }
    }
}
