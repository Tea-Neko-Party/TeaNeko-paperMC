package org.zexnocs.teaneko.core.database.easydata.general;

import org.springframework.beans.factory.annotation.Autowired;
import org.zexnocs.teaneko.core.database.easydata.BaseEasyData;
import org.zexnocs.teaneko.core.database.easydata.BaseEasyDataObject;
import org.zexnocs.teaneko.core.database.easydata.core.EasyData;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;

import java.util.Objects;

/**
 * 将业务命名空间绑定到一个 EasyData 服务实例，使用通用数据表读写各目标的数据。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since 4.0.8
 * @version MC-1.0.0
 */
@EasyData
public class GeneralEasyData extends BaseEasyData {
    private static volatile IEasyDataService legacyService;

    /**
     * 由 Spring 为兼容入口 {@link #of(String)} 提供服务。
     *
     * @param easyDataService 当前上下文的数据库服务
     */
    @Autowired
    public GeneralEasyData(IEasyDataService easyDataService) {
        super(easyDataService, null);
        legacyService = easyDataService;
    }

    /**
     * 将命名空间绑定到调用方所使用的数据库服务，其他上下文的初始化不会改变此绑定。
     *
     * @param easyDataService 处理查询和写入任务的服务
     * @param namespace 存储在通用表中的业务命名空间
     * @since MC-1.0.0
     */
    public GeneralEasyData(IEasyDataService easyDataService, String namespace) {
        super(Objects.requireNonNull(easyDataService, "数据库服务不能为空。"),
                Objects.requireNonNull(namespace, "数据库命名空间不能为空。"));
    }

    /**
     * 获取该数据对象的实体类。
     * 用于给服务来获取相应的数据库类。
     * @return 实体类。
     */
    @Override
    public Class<? extends BaseEasyDataObject> getEntityClass() {
        return GeneralEasyDataObject.class;
    }

    /**
     * 使用最近一次由 Spring 注入的服务创建数据入口。
     *
     * @param namespace 业务命名空间
     * @return 绑定该服务的通用数据入口
     * @throws IllegalStateException Spring 尚未注入数据库服务时抛出
     */
    public static GeneralEasyData of(String namespace) {
        IEasyDataService service = legacyService;
        if (service == null) {
            throw new IllegalStateException("通用数据库服务尚未初始化。");
        }
        return new GeneralEasyData(service, namespace);
    }
}
