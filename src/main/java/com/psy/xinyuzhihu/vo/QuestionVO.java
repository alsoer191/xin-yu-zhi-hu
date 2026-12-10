package com.psy.xinyuzhihu.vo;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Data;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 题目（对应前端 mock 的 questionVo）。
 *
 * <p>同时下发 optionsJson（原始字符串）与 options（已解析的数组）。
 * 看起来重复，但两者都有消费者：
 * <ul>
 *   <li>{@code options} —— 页面渲染选项按钮（QuestionCard.vue）；</li>
 *   <li>{@code optionsJson} —— 前端把它原样回传/落库，保证题目表述与作答时的完全一致，
 *       不依赖前端重新序列化的结果与后端一致。</li>
 * </ul>
 *
 * <p>⚠️ 选项对象的字段名是 **score**，不是 value。
 * QuestionCard.vue 与 AssessmentRun.vue 曾误读 {@code opt.value}，
 * 后果是 `undefined === undefined` 让四个选项**全部高亮**，
 * 且回传的 rawScore 变成 undefined（JSON 序列化时字段直接消失），服务端算出 NaN。
 * 这个形状（{label, score}）同时是 options_json 的入库格式、服务端下发格式
 * 与 scorePaper 的取值来源 —— 三处必须一致。
 */
@Data
public class QuestionVO {

    /** = scaleId * 1000 + questionNo，与 scale_question.id 相同 */
    private Integer id;

    private Integer scaleId;

    private String scaleCode;

    private Integer questionNo;

    private String content;

    /** 维度（雷达图分组依据），可为 null */
    private String dimension;

    private Boolean isReverse;

    private Boolean isCrisisItem;

    /** 0 表示"得 1 分即触发"（灵敏度优先，不要改成 1） */
    private Integer crisisThreshold;

    private String optionsJson;

    private List<Map<String, Object>> options;

    /**
     * 题目序号（**卷面上的第几题**，从 1 开始；只在 {@code assessment/start} 下发时填）。
     *
     * <p>优化10①：同源题/常识题要混进计分题中间，而防伪题的分值 0/1 与计分题的 0~3
     * 量纲完全不同。前端靠这个字段判断"防伪题的选项要不要按题面顺序高亮"，
     * 不靠 {@code questionNo}（防伪题的题号 1~3 与计分题的 1~10 会撞）。
     * 只在卷子上有这个字段，题库接口不填。
     */
    private Integer paperSeq;

    /**
     * 本题是不是防伪题（常识判断 / 同源心理）。
     *
     * <p>前端**不能**据此在界面上标记"这是防伪题"，更不能提示正确答案 ——
     * 它的唯一用途是渲染时决定要不要显示维度名、要不要把答案回传进计分。
     * 一旦在界面上泄露，整套防作弊就失效了。
     */
    private Boolean antiCheat;

    /**
     * 解析 options_json。
     *
     * <p>解析失败时返回空列表而不是抛异常：题库里若有一道题的 JSON 写坏，
     * 整张量表就下发不出去，学生直接被卡在答题页。返回空列表至少能让人看到
     * "这道题没有选项"，问题定位范围立刻缩小到这一条数据。
     * 同时把原始字符串打出来，方便直接从日志里看出坏在哪。
     */
    public static List<Map<String, Object>> parseOptions(String optionsJson, ObjectMapper mapper) {
        if (optionsJson == null || optionsJson.isBlank()) {
            return Collections.emptyList();
        }
        try {
            return mapper.readValue(optionsJson, new TypeReference<List<Map<String, Object>>>() {
            });
        } catch (Exception e) {
            // 不静默：这条日志是排查"某个量表选项为空"的唯一线索
            org.slf4j.LoggerFactory.getLogger(QuestionVO.class)
                    .warn("options_json 解析失败，该题将没有选项：{}", optionsJson, e);
            return Collections.emptyList();
        }
    }
}
