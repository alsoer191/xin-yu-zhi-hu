package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.entity.KnowledgeTopic;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 辅导员「心理知识」助手的回答（用户 2026-11-19 第 2 条）。
 *
 * <p>为什么回答里要带 {@code topics}：辅导员看完一段"可以这么说"之后，
 * 最常见的下一个动作是"我还想再多了解一点这个事"。把这次真正被引用的
 * 科普条目一起返回，前端就能在气泡下面挂几张小卡 —— 不用他再去别的地方搜。
 *
 * <p>{@code aiGenerated=false} 时前端要说清楚"这次是先把条目挑出来给你"，
 * 而不是假装那是一段智能体写的答复（模型挂了和模型答了，可信度不一样）。
 */
@Data
public class KnowledgeAnswerVO {

    /** 给辅导员看的正文（三段：先弄清什么 / 可以这么说 / 别做什么） */
    private String answer;

    /** false = 模型没返回可用内容，answer 是按条目拼出来的兜底文案 */
    private boolean aiGenerated;

    /** 问题里出现了自伤/自杀字眼时为 true，前端要把它显示成告警样式 */
    private boolean crisis;

    /** 本次实际引用的知识条目（0~5 条） */
    private List<Item> topics = new ArrayList<>();

    @Data
    public static class Item {
        private Integer id;
        private String title;
        private String summary;
        /** 知识库粗分类：学业 / 人际 / 抑郁 / 焦虑 / 睡眠 / 危机 … */
        private String dimension;
        /** 更细的标签，如「宿舍矛盾」「考试焦虑」 */
        private String tag;
        private Integer readMinutes;

        public static Item of(KnowledgeTopic t) {
            Item i = new Item();
            i.setId(t.getId());
            i.setTitle(t.getTitle());
            i.setSummary(t.getSummary());
            i.setDimension(t.getDimension());
            i.setTag(t.getTag());
            i.setReadMinutes(t.getReadMinutes());
            return i;
        }

        /** 拼进提示词时用的一行 */
        public String line() {
            StringBuilder sb = new StringBuilder();
            sb.append(title == null ? "（无标题）" : title);
            List<String> meta = new ArrayList<>(2);
            if (tag != null && !tag.isBlank()) {
                meta.add(tag);
            }
            if (dimension != null && !dimension.isBlank()) {
                meta.add(dimension);
            }
            if (!meta.isEmpty()) {
                sb.append("（").append(String.join(" / ", meta)).append("）");
            }
            if (summary != null && !summary.isBlank()) {
                sb.append("：").append(summary);
            }
            return sb.toString();
        }
    }
}
