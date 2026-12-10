package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 写入一条干预记录。
 *
 * <p>{@code warningId} 声明成 {@code Long} 而前端传的是路由参数（字符串），
 * 靠 Jackson 的数字字符串转换接住 —— 与 mock 里 {@code String(item.id) === String(warningId)}
 * 的效果一致。这条路径要在工作台上真的点一次才算验证过：转不过去的话
 * 辅导员会看到「请求数据格式有误」，而页面本身看起来一切正常。
 *
 * <p>{@code fromStatus}/{@code toStatus} **刻意不在这个 DTO 里**：流转由服务端状态机决定，
 * 允许前端指定等于把状态机的钥匙交出去（改一个字段就能把高危工单直接设成已结案）。
 */
@Data
public class InterventionLogDTO {

    @NotNull(message = "缺少工单编号")
    private Long warningId;

    /** TALK / FAMILY / REFERRAL / FOLLOWUP，缺省按 TALK 处理（与 mock 一致） */
    private String logType;

    @NotBlank(message = "请填写干预记录内容")
    @Size(max = 1000, message = "干预记录不超过 1000 字")
    private String content;

    /** 沟通对象，仅家校沟通时有值 */
    @Size(max = 200, message = "沟通对象过长")
    private String target;

    /** 实际接触时间。前端暂不传，缺省取写入时刻 */
    private LocalDateTime contactTime;
}
