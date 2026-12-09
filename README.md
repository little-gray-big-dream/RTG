# RTG 多人休闲游戏框架

RTG 用一套 Java 房间服务承载回合制和实时游戏。内置双人井字棋和百米竞速，浏览器即可试玩。房间负责匹配、座位、准备、断线重连、消息顺序和结算通知，玩法负责裁决输入和生成玩家可见的状态。

## 在本地玩一局

需要 JDK 21 和 Maven 3.9。使用 `mvn -v` 确认 Maven 实际运行的 Java 版本。Windows 上如果 `java -version` 与 `mvn -v` 不一致，请在当前 PowerShell 中将 `$env:JAVA_HOME` 设为 JDK 21 的安装目录。

```sh
mvn clean verify
java -jar target/rtg-0.1.0-server.jar
```

在两个独立的浏览器标签页打开 `http://localhost:8080`。一方选玩法、创建房间，另一方用六位房号加入。也可以双方选择同一玩法后点击「快速匹配」。双方准备后自动开局。

| 玩法 | 客户端操作 | 服务器推进方式 |
| --- | --- | --- |
| 井字棋 `tic-tac-toe` | 轮流在空格落子 | 每次合法落子更新棋盘，判定三子连线或平局 |
| 百米竞速 `sprint` | 切换冲刺和恢复配速 | 每 100 毫秒更新距离与体力，到达终点时结算 |

刷新对局页即可体验重连。服务端检测到连接关闭后暂停进行中的对局，保留座位 60 秒。重连后同步完整快照。主动离开或宽限期届满会结束进行中的对局。结算后退出房间即可开始下一局。

## 框架结构

| 位置 | 职责 |
| --- | --- |
| `rtg.game` | `Game`、`Game.Realtime`、按玩法创建实例的 `GameType`、业务错误 |
| `rtg.room` | 房间目录、同玩法匹配、席位、状态机、输入顺序、按座位推送 |
| `rtg.web` | Spring WebSocket 接入、JSON 消息、每条连接的有界发送队列、定时推进 |
| `rtg.games` | 两个完整玩法 |
| `src/main/resources/static` | 同源浏览器客户端，原生 HTML、CSS、JavaScript |

后端使用 Java 21、Spring Boot 3.5.16、Spring WebSocket 和 Jackson，测试使用 JUnit 5 和 JDK WebSocket 客户端。一次构建产生普通 JAR 和可直接启动的 `-server.jar`。GitHub Actions 在推送和拉取请求时执行 `mvn clean verify`。

## 接入自己的玩法

1. 实现 `rtg.game.Game`。在 `input(seat, action)` 中先校验操作，再修改状态。违规输入抛出 `new RuleViolation("错误码")`。`finished()` 表示玩法已结算。
2. 在 `view(seat)` 返回该座位允许看到的可序列化快照。数组和集合需复制，可变对象交给异步发送线程后仍须保持快照内容稳定。卡牌类玩法可在这里隐藏其他玩家的手牌。
3. 实时玩法实现 `Game.Realtime`，在 `tick()` 推进一个固定时间步长。同一房间内，输入、定时回调与生成视图串行执行。回调中应只做短时内存计算，阻塞操作会延迟调度。
4. 在应用配置中注册一个 `GameType` Bean。传入玩法 ID、人数和工厂，每次开局创建独立实例。下面是内置竞速玩法的注册方式。

```java
@Bean
GameType sprint() {
    return new GameType("sprint", 2, Sprint::new);
}
```

5. 客户端用该 ID 创建或匹配房间，根据自己的视图渲染界面。浏览器示例中的两种控件分别对应棋盘和赛道。房间层也支持三人及以上的固定座位游戏，测试中包含四人玩法。

## 部署范围

首版采用单 JVM、内存房间和游客座位令牌。服务重启会清空进行中的对局与令牌。新客户端使用 `/ws/v1` JSON 协议，参考项目的 TCP / Protobuf 2 客户端需要适配。服务器默认使用 8080 端口，可通过 `--server.port=端口` 调整。同源浏览器通过 HTTPS 访问时会自动使用 WSS，反向代理需转发 WebSocket Upgrade。

消息字段、输入重试和错误处理见 [WebSocket 协议](docs/protocol.md)。参考框架的取舍与验收范围见 [设计说明](docs/design.md)。
