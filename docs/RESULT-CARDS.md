# 工具结果原生卡片 设计

状态：已实现（#119，2026-12）。方案稿写于 2026-10-30；实现与原稿的差异见文末 §8。

## 0. 第一性原理

一次工具调用的结果有两个读者，需求完全不同：

| | 模型 | 用户 |
|---|---|---|
| 要什么 | 完整、精确、可推理的文字 | 一眼看懂的结论，能直接接着用 |
| 怕什么 | 多余 token、提示词前缀被改动（缓存失效） | 一屏日志、找不到结果、结果用不了 |

现在两者共用一份文字。用户看到的是“工具名 + 参数摘要”，展开才是给模型的原文。查到的天气、设好的闹钟、生成的文件，都埋在折叠行里。

所以要做的是**两条通道**：给模型的文字照旧，原样进引擎；另外给用户一份结构化卡片数据，只存在 App 本地，模型永远看不到，因此不影响 token 和缓存。

三条约束：
1. **卡片是类型化的数据，不是任意界面描述**。工具只能从一组固定的卡片类型里选一种填字段，界面由 App 统一绘制。这样风格一致、能做无障碍、不会被工具输出注入奇怪的界面，后续加工具也不用写界面代码。
2. **卡片上的操作只做“不经过模型的本地操作”**：打开、复制、分享、播放、导航、撤销。会改变手机状态的操作要么是撤销刚做的事，要么回到对话里让模型做。
3. **没有卡片时一切照旧**，现有的工具行就是降级方案。

## 1. 数据流

```
设备工具 ToolResult(content=给模型的文字, card=Card?)
   │ content ──► 能力桥 ──► 引擎 ──► 模型      （不变）
   │ card ─────► SessionStore.appendLocal("app/card", {callId, card})   （只在本机）
引擎内置工具（bash、web_search、文件读写…）
   └─ App 侧 CardDerivers 按工具名从参数和结果文字推导 card（同样只在本机）
界面：Projection 按 callId 把 card 挂到对应工具调用上
```

- `Card` 是 `@Serializable` 的密封类，存在会话事件表里（已有的本地事件机制，和 `app/notice` 一样），会话导出、恢复都跟着走。
- 图片、缩略图不进事件表：存成会话目录下的文件，卡片里只放路径；会话删除时一起删。
- 单张卡片序列化后不超过 16KB；列表最多 20 项，超出写“还有 N 项”。

## 2. 卡片类型

| 类型 | 字段 | 典型来源 |
|---|---|---|
| **Facts** 键值 | 标题、图标、若干“标签：值”行、强调值（可选） | 设备状态、电量、存储、设置读取 |
| **List** 列表 | 标题、项目（标题、副标题、缩略图、点击动作）、总数 | 联系人、短信、通知、日历、文件列表、搜索结果、App 列表 |
| **Media** 媒体 | 图片/视频/音频路径、尺寸、时长 | 截图、拍照、录音、生成的图片 |
| **File** 文件 | 文件名、大小、类型、路径、是否新建 | 写文件、下载、导出、压缩包 |
| **Place** 地点 | 名称、地址、经纬度、精度 | 定位、地址查询 |
| **Event** 日程/提醒 | 标题、时间、重复规则、地点 | 日历新增、闹钟、计时器、自动化规则 |
| **Change** 状态变更 | 项目名、旧值 → 新值、是否可撤销 | 音量、亮度、勿扰、Wi-Fi、蓝牙、系统设置写入 |
| **Message** 消息 | 收件人、内容、渠道、状态（已发/草稿） | 发短信、回复通知、分享到 App |
| **Link** 网页 | 标题、域名、摘要、图标 | 网页读取、浏览器打开 |
| **Screen** 屏幕 | 截图缩略图、App、做了什么 | 接管、后台屏关键步骤 |

卡片类型只增不改：新增类型时旧版本 App 读到不认识的类型就降级成工具行。

## 3. 操作

每张卡片最多 3 个操作，从固定的动作类型里选：

| 动作 | 说明 |
|---|---|
| `open` | 打开文件 / 网址 / App / 系统设置页（Intent，FileProvider 授权） |
| `copy` | 复制一段文字（值、地址、号码） |
| `share` | 系统分享面板 |
| `play` | 内嵌播放音频、视频，看大图 |
| `navigate` | 用地图 App 打开地点 |
| `undo` | 撤销刚做的状态变更：工具执行时记下旧值，点一下直接恢复，不经过模型；恢复后卡片标“已撤销”，并往对话里记一条本地备注，让模型下一轮知道 |
| `ask` | 带着这张卡片的上下文往输入框填一句话，比如“把这个文件发给…”，由用户确认发送 |

`undo` 是唯一会改手机状态的卡片操作，限制为：只撤销同一次调用改的那一项；只在本轮结束后 10 分钟内可用；值已经被别人改过就提示不能撤销。

## 4. 界面

- **对话流**：带卡片的工具调用，折叠行下面直接显示卡片，不用展开。连续多次同类调用（比如读了 5 次屏）只显示最后一张卡。读屏、点击这类过程步骤默认不出卡片，只有截图、接管这种关键时刻出 Screen 卡。
- **最终回答下方**：本轮产生的“成果类”卡片（File、Media、Event、Message、Change、Place）汇总在回答下面，即使工具行被折叠进步骤组也看得到。这是用户最常要找的东西。
- **轨迹视图**：检查器里同时显示卡片和给模型的原文，方便对照。
- **悬浮球 / 快捷面板**：任务结束时状态胶囊显示最后一张成果卡片的一句话摘要（例如“已设 7:30 闹钟”），点开回到对话。
- 视觉沿用现有设计令牌（dsh 风格），浅色、深色都适配；卡片有完整的无障碍描述。

## 5. 每个工具出什么卡

| 工具 | 卡片 | 操作 |
|---|---|---|
| `alarm_set` | Event | open（时钟 App） |
| `calendar_add` / `calendar_read` | Event / List | open、ask |
| `contacts_search` | List（姓名、号码） | copy、open（拨号/联系人） |
| `rule_create` / `rule_list` | Event / List | open（自动化页） |
| `clipboard_get` | Facts | copy |
| `sms_send`、`notification_reply`、`share_to_app` | Message | open |
| `sms_read`、`call_log_read`、`notification_list` | List | open |
| `volume_set`、`brightness_set`、`dnd_set`、`sound_mode`、`wifi_toggle`、`bluetooth_toggle`、`mobile_data_toggle`、`setting_put`、`flashlight` | Change | undo |
| `device_status`、`setting_get`、`app_info` | Facts | — |
| `location_get` | Place | navigate、copy |
| `file_write`、`file_move`、`archive_create`、`archive_extract` | File | open、share |
| `file_list`、`file_search` | List | open |
| `screen_capture`、`browser_screenshot` | Media | play、share |
| `hand_to_user` 及自动接管 | Screen | — |
| `app_launch` | 不出卡（过程步骤） | — |
| 引擎 `web_search` | List（标题、域名） | open |
| 引擎 `web_fetch`、`browser_read` | Link | open、copy |
| 引擎 `write`、`edit` | File（编辑时显示改动行数） | open、share |
| 引擎 `bash` | 不出卡（保留终端视图） | — |

## 6. 实现要点

- `Card` 模型与 `CardAction`：`core/capability/Card.kt`；`ToolResult` 加 `card` 字段，和 `outcome`、`screen` 一样只在本机。
- `CapabilityHub` 在调用完成时把 card 写成 `app/card` 本地事件（带 callId、工具名）。
- `CardDerivers`：引擎内置工具的推导规则，纯函数，单元测试覆盖。
- `Projection` 把 card 挂到工具块上；`feature/conversation/cards/` 下每种类型一个 Composable。
- `UndoLedger`：Change 卡片的旧值，按 callId 存，过期清理。
- 测试：每个工具的卡片快照测试（JVM），Compose 预览覆盖每种类型的浅色和深色。
- 校验：卡片数据从不进入 `content`。加一个单元测试，断言能力桥发给引擎的 JSON 里没有 card 字段。

## 7. 不做的

- 不让工具或模型自由描述界面（不做任意 UI DSL）。
- 不在卡片上直接执行新的写操作；除了撤销，要做的新事都回到对话里。
- 不把卡片内容回传给模型；用户在卡片上做了撤销，只记一条本地备注。

## 8. 实现说明与偏差

代码：`core/capability/Card.kt`（类型、动作、`Cards` 编解码与大小限制）、`CardDerivers.kt`、`UndoLedger.kt`；`core/session/CardRules.kt`、`Projection.kt`（`app/card`、`app/undo`、`CardNotes`）；界面 `feature/conversation/cards/`（每种类型一个 Composable，`CardPreviews.kt` 有全部类型的浅色、深色预览）。

- **引擎工具的卡片在投影时推导，不入库**。`CardDerivers` 是 `(工具名, 参数, 结果文字, meta) → Card?` 的纯函数，`Projector` 在没有 `app/card` 的成功调用上调用它。好处：远程（SSH）会话和旧会话同样有卡片，规则改进后旧记录也跟着变。dsh 的 `web_search` / `write` / `edit` 结果带结构化的 `meta`（来源列表、diff），优先用它，没有时才解析文字。`browser_read` 虽是设备工具，结果文字自带 URL 和标题，也走推导。推导出的链接只接受 http(s)。
- **Media 卡复用 #102**：截图类工具（`screen_capture`、`browser_screenshot`）的图片本来就由 `ShotStore` 存在会话目录（`files/shots/<会话>/`），`CapabilityHub` 直接把这个文件做成 Media 卡，卡里只放文件名；显示用 `ChatImage`，查看、分享、保存用同一个查看器。会话删除时目录一起删，分叉时一起复制。原来折叠行下的截图预览在有卡片时不再重复显示。
- **撤销后的“本地备注”**：`app/undo` 记录（`callId`、给用户的 `text`、给模型的 `note`）。卡片显示“已撤销”和恢复后的值；模型在用户下一条消息前面多收到一个以 `[DSH note] ` 开头的文字块（`CardNotes.pending`：上一条用户消息之后的撤销记录），对话气泡里不显示它。没有在对话流里另起一行提示：轮次已结束，单独的提示行会变成一个没有用户消息的空轮次。
- **撤销规则**：`UndoLedger` 按会话 + callId 记“怎么读当前值、怎么恢复、调用留下的值”。本轮结束前（会话还在运行时）按钮显示“本轮结束后可撤销”且不可点；结束后 10 分钟内可用，过时按钮消失；当前值不等于调用留下的值时拒绝（“之后又被改过”）。账本只在内存里：App 重启后不能再撤销，这是有意的保守选择。只有真的改了值才出 Change 卡：开关类工具走系统面板（需要用户自己点）或本来就是目标状态时不出卡。`setting_put` 撤销时，原来不存在的键用 `settings delete` 恢复。
- **出现位置**：轮次进行中，卡片显示在对应工具行下面（步骤组折叠时显示在组标题下面）；轮次结束后，成果类卡片（File、Media、Event、Message、Change、Place）移到回答下方的“本轮结果”，其余类型留在过程里。“连续同类只显示最后一张”按卡片的主题判断（同一文件、同一设置项、同一工具的读取类卡片），消息、日程、接管每次都单独显示，避免写了三个文件只看到一个。
- **悬浮球**：任务正常完成时，状态胶囊显示本轮最后一张成果卡的一句话摘要（`CardText.summary`）；快捷面板用同一个对话流，回答下面同样有“本轮结果”。
- **检查器**：轨迹视图里工具记录的“输出”页先显示卡片（只读，没有撤销），再显示给模型的原文。
- **远程会话**：没有设备卡片；推导出的 File 卡显示“在电脑上：路径”，隐藏打开 / 分享；链接照常打开。
- **卡片文字在创建时本地化**（和 `app/notice` 一样），之后切换语言不会改写已有卡片。
- **打开动作的目标**：`http(s)`、`tel:`、`sms:`、`geo:`、`mailto:`、文件路径（共享存储走 FileProvider；App 私有目录只放行引擎的 HOME，复制到缓存后分享）、`app:<包名>`、`action:<Intent action>`、`category:<category>`、日历和通话记录的 content URI、`dsh:automation`。其他 scheme 一律不打开。
- **`ask` 动作**：目前只在日历卡片上（“根据这些日程，帮我…”、“关于日程「…」，…”），填到输入框末尾，由用户补完发送。
- **测试**：JVM 测试覆盖类型编解码与未知类型降级、16KB / 20 项限制、每条推导规则、投影（卡片先于调用到达、撤销标记、备注只发一次且不进气泡）、显示规则、撤销账本的三条限制、悬浮球摘要，以及“能力桥发给引擎的 JSON 里没有卡片数据”（`CardIsolationTest`）。设备工具构造卡片的代码依赖系统服务，没有逐工具的 JVM 快照测试，以编译和代码审查为准；界面以 `CardPreviews.kt` 的浅色 / 深色预览为准，未在真机上验证。
