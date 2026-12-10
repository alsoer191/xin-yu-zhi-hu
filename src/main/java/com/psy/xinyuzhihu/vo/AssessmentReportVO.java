package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 13 维评测解读报告 —— 由 DeepSeek 基于规则引擎算出的维度分生成。
 *
 * <h3>为什么只把"结论"和"维度分"交给模型</h3>
 * 风险等级、每一维落在哪一档，全部由 {@code scoring} 包的确定性规则算出
 * （0~100 的困扰度 + 四档阈值）。模型**不允许**改阈值、不允许推翻档位，
 * 它只负责把已经定好的结论写成学生读得下去的话。这一点在提示词里明确写了，
 * 因为模型很喜欢在长回复里"顺手"补一句"你可能有中度抑郁"——那是诊断，越界了。
 *
 * <p>{@code source} 标明这份解读是怎么来的：{@code "AI"} 表示模型正常返回，
 * {@code "FALLBACK"} 表示模型侧故障（超时/额度），此时 {@code sections} 用的是
 * 模板文案。前端据此决定要不要显示"AI 解读"角标，而不是假装模型说过话。
 */
@Data
public class AssessmentReportVO {

    private String sessionId;

    /** 报告标题，如"2026 年 9 月的心理状态解读" */
    private String title;

    /** 一句话状态描述（"总体平稳"/"部分维度需要留意"/"建议尽快与老师聊聊"） */
    private String state;

    /** 与 {@code AssessmentResultVO.riskLevel} 保持同一口径 */
    private String riskLevel;

    private boolean crisis;

    /** 段落式解读：开头认识的、需要留意的、可以做的，各一段 */
    private List<Section> sections;

    /** 首页"你可能会遇到的事"，≥3 条 */
    private List<String> encounters;

    /** 首页"建议看看"，≥3 条 */
    private List<String> readings;

    /** 生成时间（AI 返回时是现在；FALLBACK 也是现在——它代表这次生成的动作） */
    private LocalDateTime generatedAt;

    /** AI / FALLBACK */
    private String source;

    /** 生成失败时的说明，正常为空 */
    private String notice;

    @Data
    public static class Section {
        private String heading;
        private String body;

        public static Section of(String heading, String body) {
            Section s = new Section();
            s.setHeading(heading);
            s.setBody(body);
            return s;
        }
    }
}