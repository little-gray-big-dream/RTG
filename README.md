# RTG 多人休闲游戏框架

RTG 是供 Java 游戏项目引用的 Maven 框架。游戏项目注册自己的玩法 ID、座位数和规则，RTG 负责房间生命周期、连接、公共协议和定时推进。回合制和实时游戏使用同一套进房流程。

| 模块 | 提供给游戏开发者的能力 |
| --- | --- |
| `rtg-protocol` | Java 客户端与服务端共用的房间请求、回复、房间阶段、游戏模式和错误码 |
| `rtg-core` | 独立房间引擎、座位、匹配、准备、开始、重连、输入顺序以及 `Game` 和 `GameType` 扩展接口 |
| `rtg-spring-boot-starter` | 在业务项目中自动装配房间引擎、`/ws/v1` WebSocket 端点和 100 毫秒调度器 |
| `examples/arcade` | 引用 Starter 的独立业务应用，包含井字棋、竞速和可试玩的浏览器客户端 |

依赖方向为 `业务应用 → Starter → Core → Protocol`。协议包和核心包都可以独立引用。三个框架模块均生成普通 JAR，示例应用有自己的启动类。

## 从自己的游戏工程接入

使用 Java 21 和 Maven 3.9。先在 RTG 仓库根目录执行以下命令，把框架安装到本地 Maven 仓库。用 `mvn -v` 检查 Maven 使用的 JDK，Windows PowerShell 可以通过 `$env:JAVA_HOME` 切换。

```sh
mvn -pl rtg-spring-boot-starter -am clean install
```

在独立的 Spring Boot 3.5.16 工程的 `pom.xml` 加入以下依赖。工程继续使用自己的 `@SpringBootApplication` 和业务包名。

```xml
<dependency>
    <groupId>io.github.littlegraybigdream</groupId>
    <artifactId>rtg-spring-boot-starter</artifactId>
    <version>0.2.0</version>
</dependency>
```

下面是一个完整的双人抢答玩法。房间开局后第一位成功提交 `buzz` 的玩家获胜。将这个配置类放在业务应用的组件扫描范围内即可通过 `game: "buzzer"` 建房。

```java
package studio.game;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import rtg.game.Game;
import rtg.game.GameType;
import rtg.game.RuleViolation;

@Configuration
public class BuzzerConfig {
    @Bean
    GameType buzzer() { return new GameType("buzzer", 2, Buzzer::new); }

    static class Buzzer implements Game {
        private int winner = -1;

        public void input(int seat, ObjectNode action) {
            if (!action.path("buzz").isBoolean() || !action.get("buzz").booleanValue()) {
                throw new RuleViolation("INVALID_BUZZ");
            }
            winner = seat;
        }

        public Object view(int seat) { return java.util.Map.of("winner", winner); }
        public boolean finished() { return winner >= 0; }
    }
}
```

每个房间由工厂创建一个玩法实例。实现 `Game` 表示按操作推进的 `TURN_BASED` 模式。实现 `Game.Realtime` 并提供 `tick()` 表示 `REALTIME` 模式。框架只在房间进行中且所有玩家在线时执行实时推进。同一房间串行处理输入、定时回调和视图生成。`view(seat)` 应返回可独立序列化的状态副本，并只包含该座位有权看到的内容。

## 公共进房流程

1. 房主发送 `{"op":"create","game":"buzzer"}`。框架创建房间、分配座位，并向房主返回含六位房号的 `joined`。
2. 好友发送 `{"op":"join","room":"123456"}`。框架检查房号、阶段与容量，向本人返回座位及重连令牌，再向房内所有在线玩家发送各自的 `state`。
3. 两人各发送 `{"op":"ready"}`。所有座位在线且已准备时进入 `PLAYING`。此时才会把 `input.action` 交给玩法处理。
4. 对局完成后广播 `FINISHED`。主动离开使用 `leave`，断线后可在 60 秒内用房号和令牌 `resume`。

完整协议含快速匹配、错误码、输入重试与重连规则，见 [WebSocket 协议](docs/protocol.md)。

## 运行仓库自带的示例

```sh
mvn clean verify
java -jar examples/arcade/target/arcade-0.2.0.jar
```

在两个标签页打开 `http://localhost:8080`。双方用房号或快速匹配进入同一房间，然后点击准备。井字棋验证落子和轮次，竞速验证实时推进。示例的注册入口见 [ArcadeApplication.java](examples/arcade/src/main/java/example/arcade/ArcadeApplication.java)。

当前服务使用单 JVM 和内存房间，进程重启会清空对局。网络采用 WebSocket JSON v1，参考项目的 TCP / Protobuf 2 客户端需要适配。[架构设计](docs/design.md)
