package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 审计日志。
 *
 * <p>⚠️ 这张表**没有 deleted 列**（既有表结构如此），所以不要加 @TableLogic，
 * 也不要有 deleted 字段 —— 否则每个查询会被拼上 `WHERE deleted=0`，
 * SQL Server 报 Invalid column name 'deleted'。
 *
 * <p>更重要的是语义：审计日志**不应**被逻辑删除。它的价值在于不可篡改的追溯，
 * 一个能被"删掉"的审计日志在合规上没有意义。
 *
 * <p>当前记录的关键动作：查看高危学生的危机详情（VIEW_CRISIS_DETAIL）。
 * 这是分级披露的配套措施 —— 既然高危信息对辅导员可见，就必须留下"谁在何时看过"。
 */
@Data
@TableName("audit_log")
public class AuditLog {

    private Long id;

    private Long userId;

    private String username;

    private String realName;

    private String role;

    /** 动作标识，如 VIEW_CRISIS_DETAIL */
    private String action;

    /** 目标类型，如 WARNING_RECORD */
    private String targetType;

    /** 目标 id。用 nvarchar 存，兼容未来的非数字主键 */
    private String targetId;

    private String detail;

    private String ip;

    private String userAgent;

    private LocalDateTime createTime;
}
