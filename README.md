# RTG 多人休闲游戏框架

RTG 是供 Java 多人游戏引用的 Maven 框架。业务工程注册玩法 ID、人数和规则，框架负责登录、进房、排队、重连、房间调度和平台接入。回合制和实时游戏共用一套进房协议。原 `gameframework` 的模块与 RTG 入口逐项列在[功能对照](docs/design.md)。

| 模块 | 提供给游戏开发者的能力 |
| --- | --- |
| `rtg-protocol` | Java 客户端与服务端共用的房间请求、回复、房间阶段、游戏模式和错误码 |
| `rtg-core` | 独立房间引擎、座位、匹配、准备、开始、重连、输入顺序以及 `Game` 和 `GameType` 扩展接口 |
| `rtg-platform` | 大厅、管理接口、配置热更新、数据与日志存储、渠道认证和结算客户端 |
| `rtg-spring-boot-starter` | 自动装配账号会话、调度器、`/ws/v1` 以及可选的同端口 TCP/WebSocket 监听器 |

业务应用依赖 Starter，Starter 同时引用 Core 和 Platform，Core 引用 Protocol。四个框架模块均生成普通 JAR。游戏项目提供自己的启动类、玩法和客户端。

## 从自己的游戏工程接入

使用 Java 21 和 Maven 3.9。先在 RTG 仓库根目录执行以下命令，把框架安装到本地 Maven 仓库。用 `mvn -v` 检查 Maven 使用的 JDK，Windows PowerShell 可以通过 `$env:JAVA_HOME` 切换。

```sh
mvn clean install
```

在独立的 Spring Boot 3.5.16 工程的 `pom.xml` 加入以下依赖。工程继续使用自己的 `@SpringBootApplication` 和业务包名。

```xml
<dependency>
    <groupId>com.maple</groupId>
    <artifactId>rtg-spring-boot-starter</artifactId>
    <version>0.3.0</version>
</dependency>
```

在游戏项目内从 `com.maple.rtg.game` 导入 `Game` 和 `GameType`，实现 `Game`，并将 `new GameType("my-game", 2, MyGame::new)` 注册为 Spring Bean。这里的 `my-game`、座位数 `2` 和 `MyGame` 都由接入项目定义。

每个房间由工厂创建一个玩法实例。实现 `Game` 可由玩家输入推进。实现 `Game.Realtime` 并提供 `tick()` 可由服务器时钟推进。普通对局在玩家掉线时暂停，常驻桌台可在空桌时继续推进。同一房间串行处理玩家输入、定时回调和视图生成。`view(seat)` 应返回可独立序列化的状态副本，并只包含该座位有权看到的内容。[人数、游戏家族、回合计时和桌台接入](docs/rooms.md)

## 公共进房流程

1. 房主发送 `{"op":"create","game":"my-game"}`。框架创建房间、分配座位，并向房主返回含六位房号的 `joined`。
2. 好友发送 `{"op":"join","room":"123456"}`。框架检查房号、阶段与容量，向本人返回座位及重连令牌，再向房内所有在线玩家发送各自的 `state`。
3. 两人各发送 `{"op":"ready"}`。所有座位在线且已准备时进入 `PLAYING`。此时才会把 `input.action` 交给玩法处理。
4. 对局完成后广播 `FINISHED`。主动离开使用 `leave`，断线后可在 60 秒内用房号和令牌 `resume`。

业务应用配置平台认证后，玩家先发 `login`，同账号重新登录会在座位保留期内回到原房。[客户端协议](docs/protocol.md) · [TCP/WebSocket 分帧](docs/transport.md) · [邀请、匹配和聊天](docs/rooms.md)

## 部署

技术栈为 Java 21、Maven、Spring Boot 3.5.16、Jackson 和 Netty。部署可接 Redis、MySQL、Nacos 和渠道 HTTP 服务。房间、邀请码、在线账号和重连令牌保存在所属 JVM 内，进程重启后失效。持久化用于配置、业务数据和日志。[大厅及部署配置](docs/platform.md) · [余额、冻结与渠道结算](docs/channel-platform.md)
