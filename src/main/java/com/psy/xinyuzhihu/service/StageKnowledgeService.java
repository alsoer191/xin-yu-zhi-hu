package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.psy.xinyuzhihu.entity.KnowledgeTopic;
import com.psy.xinyuzhihu.mapper.KnowledgeTopicMapper;
import com.psy.xinyuzhihu.scoring.RadarItem;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.vo.StageKnowledgeVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 「各阶段你可能会遇到的事」智能体。
 *
 * <h3>为什么这不是"让模型挑内容"</h3>
 * 知识库只有 118 条，每条都带 {@code grade_level} 和 {@code dimension} 两个硬标签。
 * 如果让模型自由挑选，同一个人换个时间问就会拿到不同的三条，辅导员拿着截图也复核不了
 * "为什么给他看这个"。所以这里的职责切分是：
 * <ul>
 *   <li><b>选谁、怎么排</b> —— 确定性算法（本类 {@link #rank}）。
 *       同一个人、同一份成绩，任何时候算出来都是同一批、同一顺序。</li>
 *   <li><b>开头那句话</b> —— 模型把已经排好的事实翻译成人话。
 *       模型挂了就走模板句，内容完全不受影响。</li>
 * </ul>
 * 这与"适配方案智能体"的取舍一致：规则划边界，模型负责表达。
 *
 * <h3>与 KnowledgeMatchService 的区别</h3>
 * 老的那个是"年级一组 + 评分一组"两摊并列，学生要自己理解两组的关系；
 * 这里合成一个排序：<b>年级是硬约束（只出本年级 + 通用），评分决定组内先后与理由</b>。
 * 于是"大三的学生"永远不会看到大二的条目 —— 那是最容易被学生一眼识破的错。
 */
@Service
public class StageKnowledgeService {

    private static final Logger log = LoggerFactory.getLogger(StageKnowledgeService.class);

    /** 年级 → 中文年级名。与 KnowledgeMatchService / 前端 constants.js 同一套基准 */
    private static final Map<String, String> GRADE_LABELS = Map.of(
            "2026", "大一",
            "2025", "大二",
            "2024", "大三",
            "2023", "大四");

    private static final String ALL_GRADES = "通用";

    private static final String KIND_GRADE_CAUSE = "GRADE_CAUSE";
    private static final String KIND_GENERAL = "GENERAL";
    private static final String KIND_FALLACY = "FALLACY";

    /** 首页展示几条 —— 与适配方案保持一致，一屏能读完 */
    private static final int HOME_ITEMS = 3;

    /** 「更多」最多给几条：抽屉一屏的量，再多学生也不会翻 */
    private static final int MORE_ITEMS = 12;

    /**
     * 评分低于这个值的维度不参与排序。
     *
     * <p>35 分是"轻度"的起点。低于它的维度说明学生这块还好，
     * 用它去解释"为什么推这篇"会凭空制造一个困扰 ——
     * 学生读到"你的抑郁 18%，所以给你看这篇"只会觉得系统在贴标签。
     */
    private static final int SCORE_FLOOR = 35;

    /**
     * 维度 → 知识库条目的 dimension 词表。
     *
     * <p>新体系 13 个维度，知识库只按 8 个粗分类挂条目（学业/人际/睡眠是当年整理时
     * 的归类）。这里做一次映射，而不是去改知识库：改库就要 118 条重新过审，
     * 而映射关系本身是稳定的、可复核的。
     */
    private static final Map<String, String> DIMENSION_TO_TOPIC_DIM = Map.ofEntries(
            Map.entry("抑郁", "抑郁"),
            Map.entry("焦虑", "焦虑"),
            Map.entry("压力", "学业"),
            Map.entry("自卑", "人际"),
            Map.entry("情绪稳定性", "抑郁"),
            Map.entry("自我效能感", "学业"),
            Map.entry("孤独感", "人际"),
            Map.entry("正念/觉察", "焦虑"),
            Map.entry("乐观性", "抑郁"),
            Map.entry("冲动性", "焦虑"),
            Map.entry("危机评定", "危机"),
            Map.entry("适应", "适应"),
            Map.entry("就业", "就业"));

    /** 年级顺序，用于判断"这是你上一阶段的事"这种跨年级提示 */
    private static final List<String> GRADE_ORDER = List.of("大一", "大二", "大三", "大四");

    private final KnowledgeTopicMapper topicMapper;

    private final AssessmentService assessmentService;

    private final AiService aiService;

    public StageKnowledgeService(KnowledgeTopicMapper topicMapper,
                                 AssessmentService assessmentService,
                                 AiService aiService) {
        this.topicMapper = topicMapper;
        this.assessmentService = assessmentService;
        this.aiService = aiService;
    }

    /**
     * 首页推荐。
     *
     * @param limit 要几条（1~12），默认 3
     * @param more  true 时返回「更多」抽屉用的完整列表（首页那几条不在其中）
     */
    public StageKnowledgeVO recommend(Integer limit, boolean more) {
        LoginUser user = SecurityUtils.getLoginUser();
        String gradeLabel = user.getGrade() == null ? null : GRADE_LABELS.get(user.getGrade().trim());

        // 困扰度按维度取（没测过就是空表，不影响年级内容）
        Map<String, Integer> scores = new LinkedHashMap<>();
        try {
            for (RadarItem item : assessmentService.radar()) {
                if (item.dimension() != null) {
                    scores.put(item.dimension(), item.score());
                }
            }
        } catch (Exception ex) {
            // 没测过 / 会话坏了都不该让首页这一块消失：退化成"只有年级"的推荐
            log.debug("radar 不可用，阶段推荐退化为仅年级：{}", ex.getMessage());
        }

        List<KnowledgeTopic> all = topicMapper.selectList(Wrappers.<KnowledgeTopic>lambdaQuery()
                .eq(KnowledgeTopic::getStatus, 1));

        Ranked ranked = rank(all, gradeLabel, scores);

        StageKnowledgeVO vo = new StageKnowledgeVO();
        vo.setGradeLabel(gradeLabel);
        vo.setBasis(ranked.basis);

        int cap = limit == null ? HOME_ITEMS : Math.max(1, Math.min(HOME_ITEMS, limit));
        if (more) {
            vo.setItems(List.of());
            vo.setMore(ranked.items.stream().limit(Math.max(cap, MORE_ITEMS)).toList());
        } else {
            List<StageKnowledgeVO.Item> head = ranked.items.stream().limit(cap).toList();
            vo.setItems(head);
            Set<String> shown = new LinkedHashSet<>();
            for (StageKnowledgeVO.Item it : head) {
                shown.add(it.getTopicCode());
            }
            vo.setMore(ranked.items.stream()
                    .filter(it -> !shown.contains(it.getTopicCode()))
                    .limit(MORE_ITEMS)
                    .toList());
        }

        // 模型只负责开场那一句；失败时模板句顶上，items 一个字都不会变
        String intro = aiIntro(gradeLabel, scores, vo.getItems());
        vo.setAiGenerated(intro != null);
        vo.setIntro(intro != null ? intro : templateIntro(gradeLabel, scores, vo.getItems()));
        return vo;
    }

    /* ────────────────────────── 确定性排序 ────────────────────────── */

    private record Ranked(List<StageKnowledgeVO.Item> items, List<String> basis) {
    }

    /**
     * 排序规则（全部可复核，没有任何随机或模型参与）：
     * <ol>
     *   <li><b>年级是硬约束</b>：只保留 {@code grade_level == 学生年级} 的 GRADE_CAUSE 条目，
     *       加上 {@code 通用} 的 GENERAL 条目。年级识别不出来时才放开全部年级
     *       （宁可多给几条，也不要让这一块整块空着）。</li>
     *   <li><b>评分高的维度优先</b>：条目所属维度（映射到知识库词表）的困扰度越高，
     *       排得越前；困扰度低于 {@link #SCORE_FLOOR} 的维度不给权重。</li>
     *   <li><b>同分时按库里的 priority</b>：人工整理的顺序比 id 有意义。</li>
     *   <li><b>维度去重</b>：同一维度最多出 2 条，避免三条全在讲学习。</li>
     * </ol>
     */
    private Ranked rank(List<KnowledgeTopic> all, String gradeLabel, Map<String, Integer> scores) {
        Map<String, Integer> topicDimScore = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : DIMENSION_TO_TOPIC_DIM.entrySet()) {
            Integer v = scores.get(e.getKey());
            if (v != null && v >= SCORE_FLOOR) {
                topicDimScore.merge(e.getValue(), v, Math::max);
            }
        }

        List<Scored> pool = new ArrayList<>();
        for (KnowledgeTopic t : all) {
            boolean ownGrade = gradeLabel != null && gradeLabel.equals(t.getGradeLevel());
            boolean general = ALL_GRADES.equals(t.getGradeLevel());

            if (KIND_GRADE_CAUSE.equals(t.getKind())) {
                if (gradeLabel == null || !ownGrade) {
                    // 年级识别不出来时才放开；否则严格按年级
                    if (gradeLabel != null) {
                        continue;
                    }
                }
            } else if (KIND_GENERAL.equals(t.getKind())) {
                if (!general) {
                    continue;
                }
            } else if (KIND_FALLACY.equals(t.getKind())) {
                // 认知误区不按年级分（grade_level 为空），只在**评分明显偏高**时补位。
                // 门槛刻意高于 SCORE_FLOOR：这一块的主题是"你所在阶段会遇到的事"，
                // 一条没有年级归属的思维陷阱卡混在里面，学生会以为系统认错了年级。
                // 而且它属于"怎么想"而不是"会遇到什么"，两者语义不同，不混排。
                continue;
            } else {
                continue;
            }

            String dim = t.getDimension();
            int dimScore = dim == null ? 0 : topicDimScore.getOrDefault(dim, 0);
            // 年级条目即使该维度没测过也要出（"大二压力大是常态"本身就是有用的信息），
            // 但排在所有有评分依据的条目之后
            int weight = dimScore > 0 ? dimScore : (ownGrade ? SCORE_FLOOR - 1 : 1);
            if (ownGrade) {
                weight += 1000;   // 本年级条目无条件优先于通用条目
            }
            pool.add(new Scored(t, weight, ownGrade, dimScore));
        }

        pool.sort(Comparator
                .comparingInt((Scored s) -> -s.weight)
                .thenComparingInt(s -> s.topic.getPriority() == null ? 100 : s.topic.getPriority())
                .thenComparingInt(s -> s.topic.getId() == null ? 0 : s.topic.getId()));

        Map<String, Integer> perDim = new LinkedHashMap<>();
        List<StageKnowledgeVO.Item> items = new ArrayList<>();
        for (Scored s : pool) {
            String dim = s.topic.getDimension() == null ? "_" : s.topic.getDimension();
            int used = perDim.getOrDefault(dim, 0);
            if (used >= 2) {
                continue;
            }
            perDim.put(dim, used + 1);
            items.add(StageKnowledgeVO.Item.of(
                    s.topic,
                    reasonOf(s, gradeLabel),
                    s.topic.getGradeLevel(),
                    s.ownGrade));
        }

        List<String> basis = new ArrayList<>();
        if (gradeLabel != null) {
            basis.add(gradeLabel + "阶段最常见的困扰");
        }
        topicDimScore.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(3)
                .forEach(e -> basis.add(labelOfTopicDim(e.getKey()) + " " + e.getValue() + "%"));
        return new Ranked(items, basis);
    }

    private record Scored(KnowledgeTopic topic, int weight, boolean ownGrade, int dimScore) {
    }

    /** 知识库词表 → 学生看得懂的维度名 */
    private static String labelOfTopicDim(String topicDim) {
        return switch (topicDim) {
            case "学业" -> "压力";
            case "人际" -> "人际与孤独";
            case "睡眠" -> "睡眠";
            case "危机" -> "危机评定";
            default -> topicDim;
        };
    }

    /**
     * 这一条为什么给他看。
     *
     * <p>三种情况分别说清楚，因为它们的说服力完全不同：
     * 有评分依据的讲分数，本年级没评分的讲"阶段特征"，通用条目讲"哪个年级都会遇到"。
     */
    private static String reasonOf(Scored s, String gradeLabel) {
        String dimLabel = s.topic.getDimension() == null ? null : labelOfTopicDim(s.topic.getDimension());
        if (s.dimScore > 0 && dimLabel != null) {
            // 同一维度常常有两条以上（大四的焦虑维度就对应"考研二战"和"兜底方案缺失"），
            // 只写"你的焦虑维度是 95%"的话两条理由一模一样，看不出差别。
            // 补半句"这篇具体讲哪一面"，分数照旧留着做依据。
            String facet = facetOf(s.topic.getTitle());
            if (facet != null) {
                return "你的" + dimLabel + "维度是 " + s.dimScore + "%，这篇讲的是" + facet + "。";
            }
            return "你的" + dimLabel + "维度是 " + s.dimScore + "%，这篇说的正是这种情况。";
        }
        if (s.ownGrade) {
            // 同一年级里往往有好几条都没评分依据，如果全用同一句话，学生看不出该先看哪条。
            // 这里带上这条内容讲的事，让每条理由各自指向不同的事；但仍然不提分数 ——
            // 这些条目本身就没有评分支撑，说"你的 X 维度多少分"是编的。
            //
            // 用 tag 而不是 dimension：tag 是"这条讲的是什么事"（学业/人际/就业/适应），
            // 学生一看就懂；dimension 是入库时挂的心理维度，有的条目挂得比较绕
            // （例如「同辈结果分化严重」的 dimension 是"抑郁"，标签却是"人际"，
            // 直接说"和抑郁有关"会让人莫名其妙）。
            //
            // ⚠️ 光有 tag 还不够：大二的三条里两条 tag 都是"学业"（专业难度陡增、时间管理
            // 失衡），拼出来是同一个句子，学生分不出该先点哪条。所以再补半句"具体是哪一面"，
            // 取自标题里逗号前那段 —— 题库标题本身就是"现象，后果"的写法
            // （「专业难度陡增，学业压力上浮」），前半段正好是这个现象的短名。
            String tag = s.topic.getTag();
            String what = (tag != null && !tag.isBlank()) ? tag : dimLabel;
            String facet = facetOf(s.topic.getTitle());
            if (what != null && facet != null) {
                return "这是" + gradeLabel + "阶段在" + what + "上常见的一类困扰，说的是" + facet + "。";
            }
            if (what != null) {
                return "这是" + gradeLabel + "阶段在" + what + "上常见的一类困扰。";
            }
            return "这是" + gradeLabel + "阶段最常见的一类困扰之一。";
        }
        if (ALL_GRADES.equals(s.topic.getGradeLevel())) {
            return "这条不属于某一个年级，但很多同学在" + (gradeLabel == null ? "大学" : gradeLabel) + "时都会遇到。";
        }
        return "按你目前的测评结果挑的。";
    }

    /**
     * 从标题里取"这一面"的短名：优先逗号前那段，其次顿号前那段，再不行取整句。
     *
     * <p>题库标题是「现象，后果」的写法（「专业难度陡增，学业压力上浮」），
     * 前半段就是最凝练的说法。超过 12 字仍然整句返回也无妨——
     * 理由句子长一点，总比三条一模一样强。
     */
    private static String facetOf(String title) {
        if (title == null || title.isBlank()) return null;
        String s = title.trim();
        for (String sep : new String[] {"，", ",", "；", ";", "、", "：", ":"}) {
            int i = s.indexOf(sep);
            if (i > 0) {
                s = s.substring(0, i).trim();
                break;
            }
        }
        return s.isEmpty() ? null : s;
    }

    /* ────────────────────────── 开场那一句话 ────────────────────────── */

    /**
     * 模型生成开场话。
     *
     * <p>只喂"已经定下来的事实"，并要求它不得引入新信息 —— 它的作用是把
     * 「大三 + 压力 68%」翻译成「大三最容易耗人的是选择变多，而你这次压力偏高」，
     * 不是再判断一遍该推什么。
     *
     * @return 成功时返回正文；模型不可用或返回为空时返回 null（由调用方走模板）
     */
    private String aiIntro(String gradeLabel, Map<String, Integer> scores,
                           List<StageKnowledgeVO.Item> items) {
        if (items.isEmpty()) {
            return null;
        }
        StringBuilder facts = new StringBuilder();
        facts.append("学生年级：").append(gradeLabel == null ? "未识别" : gradeLabel).append('\n');
        boolean hasScore = false;
        if (!scores.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            scores.entrySet().stream()
                    .filter(e -> e.getValue() >= SCORE_FLOOR)
                    .sorted((a, b) -> b.getValue() - a.getValue())
                    .limit(3)
                    .forEach(e -> sb.append("维度 ").append(e.getKey())
                            .append("：").append(e.getValue()).append("%\n"));
            if (sb.length() > 0) {
                hasScore = true;
                facts.append(sb);
            }
        }
        if (!hasScore) {
            // 明说一句，比让模型从"没有维度行"里推断可靠得多 —— 推断错了就会编出评分
            facts.append("该生尚无有效测评评分（没有可用的维度分数，不要提任何评分）\n");
        }
        facts.append("已经挑好要展示的条目：\n");
        for (StageKnowledgeVO.Item it : items) {
            facts.append("· ").append(it.getTitle())
                    .append("（").append(it.getGradeLevel()).append('）').append('\n');
        }

        String system = """
                你在给一名大学生解释"下面这几条内容是根据什么挑给他的"。
                规则：
                1. 只使用我提供的事实，不要引入任何新的数字、事件或背景；
                2. 一段话，1~2 句，不超过 60 字，不要分点、不要 Markdown、不要表情；
                3. 说出来的是"他的阶段 + 他的评分"，不要评价他的为人，也不要下诊断；
                4. 如果年级未识别，就说"按你目前的测评结果"，不要编一个年级；
                5. 不要出现"系统""算法""模型推荐"这类词，直接说内容本身。
                6. **如果事实里没有给出任何维度评分，就绝对不要提"测评显示""评分""分数"
                   "你哪个维度偏高"之类的话** —— 他真的没测过，说了就是在编。
                   这种情况只按年级说"这阶段常见的事"。
                7. 维度名照抄我给的写法（含"/"，例如"正念/觉察"），不要改写、不要加书名号。
                8. 读起来要像同学之间说话，不要像报告：不要写"评分100%""维度""得分"这类系统口径，
                   数字直接用百分号即可（例如"压力到了 100%"）。
                """;
        try {
            String out = aiService.complete(system, facts.toString(), false);
            if (out == null || out.isBlank()) {
                return null;
            }
            String clean = out.trim().replace("\r", "");
            // 模型偶尔会带上"好的，以下是…"这类开场，切掉第一句之前的客套
            if (clean.length() > 120) {
                clean = clean.substring(0, 120);
            }
            // 提示词管不住的地方在这里兜住：没有评分却提到了评分，这句话就是在编事实。
            // 与其让学生读到"测评显示你压力偏高"（他根本没测过，会以为自己数据错乱），
            // 不如退回模板句 —— 模板句一定不会撒谎。
            if (!hasScore && mentionsScore(clean)) {
                log.warn("阶段推荐开场白提到了不存在的评分，已退回模板句：{}", clean);
                return null;
            }
            return clean;
        } catch (Exception ex) {
            log.warn("阶段推荐开场白生成失败，改用模板句：{}", ex.getMessage());
            return null;
        }
    }

    /**
     * 这句话里是否提到了"评分"。
     *
     * <p>故意做得宽：宁可误杀一句没问题的开场白（退回模板句，代价只是一句话不够好听），
     * 也不要放过一句编造的评分（代价是学生以为自己数据错乱，或者被凭空贴了个标签）。
     */
    static boolean mentionsScore(String text) {
        if (text == null) {
            return false;
        }
        String[] words = {"测评", "测出", "评分", "分数", "得分", "%", "维度", "偏高", "显著"};
        for (String w : words) {
            if (text.contains(w)) {
                return true;
            }
        }
        return false;
    }

    /** 模型不可用时的开场句：信息一点不少，只是没有人话润色 */
    private String templateIntro(String gradeLabel, Map<String, Integer> scores,
                                 List<StageKnowledgeVO.Item> items) {
        if (items.isEmpty()) {
            return gradeLabel == null
                    ? "还没有可以推荐的内容。"
                    : "还没找到" + gradeLabel + "阶段的内容。";
        }
        Integer high = scores.values().stream().filter(v -> v >= SCORE_FLOOR).max(Integer::compareTo).orElse(null);
        String head = gradeLabel == null ? "按你目前的测评结果" : gradeLabel + "阶段";
        String top = items.get(0).getTitle();
        // 年级没有、评分也没有时，别说"按你目前的测评结果" —— 他可能压根没测过
        if (high == null && gradeLabel == null) {
            head = "";
        }
        if (high == null) {
            // 没有评分时不能提"评分方向" —— 没测过的人读到"和你目前最高的评分方向最接近"
            // 会以为自己测过、只是忘了
            return head + "容易遇到的几件事，先看「" + top + "」这一篇。";
        }
        return head + "容易遇到的几件事里，这篇「" + top + "」和你目前最高的评分方向最接近。";
    }
}