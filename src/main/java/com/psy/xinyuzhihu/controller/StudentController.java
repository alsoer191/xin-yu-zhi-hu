package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.service.StudentService;
import com.psy.xinyuzhihu.vo.PlanVO;
import com.psy.xinyuzhihu.vo.StudentDashboardVO;
import com.psy.xinyuzhihu.vo.StudentProfileVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 学生端聚合接口。
 *
 * <p>路径不带 /api（见 AuthController 的说明：Vite 已把 /api 前缀 rewrite 掉）。
 * 身份一律从 {@code SecurityContextHolder} 取，**不接受任何"查谁的"参数** ——
 * 所以不存在"改 URL 里的 userId 就能看别人"的路径。这是设计，不是巧合。
 *
 * <p>权限在 SecurityConfig 里限定为 ROLE_STUDENT：辅导员调这些接口拿不到数据，
 * 但辅导员也不需要 —— 他走 /alert 与 /counselor 那两组（按学院范围查）。
 */
@RestController
@RequestMapping("/student")
public class StudentController {

    private final StudentService studentService;

    public StudentController(StudentService studentService) {
        this.studentService = studentService;
    }

    /** 首页聚合：一次请求渲染整页（latest + trend + radar + plans） */
    @GetMapping("/dashboard")
    public R<StudentDashboardVO> dashboard() {
        return R.ok(studentService.dashboard());
    }

    /** 个人中心：基本信息 + 测评次数 + 最近测评时间 */
    @GetMapping("/profile")
    public R<StudentProfileVO> profile() {
        return R.ok(studentService.profile());
    }

    /** 智能推送：tag 可缺省（缺省走通用推荐） */
    @GetMapping("/plans/recommend")
    public R<List<PlanVO>> recommendPlans(@RequestParam(value = "tag", required = false) String tag) {
        return R.ok(studentService.recommendPlans(tag));
    }

    /**
     * 方案详情。
     *
     * <p>路径参数名沿用前端的 {@code {id}}，但**实际传的是 planCode**
     * （形如 {@code PLAN_EMPLOY_01}）：mock 的 findPlan 按 code 匹配，
     * PlanCard.vue 也用 plan.planCode 作 key。这里声明成 String 而不是 Long ——
     * 用数字接会在类型转换阶段就失败，看起来像"接口 500"而不是"方案不存在"。
     */
    @GetMapping("/plans/{id}")
    public R<PlanVO> planDetail(@PathVariable("id") String id) {
        return R.ok(studentService.planDetail(id));
    }
}
