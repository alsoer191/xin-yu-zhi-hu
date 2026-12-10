package com.psy.xinyuzhihu.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 分级信息披露（Tiered Disclosure）的响应体。
 *
 * <h3>为什么用 {@code @JsonUnwrapped} 而不是继承 WarningVO</h3>
 * <p>它的线上形状是「一条 warningVo **平铺** + 若干随层级增加的字段」
 * （mock 里写的就是 {@code {...warningVo(w), discloseTier, ...}}）。用组合 + 展开
 * 表达这层关系，既保住了那个形状，又不用把 17 个字段抄第二遍 ——
 * 抄一遍的代价是"以后加一个字段要记得加两处"，而漏掉的那处只会让某个格子静默变空。
 *
 * <h3>三个层级的边界（这是本接口存在的全部意义）</h3>
 * <ol>
 *   <li>tier 1（低风险）：总分 + 风险等级 —— 也就是基础部分，不多给一个字。</li>
 *   <li>tier 2（中风险）：+ 维度得分 + 历史趋势。</li>
 *   <li>tier 3（高危/危机）：+ 关键条目提示 + 转介建议，且本次查看写入审计日志。</li>
 * </ol>
 *
 * <h3>⚠️ 低层级时那三个字段是"不存在"，不是 null，也不是空数组</h3>
 * <p>靠 {@code @JsonInclude(NON_NULL)} 在**序列化阶段**就不产出这些键。前端拿
 * {@code v-if="detail.keyItemHints?.length"} 去隐藏是没用的 —— 数据还在响应体里，
 * F12 一抓就是全文。所以"看不见"必须由服务端保证，这也是本次实现里唯一
 * 需要小心的地方。基础字段（如 closeTime 为 null）保留 null 不下线：
 * 那些字段的存在与否不泄露任何东西，而少了键会让形状与 mock 分叉。
 */
@Data
public class AlertDetailVO {

    /** 基础部分：与列表行完全同形，前端 TieredDetail 直接读 detail.warningNo 等 */
    @JsonUnwrapped
    private WarningVO warning;

    /** 1 仅总分 / 2 +维度与趋势 / 3 +关键条目与转介建议。取自工单上固化的值 */
    private Integer discloseTier;

    /** 与前端 DISCLOSE_TIER_DESC 同文案，作为该 map 查不到时的兜底 */
    private String tierDescription;

    // ── 以下五个字段只在对应层级序列化 ──────────────────────────────────────

    /** tier ≥ 2：维度名 → 得分（0~100 的得分率，见 AlertService 里的推导说明） */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Map<String, Integer> dimensionScores;

    /** tier ≥ 2：该学生历次 SDS / SAS 标准分 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<HistoryTrendPointVO> historyTrend;

    /** tier ≥ 3：关键条目提示（就是"为什么会报警"的原文，来自计分引擎写入的 crisis_reason） */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<String> keyItemHints;

    /** tier ≥ 3：按风险等级给出的下一步处置建议（规则文本，不是模型生成的） */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String referralSuggestion;

    /** tier ≥ 3：留痕提示。有这句话就必须真的写了 audit_log，否则是空承诺 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String auditNotice;
}
