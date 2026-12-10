package com.psy.xinyuzhihu.scoring;

/**
 * 升降级决策（一级/二级/三级的收口结论）。
 *
 * <p>字段与前端 decideLevel1/2/3 的返回值一一对应，是 /assessment/submit 响应体的核心。
 * 前端**绝不做升级判定**，只把这个对象里的指令照做（escalate → 换题继续，finished → 去结果页）。
 *
 * <p>⚠️ 新体系里多了 {@code invalid} 一条分支：效度判定没过时**不升级也不收口**，
 * 而是"本轮作废、只重测本级"。它必须是一个独立状态 ——
 * 塞进 finished 会让作废的会话被当成正常结论去建预警工单。
 *
 * @param finished    本次筛查是否结束
 * @param escalate    是否升级到下一级
 * @param nextLevel   升级的目标级别；不升级时为 null
 * @param invalid     本轮效度未通过，需要重测本级
 * @param crisis      是否危机阳性（前端据此弹 CrisisBanner）
 * @param crisisReason 危机文案
 * @param riskLevel   本次结论的风险等级；一级只做分流、不定级时为 null
 * @param matchRule   命中的规则名，用于答辩时解释"为什么升级"
 * @param reason      给用户看的中文说明
 */
public record Decision(
        boolean finished,
        boolean escalate,
        Integer nextLevel,
        boolean invalid,
        boolean crisis,
        String crisisReason,
        RiskLevel riskLevel,
        String matchRule,
        String reason) {

    /** 一级有维度达到"明显困扰"及以上 → 升级到二级（带出触发维度名） */
    public static Decision escalateToLevel2(String trigger, String reason) {
        return new Decision(false, true, 2, false, false, null, null, "LEVEL1_" + trigger + "_POSITIVE", reason);
    }

    /**
     * 一级未见明显困扰 → <strong>一级收口，不进入二级</strong>。
     *
     * <p>⚠️ 这里曾经返回 {@code escalate=true, nextLevel=2}（旧设计里"一级只分流、人人做二级"），
     * e2e 的"一级阴性"用例因此永远红。新体系下 13 个维度都没到"明显困扰"、
     * 也没有危机条目命中时，一级本身就是一个完整结论 —— 让健康的学生多做 70 题既无必要，
     * 也会稀释二级的阳性率。
     *
     * <p>{@code finished=true}：这是会话终点，{@code riskLevel} 取本轮最差档（通常是 NONE/LOW）。
     * matchRule 保留 {@code LEVEL1_CONTINUE} 与"一级阳性升级"区分，结果页与埋点都靠它。
     */
    public static Decision continueToLevel2(String reason) {
        return new Decision(true, false, null, false, false, null, RiskLevel.NONE,
                "LEVEL1_CONTINUE", reason);
    }

    /** 二级检出危机条目 → 升三级（真正的危机判定要等三级危机评估收口） */
    public static Decision crisisToLevel3(String crisisReason) {
        return new Decision(false, true, 3, false, true, crisisReason, RiskLevel.CRISIS,
                "LEVEL2_CRISIS_ITEM", "检出危机条目阳性，进入三级危机评估并由人工接管");
    }

    /** 二级出现高危维度 → 升三级 */
    public static Decision escalateToLevel3(RiskLevel riskLevel) {
        return new Decision(false, true, 3, false, false, null, riskLevel,
                "LEVEL2_HIGH_RISK", "风险达高危，进入三级深入评估");
    }

    /** 二级未见高危 → 结束 */
    public static Decision level2Negative(RiskLevel riskLevel) {
        return new Decision(true, false, null, false, false, null, riskLevel,
                "LEVEL2_NEGATIVE", "二级筛查完成");
    }

    /** 三级危机条目阳性 → 收口为危机 */
    public static Decision level3Crisis(String crisisReason) {
        return new Decision(true, false, null, false, true, crisisReason, RiskLevel.CRISIS,
                "LEVEL3_CRISIS_POSITIVE", "危机评估检出阳性，已生成高危预警工单并通知值班人员");
    }

    /**
     * 三级危机条目全阴 → 回落。
     *
     * <p>刻意不记成危机：三级是"危机评估"，其阴性结果的含义是"排除了危机"，
     * 若仍按危机入库，辅导员的工作台上会堆满已经排除的虚惊工单，
     * 真正需要跟进的高危被淹掉。
     */
    public static Decision level3Negative(RiskLevel fallbackLevel) {
        RiskLevel fallback = fallbackLevel == null ? RiskLevel.LOW : fallbackLevel;
        return new Decision(true, false, null, false, false, null, fallback,
                "LEVEL3_NEGATIVE", "危机评估未见阳性，回落到二级筛查结论");
    }

    /** 效度未通过：本轮作废，只重测本级 */
    public static Decision invalid(int level, String userMessage) {
        return new Decision(false, false, null, true, false, null, null,
                "VALIDITY_" + level, userMessage);
    }
}