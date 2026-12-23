package org.zexnocs.teaneko.core.database.easydata.core;

import jakarta.persistence.Table;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ResolvableType;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.database.easydata.BaseEasyDataRepository;
import org.zexnocs.teaneko.core.database.easydata.api.BaseEasyDataObject;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * 在初始化时解析 EasyData 仓库的实体泛型，按实体类型查找当前容器的仓库实例。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service("easyDataRepositoryScanner")
public class EasyDataRepositoryScanner
        extends AbstractScanner<Map<Class<? extends BaseEasyDataObject>, BaseEasyDataRepository<?>>> {
    private final IBeanScanner beanScanner;

    public EasyDataRepositoryScanner(IBeanScanner beanScanner) {
        this.beanScanner = beanScanner;
    }

    /** 每个实体必须有表声明和唯一的仓库，校验完成前不替换可用映射。 */
    @Override
    protected Map<Class<? extends BaseEasyDataObject>, BaseEasyDataRepository<?>> scan() {
        var repositories = new HashMap<Class<? extends BaseEasyDataObject>, BaseEasyDataRepository<?>>();
        for (var repository : beanScanner.getBeansOfType(BaseEasyDataRepository.class).values()) {
            var type = ResolvableType.forClass(BaseEasyDataRepository.class, repository.getClass());
            Class<?> entity = type.getGeneric(0).resolve();
            if (entity == null || !BaseEasyDataObject.class.isAssignableFrom(entity)) {
                throw new IllegalStateException("无法确定 EasyData 仓库的实体类型：" + repository.getClass().getName());
            }
            var table = entity.asSubclass(BaseEasyDataObject.class);
            if (!table.isAnnotationPresent(Table.class)) {
                throw new IllegalStateException("EasyData 实体缺少表声明：" + table.getName());
            }
            if (repositories.putIfAbsent(table, repository) != null) {
                throw new IllegalStateException("EasyData 实体存在多个仓库：" + table.getName());
            }
        }
        return Map.copyOf(repositories);
    }

    /**
     * @param tableName 实体类型
     * @return 对应仓库，未注册时为空
     */
    public @Nullable BaseEasyDataRepository<?> getRepository(@Nullable Class<? extends BaseEasyDataObject> tableName) {
        return tableName == null ? null : snapshot().get(tableName);
    }

    /** @return 已注册实体类型的只读集合 */
    public Collection<Class<? extends BaseEasyDataObject>> getTableNames() {
        return snapshot().keySet();
    }
}
