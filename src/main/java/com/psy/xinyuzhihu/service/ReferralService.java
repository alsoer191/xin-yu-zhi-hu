package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.psy.xinyuzhihu.common.AppTime;
import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.datascope.Scope;
import com.psy.xinyuzhihu.datascope.ScopeHelper;
import com.psy.xinyuzhihu.dto.ReferralDTO;
import com.psy.xinyuzhihu.entity.PsychBooking;
import com.psy.xinyuzhihu.entity.PsychReferral;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.WarningRecord;
import com.psy.xinyuzhihu.mapper.PsychBookingMapper;
import com.psy.xinyuzhihu.mapper.PsychReferralMapper;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.mapper.WarningRecordMapper;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.vo.ReferralVO;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;

/**
 * 高危学生推送（任务11 的工作流：辅导员 → 心理老师）。
 *
 * <h3>这条工作流为什么必须有一张自己的表</h3>
 *
 * <p>任务书说的是"辅导员把高危学生**推给**心理老师"，然后"辅导员只管普通学生，
 * 不再碰高危"。这句话落到数据上，心理老师能看到的名单就**不是**按学院年级切的，
 * 而是一条条指派关系。整套系统里唯一现成的指派载体是工单上的 REFERRAL 干预记录，
 * 但那是写给辅导员自己的流水（"我转了介"），没有"老师在不在跟"的状态可言。
 *
 * <p>所以单独一张 {@code psych_referral}：它挂在工单上（有风险依据），
 * 带着自己的生命周期（待处理 → 跟进中 → 已结案/已退回），
 * 并且可以关联学生后来真的约上的那一笔。
 *
 * <h3>"推给谁"：不选人</h3>
 *
 * <p>{@code psych_id} 允许为 NULL，含义是"全体心理老师都能接"。
 * 推送时不强制选人，是因为辅导员并不知道今天谁在岗；强制选人只会得到
 * 一个随手点的人，而那个人可能一周都不在学校。谁先点开谁接走 ——
 * 这是 {@link #claim} 的全部逻辑。
 */
@Service
public class ReferralService {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final Random RANDOM = new Random();

    private final PsychReferralMapper referralMapper;
    private final WarningRecordMapper warningMapper;
    private final SysUserMapper userMapper;
    private final PsychBookingMapper bookingMapper;

    public ReferralService(PsychReferralMapper referralMapper,
                           WarningRecordMapper warningMapper,
                           SysUserMapper userMapper,
                           PsychBookingMapper bookingMapper) {
        this.referralMapper = referralMapper;
        this.warningMapper = warningMapper;
        this.userMapper = userMapper;
        this.bookingMapper = bookingMapper;
    }

    // ── 辅导员侧 ────────────────────────────────────────────────────────────

    /**
     * 辅导员把一条工单推给心理老师。
     *
     * <p>三道校验，都必要：
     * <ol>
     *   <li><b>工单必须在自己的范围内</b> —— 用 {@link ScopeHelper#applyToWarning} 复核，
     *       否则任何辅导员改一下工单号就能把别人学院的学生推出去（虽然推出去也只是推送，
     *       但推送的内容包含风险等级与学生姓名，是数据披露）；</li>
     *   <li><b>工单必须是高危或危机</b> —— 任务书说"把**高危**学生推给心理老师"。
     *       允许推一个 NONE 的工单，等于让心理老师去处理"其实没什么事"的学生，
     *       而中心的排班是稀缺资源；</li>
     *   <li><b>同一张工单只能推一次</b> —— 由 {@code uk_warning} 保证，
     *       抓到重复键就翻译成"这条工单已经推送过了"。</li>
     * </ol>
     */
    @Transactional
    public ReferralVO push(LoginUser me, Long warningId, ReferralDTO dto) {
        Scope scope = Scope.of(me);
        LambdaQueryWrapper<WarningRecord> wrapper = Wrappers.<WarningRecord>lambdaQuery()
                .eq(WarningRecord::getId, warningId);
        ScopeHelper.applyToWarning(wrapper, scope);
        WarningRecord warning = warningMapper.selectOne(wrapper);
        if (warning == null) {
            // 越权与不存在都报同一个 404：区分开会暴露"这张工单存在、但不在你范围里"
            throw new BizException("这条工单不存在，或者不在你分管的范围内");
        }
        if (!"CRISIS".equals(warning.getRiskLevel()) && !"HIGH".equals(warning.getRiskLevel())) {
            throw new BizException("只有高危或危机工单需要推给心理老师；普通预警请继续跟进");
        }

        PsychReferral referral = new PsychReferral();
        referral.setReferralNo(nextNo());
        referral.setWarningId(warning.getId());
        referral.setStudentId(warning.getUserId());
        referral.setCounselorId(me.getId());
        referral.setPsychId(null);
        referral.setRiskLevel(warning.getRiskLevel());
        referral.setReason(dto == null ? null : trim(dto.getReason()));
        referral.setStatus(PsychReferral.STATUS_PENDING);
        try {
            referralMapper.insert(referral);
        } catch (DuplicateKeyException e) {
            throw new BizException("这条工单已经推送过了，不用重复推");
        }
        // 推送成功后把学生的最新预约挂上来（他可能早就自己约过）
        attachLatestBooking(referral);
        return toVO(referral, me);
    }

    /** 我做过的推送（辅导员）。按时间倒序，最多 100 条 */
    public List<ReferralVO> mineAsCounselor(Long counselorId) {
        List<PsychReferral> list = referralMapper.selectList(
                Wrappers.<PsychReferral>lambdaQuery()
                        .eq(PsychReferral::getCounselorId, counselorId)
                        .orderByDesc(PsychReferral::getId)
                        .last("LIMIT 100"));
        return decorate(list, null);
    }

    /**
     * 某条工单的推送状态（辅导员在看板上判断"要不要再催一下"）。
     *
     * <p>返回 null 表示还没推过 —— 前端据此决定按钮显示"推给心理老师"还是"已推送"。
     */
    public ReferralVO ofWarning(Long warningId) {
        PsychReferral referral = referralMapper.selectOne(
                Wrappers.<PsychReferral>lambdaQuery().eq(PsychReferral::getWarningId, warningId));
        if (referral == null) {
            return null;
        }
        return toVO(referral, null);
    }

    // ── 心理老师侧 ──────────────────────────────────────────────────────────

    /**
     * 我手上的推送单。
     *
     * <p>取两类：**指派给我的** 以及 **还没人接的**（psych_id 为 NULL）。
     * 后者出现在待处理里是刻意的 —— 那就是"公海"，先到先得。
     *
     * <p>⚠️ 排序**不能**写 {@code orderByAsc(PsychReferral::getStatus)}：
     * 状态存的是字符串，字典序是 {@code following < pending < rejected < resolved}，
     * 而真正要的语义是"跟着的 + 待处理的在前，结案的在后"。
     * 实测这个错法会让排行榜里的 resolved 单把 pending 挤出 LIMIT 200 ——
     * 表现就是"刚推过来的单老师看不到，但点 id 又能操作"。
     * 所以用 CASE 显式排序，并且把 LIMIT 放宽到 500。
     */
    public List<ReferralVO> mineAsPsych(Long psychId) {
        List<PsychReferral> list = referralMapper.selectList(
                Wrappers.<PsychReferral>lambdaQuery()
                        .and(w -> w.eq(PsychReferral::getPsychId, psychId)
                                .or().isNull(PsychReferral::getPsychId))
                        .last("ORDER BY CASE status WHEN 'pending' THEN 0 WHEN 'following' THEN 1 ELSE 2 END,"
                                + " id DESC LIMIT 500"));
        return decorate(list, psychId);
    }

    /**
     * 接走一条推送单（"谁先点开谁接走"）。
     *
     * <p>用一条带条件的 UPDATE 而不是 select → set → update：两个人同时点的时候，
     * 后一个的 WHERE 里 psych_id 已经不为 NULL，受影响行数为 0，立刻知道自己慢了一步。
     */
    @Transactional
    public ReferralVO claim(Long psychId, Long referralId) {
        PsychReferral referral = requireVisiblePsych(psychId, referralId);
        if (!PsychReferral.STATUS_PENDING.equals(referral.getStatus())) {
            throw new BizException("这条推送单已经不在待处理里了");
        }
        if (referral.getPsychId() != null && !referral.getPsychId().equals(psychId)) {
            throw new BizException("这条推送单已经由另一位老师接走了");
        }
        int affected;
        if (referral.getPsychId() == null) {
            affected = referralMapper.update(null, Wrappers.<PsychReferral>lambdaUpdate()
                    .set(PsychReferral::getPsychId, psychId)
                    .set(PsychReferral::getStatus, PsychReferral.STATUS_FOLLOWING)
                    .eq(PsychReferral::getId, referralId)
                    .isNull(PsychReferral::getPsychId));
        } else {
            affected = referralMapper.update(null, Wrappers.<PsychReferral>lambdaUpdate()
                    .set(PsychReferral::getStatus, PsychReferral.STATUS_FOLLOWING)
                    .eq(PsychReferral::getId, referralId)
                    .eq(PsychReferral::getPsychId, psychId)
                    .eq(PsychReferral::getStatus, PsychReferral.STATUS_PENDING));
        }
        if (affected == 0) {
            throw new BizException("这条推送单刚刚已被处理，刷新看看最新状态");
        }
        return toVO(requireVisiblePsych(psychId, referralId), null);
    }

    /** 更新跟进进度（不动状态） */
    @Transactional
    public ReferralVO progress(Long psychId, Long referralId, ReferralDTO dto) {
        requireOwned(psychId, referralId);
        referralMapper.update(null, Wrappers.<PsychReferral>lambdaUpdate()
                .set(PsychReferral::getProgress, trim(dto.getProgress()))
                .eq(PsychReferral::getId, referralId));
        return toVO(requireVisiblePsych(psychId, referralId), null);
    }

    /** 结案 / 退回。两者都走同一条收口路径，只是目标状态不同 */
    @Transactional
    public ReferralVO finish(Long psychId, Long referralId, boolean resolved, ReferralDTO dto) {
        requireOwned(psychId, referralId);
        String target = resolved ? PsychReferral.STATUS_RESOLVED : PsychReferral.STATUS_REJECTED;
        int affected = referralMapper.update(null, Wrappers.<PsychReferral>lambdaUpdate()
                .set(PsychReferral::getStatus, target)
                .set(PsychReferral::getHandleNote, trim(dto == null ? null : dto.getNote()))
                .set(PsychReferral::getHandleTime, AppTime.now())
                .eq(PsychReferral::getId, referralId)
                .eq(PsychReferral::getPsychId, psychId)
                .in(PsychReferral::getStatus, PsychReferral.ACTIVE));
        if (affected == 0) {
            throw new BizException("这条推送单已经被处理过，刷新看看最新状态");
        }
        return toVO(requireVisiblePsych(psychId, referralId), null);
    }

    /**
     * 心理老师端工作台的几个数。
     *
     * <p>只有三个，都是老师真的会用到的：还剩几条没开始、手上有几条在跟、
     * 本周（周一起算）结了几条。**不做**"总量/完成率"这类指标 ——
     * 心理咨询的完成率不该被当成产能去考核，做出来就会有人去看。
     */
    public Map<String, Object> psychOverview(Long psychId) {
        List<PsychReferral> all = referralMapper.selectList(
                Wrappers.<PsychReferral>lambdaQuery()
                        .and(w -> w.eq(PsychReferral::getPsychId, psychId)
                                .or().isNull(PsychReferral::getPsychId)));

        long pending = all.stream().filter(r -> PsychReferral.STATUS_PENDING.equals(r.getStatus())).count();
        long following = all.stream().filter(r -> PsychReferral.STATUS_FOLLOWING.equals(r.getStatus())
                && Objects.equals(r.getPsychId(), psychId)).count();

        LocalDateTime weekStart = AppTime.today().with(java.time.DayOfWeek.MONDAY).atStartOfDay();
        long resolvedThisWeek = all.stream()
                .filter(r -> PsychReferral.STATUS_RESOLVED.equals(r.getStatus()))
                .filter(r -> Objects.equals(r.getPsychId(), psychId))
                .filter(r -> r.getHandleTime() != null && !r.getHandleTime().isBefore(weekStart))
                .count();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pending", pending);
        out.put("following", following);
        out.put("resolvedThisWeek", resolvedThisWeek);
        return out;
    }

    // ── 内部 ────────────────────────────────────────────────────────────────

    /** 心理老师能看到的行：指派给自己，或还没人接 */
    private PsychReferral requireVisiblePsych(Long psychId, Long referralId) {
        PsychReferral referral = referralMapper.selectById(referralId);
        if (referral == null) {
            throw new BizException("这条推送单不存在");
        }
        if (referral.getPsychId() != null && !referral.getPsychId().equals(psychId)) {
            throw BizException.forbidden("这条推送单已经由另一位老师负责");
        }
        return referral;
    }

    /** 改状态类操作必须真的是"我的"：公海单得先 claim 才能结案 */
    private void requireOwned(Long psychId, Long referralId) {
        PsychReferral referral = requireVisiblePsych(psychId, referralId);
        if (referral.getPsychId() == null) {
            throw new BizException("先「接单」再记录跟进情况");
        }
        if (!referral.isActive()) {
            throw new BizException("这条推送单已经结案了");
        }
    }

    /** 学生最新一笔活跃预约，挂到推送单上 */
    private void attachLatestBooking(PsychReferral referral) {
        List<PsychBooking> recent = bookingMapper.recentOfStudent(referral.getStudentId(), 5);
        PsychBooking active = recent.stream()
                .filter(PsychBooking::isActive)
                .findFirst()
                .orElse(null);
        if (active != null) {
            referralMapper.update(null, Wrappers.<PsychReferral>lambdaUpdate()
                    .set(PsychReferral::getBookingId, active.getId())
                    .eq(PsychReferral::getId, referral.getId()));
            referral.setBookingId(active.getId());
        }
    }

    private List<ReferralVO> decorate(List<PsychReferral> list, Long psychId) {
        if (list.isEmpty()) {
            return List.of();
        }
        // ⚠️ 四个外键（student_id / counselor_id / psych_id / booking_id）**每一列都可能是 NULL**。
        //    2026-11-10 线上连续两次事故都出在这里：
        //      第一次 filter 掉了 psych_id，忘了 counselor_id ——
        //        凡是心理老师自己建的单（counselor_id 为 NULL）一旦有人接单，
        //        `GET /referral/mine` 就 NPE 500，表现是"老师那边一条推送单都看不到"；
        //      第二次修完之后在 :335 换成 `counselors.get(null)` ——
        //        Collectors.toMap 出来的 Map 是 `Map.of` 派生的（immutable），
        //        get(null) 直接抛 NPE（JDK 的 immutable Map 显式禁止 null 键）。
        //    ✅ 所以这里用 HashMap + merge，**不用 Collectors.toMap**：
        //      HashMap.get(null) 返回 null，isNull 的推送单自然落到 else 分支。
        //    ✅ 比"记得过滤 null"更稳的写法是：**查之前先把 NULL 滤掉，查之后用 HashMap.get 兜住 null**。
        Map<Long, SysUser> students = usersOf(list.stream().map(PsychReferral::getStudentId).toList());
        Map<Long, SysUser> counselors =
                usersOf(list.stream().map(PsychReferral::getCounselorId).filter(Objects::nonNull).distinct().toList());
        Map<Long, SysUser> psychs =
                usersOf(list.stream().map(PsychReferral::getPsychId).filter(Objects::nonNull).distinct().toList());
        Map<Long, PsychBooking> bookings = bookingsOf(
                list.stream().map(PsychReferral::getBookingId).filter(Objects::nonNull).distinct().toList());

        List<ReferralVO> out = new ArrayList<>(list.size());
        for (PsychReferral r : list) {
            ReferralVO vo = base(r, students.get(r.getStudentId()));
            SysUser counselor = counselors.get(r.getCounselorId());
            vo.setCounselorName(counselor == null ? null : counselor.getRealName());
            vo.setCounselorPhone(counselor == null ? null : counselor.getPhone());
            vo.setCounselorCollege(counselor == null ? null : counselor.getCollege());
            SysUser psych = psychs.get(r.getPsychId());
            vo.setPsychName(psych == null ? null : psych.getRealName());
            PsychBooking booking = bookings.get(r.getBookingId());
            if (booking != null) {
                vo.setBookingLabel(labelOf(booking));
                vo.setBookingStatusText(bookingStatusTextOf(booking.getStatus()));
            }
            vo.setCanHandle(psychId != null && r.isActive()
                    && (r.getPsychId() == null || r.getPsychId().equals(psychId)));
            out.add(vo);
        }
        return out;
    }

    private ReferralVO toVO(PsychReferral r, LoginUser viewer) {
        Map<Long, SysUser> students = usersOf(List.of(r.getStudentId()));
        ReferralVO vo = base(r, students.get(r.getStudentId()));
        if (r.getCounselorId() != null) {
            Map<Long, SysUser> counselors = usersOf(List.of(r.getCounselorId()));
            SysUser c = counselors.get(r.getCounselorId());
            vo.setCounselorName(c == null ? null : c.getRealName());
            vo.setCounselorPhone(c == null ? null : c.getPhone());
            vo.setCounselorCollege(c == null ? null : c.getCollege());
        }
        if (r.getPsychId() != null) {
            Map<Long, SysUser> psychs = usersOf(List.of(r.getPsychId()));
            SysUser p = psychs.get(r.getPsychId());
            vo.setPsychName(p == null ? null : p.getRealName());
        }
        if (r.getBookingId() != null) {
            Map<Long, PsychBooking> bookings = bookingsOf(List.of(r.getBookingId()));
            PsychBooking booking = bookings.get(r.getBookingId());
            if (booking != null) {
                vo.setBookingLabel(labelOf(booking));
                vo.setBookingStatusText(bookingStatusTextOf(booking.getStatus()));
            }
        }
        if (viewer != null && "psych".equals(viewer.getRole())) {
            vo.setCanHandle(r.isActive()
                    && (r.getPsychId() == null || r.getPsychId().equals(viewer.getId())));
        }
        return vo;
    }

    private ReferralVO base(PsychReferral r, SysUser student) {
        ReferralVO vo = new ReferralVO();
        vo.setId(r.getId());
        vo.setReferralNo(r.getReferralNo());
        vo.setWarningId(r.getWarningId());
        vo.setStudentId(r.getStudentId());
        vo.setCounselorId(r.getCounselorId());
        vo.setPsychId(r.getPsychId());
        vo.setRiskLevel(r.getRiskLevel());
        vo.setReason(r.getReason());
        vo.setStatus(r.getStatus());
        vo.setStatusText(ReferralVO.statusTextOf(r.getStatus()));
        vo.setProgress(r.getProgress());
        vo.setHandleNote(r.getHandleNote());
        vo.setHandleTime(r.getHandleTime());
        vo.setCreateTime(r.getCreateTime());
        vo.setBookingId(r.getBookingId());
        if (student != null) {
            vo.setStudentName(student.getRealName());
            vo.setStudentNo(student.getStudentNo());
            vo.setCollege(student.getCollege());
            vo.setGrade(student.getGrade());
            vo.setClassName(student.getClassName());
        }
        if (r.isActive() && r.getCreateTime() != null) {
            long days = Duration.between(r.getCreateTime(), LocalDateTime.now()).toDays();
            vo.setWaitingDays(Math.max(0, days));
        }
        return vo;
    }

    private Map<Long, SysUser> usersOf(Collection<Long> ids) {
        List<Long> clean = distinct(ids);
        if (clean.isEmpty()) {
            return new HashMap<>();
        }
        Map<Long, SysUser> out = new HashMap<>(clean.size());
        for (SysUser u : userMapper.selectBatchIds(clean)) {
            out.put(u.getId(), u);
        }
        return out;
    }

    private Map<Long, PsychBooking> bookingsOf(Collection<Long> ids) {
        List<Long> clean = distinct(ids);
        if (clean.isEmpty()) {
            return new HashMap<>();
        }
        Map<Long, PsychBooking> out = new HashMap<>(clean.size());
        for (PsychBooking b : bookingMapper.selectBatchIds(clean)) {
            out.put(b.getId(), b);
        }
        return out;
    }

    /**
     * 去重并剔除 null，给所有 {@code xxxOf(...)} 查询用。
     *
     * <p>⚠️ 这里**绝不能**换成 {@code List.of()} / {@code Map.of()}：
     * 2026-11-10 线上事故 —— {@code decorate()} 里查完之后 {@code counselors.get(null)}，
     * 而空 map 若来自 {@code Map.of()}（JDK 的不可变实现）遇到 null 键会**直接抛 NPE**，
     * 而不是像 HashMap 那样返回 null。表现是"心理老师一接单，推送列表整个 500"。
     *
     * <p>返回值是可变 ArrayList 的派生只读视图，仅供 selectBatchIds 消费。
     */
    private static List<Long> distinct(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return new ArrayList<>();
        }
        return ids.stream().filter(Objects::nonNull).distinct().toList();
    }

    private static String labelOf(PsychBooking b) {
        String wd = switch (b.getSlotDate().getDayOfWeek()) {
            case MONDAY -> "周一";
            case TUESDAY -> "周二";
            case WEDNESDAY -> "周三";
            case THURSDAY -> "周四";
            case FRIDAY -> "周五";
            case SATURDAY -> "周六";
            case SUNDAY -> "周日";
        };
        return "%s %s %s-%s".formatted(wd, b.getSlotDate(),
                String.valueOf(b.getStartTime()).substring(0, 5),
                String.valueOf(b.getEndTime()).substring(0, 5));
    }

    private static String bookingStatusTextOf(Integer status) {
        if (status == null) {
            return "";
        }
        return switch (status) {
            case PsychBooking.STATUS_PENDING -> "等老师确认";
            case PsychBooking.STATUS_CONFIRMED -> "已确认";
            case PsychBooking.STATUS_DONE -> "已完成";
            case PsychBooking.STATUS_CANCELLED -> "学生已取消";
            case PsychBooking.STATUS_NO_SHOW -> "未到场";
            default -> "";
        };
    }

    private static String trim(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    private static String nextNo() {
        return "PSY" + LocalDateTime.now().format(NO_FMT)
                + String.format("%04d", RANDOM.nextInt(10000));
    }
}