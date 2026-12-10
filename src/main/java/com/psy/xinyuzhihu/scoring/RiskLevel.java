package com.psy.xinyuzhihu.scoring;

/**
 * 风险等级。
 *
 * <p>⚠️ NONE 与 LOW 是**两个不同的东西**：NONE 表示"未达任何筛查阈值"，
 * LOW 表示"低风险"。合成取最严重时依赖 {@link #getRank()} 比较，
 * 不要把 NONE 当成 LOW 的别名 —— 那样"初筛未见异常"会被记成"低风险"，
 * 看板上的低风险人数会凭空多出一大批。
 *
 * <p>枚举名与前端 utils/constants.js 的 RISK 取值逐字对应（序列化成 "HIGH" 等），
 * 前端 RISK_RANK 的数值也与这里一致。改名字会让前端所有 riskLevel 判断静默失效
 * （查不到 key → undefined → 落到兜底分支），不报错。
 */
public enum RiskLevel {

    NONE(0),
    LOW(1),
    MEDIUM(2),
    HIGH(3),
    CRISIS(4);

    private final int rank;

    RiskLevel(int rank) {
        this.rank = rank;
    }

    /** 数值越大越严重 */
    public int getRank() {
        return rank;
    }

    /** 取更严重的一个（实例方法，保留给老调用点） */
    public RiskLevel worseOf(RiskLevel other) {
        if (other == null) {
            return this;
        }
        return other.rank > this.rank ? other : this;
    }

    /**
     * 取更严重的一个（静态版）。
     *
     * <p>两个都可能是 null（例如某维度在一级没有题、得分表里取不到），
     * 所以静态版允许 null 入参 —— 用 {@code RiskLevel.worseOf(a, b)} 合并 13 个维度档位时，
     * 调用方不必先做空判断。
     */
    public static RiskLevel worseOf(RiskLevel a, RiskLevel b) {
        if (a == null) {
            return b == null ? NONE : b;
        }
        return a.worseOf(b);
    }

    public boolean atLeast(RiskLevel other) {
        return this.rank >= other.rank;
    }

    /** 高危及以上（用于看板置顶与提醒） */
    public boolean isHighOrAbove() {
        return atLeast(HIGH);
    }

    /**
     * 分级信息披露层级（1 仅总分 / 2 +维度与趋势 / 3 +关键条目与转介建议）。
     *
     * <p>与前端 utils/constants.js 的 {@code RISK_TO_TIER} 逐项对应：
     * NONE/LOW → 1，MEDIUM → 2，HIGH/CRISIS → 3。
     *
     * <p>这个层级在**生成工单时固化进 warning_record.disclose_tier**，而不是每次查看时
     * 现算：它记录的是"这次事件当时被定为多重"。事后若风险等级被人工调整，
     * 已看过的内容不该因此变得可再查看，也不该让原本可看的记录突然不可看。
     */
    public int discloseTier() {
        if (atLeast(HIGH)) {
            return 3;
        }
        return atLeast(MEDIUM) ? 2 : 1;
    }
}
