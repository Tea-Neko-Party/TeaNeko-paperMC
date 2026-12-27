package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.ILargeMenuPacket;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Binding;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Frame;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Icon;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * 当前原版窗口的增强投影。只在玩家实体域推进，一次只接受一份完整确认后的可见动作表。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
final class LargeMenuWindow {
    private static final NamespacedKey MARKER =
            Objects.requireNonNull(NamespacedKey.fromString(ILargeMenuPacket.MARKER_KEY));
    private static final PlainTextComponentSerializer TEXT = PlainTextComponentSerializer.plainText();

    final LargeMenuGrid grid;
    final ILargeMenuPacket.Offer offer;
    private @Nullable Binding binding;
    private @Nullable CompletableFuture<Void> timeout;
    private boolean seen;
    volatile boolean executing;

    LargeMenuWindow(LargeMenuGrid grid, UUID capability, UUID session, long revision) {
        this.grid = grid;
        offer = new ILargeMenuPacket.Offer(capability, session, revision, grid.pageSize + 4);
    }

    /** 接管之前只有一册静态导航书。若中间层丢失窗口标记，客户端就不会确认该窗口。 */
    Map<Integer, FoliaMenuButton> placeholder(String loading) {
        var book = FoliaMenuButton.named(Material.BOOK, Component.text(loading)).withIcon(item -> {
            if (!item.editPersistentDataContainer(data ->
                    data.set(MARKER, PersistentDataType.STRING, offer.marker()))) {
                throw new IllegalStateException("无法绑定增强菜单导航书。");
            }
            return item;
        });
        return Map.of(offer.markerSlot(), book);
    }

    /** 容器号仅参与对窗，所有权仍由服务端持有者和玩家连接决定。 */
    boolean matches(ILargeMenuPacket request, Inventory inventory) {
        if (request instanceof ILargeMenuPacket.Attach attach) {
            if (binding != null || !offer.capability().equals(attach.capability())
                    || !offer.session().equals(attach.session()) || offer.revision() != attach.revision()) {
                return false;
            }
            var item = inventory.getItem(offer.markerSlot());
            return item != null && item.getType() == Material.BOOK
                    && offer.marker().equals(item.getPersistentDataContainer().get(MARKER, PersistentDataType.STRING));
        }
        if (binding == null || executing) {
            return false;
        }
        return switch (request) {
            case ILargeMenuPacket.Seen ack -> !seen && binding.equals(ack.binding());
            case ILargeMenuPacket.Release release -> binding.equals(release.binding());
            case ILargeMenuPacket.Browse browse -> seen && binding.equals(browse.binding());
            case ILargeMenuPacket.Search search -> seen && grid.searchable() && binding.equals(search.binding());
            case ILargeMenuPacket.Click click -> seen && binding.equals(click.binding());
            default -> false;
        };
    }

    /** 完成帧确认前拒绝点击和检索，同时仅记住用户真正看过的导航位置。 */
    void confirm() {
        stopTimer();
        seen = true;
        grid.remember();
    }

    /** 同一次开窗至多一个等待确认的修订。旧超时回调仍须由调用方核对修订。 */
    void waiting(CompletableFuture<Void> next) {
        stopTimer();
        timeout = next;
    }

    private void stopTimer() {
        if (timeout != null) {
            timeout.cancel(false);
            timeout = null;
        }
    }

    /** 开窗邀请和首帧修订相同，已撤销的邀请超时不能误退刚送出的首帧。 */
    boolean pending(boolean offering) {
        return (binding == null) == offering && !seen && !executing;
    }

    ILargeMenuPacket.End end() {
        long revision = binding == null ? offer.revision() : binding.revision();
        return new ILargeMenuPacket.End(offer.capability(), offer.session(), revision);
    }

    /** 打开首帧，或在后续视口变化与动作完成时换用新修订。 */
    void prepare(@Nullable ILargeMenuPacket request, long revision) {
        stopTimer();
        seen = false;
        executing = false;
        int window;
        if (request instanceof ILargeMenuPacket.Attach attach) {
            window = attach.window();
            grid.open();
        } else {
            window = Objects.requireNonNull(binding).window();
            if (request instanceof ILargeMenuPacket.Search search) {
                grid.filter(search.query());
                grid.move(0);
            } else if (request instanceof ILargeMenuPacket.Browse browse) {
                grid.move(browse.offset());
            }
        }
        binding = new Binding(offer.capability(), offer.session(), revision, window);
    }

    /**
     * 按公开图标投影分片，保守估算 UTF-8 上界，避免为每个格子都序列化一遍整帧。
     * 分片均属于同一修订；没有条目时也要发出一片供客户端清空旧视图。
     */
    List<Frame> frames(Function<FoliaMenuButton, ItemStack> display) {
        var current = Objects.requireNonNull(binding);
        var result = new ArrayList<Frame>();
        var icons = new ArrayList<Icon>();
        String title = TEXT.serialize(grid.title);
        boolean back = grid.back != null && grid.back.hasAction();
        int start = 0;
        int remaining = ILargeMenuPacket.MAX_BYTES - 1024;
        for (int index = 0; index < grid.size(); index++) {
            var button = Objects.requireNonNull(grid.button(index));
            var item = display.apply(button);
            var meta = item.getItemMeta();
            var name = meta.customName();
            if (name == null) {
                name = meta.itemName();
            }
            var model = meta.getItemModel();
            var lore = meta.lore();
            var icon = new Icon(item.getType().getKey().asString(), model == null ? "" : model.asString(),
                    item.getAmount(), name == null ? "" : TEXT.serialize(name),
                    lore == null ? List.of() : lore.stream().map(TEXT::serialize).toList(), button.hasAction());
            int length = 36 + icon.material().length() + icon.model().length()
                    + 3 * (icon.name().length() + icon.lore().stream().mapToInt(String::length).sum());
            if (length > remaining && !icons.isEmpty()) {
                result.add(new Frame(current, title, grid.searchable(), grid.query(), back, grid.total(),
                        grid.offset(), start, icons));
                icons.clear();
                start = index;
                remaining = ILargeMenuPacket.MAX_BYTES - 1024;
            }
            icons.add(icon);
            remaining -= length;
        }
        result.add(new Frame(current, title, grid.searchable(), grid.query(), back, grid.total(),
                grid.offset(), start, icons));
        return result;
    }
}
