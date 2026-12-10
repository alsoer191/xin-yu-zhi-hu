package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 适配方案智能体的完整答复：方案列表 + 每篇的推荐理由 + 一段总述。
 *
 * <p>与 {@link PlanVO} 的关系：方案本身的字段全部沿用 {@code PlanVO}（前端已有渲染逻辑），
 * 智能体只为每篇**追加**一个 {@link Reason}，说明"为什么这篇适合你"。
 *
 * <h3>为什么理由要单独一个字段，而不是塞进 summary</h3>
 * <p>{@code summary} 来自方案库、对所有学生都是同一句话；
 * 推荐理由是**针对这个人的这张雷达图**算出来的，换个学生就变了。
 * 两者混在一起的话，"换一批"之后理由不会变、或者改了库里一句话就把所有学生的理由改了 ——
 * 都会让"这是给你的"这层意思失效。
 */
@Data
public class PlanRecommendVO {

    /** 方案列表（顺序即推荐顺序） */
    private List<Item> items = new ArrayList<>();

    /** 一句话总述："这次先看哪种问题、为什么"；AI 不可用时为 null */
    private String intro;

    /** 这次推荐依据的画像摘要（前端可折叠展示，也方便老师端核对） */
    private List<String> basis = new ArrayList<>();

    /** 是否由模型生成（false 表示走了规则兜底，理由由模板拼出） */
    private boolean aiGenerated;

    /** 学生可以继续追问的开场提示，让"能商量"这件事被发现 */
    private List<String> suggestions = new ArrayList<>();

    /** 一篇方案 + 针对这个人的推荐理由 */
    @Data
    public static class Item {

        /** 方案本体，字段与原来完全一致，前端按老逻辑渲染即可 */
        private PlanVO plan;

        /**
         * 为什么推这篇给你。
         *
         * <p>要求写成"因为你的抑郁维度 62%，这一篇讲的是情绪低落时的具体做法"
         * 这种能被学生自己核对的话，不写"综合评估认为适合你"这类空话。
         */
        private String reason;

        /** 这篇对应当前画像里的哪个维度（可能为空：通用方案） */
        private String dimension;

        /** 该维度这次的困扰度 0~100，用于前端高亮"就是这一项" */
        private Integer matchScore;

        public static Item of(PlanVO plan, String reason, String dimension, Integer matchScore) {
            Item item = new Item();
            item.setPlan(plan);
            item.setReason(reason);
            item.setDimension(dimension);
            item.setMatchScore(matchScore);
            return item;
        }
    }
}