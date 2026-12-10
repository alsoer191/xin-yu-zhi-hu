package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.service.ScaleService;
import com.psy.xinyuzhihu.vo.ScaleVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 量表与题库。
 *
 * <p>路径不带 /api（见 AuthController 的说明）。
 * 学生与辅导员都可访问，权限在 SecurityConfig 里用 hasAnyRole 表达。
 */
@RestController
@RequestMapping("/scale")
public class ScaleController {

    private final ScaleService scaleService;

    public ScaleController(ScaleService scaleService) {
        this.scaleService = scaleService;
    }

    @GetMapping("/papers")
    public R<List<ScaleVO>> papers() {
        return R.ok(scaleService.listPapers());
    }

    @GetMapping("/paper/{code}/questions")
    public R<Map<String, Object>> questions(@PathVariable("code") String code) {
        return R.ok(scaleService.questionsOf(code));
    }
}
