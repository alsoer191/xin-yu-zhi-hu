package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.entity.KnowledgeTopic;
import lombok.Data;

import java.util.List;

/**
 * 「各阶段你可能会遇到的事」—— 年级阶段科普内容的推荐结果。
 *
 * <p>与 {@link KnowledgeRecommendVO} 的分工：
 * <ul>
 *   <li>{@code KnowledgeRecommendVO} 是**规则匹配**的结果（grade 组 + score 组两摊），
 *       同步算、页面渲染即有。</li>
 *   <li>本类是**智能体**的结果：把"过去的年级阶段"和"现在的困扰"放到一起做一个
 *       可解释的排序，并配一句人话开场。</li>
 * </ul>
 *
 * <p>为什么不是让模型"直接挑"：知识库只有 118 条，每条都有 {@code grade_level}
 * 与 {@code dimension} 两个硬标签。模型挑出来的东西无法复核（换个时间跑又是另一批），
 * 而这里的排序规则可以被辅导员一眼看懂、被审计复现。所以模型只负责把
 * **已经排好的事实**翻译成一句开场话，选谁不选谁由确定性算法决定。
 * 这和"适配方案智能体"是同一个取舍：规则划边界，模型负责说人话。
 */
@Data
public class StageKnowledgeVO {

    /** 学生年级的中文名（大二 / 大三 …）；无法识别时为 null */
    private String gradeLabel;

    /**
     * 一句话开场：告诉学生"这几条是怎么从你的阶段和评分里挑出来的"。
     * 模型不可用时是规则生成的模板句，不会为空。
     */
    private String intro;

    /**
     * 这次推荐用到了哪些依据，按权重从高到低。
     * 例如 {@code ["大三阶段，压力 68%", "焦虑 55%"]}。
     */
    private List<String> basis;

    /** 首页要展示的那几条（默认 3 条） */
    private List<Item> items;

    /** 是否由模型生成开场话；false 表示走了规则模板 */
    private boolean aiGenerated;

    /**
     * 「更多」抽屉里要展示的条目。首页那 3 条不在其中（避免同一篇出现两次）。
     */
    private List<Item> more;

    /**
     * 单条推荐。比 {@code KnowledgeRecommendVO.TopicVO} 多两个字段：
     * {@code reason} 是"为什么这一条"（本类最核心的价值），
     * {@code matchedGrade} 表示它是否真的属于学生当前的年级。
     */
    @Data
    public static class Item {

        private String topicCode;

        private String kind;

        private String title;

        private String summary;

        private String detail;

        /** 解决方法，每行一条 */
        private List<String> solutions;

        private String dimension;

        private Integer readMinutes;

        /** 封面暗纹 */
        private String glyph;

        /** 为什么把这一条推荐给这名学生（人话，含具体百分比） */
        private String reason;

        /** 这一条所属的年级（"大二"/"通用"）；用于标签展示 */
        private String gradeLevel;

        /** 是否属于学生当前年级；false 表示是跨年级或通用内容 */
        private boolean ownGrade;

        public static Item of(KnowledgeTopic topic, String reason, String gradeLabel, boolean ownGrade) {
            Item it = new Item();
            it.setTopicCode(topic.getTopicCode());
            it.setKind(topic.getKind());
            it.setTitle(topic.getTitle());
            it.setSummary(topic.getSummary());
            it.setDetail(topic.getDetail());
            it.setSolutions(KnowledgeRecommendVO.TopicVO.splitSolutions(topic.getSolutions()));
            it.setDimension(topic.getDimension());
            it.setReadMinutes(topic.getReadMinutes());
            it.setGlyph(KnowledgeRecommendVO.glyphOf(topic.getDimension()));
            it.setReason(reason);
            it.setGradeLevel(gradeLabel);
            it.setOwnGrade(ownGrade);
            return it;
        }
    }
}