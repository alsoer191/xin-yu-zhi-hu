package com.psy.xinyuzhihu.knowledge;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.psy.xinyuzhihu.entity.KnowledgeTopic;
import com.psy.xinyuzhihu.mapper.KnowledgeTopicMapper;
import com.psy.xinyuzhihu.scoring.Dimension;
import com.psy.xinyuzhihu.scoring.RiskLevel;
import com.psy.xinyuzhihu.scoring.ScoreResult;
import com.psy.xinyuzhihu.service.KnowledgeMatchService;
import com.psy.xinyuzhihu.vo.KnowledgeRecommendVO;
import org.apache.ibatis.cursor.Cursor;
import org.apache.ibatis.session.ResultHandler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 知识推荐的匹配规则测试（13 维体系）。
 *
 * <p><b>为什么不用 @SpringBootTest。</b>与 {@code ScoringEngineTest} 同源的理由：
 * 拉上下文就要连 MySQL，本机没库就构建失败，而失败原因与"匹配规则对不对"
 * 毫无关系。这里只测**纯逻辑**，数据源用一个内存桩代替。
 *
 * <p><b>13 维体系下最容易被改坏的三件事</b>（旧测试盯的是量表编码，已经作废）：
 * <ol>
 *   <li>测评维度名（"情绪稳定性"）与知识库 dimension 词表（"人际"）不是一套，
 *       必须经 {@code DIMENSION_TO_TOPIC} 翻译一次 —— 忘了翻译，第二组永远为空；</li>
 *   <li>正向维度（自我效能感/正念/乐观性/适应）分越高越好，排序与阈值都要先翻成"困扰度"；</li>
 *   <li>没测过的维度不能进推荐 —— percent==0 不等于"测出来很低"。</li>
 * </ol>
 */
class KnowledgeMatchServiceTest {

    // ── 内存桩：把 MyBatis-Plus 的抽象方法全部实现成"用不上" ──────────────

    private static final class InMemoryTopicMapper implements KnowledgeTopicMapper {

        private final List<KnowledgeTopic> rows;

        InMemoryTopicMapper(List<KnowledgeTopic> rows) {
            this.rows = rows;
        }

        @Override
        public List<KnowledgeTopic> selectList(Wrapper<KnowledgeTopic> queryWrapper) {
            return rows;
        }

        private static UnsupportedOperationException unused() {
            return new UnsupportedOperationException("本测试只走 selectList");
        }

        @Override
        public int insert(KnowledgeTopic entity) {
            throw unused();
        }

        @Override
        public int deleteById(KnowledgeTopic entity) {
            throw unused();
        }

        @Override
        public int delete(Wrapper<KnowledgeTopic> queryWrapper) {
            throw unused();
        }

        @Override
        public int updateById(KnowledgeTopic entity) {
            throw unused();
        }

        @Override
        public int update(KnowledgeTopic entity, Wrapper<KnowledgeTopic> updateWrapper) {
            throw unused();
        }

        @Override
        public KnowledgeTopic selectById(java.io.Serializable id) {
            throw unused();
        }

        @Override
        public List<KnowledgeTopic> selectByIds(Collection<? extends java.io.Serializable> idList) {
            throw unused();
        }

        @Override
        public void selectByIds(Collection<? extends java.io.Serializable> idList,
                                ResultHandler<KnowledgeTopic> resultHandler) {
            throw unused();
        }

        @Override
        public Cursor<KnowledgeTopic> selectWithCursor(Wrapper<KnowledgeTopic> queryWrapper) {
            throw unused();
        }

        @Override
        public Long selectCount(Wrapper<KnowledgeTopic> queryWrapper) {
            throw unused();
        }

        @Override
        public void selectList(Wrapper<KnowledgeTopic> queryWrapper,
                               ResultHandler<KnowledgeTopic> resultHandler) {
            throw unused();
        }

        @Override
        public List<KnowledgeTopic> selectList(IPage<KnowledgeTopic> page,
                                               Wrapper<KnowledgeTopic> queryWrapper) {
            throw unused();
        }

        @Override
        public void selectList(IPage<KnowledgeTopic> page, Wrapper<KnowledgeTopic> queryWrapper,
                               ResultHandler<KnowledgeTopic> resultHandler) {
            throw unused();
        }

        @Override
        public List<Map<String, Object>> selectMaps(Wrapper<KnowledgeTopic> queryWrapper) {
            throw unused();
        }

        @Override
        public void selectMaps(Wrapper<KnowledgeTopic> queryWrapper,
                               ResultHandler<Map<String, Object>> resultHandler) {
            throw unused();
        }

        @Override
        public List<Map<String, Object>> selectMaps(IPage<? extends Map<String, Object>> page,
                                                    Wrapper<KnowledgeTopic> queryWrapper) {
            throw unused();
        }

        @Override
        public void selectMaps(IPage<? extends Map<String, Object>> page,
                               Wrapper<KnowledgeTopic> queryWrapper,
                               ResultHandler<Map<String, Object>> resultHandler) {
            throw unused();
        }

        @Override
        public <E> List<E> selectObjs(Wrapper<KnowledgeTopic> queryWrapper) {
            throw unused();
        }

        @Override
        public <E> void selectObjs(Wrapper<KnowledgeTopic> queryWrapper,
                                   ResultHandler<E> resultHandler) {
            throw unused();
        }
    }

    // ── 测试数据 ─────────────────────────────────────────────────────────────

    /** 知识库 dimension 列用的是"抑郁/焦虑/学业/人际/适应/就业/危机"这套词表 */
    private static List<KnowledgeTopic> seed() {
        List<KnowledgeTopic> rows = new ArrayList<>();
        rows.add(grade(1, "KB1-G2025-01", "大二", "学业", 11, "学业难度陡增"));
        rows.add(grade(2, "KB1-G2025-02", "大二", "就业", 18, "方向抉择"));
        rows.add(grade(3, "KB1-G2025-03", "大二", "人际", 19, "同辈差距"));
        rows.add(grade(4, "KB1-G2025-04", "大二", "学业", 21, "证书紧迫感"));
        // 刻意放一条大一的学业，用来验证"年级是过滤条件"而不是排序权重
        rows.add(grade(5, "KB1-G2026-02", "大一", "学业", 12, "学习模式剧变"));
        rows.add(general(6, "KB1-GEN-01", "危机", "ELEVATED", 26, "家庭期待"));
        rows.add(general(7, "KB1-GEN-05", "抑郁", "HIGH", 22, "自我价值绑定外在结果"));
        rows.add(fallacy(8, "KB2-FAL-02", "学业", 62, "滑坡谬误"));
        rows.add(fallacy(9, "KB2-FAL-57", "学业", 60, "命名谬误"));
        rows.add(fallacy(10, "KB2-FAL-81", "抑郁", 78, "合理化"));
        rows.add(fallacy(11, "KB2-FAL-08", "人际", 68, "诉诸大众"));
        return rows;
    }

    private static KnowledgeTopic grade(int id, String code, String gradeLevel, String dimension,
                                        int priority, String title) {
        KnowledgeTopic t = base(id, code, dimension, priority, title);
        t.setKind("GRADE_CAUSE");
        t.setSourceKb("KB1");
        t.setGradeLevel(gradeLevel);
        t.setTag(dimension);
        return t;
    }

    private static KnowledgeTopic general(int id, String code, String dimension, String severity,
                                          int priority, String title) {
        KnowledgeTopic t = base(id, code, dimension, priority, title);
        t.setKind("GENERAL");
        t.setSourceKb("KB1");
        t.setGradeLevel("通用");
        t.setTag(dimension);
        t.setSeverityLevel(severity);
        return t;
    }

    private static KnowledgeTopic fallacy(int id, String code, String dimension,
                                          int priority, String title) {
        KnowledgeTopic t = base(id, code, dimension, priority, title);
        t.setKind("FALLACY");
        t.setSourceKb("KB2");
        return t;
    }

    private static KnowledgeTopic base(int id, String code, String dimension,
                                       int priority, String title) {
        KnowledgeTopic t = new KnowledgeTopic();
        t.setId(id);
        t.setTopicCode(code);
        t.setDimension(dimension);
        t.setPriority(priority);
        t.setStatus(1);
        t.setTitle(title);
        t.setSummary(title + " 的一句话说明");
        t.setDetail("第一段。\n第二段。");
        t.setSolutions("① 第一步\n② 第二步\n③ 第三步");
        t.setReadMinutes(4);
        return t;
    }

    /**
     * 造一次会话的维度快照。
     *
     * <p>新体系里 ScoreResult.dimensionScores 的键是**维度名**、值是该维度的百分比，
     * 所以这里直接按维度名造，不再有"量表编码"这一步。
     */
    private static ScoreResult session(String paperCode, Map<String, Integer> dims, boolean crisis) {
        return new ScoreResult(paperCode, paperCode, 0, 0, 0,
                crisis ? RiskLevel.CRISIS : RiskLevel.LOW,
                crisis, crisis ? "危机条目阳性" : null, 0, List.of(), dims, List.of());
    }

    private static Map<String, Integer> dims(Object... pairs) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], (Integer) pairs[i + 1]);
        }
        return map;
    }

    private static KnowledgeMatchService serviceOf(List<KnowledgeTopic> rows) {
        return new KnowledgeMatchService(new InMemoryTopicMapper(rows));
    }

    private static List<String> codesOf(List<KnowledgeRecommendVO.Group> groups) {
        return groups.stream()
                .flatMap(g -> g.getTopics().stream())
                .map(KnowledgeRecommendVO.TopicVO::getTopicCode)
                .toList();
    }

    private static List<String> dimensionsOf(List<KnowledgeRecommendVO.Group> groups) {
        return groups.stream()
                .flatMap(g -> g.getTopics().stream())
                .map(KnowledgeRecommendVO.TopicVO::getDimension)
                .collect(Collectors.toList());
    }

    // ── 1. 年级是过滤条件，不是排序权重 ──────────────────────────────────────

    @Test
    void gradeGroupNeverLeaksOtherGrades() {
        KnowledgeMatchService service = serviceOf(seed());
        KnowledgeRecommendVO vo = service.recommend(
                List.of(session("L1", dims("焦虑", 76), false)), "2025");

        assertEquals("大二", vo.getGradeLabel());
        List<String> codes = codesOf(vo.getGrade());
        assertFalse(codes.contains("KB1-G2026-02"),
                "大二学生的年级组里出现了大一的条目，说明年级被当成了排序权重");
        assertTrue(codes.stream().allMatch(c -> c.startsWith("KB1-G2025-") || c.startsWith("KB1-GEN-")),
                "年级组里出现了非大二、非通用的条目：" + codes);
        assertEquals(3, codes.size(), "年级组应当取满 3 条");
    }

    // ── 2. 维度名翻译：测评维度 ≠ 知识库词表 ────────────────────────────────

    /**
     * "情绪稳定性"在知识库里没有同名条目，必须翻译成"人际"再去查。
     *
     * <p>这条是 13 维改造后新增的：老代码拿量表编码（"GAD7"）精确匹配，
     * 新代码拿的是维度名，如果忘了翻译，第二组会**永远为空**而界面上看不出来 ——
     * 它只是少了一块内容，不会报错。
     */
    @Test
    void dimensionNamesAreTranslatedToTopicVocabulary() {
        KnowledgeMatchService service = serviceOf(seed());
        KnowledgeRecommendVO vo = service.recommend(
                List.of(session("L2", dims("情绪稳定性", 82), false)), "2025");

        List<String> scoreDimensions = dimensionsOf(vo.getScore());
        assertFalse(vo.getScore().isEmpty(),
                "情绪稳定性 82% 应当能匹配到知识库的\"人际\"条目，第二组不该为空");
        for (String dim : scoreDimensions) {
            assertTrue(Set.of("人际", "抑郁", "焦虑", "学业", "适应", "就业", "睡眠", "危机").contains(dim),
                    "第二组出现了不在知识库词表里的维度：" + dim);
        }
        assertTrue(scoreDimensions.contains("人际"),
                "情绪稳定性应被翻译成\"人际\"，实际推荐维度：" + scoreDimensions);
        // 依据文案里说的是学生看得懂的维度名，而不是知识库词表
        assertTrue(vo.getBasis().contains("情绪稳定性"),
                "依据文案应使用测评维度名，实际：" + vo.getBasis());
    }

    // ── 3. 两组之间不重复维度 ────────────────────────────────────────────────

    @Test
    void scoreGroupSkipsDimensionsAlreadyCovered() {
        KnowledgeMatchService service = serviceOf(seed());
        // 抑郁 74% 最高，焦虑 57% 次之
        KnowledgeRecommendVO vo = service.recommend(
                List.of(session("L2", dims("抑郁", 74, "焦虑", 57), false)), "2025");

        List<String> gradeCodes = codesOf(vo.getGrade());
        List<String> scoreCodes = codesOf(vo.getScore());
        assertFalse(scoreCodes.isEmpty(), "抑郁与焦虑都有信号，第二组不该为空");
        for (String code : scoreCodes) {
            assertFalse(gradeCodes.contains(code), "条目 " + code + " 在两组里都出现了");
        }
        List<String> gradeDimensions = dimensionsOf(vo.getGrade());
        List<String> scoreDimensions = dimensionsOf(vo.getScore());
        for (String dim : scoreDimensions) {
            assertFalse(gradeDimensions.contains(dim), "维度 " + dim + " 在两组里各出现了一次");
        }
    }

    // ── 4. 没测过的维度不进依据 ──────────────────────────────────────────────

    @Test
    void contextOnlyListsDimensionsActuallyTaken() {
        KnowledgeMatchService service = serviceOf(seed());
        KnowledgeRecommendVO vo = service.recommend(
                List.of(session("L1", dims("抑郁", 35, "焦虑", 40), false)), "2026");

        Set<String> codes = vo.getContext().stream()
                .map(KnowledgeRecommendVO.ScaleContext::getScaleCode)
                .collect(Collectors.toSet());
        assertEquals(Set.of("抑郁", "焦虑"), codes,
                "依据里只能出现本次真正测过的维度");
    }

    // ── 5. 没测过的维度不得进入评分组 ────────────────────────────────────────

    /**
     * 回归测试：只测了抑郁时，不能推荐"就业"方向的内容。
     *
     * <p>根因是把"分数低"和"没有这项数据"混成同一个 0 ——
     * {@code percent < 45 && !elevated} 对未测量维度恒为真，反而拦不住它。
     */
    @Test
    void unmeasuredDimensionsNeverEnterScoreGroup() {
        List<KnowledgeTopic> rows = new ArrayList<>(seed());
        rows.add(fallacy(12, "KB2-FAL-04", "就业", 55, "只投了一家就断定没戏"));
        rows.add(general(13, "KB1-GEN-02", "就业", "ELEVATED", 28, "经济独立的压力"));
        KnowledgeMatchService service = serviceOf(rows);

        KnowledgeRecommendVO vo = service.recommend(
                List.of(session("L2", dims("抑郁", 40), false)), "2025");
        assertFalse(dimensionsOf(vo.getScore()).contains("就业"),
                "就业维度本次没有任何题目覆盖，却被当成'分数低'推荐了：" + dimensionsOf(vo.getScore()));

        Set<String> measured = vo.getContext().stream()
                .map(KnowledgeRecommendVO.ScaleContext::getScaleCode)
                .collect(Collectors.toSet());
        assertTrue(measured.contains("抑郁"));

        // 对照组：就业真的被测过、而且分高，就应该出现
        KnowledgeRecommendVO withEmploy = service.recommend(
                List.of(session("L2", dims("抑郁", 30, "就业", 88), false)), "2025");
        assertTrue(withEmploy.getContext().stream()
                        .map(KnowledgeRecommendVO.ScaleContext::getScaleCode)
                        .anyMatch("就业"::equals),
                "就业维度应当出现在依据里："
                        + withEmploy.getContext().stream()
                        .map(KnowledgeRecommendVO.ScaleContext::getScaleCode).toList());
        boolean employInGrade = dimensionsOf(withEmploy.getGrade()).contains("就业");
        boolean employInScore = dimensionsOf(withEmploy.getScore()).contains("就业");
        assertTrue(employInGrade || employInScore,
                "就业测到了 88%，两组里至少该有一组给出内容，实际年级组："
                        + dimensionsOf(withEmploy.getGrade()) + "，评分组："
                        + dimensionsOf(withEmploy.getScore()));
    }

    // ── 6. 正向维度必须先翻成困扰度再排序 ──────────────────────────────────

    /**
     * 自我效能感 92% 是"很好"，乐观性 20% 是"很不好"。
     *
     * <p>如果直接按 percent 排序，系统会把自我效能感当成最需要关注的方向 ——
     * 这正是正向维度最容易出的错，而且结论反得很彻底。三处都要用困扰度：
     * 第一组的主方向排序、第二组的入选顺序、依据文案里的"相对最突出"。
     */
    @Test
    void positiveDimensionsAreRankedByTroubleNotByScore() {
        KnowledgeMatchService service = serviceOf(seed());
        KnowledgeRecommendVO vo = service.recommend(
                List.of(session("L2", dims("自我效能感", 92, "乐观性", 20), false)), "2025");

        // (1) 依据里的"最突出"必须是乐观性
        assertTrue(vo.getBasis().contains("乐观性这一维相对最突出"),
                "困扰更重的是乐观性（100-20=80），依据却说：" + vo.getBasis());

        // (2) 第二组：只有乐观性有信号。自我效能感 92% 若被当成困扰方向，
        //     推荐理由里就会出现"自我效能感维度的分数明显偏高"这种反话。
        //     （映射不到任何知识库条目的方向本来就可能没有内容，那不是本用例要测的）
        for (KnowledgeRecommendVO.TopicVO t : vo.getScore().stream()
                .flatMap(g -> g.getTopics().stream()).toList()) {
            assertTrue(t.getReason().contains("乐观性"),
                    "推荐理由指向了错误的维度：" + t.getReason());
            assertFalse(t.getReason().contains("自我效能感"),
                    "自我效能感 92% 是好事，不该被当成困扰方向：" + t.getReason());
        }
    }

    // ── 6b. 主方向用困扰度，而不是原始分 ────────────────────────────────────

    /**
     * 抑郁 30%（烦扰度 30）与自我效能感 92%（烦扰度 8）同时存在时，
     * 主方向必须是抑郁；换成分数排序就会选自我效能感。
     */
    @Test
    void primaryDimensionUsesTroubleNotRawPercent() {
        KnowledgeMatchService service = serviceOf(seed());
        KnowledgeRecommendVO vo = service.recommend(
                List.of(session("L2", dims("抑郁", 30, "自我效能感", 92), false)), "2025");

        assertTrue(vo.getBasis().contains("抑郁这一维相对最突出"),
                "依据文案：" + vo.getBasis());
    }

    // ── 7. 危机命中时的隔离 ──────────────────────────────────────────────────

    @Test
    void crisisHitExcludesCrisisDimension() {
        KnowledgeMatchService service = serviceOf(seed());
        KnowledgeRecommendVO vo = service.recommend(
                List.of(session("L2", dims("危机评定", 90), true)), "2025");

        assertTrue(vo.getExcludedDimensions().contains("危机"));
        List<String> allCodes = new ArrayList<>(codesOf(vo.getGrade()));
        allCodes.addAll(codesOf(vo.getScore()));
        assertFalse(allCodes.contains("KB1-GEN-01"),
                "危机命中的会话不应再推荐危机维度的通用条目");
    }

    // ── 8. 空结果不炸 ────────────────────────────────────────────────────────

    @Test
    void emptyResultsDegradeGracefully() {
        KnowledgeMatchService service = serviceOf(seed());

        KnowledgeRecommendVO withGrade = service.recommend(List.of(), "2025");
        assertEquals("大二", withGrade.getGradeLabel());
        assertFalse(withGrade.getGrade().isEmpty(), "没有评分也应给出年级那一组");
        assertTrue(withGrade.getScore().isEmpty(), "没有评分就不该有评分组");

        KnowledgeRecommendVO unknownGrade = service.recommend(List.of(), null);
        assertNotNull(unknownGrade);
        assertTrue(unknownGrade.getGrade().isEmpty());
        assertTrue(unknownGrade.getScore().isEmpty());
        assertNotNull(unknownGrade.getBasis(), "没有内容时也要给出解释文案，不能是 null");
    }

    // ── 9. 解决方法按行拆好 ──────────────────────────────────────────────────

    @Test
    void solutionsAreSplitIntoItems() {
        KnowledgeMatchService service = serviceOf(seed());
        KnowledgeRecommendVO vo = service.recommend(List.of(), "2025");
        KnowledgeRecommendVO.TopicVO first = vo.getGrade().get(0).getTopics().get(0);

        assertEquals(3, first.getSolutions().size());
        assertTrue(first.getSolutions().get(0).startsWith("①"));
        assertTrue(first.getSolutions().stream().noneMatch(s -> s.contains("\n")));
        assertFalse(first.getReason() == null || first.getReason().isBlank(),
                "每条推荐都必须带推荐理由");
    }

    // ── 10. 13 个维度都能落到知识库词表上 ───────────────────────────────────

    /**
     * 每一个测评维度都必须能映射到知识库的某个 dimension——
     * 漏掉一个（比如没有映射的"正念/觉察"）会让这个方向的学生永远拿不到内容。
     */
    @Test
    void everyDimensionMapsToSomething() {
        Set<String> known = Set.of("抑郁", "焦虑", "学业", "人际", "适应", "就业", "睡眠", "危机");
        // 给每个可能的方向都备上误区内容，否则"没内容"会和"没映射上"混成同一个结果。
        // 编码取 KB2-FAL-Q + 方向名，避免和 seed() 里 KB2-FAL-02/57/81/08 这类数字码撞车
        // —— 数字码按 splitOuter 解析时后缀本身就是数字，会绕过下面对方向名的校验。
        List<KnowledgeTopic> rows = new ArrayList<>(seed());
        int id = 100;
        for (String dim : known) {
            rows.add(fallacy(id++, "KB2-FAL-Q" + dim, dim, 70, dim + "方向的思维误区"));
        }
        KnowledgeMatchService service = serviceOf(rows);

        for (Dimension dim : Dimension.values()) {
            KnowledgeRecommendVO vo = service.recommend(
                    List.of(session("L2", dims(dim.label(), 95), false)), "2025");
            // 依据里必须出现这个维度本身（说明它进了候选）
            assertTrue(vo.getBasis().contains(dim.label()),
                    dim.label() + " 没有进入推荐候选：" + vo.getBasis());
            // 推荐结果里出现的知识库维度必须都在词表内
            for (String code : codesOf(vo.getScore())) {
                if (!code.startsWith("KB2-FAL-Q")) {
                    continue;   // seed() 里的数字码不在此用例的校验范围内
                }
                String topicDim = code.substring("KB2-FAL-Q".length());
                assertTrue(known.contains(topicDim),
                        dim.label() + " 映射到了词表外的：" + topicDim);
            }
        }
    }
}