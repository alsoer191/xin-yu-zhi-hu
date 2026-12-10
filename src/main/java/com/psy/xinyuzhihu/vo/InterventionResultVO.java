package com.psy.xinyuzhihu.vo;

import lombok.Data;

/**
 * 干预闭环的写操作响应：{@code {log?, warning}}。
 *
 * <h3>为什么留着这个"前端不读"的响应体</h3>
 * <p>工作台的 {@code POST /intervention/log} 与 {@code POST /intervention/close}
 * 目前都不读响应（它们在成功后重新拉一次 workbench）。但契约仍然要保住：
 * 前端将来要改成"本地更新而不重拉"时，如果这里返回的是 null 或另一种形状，
 * 改动会从"一行"变成"顺手实现一个接口"。mock 的这两个接口就是回
 * {@code {log, warning}} 与 {@code {warning}}，这里与之逐字段对齐。
 *
 * <p>{@code log} 在结案时**为 null**（与 mock 一致：close 只回 warning）。
 * 这不表示结案没有留痕 —— 结案必然写入一条 FOLLOWUP 记录，它体现在下一次
 * workbench 的 logs 里。响应里不回它只是为了不改线上形状。
 */
@Data
public class InterventionResultVO {

    /** 本次写入的记录。结案响应里为 null */
    private InterventionLogVO log;

    /** 状态流转之后的工单 */
    private WarningVO warning;

    public static InterventionResultVO of(InterventionLogVO log, WarningVO warning) {
        InterventionResultVO vo = new InterventionResultVO();
        vo.setLog(log);
        vo.setWarning(warning);
        return vo;
    }
}
