# 游戏连接

Spring HTTP 端口提供 `ws://主机:端口/ws/v1`。需要同时接入原生 TCP 和 WebSocket 客户端时，可在业务应用的 `application.properties` 开启额外的游戏端口。

```properties
rtg.transport.enabled=true
rtg.transport.host=127.0.0.1
rtg.transport.port=9000
```

`enabled` 默认为 `false`。开启后，`host` 和 `port` 默认分别为 `127.0.0.1` 和 `9000`。需要接受其他机器连接时，将 `host` 设置为服务器对外的监听地址。游戏端口须与 Spring HTTP 端口不同。测试可设置 `port=0`，通过日志或 `GameListener.port()` 获取实际端口。

## WebSocket

连接 `ws://127.0.0.1:9000/ws/v1`，每条 UTF-8 文本消息携带一个 JSON 命令，服务端用文本消息返回事件。客户端可以分片发送，整条命令最多 8192 字节。二进制消息会以状态码 `1003` 关闭连接，超长消息的状态码为 `1009`。

## TCP

连接同一主机和端口。双向帧均由 4 字节大端无符号长度和 UTF-8 JSON 正文组成，长度只计算正文字节。客户端应先读满 4 字节，再按长度读满正文。一次读取可能只返回半帧，也可能包含连续多帧。

例如，命令 `{"op":"ready"}` 的正文为 14 字节，其前缀为 `00 00 00 0E`。单条入站命令最多 8192 字节，超出上限或发送无效 UTF-8 会关闭连接。

以下代码向已连接的 Java `Socket` 发送一条命令并读取一个事件。

```java
var out = new DataOutputStream(socket.getOutputStream());
byte[] command = "{\"op\":\"ready\"}".getBytes(StandardCharsets.UTF_8);
out.writeInt(command.length);
out.write(command);
out.flush();

var in = new DataInputStream(socket.getInputStream());
int size = in.readInt();
byte[] event = new byte[size];
in.readFully(event);
String json = new String(event, StandardCharsets.UTF_8);
```

两个端口共用玩家会话和房间。TCP 客户端创建的房间可由任一 WebSocket 入口加入，重连命令也可跨入口发送。命令、事件与错误码见 [JSON 协议](protocol.md)。
