# WebSocket 协议 v1

连接 `/ws/v1`，每个文本帧发送一个 UTF-8 JSON 对象。服务端接受最大 8 KiB 的文本消息。一个连接在同一时间持有一个座位，座位从 0 开始。玩法 ID 为 `tic-tac-toe` 或 `sprint`，自定义玩法使用注册时的 ID。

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
- `gameId` 标识具体玩法，例如 `sprint`。`mode` 描述推进方式，`TURN_BASED` 按输入推进，`REALTIME` 还会按固定时间步推进。从等待阶段起即可读取这两个字段。
- `end` 在正常结算时为 `COMPLETED`。内置玩法的 `winner` 此时为胜者座位或 `-1`（平局）。主动离开和断线超时分别产生 `LEFT` 和 `TIMEOUT`。
- 棋盘值 `0`、`1`、`2` 分别代表空位、第一位玩家、第二位玩家。竞速的 `distance`、`energy`、`boost` 数组按座位排列。两位玩家在同一步到达终点时按实际距离决胜，相同则平局。
- `seq` 是每个座位独立的正整数。首次输入用 `1`，随后使用 `lastSeq + 1`。同一座位按序发送，每次在快照确认前只保留一个在途输入。已接受的序号重复到达时，服务器回传当前快照。跳号或非正数返回 `INVALID_SEQ`。遭拒的输入不消耗序号。
- 断线重连后从 `state.lastSeq` 判断先前的输入是否生效。仍在宽限期内且未生效时，可使用原序号重发。已经在线的座位返回 `SEAT_ONLINE`。结束快照与最后接受的序号在该座位保留期间仍可恢复。
- 非法请求通过 `{"type":"error","code":"错误码"}` 回复当前连接。常见代码有 `BAD_MESSAGE`、`UNKNOWN_OP`、`UNKNOWN_GAME`、`ROOM_NOT_FOUND`、`ROOM_UNAVAILABLE`、`ALREADY_IN_ROOM`、`NOT_IN_ROOM`、`ROOM_INACTIVE`、`INVALID_TOKEN` 和 `NOT_YOUR_TURN`。客户端收到业务错误后仍可继续发消息。
