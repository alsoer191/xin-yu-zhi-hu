package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * AI 树洞的一条对话消息（任务13 上下文记忆）。
 *
 * <p>一行 = 一句话。user 与 assistant 交替写入，一轮问答两行。
 *
 * <h3>为什么要落库</h3>
 * 任务书要求"上下文记忆（默认长期记忆，关闭即短期）"。长期记忆的前提是
 * 对话跨次留存 —— 学生今天聊到一半关掉页面，明天打开要能接着聊。
 * 所以必须有一张表按会话号存下来。
 *
 * <h3>为什么不在这里做预警</h3>
 * 这张表**没有任何字段参与风险判定**：{@code crisis} 只记录"本轮命中危机词"
 * 用于事后复盘与解释（比如排查"为什么这一轮回了固定文案"），
 * 不会建工单、不会通知辅导员、不会改变学生的风险等级。
 * 树洞的前提是"可以随便说"；一旦它变成举报渠道，学生只会说好听的。
 *
 * <h3>没有 @TableLogic</h3>
 * 对话消息不做逻辑删除：删一条历史会让上下文出现空洞，而且这张表只在
 * 用户主动"清空对话"时整段物理删除（见 AiService.clearSession）。
 */
@Data
@TableName("ai_chat_message")
public class AiChatMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 会话号，形如 AI20261110123045-7F3A1C */
    private String sessionId;

    /** 归属用户；用于校验"这个会话号是不是你的" */
    private Long userId;

    /** user / assistant */
    private String role;

    /** 消息正文 */
    private String content;

    /** 本轮是否命中危机词（只留痕，不驱动预警） */
    private Boolean crisis;

    private LocalDateTime createTime;

    public static final String ROLE_USER = "user";
    public static final String ROLE_ASSISTANT = "assistant";
}