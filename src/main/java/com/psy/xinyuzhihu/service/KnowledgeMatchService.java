package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.psy.xinyuzhihu.entity.KnowledgeTopic;
import com.psy.xinyuzhihu.mapper.KnowledgeTopicMapper;
import com.psy.xinyuzhihu.scoring.ScoreResult;
import com.psy.xinyuzhihu.vo.KnowledgeRecommendVO;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 测评收口后的心理科普推荐。
 *
 * <h2>两组推荐，两种筛法</h2>
 * <b>第一组按年级。</b>知识库 1 把"大一最容易焦虑的 8 件事"…"大四最容易焦虑的 8 件事"
 * 拆成了可查询的条目（{@code kind = GRADE_CAUSE}、{@code grade_level = 大二}）。
 * 学生是大二就只看大二那一组 —— 年级在这里是**过滤条件**，不是排序权重。
 * 这一点与 {@code PlanService} 不同：那里年级只值 +500 分，一个 2025 级的学生
 * 照样会看到 2023 级的方案，只是排后面。
 *
 * <p><b>第二组按评分差异。</b>规则是"本次哪些维度分高，就补哪些维度的内容"。
 * 它回答的是第一组回答不了的问题：年级清单是给所有人的，而这一组是给"你这次
 * 焦虑分比抑郁分更突出"这件事的。所以两组的内容不会重复 —— 第二组会跳过
 * 第一组已经用掉的维度。
 *
 * <h2>为什么排序用归一化分数而不是原始分</h2>
 * 三级题库的题量不同（一级 10 题一包、三级 20 题一维），同一维度在不同级别下
 * 满分并不一样：一级"抑郁"满 30 分，三级"抑郁"满 60 分。直接比 12 分和 30 分毫无意义。
 * 所以新体系里 {@code ScoreResult.dimensionScores} 存的**本来就是**归一化百分比
 * （{@code round(得分 / 满分 * 100)}，由 {@code ScoringEngine.evaluateDimensions} 算好），
 * 这里直接拿来比较，不再有"哪张量表该取标准分"这种特例。
 *
 * <h2>为什么全表取回在内存里算</h2>
 * 与 {@code PlanService} 同源的理由：候选集是整张字典表（107 条），
 * 给这种规模写一条带 CASE WHEN 权重的 SQL，会让"为什么推荐了这条"无法在代码里
 * 读出来 —— 而推荐理由恰恰是要写在界面上给学生看的。表变大之后再加 WHERE 即可，
 * {@code ix_knowledge_topic_match} 就是为那一步准备的。
 *
 * <h2>为什么这个类不知道"会话"是什么</h2>
 * 它只接收一个已经算好的 {@code List<ScoreResult>} + 年级，**不注入 AssessmentService**；
 * 反过来由 AssessmentService 注入它（组合，单向依赖）。这不只是风格问题：
 * 两边互相注入时 Spring 会直接以 "requested bean is currently in creation" 启动失败，
 * 而这条循环依赖的名字看起来完全合理（"推荐要读会话、会话结果要带推荐"）。
 * 会话的读取与归属校验留在 AssessmentService —— 那里已经有 sessionRecords 与
 * summarise，再写一份就会有两套会话口径，而它们的差异只会在跨级会话上暴露。
 */
@Service
public class KnowledgeMatchService {

    /** 年级 → 中文年级名。基准与前端 constants.js 的 gradeLabel 完全一致 */
    private static final Map<String, String> GRADE_LABELS = Map.of(
            "2026", "大一",
            "2025", "大二",
            "2024", "大三",
            "2023", "大四");
    private static final String GRADE_ALL = "通用";

    private static final String KIND_GRADE_CAUSE = "GRADE_CAUSE";
    private static final String KIND_GENERAL = "GENERAL";
    private static final String KIND_FALLACY = "FALLACY";

    private static final String DIM_DEPRESSION = "抑郁";
    private static final String DIM_ANXIETY = "焦虑";
    private static final String DIM_ACADEMIC = "学业";
    private static final String DIM_SOCIAL = "人际";
    private static final String DIM_ADJUST = "适应";
    private static final String DIM_EMPLOY = "就业";
    private static final String DIM_CRISIS = "危机";

    /** 第一组最多几条：8 条里挑 3 条，学生在报告页能读完 */
    private static final int GRADE_TOPICS = 3;
    /** 第二组最多几条 */
    private static final int SCORE_TOPICS = 2;
    /** 第二组最多涉及几个维度：只补一个方向，避免把年级清单又铺一遍 */
    private static final int SCORE_DIMENSIONS = 1;

    /**
     * 归一化分低于这个值就不认为"这个维度值得单独补内容"。
     *
     * <p>取 45 而不是某个量表阈值，是因为这里处理的是**维度之间的相对高低**。
     * 一个 PHQ-9 得 8 分（低于阈值、但占满分 30%）的学生，和焦虑维度的差距
     * 才是要看的量；用绝对阈值会把"分数普遍不高但确实有偏向"的情况全部滤掉。
     */
    private static final int SCORE_DIMENSION_FLOOR = 45;

    /** 量表 → 它代表哪个维度、满分与两个关注阈值（新体系已改用维度，保留给历史数据解析） */
    @SuppressWarnings("unused")
    private record Signal(String code, String dimension, String displayName,
                          int max, int elevatedAt, int highAt) {
    }

    /**
     * 维度 → 知识库里的 dimension 词表项。
     *
     * <p>知识库（sql/80_knowledge.sql）的 dimension 列一直用的是"抑郁 / 焦虑 / 学业 /
     * 人际 / 适应 / 就业 / 危机"这一套词，而 13 维测评体系叫"抑郁 / 焦虑 / 压力 / 自卑 /
     * 情绪稳定性 / 自我效能感 / 孤独感 / 正念/觉察 / 乐观性 / 冲动性 / 危机评定 / 适应 / 就业"。
     * 两套词只能在这里对齐一次：新增维度时要么在知识库里补同名词条，
     * 要么在下面挂到最接近的已有词上 —— 而不是让 pickScoreTopics 拿着
     * "情绪稳定性"去库里精确匹配，结果一条也查不到。
     *
     * <p>挂靠的依据是"学生读这一条能不能对上他那件事"，不是字面相似：
     * 自卑与孤独感都指向人际议题，正念与自我效能都指向认知调节。
     */
    private static final Map<String, String> DIMENSION_TO_TOPIC = Map.ofEntries(
            Map.entry("抑郁", DIM_DEPRESSION),
            Map.entry("焦虑", DIM_ANXIETY),
            Map.entry("压力", DIM_ACADEMIC),
            Map.entry("自卑", DIM_SOCIAL),
            Map.entry("情绪稳定性", DIM_SOCIAL),
            Map.entry("自我效能感", DIM_ACADEMIC),
            Map.entry("孤独感", DIM_SOCIAL),
            Map.entry("正念/觉察", DIM_SOCIAL),
            Map.entry("乐观性", DIM_ADJUST),
            Map.entry("冲动性", DIM_ADJUST),
            Map.entry("危机评定", DIM_CRISIS),
            Map.entry("适应", DIM_ADJUST),
            Map.entry("就业", DIM_EMPLOY));

    /**
     * 各维度"相对偏高"的界值（百分比）。
     *
     * <p>新体系里维度本身的定档（40/55/70 之类）在 {@code ScaleDefs.DEFS} 里，
     * 而且正负向维度的判据相反（正向维度分越高越好）。这里需要的是另一个东西：
     * <strong>"这次该不该单独补这个方向的内容"</strong>。正向维度 Likewise 只在
     * 明显偏低时才值得补，所以这里的界值一律以"困扰程度"表达，
     * 由 {@link #troublePercent(String, int)} 把正向维度翻过来。
     *
     * <p>两个数各管一件事：{@code elevatedAt} 决定"要不要提"，
     * {@code highAt} 决定推荐理由里说"明显偏高"还是"需要关注"。
     * 数值取自各维度 bands 的前两档，改 bands 时这里要一起看。
     */
    private static final Map<String, int[]> DIMENSION_THRESHOLD = Map.ofEntries(
            Map.entry("抑郁", new int[]{55, 70}),
            Map.entry("焦虑", new int[]{55, 70}),
            Map.entry("压力", new int[]{55, 70}),
            Map.entry("自卑", new int[]{55, 70}),
            Map.entry("情绪稳定性", new int[]{50, 65}),
            Map.entry("自我效能感", new int[]{50, 65}),
            Map.entry("孤独感", new int[]{55, 70}),
            Map.entry("正念/觉察", new int[]{50, 65}),
            Map.entry("乐观性", new int[]{50, 65}),
            Map.entry("冲动性", new int[]{55, 70}),
            Map.entry("危机评定", new int[]{40, 60}),
            Map.entry("适应", new int[]{50, 65}),
            Map.entry("就业", new int[]{55, 70}));

    /** 正向维度：分越高越好，算"困扰程度"时要翻过来 */
    private static final Set<String> POSITIVE_DIMENSIONS =
            Set.of("自我效能感", "正念/觉察", "乐观性", "适应");

    private final KnowledgeTopicMapper topicMapper;

    public KnowledgeMatchService(KnowledgeTopicMapper topicMapper) {
        this.topicMapper = topicMapper;
    }

    // ══════════════════════════ 对外入口 ══════════════════════════

    /**
     * 按一次测评的结果推导推荐内容。
     *
     * @param results 本会话的全部量表结果（跨级聚合过的）
     * @param grade   学生年级，取自 sys_user.grade
     */
    public KnowledgeRecommendVO recommend(List<ScoreResult> results, String grade) {
        List<ScoreResult> safeResults = results == null ? List.of() : results;
        String gradeLabel = grade == null ? null : GRADE_LABELS.get(grade.trim());

        List<KnowledgeTopic> all = topicMapper.selectList(Wrappers.<KnowledgeTopic>lambdaQuery()
                .eq(KnowledgeTopic::getStatus, 1)
                .orderByAsc(KnowledgeTopic::getPriority)
                .orderByAsc(KnowledgeTopic::getId));

        boolean crisisHit = safeResults.stream().anyMatch(ScoreResult::crisisHit);
        // 危机命中的学生最需要的是真人介入，不是让他读思维误区。
        // 这个排除是刻意的：一篇讲"灾难化思维"的科普，出现在自伤意念阳性之后，
        // 读起来会像是在说"你的问题只是想法不对"。
        Set<String> excluded = crisisHit ? Set.of(DIM_CRISIS) : Set.of();

        List<KnowledgeRecommendVO.ScaleContext> context = buildContext(safeResults);
        Map<String, DimensionScore> dimensions = foldByDimension(context);

        // 主方向：**困扰程度**最高的那个维度。决定"第二组补哪个方向"
        // 以及"第一组里哪两条最相关"。
        //
        // 这里比的是 troublePercent 而不是 percent：正向维度（自我效能感、乐观性、
        // 正念、适应）分越高越健康，直接按 percent 取最大会把"我状态很好"当成
        // 最需要被关照的一维 —— 年级清单围着它排、依据文案写"这一维相对最突出"，
        // 读起来正好是反的。
        String primaryDimension = dimensions.values().stream()
                .max(Comparator
                        .comparingInt((DimensionScore d) -> troublePercent(d.dimension(), d.percent()))
                        .thenComparingInt(DimensionScore::percent)
                        .thenComparing(DimensionScore::dimension))
                .map(DimensionScore::dimension)
                .orElse(null);

        List<KnowledgeRecommendVO.TopicVO> gradeTopics =
                pickGradeTopics(all, gradeLabel, primaryDimension, crisisHit);
        // 第二组按定义是"年级组没覆盖到的方向"，而知识库方向是粗粒度的（自卑、孤独感、
        // 情绪稳定性、正念全映射到"人际"）。两个硬性约束一起收敛：
        //   ① 第一组不准占用主方向 —— 主方向一定由第二组来出，否则学生最突出的那一维
        //      只会看到一条泛泛的年级条目，看不到针对它的内容；
        //   ② 第二组不准重复第一组用掉的方向（两组都推"人际"会读起来像同一件事）。
        // ① 先执行，所以 ① 优先：即使年级组因此少一条，也比"主方向没内容"好。
        Set<String> primaryTopicDim = primaryDimension == null
                ? Set.of() : Set.of(topicDimensionOf(primaryDimension));
        List<KnowledgeRecommendVO.TopicVO> finalGradeTopics = gradeTopics.stream()
                .filter(t -> !primaryTopicDim.contains(topicDimensionOf(t.getDimension())))
                .toList();
        if (dimensions.get(primaryDimension) != null) {
            // 主方向本该有的知识库内容不存在时（例如映射到了从不出现的方向），
            // 把被挤掉的那条放回来，避免第一组因为一次映射失误而凭空少内容
            Set<String> kept = new HashSet<>();
            for (KnowledgeRecommendVO.TopicVO t : finalGradeTopics) {
                kept.add(topicDimensionOf(t.getDimension()));
            }
            String primaryTopic = topicDimensionOf(primaryDimension);
            if (!kept.contains(primaryTopic) && firstOf(all, KIND_FALLACY, primaryTopic) == null) {
                finalGradeTopics = new ArrayList<>(finalGradeTopics);
                for (KnowledgeRecommendVO.TopicVO t : gradeTopics) {
                    if (primaryTopicDim.contains(topicDimensionOf(t.getDimension()))) {
                        finalGradeTopics.add(t);
                        break;
                    }
                }
            }
        }

        List<KnowledgeRecommendVO.TopicVO> scoreTopics =
                pickScoreTopics(all, dimensions, finalGradeTopics, excluded);
        Set<String> gradeTopicDims = new HashSet<>();
        for (KnowledgeRecommendVO.TopicVO t : finalGradeTopics) {
            gradeTopicDims.add(topicDimensionOf(t.getDimension()));
        }
        List<KnowledgeRecommendVO.TopicVO> finalScoreTopics = new ArrayList<>(scoreTopics.size());
        for (KnowledgeRecommendVO.TopicVO t : scoreTopics) {
            if (!gradeTopicDims.contains(topicDimensionOf(t.getDimension()))) {
                finalScoreTopics.add(t);
            }
        }
        scoreTopics = finalScoreTopics;
        gradeTopics = finalGradeTopics;

        KnowledgeRecommendVO vo = new KnowledgeRecommendVO();
        vo.setGradeLabel(gradeLabel);
        vo.setContext(context);
        vo.setExcludedDimensions(new ArrayList<>(excluded));
        vo.setGrade(gradeTopics.isEmpty() ? List.of()
                : List.of(KnowledgeRecommendVO.Group.of("GRADE",
                        gradeLabel == null ? "你可能会遇到的事" : gradeLabel + "阶段你可能会遇到的事",
                        "按年级整理的常见焦虑来源，点开有详解和具体做法",
                        gradeTopics)));
        vo.setScore(scoreTopics.isEmpty() ? List.of()
                : List.of(KnowledgeRecommendVO.Group.of("SCORE",
                        "根据这次评分，也建议看看",
                        "你的分数在这些维度上更突出，补一点对应的内容",
                        scoreTopics)));
        vo.setBasis(buildBasis(gradeLabel, dimensions, primaryDimension, context));
        return vo;
    }

    // ══════════════════════════ 分数 → 维度 ══════════════════════════

    /**
     * 把量表结果转成"展示用的分数快照"。
     *
     * <p>只输出本次实际测到的维度。一级只覆盖抑郁/焦虑/自卑/自我效能/情绪稳定性/正念/
     * 乐观/适应/危机这一批，二级才加上压力/冲动性/就业 —— 没测到的维度如果也出现在
     * 依据列表里，学生会对着一屏自己没答过的分数发懵。
     *
     * <p>键用维度名（"抑郁"）而不是量表编码：新题库里没有"PHQ-9 这张表"了，
     * 一维的题散在题包里，能代表它的只有维度本身。
     */
    private List<KnowledgeRecommendVO.ScaleContext> buildContext(List<ScoreResult> results) {
        // 同一维度可能被两级各算一次；AssessmentService 已按"高一级覆盖低一级"写进
        // dimensionScores，这里只需保证同一维度只出现一次，取第一次（即最终值）。
        Map<String, Integer> merged = new LinkedHashMap<>();
        for (ScoreResult r : results) {
            if (r.dimensionScores() == null) {
                continue;
            }
            r.dimensionScores().forEach(merged::putIfAbsent);
        }

        List<KnowledgeRecommendVO.ScaleContext> list = new ArrayList<>(merged.size());
        merged.forEach((dimension, percent) -> {
            int pct = clampPercent(percent, 100);
            int[] threshold = DIMENSION_THRESHOLD.getOrDefault(dimension, new int[]{55, 70});
            int trouble = troublePercent(dimension, pct);
            list.add(KnowledgeRecommendVO.ScaleContext.of(
                    dimension, dimension, pct, 100, pct,
                    trouble >= threshold[0], trouble >= threshold[1]));
        });
        // 按困扰程度降序：主方向取第一个，界面上"依据"一栏也是这个顺序
        list.sort(Comparator.comparingInt((KnowledgeRecommendVO.ScaleContext c) ->
                troublePercent(c.getScaleCode(), c.getPercent())).reversed()
                .thenComparing(KnowledgeRecommendVO.ScaleContext::getScaleCode));
        return list;
    }

    /**
     * 把"得分百分比"翻译成"困扰程度百分比"。
     *
     * <p>负向维度（抑郁、焦虑……）分越高越困扰，困扰度就是得分本身；
     * 正向维度（自我效能感、乐观性……）分越高反而越好，困扰度是 {@code 100 - 得分}。
     * 单独抽出来是因为它被三处用到（界值判断、排序、推荐理由），
     * 散开写迟早会有一处忘了翻。
     */
    private static int troublePercent(String dimension, int percent) {
        return POSITIVE_DIMENSIONS.contains(dimension) ? 100 - percent : percent;
    }

    private static int clampPercent(int raw, int max) {
        if (max <= 0) {
            return 0;
        }
        return Math.max(0, Math.min(100, (int) Math.round((double) raw / max * 100)));
    }

    /**
     * 维度聚合后的结果。
     *
     * @param measured 本次是否有量表覆盖到这个维度。
     *                 ⚠️ 这个字段存在的唯一理由是：**不能拿 percent == 0 当"没测过"**。
     *                 没测过与测得低都会得到接近 0 的百分位，但前者应当被排除出推荐，
     *                 后者只是说明这个方向不需要补内容。把两者混起来会推出
     *                 "报告上没有的维度"的内容（见 pickScoreTopics 的注释）。
     */
    private record DimensionScore(String dimension, int percent, boolean elevated, boolean high,
                                 boolean measured) {
    }

    /**
     * 多个量表可能指向同一个维度（PHQ-9 与 SDS 都是"抑郁"）。
     *
     * <p>取该维度下的**最高**归一化分，而不是平均：两个量表测的是同一件事的
     * 不同侧面，其中一张明显偏高就足以说明"这个方向值得看"。取平均会把
     * "PHQ-9 正常但 SDS 到了中度"这种不一致抹平，而那恰恰是最需要解释的情况。
     */
    private Map<String, DimensionScore> foldByDimension(List<KnowledgeRecommendVO.ScaleContext> context) {
        Map<String, DimensionScore> map = new LinkedHashMap<>();
        for (KnowledgeRecommendVO.ScaleContext c : context) {
            String dimension = dimensionOfScale(c.getScaleCode());
            if (dimension == null) {
                continue;
            }
            DimensionScore current = map.get(dimension);
            // measured 恒为 true：能进到这个循环就说明该维度有一套量表结果
            if (current == null || c.getPercent() > current.percent()) {
                map.put(dimension, new DimensionScore(dimension, c.getPercent(),
                        c.isElevated(), c.isHigh(), true));
            }
            else if (c.isElevated() && !current.elevated()) {
                // 分低但达到了阈值的情况：保住 elevated 标记，避免"有信号但被忽略"
                map.put(dimension, new DimensionScore(dimension, current.percent(), true,
                        current.high(), true));
            }
        }
        return map;
    }

    private static String dimensionOfScale(String paperCode) {
        // 新体系里 ScaleContext 的 scaleCode 就是维度名，原样返回。
        // 保留这个方法名是为了让调用点读起来仍是"从一个分数快照拿到维度"。
        return paperCode;
    }

    // ══════════════════════════ 第一组：按年级 ══════════════════════════

    /**
     * 从该年级的成因清单里挑 3 条，并保证"不都是一个方向"。
     *
     * <p>两个规则：
     * <ol>
     *   <li>{@code GRADE_CAUSE} 里 grade_level 必须**精确等于**学生年级 ——
     *       这是这一组存在的意义。大二的学生看不到大一的条目。</li>
     *   <li>{@code GENERAL}（跨年级通用压力源）也参与竞争，但要 severity_level
     *       达到本次会话的水平。它们的作用是补位：大二那一组里没有"家庭期待"
     *       这一条，而通用库里有，且这次评分够高。</li>
     * </ol>
     *
     * <p>挑法刻意不是"Top3 按分数"：那样三条可能全是学业向（大三的学生
     * 学业相关条目有四五条），学生会觉得"这个系统只会说学习"。
     * 所以先取主方向的两条，再用剩下的一条覆盖另一个方向。
     *
     * <p>第三轮补齐最多只补到 {@code GRADE_TOPICS-1} 条：最后一个位置留给
     * 第二组"按评分差异"的内容。年级清单一旦占满三个名额，与主方向重叠的
     * 维度就全被挡住，第二组经常无内容可补（见 {@link #pickScoreTopics}）。
     */
    private List<KnowledgeRecommendVO.TopicVO> pickGradeTopics(List<KnowledgeTopic> all,
                                                               String gradeLabel,
                                                               String primaryDimension,
                                                               boolean crisisHit) {
        if (gradeLabel == null) {
            return List.of();
        }

        // 本次会话的严重度门槛：有危机或高危 → HIGH 级通用条目也可以出现
        boolean allowHigh = crisisHit;
        List<KnowledgeTopic> candidates = new ArrayList<>();
        for (KnowledgeTopic t : all) {
            if (KIND_GRADE_CAUSE.equals(t.getKind())) {
                if (gradeLabel.equals(t.getGradeLevel())) {
                    candidates.add(t);
                }
            }
            else if (KIND_GENERAL.equals(t.getKind())) {
                if (GRADE_ALL.equals(t.getGradeLevel()) && generalAllowed(t, allowHigh)) {
                    candidates.add(t);
                }
            }
        }
        if (candidates.isEmpty()) {
            return List.of();
        }

        // 主方向优先，然后按 priority（越小越靠前）
        candidates.sort(Comparator
                .comparingInt((KnowledgeTopic t) -> t.getDimension() != null
                        && t.getDimension().equals(primaryDimension) ? 0 : 1)
                .thenComparingInt(t -> t.getPriority() == null ? 100 : t.getPriority())
                .thenComparingInt(t -> t.getId() == null ? 0 : t.getId()));

        List<KnowledgeTopic> picked = new ArrayList<>(GRADE_TOPICS);
        Set<String> usedDimensions = new LinkedHashSet<>();
        // 第一轮：主方向取 2 条（让主方向的内容有分量）
        for (KnowledgeTopic t : candidates) {
            if (picked.size() >= 2) {
                break;
            }
            if (t.getDimension() != null && t.getDimension().equals(primaryDimension)) {
                picked.add(t);
                usedDimensions.add(t.getDimension());
            }
        }
        // 第二轮：用剩下的名额覆盖另一个方向
        for (KnowledgeTopic t : candidates) {
            if (picked.size() >= GRADE_TOPICS) {
                break;
            }
            if (picked.contains(t)) {
                continue;
            }
            String dim = t.getDimension();
            if (dim != null && usedDimensions.contains(dim)) {
                continue;
            }
            picked.add(t);
            if (dim != null) {
                usedDimensions.add(dim);
            }
        }
        // 第三轮：候选不够覆盖多方向时，按顺序补齐。
        //
        // 补齐的名额刻意停在 GRADE_TOPICS-1（也就是最多 2 条）：剩下的一个位置
        // 留给第二组"按评分差异"的内容。否则年级清单吃掉 3 条之后，与主方向重叠
        // 的那一维全被占住，第二组就经常空空如也 —— 而报告页写了"根据这次评分，
        // 也建议看看"，一栏空白比少一条年级内容更让人困惑。
        int fillLimit = Math.max(GRADE_TOPICS - 1, picked.size());
        for (KnowledgeTopic t : candidates) {
            if (picked.size() >= fillLimit) {
                break;
            }
            if (!picked.contains(t)) {
                picked.add(t);
            }
        }

        List<KnowledgeRecommendVO.TopicVO> out = new ArrayList<>(picked.size());
        for (KnowledgeTopic t : picked) {
            out.add(KnowledgeRecommendVO.TopicVO.of(t, gradeReason(t, gradeLabel, primaryDimension)));
        }
        return out;
    }

    /** 通用条目是否够格出现在本次报告里 */
    private static boolean generalAllowed(KnowledgeTopic topic, boolean allowHigh) {
        String severity = topic.getSeverityLevel();
        if (severity == null || severity.isBlank()) {
            return true;   // 没标严重度的通用条目按"随时可看"处理
        }
        return allowHigh || "ELEVATED".equals(severity);
    }

    private static String gradeReason(KnowledgeTopic topic, String gradeLabel, String primaryDimension) {
        if (KIND_GENERAL.equals(topic.getKind())) {
            return "这条不属于某一个年级，但在" + gradeLabel + "阶段很常见，和你这次的评分方向也吻合";
        }
        String dimension = topic.getDimension();
        if (dimension != null && dimension.equals(primaryDimension)) {
            return "这是" + gradeLabel + "阶段最常见的一类困扰，也是你本次评分相对偏高的一维";
        }
        if (dimension != null) {
            return "这是" + gradeLabel + "阶段的高频困扰之一（" + dimension + "方向）";
        }
        return "这是" + gradeLabel + "阶段的高频困扰之一";
    }

    // ══════════════════════════ 第二组：按评分差异 ══════════════════════════

    /**
     * 挑出"评分偏向、但第一组还没覆盖"的维度，每个维度取 1 条。
     *
     * <p>四条筛选：
     * <ol>
     *   <li>该维度**本次真的被测量过** —— 见下面的 {@code measuredDimensions}。</li>
     *   <li>归一化分达到 {@link #SCORE_DIMENSION_FLOOR}，或者该维度已判定为
     *       需要关注（达到量表阈值）。</li>
     *   <li>该维度没有在第一组出现过 —— 否则同一个话题会连着推荐两遍。</li>
     *   <li>不在排除集里（危机命中时排除"危机"维度）。</li>
     * </ol>
     *
     * <p>每个维度只取 1 条，且最多覆盖 {@link #SCORE_DIMENSIONS} 个维度：
     * 这一组是"补一个方向"，不是再造一份清单。条数多了反而会稀释掉重点。
     */
    private List<KnowledgeRecommendVO.TopicVO> pickScoreTopics(List<KnowledgeTopic> all,
                                                               Map<String, DimensionScore> dimensions,
                                                               List<KnowledgeRecommendVO.TopicVO> gradeTopics,
                                                               Set<String> excluded) {
        if (dimensions.isEmpty()) {
            return List.of();
        }

        Set<String> gradeDimensions = new HashSet<>();
        for (KnowledgeRecommendVO.TopicVO t : gradeTopics) {
            if (t.getDimension() != null) {
                gradeDimensions.add(topicDimensionOf(t.getDimension()));
            }
        }

        /*
         * 维度名与知识库词表不是一套（见 DIMENSION_TO_TOPIC），比较前先翻译。
         * 翻译放在这里而不是给 DimensionScore 改名：DimensionScore.dimension()
         * 还要出现在推荐理由文案里，那时候要说的是学生看得懂的"孤独感"，
         * 而不是"人际"。
         *
         * 注意：TopicVO.dimension 已经是**知识库词表**（"人际"），不能再翻译一次 ——
         * 老代码把"人际"又喂给 topicDimensionOf，查不到就原样返回，看起来没问题；
         * 但只要哪天给某个知识库词配了同义映射，就会在这里被悄悄改成另一个方向。
         */
        String excludedTopicDim = excluded.isEmpty() ? null : DIM_CRISIS;

        List<DimensionScore> ranked = new ArrayList<>(dimensions.values());
        // 先用知识库词表过滤掉"第一组已经覆盖过"以及"被排除"的方向，
        // 再按困扰程度排序 —— 同一个知识库里可能有 3 个维度映射到"人际"，
        // 只补其中困扰最重的一个即可，否则两条推荐会读起来是同一件事。
        //
        // ⚠️ 第一组"占掉"的方向只按预算算：知识库方向是粗粒度的（自卑、孤独感、
        // 情绪稳定性、正念全都映射到"人际"），年级清单只要出现一条"人际"，
        // 这些维度就再也没机会进第二组 —— 实测中第二组因此经常为空。
        // 折中办法是让第一组最多"花掉"它覆盖方向数的一半，给第二组留出位置；
        // 完全不重叠做不到（两组都推荐"人际"反而重复）。
        Set<String> usedTopicDims = new HashSet<>();
        int budget = Math.max(1, gradeDimensions.size() - 1);
        for (String dim : gradeDimensions) {
            if (usedTopicDims.size() >= budget) {
                break;
            }
            usedTopicDims.add(dim);
        }
        Set<String> seenTopicDims = new HashSet<>();
        /*
         * ⚠️ 必须按"本次测过的维度"过滤掉那些**没有量表覆盖**的方向。
         *
         * 这一条是线上试出来的：某次会话只做了 PHQ-9/GAD-7/SDS/SAS（没有就业相关
         * 条目），就业维度因为没参与计算，percent 是 0，于是
         * `percent < SCORE_DIMENSION_FLOOR && !elevated()` 对它**恒为真** ——
         * 0 < 45 且 false —— 筛选条件反而拦不住它，系统给这个学生的报告里推了一条
         * "求职焦虑"的内容，而报告上根本没有就业维度的分数。
         *
         * 根因是把"分数低"和"没有这项数据"混成了同一个 0。两者必须分开：
         * 前者说明这个方向不用补内容，后者说明这个方向的结论无从谈起。
         * 注意 DimensionScore 自身的 elevated 标记也要一起过滤 ——
         * 它同样由百分位推导，对未测量的维度没有意义。
         */
        ranked.removeIf(d -> !d.measured());
        ranked.removeIf(d -> excludedTopicDim != null && excludedTopicDim.equals(topicDimensionOf(d.dimension())));
        ranked.removeIf(d -> usedTopicDims.contains(topicDimensionOf(d.dimension())));
        // 门槛比较的是"困扰度"：正向维度 92% 是好事，不能拿 92 去比 45 的门槛
        ranked.removeIf(d -> troublePercent(d.dimension(), d.percent()) < SCORE_DIMENSION_FLOOR && !d.elevated());
        ranked.sort(Comparator.comparingInt((DimensionScore d) -> troublePercent(d.dimension(), d.percent()))
                .reversed()
                .thenComparing(DimensionScore::dimension));

        List<KnowledgeRecommendVO.TopicVO> out = new ArrayList<>(SCORE_TOPICS);
        for (DimensionScore dimension : ranked) {
            if (out.size() >= SCORE_TOPICS) {
                break;
            }
            String topicDim = topicDimensionOf(dimension.dimension());
            if (!seenTopicDims.add(topicDim)) {
                // 同一条知识库方向上已经有更重的维度占位了，跳过
                continue;
            }
            // 同一维度只取 1 条：优先认知误区（它回答"我为什么会这样想"），
            // 没有误区内容时退回该维度的通用条目
            KnowledgeTopic chosen = firstOf(all, KIND_FALLACY, topicDim);
            if (chosen == null) {
                chosen = firstOf(all, KIND_GENERAL, topicDim);
            }
            if (chosen == null) {
                continue;
            }
            out.add(KnowledgeRecommendVO.TopicVO.of(chosen,
                    dimensionReason(dimension, out.isEmpty())));
        }
        return out;
    }

    /**
     * 同一维度下按 priority 取第一条。
     *
     * <p>{@code all} 已经按 priority / id 排过序，所以这里直接线性取首个命中，
     * 不重新排序 —— 重排会因为"哪个字段优先"再产生一处口径，而它与 SQL 的
     * ORDER BY 迟早会不一致。
     */
    private static KnowledgeTopic firstOf(List<KnowledgeTopic> all, String kind, String dimension) {
        if (dimension == null) {
            return null;
        }
        for (KnowledgeTopic t : all) {
            if (kind.equals(t.getKind()) && dimension.equals(t.getDimension())) {
                return t;
            }
        }
        return null;
    }

    /** 13 维测评维度名 → 知识库 dimension 列的词表项；查不到时返回自身 */
    private static String topicDimensionOf(String dimension) {
        return dimension == null ? null : DIMENSION_TO_TOPIC.getOrDefault(dimension, dimension);
    }

    /**
     * 推荐理由。
     *
     * <p>⚠️ 所有措辞都基于**困扰度**，不能基于原始分：正向维度（自我效能感、乐观性、
     * 正念、适应）分越高越健康，对着 92% 的自我效能感写"分数明显偏高"，读起来等于
     * 在说"你的优点很突出，所以给你讲讲背后的思维误区"。
     */
    private static String dimensionReason(DimensionScore dimension, boolean isPrimary) {
        int trouble = troublePercent(dimension.dimension(), dimension.percent());
        String level = dimension.high() ? "明显偏高"
                : (dimension.elevated() ? "已达到需要关注的水平" : "在你这次的各项分数里相对最高");
        String prefix = isPrimary ? "本次评分里，" : "";
        String clause;
        if (POSITIVE_DIMENSIONS.contains(dimension.dimension())) {
            // 正向维度：真正突出的是"不够高"的那一半，措辞要顺着这个方向说
            if (trouble >= 60) {
                clause = "偏低（实际得分只相当于满分的 " + dimension.percent() + "%）";
            }
            else if (trouble >= 40) {
                clause = "还不算稳（实际得分相当于满分的 " + dimension.percent() + "%）";
            }
            else {
                clause = "在你这次的各项分数里相对靠后（实际得分相当于满分的 "
                        + dimension.percent() + "%）";
            }
        }
        else {
            clause = level + "（相当于满分的 " + dimension.percent() + "%）";
        }
        return prefix + dimension.dimension() + "维度的分数" + clause
                + "，这一类思维方式和它关系最直接";
    }

    // ══════════════════════════ 说明文案 ══════════════════════════

    /**
     * 一句话解释这批推荐是怎么来的。
     *
     * <p>刻意把"读了哪几个分数"写出来：推荐系统最容易被质疑的就是"你凭什么推这个"，
     * 把依据放在界面上，比在答辩时口头解释有用得多。
     */
    private static String buildBasis(String gradeLabel, Map<String, DimensionScore> dimensions,
                                     String primaryDimension,
                                     List<KnowledgeRecommendVO.ScaleContext> context) {
        if (context.isEmpty()) {
            String tail = gradeLabel == null
                    ? "你还没有可用的量表结果，先在测评中心完成一次筛查，这里会给出针对性的内容。"
                    : "以下内容按" + gradeLabel + "阶段的常见困扰整理，完成筛查后会再按你的评分补充。";
            return tail;
        }

        String scales = context.stream()
                // scaleName 现在就是维度名（"抑郁"），不再是"PHQ-9 抑郁筛查"这种
                // "代号 名称"格式 —— 旧的 split(" ")[0] 会把名字整个砍掉
                .map(c -> c.getScaleName() + " " + c.getPercent() + "%（相当于 "
                        + c.getRawScore() + " 分，满分 " + c.getMaxScore() + "）")
                .reduce((a, b) -> a + "、" + b)
                .orElse("");

        StringBuilder sb = new StringBuilder();
        if (gradeLabel != null) {
            sb.append("下面两组内容来自同一个逻辑：一组按你所在的").append(gradeLabel)
                    .append("阶段筛选，另一组按你这次的实际分数补足。");
        }
        else {
            sb.append("下面这组内容按你这次的实际分数筛选。");
        }
        sb.append("本次参与匹配的维度：").append(scales).append("。");
        if (primaryDimension != null) {
            sb.append("综合来看，").append(primaryDimension)
                    .append("这一维相对最突出，因此年级清单的排序也向它倾斜。");
        }
        sb.append("内容只做科普，不构成诊断；如果读完仍然持续难受，请联系学校心理健康教育中心。");
        return sb.toString();
    }
}
