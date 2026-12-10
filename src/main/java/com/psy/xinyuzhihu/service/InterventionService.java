package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.psy.xinyuzhihu.common.AlertFlow;
import com.psy.xinyuzhihu.common.AppTime;
import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.dto.InterventionCloseDTO;
import com.psy.xinyuzhihu.dto.InterventionLogDTO;
import com.psy.xinyuzhihu.entity.InterventionLog;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.WarningRecord;
import com.psy.xinyuzhihu.mapper.InterventionLogMapper;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.mapper.WarningRecordMapper;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.vo.InterventionLogVO;
import com.psy.xinyuzhihu.vo.InterventionResultVO;
import com.psy.xinyuzhihu.vo.WarningVO;
import com.psy.xinyuzhihu.vo.WorkbenchVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 干预闭环：工作台聚合、写干预记录、结案归档。
 *
 * <h3>状态流转的钥匙在服务端</h3>
 * <p>{@code from_status}/{@code to_status} 由 {@link AlertFlow} 算出来写进记录，
 * **请求体里没有这两个字段**（见 {@link InterventionLogDTO}）。允许前端指定
 * 等于把状态机的钥匙交出去：改一个字段就能把高危工单直接设成已结案，
 * 而页面上看起来一切正常。工作台里那个「直接请求结案」的演示按钮就是用来证明
 * 这条线拦在后端的。
 *
 * <h3>范围复核</h3>
 * <p>每一次读写都先过 {@link AlertService#requireScoped}：工作台按工单号访问，
 * 而工单号是自增的 —— 不复核的话，把 URL 里的 12 改成 13 就能看到别人的学生。
 */
@Service
public class InterventionService {

    /** 结案时没写说明就落的默认文案（与 mock 逐字一致） */
    private static final String DEFAULT_CLOSE_REMARK = "情况稳定，予以结案归档。";

    private final WarningRecordMapper warningMapper;
    private final InterventionLogMapper logMapper;
    private final SysUserMapper sysUserMapper;
    private final AlertService alertService;

    public InterventionService(WarningRecordMapper warningMapper,
                               InterventionLogMapper logMapper,
                               SysUserMapper sysUserMapper,
                               AlertService alertService) {
        this.warningMapper = warningMapper;
        this.logMapper = logMapper;
        this.sysUserMapper = sysUserMapper;
        this.alertService = alertService;
    }

    // ── 工作台 ──────────────────────────────────────────────────────────────

    /**
     * 工作台首屏：{@code {warning, logs, nextStatuses}}。
     *
     * <p>三块一次取回，拆成三个接口会让首屏出现"表头有了、时间轴还在转"的
     * 半截状态，而辅导员在这一页上的操作是有时限的。
     */
    public WorkbenchVO workbench(Long warningId) {
        WarningRecord warning = alertService.requireScoped(warningId);
        return WorkbenchVO.of(toWarningVO(warning), logsOf(warningId),
                AlertFlow.nextStatusesOf(warning.getStatus()));
    }

    // ── 写记录 ──────────────────────────────────────────────────────────────

    /**
     * 写入一条干预记录，并按状态机推进工单状态。
     *
     * <p>{@code @Transactional}：记录与状态必须一起落。只写进一半的后果是
     * 时间轴上有了一条"首次接触"，工单却还停在待处理 —— 值班表上它会继续
     * 算作"没人碰过"，直到超时。
     */
    @Transactional
    public InterventionResultVO addLog(InterventionLogDTO dto) {
        WarningRecord warning = alertService.requireScoped(dto.getWarningId());
        if (AlertFlow.CLOSED.equals(warning.getStatus())) {
            throw new BizException("工单已结案，无法继续添加记录");
        }

        String logType = normalizeLogType(dto.getLogType());
        String fromStatus = warning.getStatus();
        String toStatus = AlertFlow.afterLog(fromStatus, logType);

        LoginUser me = SecurityUtils.getLoginUser();
        LocalDateTime now = AppTime.now();

        InterventionLog log = new InterventionLog();
        log.setWarningId(warning.getId());
        log.setCounselorId(me.getId());
        log.setLogType(logType);
        log.setContent(dto.getContent().trim());
        log.setTarget(trimToNull(dto.getTarget()));
        // 实际接触时间可以早于录入时间（事后补记），所以它可填；
        // 不填时取录入时刻 —— 该列在库里可空且无默认值，必须显式给
        log.setContactTime(dto.getContactTime() != null ? dto.getContactTime() : now);
        log.setFromStatus(fromStatus);
        log.setToStatus(toStatus);
        log.setCreateTime(now);
        logMapper.insert(log);

        applyTransition(warning, toStatus, me.getId());

        return InterventionResultVO.of(InterventionLogVO.of(log, me.getRealName()), toWarningVO(warning));
    }

    // ── 结案 ────────────────────────────────────────────────────────────────

    /**
     * 结案归档。
     *
     * <p>两条规则，都在服务端：
     * <ol>
     *   <li>高危/危机**不能从"待处理"直接结案**（{@link AlertFlow#canClose}）——
     *       一张危机工单在没有任何干预记录的情况下被关掉，闭环就断在最需要留痕的那一步；</li>
     *   <li>结案**必然**留下一条 FOLLOWUP 记录。否则时间轴上只会看到"状态变成了已结案"，
     *       却没有任何一条说明是谁在什么时候关的 —— 那正是闭环最该防的空洞。</li>
     * </ol>
     */
    @Transactional
    public InterventionResultVO close(InterventionCloseDTO dto) {
        WarningRecord warning = alertService.requireScoped(dto.getWarningId());
        if (!AlertFlow.canClose(warning.getStatus(), warning.getRiskLevel())) {
            throw new BizException(
                    AlertFlow.closeRejectionReason(warning.getStatus(), warning.getRiskLevel()));
        }

        LoginUser me = SecurityUtils.getLoginUser();
        LocalDateTime now = AppTime.now();
        String remark = trimToNull(dto.getSummary());

        InterventionLog log = new InterventionLog();
        log.setWarningId(warning.getId());
        log.setCounselorId(me.getId());
        log.setLogType(AlertFlow.FOLLOWUP);
        log.setContent(remark != null ? remark : DEFAULT_CLOSE_REMARK);
        log.setContactTime(now);
        log.setFromStatus(warning.getStatus());
        log.setToStatus(AlertFlow.CLOSED);
        log.setCreateTime(now);
        logMapper.insert(log);

        warning.setStatus(AlertFlow.CLOSED);
        warning.setCloseTime(now);
        warning.setCloseRemark(remark);
        applyTransition(warning, AlertFlow.CLOSED, me.getId());

        // 与 mock 一致：结案响应只回 warning。那条 FOLLOWUP 记录下一次
        // 拉工作台时会出现在 logs 里，不在这里回。
        return InterventionResultVO.of(null, toWarningVO(warning));
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    /**
     * 落状态、记处理人。
     *
     * <p>{@code handler_id} 记的是**当前处理人**：首次写记录或结案时置为操作者。
     * 已经有人接手过的工单不因第二个人写记录而改归属 —— 追责要看的是"谁接的"，
     * 而不是"谁最后补了一句"。updateById 的填充策略会顺手更新 update_time。
     */
    private void applyTransition(WarningRecord warning, String toStatus, Long operatorId) {
        warning.setStatus(toStatus);
        if (warning.getHandlerId() == null) {
            warning.setHandlerId(operatorId);
        }
        warningMapper.updateById(warning);
    }

    /**
     * 记录类型规范化。
     *
     * <p>空值按 TALK 处理（与 mock 一致：前端默认选中的就是谈心谈话）。
     * **未知类型则直接拒绝**，不像 mock 那样原样存下去：前端的
     * {@code LOG_TYPE_TEXT[logType]} 查不到就是 undefined，时间轴上会渲染出
     * 一个没有标题、没有图标的空节点 —— 一个坏值变成一次静默的显示事故，
     * 不如在写入时就报错。
     */
    private static String normalizeLogType(String logType) {
        if (!StringUtils.hasText(logType)) {
            return AlertFlow.TALK;
        }
        String type = logType.trim().toUpperCase();
        if (!AlertFlow.isLogType(type)) {
            throw new BizException("未知的干预记录类型：" + logType);
        }
        return type;
    }

    /** 某工单的全部记录（按录入时间升序），含记录人姓名 */
    private List<InterventionLogVO> logsOf(Long warningId) {
        List<InterventionLog> logs = logMapper.selectList(Wrappers.<InterventionLog>lambdaQuery()
                .eq(InterventionLog::getWarningId, warningId)
                .orderByAsc(InterventionLog::getCreateTime)
                .orderByAsc(InterventionLog::getId));
        if (logs.isEmpty()) {
            return List.of();
        }
        Map<Long, SysUser> counselors = counselorsOf(logs);
        List<InterventionLogVO> records = new ArrayList<>(logs.size());
        for (InterventionLog log : logs) {
            records.add(InterventionLogVO.of(log, counselors.get(log.getCounselorId())));
        }
        return records;
    }

    /**
     * 批查记录人姓名。
     *
     * <p>姓名取库里的真值而不是当前登录人：一条记录可能是别的辅导员（甚至
     * 已调岗、已销号的人）写的，追溯的价值恰恰在于如实显示"当时是谁写的"。
     * 取不到就留空 —— 不要用当前登录人的名字顶上，那会把历史记录写错人。
     */
    private Map<Long, SysUser> counselorsOf(Collection<InterventionLog> logs) {
        List<Long> ids = logs.stream()
                .map(InterventionLog::getCounselorId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<Long, SysUser> counselors = new LinkedHashMap<>();
        for (SysUser user : sysUserMapper.selectByIds(ids)) {
            counselors.put(user.getId(), user);
        }
        return counselors;
    }

    private WarningVO toWarningVO(WarningRecord warning) {
        SysUser student = warning.getUserId() == null
                ? null
                : sysUserMapper.selectById(warning.getUserId());
        return WarningVO.of(warning, student, AppTime.now());
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
