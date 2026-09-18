package org.zexnocs.teaneko.mc.feature.command.home;

import java.util.Locale;
import java.util.Optional;

/**
 * 提供 Home 名称规范化与纯数据校验，不执行任何 Bukkit 操作。
 *
 * @author zExNocs
 * @date 2026/09/12
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
public final class HomeCommandUtils {
    public static final String DEFAULT_HOME_NAME = "home";
    public static final int MAX_HOME_NAME_LENGTH = 32;

    private HomeCommandUtils() {
    }

    public static String normalizeHomeName(String homeName) {
        return homeName.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * 校验并返回规范化名称。
     *
     * @param rawName 原始名称
     * @return 合法名称；不合法时为空
     */
    public static Optional<String> normalizeAndValidate(String rawName) {
        String name = normalizeHomeName(rawName);
        if (name.isBlank() || name.length() > MAX_HOME_NAME_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(name);
    }
}
