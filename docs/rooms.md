# 房间、匹配和常驻桌台

`RoomCommand` 和 `RoomEvent` 是各传输共用的 JSON 协议。以下样例中的 `rummy-demo` 表示业务应用注册的游戏 ID。使用标准 `create`、`match`、`join`、`ready`、`input`、`resume` 和 `leave` 的示例见 [基础协议](protocol.md)。

## 注册人数范围和推进周期

```java
@Bean
GameType rummy() {
    return new GameType("rummy-demo", 6, RummyGame::new, 2, true, GameFamily.RUMMY, 500);
}
```

这个注册允许每房 2 至 6 人，随机分配空座位，目标推进间隔为 500 毫秒。`new GameType(id, seats, factory)` 创建固定人数的注册，按座位号顺序入座，目标间隔为 100 毫秒。工厂为每个房间创建一个独立的 `Game`。`Game.start(List<Integer>)` 在开局时收到实际参与的座位号，随机座位可能不连续。

回合制玩法实现 `Game.Timed` 后，可以在 `tick()` 内处理回合超时或自动出牌，客户端收到的模式为 `TURN_BASED`。实时玩法实现 `Game.Realtime`，模式为 `REALTIME`。输入、周期回调和视图生成在同一个房间锁内串行执行。`Room.ticks()` 返回已完成的周期回调次数。实际推进频率受调用 `Rooms.step()` 的周期限制，一次调用最多推进一步。

玩法可以在 `Game.bind(RoomContext)` 中保存本房间的只读上下文。`code()` 返回房号，`channel()` 返回普通队列或邀请队列的渠道，通过其他入口创建的房间返回 `null`。`playerId(seat)` 可在输入、超时和结算回调中解析当前座位的账号，空座或匿名玩家返回 `null`。常驻桌台在 `enter` 和 `depart` 回调中均可读取相应玩家。异步结算可在回调中先记录账号、房号和渠道，避免稍后访问时该座位已换人。

`GameFamily` 提供 `FISHING`、`LUDO`、`ROULETTE`、`RUMMY`、`SLOT`、`UNO` 和 `CUSTOM`。同一家族可注册多个独立游戏 ID。发牌、出牌、结算等规则由业务玩法实现。轮盘或老虎机可使用 `Game.Round.at(epochMillis, durationSeconds)` 取得按 Unix 时间对齐的局号和本局已过秒数。

## 排队与成局

| 客户端指令 | 服务端行为 |
| --- | --- |
| `{"op":"createSized","game":"rummy-demo","capacity":3}` | 创建指定人数的私人房，全部在线并准备后开局。`capacity: 0` 允许在最少人数和最大人数之间开局，所有已入座玩家均须在线且已准备。 |
| `{"op":"enqueue","game":"rummy-demo","channel":"east","capacity":4}` | 按游戏、渠道和目标人数进入先到先排的队列。参与者收到 `queued`，其中 `waiting` 为当前人数。满员自动成局。 |
| `{"op":"assemble"}` | 一名排队者请求提前成局。达到游戏注册的最少人数后，框架按队列实际人数建房。 |
| `{"op":"cancelQueue"}` | 退出排队并收到 `queueLeft`，其他排队者收到人数更新。关闭连接也释放排队名额。 |

成局时每人收到自己的 `joined`、令牌和 `state`。排队者同时只能持有一个队列名额，已占座的账号可以通过重连回到原座。原有 `match` 快速匹配直接分配座位，独立于等待成局的队列。容量上限由游戏注册控制。每个目录最多容纳 65,536 个等待者，渠道键最长 128 个字符。

## 邀请码

| 客户端指令 | 服务端行为 |
| --- | --- |
| `{"op":"inviteCreate","game":"rummy-demo","channel":"east","capacity":4,"ttlSeconds":300,"digits":6}` | 返回 `invite`，含 `code`、游戏、渠道、容量和 Unix 毫秒到期时间 `expiresAt`。 |
| `{"op":"inviteLookup","code":"123456"}` | 查询邀请的配置和到期时间。 |
| `{"op":"enqueueInvite","code":"123456"}` | 加入该邀请码专属队列。邀请人与受邀人都通过此指令入队。 |
| `{"op":"inviteRenew","code":"123456","ttlSeconds":600}` | 创建者从当前时间重新设置有效期，收到新的 `invite`。 |
| `{"op":"inviteRevoke","code":"123456"}` | 创建者收到 `inviteRevoked`。排队者收到 `queueLeft`，其中 `reason` 为 `revoked`。 |

邀请码支持 4 至 9 位数字，有效期为 1 至 86,400 秒，每个目录最多持有 4,096 个有效邀请。到期后，等待者收到 `queueLeft` 并释放名额，原因为 `expired`。匿名连接断开会撤销它创建的邀请。账号创建的邀请可由同一账号后续续期或撤销。已经成局的玩家继续对局。

## 房内消息与连接替换

`{"op":"chat","text":"大家好","contentType":0}` 向本房间在线成员广播 `chat`。`contentType` 的取值由业务客户端约定。`{"op":"voice","body":"AQID"}` 用 Base64 承载音频片段并广播 `voice`。聊天文本、Base64 字符串的上限均为 8,192 个 UTF-16 码元，整条消息还须满足传输的单帧大小限制。广播中的 `room`、`seat`、`playerId` 由服务端从当前座位填入，匿名座位的 `playerId` 为 `null`。

`Rooms.roomOf(peer)` 查询连接的活动房间，`roomOfPlayer(id)` 也可查到断线保留的座位。`Room.players()` 提供座位号、账号 ID 和在线状态。`Rooms.get(code)`、`all()` 和 `queues()` 供业务端查询房间与队列。

服务端可调用 `Rooms.create(gameId, capacity)` 预建普通空房。首位玩家加入前，房号一直有效；玩家通过 `join` 入座，再按通常的 `ready` 流程开局。未使用的预建房可用 `Rooms.close(code)` 关闭。

`Rooms.removeSeat(code, seat)` 按座位清退，`Rooms.removePlayer(playerId)` 按账号清退。两者均会释放离线保留席位并使原重连令牌失效。在线玩家收到 `left`。`Rooms.queueMembers(game, channel, capacity, invite)` 返回按入队先后排列的只读账号 ID 快照，匿名连接对应 `null`。查询普通队列时 `invite` 传 `null`，查询邀请队列时传邀请码，空队列返回空列表。

认证完成后，`Rooms.replacePlayer(id, peer)` 可以将旧连接的房间、序号和玩法状态交给同一账号的新连接，并更新令牌。账号绑定的座位要求重连者具备同一身份。游戏服务端可调用 `Rooms.replaceSeat(code, seat, peer)` 让另一参与者或机器人接手已有座位。

## 常驻桌台

对持续开放的捕鱼、轮盘等玩法，实现 `Game.Table`，并由服务端调用 `Rooms.openTable(gameId, capacity)`。桌台创建时收到 `start(List.of())`，即刻进入 `PLAYING`。玩家用房号 `join` 后即可操作。游戏从 `enter(seat)` 和 `depart(seat)` 得知座位变化。桌上无人或玩家暂时断线时，桌台持续按注册间隔推进。`Rooms.close(code)` 关闭桌台，释放占用的座位，并向在线参与者发送 `left`。

房间、队列与邀请数据保存在创建它们的进程内。多节点部署需要将属于同一房间或队列的请求路由到相应的实例。

## 渠道、房型与门票配置

`RoomSettings.fromGames` 接受旧式三层键，例如 `3g4g`、`1f,2f`、`dr`。先选指定游戏，有该游戏配置就只在其中查价，即使它是空配置。缺少指定游戏时选默认游戏 `dg`。两者均缺失时，按输入遍历顺序合并各游戏的原始渠道键，后出现的同名键覆盖先前的整份房型配置，再展开分组键。

在选定配置内，查找顺序依次为本渠道本房型、本渠道默认房型、默认渠道本房型、默认渠道默认房型。全部落空时返回 `null`。`RoomSettings.fromPlatforms` 直接接受旧式渠道与房型两层配置。`ticketPrice(BigDecimal, int)` 将美元乘兑换率后向零取整，`dollars(int, int)` 将门票除兑换率并四舍五入保留两位小数。
