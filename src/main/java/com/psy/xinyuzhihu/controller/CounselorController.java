package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.service.CounselorService;
import com.psy.xinyuzhihu.vo.ClassOverviewVO;
import com.psy.xinyuzhihu.vo.CounselorStudentPageVO;
import com.psy.xinyuzhihu.vo.CounselorStudentProfileVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 辅导员端：本院（+ 本年级）的班级与学生浏览。
 *
 * <p>权限在 SecurityConfig 里限定为 ROLE_STUDENT 之外的 {@code /counselor/**} +
 * {@code hasRole("COUNSELOR")}，本类不需要再写注解。
 *
 * <h3>范围只从凭证来，参数只能收窄</h3>
 * <p>注意这里**没有任何 college 参数** —— 不是忘了加，是不接受。
 * 学院恒定取登录凭证里的学院，请求参数里唯一的收窄维度是 {@code className}（永远收窄）
 * 与 {@code grade}（只在凭证没锁死年级时才生效）。
 * 因此 F12 把 URL 改成别的学院，得到的只会是空集，见
 * {@link com.psy.xinyuzhihu.datascope.ScopeHelper}。
 *
 * <h3>为什么清单来自学籍库、名单来自账号</h3>
 * <p>见 {@link CounselorService} 的类注释：清单回答"有哪些班"（学籍库权威），
 * 名单回答"班里有哪些人"（必须是账号，自助注册的学生没有学号）。
 */
@RestController
@RequestMapping("/counselor")
public class CounselorController {

    private final CounselorService counselorService;

    public CounselorController(CounselorService counselorService) {
        this.counselorService = counselorService;
    }

    /**
     * 班级总览卡片：每班的学籍人数 / 已注册 / 已测评。
     *
     * <p>三个数都按学生**当前的**班级归属统计。演示数据里不存在转班，
     * 但真的转班后，「已测评」统计的是"在本班期间产生的测评"，
     * 与"本班已注册学生中测评过的人数"会出现差额 —— 这是既有语义
     * （见 {@code AssessmentService.persist} 写入的归属快照），不是本次引入的。
     */
    @GetMapping("/classes")
    public R<List<ClassOverviewVO>> classes() {
        return R.ok(counselorService.classOverview());
    }

    /**
     * 学生名单，分页。
     *
     * @param className 收窄到某个班。传别院的班级名不会越权，只会得到空集
     * @param grade     只在管辖范围没有锁定年级时才生效
     * @param keyword   匹配姓名 / 手机号 / 学号
     */
    @GetMapping("/students")
    public R<CounselorStudentPageVO> students(
            @RequestParam(value = "className", required = false) String className,
            @RequestParam(value = "grade", required = false) String grade,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size) {
        return R.ok(counselorService.studentPage(className, grade, keyword, page, size));
    }

    /**
     * 学生档案：{@code {student, records}} —— 与 mock 的响应形状逐字段一致
     * （前端 {@code openProfile} 直接读 {@code data.student} / {@code data.records}）。
     *
     * <p>范围之外返回 404 而不是 403，理由见 {@link CounselorService#studentProfile}。
     */
    @GetMapping("/students/{userId}/records")
    public R<CounselorStudentProfileVO> studentRecords(@PathVariable("userId") Long userId) {
        return R.ok(counselorService.studentProfile(userId));
    }
}
