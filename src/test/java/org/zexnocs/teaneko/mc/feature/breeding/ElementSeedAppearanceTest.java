package org.zexnocs.teaneko.mc.feature.breeding;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridModel;
import org.zexnocs.teaneko.view.ViewCatalog;
import org.zexnocs.teaneko.view.ViewCatalog.Role;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.UUID;
import java.util.stream.Collectors;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 从已结算的六项值到正式包中的同格模型，核对并首边界、固定朝向、清件和两端目录角色。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class ElementSeedAppearanceTest {
    private final UUID field = UUID.randomUUID();
    private final UUID plant = UUID.randomUUID();

    private FoliaBlockView.Detail detail(int tier, int stage, String stored) {
        var values = Arrays.stream(stored.split(" ")).map(BigDecimal::new).toList();
        var view = ElementSeedAppearance.view(field, plant, tier, stage, values);
        assertEquals(field, view.instance());
        assertEquals(NekoCrops.FIELD_MODEL, view.base().asString());
        var detail = requireNonNull(view.detail());
        assertEquals(plant, detail.instance());
        return detail;
    }

    /** 不先四舍五入；并首总是与最高一项比较，双强按元素顺序分芯。 */
    @ParameterizedTest
    @CsvSource({
            "0 70 30 0 0 0,color_water,color_water,color_fire",
            "0 47 53 0 0 0,split,half_water,half_fire",
            "0 46.999999999999999999 53.000000000000000001 0 0 0,color_fire,color_fire,color_water",
            "38 33 29 0 0 0,split,half_wind,half_water",
            "2 3 1 2 0 0,color_water,color_wind,color_earth",
            "0 90 10 0 0 0,color_water,color_water,color_fire",
            "0 90.000000000000000001 9.999999999999999999 0 0 0,color_water,color_water,color_water",
            "1 1 0 0 1 0,balanced,mask_7,mask_0",
            "0 0 1 1 0 1,balanced,mask_0,mask_7",
            "1 0 1 0 0 1,balanced,mask_2,mask_5",
            "1 1 1 1 1 1,balanced,mask_7,mask_7"
    })
    void exactSelection(String stored, String main, String left, String right) {
        var parts = detail(3, 7, stored);
        assertEquals("crops/element/37/c_" + main, parts.form().value());
        assertEquals("crops/element/37/l_" + left, requireNonNull(parts.extraA()).value());
        assertEquals("crops/element/37/r_" + right, requireNonNull(parts.extraB()).value());
    }

    @Test
    void samePlantReplacesItsWholeAppearanceWithoutChangingTheBase() {
        String water = "0 7 3 0 0 0";
        String split = "0 1 1 0 0 0";
        String empty = "0 0 0 0 0 0";
        for (int stage = 0; stage < 8; stage++) {
            var first = detail(0, stage, water);
            var evolved = detail(1, stage, water);
            assertEquals(stage < 4, first.equals(evolved));
            assertEquals(stage < 7, evolved.equals(detail(3, stage, water)));
            assertEquals(stage < 5, first.equals(detail(0, stage, empty)));
            assertEquals(stage < 6, evolved.extraA() == null);
            assertEquals(stage < 5, detail(1, stage, split).extraB() == null);
            assertNull(detail(3, stage, empty).extraA());
            assertNull(detail(3, stage, empty).extraB());
        }
        assertEquals(detail(3, 7, water), detail(3, 7, "0 0.07 0.03 0 0 0"));
        assertNull(detail(0, 7, "1 1 0 0 1 0").extraB());
        assertNull(detail(0, 7, "0 0 1 1 0 1").extraA());
        assertEquals("crops/element/16/r_soft", requireNonNull(detail(2, 6, "1 1 1 0 0 0").extraB()).value());
        assertNotEquals(detail(2, 7, split), detail(3, 7, split));
        assertThrows(IllegalArgumentException.class, () -> detail(4, 1, water));
        assertThrows(IllegalArgumentException.class, () -> detail(1, 8, water));
        assertThrows(IllegalArgumentException.class, () -> detail(1, 1, "0 0 0 0 0"));
        assertThrows(IllegalArgumentException.class, () -> detail(1, 0, "0 0 0 -1 0 0"));
    }

    /** 用同批构建实际写出的两张表核对位置和高度，漏件或序号错位都会选到不同的部件。 */
    @Test
    void eachPartHasOneSharedStaticModel() throws IOException {
        var json = JsonMapper.shared();
        try (var source = getClass().getResourceAsStream("/" + ViewCatalog.FILE);
             var table = getClass().getResourceAsStream("/" + FoliaGridModel.FILE)) {
            var catalog = json.readValue(requireNonNull(source), ViewCatalog.class);
            var rows = json.readValue(requireNonNull(table), FoliaGridModel[].class);
            var pending = ElementSeedAppearance.parts().stream().collect(Collectors.toMap(
                    part -> part.key().asString(), ElementSeedAppearance.Part::role));
            assertEquals(catalog.models().size(), rows.length);
            for (int i = 0; i < rows.length; i++) {
                var row = rows[i];
                var entry = catalog.models().get(i);
                assertEquals(row.role(), entry.role());
                if (row.role() != Role.NORMAL) {
                    assertEquals(pending.remove(entry.asset()), row.role());
                    assertEquals(new ViewCatalog.Key(row.model(), -1, true, 0, 0), entry.key());
                    assertEquals(15f / 16, row.lift());
                    assertEquals(row.lift(), entry.lift());
                }
            }
            assertTrue(pending.isEmpty(), pending::toString);
        }
    }
}
