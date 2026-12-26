package org.zexnocs.teaneko.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.fabricmc.fabric.impl.client.rendering.level.LevelRenderContextImpl;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.ItemFeatureRenderer;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 通过原版提交队列检查光影分支。只创建四边形与姿态，不启动图形设备或游戏。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class WorldItemModelTest {
    @Test
    void submittedPartsRetainModelOrderAndPerInstanceLightAfterPosesAreReused() {
        var first = quad(false, .125f);
        var glass = quad(true, .5f);
        var last = quad(false, .875f);
        var model = new WorldItemModel();
        var pose = new PoseStack();
        pose.translate(.5, .875, .5);
        pose.mulPose(new Matrix4f().rotationY((float) Math.PI / 2));
        var local = new Matrix4f(pose.last().pose());
        model.add(pose.last(), first);
        model.add(pose.last(), glass);
        pose.translate(0, .25, 0);
        model.add(pose.last(), last);
        pose.last().setIdentity();
        model.flush();

        for (int offset : List.of(-3, 4)) {
            int light = 0x00c00080 + offset * 16;
            var nodes = new SubmitNodeStorage();
            var context = new LevelRenderContextImpl();
            context.prepare(null, null, null, nodes);
            context.setPoseStack(pose);
            pose.last().pose().translation(offset, -1, 2);
            var origin = new Matrix4f(pose.last().pose());
            assertEquals(3, model.submit(context, light));
            assertEquals(origin, pose.last().pose());
            pose.last().setIdentity();

            var batch = nodes.getSubmitsPerOrder().get(0);
            assertTrue(batch.outline.isEmpty());
            var solid = new ArrayList<ItemFeatureRenderer.Submit>();
            var translucent = new ArrayList<ItemFeatureRenderer.Submit>();
            batch.solid.sortInto((node, _) -> solid.add((ItemFeatureRenderer.Submit) node));
            batch.translucentBlocksAndItems.sortInto((node, _) -> translucent.add((ItemFeatureRenderer.Submit) node));
            assertEquals(ItemMaterialSample.SOLID_GROUPS, solid.size());
            assertEquals(1, translucent.size());
            assertTrue(translucent.getFirst().quads().contains(glass));
            assertTrue(solid.stream().anyMatch(item -> item.quads().contains(last)));
            var submitted = new ArrayList<BakedQuad>();
            for (var group : List.of(solid, translucent)) {
                for (var item : group) {
                    assertEquals(ItemDisplayContext.NONE, item.displayContext());
                    assertEquals(light, item.lightCoords());
                    assertEquals(OverlayTexture.NO_OVERLAY, item.overlayCoords());
                    assertEquals(0, item.outlineColor());
                    assertEquals(0, item.tintLayers().length);
                    assertEquals(ItemStackRenderState.FoilType.NONE, item.foilType());
                    var expected = new Matrix4f(origin).mul(local);
                    if (item.quads().contains(last)) {
                        expected.translate(0, .25f, 0);
                    }
                    assertTrue(item.pose().pose().equals(expected, .00001f));
                    submitted.addAll(item.quads());
                }
            }
            assertEquals(3, submitted.size());
            assertTrue(submitted.containsAll(List.of(first, glass, last)));
        }
    }

    private static BakedQuad quad(boolean transparent, float z) {
        return new BakedQuad(new Vector3f(0, 0, z), new Vector3f(1, 0, z), new Vector3f(1, 1, z),
                new Vector3f(0, 1, z), 0, 1, 2, 3, Direction.SOUTH, ItemMaterialSample.material(transparent));
    }
}
