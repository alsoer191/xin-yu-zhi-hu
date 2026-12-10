package com.psy.xinyuzhihu.scoring;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 防伪（效度）判定引擎 —— 任务书"防伪防乱写智能体"的<strong>确定性内核</strong>。
 *
 * <h3>为什么不用大模型</h3>
 * 任务书里点名的三条硬指标（时长窗口、常识判断题、单选项占比）都是可以精确计算的。
 * 交给模型判定会引入不可复现性：同一个人同一份答案，两次跑出不同结论，
 * 学生申诉时无法自证。所以这里全部是纯函数，输入答案出结论，
 * 模型不参与任何判定。
 *
 * <p>任务书里"用项目里的 deepseek api"一项，落在判定结果的<strong>解释</strong>上：
 * 判定是确定的，但"为什么是这一条、它对你意味着什么"需要说人话，
 * 而那部分由评测解读智能体在报告生成时统一处理（见 ReportService）。
 * 判定本身绝不请模型来判，否则同一个人同一份答案两次跑出不同结论。
 *
 * <h3>四条规则</h3>
 * <pre>
 *   ① 时长窗口   一级 4~14 分钟，二级 5~16 分钟，三级 6~18 分钟
 *                （低于下限 = 秒答，高于上限 = 挂机后一次性填完）
 *   ② 常识判断题 3 题，答错允许 1 次（防误触），错 2 题及以上判无效
 *   ③ 同源心理题 3 题，答案里至少要有 2 个不同值；
 *                全同 = 不看题干一路点同一个位置，判无效
 *                （"允许一次出现不同"指 3 题里 2 个相同也能通过 —— 这里要求的是 ≥2 种取值）
 *   ④ 选项占比   一选项被选中超过全部作答的 65% 判无效
 *                （66 题里 A 选 44 次 = 67.7%）
 * </pre>
 *
 * <p>⚠️ 规则④ 的分母是<strong>全部作答</strong>（计分题 + 防伪题），
 * 不是只算计分题 —— 否则学生只要把防伪题乱点就能把比例稀释掉。
 */
public final class AntiCheatEngine {

    private AntiCheatEngine() {
    }

    /**
     * 时长窗口（分钟）：级别 → {下限, 上限}。
     *
     * <p>⚠️ 这是"能不能计分"的**唯一权威**：一级 4~14、二级 5~16、三级 6~18。
     * 前端 {@code utils/scoring.js} 的 {@code LEVEL_DURATION}、题库 {@code scale_info.estimated_minutes}、
     * 以及学生看到的每一句"本级正常用时…"，都必须与这张表一致 ——
     * 曾经题库里写 7 分钟、判定却按 4~14 拦，学生完全无法理解自己被拦的原因。
     */
    public static final Map<Integer, int[]> DURATION_WINDOW = Map.of(
            1, new int[]{4, 14},
            2, new int[]{5, 16},
            3, new int[]{6, 18});

    /** 选项占比上限 */
    public static final double OPTION_BIAS_LIMIT = 0.65;

    /** 常识判断题允许错几次 */
    public static final int SENSE_ALLOWED_WRONG = 1;

    /**
     * 执行全部判定。
     *
     * @param level          本次提交的级别
     * @param elapsedSeconds 从开卷到提交的秒数。**客户端上报，不可信**；
     *                       传 null 或负数表示"时长未知"，此时跳过时长两项、
     *                       其余（常识题、同源题、选项占比）照常判
     * @param senseItems     本级的 3 道常识判断题的作答，true = 答对
     * @param consistency    本级的 3 道同源心理题的作答（原始分值或标签均可比）
     * @param allScores      本次提交的<strong>全部</strong>作答分值（计分题 + 防伪题），用于算选项占比
     */
    public static ValidityCheck check(int level,
                                      Integer elapsedSeconds,
                                      List<Boolean> senseItems,
                                      List<Integer> consistency,
                                      List<Integer> allScores) {
        int[] window = DURATION_WINDOW.getOrDefault(level, new int[]{4, 14});
        int min = window[0];
        int max = window[1];
        int minSec = min * 60;
        int correct = 0;
        int senses = senseItems == null ? 0 : senseItems.size();
        if (senseItems != null) {
            for (Boolean b : senseItems) {
                if (Boolean.TRUE.equals(b)) {
                    correct++;
                }
            }
        }
        double bias = biasRate(allScores);
        boolean timed = elapsedSeconds != null && elapsedSeconds >= 0;
        // 时长未知时记 0 秒入库会让审计看起来像"秒答"，所以统一写 -1 表示未采集
        int elapsed = timed ? elapsedSeconds : -1;

        if (timed && elapsedSeconds < minSec) {
            return ValidityCheck.fail(ValidityCheck.CODE_TOO_FAST,
                    String.format("用时 %d 秒，低于本级下限 %d 分钟", elapsedSeconds, min),
                    tooFastMessage(level, elapsedSeconds, min, max),
                    elapsed, min, max, bias, correct, senses);
        }
        if (timed && elapsedSeconds > max * 60) {
            return ValidityCheck.fail(ValidityCheck.CODE_TOO_SLOW,
                    String.format("用时 %d 秒，超过本级上限 %d 分钟", elapsedSeconds, max),
                    tooSlowMessage(level, elapsedSeconds, min, max),
                    elapsed, min, max, bias, correct, senses);
        }
        if (senses > 0 && correct < senses - SENSE_ALLOWED_WRONG) {
            return ValidityCheck.fail(ValidityCheck.CODE_COMMON_SENSE,
                    String.format("常识判断题答对 %d/%d（允许错 %d 题）", correct, senses, SENSE_ALLOWED_WRONG),
                    commonSenseMessage(correct, senses),
                    elapsed, min, max, bias, correct, senses);
        }
        if (consistency != null && consistency.size() >= 2) {
            long distinct = consistency.stream().distinct().count();
            if (distinct < 2) {
                return ValidityCheck.fail(ValidityCheck.CODE_CONSISTENCY,
                        "同源心理题 3 题答案完全相同",
                        consistencyMessage(),
                        elapsed, min, max, bias, correct, senses);
            }
        }
        if (bias > OPTION_BIAS_LIMIT) {
            return ValidityCheck.fail(ValidityCheck.CODE_OPTION_BIAS,
                    String.format("单一选项占比 %.1f%%（上限 %.0f%%）", bias * 100, OPTION_BIAS_LIMIT * 100),
                    biasMessage(bias),
                    elapsed, min, max, bias, correct, senses);
        }
        return ValidityCheck.pass(elapsed, min, max, bias, correct, senses);
    }

    /**
     * 最高频选项占比。
     *
     * @return 0~1；无作答返回 0
     */
    public static double biasRate(List<Integer> scores) {
        if (scores == null || scores.isEmpty()) {
            return 0;
        }
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        for (Integer s : scores) {
            counts.merge(s == null ? -1 : s, 1, Integer::sum);
        }
        int top = 0;
        for (Integer v : counts.values()) {
            top = Math.max(top, v);
        }
        return (double) top / scores.size();
    }

    /** 各选项的占比明细（给辅导员看，也写进 audit_log） */
    public static List<String> biasBreakdown(List<Integer> scores) {
        if (scores == null || scores.isEmpty()) {
            return List.of();
        }
        Map<Integer, Integer> counts = new LinkedHashMap<>();
        for (Integer s : scores) {
            counts.merge(s == null ? -1 : s, 1, Integer::sum);
        }
        List<String> out = new ArrayList<>();
        int total = scores.size();
        counts.forEach((k, v) -> out.add(String.format("%d 分选项 %d 次 / %d（%.1f%%）", k, v, total, v * 100.0 / total)));
        return out;
    }

    /** 把秒数说成人话：95 → "1 分 35 秒" */
    private static String human(int seconds) {
        int s = Math.max(seconds, 0);
        int m = s / 60;
        int rest = s % 60;
        if (m <= 0) {
            return rest + " 秒";
        }
        return rest == 0 ? m + " 分钟" : m + " 分 " + rest + " 秒";
    }

    /**
     * 给学生看的收尾：统一承诺"不计分、不影响既往记录、只重测本级"。
     *
     * <p>这一段五种失败共用一个模板 —— 前面的"原因"各不相同，但学生最关心的三件事
     * 永远是同一个：我是不是白做了、会不会记我一笔、要不要从头再来。
     */
    private static String tail() {
        return "本轮不产生分数，也不会影响你以往的记录，只需要重测本级就好。";
    }

    /**
     * 太快的文案。
     *
     * <p>⚠️ 语气要求：**只描述事实，不指控**。学生可能是真的手快、也可能是被电话打断后
     * 乱点、也可能是设备上误触。写"你答得太快，疑似刷题"会直接摧毁信任 —— 一个
     * 正在认真对待自己的人，被系统这么说一次，就再也不会说真话了。
     */
    private static String tooFastMessage(int level, int elapsedSeconds, int min, int max) {
        return String.format(
                "本级你只用了 %s，而这一级正常完成需要 %d~%d 分钟（%s）。"
                        + "作答时间过短时，题目内容很可能没有被真正读进去，数据无法反映你的真实状态。%s",
                human(elapsedSeconds), min, max, typicalText(level), tail());
    }

    /** 超时的文案。超时未必是学生刷手机，也可能是中途被打断 —— 所以给出"被打断怎么办"而不是责备 */
    private static String tooSlowMessage(int level, int elapsedSeconds, int min, int max) {
        return String.format(
                "本级你用了 %s，超过这一级 %d~%d 分钟的时间上限（%s）。"
                        + "如果中途被打断、离开过页面，这次的数据就不能代表你当时的状态了。%s",
                human(elapsedSeconds), min, max, typicalText(level), tail());
    }

    /**
     * 常识题文案。
     *
     * <p>这是唯一一条**会让人有"我答错了"感**的提示，所以明确写出"这不是心理题、不打分"，
     * 否则学生会以为自己因为"心理不健康"被判无效。
     */
    private static String commonSenseMessage(int correct, int senses) {
        return String.format(
                "本轮有 %d 道用于核对作答状态的常识题（例如\"人需要吃饭喝水\"这类生活常识），"
                        + "你只答对了 %d 道，最多允许错 %d 道。"
                        + "这几道题不代表任何心理状态，也不计入任何分数，只用来确认题目确实被读过了。%s",
                senses, correct, SENSE_ALLOWED_WRONG, tail());
    }

    /**
     * 同源题文案：不点名是哪几道（点名就等于教他怎么绕），只说现象。
     *
     * <p>⚠️ 这里不能说"正反两个方向"——实际的 3 道同源题是从心情、整体打分、对自己的感受
     * 三个角度问同一件事（见 L1-CONS 题面），措辞必须与题面一致，否则学生会照着文案去回忆
     * "哪两道题是反着问的"，回忆不到就觉得系统在瞎判。
     */
    private static String consistencyMessage() {
        return "本轮有 3 道题从不同角度问的是同一件事（比如心情怎么样、整体状态打几分、对自己什么感受），"
                + "你对这 3 道的回答完全一样。同一个人的不同侧面通常不会分毫不差 —— "
                + "出现这种情况，说明这几题可能没有被当作不同的题来读。" + tail();
    }

    /** 选项占比文案：把百分比摊开给看，比"你的模式异常"更容易理解 */
    private static String biasMessage(double bias) {
        return String.format(
                "本轮你的作答里，有 %.0f%% 的题选了同一个选项（上限 %.0f%%）。"
                        + "整份问卷里每一道题说的都不是一件事，答案通常会有高有低。%s",
                bias * 100, OPTION_BIAS_LIMIT * 100, tail());
    }

    /** 本级时长窗口文案（前端倒计时提示/说明卡用） */
    public static String windowText(int level) {
        int[] w = DURATION_WINDOW.getOrDefault(level, new int[]{4, 14});
        return w[0] + "~" + w[1] + " 分钟";
    }

    /**
     * 本级"多数人的用时"展示文案。
     *
     * <p>⚠️ 必须落在 {@link #DURATION_WINDOW} 之内，并且要与语文表述一致：
     * 一级 4~14、二级 5~16、三级 6~18，这里的"多数人"区间各自取窗口中间那一段。
     * 早先三级写的是"9~14 分钟"，和它自己的 6~18 窗口对不上，学生会以为
     * "14 分钟以后就超时了"，实际上还有 4 分钟余量。
     */
    public static String typicalText(int level) {
        return switch (level) {
            case 1 -> "大多数人 5~9 分钟完成";
            case 2 -> "大多数人 7~12 分钟完成";
            default -> "大多数人 8~14 分钟完成";
        };
    }

    /**
     * 给前端的一次性说明：本级窗口 + 多数人用时，拼成一句话。
     *
     * <p>前端不自己拼数字 —— 窗口只在这一处定义，避免"界面说 7 分钟、
     * 后台按 4~14 判"这种两边各说各话的情况。
     */
    public static String timeHint(int level) {
        return "本级正常用时 " + windowText(level) + "（" + typicalText(level) + "）";
    }
}