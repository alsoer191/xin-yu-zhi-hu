package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.util.List;

/**
 * 干预工作台的聚合响应：{@code {warning, logs, nextStatuses}}。
 *
 * <p>三块**必须一次取回**：工作台一屏之内要同时回答"这个学生是谁、有多严重、
 * 之前做过什么、现在该做什么"，拆成三个接口会让首屏出现"表头有了、时间轴还在转"的
 * 半截状态，而辅导员在这一页上的操作是有时限的。
 *
 * <p>{@code nextStatuses} 由**服务端状态机**下发（见 {@link com.psy.xinyuzhihu.common.AlertFlow}），
 * 前端只渲染。这样"哪些按钮该亮"与"后端真的允许什么"永远是同一份判断，
 * 不会出现"按钮亮着但点了被拒"。
 */
@Data
public class WorkbenchVO {

    private WarningVO warning;

    private List<InterventionLogVO> logs;

    /** 合法下一步状态；空数组 = 终态。前端据此决定"结案归档"是否置灰 */
    private List<String> nextStatuses;

    public static WorkbenchVO of(WarningVO warning, List<InterventionLogVO> logs,
                                 List<String> nextStatuses) {
        WorkbenchVO vo = new WorkbenchVO();
        vo.setWarning(warning);
        vo.setLogs(logs);
        vo.setNextStatuses(nextStatuses);
        return vo;
    }
}
