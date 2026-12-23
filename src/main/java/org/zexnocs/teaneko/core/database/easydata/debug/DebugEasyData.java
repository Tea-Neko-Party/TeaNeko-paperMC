package org.zexnocs.teaneko.core.database.easydata.debug;

import org.springframework.beans.factory.annotation.Autowired;
import org.zexnocs.teaneko.core.database.easydata.BaseEasyData;
import org.zexnocs.teaneko.core.database.easydata.api.BaseEasyDataObject;
import org.zexnocs.teaneko.core.database.easydata.core.EasyData;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;

/**
 * 用于展示给人看的 EasyData 类。
 * 一般给开发者看一些日志或者调试信息。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.8
 * @version MC-1.0.0
 */
@EasyData
public class DebugEasyData extends BaseEasyData {
    private static final RegistrationSlot<IEasyDataService> LEGACY = new RegistrationSlot<>("调试数据库服务");

    /**
     * 用于注入数据库服务。
     * @param easyDataService 数据库服务。
     */
    @Autowired
    public DebugEasyData(IEasyDataService easyDataService) {
        super(LEGACY, easyDataService);
    }

    /**
     * 用于创建一个数据对象。
     * @param namespace 数据对象的命名空间。
     */
    private DebugEasyData(String namespace) {
        super(LEGACY.requireReady(), namespace);
    }

    @Override
    public Class<? extends BaseEasyDataObject> getEntityClass() {
        return DebugEasyDataObject.class;
    }


    /**
     * 用于获取一个数据对象。
     * @param namespace 数据对象的命名空间。
     * @return 绑定当前数据库服务的数据入口
     * @throws IllegalStateException 本次容器尚未注入数据库服务或已关闭
     */
    public static DebugEasyData of(String namespace) {
        return new DebugEasyData(namespace);
    }
}
