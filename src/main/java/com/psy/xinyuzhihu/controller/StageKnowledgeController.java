package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.service.StageKnowledgeService;
import com.psy.xinyuzhihu.vo.StageKnowledgeVO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 「各阶段你可能会遇到的事」—— 学生端首页的年级阶段科普推荐。
 *
 * <p>路径放在 {@code /knowledge/agent/**} 下而不是复用 {@code /knowledge/latest}：
 * 两者的语义不同（老接口返回"年级组 + 评分组"两摊数据，本接口返回一个统一排序），
 * 混在一个路径上用参数切换，前端就得记住"传了这个参数才有那个字段"。
 */
@RestController
@RequestMapping("/knowledge/agent")
public class StageKnowledgeController {

    private final StageKnowledgeService service;

    public StageKnowledgeController(StageKnowledgeService service) {
        this.service = service;
    }

    /**
     * 首页推荐（默认 3 条）。
     *
     * @param limit 要几条，1~3
     */
    @GetMapping("/recommend")
    public R<StageKnowledgeVO> recommend(@RequestParam(required = false) Integer limit) {
        return R.ok(service.recommend(limit, false));
    }

    /**
     * 「更多」抽屉：同一套排序，但给更长的列表，且不含首页已经展示的那几条。
     */
    @GetMapping("/more")
    public R<StageKnowledgeVO> more() {
        return R.ok(service.recommend(null, true));
    }
}