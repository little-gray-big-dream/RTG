# 大厅、平台接口与数据

引入 `rtg-spring-boot-starter` 后，Spring Boot 自动注册 `LobbyService`、大厅 HTTP 路由和表格刷新任务。默认版本和配置存在进程内。配置平台地址后可以注入 `com.maple.rtg.platform.PlatformClient`，配置持久化存储后，同一环境的游戏进程可以共享大厅数据。

## 大厅 HTTP

支持 GET 查询参数和 POST JSON 对象。响应使用参考实现的顶层字段。设置 `server.servlet.context-path` 可以给所有 HTTP 和 WebSocket 路由增加统一前缀。

| 路径 | 输入 | 输出 |
| --- | --- | --- |
| `/app/game_version` | `version` | `{"version":"1.2"}`，未设置时为空字符串 |
| `/admin/all_game_version` | 管理令牌 | `{"versions":{"ServerInfo:Version:android":"1.2"}}` |
| `/admin/set_game_version` | 管理令牌、`version`、`value` | `{"result":0}` |
| `/app/get_cur_version` | 无 | `{"result":"0"}`，或已设置的前端版本 |
| `/admin/set_cur_version` | 管理令牌、`value` | `{"result":0}` |
| `/app/get_config` | `app`，默认 `fish` | `{"result":{...}}`，数据缺失时 `result` 为 `null` |
| `/app/get_timestamp` | 无 | `{"result":1790000000000}`，Unix 毫秒 |
| `/ping` | `pingTime`，64 位整数 | 原值 `{"pingTime":123}` |

管理员通过部署环境设置 `rtg.platform.admin-token`，调用时使用 `Authorization: Bearer <token>`，也支持 POST JSON 的 `token` 字段。未配置或校验失败时返回 HTTP 403。参考实现的部分管理接口对所有请求开放，RTG 对三个 `/admin/` 路径都检查部署令牌。

`LobbyService.checkVersion(client)` 读取完整键 `ServerInfo:Version:<client>`。客户端字符串长于存储值时通过，否则按 Java 字符串字典序比较，大于或相等时通过。例如阈值为 `9.0` 时 `1.10` 通过，阈值为 `70` 时 `5` 被拒绝、`9` 通过。前端展示版本独立存于 `ClientInfo:Version`。

## JSON 配置与 CSV 表

```properties
rtg.platform.config-dir=/srv/rtg/config
rtg.platform.server-number=0
rtg.platform.refresh-ms=30000
```

`fish` 从 `exported_data.json` 读取，其余 `app` 从同名 JSON 文件读取，顶层均为对象。编号 `2` 会从 `/srv/rtg/config2` 读取。首次访问加载配置，之后按 `refresh-ms` 重新读取已访问的文件。成功解析后整体替换，刷新出错或文件被移走时，保留已加载的版本。`LobbyService.saveConfig(app, json)` 也可直接写入已选存储。文件存在时，下一次文件刷新会覆盖同一应用的值。配置键为 `Lobby:Config:<编号>:<app>`。

游戏用 Bean 注册 CSV 行类型、编码和主键。首行是列名，标准 CSV 引号支持内嵌逗号和换行。下面的表接受 `id,points,name` 三列。

```java
record Prize(long id, int points, String name) {}

@Bean
CsvTable<Prize> prizes(ObjectMapper mapper) throws IOException {
    return new CsvTable<>(Path.of("/srv/rtg/tables/prizes.csv"),
            StandardCharsets.UTF_8, Prize.class, Prize::id, mapper);
}

@EventListener
void refreshed(TableReloaded event) {
    // event.table() 已发布新快照。
}
```

`get(id)` 按键查找，`all()`、`size()` 读取全表，`range(first,last)` 包含两个端点。`random()`、`random(first,last)` 取单行，`random(count,first,last)` 无放回抽取，最多返回可用行数。`int/long` 及其包装类型的空字段和字面量 `null` 按 `0` 读取。不能转换成目标类型的行会记录行号并跳过，重复 ID 采用最后一行。文件修改时间变化时自动换表并发布 `TableReloaded`，解析文件失败时原快照仍可读。定时任务只处理 Spring 容器内注册的 `CsvTable`。

## 渠道 HTTP 客户端

```properties
rtg.platform.base-url=${GAMEBASE_URL}
rtg.platform.connect-timeout-ms=3000
rtg.platform.read-timeout-ms=5000
```

`base-url` 是服务根地址，可带部署前缀。客户端自动追加 `/game`。服务调用返回 Jackson `JsonNode`，保留 `code`、`status`、`msg`、`data`，调用方可读取渠道特有字段。非 2xx 抛出 Spring HTTP 异常。流水、冻结等写操作由调用方决定是否重试。

| 方法 | HTTP 契约 |
| --- | --- |
| `getUserInfo(request)` | POST `/game/getUserInfo`，JSON 含 `token,appKey,gameId,ip,isInit,platform,country` 和渠道透传字段 |
| `getUserInfoById(userId)` | GET `/game/getUserInfoById?userId=...` |
| `submitFlow(request)`、`submitFlowByHosting(request)` | POST `/game/submitFlow`、`/game/submitFlowByHosting`，JSON 可含 `token,appKey,gameId,userId,type,num,modelId,roundId,remark,coinType,ext` |
| `submitMessageLiveMe(request)` | POST `/game/submitMessageLiveMe`，JSON 可含 `event,gold,ip,endMode,endDescribe` 和渠道身份 |
| `submitDetail(request)` | POST `/game/submitDetail`，JSON 可含 `betTime,betGold,betRemainGold,winTime,winGold,winRemainGold,betTimes` 和渠道身份 |
| `getLiveMeCode(uid,appKey)` | POST `/game/getLiveMeCode?uid=...&appKey=...` |
| `sendRank(request)` | POST `/game/sendRank`，JSON 含 `platformId,gameId,roundId,rank,result,count`，返回 `void` |
| `freeze(request)`、`unfreeze(request)` | POST `/game/freeze`、`/game/unfreeze`，JSON 可含 `token,appKey,accountNum,ext`，解冻可传 `balance` |
| `sendStageChange(request)` | POST `/game/sendStageChange`，JSON 含 `platformId,gameId,roundId,stage,seconds,timestamp`，返回 `void` |

登录时 `isInit=true`，查询余额时可设 `false`。下面两行分别为请求体与成功响应的示例。渠道返回的部分字段可能是数字字符串。

```json
{"token":"<user-token>","appKey":"<application-key>","gameId":1,"ip":"127.0.0.1","isInit":true,"platform":"web","country":"US"}
{"code":0,"status":200,"msg":"","data":{"userId":"741","nickname":"player","avatarUrl":"","balance":"100","trialCoin":0,"platformId":2,"accountNum":"123"}}
```

## Redis、MySQL 与日志

给 `rtg.platform.store` 选择 `memory`、`redis`、`jdbc` 中的一种。使用 Redis 时也可以直接注入 `redis.clients.jedis.JedisPooled`，访问字符串、键过期、计数、列表、集合、哈希及有序集合。大厅列表查询使用 SCAN 和批量读取。

```properties
rtg.platform.store=redis
rtg.platform.redis-url=${REDIS_URL}
```

`REDIS_URL` 接受 `redis://host:6379/0` 或带认证和 TLS 的 `rediss://` 连接串。为数据源和日志库分别指定 JDBC 地址，可以使用同一个 MySQL 实例上的两个库。操作端需要预建数据库，应用首次启动会建立 `rtg_platform_data`、`rtg_game_log` 表。

```properties
rtg.platform.store=jdbc
rtg.platform.data.url=${GAME_DB_URL}
rtg.platform.data.username=${GAME_DB_USER}
rtg.platform.data.password=${GAME_DB_PASSWORD}
rtg.platform.log.url=${GAME_LOG_DB_URL}
rtg.platform.log.username=${GAME_LOG_DB_USER}
rtg.platform.log.password=${GAME_LOG_DB_PASSWORD}
```

`PlatformStore` 提供 `put/get/withPrefix`。`@Qualifier("rtgDataSource")` 和 `@Qualifier("rtgLogSource")` 可供游戏自己的 JDBC 查询使用。日志路径单独启用，`GameLog.append(type,json)` 写事件，`GameLog.recent(type,limit)` 按最新 ID 降序返回。参考项目启用了数据源，其日志库配置被注释。RTG 可独立配置日志库，无需同时启用 JDBC 大厅存储。

## Nacos 配置和服务发现

使用 Nacos 的应用在自己的 Maven 依赖中加入 `com.alibaba.cloud:spring-cloud-starter-alibaba-nacos-config:2025.0.0.0` 与 `com.alibaba.cloud:spring-cloud-starter-alibaba-nacos-discovery:2025.0.0.0`。以下配置会将本服务登记为 `arcade`，导入远程配置，并在每次平台调用时按 `gamebase` 查询实例。将固定地址部署改为服务发现时移除 `rtg.platform.base-url`。

```properties
spring.application.name=arcade
spring.cloud.nacos.config.server-addr=${NACOS_ADDR}
spring.cloud.nacos.discovery.server-addr=${NACOS_ADDR}
spring.config.import=nacos:arcade.properties?refreshEnabled=true
rtg.platform.discovery-service=gamebase
```

有命名空间、分组或认证的环境应按部署填写两个 starter 的 namespace、group、username、password。导入的属性进入 Spring Environment。平台的已建连接池、地址和管理令牌在应用启动时绑定，变更这些属性后需要重启实例。

## 验证

`mvn -f rtg-platform/pom.xml test` 使用本地 HTTP 服务验证 11 项渠道调用，覆盖请求方法、路径、查询参数编码、登录 JSON、响应解析与 Spring 服务发现选择。大厅和数据测试覆盖管理认证、异常版本比较、旧配置保留、CSV 按 ID 热更，以及 H2 MySQL 模式下两个数据库的跨上下文读写。

`ExternalStoresIT` 已用独立 Redis 5.0.14.1 和 MySQL 8.0.44 实例运行，验证版本覆盖、跨应用上下文读取、中文 JSON 持久化、日志库路由及常用 Redis 数据结构。要复跑，在专用测试库配置 `RTG_IT_REDIS_URL`、`RTG_IT_MYSQL_URL`、`RTG_IT_MYSQL_LOG_URL`、`RTG_IT_MYSQL_USER` 以及可选的 `RTG_IT_MYSQL_PASSWORD` 后执行 `mvn -f rtg-platform/pom.xml -Dtest=ExternalStoresIT test`。测试会写入带随机标记的数据。

`NacosIT` 已通过独立 Nacos 2.5.2 和 Spring Cloud Alibaba 2025.0.0.0 联调。测试在随机端口启动应用、导入远程配置、注册服务，并通过发现的地址回调测试用户接口。要复跑，在 `DEFAULT_GROUP` 发布 `rtg-it.properties`，内容为 `rtg.fixture.marker=nacos-test`，设置测试地址 `RTG_IT_NACOS_ADDR`，执行 `mvn -f rtg-platform/pom.xml -Pnacos-it -Dtest=NacosIT test`。真实渠道的授权、资金流水、排名和推送结果需要使用渠道方提供的联调环境验证。
