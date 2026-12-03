package org.zexnocs.teaneko.core.database.configdata;

import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.database.configdata.interfaces.IConfigDataRegisterService;
import org.zexnocs.teaneko.core.database.configdata.scanner.ConfigManager;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataDto;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;
import org.zexnocs.teaneko.core.logger.ILogger;

/**
 * 配置数据注册服务实现类，负责将配置数据注册到数据库中。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since 4.0.8
 * @version MC-1.0.0
 */
@Service
public class ConfigDataRegisterService implements IConfigDataRegisterService {
    /// 数据库命名空间，所有配置数据都将存储在这个命名空间下。
    public final static String DATABASE_NAMESPACE = "config";

    /// 日志记录器，用于在注册过程中记录日志。
    private final ILogger logger;
    private final GeneralEasyData configs;

    /**
     * @param logger 记录配置注册错误的日志
     * @param easyDataService 当前上下文的配置存储服务
     */
    public ConfigDataRegisterService(ILogger logger, IEasyDataService easyDataService) {
        this.logger = logger;
        this.configs = new GeneralEasyData(easyDataService, DATABASE_NAMESPACE);
    }

    /**
     * 注册配置数据到数据库中。该方法会根据 ConfigManager 注解中的信息创建一个新的配置实例，并将其存储在数据库中。
     *
     * @param configManager 配置管理器实例，包含了配置数据类和配置名称等信息。
     * @param key 配置数据的唯一标识符，通常是一个字符串，用于在数据库中区分不同的配置数据。
     */
    @Override
    public void registerConfig(@NonNull ConfigManager configManager, String key) {
        var configDataClass = configManager.configType();
        if (configDataClass == null) {
            logger.errorWithReport(ConfigDataRegisterService.class.getName(),
                    "无法注册配置管理，因为配置数据类为 null。请检查配置实现。");
            return;
        }
        Object configData;
        try {
            configData = configDataClass.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            logger.errorWithReport(ConfigDataRegisterService.class.getName(),
                    "无法创建配置管理配置实例。请检查配置数据类是否有无参构造器：" + configDataClass.getName(),
                    e);
            return;
        }
        var name = configManager.value();
        if(name == null || name.isBlank()) {
            logger.errorWithReport(ConfigDataRegisterService.class.getName(),
                    "无法注册配置管理，因为配置名称为 null 或空字符串。请检查配置实现。");
            return;
        }
        // 写入数据库
        var task = getDto(configManager)
                .getTaskConfig("注册配置管理: " + name);
        task.set(key, configData);
        task.push();
    }

    /**
     * 注销配置数据，从数据库中删除对应的配置实例。该方法会根据 ConfigManager 注解中的信息找到对应的配置数据，并将其从数据库中删除。
     *
     * @param configManager 配置管理器实例，包含了配置数据类和配置名称等信息。
     * @param key 配置数据的唯一标识符，通常是一个字符串，用于在数据库中区分不同的配置数据。
     * @return boolean 表示注销是否成功，如果配置数据存在并成功删除则返回 true，否则返回 false。
     */
    @Override
    public boolean unregisterConfig(@NonNull ConfigManager configManager, String key) {
        var name = configManager.value();
        if (name == null || name.isBlank()) {
            logger.errorWithReport(ConfigDataRegisterService.class.getName(),
                    "无法注销配置管理，因为配置名称为 null 或空字符串。请检查配置实现。");
            return false;
        }
        // 从数据库中删除
        var dto = getDto(configManager);
        if(dto.has(key)) {
            dto.getTaskConfig("注销配置管理: " + name)
                    .remove(key)
                    .push();
            return true;
        } else {
            // 如果配置不存在，则不进行任何操作
            return false;
        }
    }

    /**
     * 获取一个 dto 对象
     *
     * @param configManager 配置管理器实例，包含了配置数据类和配置名称等信息。
     * @return {@link IEasyDataDto } dto
     */
    public IEasyDataDto getDto(ConfigManager configManager) {
        return configs.get(configManager.value());
    }
}
