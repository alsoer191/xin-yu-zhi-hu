# AI 树洞 · DeepSeek 接入说明

> 用途：说清「AI 树洞」这个功能到底是**怎么靠调用 DeepSeek API 实现**的，以及哪些部分是刻意不去做的。
> 覆盖：调用链路 / 请求体逐字段 / 提示词与边界设计 / 危机拦截 / 失败兜底 / 配置与安全 / 常见误区 / 后续演进
> 涉及文件：
> - 后端 `src/main/java/com/psy/xinyuzhihu/controller/AiController.java`
> - 后端 `src/main/java/com/psy/xinyuzhihu/service/AiService.java`
> - 后端 `src/main/java/com/psy/xinyuzhihu/dto/AiChatDTO.java`、`vo/AiChatVO.java`、`vo/AiStatusVO.java`
> - 配置 `src/main/resources/application.yml`（`app.ai.deepseek.*`）
> - 前端 `D:\vue3_first\xin-yu-zhi-hu\src\views\student\AiPlaceholder.vue`
>
> 说明时间：2026-10

---

## 目录

- [0. 一句话结论](#0-一句话结论)
- [1. 调用链路](#1-调用链路)
- [2. DeepSeek 调用的四个部件](#2-deepseek-调用的四个部件)
- [3. 三个关键设计（为什么这么写）](#3-三个关键设计为什么这么写)
- [4. 树洞刻意不做的事](#4-树洞刻意不做的事)
- [5. 配置与安全](#5-配置与安全)
- [6. 常见误区](#6-常见误区)
- [7. 后续可做的演进（含代价）](#7-后续可做的演进含代价)
- [附录](#附录)

---

# 0. 一句话结论

**这个功能已经实现并且是通的。** 它的全部内容就是：

> 把一条用户消息，连同一段系统提示词，POST 到 `https://api.deepseek.com/chat/completions`，
> 再从返回的 `choices[0].message.content` 里把文本抠出来，包进 `R.ok()` 回给前端。

没有别的魔法。DeepSeek 的 API 是**无状态的文本接口**：它不执行任何代码、不记得上一句话、不认识你的数据库。
所谓「对话」，是你每次自己把消息拼好发过去造出来的。

---

# 1. 调用链路

## 1.1 涉及的文件

| 层 | 文件 | 职责 |
|---|---|---|
| 前端页面 | `AiPlaceholder.vue` | 状态卡、消息气泡、危机提示条、输入框 |
| 前端 API | `src/api/ai.js` 的 `getAiStatus()` / `chat({ message })` | 发请求 |
| 控制器 | `AiController`（`/ai`） | `GET /ai/status`、`POST /ai/chat` |
| 服务 | `AiService` | 危机词判定 → 调 DeepSeek → 兜底 |
| 入参 | `AiChatDTO` | `message`，`@NotBlank` + `@Size(max=2000)` |
| 出参 | `AiChatVO` | `reply` + `crisis` |
| 配置 | `application.yml` → `app.ai.deepseek` | `api-key` / `base-url` / `model` / `timeout-seconds` |

## 1.2 一次请求的完整走向

```
浏览器 AiPlaceholder.vue
   │  POST /ai/chat   body: { "message": "最近有点撑不住" }
   ▼
AiController.chat()                      @Valid 校验：非空、≤2000 字
   │
   ▼
AiService.chat()
   │
   ├─ ① containsCrisis(message)  命中危机词？
   │        └─ 命中 → 直接返回 CRISIS_REPLY（固定文案），**不调用模型**
   │
   └─ ② callDeepSeek(message)
            │
            │  POST https://api.deepseek.com/chat/completions
            │  { model, stream:false, temperature, max_tokens, messages:[system, user] }
            ▼
        ┌─────────────────────────────┐
        │  DeepSeek（无状态，只认这一 │
        │  次请求里的那两条 messages）│
        └─────────────────────────────┘
            │  200 → choices[0].message.content
            │  超时 / 额度 / 网络异常 → FALLBACK_REPLY（兜底，不外抛）
            ▼
        AiChatVO { reply, crisis }
   │
   ▼
R.ok(vo)  →  { "code":200, "msg":"操作成功", "data":{ "reply":"…", "crisis":false } }
   │
   ▼
前端把 reply 追加成一条 ai 气泡；crisis=true 时额外渲染「请优先联系真人」提示条
```

## 1.3 为什么是「后端调模型」而不是「前端直连」

API key 只存在于后端 `application.yml`，前端拿不到。前端只认自己后端的 `/ai/chat`。
这条边界别破坏：一旦让浏览器直连 DeepSeek，key 就等于公开了，而且没法做权限和额度控制。

---

# 2. DeepSeek 调用的四个部件

任何一次「调用大模型」，拆开都只有这四件事。对应到本项目的代码：

| 部件 | 代码位置 | 实际内容 |
|---|---|---|
| ① 请求地址 | `AiService.java:174-175` | `baseUrl + "/chat/completions"` → `https://api.deepseek.com/chat/completions` |
| ② 请求头 | `AiService.java:161-162` | `Content-Type: application/json` + `Authorization: Bearer <api-key>` |
| ③ 请求体 | `AiService.java:164-172` | `model` / `stream` / `temperature` / `max_tokens` / `messages` |
| ④ 取回复 | `AiService.java:181` | `choices[0].message.content` |

## 2.1 请求体逐字段

```json
{
  "model": "deepseek-chat",
  "stream": false,
  "temperature": 0.7,
  "max_tokens": 800,
  "messages": [
    { "role": "system", "content": "<SYSTEM_PROMPT 那一大段>" },
    { "role": "user",   "content": "最近有点撑不住" }
  ]
}
```

| 字段 | 当前取值 | 说明 |
|---|---|---|
| `model` | `deepseek-chat` | 遗留别名。实测服务端返回的 `model` 字段是 `deepseek-flash`，即被路由到新模型，仍可用 |
| `stream` | `false` | 一次性返回完整文本。改成 `true` 才是逐字下发（见 7.1） |
| `temperature` | `0.7` | ⚠️ **当前实际不生效**，原因见 6.3 |
| `max_tokens` | `800` | 输出上限。系统提示词要求「2~5 句话」，800 足够 |
| `messages` | 两条 | 只有「系统提示词 + 本轮消息」，**没有历史**（见 4.1） |

`messages` 里 `role` 的含义：

- `system`：给模型的角色设定与边界，用户看不见，优先级最高。
- `user`：用户说的话。
- `assistant`：模型自己说过的话（多轮时要把历史里模型的回复也放回来）。
- `tool`：工具执行结果（本项目没用到）。

## 2.2 响应体怎么取

```java
String reply = node.path("choices").path(0).path("message").path("content").asText("");
```

用 `path()` 而不是 `get()` 是有意的：`path()` 在任何一层字段缺失时返回 `MissingNode` 而不是抛异常，最后 `asText("")` 得到空串，落到 `reply.isBlank()` 判断上走兜底文案。整条链路不会因为模型返回了意外结构而 500。

---

# 3. 三个关键设计（为什么这么写）

## 3.1 系统提示词：把模型按回「陪伴者」

`AiService.java:51-74` 的 `SYSTEM_PROMPT` 不是可有可无的装饰，它承担的是**产品立场的执行**：

- 明确「你是共情陪伴者，不是医生，也不是心理咨询师。不做诊断、不判断病情、不推荐药物」；
- 明确危机话题的回应方式（先接住情绪 → 不说教 → 引导求助渠道 12356）；
- 明确隐私要求（不询问、不复述姓名学号手机号）；
- 明确篇幅（2~5 句，不列标题）。

**不写这段会怎样**：这个模型的默认人格是「乐于助人的助手」，它会主动给人下判断、推荐就医甚至给药。系统提示词是把通用助手改造成「树洞」的唯一手段。

## 3.2 危机词拦截：放在调模型之前

`AiService.java:134`：

```java
if (containsCrisis(message)) {
    vo.setReply(CRISIS_REPLY);
    vo.setCrisis(true);
    return vo;      // 到这里就结束了，没有 HTTP 请求
}
```

为什么不让模型去处理危机话题：

1. **不可靠** —— 模型可能说教、可能复述用户的负面表述、也可能忘记引导求助；
2. **不可控** —— 固定文案是逐字审过的，能保证一定包含 12356 热线；
3. **免费且即时** —— 不花 token，不等待网络。

词表（`AiService.java:96-99`）刻意收得很窄，只放「明确的自伤/自杀意图」词，不放「难受 / 焦虑 / 压力大」这类**正常表达**——否则树洞会频繁误触发固定文案，反而伤体验。

这里的 `crisis` 只是「本轮输入命中了词表」的标记，**不是诊断结论**。前端据此在气泡旁多渲染一条提示，仅此而已。

## 3.3 失败兜底：不把异常抛给前端

`AiService.java:183-187` 把模型侧的一切故障（超时、额度耗尽、网络不通）都收敛成一句 `FALLBACK_REPLY`。

理由很简单：这个页面的用户可能正处于情绪低谷。这时候弹一个「系统繁忙，请稍后重试」或者 500 错误页，是最糟的处理方式。宁可回一段安稳的话并带上求助渠道。

代价要说清楚：**故障对运维是不可见的**——只有一行 `log.warn`。如果将来要监控模型可用性，得在这里加指标埋点，但**不要**改成向上抛异常。

---

# 4. 树洞刻意不做的事

这一节比「做了什么」更重要。这些「不做」都写进了代码注释，改代码前先读这一段。

## 4.1 不保存消息、不关联身份 → 所以是单轮

`AiChatDTO` 只收一条 `message`，**不带会话历史**；数据库里没有对应的对话表。

多轮上下文在技术上很容易实现：服务端按会话把历史存下来，每次请求把历史一起发给模型。但**树洞刻意不做**，因为：

- 多轮意味着「按用户存储对话记录」；
- 而树洞的产品定义是「匿名说说话」——不做身份关联、不留存。

这两件事直接冲突。所以写这一版时选择了单轮，**这是隐私边界，不是功能没写完**。前端页面注释里也写了同一条边界。

## 4.2 不做诊断、不建工单

`AiService` 类注释里明确写了：**不做「自动建工单 / 通知辅导员」**。

原因：树洞不保存消息、不把单条消息关联到具体学生（学生只是「匿名说说话」），**没有可转介的对象**。要做危机转介，正确入口是测评那条闭环：

```
学生作答量表 → ScoringEngine 判定（可解释的规则） → 命中危机 → 生成预警工单 → 辅导员处置
```

不变量：**判定类的结论一律交给可解释的量表规则，模型只负责「陪你说说话」。** 前端在危机回复旁只提示「请优先联系真人」，不声称系统已经通知了谁。

---

# 5. 配置与安全

## 5.1 现有配置项

`application.yml` → `app.ai.deepseek`：

| 配置项 | 当前值 | 说明 |
|---|---|---|
| `api-key` | 明文写在配置文件里 | 见 5.2，**待处理** |
| `base-url` | `https://api.deepseek.com` | OpenAI 兼容地址，不需要 `/v1` 后缀 |
| `model` | `deepseek-chat` | 遗留别名，实测路由到 `deepseek-flash` |
| `timeout-seconds` | `60` | **读超时**；连接超时在 `AiService` 构造器里硬编码为 5s |

超时为什么给 60 秒：非流式生成时模型要把整段话想完才一次性返回，慢的时候要 10~30 秒。设太短会**误杀正常回复**，把好请求变成兜底文案。

## 5.2 待处理：key 轮换与环境变量注入

配置文件里那行注释自己已经写了：

> ⚠️ 这个 key 曾在对话里明文出现过，演示结束后建议到 DeepSeek 后台轮换（rotate）。

要做的两件事：

1. **轮换**：去 https://platform.deepseek.com/api_keys 删掉旧 key，新建一个。
2. **改成环境变量注入**，不要提交进仓库：

```yaml
app:
  ai:
    deepseek:
      api-key: ${DEEPSEEK_API_KEY:}
```

启动时先设置环境变量：

```powershell
$env:DEEPSEEK_API_KEY = "sk-新的key"
.\mvnw.cmd spring-boot:run
```

`${DEEPSEEK_API_KEY:}` 里那个 `:` 后面的空值是默认值——不设置时注入空串，让 `AiService` 在启动阶段不报错、调模型时走兜底，而不是整个应用起不来。

> 注：本文档**不记录** key 的实际值。

## 5.3 接口权限

在 `SecurityConfig` 里：

| 路径 | 权限 | 理由 |
|---|---|---|
| `GET /ai/status` | `permitAll` | 只读状态，不含模型调用 |
| `POST /ai/chat` | `hasRole("STUDENT")` | 每调一次都花模型额度，不能开给匿名 |

设计意图写在注释里：「必须是登录学生，避免匿名刷掉 DeepSeek 额度」。

---

# 6. 常见误区

## 6.1 模型记得上一句吗？

**不记得。** DeepSeek 的 `/chat/completions` 完全无状态，每次请求都是独立的一次。所谓「AI 记得我」的感觉，是调用方每次把完整历史重新放进 `messages` 造出来的。

本项目只放了两条（system + 本轮 user），所以树洞确实「不记得」，这与产品设计一致。

## 6.2 `deepseek-chat` 是不是过时了？

是遗留别名，但**仍可用**。实测（2026-10）返回体里的 `model` 字段是 `deepseek-flash`，说明服务端把它路由到了新模型。

目前 DeepSeek 官方文档里的模型名是 `deepseek-flash` 和 `deepseek-v4-pro`。要不要改配置随你——不改也能跑，改了语义更清楚：

```yaml
model: deepseek-flash
```

## 6.3 为什么 `temperature: 0.7` 设了不生效？

这是本项目里**唯一一个「写了但没起作用」的配置**。

原因：DeepSeek 的**思考模式默认是开启的**，而思考模式**不支持** `temperature`、`presence_penalty`、`frequency_penalty` 这三个参数——传了不会报错，但**会被忽略**。

`AiService.java:167` 传了 `temperature`，但请求体里从未传 `thinking`，所以走默认值 → 思考模式开启 → `temperature` 被忽略。

三种处理方式，按场景选：

| 方案 | 请求体 | 效果 |
|---|---|---|
| A. 明确关掉思考模式 | `"thinking": {"type": "disabled"}` | `temperature` 开始生效，响应更快，适合「共情聊天」这种不需要推理的场景 |
| B. 明确开启并控制强度 | `"thinking": {"type": "enabled"}` + `"reasoning_effort": "low"` | 保留思考，但要接受 `temperature` 无效 |
| C. 删掉那一行 | 不动 | 别留一个「看起来在调参其实没生效」的配置误导后来的人 |

**推荐 A**：树洞是共情陪伴，不需要深度推理，关掉思考模式既省 token 又快。

## 6.4 为什么前端是「正在回复…」而不是逐字出现？

因为 `stream: false`。整个回复在服务端一次拿到，前端只能在等待期间显示一个占位气泡（`AiPlaceholder.vue` 的 `ai__msg--typing`）。想变成打字机效果见 7.1。

---

# 7. 后续可做的演进（含代价）

## 7.1 流式输出（推荐，代价最小）

**收益**：首字延迟从 3~10 秒降到 1 秒以内，体感差别很大。

**改动**：

1. `AiService`：`stream=true`，用 `RestTemplate.execute()` 或 `WebClient` 读 SSE，按 `data:` 行解析 `choices[0].delta.content` 并逐块回调；
2. `AiController`：新增一个返回 `text/event-stream` 的端点（比如 `POST /ai/chat/stream`），注意**不要**再包 `R.ok()` 信封，SSE 是裸流；
3. `AiPlaceholder.vue`：用 `fetch` + `ReadableStream` 读取（`EventSource` 只支持 GET，带不了 POST body 和 JWT 头），每收到一块就往当前气泡后面追加。

**注意**：危机词命中时应该**先推一个特殊的开始帧**说明「这是固定文案」，否则前端没法区分流式回复和拦截文案；或者干脆让危机分支走原来的非流式接口。

## 7.2 多轮上下文（先定规则）

**收益**：能聊下去，体验更自然。

**代价**：必须按用户存储对话历史 → 与「树洞不保存消息、不做身份关联」的隐私边界**直接冲突**。

要做得先回答三个产品问题：

1. 历史存哪？存多久？（内存 / Redis / 数据库，各自对应不同的留存承诺）
2. FAQ 和页面上写的「我不保存你说的话」，要不要一起改？
3. 存了历史之后，危机词命中的记录怎么处理？谁能看？

**规则没定之前不要动代码。** 技术实现很简单（把历史 messages 拼进数组），难的是隐私承诺。

## 7.3 工具调用（不建议用在树洞）

**能让模型做什么**：查某学生的量表分数、查工单状态、按条件筛学生……

**为什么树洞不建议做**：

1. 树洞不关联身份，**没有可查的主体**；
2. 判定类结论你已经有可解释的 `scoring` 包在做，让模型碰真实数据会破坏「AI 不做诊断」这条立场；
3. 一旦模型能查学生数据，权限、越权、审计全部要重做一遍——`ScopeHelper` 那套 fail-closed 的数据权限是为「人」设计的，不是为「模型」设计的。

**如果确实要**（比如给辅导员端做一个「自然语言查预警列表」的助手），那也应该是一个**独立的新模块**，走辅导员自己的 `Scope`，而不是长在树洞上。

---

# 附录

## A. 实测记录（2026-10）

用 `application.yml` 里现存配置发起真实请求：

| 测试 | 请求 | 结果 |
|---|---|---|
| 旧模型名是否可用 | `model=deepseek-chat`，`thinking.disabled`，`max_tokens=4` | 200，返回 `model=deepseek-flash` |
| 新模型名是否可用 | `model=deepseek-flash`，同上 | 200，返回 `model=deepseek-flash` |
| 端点是否正确 | `POST https://api.deepseek.com/chat/completions` | 通（无需 `/v1` 后缀） |

结论：现有配置可直接工作，`deepseek-chat` 是会被路由的遗留别名。

## B. 参考链接

- DeepSeek 官方文档首页 / 首次调用：https://api-docs.deepseek.com/zh-cn/
- 模型与价格：https://api-docs.deepseek.com/zh-cn/quick_start/pricing
- 思考模式（含 `temperature` 不生效的说明）：https://api-docs.deepseek.com/zh-cn/guides/thinking_mode
- Tool Calls：https://api-docs.deepseek.com/zh-cn/guides/tool_calls

## C. 一分钟自查清单

改这个模块前后，过一遍这几条：

- [ ] `api-key` 是否还是明文？轮换了吗？
- [ ] `crisis` 拦截是否仍在**调用模型之前**？
- [ ] 模型调用失败时是否仍返回兜底文案、而不是抛异常？
- [ ] 是否有人把 `messages` 改成了多轮（那就等于改了隐私承诺，FAQ 和页面文案要同步）？
- [ ] 是否有人给树洞加了工具调用、让它去查真实学生数据？
- [ ] `temperature` 那行是否还在（见 6.3）？
