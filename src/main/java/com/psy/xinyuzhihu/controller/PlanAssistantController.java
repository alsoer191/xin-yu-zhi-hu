package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.PlanAskDTO;
import com.psy.xinyuzhihu.service.PlanAssistantService;
import com.psy.xinyuzhihu.vo.PlanRecommendVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 学生端：适配方案智能体。
 *
 * <p>原来的 {@code /plan/recommend} 是纯规则匹配（按主标签取 2 篇 + 其余维度各 1 篇），
 * 学生看到的三篇既不知道为什么是它们，也没法说"我不想看这个"。
 * 这两个接口换成由模型在<b>规则划定的候选池</b>里挑选并写理由。
 *
 * <pre>
 *   GET  /plan/recommend?limit=3   首页：按画像推荐，带每篇的推荐理由
 *   POST /plan/ask                 商量：「最近睡不着有相关的吗」「换一批」「这篇我不想看」
 * </pre>
 *
 * <h3>为什么不复用 {@code /student/recommend}</h3>
 * <p>那个接口是"点某个标签看这一类内容"，回答的是"这个话题有什么"；
 * 这里回答的是"凭我现在的状态，你最该给我哪几篇，为什么"。前者是检索，后者是判断。
 *
 * <h3>降级</h3>
 * <p>模型不可用时 {@link PlanAssistantService} 会退回规则匹配，
 * 返回值里 {@code aiGenerated=false}，前端据此提示"这一批是按规则挑的"，
 * 而不是让学生对着一个空卡片。
 */
@RestController
@RequestMapping("/plan")
public class PlanAssistantController {

    private static final int MAX_LIMIT = 6;

    private final PlanAssistantService planAssistantService;

    public PlanAssistantController(PlanAssistantService planAssistantService) {
        this.planAssistantService = planAssistantService;
    }

    /**
     * 按当前测评画像推荐。
     *
     * @param limit 最多几篇，1~6，默认 3（首页只放得下 3 张卡片，"更多"抽屉用 6）
     */
    @GetMapping("/recommend")
    public R<PlanRecommendVO> recommend(@RequestParam(required = false) Integer limit) {
        int n = limit == null ? 0 : Math.max(0, Math.min(limit, MAX_LIMIT));
        return R.ok(planAssistantService.recommend(n));
    }

    /**
     * 商量式推荐。
     *
     * <p>{@code history} 由前端带上来（最近几轮），<b>刻意不落库</b>：
     * 落库就要回答"谁能看""存多久""要不要审计"，而这几轮对话的问答价值
     * 只在这一次会话里，刷新页面就没了反而更符合学生对"聊天"的预期。
     */
    @PostMapping("/ask")
    public R<PlanRecommendVO> ask(@Valid @RequestBody PlanAskDTO dto) {
        return R.ok(planAssistantService.ask(dto));
    }
}