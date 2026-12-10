package com.psy.xinyuzhihu.vo;

import lombok.Data;

/**
 * AI 树洞单轮回复。
 *
 * <p>对应前端 AiPlaceholder.vue / 桌宠对话框的 chat()，字段 {@code reply} / {@code crisis}
 * 与 mock 的 {@code POST /ai/chat} 逐字段一致（契约漂移比不实现更糟）；
 * {@code sessionId} 是任务13 加的多轮记忆载体。
 *
 * <p>{@code crisis} 是**本轮输入的危机词命中标记**，不是诊断结论：前端据此在
 * 回复气泡旁多渲染一条"请优先联系真人"的提示。真正的危机转介流程（建工单 / 通知辅导员）
 * 不在这里 —— 树洞不保存可识别的身份信息、也不进预警链路，见 AiService 的说明。
 */
@Data
public class AiChatVO {

    /** 模型回复文本（危机命中时为固定的陪伴 + 求助渠道文案） */
    private String reply;

    /** 本轮输入是否命中危机词 */
    private boolean crisis;

    /**
     * 会话号：前端存下来，下一轮带回去。
     *
     * <p>服务端每次都回传（新建时是新号，续聊时原样返回），
     * 前端不需要判断"这是第几轮"——直接覆盖保存即可。
     */
    private String sessionId;

    /**
     * 本轮上下文是"长期记忆"还是"短期记忆"，以及带了几轮历史。
     *
     * <p>给前端做一句小提示用（"已记住你们之前聊过的 6 轮"），
     * 也方便排查"为什么它接上了上一句/为什么它忘了"。
     */
    private boolean longTermMemory;

    private int historyTurns;
}
