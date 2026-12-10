package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.ReferralDTO;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.service.ReferralService;
import com.psy.xinyuzhihu.vo.ReferralVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 高危学生推送（任务11）。
 *
 * <p>辅导员与心理老师**共用同一组 URL**，靠服务层按角色区分动作：
 * <ul>
 *   <li>辅导员：{@code POST /referral?warningId=} 推出去，{@code GET /referral/mine} 看我推的；</li>
 *   <li>心理老师：{@code GET /referral/mine} 看推给我的，claim / progress / finish 处理。</li>
 * </ul>
 * 为什么不拆成 /counselor/referral 与 /psych/referral：两者的校验都在服务层
 * （工单范围 vs 推送单归属），URL 拆开只多一层转发，判定还要再写一遍。
 *
 * <p>⚠️ 端点放在根路径下而不是 /psych/** 或 /counselor/** 下面，
 * 是因为那两个前缀在 SecurityConfig 里各自被一个角色锁死了 ——
 * 挂到任何一个下面，另一边就进不来。这里是显式两角色白名单。
 */
@RestController
@RequestMapping("/referral")
public class ReferralController {

    private final ReferralService referralService;

    public ReferralController(ReferralService referralService) {
        this.referralService = referralService;
    }

    /** 辅导员：把一条高危工单推给心理老师 */
    @PostMapping
    public R<ReferralVO> push(@RequestParam Long warningId,
                              @Valid @RequestBody(required = false) ReferralDTO dto) {
        return R.ok(referralService.push(SecurityUtils.getLoginUser(), warningId, dto));
    }

    /**
     * 我推出去的（辅导员）/ 推给我的（心理老师）。
     *
     * <p>同一个 URL 两种含义，看角色。做成一个方法而不是两个，
     * 是因为前端两端的列表长得几乎一样，字段也同一套 {@link ReferralVO}。
     */
    @GetMapping("/mine")
    public R<List<ReferralVO>> mine() {
        LoginUser me = SecurityUtils.getLoginUser();
        if ("psych".equalsIgnoreCase(me.getRole())) {
            return R.ok(referralService.mineAsPsych(me.getId()));
        }
        return R.ok(referralService.mineAsCounselor(me.getId()));
    }

    /** 某条工单的推送状态；没推过返回 null（前端据 null 决定按钮文案） */
    @GetMapping("/by-warning/{warningId}")
    public R<ReferralVO> byWarning(@PathVariable Long warningId) {
        return R.ok(referralService.ofWarning(warningId));
    }

    /** 心理老师：工作台三个数 */
    @GetMapping("/overview")
    public R<Map<String, Object>> overview() {
        return R.ok(referralService.psychOverview(SecurityUtils.getUserId()));
    }

    /** 心理老师：接单 */
    @PostMapping("/{id}/claim")
    public R<ReferralVO> claim(@PathVariable Long id) {
        return R.ok(referralService.claim(SecurityUtils.getUserId(), id));
    }

    /** 心理老师：记录跟进进度 */
    @PostMapping("/{id}/progress")
    public R<ReferralVO> progress(@PathVariable Long id, @Valid @RequestBody ReferralDTO dto) {
        return R.ok(referralService.progress(SecurityUtils.getUserId(), id, dto));
    }

    /** 心理老师：结案 */
    @PostMapping("/{id}/resolve")
    public R<ReferralVO> resolve(@PathVariable Long id, @Valid @RequestBody(required = false) ReferralDTO dto) {
        return R.ok(referralService.finish(SecurityUtils.getUserId(), id, true, dto));
    }

    /** 心理老师：退回（不属于需要中心介入的情况） */
    @PostMapping("/{id}/reject")
    public R<ReferralVO> reject(@PathVariable Long id, @Valid @RequestBody(required = false) ReferralDTO dto) {
        return R.ok(referralService.finish(SecurityUtils.getUserId(), id, false, dto));
    }
}