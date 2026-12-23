package org.zexnocs.teaneko.core.api_response;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriBuilder;
import org.zexnocs.teaneko.core.actuator.task.context.TaskContext;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.api_response.api.APIRequestData;
import org.zexnocs.teaneko.core.api_response.api.APIRequestParam;
import org.zexnocs.teaneko.core.api_response.api.IAPIRequestData;
import org.zexnocs.teaneko.core.api_response.api.IAPIResponseData;
import org.zexnocs.teaneko.core.api_response.exception.APIRequestAnnotationNotFoundException;
import org.zexnocs.teaneko.core.api_response.exception.APIURLErrorException;
import org.zexnocs.teaneko.core.api_response.interfaces.IAPIResponseService;
import org.zexnocs.teaneko.core.cache.ConcurrentMapCacheContainer;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;
import org.zexnocs.teaneko.core.logger.ILogger;
import reactor.core.Disposables;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;
import reactor.netty.resources.LoopResources;
import reactor.util.retry.Retry;

import java.lang.reflect.Field;
import java.net.URI;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * 通过 WebClient 执行声明式 HTTP 请求。请求独立返回，较早请求的迟到结果不能覆盖较新缓存。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.8
 * @version MC-1.0.0
 */
@Service
public class APIResponseService implements IAPIResponseService, AutoCloseable {
    private final ConnectionProvider connections = ConnectionProvider.create("teaneko-http");
    private final LoopResources network = LoopResources.create("teaneko-http");
    private final Map<String, WebClient> webClientCache = new HashMap<>();
    private final Set<CompletableFuture<?>> pending = new HashSet<>();
    private long nextRequest;
    private boolean closed;

    /// 响应缓存，缓解重复请求问题
    private final ConcurrentMapCacheContainer<RequestKey, ResponseCache> responseCache;

    /// 用于执行 API 请求的 Scheduler
    private final Scheduler scheduler;
    private final ILogger logger;

    @Autowired
    public APIResponseService(Scheduler apiScheduler, ICacheService iCacheService, ILogger logger) {
        this.scheduler = apiScheduler;
        this.responseCache = ConcurrentMapCacheContainer.of(iCacheService);
        this.logger = logger;
    }

    /**
     * 提交一次 HTTP 请求。缓存命中时立即完成，空响应体以异常结束。
     *
     * @param requestData  请求数据对象，必须实现 {@link IAPIRequestData} 接口
     * @param responseType 响应数据类型，必须实现 {@link IAPIResponseData} 接口
     * @param disableCache 是否禁用缓存写入
     * @param skipCache    是否跳过已有缓存，直接发送请求
     * @param <REQ>        请求数据类型，必须实现 {@link IAPIRequestData} 接口
     * @param <RES>        响应数据类型，必须实现 {@link IAPIResponseData} 接口
     * @return 可组合的响应任务，取消后会撤回 HTTP 订阅
     * @throws IllegalArgumentException 单次等待期限非正，或重试次数、间隔为负
     * @throws IllegalStateException 服务已关闭
     * @throws APIRequestAnnotationNotFoundException 如果请求数据类缺少 APIRequestData 注解
     * @throws APIURLErrorException                  如果 APIRequestData 注解中的 URL 为空或格式错误
     */
    @Override
    public <REQ extends IAPIRequestData, RES extends IAPIResponseData> TaskFuture<RES> addTask(
            REQ requestData,
            Class<RES> responseType,
            boolean disableCache,
            boolean skipCache
    ) throws APIRequestAnnotationNotFoundException,
            APIURLErrorException {
        var apiRequestAnnotation = requestData.getClass().getAnnotation(APIRequestData.class);
        if (apiRequestAnnotation == null) {
            throw new APIRequestAnnotationNotFoundException(
                    "类 " + requestData.getClass().getName() + " 缺少 APIRequestData 注解");
        }
        var timeout = Duration.ofMillis(apiRequestAnnotation.timeoutInMillis());
        var retries = apiRequestAnnotation.retryCount();
        var retryDelay = Duration.ofMillis(apiRequestAnnotation.retryDelayInMillis());
        if (!timeout.isPositive() || retries < 0 || retryDelay.isNegative()) {
            throw new IllegalArgumentException("HTTP 单次超时必须大于零，重试次数和间隔不能为负。");
        }
        var url = _firstNotBlank(requestData.getBaseUrlOverride(), apiRequestAnnotation.baseUrl());
        var path = _firstNotBlank(requestData.getPathOverride(), apiRequestAnnotation.path());
        var method = _firstNotBlank(requestData.getMethodOverride(), apiRequestAnnotation.method());
        if (path == null) {
            path = "";
        }
        if (method == null) {
            method = "GET";
        }
        if (url == null || url.isBlank()) {
            throw new APIURLErrorException("APIRequestData 注解中的 URL 不能为空");
        }
        var params = _extractParams(requestData);
        boolean isPost = method.equalsIgnoreCase("POST");
        var headers = Map.copyOf(requestData.headers());
        var cacheKey = new RequestKey(url, path, isPost, requestData.getClass(), responseType,
                Map.copyOf(params), headers);
        WebClient client;
        long sequence;
        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("HTTP 响应服务已关闭。");
            }
            if (!skipCache) {
                var cached = responseCache.get(cacheKey);
                if (cached != null) {
                    return new TaskFuture<>(logger, "读取 HTTP 缓存",
                            CompletableFuture.completedFuture(responseType.cast(cached.responseData())));
                }
            }
            client = webClientCache.computeIfAbsent(url, key -> WebClient.builder()
                    .clientConnector(new ReactorClientHttpConnector(
                            HttpClient.create(connections).runOn(network).compress(true)))
                    .baseUrl(key)
                    .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .build());
            sequence = ++nextRequest;
        }

        var source = isPost
                ? _getMonoForPost(client, apiRequestAnnotation, requestData, params, responseType, path, headers)
                : _getMonoForGet(client, headers, params, responseType, path);
        var result = new CompletableFuture<RES>();
        var response = new TaskFuture<>(logger, "等待 HTTP 响应", result);
        synchronized (this) {
            if (closed) {
                throw new IllegalStateException("HTTP 响应服务已关闭。");
            }
            pending.add(result);
        }
        var subscription = Disposables.swap();
        result.whenComplete((ignored, failure) -> {
            synchronized (this) {
                pending.remove(result);
            }
            subscription.dispose();
        });
        try {
            var context = TaskContext.capture();
            // 每次尝试单独计时，重试耗尽仍交付最后一次真实失败，便于调用方辨别超时。
            var request = source.timeout(timeout, scheduler);
            if (retries > 0) {
                request = request.retryWhen(Retry.fixedDelay(retries, retryDelay)
                        .scheduler(scheduler)
                        .onRetryExhaustedThrow((policy, signal) -> signal.failure()));
            }
            var responseBody = request
                    .switchIfEmpty(Mono.error(() -> new IllegalStateException("HTTP 响应缺少所需的数据。")))
                    .subscribeOn(scheduler);
            // 取消可能早于订阅句柄返回。此时 update 会立即释放迟到的句柄。
            subscription.update(responseBody.subscribe(context.consumer(value -> {
                if (!disableCache) {
                    synchronized (this) {
                        if (closed || result.isDone()) {
                            return;
                        }
                        var cached = responseCache.get(cacheKey);
                        if (cached == null || cached.sequence() < sequence) {
                            responseCache.put(cacheKey, new ResponseCache(value, sequence));
                        }
                    }
                }
                response.complete(value);
            }), response::completeExceptionally));
        } catch (RuntimeException | Error failure) {
            result.cancel(false);
            throw failure;
        }
        return response;
    }

    /** 先撤回订阅，再非阻塞地释放本实例的连接与网络线程。计时和订阅调度器归容器所有。 */
    @Override
    public void close() {
        List<CompletableFuture<?>> remaining;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            remaining = List.copyOf(pending);
            webClientCache.clear();
            responseCache.manualClean();
        }
        for (var result : remaining) {
            result.cancel(false);
        }
        try {
            connections.dispose();
        } finally {
            network.dispose();
        }
    }

    /**
     * 获取 Mono 对象用于 GET 请求
     */
    private <RES extends IAPIResponseData> Mono<RES> _getMonoForGet(
            WebClient webClient,
            Map<String, String> headers, Map<String, Object> params,
            Class<RES> responseType, String path) {
        return webClient.get()
                .uri(uriBuilder -> _buildUri(uriBuilder, path, params))
                .headers(h -> headers.forEach(h::add))
                .retrieve()
                .bodyToMono(responseType);
    }

    /**
     * 获取 Mono 对象用于 POST 请求
     */
    private <RES extends IAPIResponseData> Mono<RES> _getMonoForPost(
            WebClient webClient, APIRequestData apiRequestAnnotation,
            IAPIRequestData requestData, Map<String, Object> params,
            Class<RES> responseType, String path, Map<String, String> headers) {
        if (apiRequestAnnotation.isJson()) {
            return webClient.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> headers.forEach(h::add))
                    .bodyValue(requestData)
                    .retrieve()
                    .bodyToMono(responseType);
        }
        return webClient.post()
                .uri(path)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .headers(h -> headers.forEach(h::add))
                .body(BodyInserters.fromFormData(_toMultiValueMap(params)))
                .retrieve()
                .bodyToMono(responseType);
    }

    /**
     * 从 IAPIRequestData 对象中提取参数
     * @param obj 请求数据对象
     * @return 参数映射
     */
    private static Map<String, Object> _extractParams(IAPIRequestData obj) {
        Map<String, Object> map = new LinkedHashMap<>();
        for(Field field: obj.getClass().getDeclaredFields()) {
            field.setAccessible(true);
            // 获取 APIRequestParam 注解，如果没有则使用字段名作为键
            String key;
            var annotation = field.getAnnotation(APIRequestParam.class);
            if (annotation == null || annotation.value().isBlank()) {
                key = field.getName().toLowerCase();
            } else {
                key = annotation.value();
            }
            // 添加到映射中
            try {
                var val = field.get(obj);
                if(val != null) {
                    map.put(key, val);
                } else if (annotation != null) {
                    // 尝试使用注解中的默认值
                    String defaultValueInString = annotation.defaultValue();
                    if(defaultValueInString == null || defaultValueInString.isBlank()) {
                        continue;
                    }
                    var type = field.getType();
                    // 将默认值转换为字段类型，如果抛出异常则忽略
                    if (type.equals(int.class) || type.equals(Integer.class)) {
                        map.put(key, Integer.parseInt(defaultValueInString));
                    } else if (type.equals(boolean.class) || type.equals(Boolean.class)) {
                        map.put(key, Boolean.parseBoolean(defaultValueInString));
                    } else {
                        map.put(key, type.cast(defaultValueInString));
                    }
                }
            } catch (IllegalAccessException | ClassCastException ignored) {}
        }
        return map;
    }

    /**
     * 构造 URI
     */
    private static URI _buildUri(UriBuilder builder, String path, Map<String, Object> params) {
        var b = builder.path(path);
        params.forEach(b::queryParam);
        return b.build();
    }

    /**
     * 构造 MultiValueMap 用于 POST 请求
     * @param map 参数映射
     * @return MultiValueMap<String, String>
     */
    private static MultiValueMap<String, String> _toMultiValueMap(Map<String, Object> map) {
        MultiValueMap<String, String> m = new LinkedMultiValueMap<>();
        map.forEach((k, v) -> m.add(k, v.toString()));
        return m;
    }

    /**
     * 返回第一个非空白字符串。
     *
     * @param primary 优先值
     * @param fallback 回退值
     * @return 第一个非空白字符串；如果都为空则返回 {@code null}
     */
    private static String _firstNotBlank(String primary, String fallback) {
        if (primary != null && !primary.isBlank()) {
            return primary;
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback;
        }
        return null;
    }

    /**
     * 使用请求描述和参数值判等。哈希相同的参数、不同方法和不同请求头不能共用响应。
     * 参数与请求头只用于内部匹配，不能输出到诊断日志。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record RequestKey(String baseUrl, String path, boolean post, Class<?> requestType, Class<?> responseType,
                              Map<String, Object> parameters, Map<String, String> headers) {
    }

    /**
     * 同一请求描述下最后一次成功写入的响应。
     *
     * @param responseData 缓存的响应数据
     * @param sequence 请求登记顺序
     * @author zExNocs
     * @date 2026/12/21
     * @since 4.0.8
     * @version MC-1.0.0
     */
    private record ResponseCache(IAPIResponseData responseData, long sequence) {
    }
}
