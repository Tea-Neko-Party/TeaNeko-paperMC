package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.api.FoliaPrivateLabel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewSwing;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;

/**
 * 原版客户端的外观投影。区域负责计算模型，输出端负责世界或观看者生命周期。
 * 动画只临时借用当前单格，上层实例或修订变化时立即失效。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.3.2
 * @version MC-1.8.0
 */
final class FoliaVanillaRenderer implements IFoliaViewRenderer {
    private final FoliaDisplayAtlas atlas;
    private final @Nullable FoliaGridBatch grids;
    private final IFoliaDisplayOutput output;
    private final FoliaSwingBatch motions;
    private final FoliaTileLinks links;
    private volatile boolean closed;

    FoliaVanillaRenderer(FoliaDisplayAtlas atlas, @Nullable FoliaGridSize size, FoliaGridMerge merge,
                         IFoliaDisplayOutput output, FoliaExecutionService execution, ILogger logger) {
        this.atlas = atlas;
        this.grids = size == null ? null : new FoliaGridBatch(size, merge, output, execution, logger);
        this.output = output;
        this.motions = new FoliaSwingBatch(grids, output, execution, logger);
        this.links = new FoliaTileLinks(grids, output, execution, logger);
    }

    /** 把快照解析为独立部件或组合短码，重复快照不打断动画。 */
    @Override
    public void show(Block block, FoliaViewFrame frame, @Nullable FoliaViewSwing swing) {
        if (closed) {
            return;
        }
        var position = frame.position();
        var view = frame.view();
        if (!motions.interrupt(position, frame)) {
            return;
        }
        var base = atlas.resolve(view.base(), false, view.rotation());
        var part = view.detail();
        FoliaDisplayAtlas.Entry detail = null;
        if (part != null) {
            var model = part.stage() == null ? part.form() : FoliaItemModelUtils.stage(part.form(), part.stage());
            detail = atlas.resolve(model, true, part.rotation());
        }
        base = links.update(block, position, base, atlas.connections(base));
        var layers = output.layers();
        if (layers != null) {
            layers.show(frame, base.model(), detail == null ? -1 : detail.model(), swing);
        }
        var glass = output.glass();
        boolean cover = glass != null && view.hideGlass() && block.getType() == Material.GLASS;
        if (glass != null && !cover) {
            glass.withdraw(block, position);
        }
        if (grids != null) {
            grids.update(block, position, frame.revision(), base, detail, swing != null, cover ? frame : null);
        } else {
            output.put(block, new FoliaDisplayKey(position, FoliaGridSize.ONE, false), base.image());
            if (glass != null && cover) {
                glass.update(position, view.instance());
            }
            var top = new FoliaDisplayKey(position, FoliaGridSize.ONE, true);
            if (detail == null) {
                output.remove(block, top);
            } else {
                output.put(block, top, detail.image());
            }
        }
        if (swing != null && detail != null) {
            motions.start(block, frame, detail, swing);
        }
    }

    @Override
    public void label(FoliaViewFrame frame, @Nullable FoliaPrivateLabel label) {
        if (!closed && output instanceof FoliaVirtualDisplays virtual) {
            virtual.label(frame, label);
        }
    }

    @Override
    public void remove(Block block, FoliaViewFrame previous, long revision) {
        var position = previous.position();
        var glass = output.glass();
        if (glass != null && previous.view().hideGlass()) {
            glass.withdraw(block, position);
        }
        motions.interrupt(position, null);
        links.remove(block, position);
        var layers = output.layers();
        if (layers != null) {
            layers.remove(position);
        }
        if (grids != null) {
            grids.update(block, position, revision, null, null, false, null);
            return;
        }
        output.remove(block, new FoliaDisplayKey(position, FoliaGridSize.ONE, true));
        output.remove(block, new FoliaDisplayKey(position, FoliaGridSize.ONE, false));
    }

    @Override
    public void unload(FoliaViewChunk chunk) {
        motions.unload(chunk);
        links.unload(chunk);
        if (grids != null) {
            grids.unload(chunk);
        }
        output.unload(chunk);
    }

    @Override
    public void close() {
        closed = true;
        motions.close();
        links.close();
        if (grids != null) {
            grids.close();
        }
        output.close();
    }
}
