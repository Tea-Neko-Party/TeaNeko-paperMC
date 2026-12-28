package org.zexnocs.teaneko.mc.core.npc;

import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaEntityRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord.Anchor;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcStatus;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcStatus.State;
import org.zexnocs.teaneko.mc.core.npc.movement.FoliaNpcMovement;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;
import org.zexnocs.teaneko.mc.core.render.api.FoliaNpcBody;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 一代真实人形的移动、投影与窗口租期。实体操作只在所有者执行域中进行，
 * 调度回执、存档发布和退休信号通过本体锁仲裁，不持有世界或实体活对象。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class FoliaNpcActor implements AutoCloseable {
    static final NamespacedKey MARKER = new NamespacedKey("teaneko", "npc_body");
    final FoliaNpcBody body;
    final FoliaEntityRef ref;
    private final String marker;
    private final FoliaExecutionService execution;
    private final FoliaRenderService render;
    private final FoliaNpcOwners owners;
    private final FoliaNpcMovement movement;
    private final Logger logger;
    private final Set<FoliaMenuSession> windows = new HashSet<>();
    private FoliaNpcRecord record;
    private FoliaNpcCatalog.Role role;
    private Anchor position;
    private State state = State.STARTING;
    private @Nullable UUID following;
    private @Nullable CompletableFuture<?> scheduled;
    private long sequence;
    private boolean walking;
    private boolean frozen;
    private boolean reset = true;
    private boolean closed;

    FoliaNpcActor(FoliaNpcBody body, FoliaEntityRef ref, String marker, FoliaNpcRecord record,
                  FoliaNpcCatalog.Role role, FoliaExecutionService execution, FoliaRenderService render,
                  FoliaNpcOwners owners, Logger logger) {
        this.body = body;
        this.ref = ref;
        this.marker = marker;
        this.record = record;
        this.role = role;
        this.execution = execution;
        this.render = render;
        this.owners = owners;
        this.logger = logger;
        this.movement = new FoliaNpcMovement(execution);
        this.position = record.anchor();
    }

    /** UUID、运行轮次、实例和本体代次共同确定本次认领，名字和皮肤不参与。 */
    boolean owns(Entity entity) {
        return entity instanceof Mannequin && body.entityUuid().equals(entity.getUniqueId())
                && marker.equals(entity.getPersistentDataContainer().get(MARKER, PersistentDataType.STRING));
    }

    synchronized FoliaNpcStatus status() {
        return new FoliaNpcStatus(record, closed ? null : position, closed ? State.STOPPING : state);
    }

    /** 仅在存档提交或新目录完整发布后换用新参数，已有简介随其原修订退场。 */
    synchronized void apply(FoliaNpcRecord next, FoliaNpcCatalog.Role definition) {
        if (closed) {
            return;
        }
        closeWindows();
        // 仅换目录时保留同一修订的停留占用，不能在数据库仍未裁定时恢复跟随。
        if (record != next) {
            frozen = false;
        }
        record = next;
        role = definition;
        var owner = record.mode() == FoliaNpcRecord.Mode.FOLLOW ? record.owner() : null;
        if (!Objects.equals(following, owner)) {
            owners.change(following, owner);
            following = owner;
        }
        reset = true;
        schedule(1);
    }

    /** 同时只容许一个步进。静止角色没有周期任务，失联时降低探测频率。 */
    private void schedule(int delay) {
        if (closed || scheduled != null) {
            return;
        }
        var stage = execution.supplyForEntity(ref, delay, entity -> {
            synchronized (this) {
                if (closed || !owns(entity)) {
                    throw new CancellationException("NPC 本体已经失效。");
                }
                var mannequin = (Mannequin) entity;
                try {
                    step(mannequin);
                } catch (RuntimeException failure) {
                    movement.stop(mannequin);
                    state = State.BLOCKED;
                    walking = false;
                    show(false);
                    throw failure;
                }
                return null;
            }
        });
        scheduled = stage.toCompletableFuture();
        stage.whenComplete((ignored, failure) -> {
            synchronized (this) {
                scheduled = null;
                if (closed) {
                    return;
                }
                if (failure != null) {
                    if (!(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        logger.log(Level.WARNING, "NPC 步进失败，已停止调度：" + record.name(),
                                TaskFuture.unwrapException(failure));
                    }
                    return;
                }
                if (reset || following != null && !frozen) {
                    schedule(!reset && state == State.AWAY ? 5 : 1);
                }
            }
        });
    }

    /** 实际位移决定行走姿势，主人失联和停止确认优先刹车。 */
    private void step(Mannequin entity) {
        boolean changed = reset;
        if (reset) {
            movement.stop(entity);
            entity.customName(Component.text(role.displayName()));
            entity.setProfile(role.handler().profile());
            reset = false;
        }
        var previous = position;
        boolean wasWalking = walking;
        if (following == null || frozen) {
            state = State.STAY;
            walking = false;
        } else {
            var result = movement.tick(entity, owners.target(following));
            walking = result.walking();
            state = switch (result.status()) {
                case STAY -> State.STAY;
                case NEAR -> State.NEAR;
                case FOLLOWING -> walking ? State.WALK : State.WAIT;
                case PLANNING -> State.WAIT;
                case NO_OWNER, OTHER_WORLD, TOO_FAR -> State.AWAY;
                case UNSAFE, BLOCKED, STUCK -> State.BLOCKED;
            };
        }
        position = Anchor.capture(entity.getLocation());
        if (changed || wasWalking != walking || !previous.equals(position)) {
            show(false);
        }
    }

    /** 停步点取自实体实际坐标，存档失败后由原修订恢复移动。 */
    CompletionStage<Anchor> freeze(FoliaNpcRecord expected) {
        return execution.supplyForEntity(ref, 1, entity -> {
            synchronized (this) {
                if (closed || record != expected || !owns(entity)) {
                    throw new FoliaNpcFailure("npc.stale");
                }
                var mannequin = (Mannequin) entity;
                movement.stop(mannequin);
                var feet = mannequin.getLocation();
                if (!FoliaNpcMovement.safeAnchor(feet, mannequin)) {
                    throw new FoliaNpcFailure("npc.unsafe");
                }
                frozen = true;
                state = State.STAY;
                walking = false;
                position = Anchor.capture(feet);
                show(false);
                return position;
            }
        });
    }

    synchronized void resume(FoliaNpcRecord expected) {
        if (!closed && record == expected && frozen) {
            frozen = false;
            schedule(1);
        }
    }

    /** 只在同一代实体和同一目录上构造简介、发出一次招呼。 */
    synchronized boolean available(FoliaNpcRecord expected, FoliaNpcCatalog.Role definition) {
        return !closed && !reset && record == expected && role == definition;
    }

    /** 原生手臂和可选模型使用同一次动作，结束时不重执交互。 */
    synchronized void greet(Mannequin entity, FoliaNpcRecord expected, FoliaNpcCatalog.Role definition) {
        if (!available(expected, definition) || !owns(entity)) {
            throw new CancellationException("NPC 招呼对象已经改变。");
        }
        entity.swingMainHand();
        position = Anchor.capture(entity.getLocation());
        show(true);
    }

    private void show(boolean greet) {
        render.showNpc(body, record.revision(), ++sequence,
                record.look() == FoliaNpcRecord.Look.MODEL ? role.model() : null, position.x(), position.y(),
                position.z(), position.yaw(), walking, greet);
    }

    /** 开窗期间发生退役或修订变化时，仅撤回本次已打开的窗口。 */
    synchronized void keep(FoliaNpcRecord expected, FoliaNpcCatalog.Role definition, FoliaMenuSession session) {
        if (!available(expected, definition)) {
            session.close();
            return;
        }
        windows.add(session);
        session.closed().whenComplete((ignored, failure) -> {
            synchronized (this) {
                windows.remove(session);
            }
        });
    }

    private void closeWindows() {
        for (var window : List.copyOf(windows)) {
            window.close();
        }
        windows.clear();
    }

    /** 先封住本代动作与投影，原生实体的移除确认由认领方单独处理。 */
    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (scheduled != null) {
            scheduled.cancel(false);
        }
        if (following != null) {
            owners.change(following, null);
        }
        movement.close();
        closeWindows();
        render.removeNpc(body);
    }
}
