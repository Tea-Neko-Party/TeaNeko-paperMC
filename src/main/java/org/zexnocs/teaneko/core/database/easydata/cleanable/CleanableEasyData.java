package org.zexnocs.teaneko.core.database.easydata.cleanable;

import org.springframework.beans.factory.annotation.Autowired;
import org.zexnocs.teaneko.core.database.easydata.BaseEasyData;
import org.zexnocs.teaneko.core.database.easydata.api.BaseEasyDataObject;
import org.zexnocs.teaneko.core.database.easydata.core.EasyData;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;

/**
 * 可清理的 EasyData 类。
 * 该类的数据库只做临时存储，后续可随意清理。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.8
 * @version MC-1.0.0
 */
@EasyData
public class CleanableEasyData extends BaseEasyData {
    private static final RegistrationSlot<IEasyDataService> LEGACY = new RegistrationSlot<>("临时数据库服务");

    @Autowired
    protected CleanableEasyData(IEasyDataService service) {
        super(LEGACY, service);
    }

    /**
     * 用于创建一个数据对象。
     * @param namespace 数据对象的命名空间。
     */
    private CleanableEasyData(String namespace) {
        super(LEGACY.requireReady(), namespace);
    }

    /**
     * 获取该数据对象的实体类。
     * 用于给服务来获取相应的数据库类。
     * @return 实体类。
     */
    @Override
    public Class<? extends BaseEasyDataObject> getEntityClass() {
        return CleanableEasyDataObject.class;
    }

    /**
     * 用于获取一个数据对象。
     * @param namespace 数据对象的命名空间。
     * @return 绑定当前数据库服务的数据入口
     * @throws IllegalStateException 本次容器尚未注入数据库服务或已关闭
     */
    public static CleanableEasyData of(String namespace) {
        return new CleanableEasyData(namespace);
    }
}
