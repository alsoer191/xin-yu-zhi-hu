package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.service.AlertService;
import com.psy.xinyuzhihu.vo.AlertDetailVO;
import com.psy.xinyuzhihu.vo.AlertStatisticsVO;
import com.psy.xinyuzhihu.vo.WarningPageVO;
import com.psy.xinyuzhihu.vo.WarningVO;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 辅导员端：预警看板。
 *
 * <p>权限在 SecurityConfig 里限定为 {@code /alert/**} + {@code hasRole("COUNSELOR")}，
 * 本类不需要再写注解。
 *
 * <h3>范围只从凭证来，参数只能收窄</h3>
 * <p>这里**没有任何 college 参数** —— 不是忘了加，是不接受。因此 F12 把 URL
 * 拼上 {@code ?college=别的学院} 不会有任何效果，见
 * {@link com.psy.xinyuzhihu.datascope.ScopeHelper}。
 */
@RestController
@RequestMapping("/alert")
public class AlertController {

    /** UA 入库前截断的长度。审计列有长度上限，超长会让整条插入失败（= 这次查看不留痕） */
    private static final int UA_MAX = 500;

    private final AlertService alertService;

    public AlertController(AlertService alertService) {
        this.alertService = alertService;
    }

    /**
     * 工单分页：高危置顶，同档按生成时间倒序（排序在数据库里做，见
     * {@code AlertService.RISK_ORDER}）。
     *
     * @param grade  收窄维度，只在管辖范围没锁死年级时才生效
     * @param keyword 匹配学生姓名 / 学号
     */
    @GetMapping("/page")
    public R<WarningPageVO> page(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "riskLevel", required = false) String riskLevel,
            @RequestParam(value = "grade", required = false) String grade,
            @RequestParam(value = "className", required = false) String className,
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size) {
        return R.ok(alertService.page(status, riskLevel, grade, className, keyword, page, size));
    }

    /**
     * 值班通道：危机且待处理的工单，按生成时间**升序**（等得最久的排最前）。
     *
     * <p>被 {@code stores/ui.js} 每 60 秒轮询一次，用来点亮顶栏的值班角标 ——
     * 所以这个接口要足够轻（一条查询、不分页），它是全站唯一一个定时轮询的接口。
     */
    @GetMapping("/crisis/pending")
    public R<List<WarningVO>> crisisPending() {
        return R.ok(alertService.crisisPending());
    }

    /** 工单基础信息。不在管辖范围内时与不存在给同一个答案（404） */
    @GetMapping("/{id}")
    public R<WarningVO> warning(@PathVariable("id") Long id) {
        return R.ok(alertService.warning(id));
    }

    /**
     * ★ 分级信息披露（Tiered Disclosure）。
     *
     * <p>返回字段随风险等级递增：层级 1 只有基础信息，层级 2 增加维度得分与历史趋势，
     * 层级 3 增加关键条目提示与转介建议，并**真的写一条审计日志**。
     * 低层级时高层的字段在响应里**根本不存在**（不是 null，是不序列化）——
     * 抓包也拿不到，见 {@link AlertDetailVO}。
     *
     * <p>IP 与 UA 在这里取而不是在 service 里取：service 不应该认识 web 类型
     * （Servlet 对象一旦渗进业务层，任何一次单元测试都要先伪造一个请求上下文）。
     */
    @GetMapping("/{id}/detail")
    public R<AlertDetailVO> detail(@PathVariable("id") Long id, HttpServletRequest request) {
        return R.ok(alertService.tieredDetail(id, clientIp(request), truncate(request.getHeader("User-Agent"))));
    }

    /** 看板顶部的六个计数 */
    @GetMapping("/statistics/overview")
    public R<AlertStatisticsVO> statisticsOverview() {
        return R.ok(alertService.statistics());
    }

    /**
     * 客户端 IP，用于审计留痕。
     *
     * <p>有 {@code X-Forwarded-For} 就取第一段（反向代理会把自己的地址追加在后面）。
     * ⚠️ 这个头是**可以伪造的**，它只用于"事后追查大概是谁看的"，
     * **不能**当作任何访问控制的依据。
     */
    private static String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            return truncate(forwarded.split(",")[0].trim());
        }
        return truncate(request.getRemoteAddr());
    }

    private static String truncate(String value) {
        if (value == null || value.length() <= UA_MAX) {
            return value;
        }
        return value.substring(0, UA_MAX);
    }
}
