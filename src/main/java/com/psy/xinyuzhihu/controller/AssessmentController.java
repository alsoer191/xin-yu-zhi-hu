package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.AssessmentStartDTO;
import com.psy.xinyuzhihu.dto.AssessmentSubmitDTO;
import com.psy.xinyuzhihu.scoring.RadarItem;
import com.psy.xinyuzhihu.service.AssessmentService;
import com.psy.xinyuzhihu.vo.AssessmentReportVO;
import com.psy.xinyuzhihu.vo.AssessmentResultVO;
import com.psy.xinyuzhihu.vo.AssessmentStartVO;
import com.psy.xinyuzhihu.vo.AssessmentSubmitVO;
import com.psy.xinyuzhihu.vo.HistoryPageVO;
import com.psy.xinyuzhihu.vo.RetestInfoVO;
import com.psy.xinyuzhihu.vo.TrendPointVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 三级分级筛查。
 *
 * <p>路径不带 /api（见 AuthController 的说明：Vite 已把 /api 前缀 rewrite 掉）。
 * 这些接口都只面向学生本人，权限在 SecurityConfig 里限制为 ROLE_STUDENT。
 *
 * <p>⚠️ 升级判定全部在服务端（{@code /submit} 的响应就是指令本身）。
 * 前端只负责把答案发上来、照着 {@code escalate}/{@code finished} 执行，
 * 因此"改前端就能跳级"不成立 —— 每一级能否提交，后端都会重新校验上一级是否已完成。
 */
@RestController
@RequestMapping("/assessment")
public class AssessmentController {

    private final AssessmentService assessmentService;

    public AssessmentController(AssessmentService assessmentService) {
        this.assessmentService = assessmentService;
    }

    /**
     * 开始一级筛查，或续接会话进入下一级。
     *
     * <p>请求体可缺省（前端首次进入测评中心时可能不带 level），
     * 缺省按一级处理 —— 与 {@link AssessmentStartDTO#resolvedLevel()} 的默认值一致。
     */
    @PostMapping("/start")
    public R<AssessmentStartVO> start(@RequestBody(required = false) AssessmentStartDTO dto) {
        return R.ok(assessmentService.start(dto == null ? new AssessmentStartDTO() : dto));
    }

    /** 提交某一级的全部作答：响应体同时承担"升级指令"与"最终结果"两种角色 */
    @PostMapping("/submit")
    public R<AssessmentSubmitVO> submit(@Valid @RequestBody AssessmentSubmitDTO dto) {
        return R.ok(assessmentService.submit(dto));
    }

    /**
     * 一次测评的完整结果。
     *
     * <p>{@code sessionId} 就是前端路由上的 {@code recordId}。
     * 归属校验在服务层（会话必须属于当前登录学生），不靠前端传的 id 保证。
     */
    @GetMapping("/result/{sessionId}")
    public R<AssessmentResultVO> result(@PathVariable("sessionId") String sessionId) {
        return R.ok(assessmentService.result(sessionId));
    }

    /**
     * 情绪趋势折线。
     *
     * <p>前端首页并不直接调它 —— 首页走 /student/dashboard 一次拿全页
     * （trend + radar + latest 一起返回）。这个接口保留是因为 api/assessment.js
     * 里定义了它，且"只看趋势"在单独的趋势页/导出场景下有用；
     * 两者共用同一个服务方法，不会出现两份聚合逻辑。
     */
    @GetMapping("/trend")
    public R<List<TrendPointVO>> trend() {
        return R.ok(assessmentService.trend());
    }

    /**
     * 13 维评测解读报告（DeepSeek 生成，服务端缓存）。
     *
     * <p>{@code force=true} 表示跳过缓存重新生成 —— 只在学生主动点"重新解读"时用，
     * 默认走缓存，避免每次打开报告页都烧一次模型额度。
     */
    @GetMapping("/report/{sessionId}")
    public R<AssessmentReportVO> report(@PathVariable("sessionId") String sessionId,
                                        @RequestParam(value = "force", required = false) Boolean force) {
        return R.ok(assessmentService.report(sessionId, Boolean.TRUE.equals(force)));
    }

    /** 最近一次测评的雷达图；没做过测评时为空数组 */
    @GetMapping("/radar")
    public R<List<RadarItem>> radar() {
        return R.ok(assessmentService.radar());
    }

    /** 历史测评分页：一次测评算一条（不是一行记录算一条） */
    @GetMapping("/history")
    public R<HistoryPageVO> history(@RequestParam(value = "page", required = false) Integer page,
                                    @RequestParam(value = "size", required = false) Integer size) {
        return R.ok(assessmentService.history(page, size));
    }

    /**
     * 复测冷却状态。前端用它把「开始测评」按钮置灰并显示还要等几天。
     *
     * <p>注意这只是**提前告知**：真正的闸门在 {@code /assessment/start}，
     * 由服务端独立判断。绕过前端直接发请求同样会被拒。
     */
    @GetMapping("/eligibility")
    public R<RetestInfoVO> eligibility() {
        return R.ok(assessmentService.retestInfo());
    }
}
