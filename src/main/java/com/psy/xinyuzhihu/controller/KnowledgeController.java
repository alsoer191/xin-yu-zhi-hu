package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.service.AssessmentService;
import com.psy.xinyuzhihu.vo.KnowledgeRecommendVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 心理科普知识推荐（学生端）。
 *
 * <p>两条路径，同一个服务方法：
 * <ul>
 *   <li>{@code /knowledge/recommend} —— 按**当前登录学生最近一次**测评结果推导，
 *       用于学生首页。没有测评记录时不报错，退化成"只有年级那一组"。</li>
 *   <li>{@code /knowledge/recommend/{sessionId}} —— 按指定的一次测评推导，
 *       用于报告页回看历史某一次的结果。归属校验沿用既有的"会话必须属于本人"。</li>
 * </ul>
 *
 * <p>⚠️ 注入的是 {@code AssessmentService} 而不是 {@code KnowledgeMatchService}：
 * 会话的读取与归属校验在那边（sessionRecords + summarise），匹配器本身只接收
 * 一个算好的分数列表。这样两边的依赖是单向的，不会出现循环依赖。
 *
 * <p>⚠️ 路径不带 {@code /api}：Vite 的 proxy 已经把前缀 rewrite 掉了，
 * 与 AssessmentController 的说明一致。权限在 SecurityConfig 里限制为 ROLE_STUDENT。
 */
@RestController
@RequestMapping("/knowledge")
public class KnowledgeController {

    private final AssessmentService assessmentService;

    public KnowledgeController(AssessmentService assessmentService) {
        this.assessmentService = assessmentService;
    }

    /** 按最近一次测评推荐（学生首页 / 知识库页） */
    @GetMapping("/recommend")
    public R<KnowledgeRecommendVO> recommend() {
        return R.ok(assessmentService.knowledgeOfLatest());
    }

    /** 按指定的一次测评推荐（报告页） */
    @GetMapping("/recommend/{sessionId}")
    public R<KnowledgeRecommendVO> recommendBySession(@PathVariable("sessionId") String sessionId) {
        return R.ok(assessmentService.knowledgeOf(sessionId));
    }
}
