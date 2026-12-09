# 游戏协议 v1

WebSocket 连接 `/ws/v1`，每条文本消息发送一个 UTF-8 JSON 对象。TCP 游戏端口也使用相同命令和事件。入站消息最大 8 KiB。一个连接同时持有一个座位，座位从 0 开始。示例玩法 ID 为 `tic-tac-toe` 或 `sprint`。业务工程使用自己注册的玩法 ID。[TCP 分帧与监听配置](transport.md)

## 会话与登录

| 客户端消息 | 服务端结果 |
| --- | --- |
| `{"op":"login","appKey":"<app-key>","gameId":1,"token":"<platform-token>"}` | 使用平台确认的账号与资料。依次发送 `login`、`profile`，若仍有座位则发送 `joined`、`state` |
| `{"op":"guest","nickname":"小鱼"}` | 在允许游客的部署创建游客账号，返回与平台登录相同的会话事件 |
| `{"op":"relogin","onlineToken":"<online-token>"}` | 接管已有账号，原连接收到 `logout`、原令牌失效，新连接收到轮换后的令牌。重登恢复已有对局的座位与序号 |
| `{"op":"userInfo"}`、`{"op":"locateRoom"}` | 返回 `profile` 或 `location`，未占座时 `location.room` 为 `null` |
| `{"op":"ping","pingTime":123}`、`{"op":"heartbeat"}` | 返回带原时间的 `pong` 或 `heartbeat`。登录后服务器也会定时发送 `heartbeat` |
| `{"op":"checkVersion","version":"1.2.0"}` | 返回 `version.accepted`，被拒绝时发送 `logout` 并关闭连接 |
| `{"op":"logout"}` | 注销该会话令牌、发送 `logout` 并断开 |

`login` 事件形如 `{"type":"login","playerId":"42","onlineToken":"…"}`。平台参数支持渠道扩展，默认使用服务器看到的来源 IP。账号座位必须由同一身份恢复。空闲断线超时为 60 秒，普通离线账号保留 10 分钟，房间座位的独立保留期为 60 秒。结算冻结标记阻止再次通过平台登录，已有在线令牌仍可用于恢复原会话。

平台认证失败返回 `error` 和退出事件。非零平台业务码表示为 `PLATFORM_<码>`，例如 `PLATFORM_328`。平台不可达返回 `PLATFORM_UNAVAILABLE`，令牌无效返回 `INVALID_LOGIN`。账号资料中只发送 `playerId`、`nickname` 和 `avatarUrl`。

业务可注册 `ClientCommand` 接收自定义 `op`，订阅 `PlayerLifecycle` 的 `INITIALIZED`、`LOGIN`、`EXIT` 事件。`SessionGateway` 提供 `sendTo`、`broadcast`、`kick`、账号查询和业务属性。设置 `rtg.session.require-login=true` 时，房间和业务指令均要求认证，游客入口关闭。Starter 在配置了认证器时默认启用此选项。

## 房间消息

公共协议由 Maven 模块 `rtg-protocol` 提供。Java 客户端可以直接序列化 `new RoomCommand.Join("123456")`，并用 Jackson 的 `readValue(json, RoomEvent.class)` 解析响应。业务游戏只定义自己的 `input.action` 和 `state.game` 内容。请求、响应和公共错误码分别见 [RoomCommand](../rtg-protocol/src/main/java/rtg/protocol/RoomCommand.java)、[RoomEvent](../rtg-protocol/src/main/java/rtg/protocol/RoomEvent.java) 和 [RoomError](../rtg-protocol/src/main/java/rtg/protocol/RoomError.java)。

| 客户端消息 | 行为 |
| --- | --- |
| `{"op":"create","game":"tic-tac-toe"}` | 创建邀请房并入座 |
| `{"op":"join","room":"123456"}` | 按房号加入有空位的等待房 |
| `{"op":"match","game":"sprint"}` | 加入同玩法的匹配房；没有空位时自动创建 |
| `{"op":"ready"}` | 标记当前座位准备，全员在线并准备后开局 |
| `{"op":"input","seq":1,"action":{"cell":4}}` | 井字棋落子，格号按从左到右、从上到下的顺序取 0 至 8 |
| `{"op":"input","seq":1,"action":{"boost":true}}` | 竞速开启冲刺，`false` 切回恢复配速 |
| `{"op":"resume","room":"123456","token":"…"}` | 在宽限期内恢复离线座位 |
| `{"op":"leave"}` | 主动退出，释放座位，服务端回复 `{"type":"left"}` |

入房和恢复成功后，服务器先私发 `joined`，再推送 `state`。客户端保管 `token`，使用公开房号邀请好友。每次状态变化向在线座位分别发送完整快照。以下示例是第一位玩家看到的开局状态。

```json
{"type":"joined","room":"123456","you":0,"token":"<seat-token>"}
```

```json
{
  "type": "state",
  "room": "123456",
  "gameId": "tic-tac-toe",
  "mode": "TURN_BASED",
  "phase": "PLAYING",
  "paused": false,
  "end": null,
  "you": 0,
  "lastSeq": 0,
  "seats": [{"online":true,"ready":true},{"online":true,"ready":true}],
  "game": {"board":[0,0,0,0,0,0,0,0,0],"turn":0,"winner":-1}
}
```

- `phase` 依次为 `WAITING`、`PLAYING`、`FINISHED`。`seats` 的数组下标代表座位，空位为 `null`。等待开局时 `game` 为 `null`。
- `gameId` 标识具体玩法，例如 `sprint`。`TURN_BASED` 按回合处理操作，还可由服务器处理回合超时。`REALTIME` 按服务器时间步持续推进。从等待阶段起即可读取这两个字段。
- `end` 在正常结算时为 `COMPLETED`。内置玩法的 `winner` 此时为胜者座位或 `-1`（平局）。主动离开和断线超时分别产生 `LEFT` 和 `TIMEOUT`。
- 棋盘值 `0`、`1`、`2` 分别代表空位、第一位玩家、第二位玩家。竞速的 `distance`、`energy`、`boost` 数组按座位排列。两位玩家在同一步到达终点时按实际距离决胜，相同则平局。
- `seq` 是每个座位独立的正整数。首次输入用 `1`，随后使用 `lastSeq + 1`。同一座位按序发送，每次在快照确认前只保留一个在途输入。已接受的序号重复到达时，服务器回传当前快照。跳号或非正数返回 `INVALID_SEQ`。遭拒的输入不消耗序号。
- 断线重连后从 `state.lastSeq` 判断先前的输入是否生效。仍在宽限期内且未生效时，可使用原序号重发。已经在线的座位返回 `SEAT_ONLINE`。结束快照与最后接受的序号在该座位保留期间仍可恢复。
- 非法请求通过 `{"type":"error","code":"错误码"}` 回复当前连接。常见代码有 `BAD_MESSAGE`、`UNKNOWN_OP`、`UNKNOWN_GAME`、`ROOM_NOT_FOUND`、`ROOM_UNAVAILABLE`、`ALREADY_IN_ROOM`、`NOT_IN_ROOM`、`ROOM_INACTIVE`、`INVALID_TOKEN` 和 `NOT_YOUR_TURN`。客户端收到业务错误后仍可继续发消息。

按渠道排队、提前组房、邀请码、房内文字和语音、预建桌台的消息与字段见[房间和匹配协议](rooms.md)。
