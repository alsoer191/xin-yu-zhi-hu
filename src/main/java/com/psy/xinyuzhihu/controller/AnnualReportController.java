package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.service.AnnualReportService;
import com.psy.xinyuzhihu.vo.AnnualReportVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 年度个人心理年报（任务6）。
 *
 * <p>学生看自己的；不传 year 就是今年。
 *
 * <p>{@code ai=false} 可以跳过 AI 那段话 —— 导出/打印/离线场景不需要它，
 * 而那次调用是要钱的。
 */
@RestController
@RequestMapping("/assessment/annual")
public class AnnualReportController {

    private final AnnualReportService annualReportService;

    public AnnualReportController(AnnualReportService annualReportService) {
        this.annualReportService = annualReportService;
    }

    @GetMapping
    public R<AnnualReportVO> annual(@RequestParam(value = "year", required = false) Integer year,
                                    @RequestParam(value = "ai", required = false) Boolean ai) {
        Long userId = SecurityUtils.getUserId();
        return R.ok(annualReportService.annual(userId, year, !Boolean.FALSE.equals(ai)));
    }
}