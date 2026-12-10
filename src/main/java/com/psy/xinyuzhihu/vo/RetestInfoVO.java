package com.psy.xinyuzhihu.vo;

import lombok.Data;

/**
 * 复测冷却状态：{@code {canRetest, nextRetestDate, remainingDays, intervalDays}}。
 *
 * <p>给测评中心的「开始测评」按钮做禁用态与倒计时提示，让等待是**被说出来的**，
 * 而不是点了才被拒。但**真正的闸门在服务端**（{@code AssessmentService#assertRetestAllowed}，
 * 由 /assessment/start 调用）—— 这个接口只是把同一份计算提前告诉学生。
 * 两者共用同一个私有方法，因此不会出现「按钮说能点、请求却被拒」的自相矛盾。
 *
 * <p>刻意不做成 StudentDashboardVO 的一个字段：测评中心目前一个接口都不请求，
 * 为了一个按钮状态去拉整页 dashboard（含方案推荐与趋势折线）不划算；
 * 也不该把这四个字段在两个 VO 里各存一份，那是漂移的开始。
 */
@Data
public class RetestInfoVO {

    /** 现在能否开始新的一级筛查。false 时前端应禁用按钮并显示 nextRetestDate */
    private boolean canRetest;

    /** 下次可测评的日期（yyyy-MM-dd）；canRetest 为 true 时为 null */
    private String nextRetestDate;

    /** 还剩几天（向上取整，最小 1）；canRetest 为 true 时为 0 */
    private int remainingDays;

    /** 服务端配置的间隔天数，前端用来显示「每 N 天可复测一次」；<= 0 表示冷却已关闭 */
    private int intervalDays;

    public static RetestInfoVO of(boolean canRetest, String nextRetestDate,
                                  int remainingDays, int intervalDays) {
        RetestInfoVO vo = new RetestInfoVO();
        vo.setCanRetest(canRetest);
        vo.setNextRetestDate(nextRetestDate);
        vo.setRemainingDays(remainingDays);
        vo.setIntervalDays(intervalDays);
        return vo;
    }
}
