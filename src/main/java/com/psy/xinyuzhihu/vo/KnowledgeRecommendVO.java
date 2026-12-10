package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.entity.KnowledgeTopic;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 心理科普知识推荐（测评结果页 / 学生首页）。
 *
 * <p>返回结构刻意分成两个组，因为它们是**两种不同的筛选**，混在一个列表里
 * 学生就不知道"为什么给我看这个"：
 * <ul>
 *   <li>{@code grade} 组 —— 规则是"你的年级"。里面的条目是固定的 8 条里挑出来的，
 *       与学生这次考了多少分无关（只影响组内排序）。</li>
 *   <li>{@code score} 组 —— 规则是"你的评分偏向"。它补的是年级清单讲不到的方向：
 *       一个焦虑分明显高于抑郁分的学生，需要看到的是焦虑向的内容。</li>
 * </ul>
 * 每一条都带 {@code reason}，把"为什么是这一条"写在数据里，而不是让前端猜。
 */
@Data
public class KnowledgeRecommendVO {

    /** 学生年级（中文，如"大二"）；年级无法识别时为 null */
    private String gradeLabel;

    /** 由年级推出的一组条目；没有对应年级内容时为空数组，不是 null */
    private List<Group> grade;

    /** 由本次评分差异推出的一组条目；没测过二级量表时为空数组 */
    private List<Group> score;

    /**
     * 一句话说明这一批推荐是怎么来的（年级 + 主要评分依据）。
     * 前端放在模块顶部，学生一眼能看到"这不是随机推的"。
     */
    private String basis;

    /** 本次参与匹配的量表分数快照，给前端做"推荐依据"的展示 */
    private List<ScaleContext> context;

    /** 被排除的维度（例如危机条目命中时不再展示"认知误区"） */
    private List<String> excludedDimensions;

    @Data
    public static class Group {

        /** GRADE / SCORE，前端用来区分两个区块的标题与图标 */
        private String key;

        private String title;

        private String subtitle;

        private List<TopicVO> topics;

        public static Group of(String key, String title, String subtitle, List<TopicVO> topics) {
            Group g = new Group();
            g.setKey(key);
            g.setTitle(title);
            g.setSubtitle(subtitle);
            g.setTopics(topics);
            return g;
        }
    }

    /**
     * 单条推荐内容。
     *
     * <p>直接把实体字段摊平，而不是返回实体本身：实体的 {@code deleted} /
     * {@code sourceKb} / {@code status} 对前端没有意义，而且 {@code id} 是自增主键，
     * 重新生成种子时会整体重排 —— 前端要 key 也应该用 {@code topicCode}。
     */
    @Data
    public static class TopicVO {

        private String topicCode;

        private String kind;

        private String title;

        private String summary;

        private String detail;

        /** 解决方法，每行一条（前端按行渲染成条目） */
        private List<String> solutions;

        private String dimension;

        private Integer readMinutes;

        /** 为什么把这一条推荐给这名学生 */
        private String reason;

        /**
         * 卡片封面上那个大字暗纹。
         *
         * <p>由服务端按维度给出，而不是让前端再写一份"维度 → 字符"的映射：
         * 维度词表本来就属于后端（ScoringEngine.deriveMainTag 用的是同一套），
         * 前端再抄一份就意味着加一个维度要改两处，而漏改的表现只是
         * "某类卡片没有暗纹"，不像故障，很难被发现。
         */
        private String glyph;

        public static TopicVO of(KnowledgeTopic topic, String reason) {
            TopicVO vo = new TopicVO();
            vo.setTopicCode(topic.getTopicCode());
            vo.setKind(topic.getKind());
            vo.setTitle(topic.getTitle());
            vo.setSummary(topic.getSummary());
            vo.setDetail(topic.getDetail());
            vo.setSolutions(splitSolutions(topic.getSolutions()));
            vo.setDimension(topic.getDimension());
            vo.setReadMinutes(topic.getReadMinutes());
            vo.setReason(reason);
            vo.setGlyph(glyphOf(topic.getDimension()));
            return vo;
        }

        /**
         * 解决方法按行拆成列表。
         *
         * <p>库里存的是带换行的整段文本（一次写入、一次读出，不做多次往返），
         * 拆分放在这里：让前端拿到的是"已经是一条条"的数据，避免每个消费方
         * 各写一次 split，哪天换了分隔符就会有人漏改。
         */
        static List<String> splitSolutions(String raw) {
            if (raw == null || raw.isBlank()) {
                return List.of();
            }
            return raw.lines()
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .toList();
        }
    }

    /**
     * 维度 → 封面暗纹字符。
     *
     * <p>只用**单个汉字**：它的作用是给纯色渐变封面一点纹理和辨识度，
     * 不是图标。多个字或英文缩写在小尺寸下会糊成一团。
     */
    private static final Map<String, String> GLYPHS = Map.ofEntries(
            Map.entry("抑郁", "郁"),
            Map.entry("焦虑", "焦"),
            Map.entry("压力", "压"),
            Map.entry("自卑", "卑"),
            Map.entry("情绪稳定性", "稳"),
            Map.entry("自我效能感", "能"),
            Map.entry("孤独感", "孤"),
            Map.entry("正念/觉察", "念"),
            Map.entry("乐观性", "乐"),
            Map.entry("冲动性", "冲"),
            Map.entry("危机评定", "危"),
            Map.entry("适应", "适"),
            Map.entry("就业", "业"),
            // 以下几项只出现在知识库的 dimension 词表里（学业 / 人际 / 睡眠），
            // 新维度不叫这些名字，但知识库条目仍按它们分类
            Map.entry("学业", "学"),
            Map.entry("人际", "人"),
            Map.entry("睡眠", "眠"),
            Map.entry("危机", "危"));

    /** 维度 → 封面暗纹。维度为 null 时给"心"（与 KNOWLEDGE 维度表以外的条目一致） */
    public static String glyphOf(String dimension) {
        return GLYPHS.getOrDefault(dimension, "心");
    }

    /** 本次参与匹配的维度快照（一个维度一条） */
    @Data
    public static class ScaleContext {

        /** 维度名，如"抑郁"。字段名沿用 scaleCode 以免前端大改，语义已改为维度 */
        private String scaleCode;

        /** 展示名，与 scaleCode 相同 */
        private String scaleName;

        /** 该维度的得分百分比 0~100（新体系里 percent 与 rawScore 同值） */
        private Integer rawScore;

        /** 满分，用于前端画进度条 */
        private Integer maxScore;

        /** 归一化到 0~100 的得分，就是排序用的那个数 */
        private Integer percent;

        /** 是否达到"需要关注"的水平 */
        private boolean elevated;

        /** 是否达到"明显偏高"的水平 */
        private boolean high;

        public static ScaleContext of(String code, String name, int raw, int max,
                                      int percent, boolean elevated, boolean high) {
            ScaleContext c = new ScaleContext();
            c.setScaleCode(code);
            c.setScaleName(name);
            c.setRawScore(raw);
            c.setMaxScore(max);
            c.setPercent(percent);
            c.setElevated(elevated);
            c.setHigh(high);
            return c;
        }
    }
}
