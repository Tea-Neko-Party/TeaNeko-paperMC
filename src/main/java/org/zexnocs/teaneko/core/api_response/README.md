# 一. API Response 结构介绍

`api_response` 用于把 HTTP 请求描述为 Java 数据对象，并通过 `WebClient` 异步请求外部 API。返回值统一包装成 `TaskFuture<RES>`，因此可以和 `actuator` 的任务链一起使用。

| 区域 | 作用 |
|:---:|---|
| `api` | 请求、响应数据接口和请求注解。 |
| `interfaces` | 面向业务调用的服务接口。 |
| `exception` | 请求描述缺失、URL 错误等异常。 |
| `APIResponseService` | 请求执行、缓存、重试、超时和响应解析实现。 |

# 二. 核心功能

| 功能 | 说明 |
|---|---|
| 声明式请求 | 在请求类上使用 `@APIRequestData` 声明 baseUrl、path、HTTP method、超时和重试。 |
| 运行时覆盖 | 请求对象可重写 `getBaseUrlOverride()`、`getPathOverride()`、`getMethodOverride()`，用于从 file config 或数据库读取 API 地址。 |
| 参数提取 | 从请求对象字段中提取参数，可用 `@APIRequestParam` 指定参数名和默认值。 |
| GET/POST | GET 使用 query param；POST 支持 JSON body 和 `application/x-www-form-urlencoded`。 |
| Header 自定义 | 请求对象可重写 `IAPIRequestData.headers()`。 |
| 异步执行 | `WebClient` 通过本实例的 Reactor Netty 连接池与网络线程执行请求。发起订阅、计时和延迟重试借用 `apiScheduler`。每个调用得到独立的[任务链](../actuator/README.md#跨线程交接)。 |
| 响应缓存 | 按地址、路径、实际方法、请求类型、响应类型、参数和请求头匹配。参数值须保持稳定。乱序到达时较早登记的成功响应不会覆盖更晚登记的成功缓存。 |

# 三. 主要 API

| API | 说明 |
|---|---|
| `@APIRequestData(baseUrl, path, method, isJson, timeoutInMillis, retryCount, retryDelayInMillis, cacheDurationInMillis)` | 描述一个请求类。`baseUrl` 必填，`path` 建议以 `/` 开头且不要以 `/` 结尾。 |
| `@APIRequestParam(value, defaultValue)` | 标注字段对应的请求参数名。未标注时使用小写字段名。 |
| `IAPIRequestData.getBaseUrlOverride()` | 运行时覆盖 base URL；返回 `null` 时使用注解配置。 |
| `IAPIRequestData.getPathOverride()` | 运行时覆盖 path；返回 `null` 时使用注解配置。 |
| `IAPIRequestData.getMethodOverride()` | 运行时覆盖 HTTP method；返回 `null` 时使用注解配置。 |
| `IAPIRequestData.headers()` | 返回请求头，默认空 Map。 |
| `IAPIResponseData` | 响应 DTO 标记接口。 |
| `IAPIResponseService.addTask(requestData, responseType)` | 使用缓存策略发起请求。 |
| `IAPIResponseService.addTask(requestData, responseType, disableCache, skipCache)` | 细粒度控制缓存。`disableCache=true` 表示不写缓存；`skipCache=true` 表示不读缓存。 |

# 四. 使用示例

```java
@APIRequestData(
        baseUrl = "https://api.example.com",
        path = "/v1/user",
        method = "GET"
)
public class UserRequest implements IAPIRequestData {
    @APIRequestParam("id")
    private final String userId;

    public UserRequest(String userId) {
        this.userId = userId;
    }
}

public class UserResponse implements IAPIResponseData {
    public String name;
}

apiResponseService.addTask(new UserRequest("10001"), UserResponse.class)
        .thenApply(user -> user.name)
        .finish();
```

运行时覆盖示例：

```java
@APIRequestData(baseUrl = "", path = "", method = "POST")
public class RuntimeUrlRequest implements IAPIRequestData {
    private final String baseUrl;
    private final String path;

    public RuntimeUrlRequest(String baseUrl, String path) {
        this.baseUrl = baseUrl;
        this.path = path;
    }

    @Override
    public String getBaseUrlOverride() {
        return baseUrl;
    }

    @Override
    public String getPathOverride() {
        return path;
    }
}
```

# 五. 注意事项

| 项 | 说明 |
|---|---|
| 缓存时间 | `@APIRequestData.cacheDurationInMillis` 当前是请求描述的一部分；实际缓存容器的默认过期策略由 `cache` 模块管理。 |
| POST JSON | `isJson=true` 时直接把整个 requestData 作为 JSON body。 |
| POST 表单 | `isJson=false` 时使用提取出的字段参数构造 form body。 |
| 参数默认值 | `@APIRequestParam.defaultValue` 只对 `null` 字段生效，并只显式处理 `int/Integer`、`boolean/Boolean` 和字符串可 cast 类型。 |
| 超时与重试 | `timeoutInMillis` 为每次请求的正等待期限。重试次数 `retryCount` 和间隔 `retryDelayInMillis` 不能为负。零次重试直接返回第一次失败。预算耗尽时交付最后一次实际错误，超时为 `TimeoutException`。 |
| 异常与取消 | 空响应体以异常结束。取消原请求的 `finish()` 结果或关闭服务会撤销订阅和后续重试。继续组合可用 `finishStage()`。 |
| 关闭 | 拒绝新请求、清除本实例缓存并异步释放自有连接池与网络线程。调度器由创建它的容器关闭。 |
