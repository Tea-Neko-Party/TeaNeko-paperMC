package org.zexnocs.teaneko.view;

import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Pattern;

/**
 * 只读教程的页标。沿用书页组件的插入文本，原版书页仍按原来的文字和点击动作显示。
 * 标志只供排版使用，不能授权客户端执行动作。
 *
 * @param entry 菜单入口标识
 * @param volume 从一开始的原始册号，同一手册的各卷共用
 * @param indexes 分章目录占用的页数
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record GuideFormat(String entry, int volume, int indexes) {
    public static final int CHAPTERS_PER_INDEX = 8;
    private static final String PREFIX = "teaneko:guide/v1/";
    public static final String BODY = PREFIX + "body/";
    public static final Pattern ILLUSTRATION = Pattern.compile("[a-z0-9_-]*");
    private static final Pattern ENTRY = Pattern.compile("[a-z0-9_-]+");
    private static final Pattern NUMBER = Pattern.compile("[1-9][0-9]{0,9}");
    private static final Pattern FIRST = Pattern.compile(
            PREFIX + "(" + ENTRY + ")/(" + NUMBER + ")/(\\d|1[01])/1");

    /**
     * 选书指令和阅读器只接受无前导零的十进制正整数。是否存在该页由服务端根据书目核对。
     *
     * @param value 原始册号或页码
     * @return 可表示的正整数，格式错误或溢出时为空
     */
    public static OptionalInt positiveNumber(String value) {
        if (!NUMBER.matcher(value).matches()) {
            return OptionalInt.empty();
        }
        long number = Long.parseLong(value);
        return number <= Integer.MAX_VALUE ? OptionalInt.of((int) number) : OptionalInt.empty();
    }

    /**
     * 首屏沿用原选书指令，后续页只追加服务端计算的页码。
     *
     * @param entry 所属公开手册组
     * @param page 从一开始的选书页码
     * @return 限定插件命名空间的页脚指令
     * @throws IllegalArgumentException 目录标识或页码不合法
     */
    public static String shelfCommand(String entry, int page) {
        if (!ENTRY.matcher(entry).matches() || page < 1) {
            throw new IllegalArgumentException("选书目录标识或页码无效：" + entry + "，" + page);
        }
        return "/teanekomc:guide " + entry + (page == 1 ? "" : " " + page);
    }

    /**
     * @param page 从一开始的原版页码，含目录
     * @return 当前书页的完整标志
     */
    public String marker(int page) {
        return PREFIX + entry + "/" + volume + "/" + indexes + "/" + page;
    }

    /**
     * @param insertion 第一页的插入文本
     * @return 已识别的书目，普通书或未知格式返回空
     */
    public static Optional<GuideFormat> identify(String insertion) {
        var match = FIRST.matcher(insertion);
        if (!match.matches()) {
            return Optional.empty();
        }
        var volume = positiveNumber(match.group(2));
        if (volume.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new GuideFormat(match.group(1), volume.getAsInt(), Integer.parseInt(match.group(3))));
    }
}
