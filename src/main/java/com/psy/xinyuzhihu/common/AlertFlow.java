package com.psy.xinyuzhihu.common;

import java.util.List;

/**
 * 预警工单的状态机 —— **纯函数，单一真源**。
 *
 * <p>与前端 {@code utils/constants.js} 的 {@code ALERT_STATUS} /
 * {@code ALERT_STATUS_TRANSITIONS} / {@code LOG_TYPE} 逐项一致。前端那份只用来做
 * **按钮禁用提示**，真正的拦截在这里：非法流转直接抛 {@link BizException}，
 * 因为 F12 里改一个 disabled 属性不需要任何技巧。
 *
 * <pre>
 *   pending ──首次填写干预记录──▶ following
 *   following ──填写 REFERRAL 记录──▶ referred
 *   following ──结案──▶ closed          （仅 LOW/MEDIUM 允许，见 canClose）
 *   referred ──结案──▶ closed
 *   closed 是终态，禁止任何流出
 * </pre>
 *
 * <h3>为什么"高危不能从 pending 直接结案"要写在服务端</h3>
 * <p>这条规则的产品含义是「先接触、再归档」：一张危机工单如果在没有任何干预记录的情况下
 * 被关掉，闭环就断在了最需要留痕的那一步。前端把按钮置灰只是让人少走弯路，
 * 不是安全边界 —— 所以这里必须再拦一次，而且拦截结果要是可读的业务异常
 * （工作台里那个「直接请求结案」的演示按钮正是用来证明这一点的）。
 */
public final class AlertFlow {

    private AlertFlow() {
    }

    public static final String PENDING = "pending";
    public static final String FOLLOWING = "following";
    public static final String REFERRED = "referred";
    public static final String CLOSED = "closed";

    /** 干预记录类型（与前端 LOG_TYPE 一致） */
    public static final String TALK = "TALK";
    public static final String FAMILY = "FAMILY";
    public static final String REFERRAL = "REFERRAL";
    public static final String FOLLOWUP = "FOLLOWUP";

    private static final List<String> ALL_LOG_TYPES = List.of(TALK, FAMILY, REFERRAL, FOLLOWUP);

    /**
     * 处置时限：从生成到**首次接触** 24 小时。
     *
     * <p>常量放在这里而不是 {@code AssessmentService} 里，是因为写入方（生成工单）与
     * 读取方（看板算超时）都要用它，两边各写一个字面量迟早会漂。
     */
    public static final int DEADLINE_HOURS = 24;

    /** 合法下一步。空列表表示终态 —— 前端据此决定按钮是否置灰 */
    public static List<String> nextStatusesOf(String status) {
        if (PENDING.equals(status)) {
            return List.of(FOLLOWING);
        }
        if (FOLLOWING.equals(status)) {
            return List.of(REFERRED, CLOSED);
        }
        if (REFERRED.equals(status)) {
            return List.of(CLOSED);
        }
        return List.of();
    }

    /**
     * 写一条干预记录之后工单会走到哪个状态。返回入参本身表示**不流转**
     * （在 following 里写一条 TALK，状态仍是 following）。
     *
     * <p>只在这一处判断"REFERRAL 会推进到 referred"，所以工作台的提示语
     * （「保存后工单状态将自动流转为已转介」）与真实行为不会对不上。
     */
    public static String afterLog(String status, String logType) {
        if (PENDING.equals(status)) {
            return FOLLOWING;
        }
        if (FOLLOWING.equals(status) && REFERRAL.equals(logType)) {
            return REFERRED;
        }
        return status;
    }

    /** 记录类型是否合法。未知类型直接拒绝，而不是当 TALK 存下去 */
    public static boolean isLogType(String logType) {
        return logType != null && ALL_LOG_TYPES.contains(logType);
    }

    /**
     * 能否从当前状态直接结案。
     *
     * <p>规则只有一条：**高危/危机不允许从"待处理"直接结案**（要先有干预记录）。
     * 已经进入 following 或 referred 的单子随时可以归档 —— 那时"已经接触过"这个前提成立了。
     *
     * @param riskLevel HIGH / CRISIS 等
     */
    public static boolean canClose(String status, String riskLevel) {
        if (CLOSED.equals(status)) {
            return false;
        }
        if (!PENDING.equals(status)) {
            return true;
        }
        return !isHighOrAbove(riskLevel);
    }

    /** 结案被拒时的说明。文案与前端 closeDisabledReason 的第二条对齐 */
    public static String closeRejectionReason(String status, String riskLevel) {
        if (CLOSED.equals(status)) {
            return "工单已结案，无法重复归档";
        }
        if (PENDING.equals(status) && isHighOrAbove(riskLevel)) {
            return "高危工单必须先填写干预记录后才能结案，不允许直接归档";
        }
        return "当前状态不允许结案";
    }

    private static boolean isHighOrAbove(String riskLevel) {
        if (riskLevel == null) {
            return false;
        }
        try {
            return com.psy.xinyuzhihu.scoring.RiskLevel.valueOf(riskLevel).isHighOrAbove();
        } catch (IllegalArgumentException e) {
            // 库里出现过枚举之外的值时按"不高危"处理：宁可放行一次结案，
            // 也不要因为一个脏值把所有工单锁死在无法归档的状态。
            return false;
        }
    }
}
