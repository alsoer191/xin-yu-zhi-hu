package com.psy.xinyuzhihu.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.List;

/**
 * 提交某一级全部作答的请求体。
 *
 * <p>契约（与 {@code api/assessment.js} 的 JSDoc 一致）：
 * <pre>
 *   { sessionId, level, elapsedSeconds, answers: [{ scaleId, questionNo, rawScore }] }
 * </pre>
 *
 * <p>⚠️ 客户端提交的是 **scaleId（数字）**，不是 scaleCode。服务端必须用
 * scale_id → scale_info.paper_code 反查归组，别指望前端把编码传上来。
 *
 * <p>⚠️ 客户端提交的只有 {@code rawScore}。**反向计分标记、维度、危机条目标记一律
 * 由服务端回题库补全** —— 这些属性若能由客户端指定，改一个请求体就能把反向题当正向题算，
 * 总分立刻偏低且不留痕迹。
 */
@Data
public class AssessmentSubmitDTO {

    /** 由 /assessment/start 下发，是结果页路由参数 recordId 的来源 */
    @NotBlank(message = "测评会话标识不能为空")
    private String sessionId;

    @NotNull(message = "筛查级别不能为空")
    private Integer level;

    @NotEmpty(message = "作答数据不能为空")
    @Valid
    private List<AnswerItem> answers;

    /**
     * 本轮从进入答题页到点击提交的秒数。
     *
     * <p>用于效度判定的时长窗口。**它由客户端上报，因此不可信** —— 和所有
     * 客户端自报的计时一样，改一个请求体就能伪造。这里仍然用它，原因有二：
     * <ol>
     *   <li>它只是一个"闸门"，不是分数来源：伪造时长只能让一次作弊通过，
     *       不能抬高任何维度分；真正能抬分的只有答案本身，而答案有常识题、
     *       同源题和选项占比三道兜底。</li>
     *   <li>服务端没有权威起始时刻可依据：/start 一行都不写库（见 AssessmentService
     *       类注释），要知道"什么时候开始答"就得为每次开始写一行表，而那一行
     *       在"学生点了开始又关掉页面"时会永远悬着。</li>
     * </ol>
     * 所以这里的选择是：接受"时长可被伪造"，把防伪重心放在答案模式上。
     * 传 null 或负数时按"无法判定时长"处理（跳过时长这一项，其余照判），
     * 而不是直接判无效 —— 前端 bug 不该让学生永远交不上去。
     */
    private Integer elapsedSeconds;

    @Data
    public static class AnswerItem {

        @NotNull(message = "量表标识不能为空")
        private Integer scaleId;

        @NotNull(message = "题号不能为空")
        private Integer questionNo;

        @NotNull(message = "作答分值不能为空")
        private Integer rawScore;
    }
}
