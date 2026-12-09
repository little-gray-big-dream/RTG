# 渠道余额与结算

配置 `rtg.platform.base-url` 或 `rtg.platform.discovery-service` 后，Spring 会提供 `ChannelGames`。业务服务从已认证的服务端会话取得 `ChannelGames.Player`。账号、令牌、游戏、交易金额和回合号由游戏服务器确定。

```java
var identity = sessions.find(playerId);
var player = identity.channelPlayer();
var balances = channels.balances(player);
var bet = new ChannelGames.Change(-18, modelId, roundId, "spin");
Long remaining = channels.change(player, bet, ChannelGames.Coin.REGULAR);
```

示例中的 `sessions` 是 `SessionGateway`，`channels` 是注入的 `ChannelGames`。业务代码需先确认玩家已通过渠道认证，且 `identity` 和 `channelPlayer()` 均存在。`Change.amount()` 为正表示派彩，零和负数表示下注，渠道请求的 `num` 取绝对值。`modelId` 是 64 位整数，`roundId` 会原样发给平台。

| 方法 | 平台操作 | 返回值 |
| --- | --- | --- |
| `balance`、`balances` | `getUserInfo`，`isInit=false` | 当前余额，或普通币与体验币的余额对。平台错误转为负错误码，空响应为 `-1` |
| `trialCoinAmounts` | 带本次扩展参数的 `getUserInfo` | `[balance, trialCoin]`，平台报错或空响应时为 `null` |
| `change`、`changeByHosting` | `submitFlow`、`submitFlowByHosting` | 所选币种的剩余金额，成功但未提供金额时为 `null` |
| `changeBalances` | `submitFlow`，省略 `coinType` | 返回两个余额，平台报错或空响应时为 `null` |
| `freeze`、`unfreeze` | `freeze`、`unfreeze` | 返回完整平台响应，解冻带上本次 `balance` |
| `liveHeartbeat` | `submitMessageLiveMe` | 返回 `status`、`goldChange`、`message`，锁冲突返回状态 `"708"`，其他平台错误为 `null` |
| `liveDetail`、`liveCode` | `submitDetail`、`getLiveMeCode` | 明细返回是否成功，授权码在平台报错时返回空串 |
| `rank`、`stage` | `sendRank`、`sendStageChange` | 上报回合排名或阶段变化，调用异常传给业务服务 |

单币流水中，普通币的 `coinType=1`，体验币的 `coinType=3`。平台回包非零错误码转为负值，空响应为 `-1`。流水调用超时返回 `-9999`，其他调用或金额解析异常返回 `-9998`。双币流水遇到这两类异常时，两个金额字段都带相同错误码。流水方法只提交一次请求。超时可能发生在平台已入账之后，业务服务应按交易回合与渠道结果核对。

登录命令的 `ext` 可以是 JSON 对象，也可以是该对象序列化后的字符串。例如，`"ext":{"open_id":"u42","ext":{"table":2}}` 会向平台发送 `openId` 和字符串字段 `ext`，后者的值为 `{"table":2}`。内层 `ext` 已经是字符串时直接透传。比如 `service_node` 和 `serviceNode` 都映射为 `serviceNode`。扩展对象内的同名渠道字段优先于登录命令的顶层渠道字段。

登录和余额查询只发送平台支持的用户信息字段。`game_result` 等流水专用字段存入服务端玩家会话，提交流水时作为 `gameResult` 发送。登录令牌、`appKey` 和 `gameId` 采用登录命令的顶层值，`ip` 取自连接，登录请求的 `isInit` 固定为 `true`。如果平台在 HTTP 错误响应的 JSON 中提供非零整数 `code`，客户端收到 `PLATFORM_<code>`。网络故障或无业务码的 HTTP 错误返回 `PLATFORM_UNAVAILABLE`。

流水金额、币种、交易类型及回合号取自服务端参数。冻结和解冻使用认证时取得的完整 `accountNum` 和当前渠道的 `ext`。

需要保护结算中的账号时，业务服务在冻结前调用 `sessions.settlementPending(playerId, true)`。结算期间，新连接尝试接管该玩家会收到 `SETTLEMENT_PENDING`。渠道确认解冻，或确认冻结从未生效后，调用 `sessions.settlementPending(playerId, false)`。渠道结果仍待核实时保持保护。此会话标记保存在当前 JVM 内。
