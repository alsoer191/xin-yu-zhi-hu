package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.PlanAskDTO;
import com.psy.xinyuzhihu.service.StaffHubService;
import com.psy.xinyuzhihu.vo.StaffHubReplyVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 总智能体助手（老师/辅导员共用）。
 *
 * <p>一个入口，三个出口：问聚合数字交给数据助手，问某位学生交给个案会诊，
 * 问它能干什么就直接回答。返回里带 {@code source}，界面据此写清
 * "这句话是全校统计还是某个人的材料"。
 *
 * <p>复用 {@link PlanAskDTO} 作为入参（只有 {@code question} 与 {@code history} 有用），
 * 不另建一个字段完全相同的 DTO —— 但这也意味着 {@code limit} / {@code exclude}
 * 会被传进来又被忽略，所以下面显式说明一次。
 */
@RestController
@RequestMapping("/ai/hub")
public class StaffHubController {

    private final StaffHubService staffHubService;

    public StaffHubController(StaffHubService staffHubService) {
        this.staffHubService = staffHubService;
    }

    /**
     * 问总助手。
     *
     * <p>入参里只认 {@code question} 与 {@code history}；{@code limit} / {@code exclude}
     * 是学生端方案智能体的字段，这里忽略。
     */
    @PostMapping("/ask")
    public R<StaffHubReplyVO> ask(@Valid @RequestBody PlanAskDTO dto) {
        return R.ok(staffHubService.ask(dto.getQuestion(), dto.getHistory()));
    }
}