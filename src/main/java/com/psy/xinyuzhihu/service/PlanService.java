package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.psy.xinyuzhihu.entity.InterventionPlan;
import com.psy.xinyuzhihu.mapper.InterventionPlanMapper;
import com.psy.xinyuzhihu.vo.PlanVO;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 图文干预方案的智能匹配。
 *
 * <p>逐条移植自前端 {@code src/mock/data/plans.js} 的 {@code matchPlans}，
 * 但**那个版本有缺陷，这里已修正**（见"两处修正"）。
 *
 * <h2>两组候选，两种处理</h2>
 *
 * <p><b>中高风险（MEDIUM / HIGH / CRISIS）</b>：按 {@code target_problem} 精确筛选，
 * 再按学院/年级加权排序取前 N 条。
 *
 * <p><b>低风险（NONE / LOW）</b>：**不按标签硬凑**，而是从"年级/学院适配"的方案池里
 * <b>随机</b>取 2 条。理由见下面的修正②。
 *
 * <h2>两处修正（都是从线上数据里发现的真问题）</h2>
 *
 * <p><b>修正①：年级/学院不匹配的方案，从"扣分"改为"剔除"。</b>
 * <p>原实现的打分是：
 * <pre>
 *   基础分 = priority
 *   学院命中 +1000，年级命中 +500
 *   有明确指向但不匹配：学院 -800，年级 -400
 * </pre>
 * 设计意图是"专属但不对口的方案排到通用方案后面，而不是被直接剔除 ——
 * 万一某个标签下只有专属方案，学生至少还能看到内容"。
 *
 * <p>⚠️ 这个意图在"某个标签下只有专属方案"时**直接失效**：扣多少分都没用，
 * 因为它们是**唯一**的候选，照样被返回。实测：
 * <pre>
 *   方案库的「适应」标签下只有 2 条，且都是 target_grade = 2026（大一）
 *   一个 2023 级（大四）的学生被推了「大一新生适应指南：前八周最该做的三件事」
 *   和「宿舍关系调适」—— 大四学生看到大一内容，明显不对口
 * </pre>
 * 所以年级/学院**明确指向别的群体时直接剔除**，不再靠罚分。剔除后数量不足时，
 * 用"通用方案"（{@code target_grade} / {@code target_college} 为 null）补齐 ——
 * 通用方案本来就是"对所有人都合适"的那一批，这才是正确的兜底，而不是硬塞专属方案。
 *
 * <p><b>修正②：低风险改为随机抽取，且不按标签硬凑。</b>
 * <p>低风险学生的各维度分数都在正常范围内，{@code deriveMainTag} 给出的标签
 * （常见是「适应」）**本身就没多少信息量** —— 它是从"都不高"里挑了个相对最高的。
 * 此时按标签精确匹配，会把仅有的一两条专属方案推给学生，即使它们对口。
 *
 * <p>而低风险恰恰是最不需要"精准干预"的人群：给几条通用的心理健康科普，
 * 读哪条差别不大，随机反而避免了"每次进来看到的都是同一篇"。
 * 所以这里改为从适配池里随机取 {@link #LOW_RISK_PLAN_LIMIT} 条。
 *
 * <p>⚠️ 随机池里刻意剔除了「危机」类方案：那是给自伤意念阳性的学生看的
 * （内容如"当你有伤害自己的念头时，请先看这一页"），
 * 出现在一个各项指标正常的学生首页上会造成不必要的恐慌。
 */
@Service
public class PlanService {

    /** 通用方案的 target_college / target_grade 为 null，视作"对所有人都合适" */
    private static final int COLLEGE_MATCH = 1000;
    private static final int GRADE_MATCH = 500;

    /** 低风险时随机抽取的条数。低风险不需要"一屏读完"，2 条足够 */
    private static final int LOW_RISK_PLAN_LIMIT = 2;

    /**
     * 一次返回的上限（优化4："测评完按报告分配适配方案，至少 3 个，右下角有'更多'跳转"）。
     *
     * <p>首页只展示前 {@code DASHBOARD_PLAN_LIMIT}（3）条，"更多"抽屉一次要够铺满一屏，
     * 所以匹配结果整体放宽到 6 条 —— 再多的方案学生也读不完，反而挑花眼。
     */
    private static final int MATCH_PLAN_LIMIT = 6;

    /** 低于这个困扰度（0~100）的维度不参与方案匹配 —— 没困扰的人不需要对应方案 */
    private static final int PLAN_TRIGGER_THRESHOLD = 35;

    /** 低风险不推送危机类方案 */
    private static final String TAG_CRISIS = "危机";

    /**
     * 危机维度的中文名。
     *
     * <p>⚠️ 方案表的 {@code target_problem} 用「危机」，而测评结果的维度名是「危机评定」——
     * 两个词指同一件事但字面不同。直接拿维度名去查方案会是空集，
     * 所以这里显式映射一次，不在两处各自写字符串。
     */
    private static final String DIMENSION_CRISIS = "危机评定";

    /**
     * 判断某条方案是不是危机类。
     *
     * <p>优化4 补了 26 篇维度方案之后，「危机评定」这个维度名下也有 2 篇
     * （"当你有伤害自己的念头时…"）。只比较 {@code "危机"} 一个词会漏掉它们，
     * 低风险随机池里就可能抽到"先看这一页"，所以两个标签都要认。
     */
    private static boolean isCrisisPlan(InterventionPlan plan) {
        String tag = plan == null ? null : plan.getTargetProblem();
        return TAG_CRISIS.equals(tag) || DIMENSION_CRISIS.equals(tag);
    }

    /** 风险等级里属于"低风险"的两档（与 ScaleDefs 的 ThresholdBand 一致） */
    private static final String RISK_NONE = "NONE";
    private static final String RISK_LOW = "LOW";

    private final InterventionPlanMapper planMapper;

    public PlanService(InterventionPlanMapper planMapper) {
        this.planMapper = planMapper;
    }

    /**
     * 按主要问题标签匹配方案（不带风险等级，等价于"中高风险"分支）。
     *
     * <p>保留这个重载是为了兼容还没有改传 riskLevel 的调用点。
     * 新代码请用五参版本 —— 风险等级决定了走"标签匹配"还是"随机抽取"。
     */
    public List<PlanVO> match(String targetProblem, String college, String grade, int limit) {
        return match(targetProblem, college, grade, limit, null);
    }

    /**
     * 按"报告里的多维结果"匹配方案（优化4 的主路径）。
     *
     * <p>与单标签版本的区别：主标签只取了一个维度，而报告里有 13 个。
     * 主标签是「适应」的学生，可能焦虑维度同样很高 —— 只给他适应类方案，
     * 等于把报告里读出的一半问题丢掉了。
     *
     * <p>排序规则：
     * <ol>
     *   <li>主标签的方案排最前（它是 deriveMainTag 从报告里挑出的"最突出"的那一项）；</li>
     *   <li>其余维度按困扰度从高到低轮流补，每个维度最多补 1 篇 ——
     *       否则抑郁 90 分的学生会收到 4 篇抑郁方案、一篇都读不到焦虑那篇；</li>
     *   <li>困扰度低于 {@link #PLAN_TRIGGER_THRESHOLD} 的维度不参与；</li>
     *   <li>危机类方案只给危机维度确实偏高的学生，绝不当"通用推荐"发出去。</li>
     * </ol>
     *
     * @param tags         维度中文名 → 困扰度（0~100），通常直接来自 radar 的 data
     * @param mainTag      deriveMainTag 给出的主标签，可为 null
     * @param riskLevel    NONE / LOW / MEDIUM / HIGH / CRISIS
     * @param limit        最多返回条数
     */
    public List<PlanVO> matchByDimensions(java.util.Map<String, Integer> tags,
                                          String mainTag,
                                          String college,
                                          String grade,
                                          String riskLevel,
                                          int limit) {
        if (limit <= 0) {
            return List.of();
        }
        java.util.Map<String, Integer> scores = tags == null ? java.util.Map.of() : tags;

        // 低风险：不按标签硬凑，随机抽 —— 见类注释的修正②
        if (isLowRisk(riskLevel)) {
            return randomForLowRisk(college, grade, limit);
        }

        int cap = Math.min(limit, MATCH_PLAN_LIMIT);
        List<PlanVO> picked = new ArrayList<>(cap);
        Set<String> usedCodes = new HashSet<>();
        Set<String> usedDimensions = new HashSet<>();

        // 第一轮：主标签优先
        if (notBlank(mainTag)) {
            collect(mainTag, college, grade, 2, picked, usedCodes, usedDimensions);
        }

        // 第二轮：其余维度按困扰度降序，每个维度最多补 1 篇
        List<java.util.Map.Entry<String, Integer>> hot = new ArrayList<>(scores.entrySet());
        hot.sort(Comparator.comparingInt((java.util.Map.Entry<String, Integer> e) -> -e.getValue()));
        for (java.util.Map.Entry<String, Integer> e : hot) {
            if (picked.size() >= cap) {
                break;
            }
            if (e.getValue() == null || e.getValue() < PLAN_TRIGGER_THRESHOLD) {
                continue;
            }
            String dim = e.getKey();
            // 「危机评定」是维度名，「危机」是方案表的标签 —— 两者都要认，
            // 但归到同一个去重键上，避免两条危机类方案同时出现
            if (DIMENSION_CRISIS.equals(dim) || TAG_CRISIS.equals(dim)) {
                continue;   // 危机类见下面单独处理
            }
            collect(dim, college, grade, 1, picked, usedCodes, usedDimensions);
        }

        // 危机类方案：只有真正测出危机维度偏高时才给
        Integer crisisScore = scores.get(DIMENSION_CRISIS);
        if (crisisScore == null) {
            crisisScore = scores.get(TAG_CRISIS);
        }
        boolean crisisHot = crisisScore != null && crisisScore >= PLAN_TRIGGER_THRESHOLD;
        if (crisisHot && picked.size() < cap) {
            collect(TAG_CRISIS, college, grade, 1, picked, usedCodes, usedDimensions);
        }

        // 仍然不够（方案库缺这个维度）：用通用方案补齐
        if (picked.size() < cap) {
            List<InterventionPlan> fallback = generalPlans(college, grade);
            fallback.removeIf(PlanService::isCrisisPlan);
            fallback.sort(Comparator.comparingInt(
                    (InterventionPlan p) -> p.getPriority() == null ? 0 : p.getPriority()).reversed());
            for (InterventionPlan p : fallback) {
                if (picked.size() >= cap) {
                    break;
                }
                if (usedCodes.contains(p.getPlanCode())) {
                    continue;
                }
                picked.add(PlanVO.from(p));
                usedCodes.add(p.getPlanCode());
            }
        }
        return picked;
    }

    /**
     * 按单个标签收若干篇方案进结果集，跳过已收过的与已用过的维度。
     *
     * @param perDimension 这个维度最多收几篇（主标签 2 篇，其余 1 篇）
     */
    private void collect(String dimension, String college, String grade, int perDimension,
                         List<PlanVO> picked, Set<String> usedCodes, Set<String> usedDimensions) {
        if (!usedDimensions.add(dimension)) {
            return;
        }
        List<InterventionPlan> candidates = planMapper.selectList(
                Wrappers.<InterventionPlan>lambdaQuery()
                        .eq(InterventionPlan::getTargetProblem, dimension)
                        .eq(InterventionPlan::getStatus, 1)
                        .orderByAsc(InterventionPlan::getId));
        candidates.removeIf(p -> notBlank(p.getTargetGrade()) && !p.getTargetGrade().equals(grade));
        candidates.removeIf(p -> notBlank(p.getTargetCollege()) && !p.getTargetCollege().equals(college));

        List<InterventionPlan> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator
                .comparingInt((InterventionPlan p) -> score(p, college, grade)).reversed()
                .thenComparing(InterventionPlan::getId));

        int taken = 0;
        for (InterventionPlan p : sorted) {
            if (taken >= perDimension) {
                break;
            }
            if (!usedCodes.add(p.getPlanCode())) {
                continue;
            }
            picked.add(PlanVO.from(p));
            taken++;
        }
    }

    /**
     * 按主要问题标签 + 风险等级匹配方案。
     *
     * @param targetProblem deriveMainTag 推导出的标签（抑郁/焦虑/就业/适应/危机），可为 null
     * @param college       学生学院，可为 null
     * @param grade         学生年级，可为 null
     * @param limit         最多返回条数
     * @param riskLevel     NONE / LOW / MEDIUM / HIGH / CRISIS；null 按"非低风险"处理
     */
    public List<PlanVO> match(String targetProblem, String college, String grade,
                              int limit, String riskLevel) {
        if (limit <= 0) {
            return List.of();
        }
        if (isLowRisk(riskLevel)) {
            // 低风险：不要求 targetProblem，随机抽 —— 见类注释的修正②
            return randomForLowRisk(college, grade);
        }
        if (targetProblem == null || targetProblem.isBlank()) {
            return List.of();
        }

        List<InterventionPlan> candidates = planMapper.selectList(
                Wrappers.<InterventionPlan>lambdaQuery()
                        .eq(InterventionPlan::getTargetProblem, targetProblem)
                        .eq(InterventionPlan::getStatus, 1)
                        // 按 id 排：List.sort 是稳定排序，同分方案因此保持入库顺序，
                        // 与 mock 数组顺序一致 —— 否则同分方案的先后会随机漂移
                        .orderByAsc(InterventionPlan::getId));

        // ⚠️ 修正①：明确指向别的年级/学院的方案直接剔除，不靠 -400 罚分。
        //    罚分只在"还有别的候选"时才有意义；当它们是唯一候选时会照样被返回。
        candidates.removeIf(p -> notBlank(p.getTargetGrade()) && !p.getTargetGrade().equals(grade));
        candidates.removeIf(p -> notBlank(p.getTargetCollege()) && !p.getTargetCollege().equals(college));

        record Scored(InterventionPlan plan, int score) {
        }

        List<Scored> scored = new ArrayList<>(candidates.size());
        for (InterventionPlan plan : candidates) {
            scored.add(new Scored(plan, score(plan, college, grade)));
        }
        scored.sort(Comparator.comparingInt(Scored::score).reversed());

        List<PlanVO> picked = new ArrayList<>(limit);
        for (Scored s : scored) {
            if (picked.size() >= limit) {
                break;
            }
            picked.add(PlanVO.from(s.plan()));
        }

        // 同标签下只有"别的人群专属"方案时，剔除后就空了。
        // 用通用方案补齐 —— 它们本来就标注了"对所有人都合适"。
        if (picked.size() < limit) {
            // ⚠️ 用 Integer 不是 Long：InterventionPlan.id 是 int 类型的主键
            Set<Integer> usedIds = new HashSet<>();
            for (Scored s : scored) {
                usedIds.add(s.plan().getId());
            }
            List<InterventionPlan> fallback = generalPlans(college, grade);
            fallback.sort(Comparator.comparingInt(
                    (InterventionPlan p) -> p.getPriority() == null ? 0 : p.getPriority()).reversed());
            for (InterventionPlan p : fallback) {
                if (picked.size() >= limit) {
                    break;
                }
                if (usedIds.contains(p.getId())) {
                    continue;
                }
                picked.add(PlanVO.from(p));
            }
        }
        return picked;
    }

    /**
     * 低风险：从"年级/学院适配"的方案池里随机取若干条。
     *
     * <p>池子的构成：
     * <ul>
     *   <li>只取 {@code status = 1} 的方案；</li>
     *   <li>年级/学院**明确指向别的群体**的剔除（同修正①）；</li>
     *   <li>剔除「危机」类 —— 它在低风险学生的首页上会造成不必要的恐慌。</li>
     * </ul>
     *
     * <p>⚠️ 用 {@link Collections#shuffle} 而不是 {@code ORDER BY RAND()}：
     * 候选集只有十来人，内存里打乱更省一次全表扫描，也便于把"剔除规则"
     * 写在 Java 里（SQL 里写一堆 NOT / IS NULL 会难读）。
     */
    private List<PlanVO> randomForLowRisk(String college, String grade) {
        return randomForLowRisk(college, grade, LOW_RISK_PLAN_LIMIT);
    }

    private List<PlanVO> randomForLowRisk(String college, String grade, int limit) {
        List<InterventionPlan> pool = generalPlans(college, grade);
        pool.removeIf(PlanService::isCrisisPlan);
        Collections.shuffle(pool);
        return pool.stream()
                .limit(limit)
                .map(PlanVO::from)
                .toList();
    }

    /**
     * 取"对该学生群体适用"的方案：年级/学院为空（通用）或与本学生一致。
     *
     * <p>这个方法被两处复用：低风险的随机池、中高风险的兜底补齐。
     * 抽出来是为了让"什么叫适用"只有一处定义 —— 两处各写一份的话，
     * 迟早会出现"随机池里有、兜底里没有"这种只有特定学生才撞得到的差异。
     */
    private List<InterventionPlan> generalPlans(String college, String grade) {
        List<InterventionPlan> all = planMapper.selectList(
                Wrappers.<InterventionPlan>lambdaQuery()
                        .eq(InterventionPlan::getStatus, 1)
                        .orderByAsc(InterventionPlan::getId));
        all.removeIf(p -> notBlank(p.getTargetGrade()) && !p.getTargetGrade().equals(grade));
        all.removeIf(p -> notBlank(p.getTargetCollege()) && !p.getTargetCollege().equals(college));
        return all;
    }

    /**
     * 适配方案智能体的<b>候选池</b>：这个人此刻可以被推荐到的全部方案。
     *
     * <p>智能体只允许从这个池子里挑 —— 它不生成方案正文，只做"挑哪几篇、按什么顺序、
     * 为什么"这三件事。这样"模型会不会编一篇不存在的方案"这个问题从根上不存在：
     * 返回给前端的每一篇都有 {@code planCode}，都能点开读到正文。
     *
     * <h3>池子怎么划</h3>
     * <ul>
     *   <li>只取 {@code status = 1} 的方案，且年级/学院必须"通用或与本学生一致"
     *       —— 与 {@link #generalPlans} 同一口径，不另起一份定义；</li>
     *   <li><b>危机类只在危机维度确实偏高时入池</b>。这条是硬规则，不交给模型判断：
     *       没有阳性信号的人，"当你有伤害自己的念头时"这一页出现在推荐里
     *       本身就是一次误报（2026-11-11 已发生过一次）；</li>
     *   <li>低风险（NONE / LOW）时<b>按标签打散</b>：低风险学生的各维度都在正常范围，
     *       按标签精确匹配等于"从都不高里挑了个相对最高的"，给几篇通用科普更合适
     *       （见类注释的修正②）。</li>
     * </ul>
     *
     * @param tags      维度中文名 → 困扰度，来自 radar
     * @param riskLevel NONE / LOW / MEDIUM / HIGH / CRISIS
     * @param college   学生学院
     * @param grade     学生年级
     * @return 候选方案，按"与该学生画像的相关度"降序；调用方可以再截断
     */
    public List<InterventionPlan> candidatePool(java.util.Map<String, Integer> tags,
                                                String riskLevel,
                                                String college,
                                                String grade) {
        java.util.Map<String, Integer> scores = tags == null ? java.util.Map.of() : tags;
        List<InterventionPlan> pool = new ArrayList<>(generalPlans(college, grade));

        Integer crisisScore = scores.get(DIMENSION_CRISIS);
        if (crisisScore == null) {
            crisisScore = scores.get(TAG_CRISIS);
        }
        boolean crisisHot = crisisScore != null && crisisScore >= PLAN_TRIGGER_THRESHOLD;
        if (!crisisHot) {
            pool.removeIf(PlanService::isCrisisPlan);
        }

        // 相关度：方案指向的维度困扰度越高越靠前；通用方案（targetProblem 为空）
        // 给一个位于阈值之上的中性分，不至于永远垫底、也不至于抢掉真有问题的那几篇
        List<InterventionPlan> ranked = new ArrayList<>(pool);
        ranked.sort(Comparator
                .comparingInt((InterventionPlan p) -> relevance(p, scores)).reversed()
                .thenComparing(InterventionPlan::getId));
        return ranked;
    }

    /** 这篇方案与该学生画像的相关度（仅用于池内排序，不是对外可见的分数） */
    private static int relevance(InterventionPlan plan, java.util.Map<String, Integer> scores) {
        String tag = plan.getTargetProblem();
        if (!notBlank(tag)) {
            return PLAN_TRIGGER_THRESHOLD;
        }
        if (TAG_CRISIS.equals(tag) || DIMENSION_CRISIS.equals(tag)) {
            return scores.getOrDefault(DIMENSION_CRISIS, scores.getOrDefault(TAG_CRISIS, 0));
        }
        return scores.getOrDefault(tag, 0);
    }

    /**
     * 不带标签的通用推荐（首页"换一批"走的路径）。
     *
     * <p>⚠️ 这里**也要做年级/学院过滤**。原实现直接取前 N 条，于是
     * 一个 2023 级的「就业」方案会出现在低年级学生的"换一批"里 ——
     * 与匹配分支是同一类问题，只是这条路径不带标签、不容易被注意到。
     *
     * <p>⚠️ 危机类必须剔除。2026-11-11 实测：一个还没测评过的学生点"更多"，
     * 第三条是「当你有伤害自己的念头时，请先看这一页」——
     * 给一个没有任何阳性信号的人推这页，只会造成不必要的恐慌。随机池里
     * 早就剔除了它，通用推荐这条路径漏了。
     */
    public List<PlanVO> recommend(int limit, String college, String grade) {
        if (limit <= 0) {
            return List.of();
        }
        List<InterventionPlan> pool = generalPlans(college, grade);
        pool.removeIf(PlanService::isCrisisPlan);
        return pool.stream()
                .sorted(Comparator.comparingInt(
                        (InterventionPlan p) -> p.getPriority() == null ? 0 : p.getPriority()).reversed())
                .limit(limit)
                .map(PlanVO::from)
                .toList();
    }

    /**
     * 方案详情；不存在时返回 null，由调用方决定文案。
     *
     * <p>⚠️ 按 {@code plan_code} 查，**不是**数字主键。mock 的
     * {@code findPlan(planCode)} 也是按 code 匹配，而路径参数名是 {@code {id}} ——
     * 名字有误导性，但契约以实现为准：前端拿到的 {@code planCode} 形如
     * {@code PLAN_EMPLOY_01}，用数字去接会在类型转换时就 500，
     * 而不是"查不到"这种可解释的失败。
     */
    public PlanVO detail(String planCode) {
        if (planCode == null || planCode.isBlank()) {
            return null;
        }
        InterventionPlan plan = planMapper.selectOne(Wrappers.<InterventionPlan>lambdaQuery()
                .eq(InterventionPlan::getPlanCode, planCode));
        return plan == null ? null : PlanVO.from(plan);
    }

    private int score(InterventionPlan plan, String college, String grade) {
        int total = plan.getPriority() == null ? 0 : plan.getPriority();

        String planCollege = plan.getTargetCollege();
        if (notBlank(planCollege)) {
            total += planCollege.equals(college) ? COLLEGE_MATCH : 0;
        }

        String planGrade = plan.getTargetGrade();
        if (notBlank(planGrade)) {
            total += planGrade.equals(grade) ? GRADE_MATCH : 0;
        }

        return total;
    }

    private static boolean isLowRisk(String riskLevel) {
        return RISK_NONE.equals(riskLevel) || RISK_LOW.equals(riskLevel);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
