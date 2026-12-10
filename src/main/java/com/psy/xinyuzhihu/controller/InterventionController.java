package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.InterventionCloseDTO;
import com.psy.xinyuzhihu.dto.InterventionLogDTO;
import com.psy.xinyuzhihu.service.InterventionService;
import com.psy.xinyuzhihu.vo.InterventionResultVO;
import com.psy.xinyuzhihu.vo.WorkbenchVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 辅导员端：干预闭环工作台。
 *
 * <p>权限在 SecurityConfig 里限定为 {@code /intervention/**} + {@code hasRole("COUNSELOR")}。
 *
 * <h3>这三个接口构成"闭环"</h3>
 * <pre>
 *   GET  /intervention/workbench/{id}   看：工单 + 已有记录 + 服务端给出的合法下一步
 *   POST /intervention/log              做：写一条记录，状态按状态机前进
 *   POST /intervention/close            结：归档，且必然留下一条回访记录
 * </pre>
 * 缺少任何一个，"筛查 → 预警 → 干预 → 归档"这条链就断在一半：
 * 只有看板的话，看板上那些工单永远停在"待处理"，最后变成一个没人清理的列表。
 */
@RestController
@RequestMapping("/intervention")
public class InterventionController {

    private final InterventionService interventionService;

    public InterventionController(InterventionService interventionService) {
        this.interventionService = interventionService;
    }

    /**
     * 工作台首屏：{@code {warning, logs, nextStatuses}}。
     *
     * <p>{@code nextStatuses} 由服务端状态机下发（{@link com.psy.xinyuzhihu.common.AlertFlow}），
     * 前端只渲染。这样"哪些按钮该亮"与"后端真的允许什么"永远是同一份判断，
     * 不会出现"按钮亮着但点了被拒"。
     */
    @GetMapping("/workbench/{warningId}")
    public R<WorkbenchVO> workbench(@PathVariable("warningId") Long warningId) {
        return R.ok(interventionService.workbench(warningId));
    }

    /**
     * 写入一条干预记录。
     *
     * <p>{@code fromStatus}/{@code toStatus} **不接受前端指定**，由状态机算出并写进记录。
     * 允许前端指定等于把状态机的钥匙交出去：改一个字段就能把高危工单设成已结案。
     */
    @PostMapping("/log")
    public R<InterventionResultVO> addLog(@Valid @RequestBody InterventionLogDTO dto) {
        return R.ok(interventionService.addLog(dto), "干预记录已保存");
    }

    /**
     * 结案归档。
     *
     * <p>高危/危机不能从"待处理"直接结案 —— {@code AlertFlow.canClose} 会拒绝并给出
     * 可读的原因。前端的按钮置灰只是提示，真正的拦截在这里。
     */
    @PostMapping("/close")
    public R<InterventionResultVO> close(@Valid @RequestBody InterventionCloseDTO dto) {
        return R.ok(interventionService.close(dto), "已结案归档");
    }
}
