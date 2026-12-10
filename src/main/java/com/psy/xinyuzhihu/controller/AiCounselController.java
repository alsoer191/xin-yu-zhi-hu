package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.AiCounselDTO;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.datascope.Scope;
import com.psy.xinyuzhihu.datascope.ScopeHelper;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.service.AiCounselService;
import com.psy.xinyuzhihu.vo.AiCounselVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 老师端的 AI 个案会诊（任务11「AI管理」/ 任务9 辅导员端 AI）。
 *
 * <p>⚠️ 单独一个 Controller 而不是塞进 {@link AiController}：
 * {@code /ai/**} 在学生端是"树洞"，在老师端是"个案会诊"，
 * 权限模型完全不同（前者任何登录用户，后者只有辅导员与心理老师），
 * 混在一个类里最容易出现"加了个 permitAll 把会诊也放行了"。
 *
 * <h3>谁能看谁</h3>
 *
 * <ul>
 *   <li><b>辅导员</b>：只能看自己学院（+年级）范围内的学生 —— 与预警、干预用同一套
 *       {@link ScopeHelper}，避免"预警看不到但 AI 会诊看得到"这种越权。</li>
 *   <li><b>心理老师</b>：全校。但**只出名单不出内容** —— 名单接口返回的学生
 *       全部是他正在跟进（推送单/预约）的学生，不是全校花名册。
 *       理由见 {@link #students(String)} 的注释。</li>
 * </ul>
 */
@RestController
@RequestMapping("/ai/counsel")
public class AiCounselController {

    /** 候诊名单里最多列出的人数：老师一次能看的就是这么几个 */
    private static final int LIST_LIMIT = 50;

    private final AiCounselService counselService;
    private final SysUserMapper userMapper;
    private final com.psy.xinyuzhihu.mapper.PsychReferralMapper referralMapper;
    private final com.psy.xinyuzhihu.mapper.PsychBookingMapper bookingMapper;

    public AiCounselController(AiCounselService counselService,
                               SysUserMapper userMapper,
                               com.psy.xinyuzhihu.mapper.PsychReferralMapper referralMapper,
                               com.psy.xinyuzhihu.mapper.PsychBookingMapper bookingMapper) {
        this.counselService = counselService;
        this.userMapper = userMapper;
        this.referralMapper = referralMapper;
        this.bookingMapper = bookingMapper;
    }

    /**
     * 生成一份个案会诊。
     *
     * @param studentId 学生 userId
     * @param focus     老师想了解的问题（可空）
     */
    @PostMapping
    public R<AiCounselVO> counsel(@RequestParam Long studentId,
                                  @Valid @RequestBody(required = false) AiCounselDTO dto) {
        LoginUser me = SecurityUtils.getLoginUser();
        SysUser student = userMapper.selectById(studentId);
        if (student == null) {
            throw new BizException("这位学生不存在");
        }
        checkVisible(me, student);
        String focus = dto == null ? null : dto.getFocus();
        return R.ok(counselService.counsel(studentId, focus));
    }

    /**
     * 候诊名单：这位老师"现在可以点开会诊"的学生。
     *
     * <p>为什么心理老师这里不是全校花名册：全校 1800 多个学生一次性列出来，
     * 老师能做的只是随便点一个 —— 既没效率，也容易变成"顺手看看别人过得怎么样"。
     * 这里只返回**与他有工作关系的**学生：正在跟进的推送单 + 待处理的预约。
     *
     * <p>辅导员的名单是"管辖内、近期有风险的学生"，与预警看板同源。
     */
    @GetMapping("/students")
    public R<List<Map<String, Object>>> students(@RequestParam(required = false) String keyword) {
        LoginUser me = SecurityUtils.getLoginUser();
        boolean psych = "psych".equalsIgnoreCase(me.getRole());

        Map<Long, Map<String, Object>> out = new LinkedHashMap<>();
        if (psych) {
            // 我负责的推送单（含公海）→ 学生
            List<com.psy.xinyuzhihu.entity.PsychReferral> refs = referralMapper.selectList(
                    com.baomidou.mybatisplus.core.toolkit.Wrappers.<com.psy.xinyuzhihu.entity.PsychReferral>lambdaQuery()
                            .and(w -> w.eq(com.psy.xinyuzhihu.entity.PsychReferral::getPsychId, me.getId())
                                    .or().isNull(com.psy.xinyuzhihu.entity.PsychReferral::getPsychId))
                            .in(com.psy.xinyuzhihu.entity.PsychReferral::getStatus,
                                    com.psy.xinyuzhihu.entity.PsychReferral.ACTIVE)
                            .orderByDesc(com.psy.xinyuzhihu.entity.PsychReferral::getCreateTime)
                            .last("LIMIT " + LIST_LIMIT));
            for (var r : refs) {
                out.put(r.getStudentId(), row(r.getStudentId(), "高危推送", r.getRiskLevel(), r.getCreateTime()));
            }
            // 我的待确认预约 → 学生
            List<com.psy.xinyuzhihu.entity.PsychBooking> bks = bookingMapper.selectList(
                    com.baomidou.mybatisplus.core.toolkit.Wrappers.<com.psy.xinyuzhihu.entity.PsychBooking>lambdaQuery()
                            .eq(com.psy.xinyuzhihu.entity.PsychBooking::getPsychId, me.getId())
                            .in(com.psy.xinyuzhihu.entity.PsychBooking::getStatus,
                                    com.psy.xinyuzhihu.entity.PsychBooking.ACTIVE)
                            .orderByDesc(com.psy.xinyuzhihu.entity.PsychBooking::getCreateTime)
                            .last("LIMIT " + LIST_LIMIT));
            for (var b : bks) {
                out.putIfAbsent(b.getStudentId(), row(b.getStudentId(), "预约", null, b.getCreateTime()));
            }
        } else {
            // 辅导员：管辖内的学生，按最近预警时间倒序（没有预警的也列出来，
            // 老师可能就是想主动看看某个学生，名单太窄反而不好用）
            Scope scope = Scope.of(me);
            var q = com.baomidou.mybatisplus.core.toolkit.Wrappers.<SysUser>lambdaQuery()
                    .eq(SysUser::getRole, "student");
            ScopeHelper.applyToUser(q, scope);
            List<SysUser> users = userMapper.selectList(q.last("LIMIT 200"));
            for (SysUser u : users) {
                out.put(u.getId(), row(u.getId(), "管辖内学生", null, null));
            }
        }

        String kw = keyword == null ? "" : keyword.trim();
        List<Map<String, Object>> list = new ArrayList<>();
        List<SysUser> found = out.isEmpty() ? List.of()
                : userMapper.selectBatchIds(out.keySet());
        Map<Long, SysUser> byId = new HashMap<>();
        for (SysUser u : found) {
            byId.put(u.getId(), u);
        }
        for (Map.Entry<Long, Map<String, Object>> e : out.entrySet()) {
            SysUser u = byId.get(e.getKey());
            if (u == null) {
                continue;
            }
            Map<String, Object> m = e.getValue();
            m.put("studentName", u.getRealName());
            m.put("college", u.getCollege());
            m.put("grade", u.getGrade());
            m.put("className", u.getClassName());
            if (!kw.isEmpty() && !contains(u, kw)) {
                continue;
            }
            list.add(m);
            if (list.size() >= LIST_LIMIT) {
                break;
            }
        }
        return R.ok(list);
    }

    private static boolean contains(SysUser u, String kw) {
        return (u.getRealName() != null && u.getRealName().contains(kw))
                || (u.getStudentNo() != null && u.getStudentNo().contains(kw))
                || (u.getCollege() != null && u.getCollege().contains(kw))
                || (u.getClassName() != null && u.getClassName().contains(kw));
    }

    private static Map<String, Object> row(Long studentId, String source, String riskLevel,
                                           Object time) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("studentId", studentId);
        m.put("source", source);
        m.put("riskLevel", riskLevel);
        m.put("time", time);
        return m;
    }

    /**
     * 可见性：辅导员受 Scope 限制，心理老师看全校。
     *
     * <p>⚠️ 这里**不是** {@code ScopeHelper.applyToUser} 那种"把条件拼进 SQL"，
     * 而是先取到学生在内存里比对 —— 因为会诊是单条访问，条件拼错会静默返回空，
     * 而静默返回空比报错更难查。
     */
    private void checkVisible(LoginUser me, SysUser student) {
        if ("psych".equalsIgnoreCase(me.getRole())) {
            return;
        }
        Scope scope = Scope.of(me);
        if (scope.college() == null) {
            // fail-closed：没有学院范围的账号（配置异常）不放开任何数据
            throw BizException.forbidden("你的账号没有配置管辖学院，无法查看学生档案");
        }
        if (!Objects.equals(scope.college(), student.getCollege())) {
            throw BizException.forbidden("这位学生不在你的管辖学院内");
        }
        if (scope.grade() != null && !Objects.equals(scope.grade(), student.getGrade())) {
            throw BizException.forbidden("这位学生不在你的管辖年级内");
        }
    }
}