package org.zexnocs.teaneko.app.sender.api;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import tools.jackson.databind.ObjectMapper;

import java.lang.ref.WeakReference;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/**
 * 将一次投递的外部标识交给发送事件。上下文保留两个标识和本轮写入的弱引用，
 * 传输通道获得绑定本轮标识的请求视图，切换线程后仍可延迟序列化。
 *
 * @param requestId 请求创建时的本地标识
 * @param echo 当前尝试要求平台原样返回的标识
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record SendAttempt(String requestId, String echo) {
    private static final TaskScope<@Nullable Binding> ACTIVE = new TaskScope<>();

    /** @return 当前发送事件及其托管回调的执行范围 */
    public ScopedValue.Carrier bind() {
        return ACTIVE.where(new Binding(requestId, echo, null));
    }

    /**
     * 将事件通知和实际写入合并为一次投递。通知阶段持有本轮交接对象，外部回调不延长其生命期。
     *
     * @param notify 发布发送事件并检查是否已取消
     * @return 事件和本轮写入都成功后才完成的结果
     */
    public TaskFuture<Void> dispatch(Supplier<? extends TaskFuture<?>> notify) {
        var delivery = new Delivery();
        var binding = new Binding(requestId, echo, new WeakReference<>(delivery));
        try {
            var notification = ACTIVE.where(binding).call(notify::get);
            return notification.thenComposeOwned(delivery.work, ignored -> delivery.write);
        } catch (RuntimeException | Error failure) {
            delivery.work.close();
            throw failure;
        }
    }

    /**
     * 发送事件在通知末尾交接写入。直接发布、没有托管结果的事件保持同步调用。
     *
     * @param request 经过监听器处理的请求
     * @throws CancellationException 本次投递已经结束
     */
    public static void deliver(ISendData<?> request) {
        var data = payload(request);
        var binding = ACTIVE.orElse(null);
        if (binding == null || binding.delivery == null) {
            data.getClient().send(data);
            return;
        }
        var delivery = binding.delivery.get();
        if (delivery == null || delivery.work.isClosed()) {
            throw new CancellationException("本次平台投递已经结束。");
        }
        delivery.write = delivery.work.track(data.getClient().sendAsync(data));
    }

    /**
     * 自定义发送事件也应在把请求交给外部线程之前取得此视图。
     *
     * @param request 监听器处理过的请求
     * @param <R> 响应元素类型
     * @return 本次投递的视图，直接发布且未登记回执的事件沿用原请求
     * @throws IllegalStateException 监听器替换了请求的关联标识
     */
    public static <R> ISendData<R> payload(ISendData<R> request) {
        var binding = ACTIVE.orElse(null);
        if (binding == null) {
            return request;
        }
        if (!binding.requestId.equals(request.getEcho())) {
            throw new IllegalStateException("发送事件更改了已登记的请求标识。");
        }
        return new Payload<>(request, binding.echo);
    }

    /**
     * 延迟序列化仅需协议标识，不允许外部线程通过任务快照持有整轮工作。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Binding(String requestId, String echo, @Nullable WeakReference<Delivery> delivery) {}

    /**
     * 仅由当前通知交接写入句柄。自定义事件自行同步投递时无需额外等待。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Delivery {
        private final StageScope work = new StageScope();
        private volatile CompletionStage<Void> write = CompletableFuture.completedStage(null);
    }

    /**
     * 固定本轮协议标识，其余字段和序列化规则仍由原请求提供。
     *
     * @param request 平台请求
     * @param echo 本轮投递的标识
     * @param <R> 响应元素类型
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Payload<R>(ISendData<R> request, String echo) implements ISendData<R> {
        @Override
        public String getEcho() {
            return echo;
        }

        @Override
        public String toSendString(String wireEcho) {
            return request.toSendString(wireEcho);
        }

        @Override
        public @Nullable Class<R> getResponseType() {
            return request.getResponseType();
        }

        @Override
        public ISendTransport<ISendData<?>> getClient() {
            return request.getClient();
        }

        @Override
        public @Nullable ObjectMapper getObjectMapper() {
            return request.getObjectMapper();
        }
    }
}
