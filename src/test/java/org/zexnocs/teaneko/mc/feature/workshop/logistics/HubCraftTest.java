package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubCraft.Plan;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubCraft.Problem;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Membership;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser.RECIPE_PERMISSION;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.COMMITTED;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.REJECTED;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.HUB;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.WorkshopFixture.await;

/**
 * 从空中枢登记一份两料三产的做法，通过预览和原号确认核对各仓实存与失效条件。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
class HubCraftTest {
    private final WorkshopFixture f = new WorkshopFixture();
    private final HubRecipes recipes = mock(HubRecipes.class);
    private final HubCraft craft = new HubCraft(f, f.access, recipes, f.execution);
    private final MachineRef hub = f.place(HUB, 0, 0);
    private final UUID id = UUID.randomUUID();
    private final StackSample powder = StackSample.of(f.stack(5, 1));
    private final StackSample meal = StackSample.of(f.stack(6, 1));
    private final StackSample fertilizer = StackSample.of(f.stack(7, 1));
    private final HubPatterns.Pattern pattern = new HubPatterns.Pattern(
            "teaneko:nitrophosphate", 1, List.of(powder, meal), fertilizer, 3);
    private MachineRef left;
    private MachineRef right;
    private MachineRef target;

    @BeforeEach
    void registerBeforeStocking() throws Exception {
        when(f.player.hasPermission(RECIPE_PERMISSION)).thenReturn(true);
        when(recipes.choices()).thenReturn(List.of(pattern));
        when(recipes.permits(pattern, pattern.inputs())).thenReturn(true);
        var receipt = await(craft.register(hub, f.actor, id, f.revision(hub), f.loadEpoch(hub), pattern));
        assertEquals(new Transfer(id, 1, COMMITTED), receipt);
        left = member(-2, new SiloStock(powder, 1, null));
        right = member(16, new SiloStock(meal, 1, null));
        target = member(1, SiloStock.EMPTY);
    }

    @AfterEach
    void close() {
        f.close();
    }

    private MachineRef member(int x, SiloStock stock) {
        var silo = f.place(SILO, x, 0);
        f.route(silo, new Membership(hub.instanceId(), UUID.randomUUID()));
        f.data.get(silo).put(SiloStock.KEY, stock);
        return silo;
    }

    private HubCraft.Quote preview(MachineRef silo) {
        var routes = new NetworkRoutes(f, hub);
        var view = craft.view(hub, routes);
        return craft.preview(view, id, new SiloAccess.Access(hub, silo, routes.membership(silo)));
    }

    private Plan plan(MachineRef silo) {
        var quote = preview(silo);
        assertNull(quote.problem());
        assertNotNull(quote.plan());
        return quote.plan();
    }

    @Test
    void missingFertilizerLeadsToTwoIndependentConfirmationsWithoutSwitchingGateOrDoubleSpending() throws Exception {
        var gate = StackSample.of(f.stack(8, 1));
        var rack = StackSample.of(f.stack(10, 1));
        var selected = new HubPatterns.Pattern("teaneko:crop_rack", 1, List.of(gate, fertilizer), rack, 1);
        var rackId = UUID.randomUUID();
        when(recipes.permits(selected, selected.inputs())).thenReturn(true);
        when(recipes.choices()).thenReturn(List.of(selected, pattern));
        assertEquals(COMMITTED, await(craft.register(hub, f.actor, rackId,
                f.revision(hub), f.loadEpoch(hub), selected)).status());
        var otherGate = member(-4, new SiloStock(StackSample.of(f.stack(9, 1)), 1, null));
        var gates = member(-3, new SiloStock(gate, 1, null));
        var result = member(3, SiloStock.EMPTY);
        var routes = new NetworkRoutes(f, hub);
        var view = craft.view(hub, routes);
        var destination = new SiloAccess.Access(hub, result, routes.membership(result));
        assertEquals(Problem.MISSING_INPUT, craft.preview(view, rackId, destination).problem());
        var sources = view.sourcesFor(rackId, new StackSample(1, "BwA=", 64));
        assertEquals(List.of(id), sources);
        assertEquals(1, f.settings.stock(left).amount());
        assertEquals(SiloStock.EMPTY, f.settings.stock(target));

        var first = craft.preview(view, sources.getFirst(),
                new SiloAccess.Access(hub, target, routes.membership(target))).plan();
        assertNotNull(first);
        var made = await(craft.craft(f.actor, first));
        assertEquals(new Transfer(first.opId(), 3, COMMITTED), made);
        assertEquals(made, await(craft.craft(f.actor, first)));
        var next = craft.view(hub, new NetworkRoutes(f, hub));
        var second = craft.preview(next, rackId, destination).plan();
        assertNotNull(second);
        assertEquals(new SiloStock(fertilizer, 3, null), f.settings.stock(target));
        assertEquals(SiloStock.EMPTY, f.settings.stock(result));
        var built = await(craft.craft(f.actor, second));
        assertEquals(new Transfer(second.opId(), 1, COMMITTED), built);
        assertEquals(built, await(craft.craft(f.actor, second)));
        assertEquals(0, f.settings.stock(left).amount() + f.settings.stock(right).amount()
                + f.settings.stock(gates).amount());
        assertEquals(1, f.settings.stock(otherGate).amount());
        assertEquals(new SiloStock(fertilizer, 2, null), f.settings.stock(target));
        assertEquals(new SiloStock(rack, 1, null), f.settings.stock(result));
    }

    @Test
    void sourcesFollowTheCurrentBookAndRequireAnExactInputAndAnEligibleDirectOutput() throws Exception {
        // 同品进出用来检验自指排除；旧登记中还混有不能还原的品样和同载体异品。
        var original = new HubPatterns.Pattern("test:original", 1, List.of(fertilizer), fertilizer, 1);
        var other = new HubPatterns.Pattern("test:other", 1, List.of(powder), fertilizer, 1);
        var named = new HubPatterns.Pattern("test:named", 1, List.of(meal), f.renamed, 1);
        var retired = new HubPatterns.Pattern("test:old", 1, List.of(meal), new StackSample(1, "!", 64), 1);
        var originId = UUID.randomUUID();
        var otherId = UUID.randomUUID();
        var book = new LinkedHashMap<UUID, HubPatterns.Pattern>();
        book.put(otherId, other);
        book.put(originId, original);
        book.put(UUID.randomUUID(), named);
        book.put(UUID.randomUUID(), retired);
        book.put(id, pattern);
        f.data.get(hub).put(LogisticsRecords.PATTERNS, new HubPatterns(book));
        when(recipes.permits(original, original.inputs())).thenReturn(true);
        when(recipes.permits(other, other.inputs())).thenReturn(true);
        when(recipes.permits(named, named.inputs())).thenReturn(true);
        var view = craft.view(hub, new NetworkRoutes(f, hub));
        assertEquals(List.of(otherId, id), view.sourcesFor(originId, fertilizer));
        assertTrue(view.sourcesFor(originId, f.renamed).isEmpty());
        assertTrue(view.sourcesFor(UUID.randomUUID(), fertilizer).isEmpty());

        assertEquals(COMMITTED, await(craft.revoke(hub, f.actor, UUID.randomUUID(),
                view.revision(), view.epoch(), id)).status());
        assertEquals(List.of(otherId), craft.view(hub, new NetworkRoutes(f, hub)).sourcesFor(originId, fertilizer));
        when(recipes.permits(other, other.inputs())).thenReturn(false);
        assertTrue(craft.view(hub, new NetworkRoutes(f, hub)).sourcesFor(originId, fertilizer).isEmpty());
        when(recipes.permits(other, other.inputs())).thenReturn(true);
        when(recipes.permits(original, original.inputs())).thenReturn(false);
        assertTrue(craft.view(hub, new NetworkRoutes(f, hub)).sourcesFor(originId, fertilizer).isEmpty());
    }

    @Test
    void usesFirstStockedSiloInPositionOrderAndNeverSwitchesAfterPreview() throws Exception {
        var first = member(-3, new SiloStock(powder, 1, null));
        var earlier = member(-4, new SiloStock(powder, 8, null));
        f.offline.add(earlier);
        f.room = 0;
        var plan = plan(target);
        assertEquals(List.of(first, right), plan.debits().stream().map(d -> d.source().access().silo()).toList());
        f.offline.remove(earlier);
        assertEquals(new Transfer(plan.opId(), 3, COMMITTED), await(craft.craft(f.actor, plan)));
        assertEquals(8, f.settings.stock(earlier).amount());
        assertEquals(1, f.settings.stock(left).amount());
        assertEquals(new SiloStock(powder, 0, null), f.settings.stock(first));
        assertEquals(new SiloStock(meal, 0, null), f.settings.stock(right));
        assertEquals(new SiloStock(fertilizer, 3, null), f.settings.stock(target));
        assertEquals(0, f.carried);
        assertEquals(Problem.MISSING_INPUT, preview(target).problem());
    }

    @Test
    void emptyTypedTargetKeepsItsSampleAndRotationCursor() throws Exception {
        // 夹具按首字节还原物品，旧仓的编码和新配方不同，完整组件仍可合堆。
        var old = new StackSample(1, "BwA=", 64);
        var cursor = new NetworkRoutes.Cursor(left.position(), UUID.randomUUID());
        f.data.get(target).put(SiloStock.KEY, new SiloStock(old, 0, cursor));
        assertEquals(3, await(craft.craft(f.actor, plan(target))).amount());
        assertEquals(new SiloStock(old, 3, cursor), f.settings.stock(target));
    }

    @Test
    void refusesTwoFreePlacesAndNeverDivertsToAnotherAvailableSilo() throws Exception {
        var spare = member(3, SiloStock.EMPTY);
        var typed = member(4, new SiloStock(f.ear, 0, null));
        assertEquals(Problem.WRONG_TARGET, preview(typed).problem());
        var plan = plan(target);
        var almostFull = new SiloStock(fertilizer, 4094, null);
        f.data.get(target).put(SiloStock.KEY, almostFull);
        f.revisions.merge(target, 1L, Long::sum);
        var quote = preview(target);
        assertEquals(Problem.NO_ROOM, quote.problem());
        assertNull(quote.plan());
        assertRejected(plan);
        assertEquals(almostFull, f.settings.stock(target));
        assertEquals(SiloStock.EMPTY, f.settings.stock(spare));
    }

    @Test
    void staleSourceOnTheTargetListCannotGenerateANewConfirmation() throws Exception {
        var other = member(3, SiloStock.EMPTY);
        var routes = new NetworkRoutes(f, hub);
        var view = craft.view(hub, routes);
        var access = new SiloAccess.Access(hub, other, routes.membership(other));
        var plan = plan(target);
        assertEquals(COMMITTED, await(craft.craft(f.actor, plan)).status());
        var stale = craft.preview(view, id, access);
        assertEquals(Problem.CHANGED, stale.problem());
        assertNull(stale.plan());
    }

    @Test
    void competingPreviewsConsumeTheLastPairOnlyOnceAndReplayOnlyTheOriginalTarget() throws Exception {
        var spare = member(3, SiloStock.EMPTY);
        var first = plan(target);
        var second = plan(spare);
        assertNotEquals(first.opId(), second.opId());
        var receipt = await(craft.craft(f.actor, first));
        assertEquals(new Transfer(first.opId(), 3, COMMITTED), receipt);
        assertEquals(new Transfer(second.opId(), 0, REJECTED), await(craft.craft(f.actor, second)));
        var redirected = new Plan(first.opId(), first.hub(), first.revision(), first.epoch(), first.patternId(),
                first.pattern(), first.debits(), second.target());
        var conflict = assertThrows(ExecutionException.class, () -> await(craft.craft(f.actor, redirected)));
        assertInstanceOf(IllegalStateException.class, conflict.getCause());
        assertEquals(receipt, await(craft.craft(f.actor, first)));
        assertEquals(0, f.settings.stock(left).amount() + f.settings.stock(right).amount());
        assertEquals(3, f.settings.stock(target).amount());
        assertEquals(SiloStock.EMPTY, f.settings.stock(spare));
    }

    @Test
    void rejoiningAndReplacingTheDestinationCannotRenewOldPlans() throws Exception {
        var original = plan(target);
        f.route(target, Membership.NONE);
        f.route(target, new Membership(hub.instanceId(), UUID.randomUUID()));
        assertRejected(original);
        var renewed = plan(target);
        f.data.remove(target);
        f.revisions.remove(target);
        var replacement = member(target.position().x(), SiloStock.EMPTY);
        assertRejected(renewed);
        assertEquals(SiloStock.EMPTY, f.settings.stock(replacement));
    }

    @Test
    void reroutingKeepsThePatternButRevokingAndRegisteringAgainNeedsAFreshPlan() throws Exception {
        var before = plan(target);
        var membership = new NetworkRoutes(f, hub).membership(target);
        var choice = new NetworkRoutes.Selection(target.instanceId(), membership.ticket());
        f.route(hub, new NetworkRoutes.Hub(true, choice, Map.of()));
        assertRejected(before);
        var routed = plan(target);
        assertEquals(1, await(craft.revoke(hub, f.actor, UUID.randomUUID(),
                f.revision(hub), f.loadEpoch(hub), id)).amount());
        var next = UUID.randomUUID();
        assertEquals(1, await(craft.register(hub, f.actor, next, f.revision(hub), f.loadEpoch(hub), pattern)).amount());
        assertEquals(Map.of(next, pattern), craft.view(hub, new NetworkRoutes(f, hub)).book().entries());
        assertRejected(routed);
        assertEquals(SiloStock.EMPTY, f.settings.stock(target));
    }

    @Test
    void registeringTheSameGateWithAnotherEncodingDoesNotHideOtherGateChoices() throws Exception {
        var rack = StackSample.of(f.stack(10, 1));
        var oak = StackSample.of(f.stack(8, 1));
        var birch = StackSample.of(f.stack(9, 1));
        var original = new HubPatterns.Pattern("teaneko:crop_rack", 1, List.of(oak, fertilizer), rack, 1);
        var sameGate = new HubPatterns.Pattern(original.recipeId(), 1,
                List.of(new StackSample(1, "CAA=", 64), fertilizer), rack, 1);
        var alternative = new HubPatterns.Pattern(original.recipeId(), 1, List.of(birch, fertilizer), rack, 1);
        when(recipes.choices()).thenReturn(List.of(pattern, original, alternative));
        when(recipes.permits(original, original.inputs())).thenReturn(true);
        when(recipes.permits(alternative, alternative.inputs())).thenReturn(true);
        var oakId = UUID.randomUUID();
        assertEquals(1, await(craft.register(hub, f.actor, oakId,
                f.revision(hub), f.loadEpoch(hub), original)).amount());

        when(recipes.choices()).thenReturn(List.of(pattern, sameGate, alternative));
        when(recipes.permits(sameGate, sameGate.inputs())).thenReturn(true);
        when(recipes.permits(original, sameGate.inputs())).thenReturn(true);
        when(recipes.permits(sameGate, original.inputs())).thenReturn(true);
        var revision = f.revision(hub);
        var duplicate = await(craft.register(hub, f.actor, UUID.randomUUID(), revision, f.loadEpoch(hub), sameGate));
        assertEquals(REJECTED, duplicate.status());
        assertEquals(revision, f.revision(hub));
        var birchId = UUID.randomUUID();
        assertEquals(1, await(craft.register(hub, f.actor, birchId, revision, f.loadEpoch(hub), alternative)).amount());
        assertEquals(Map.of(id, pattern, oakId, original, birchId, alternative),
                craft.view(hub, new NetworkRoutes(f, hub)).book().entries());
    }

    @Test
    void withdrawnRecipeCannotConsumeStockAndItsInvalidRegistrationCanStillBeRemoved() throws Exception {
        var plan = plan(target);
        when(recipes.choices()).thenReturn(List.of());
        when(recipes.permits(pattern, pattern.inputs())).thenReturn(false);
        assertRejected(plan);
        assertEquals(SiloStock.EMPTY, f.settings.stock(target));
        var view = craft.view(hub, new NetworkRoutes(f, hub));
        assertTrue(view.invalid().contains(id));
        assertEquals(Problem.INVALID_PATTERN, preview(target).problem());
        assertEquals(1, await(craft.revoke(hub, f.actor, UUID.randomUUID(),
                view.revision(), view.epoch(), id)).amount());
        assertTrue(craft.view(hub, new NetworkRoutes(f, hub)).book().entries().isEmpty());
    }

    @Test
    void losingRecipePermissionWhileQueuedPreventsAnyDebit() throws Exception {
        var plan = plan(target);
        f.beforeSubmit = () -> when(f.player.hasPermission(RECIPE_PERMISSION)).thenReturn(false);
        assertRejected(plan);
        assertEquals(SiloStock.EMPTY, f.settings.stock(target));
    }

    @Test
    void losingBrowsePermissionAfterTrialRejectsAllThreeKindsOfWrites() throws Exception {
        var solo = f.place(HUB, 2, 2);
        var plan = plan(target);
        Runnable revoke = () -> when(f.player.hasPermission(RECIPE_PERMISSION)).thenReturn(false);
        f.beforeCommit = revoke;
        var registration = await(craft.register(solo, f.actor, UUID.randomUUID(),
                f.revision(solo), f.loadEpoch(solo), pattern));
        assertEquals(REJECTED, registration.status());
        assertTrue(f.read(solo, LogisticsRecords.PATTERNS, HubPatterns.class, HubPatterns.EMPTY).entries().isEmpty());

        when(f.player.hasPermission(RECIPE_PERMISSION)).thenReturn(true);
        f.beforeCommit = revoke;
        var removal = await(craft.revoke(hub, f.actor, UUID.randomUUID(), f.revision(hub), f.loadEpoch(hub), id));
        assertEquals(REJECTED, removal.status());
        assertEquals(Map.of(id, pattern), f.read(hub, LogisticsRecords.PATTERNS,
                HubPatterns.class, HubPatterns.EMPTY).entries());

        when(f.player.hasPermission(RECIPE_PERMISSION)).thenReturn(true);
        f.beforeCommit = revoke;
        assertRejected(plan);
        when(f.player.hasPermission(RECIPE_PERMISSION)).thenReturn(true);
        assertRejected(plan);
        assertEquals(SiloStock.EMPTY, f.settings.stock(target));
    }

    @Test
    void reloadingTheHubInvalidatesRegistrationAndRevocationButNotOriginalReceipts() throws Exception {
        var solo = f.place(HUB, 2, 2);
        var view = craft.view(solo, new NetworkRoutes(f, solo));
        f.epochs.put(solo, view.epoch() + 1);
        var stale = await(craft.register(solo, f.actor, UUID.randomUUID(), view.revision(), view.epoch(), pattern));
        assertEquals(REJECTED, stale.status());
        var registration = UUID.randomUUID();
        var receipt = await(craft.register(solo, f.actor, registration, view.revision(), f.loadEpoch(solo), pattern));
        assertEquals(COMMITTED, receipt.status());

        var registered = craft.view(solo, new NetworkRoutes(f, solo));
        f.epochs.put(solo, registered.epoch() + 1);
        assertEquals(receipt, await(craft.register(solo, f.actor, registration, view.revision(),
                f.loadEpoch(solo), pattern)));
        var removal = await(craft.revoke(solo, f.actor, UUID.randomUUID(), registered.revision(),
                registered.epoch(), registration));
        assertEquals(REJECTED, removal.status());
        assertEquals(registered.book(), craft.view(solo, new NetworkRoutes(f, solo)).book());
    }

    @Test
    void sameTicketAndStockCannotBridgeAnUnloadButUnrelatedWarehousesNeverBlockThePlan() throws Exception {
        var other = member(4, new SiloStock(powder, 5, null));
        var original = plan(target);
        var previous = original;
        for (var participant : List.of(hub, left, target)) {
            var routes = new NetworkRoutes(f, hub);
            var view = craft.view(hub, routes);
            f.epochs.merge(participant, 1L, Long::sum);
            assertEquals(Problem.CHANGED, craft.preview(view, id, previous.target().access()).problem());
            assertRejected(previous);
            previous = plan(target);
        }
        f.beforeCommit = () -> f.epochs.merge(other, 1L, Long::sum);
        var receipt = await(craft.craft(f.actor, previous));
        assertEquals(new Transfer(previous.opId(), 3, COMMITTED), receipt);
        when(f.player.hasPermission(RECIPE_PERMISSION)).thenReturn(false);
        var recovered = new Plan(previous.opId(), hub, original.revision(), original.epoch(), id, pattern,
                original.debits(), original.target());
        assertEquals(receipt, await(craft.craft(f.actor, recovered)));
        assertEquals(3, f.settings.stock(target).amount());
        assertEquals(5, f.settings.stock(other).amount());
    }

    @Test
    void aHubWithoutLinksStillNeedsCurrentDismantlingConsentForAnInvalidPattern() throws Exception {
        var solo = f.place(HUB, 2, 2);
        assertTrue(f.settings.removable(solo));
        var registration = UUID.randomUUID();
        assertEquals(COMMITTED, await(craft.register(solo, f.actor, registration,
                f.revision(solo), f.loadEpoch(solo), pattern)).status());
        assertFalse(f.settings.removable(solo));
        when(recipes.permits(pattern, pattern.inputs())).thenReturn(false);
        assertTrue(craft.view(solo, new NetworkRoutes(f, solo)).invalid().contains(registration));
        assertFalse(f.settings.removable(solo));

        var request = new LogisticsSettings.Request(LogisticsSettings.Action.DISMANTLE, solo, null);
        var preview = f.settings.preview(new NetworkRoutes(f, solo), request);
        assertEquals(COMMITTED, await(f.settings.confirm(solo, f.actor, UUID.randomUUID(), preview)).status());
        assertTrue(f.settings.removable(solo));
        assertEquals(COMMITTED, await(craft.revoke(solo, f.actor, UUID.randomUUID(),
                f.revision(solo), f.loadEpoch(solo), registration)).status());
        assertTrue(f.settings.removable(solo));
        when(recipes.permits(pattern, pattern.inputs())).thenReturn(true);
        assertEquals(COMMITTED, await(craft.register(solo, f.actor, UUID.randomUUID(),
                f.revision(solo), f.loadEpoch(solo), pattern)).status());
        assertFalse(f.settings.removable(solo), "旧拆机许可不能注销后来登记的做法。");
        assertEquals(REJECTED, await(f.settings.confirm(solo, f.actor, UUID.randomUUID(), preview)).status());
    }

    @Test
    void unloadingOneSourceWhileQueuedCannotDrawFromAnotherWarehouse() throws Exception {
        var plan = plan(target);
        var reserve = member(5, new SiloStock(meal, 6, null));
        f.beforeSubmit = () -> f.offline.add(right);
        assertRejected(plan);
        assertEquals(6, f.settings.stock(reserve).amount());
        assertEquals(SiloStock.EMPTY, f.settings.stock(target));
    }

    private void assertRejected(Plan plan) throws Exception {
        assertEquals(new Transfer(plan.opId(), 0, REJECTED), await(craft.craft(f.actor, plan)));
        assertEquals(new SiloStock(powder, 1, null), f.settings.stock(left));
        assertEquals(new SiloStock(meal, 1, null), f.settings.stock(right));
    }
}
