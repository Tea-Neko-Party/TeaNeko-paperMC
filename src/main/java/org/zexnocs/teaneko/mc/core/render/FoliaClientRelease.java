package org.zexnocs.teaneko.mc.core.render;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.configuration.Configuration;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;

import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/**
 * 一个客户端协议对应的发布信息。安装指南、下载按钮和版本提示始终使用同一条记录。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
record FoliaClientRelease(String version, boolean preview, ClickEvent guide, @Nullable ClickEvent download) {
    private static final String CLIENTS = "render.clients";
    private static final int LEGACY_PROTOCOL = 777;

    /**
     * 在初始化时合并内置版本与服主的局部覆盖。旧地址仅适用于 26.3，旧的空值保留全局关闭语义。
     *
     * @param config 带有插件内置默认值的配置
     * @param logger 记录配置错误，不输出地址中的敏感内容
     * @return 按客户端协议号索引的不可变发布表
     */
    static Map<Integer, FoliaClientRelease> load(Configuration config, ILogger logger) {
        String oldGuide = config.getString("render.install-url");
        if (oldGuide != null && oldGuide.isBlank()) {
            return Map.of();
        }
        String oldDownload = config.getString("render.download-url");
        // Bukkit 默认不会在 getKeys 中列出仅存在于内置配置的版本。
        var keys = new HashSet<String>();
        var defaults = config.getDefaults();
        var builtIn = defaults == null ? null : defaults.getConfigurationSection(CLIENTS);
        if (builtIn != null) {
            keys.addAll(builtIn.getKeys(false));
        }
        var clients = config.getConfigurationSection(CLIENTS);
        if (clients != null) {
            keys.addAll(clients.getKeys(false));
        }
        var releases = new HashMap<Integer, FoliaClientRelease>();
        for (var key : keys) {
            String path = CLIENTS + "." + key + ".";
            try {
                int protocol = Integer.parseInt(key);
                if (protocol <= 0 || !Integer.toString(protocol).equals(key)) {
                    throw new IllegalArgumentException("协议号必须是正整数。");
                }
                String guide = config.getString(path + "install-url");
                String download = config.getString(path + "download-url");
                if (protocol == LEGACY_PROTOCOL) {
                    if (oldGuide != null && !config.contains(path + "install-url", true)) {
                        guide = oldGuide;
                    }
                    if (oldDownload != null && !config.contains(path + "download-url", true)) {
                        download = oldDownload;
                    }
                }
                if (guide != null && guide.isBlank()) {
                    continue;
                }
                String version = config.getString(path + "version");
                if (version == null || version.isBlank() || guide == null) {
                    throw new IllegalArgumentException("缺少客户端版本或安装指南。");
                }
                boolean guideOnly = oldDownload != null && oldDownload.isBlank();
                var button = guideOnly || download == null || download.isBlank() ? null : link(download);
                releases.put(protocol, new FoliaClientRelease(version.strip(), config.getBoolean(path + "preview"),
                        link(guide), button));
            } catch (IllegalArgumentException invalid) {
                logger.warn("方块渲染", "请检查 " + CLIENTS + "." + key + " 的协议号、版本和公开地址，已跳过该版本的安装推荐。");
            }
        }
        return Map.copyOf(releases);
    }

    /** 仅允许向玩家发送不带登录信息的公开网页或文件地址。 */
    private static ClickEvent link(String url) {
        var address = URI.create(url.strip());
        if (address.getHost() == null || address.getUserInfo() != null
                || !("https".equalsIgnoreCase(address.getScheme()) || "http".equalsIgnoreCase(address.getScheme()))) {
            throw new IllegalArgumentException("客户端安装链接须为不含登录信息的 HTTP 或 HTTPS 地址。");
        }
        return ClickEvent.openUrl(address.toASCIIString());
    }

    /** 在异步加载语言文件后为该版本生成一次可复用的聊天组件。 */
    Component message(FoliaMessages language) {
        var game = Map.of("version", version);
        var label = language.format(preview ? "render.teaneko.preview" : "render.teaneko.stable",
                Map.of("mod", "TeaNeko Render", "version", version));
        var notice = Component.text()
                .append(Component.text(language.format("render.teaneko.recommend",
                        Map.of("mod", label)), NamedTextColor.GOLD))
                .appendNewline()
                .append(Component.text(language.text("render.teaneko.optional"), NamedTextColor.GRAY))
                .append(Component.text(language.text("render.teaneko.install"), NamedTextColor.AQUA)
                        .decorate(TextDecoration.UNDERLINED)
                        .hoverEvent(Component.text(language.format("render.teaneko.details", game)))
                        .clickEvent(guide));
        if (download != null) {
            notice.append(Component.text(language.text("render.teaneko.download"), NamedTextColor.GREEN)
                    .decorate(TextDecoration.UNDERLINED)
                    .hoverEvent(Component.text(language.format("render.teaneko.download.details", game)))
                    .clickEvent(download));
        }
        return notice.build();
    }
}
