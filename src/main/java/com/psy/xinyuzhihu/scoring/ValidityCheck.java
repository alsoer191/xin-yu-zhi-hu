package com.psy.xinyuzhihu.scoring;

/**
 * 防伪（效度）判定结论。
 *
 * <p>由 {@link AntiCheatEngine} 产出，<strong>纯本地确定性规则，不调用任何大模型</strong> ——
 * 任务书里"防伪防乱写智能体"的硬指标（时长窗口、常识题、选项占比）都是可精确判定的，
 * 交给模型反而会出现"这次看起来像乱写"这种不可复现的结论。
 *
 * <p>⚠️ 判定细节只对辅导员可见，学生侧只看到 {@link #userMessage()} 这种中性文案 ——
 * 把"你选了 44 次 A"直接告诉学生，等于教会他怎么绕过检测。
 *
 * @param valid         本轮作答是否有效
 * @param code          无效原因码（VALID / TOO_FAST / TOO_SLOW / CONSISTENCY / COMMON_SENSE / OPTION_BIAS）
 * @param detail        内部原因（落 audit_log，辅导员可查）
 * @param userMessage   给学生看的中性提示
 * @param elapsedSeconds 实际用时
 * @param durationMin   本级时长下限（分钟）
 * @param durationMax   本级时长上限（分钟）
 * @param biasRate      最高选项占比（0~1）
 * @param correctCount  常识判断题答对数
 * @param senseTotal    常识判断题总数
 */
public record ValidityCheck(
        boolean valid,
        String code,
        String detail,
        String userMessage,
        int elapsedSeconds,
        int durationMin,
        int durationMax,
        double biasRate,
        int correctCount,
        int senseTotal) {

    public static final String CODE_VALID = "VALID";
    public static final String CODE_TOO_FAST = "TOO_FAST";
    public static final String CODE_TOO_SLOW = "TOO_SLOW";
    public static final String CODE_CONSISTENCY = "CONSISTENCY";
    public static final String CODE_COMMON_SENSE = "COMMON_SENSE";
    public static final String CODE_OPTION_BIAS = "OPTION_BIAS";

    /** 通过 */
    public static ValidityCheck pass(int elapsedSeconds, int min, int max, double biasRate, int correct, int total) {
        return new ValidityCheck(true, CODE_VALID, "", "", elapsedSeconds, min, max, biasRate, correct, total);
    }

    /** 未通过 */
    public static ValidityCheck fail(String code, String detail, String userMessage,
                                     int elapsedSeconds, int min, int max, double biasRate, int correct, int total) {
        return new ValidityCheck(false, code, detail, userMessage, elapsedSeconds, min, max, biasRate, correct, total);
    }

    /** 落 audit_log 的单行摘要 */
    public String summary() {
        return String.format("%s｜用时 %d 秒（窗口 %d~%d 分钟）｜最高选项占比 %.1f%%｜常识题答对 %d/%d%s",
                valid ? "有效" : "无效(" + code + ")",
                elapsedSeconds, durationMin, durationMax, biasRate * 100, correctCount, senseTotal,
                detail == null || detail.isBlank() ? "" : "｜" + detail);
    }
}