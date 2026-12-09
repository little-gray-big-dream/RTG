# gameframework 与 RTG 的功能对照

对照基线是参考工程的 `apprun`、`engine`、`network`、`database`、`common/login`、`common/lobby` 和 `gamebase` 源码。验收关注玩家看到的结果和游戏开发者可调用的能力。客户端使用 RTG 的 JSON 协议。

| 参考项目的实现 | RTG 提供的入口与行为 | 验证位置 |
| --- | --- | --- |
| `AppRun`、`AppHandlerRegister`、`modular.xml` 注册模块、处理器和初始化逻辑 | 业务工程在自己的 Boot 启动类中引入 Starter。注册 `GameType`、`ClientCommand` 或 Spring MVC 控制器。Bean 生命周期和 Spring 事件负责初始化 | `StarterConsumerTest`，独立的 `examples/arcade/pom.xml` |
| `NettyTcpSocketImpl`、协议选择器、`NetManager` | Spring WebSocket 与可选的 Netty TCP/WebSocket 游戏端口共用账号和房间。支持单发、条件广播、强制下线、IP 采集 | `GameTransportTest`、`GameListenerTest`、`SessionGatewayTest` |
| `HeartBeatTask`、网络 Ping | 每 5 秒向登录玩家发心跳，空闲满 60 秒断开，支持客户端 ping 与 HTTP `/ping` | `SessionGatewayTest`、`PlatformHttpTest` |
| `LoginManager`、`UserContainer`、初始化／登录／退出监听器 | 平台登录、重登、顶号、更新令牌、保留离线账号、冻结期间限制重新认证。按 ID、openId、第三方账号找人，按 ID 回源。支持账号业务属性与生命周期事件 | `SessionGatewayTest`、`SocketTest` |
| `GameContainer`、`BaseGameRoom`、`BaseGamePlayer` | 按房号或账号定位房间，按座位找玩家，定员房、可变人数房、随机座、离开、接管、机器人替座、桌台开关 | `MatchmakingTest`、`RoomsTest` |
| 等待队列和邀请码索引 | 区分游戏、渠道、人数及邀请码。入队、取消、满员或提前组房，邀请码查询、续期、撤销和到期释放 | `MatchmakingTest` |
| `GameBaseController`、`BaseRoomManager` | 文字或二进制语音片段广播至本房在线玩家。房型支持旧格式的游戏和渠道配置选择以及门票双向换算 | `MatchmakingTest`、`RoomSettingsTest`、`GameTransportTest` |
| 捕鱼、Ludo、轮盘、Rummy、老虎机、UNO 的 Room／Player／Manager 基类 | `GameFamily` 标识家族，`GameType` 注册独立实现、人数、分座策略和时间步。房间提供串行的输入、时钟和玩家视图，轮盘和老虎机可以按 Unix 时间计算共享局号 | `MatchmakingTest`、`RoomsTest` |
| `LobbyManager`、大厅与 GM 控制器 | 服务器阈值、前端版本、版本拒绝、客户端资料、时间戳、分服配置与热加载、管理端更新 | `PlatformTest`、`PlatformHttpTest` |
| `GameFeignService`、`FeignManager` | 对接原平台 11 项 HTTP 操作，封装普通币与试用币、托管流水、冻解、LiveMe、排名和阶段上报。保留错误、空响应及超时语义 | `PlatformHttpTest`、`ChannelGamesTest` |
| `DataContainer`、`RedisHelper`、业务及日志数据源、注册中心 | 类型化 CSV 按主键加载与热替换，Redis 客户端，独立数据与日志 JDBC 连接池，Nacos 配置导入与服务发现 | `PlatformTest`、`ExternalStoresIT`、`NacosIT` |

## 玩法工程与框架的边界

开发新游戏时建立独立 Maven 工程，引用 `rtg-spring-boot-starter`，为每个玩法声明 `GameType` Bean。服务器负责分配和验证身份、房号及座位，玩法实现 `input`、`view` 和 `finished`，按需注册时钟回调。进房、聊天和断线恢复使用公共消息。具体牌型、赔率、发奖金额等业务规则由玩法决定。

参考工程的六组玩法类提供房间模型与推进回调。RTG 的可运行示例是井字棋和双人竞速，分别覆盖轮次、输赢、对局暂停与定时推进。新增的每座位输入序号支持重试，`view(seat)` 可以为不同玩家返回各自的手牌。

## 部署与兼容

- 协议使用命名的 JSON 消息，TCP 使用 4 字节长度前缀。在线令牌与座位令牌分开，顶号后轮换。老客户端适配消息和分帧后可接入。[协议](protocol.md) · [传输](transport.md)
- 配置平台或自定义认证器时，Starter 默认要求账号登录。默认示例支持匿名建房或游客登录。三个 `/admin/` 接口使用部署方提供的管理令牌。[大厅配置](platform.md)
- 房间、队列、会话及令牌属于单个游戏进程。业务库、日志库与 Redis 可以独立部署。跨节点接入时需要把同一房间或会话路由回其所属实例。
- 本地测试覆盖渠道请求的路径、参数、解析与失败处理。真实渠道授权、入账及排名或推送的最终结果，需要以渠道方联调环境验证。[渠道接口](channel-platform.md)
