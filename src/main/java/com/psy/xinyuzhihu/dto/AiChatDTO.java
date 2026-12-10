package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * AI 树洞对话入参。
 *
 * <p>对应前端 AiPlaceholder.vue / 桌宠对话框：{@code { message, sessionId }}。
 *
 * <h3>为什么加了 sessionId（任务13 上下文记忆）</h3>
 * <p>原来只有 {@code message} 一条，树洞是单轮的：每句话都被当成"第一次见面"，
 * 学生说"我今天考试挂了"，下一句"那怎么办"会被理解成没头没尾的一句。
 *
 * <p>⚠️ 但**历史绝不从前端传上来**：历史由服务端按会话号落库后自己取。
 * 前端可控的只有"会话号"这一个字符串 —— 而它还能被 {@code JwtAuthenticationFilter}
 * 拿到的 userId 校验，改别人的会话号取不到内容。如果让前端把 messages 数组传上来，
 * 改一个请求就能往模型上下文里塞任意内容（伪造上一轮的"AI 回复"、越狱指令），
 * 而那条上下文之后的输出会带着它说话。
 *
 * <p>长度上限 2000：既防粘贴进来超长文本把单次请求的 token 顶爆，
 * 也明确这是一句"想说的话"，不是一篇作文。
 */
@Data
public class AiChatDTO {

    @NotBlank(message = "请先说点什么")
    @Size(max = 2000, message = "一次最多输入 2000 字")
    private String message;

    /**
     * 会话号。首次聊天传 null，服务端新建一个并随回复下发；
     * 之后每轮带回来，用于取这轮之前的上下文。
     *
     * <p>传了但不属于当前用户 / 已过期 → 服务端静默新建一个会话
     * （不是报错：用户看到的应该是"聊上话了"，而不是"会话不存在"）。
     */
    private String sessionId;
}
