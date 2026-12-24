package org.zexnocs.teaneko.core.database.easydata;

import jakarta.annotation.PreDestroy;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyData;
import org.zexnocs.teaneko.core.database.easydata.api.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;

/**
 * 业务实例绑定其数据库服务。只有 Spring 注入的登记实例可以更新和撤销兼容入口。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since 4.0.8
 * @version MC-1.8.0
 */
public abstract class BaseEasyData implements IEasyData {
    /// EasyData 服务
    private final IEasyDataService service;

    /// 命名空间
    private final @Nullable String namespace;
    private final @Nullable Runnable unbind;

    protected BaseEasyData(IEasyDataService service, @Nullable String namespace) {
        this.service = service;
        this.namespace = namespace;
        this.unbind = null;
    }

    /**
     * @param legacy 当前类型保留的静态兼容入口
     * @param service 由本轮容器负责关闭的数据库服务
     */
    protected BaseEasyData(RegistrationSlot<IEasyDataService> legacy, IEasyDataService service) {
        this.service = service;
        this.namespace = null;
        this.unbind = legacy.bindBorrowed(service);
    }

    /** 销毁时只撤销当前容器的兼容入口，显式绑定命名空间的业务对象不参与静态登记。 */
    @PreDestroy
    private void releaseBinding() {
        if (unbind != null) {
            unbind.run();
        }
    }

    /**
     * 获取该数据对象的命名空间。
     * @return 命名空间。
     */
    @Override
    public @Nullable String getNamespace() {
        return namespace;
    }

    /**
     * 根据 target 获取数据对象。
     */
    @Override
    @NonNull
    public IEasyDataDto get(String target) {
        return service.getEasyData(this, target);
    }

    /** {@inheritDoc} */
    @Override
    @NonNull
    public IEasyDataDto createUncached(String target) {
        return service.createUncached(this, target);
    }
}
