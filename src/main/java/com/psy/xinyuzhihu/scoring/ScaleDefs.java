package com.psy.xinyuzhihu.scoring;

import java.util.List;
import java.util.Map;

/**
 * 三级题库的<strong>唯一权威定义</strong>：13 个维度 × 3 个级别 = 33 个题包。
 *
 * <h3>题量</h3>
 * <pre>
 *   一级 L1：60 计分题 + 6 防伪题
 *   二级 L2：70 计分题 + 6 防伪题
 *   三级 L3：80 计分题 + 6 防伪题
 * </pre>
 * 防伪题<strong>不计分、不进分数表</strong>，只在提交时参与效度判定
 * （见 {@link AntiCheatEngine}）。
 *
 * <h3>为什么一级只有 6 个维度</h3>
 * 一级是全员普筛，题量必须压得住（60 题 / 约 7 分钟）。
 * 就业、冲动性这类维度在 0~3 分的 5 题内无法得到稳定的估计，
 * 与其测出噪声不如不测 —— 它们从二级开始出现，由 {@link #measuresAt} 表达。
 *
 * <h3>编码约定（落库与前端都会用到）</h3>
 * <pre>
 *   paper_code = "L" + 级别 + "-" + 字母 + " " + 维度名
 *   例：L1-A 抑郁与焦虑 / L2-D 自我效能与正念
 * </pre>
 * 级别前缀必须是第一个字符，题库分发与防伪判定都靠它反推级别。
 */
public final class ScaleDefs {

    private ScaleDefs() {
    }

    // ── 一级：6 个题包 × 10 题 = 60 题 ───────────────────────────────────────
    public static final String L1_A = "L1-A 抑郁与情绪";
    public static final String L1_B = "L1-B 焦虑与压力";
    public static final String L1_C = "L1-C 自卑与孤独";
    public static final String L1_D = "L1-D 自我效能与乐观";
    public static final String L1_E = "L1-E 正念与情绪稳定";
    public static final String L1_F = "L1-F 适应与危机";

    // ── 二级：7 个题包 × 10 题 = 70 题 ───────────────────────────────────────
    public static final String L2_A = "L2-A 抑郁与情绪";
    public static final String L2_B = "L2-B 焦虑与压力";
    public static final String L2_C = "L2-C 自卑与孤独";
    public static final String L2_D = "L2-D 自我效能与正念";
    public static final String L2_E = "L2-E 乐观与冲动";
    public static final String L2_F = "L2-F 适应与就业";
    public static final String L2_G = "L2-G 危机与安全";

    // ── 三级：8 个题包 × 10 题 = 80 题 ───────────────────────────────────────
    public static final String L3_A = "L3-A 抑郁深度";
    public static final String L3_B = "L3-B 焦虑与压力";
    public static final String L3_C = "L3-C 自卑与孤独";
    public static final String L3_D = "L3-D 自我效能与正念";
    public static final String L3_E = "L3-E 乐观与冲动";
    public static final String L3_F = "L3-F 适应与就业";
    public static final String L3_G = "L3-G 危机评估";
    public static final String L3_H = "L3-H 情绪稳定与复测对照";

    /** 各级计分题数（不含防伪题） */
    public static final Map<Integer, Integer> SCORED_TOTAL = Map.of(1, 60, 2, 70, 3, 80);

    /** 各级防伪题数：3 常识判断 + 3 同源心理题 */
    public static final int SENSE_ITEMS = 3;
    public static final int CONSISTENCY_ITEMS = 3;

    /** 每个题包的计分题数（题包之间题数一致，见 sql\mysql\20_scale_seed.sql） */
    public static final int QUESTIONS_PER_PAPER = 10;

    /**
     * 各级防伪题包编码。
     *
     * <p>两类码分开而不是一个包：常识题判"对错"，同源题判"三题是否同一答案"，
     * 判定口径完全不同，混在一个包里会让 {@code collectSenseAnswers} 的
     * "-SENSE-" 判断逻辑失效。
     */
    public static final String L1_SENSE = "L1-SENSE-常识";
    public static final String L1_CONS = "L1-CONS-同源";
    public static final String L2_SENSE = "L2-SENSE-常识";
    public static final String L2_CONS = "L2-CONS-同源";
    public static final String L3_SENSE = "L3-SENSE-常识";
    public static final String L3_CONS = "L3-CONS-同源";

    /** 题包顺序（入库顺序即下发顺序的稳定锚点） */
    public static final List<String> LEVEL1_PAPERS = List.of(L1_A, L1_B, L1_C, L1_D, L1_E, L1_F);
    public static final List<String> LEVEL2_PAPERS = List.of(L2_A, L2_B, L2_C, L2_D, L2_E, L2_F, L2_G);
    public static final List<String> LEVEL3_PAPERS = List.of(L3_A, L3_B, L3_C, L3_D, L3_E, L3_F, L3_G, L3_H);

    private static final List<List<String>> BY_LEVEL = List.of(List.of(), LEVEL1_PAPERS, LEVEL2_PAPERS, LEVEL3_PAPERS);

    /** 13 维度的分档与题包归属 */
    private static final List<DimensionDef> DEFS = List.of(
            // 抑郁：一级 L1-A / 二级 L2-A / 三级 L3-A + L3-G（危机条目也在抑郁题包里）
            new DimensionDef(Dimension.DEPRESSION, bands(40, 55, 70, 100),
                    banks(codes(L1_A), codes(L2_A), codes(L3_A))),
            // 焦虑：一级 L1-B / 二级 L2-B / 三级 L3-B
            new DimensionDef(Dimension.ANXIETY, bands(40, 55, 70, 100),
                    banks(codes(L1_B), codes(L2_B), codes(L3_B))),
            // 压力：二级起才有专测（一级并入焦虑题包，不单独出结论）
            new DimensionDef(Dimension.STRESS, bands(40, 55, 70, 100),
                    banks(null, codes(L2_B), codes(L3_B))),
            // 自卑：一级 L1-C / 二级 L2-C / 三级 L3-C
            new DimensionDef(Dimension.INFERIORITY, bands(40, 55, 70, 100),
                    banks(codes(L1_C), codes(L2_C), codes(L3_C))),
            // 情绪稳定性：一级 L1-E / 二级 L2-E / 三级 L3-H
            new DimensionDef(Dimension.EMOTION_STABILITY, bands(35, 50, 65, 100),
                    banks(codes(L1_E), codes(L2_E), codes(L3_H))),
            // 自我效能感（正向）：一级 L1-D / 二级 L2-D / 三级 L3-D
            new DimensionDef(Dimension.SELF_EFFICACY, bands(35, 50, 65, 100),
                    banks(codes(L1_D), codes(L2_D), codes(L3_D))),
            // 孤独感：一级 L1-C / 二级 L2-C / 三级 L3-C
            new DimensionDef(Dimension.LONELINESS, bands(40, 55, 70, 100),
                    banks(codes(L1_C), codes(L2_C), codes(L3_C))),
            // 正念/觉察（正向）：一级 L1-E / 二级 L2-D / 三级 L3-D
            new DimensionDef(Dimension.MINDFULNESS, bands(35, 50, 65, 100),
                    banks(codes(L1_E), codes(L2_D), codes(L3_D))),
            // 乐观性（正向）：一级 L1-D / 二级 L2-E / 三级 L3-E
            new DimensionDef(Dimension.OPTIMISM, bands(35, 50, 65, 100),
                    banks(codes(L1_D), codes(L2_E), codes(L3_E))),
            // 冲动性：二级起才有专测（一级只有 L1-E 的一道自控题，不单独出结论）
            new DimensionDef(Dimension.IMPULSIVITY, bands(40, 55, 70, 100),
                    banks(null, codes(L2_E), codes(L3_E))),
            // 危机评定：一级 L1-F / 二级 L2-G / 三级 L3-G
            new DimensionDef(Dimension.CRISIS, bands(20, 40, 60, 100),
                    banks(codes(L1_F), codes(L2_G), codes(L3_G))),
            // 适应（正向）：一级 L1-F / 二级 L2-F / 三级 L3-F
            new DimensionDef(Dimension.ADAPTATION, bands(35, 50, 65, 100),
                    banks(codes(L1_F), codes(L2_F), codes(L3_F))),
            // 就业：二级起才有专测
            new DimensionDef(Dimension.EMPLOYMENT, bands(40, 55, 70, 100),
                    banks(null, codes(L2_F), codes(L3_F)))
    );

    private static List<List<String>> banks(List<String> l1, List<String> l2, List<String> l3) {
        return java.util.Arrays.asList(l1, l2, l3);
    }

    private static List<String> codes(String... c) {
        return List.of(c);
    }

    /**
     * 四档阈值：pct ≤ a → NONE，≤ b → LOW，≤ c → MEDIUM，≤100 → HIGH。
     *
     * <p>为什么是四档而不是五档（再加 CRISIS）：危机由<strong>条目级</strong>判定
     * （自杀意念题阳性），不是"得分足够高"推出来的 —— 一个总分很低但第 9 题阳性的人
     * 依然是危机，用分数分档表达不了这件事。
     */
    private static List<DimensionBand> bands(int a, int b, int c, int d) {
        return List.of(
                new DimensionBand(a, RiskLevel.NONE, "状态良好"),
                new DimensionBand(b, RiskLevel.LOW, "轻度困扰"),
                new DimensionBand(Math.min(c, d), RiskLevel.MEDIUM, "明显困扰"),
                new DimensionBand(100, RiskLevel.HIGH, "需要关注"));
    }

    // ── 查询 ────────────────────────────────────────────────────────────────

    /** 某一级的全部题包编码，未知级别抛异常（与老版本行为一致，调用方不必改） */
    public static List<String> papersOfLevel(int level) {
        if (level < 1 || level > 3) {
            throw new IllegalArgumentException("无效的筛查级别：" + level);
        }
        return BY_LEVEL.get(level);
    }

    /** 13 个维度的定义（顺序即雷达图轴序） */
    public static List<DimensionDef> dimensionDefs() {
        return DEFS;
    }

    /** 按维度取定义 */
    public static DimensionDef dimensionOf(Dimension dimension) {
        for (DimensionDef d : DEFS) {
            if (d.dimension() == dimension) {
                return d;
            }
        }
        return null;
    }

    /** 该维度在某一级是否有题（一级不测压力/冲动性/就业） */
    public static boolean measuresAt(Dimension dimension, int level) {
        DimensionDef def = dimensionOf(dimension);
        return def != null && !def.papersOfLevel(level).isEmpty();
    }

    /** 从题包编码反推级别；编码不合法返回 0 */
    public static int levelOfPaper(String paperCode) {
        if (paperCode == null || paperCode.length() < 2 || paperCode.charAt(0) != 'L') {
            return 0;
        }
        char c = paperCode.charAt(1);
        return c >= '1' && c <= '3' ? c - '0' : 0;
    }

    /** 题包是否属于该级别（含防伪题包，防伪码以 "L{级别}-SENSE-x" / "L{级别}-CONS-x" 结尾） */
    public static boolean isAntiCheatPaper(String paperCode) {
        return paperCode != null && (paperCode.contains("-SENSE-") || paperCode.contains("-CONS-"));
    }

    /** 题包 → 计分定义（题包级属性由 {@link #QUESTIONS_PER_PAPER} 与分档规则推出来） */
    public static ScaleDef get(String paperCode) {
        int level = levelOfPaper(paperCode);
        if (level <= 0) {
            return null;
        }
        if (isAntiCheatPaper(paperCode)) {
            // 防伪题包不参与计分，但 start 下发时仍要按 ScaleDef 展示，
            // 题数取该级的防伪题数（常识 3 / 同源 3）
            int count = paperCode.contains("-SENSE-") ? SENSE_ITEMS : CONSISTENCY_ITEMS;
            return new ScaleDef(paperCode, paperCode, paperCode, level, 0, 1, count, 0,
                    1, ScoringRule.SUM, List.of());
        }
        if (!papersOfLevel(level).contains(paperCode)) {
            return null;
        }
        return new ScaleDef(paperCode, paperCode, paperCode, level, 0, 3, QUESTIONS_PER_PAPER, 0,
                Math.max(1, ESTIMATED_MINUTES.getOrDefault(level, 7)), ScoringRule.SUM, List.of());
    }

    /**
     * 各级预计答题时长（分钟）。
     *
     * <p>取 {@link AntiCheatEngine} 时长窗口的中位数：一级 4~14 → 9、二级 5~16 → 10、
     * 三级 6~18 → 12。曾写死 7/9/12，与判定窗口对不上，学生看到"约 7 分钟"
     * 却要卡在"不低于 4 分钟、不超过 14 分钟"之间，两个数字打架。
     */
    private static final Map<Integer, Integer> ESTIMATED_MINUTES = Map.of(1, 9, 2, 10, 3, 12);

    /**
     * 13 个维度在界面/统计里统一的排列顺序（任务书顺序）。
     *
     * <p>辅导员大屏的"维度排行"、学生雷达图的轴序、AI 报告里的维度表都用这一个顺序，
     * 不要各自 {@code Dimension.values()} 一遍 —— 改一次顺序要能一处生效。
     */
    public static List<Dimension> dimensions() {
        return List.of(Dimension.values());
    }

    /** 题包编码前缀 → 该级的计分题包列表；不认识的编码返回空列表 */
    public static List<String> paperCodesOfLevel(int level) {
        return papersOfLevel(level);
    }
}