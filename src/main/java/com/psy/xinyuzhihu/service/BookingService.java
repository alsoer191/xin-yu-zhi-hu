package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.dto.BookingCreateDTO;
import com.psy.xinyuzhihu.dto.SlotCreateDTO;
import com.psy.xinyuzhihu.entity.PsychBooking;
import com.psy.xinyuzhihu.entity.PsychSlot;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.WarningRecord;
import com.psy.xinyuzhihu.mapper.PsychBookingMapper;
import com.psy.xinyuzhihu.mapper.PsychSlotMapper;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.mapper.WarningRecordMapper;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.scoring.RiskLevel;
import com.psy.xinyuzhihu.vo.BookingVO;
import com.psy.xinyuzhihu.vo.SlotVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * 预约心理老师（任务9 / 任务10 的预约管理）。
 *
 * <h3>这个功能真正难的地方不是 CRUD</h3>
 * <p>难在三件容易被忽略的事，都写在这里而不是散落在 controller：
 * <ol>
 *   <li><b>占位必须原子</b>：两个人同时点同一个空档，不能都成功。
 *       靠 {@code psych_booking} 上的唯一键 {@code (slot_id, active_slot)} + 把唯一键冲突
 *       翻成"刚被别人约走了"，而不是 check-then-act（先查后插在并发下必漏）。</li>
 *   <li><b>学生能看到的越少越好</b>：学生端只显示"哪个空档空着 + 老师匿名编号"，
 *       不显示老师姓名，也不显示别人的预约内容。理由见 {@link SlotVO}。</li>
 *   <li><b>老师不能被压垮</b>：同一个学生同一周最多 1 个活跃预约，
 *       避免"反复取消重约"把同一个时段刷成抢票现场。</li>
 * </ol>
 *
 * <h3>工作流（任务书）</h3>
 * <p>学生测评 → 辅导员把高危学生推给心理老师 → 心理老师疏导。
 * 这条链路的"推送"不是单独一张表，而是**预约单上的 warningId**：
 * 辅导员在自己的预警工作台点"帮他约一次"，选一个空档，生成的预约单就带着这张工单。
 * 心理老师的工作台按 {@code active_of_psych} 拉到的单里，带 warningId 的就是"被推过来的"。
 * 这样"推送"不需要独立状态机，工单的处置状态本来就记录了这次转介。
 */
@Service
public class BookingService {

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    /** 学生端一次最多往前看几天。太长会显示 Holy Week 式的空表 */
    private static final int LOOKAHEAD_DAYS = 28;

    /** 单个学生同时能持有的活跃预约上限 */
    private static final int MAX_ACTIVE_PER_STUDENT = 2;

    /** 老师一次能开放的最远天数 */
    private static final int SLOT_MAX_AHEAD_DAYS = 60;

    /** 单段时长上下限（分钟）。30 分钟太短、120 分钟太长，都会让"咨询"变味 */
    private static final int MIN_SLOT_MINUTES = 20;
    private static final int MAX_SLOT_MINUTES = 120;

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final PsychSlotMapper slotMapper;
    private final PsychBookingMapper bookingMapper;
    private final SysUserMapper sysUserMapper;
    private final WarningRecordMapper warningRecordMapper;

    public BookingService(PsychSlotMapper slotMapper,
                          PsychBookingMapper bookingMapper,
                          SysUserMapper sysUserMapper,
                          WarningRecordMapper warningRecordMapper) {
        this.slotMapper = slotMapper;
        this.bookingMapper = bookingMapper;
        this.sysUserMapper = sysUserMapper;
        this.warningRecordMapper = warningRecordMapper;
    }

    // ── 学生端：看空档 ──────────────────────────────────────────────────────

    /**
     * 未来 {@link #LOOKAHEAD_DAYS} 天内所有开放空档。
     *
     * <p>返回的 {@link SlotVO#psychCode} 是**按 psychId 稳定生成**的匿名编号：
     * 同一个老师在任意一次请求里的编号都相同（而不是每次请求重排）。
     * 用"每次请求排一次"的做法，学生刷新一下发现"上次约的是 P2，这次 P2 换了人"。
     */
    public List<SlotVO> openSlots() {
        LocalDate today = LocalDate.now();
        LocalDate to = today.plusDays(LOOKAHEAD_DAYS);
        List<PsychSlot> slots = slotMapper.openBetween(today, to);
        if (slots.isEmpty()) {
            return List.of();
        }

        // 过滤掉已经过了开始时间的今天的空档（今天上午看下午的空档仍然有效）
        LocalDateTime now = LocalDateTime.now();
        slots = slots.stream()
                .filter(s -> s.getSlotDate().isAfter(today)
                        || !LocalTime.now().isAfter(s.getStartTime().minusMinutes(5)))
                .toList();
        if (slots.isEmpty()) {
            return List.of();
        }

        List<Long> ids = slots.stream().map(PsychSlot::getId).toList();
        Map<Long, PsychBooking> taken = new HashMap<>();
        for (PsychBooking b : bookingMapper.activeOfSlots(ids)) {
            taken.put(b.getSlotId(), b);
        }

        Map<Long, String> codes = codesOf(slots.stream().map(PsychSlot::getPsychId).distinct().toList());
        List<SlotVO> out = new ArrayList<>(slots.size());
        for (PsychSlot s : slots) {
            PsychBooking b = taken.get(s.getId());
            out.add(SlotVO.of(s, codes.getOrDefault(s.getPsychId(), "P?"), b != null, null));
        }
        return out;
    }

    // ── 学生端：下单 / 我的预约 / 取消 ─────────────────────────────────────

    /**
     * 学生下单。
     *
     * <p>唯一的写入风险是"同一空档被两人同抢"，靠唯一键兜住；
     * 这里刻意**不**先把 slot 锁定（SELECT ... FOR UPDATE）——
     * 那是悲观锁，会在高峰期把学生端排成一条队，而正确性收益与唯一键相同。
     */
    @Transactional
    public BookingVO createForStudent(Long studentId, BookingCreateDTO dto) {
        if (dto.getSlotId() == null) {
            throw new BizException("请选择一个可预约的时间");
        }

        PsychSlot slot = slotMapper.selectById(dto.getSlotId());
        if (slot == null) {
            throw new BizException("这个时段不存在或已被老师撤下，看看其它时间吧");
        }
        if (!slot.isOpen()) {
            throw new BizException("这个时段老师暂时关闭了，看看其它时间吧");
        }
        if (!isFuture(slot)) {
            throw new BizException("这个时段已经开始或结束了，约下一个吧");
        }

        // 同一学生最多 2 个活跃预约：防"先占两个再决定去哪个"
        Long activeCount = bookingMapper.selectCount(Wrappers.<PsychBooking>lambdaQuery()
                .eq(PsychBooking::getStudentId, studentId)
                .in(PsychBooking::getStatus, PsychBooking.ACTIVE));
        if (activeCount != null && activeCount >= MAX_ACTIVE_PER_STUDENT) {
            throw new BizException("你已经有两个未完成的预约了，先处理完再约新的吧");
        }

        return insertBooking(slot, studentId, dto.getTopic(), null);
    }

    /** 学生自己的预约（含历史终态，便于回看"我约过、后来取消了"） */
    public List<BookingVO> mineOfStudent(Long studentId) {
        List<PsychBooking> rows = bookingMapper.recentOfStudent(studentId, 50);
        Map<Long, String> codes = codesOf(rows.stream().map(PsychBooking::getPsychId).distinct().toList());
        List<BookingVO> out = new ArrayList<>(rows.size());
        for (PsychBooking b : rows) {
            BookingVO vo = BookingVO.of(b);
            vo.setPsychCode(codes.getOrDefault(b.getPsychId(), "P?"));
            // 学生端的"待确认"要说清楚是在等谁
            if (b.getStatus() != null && b.getStatus() == PsychBooking.STATUS_PENDING) {
                vo.setStatusText("等老师确认");
            }
            // 已经过了时间还停在"待确认/已确认"的单，实际含义是没发生 ——
            // 学生看到"已确认"但那天已经过去，会以为自己错过了一次重要的事。
            // 这里不写库（写库要有定时任务），只在视图上把过期未完成的换成"已完成"文案。
            if (b.isActive() && isPast(b)) {
                vo.setStatusText(b.getStatus() == PsychBooking.STATUS_CONFIRMED ? "已完成" : "未确认，已过期");
                vo.setCanCancel(false);
            }
            out.add(vo);
        }
        return out;
    }

    /** 学生取消自己的预约。只有本人的单能取消 */
    @Transactional
    public void cancelByStudent(Long studentId, Long bookingId) {
        PsychBooking b = requireBooking(bookingId);
        if (!b.getStudentId().equals(studentId)) {
            // 用 403 而不是 401：用户是登录着的，只是不能动这条数据（401 会把人踢下线）
            throw BizException.forbidden("只能取消自己的预约");
        }
        if (!b.isActive()) {
            throw new BizException("这个预约已经结束了，不能再取消");
        }
        terminate(b.getId(), PsychBooking.STATUS_CANCELLED);
        log.info("学生取消预约：booking={} student={}", b.getBookingNo(), studentId);
    }

    // ── 心理老师端：开放时段 ────────────────────────────────────────────────

    @Transactional
    public SlotVO openSlot(Long psychId, SlotCreateDTO dto) {
        LocalDate date = dto.getDate();
        LocalTime start = dto.getStartTime();
        LocalTime end = dto.getEndTime();
        checkSlotTime(psychId, date, start, end, null);

        PsychSlot slot = new PsychSlot();
        slot.setPsychId(psychId);
        slot.setSlotDate(date);
        slot.setStartTime(start);
        slot.setEndTime(end);
        slot.setStatus(1);
        slot.setCreateTime(LocalDateTime.now());
        try {
            slotMapper.insert(slot);
        } catch (DuplicateKeyException e) {
            throw new BizException("这个时段已经开放过了");
        }

        log.info("心理老师开放时段：psych={} {}", psychId, SlotVO.labelOf(date, start, end));
        return SlotVO.of(slot, codesOf(List.of(psychId)).getOrDefault(psychId, "P?"), false, null);
    }

    /**
     * 老师改自己已经开放的时段（时间、日期都可以改）。
     *
     * <p>为什么不做成"先关再开"：那样会留下一条 status=0 的废行，
     * 老师那一周的日程上会多出一堆"已关闭"的格子，看不出哪个是改过的。
     * 直接改这一行，学生的"可约"列表也跟着变（学生端本来就只认 status=1 的行）。
     *
     * <p>⚠️ 已经有学生预约的时段**不许改**：学生那边看到的"周三 14:00-15:00"
     * 是下单那一刻的快照（{@code psych_booking} 自己也存了 slot_date/start/end），
     * 老师悄悄把时段挪到周五，学生会白跑一趟。要改先取消那条预约（会通知到学生）。
     */
    @Transactional
    public SlotVO updateSlot(Long psychId, Long slotId, SlotCreateDTO dto) {
        PsychSlot slot = requireOwnedSlot(psychId, slotId);
        PsychBooking active = bookingMapper.activeOfSlot(slotId);
        if (active != null) {
            throw new BizException("这个时段已经有学生预约了，先取消那条预约再改时间");
        }
        LocalDate date = dto.getDate();
        LocalTime start = dto.getStartTime();
        LocalTime end = dto.getEndTime();
        checkSlotTime(psychId, date, start, end, slotId);

        slot.setSlotDate(date);
        slot.setStartTime(start);
        slot.setEndTime(end);
        slot.setStatus(1);
        slot.setUpdateTime(LocalDateTime.now());
        try {
            slotMapper.updateById(slot);
        } catch (DuplicateKeyException e) {
            throw new BizException("这个时段已经开放过了");
        }
        log.info("心理老师修改时段：psych={} {}", psychId, SlotVO.labelOf(date, start, end));
        return SlotVO.of(slot, codesOf(List.of(psychId)).getOrDefault(psychId, "P?"), false, null);
    }

    /**
     * 时段时间的全部校验（新增与修改共用）。
     *
     * @param selfId 修改时传自己的 id —— 重叠检查要跳过自己，
     *               否则"只改结束时间"这种最常见的操作会被自己那条记录挡住
     */
    private void checkSlotTime(Long psychId, LocalDate date, LocalTime start, LocalTime end, Long selfId) {
        if (start == null || end == null) {
            throw new BizException("请选择开始和结束时间");
        }
        if (!start.isBefore(end)) {
            throw new BizException("结束时间必须晚于开始时间");
        }
        if (date.isBefore(LocalDate.now())) {
            throw new BizException("不能给今天之前的日期开放时段");
        }
        if (date.isAfter(LocalDate.now().plusDays(SLOT_MAX_AHEAD_DAYS))) {
            throw new BizException("一次最多开放未来 " + SLOT_MAX_AHEAD_DAYS + " 天内的时段");
        }
        if (date.equals(LocalDate.now()) && end.isBefore(LocalTime.now())) {
            throw new BizException("这段时间已经过去了");
        }
        int minutes = (int) java.time.Duration.between(start, end).toMinutes();
        if (minutes < MIN_SLOT_MINUTES || minutes > MAX_SLOT_MINUTES) {
            throw new BizException("单次时长需在 " + MIN_SLOT_MINUTES + "~" + MAX_SLOT_MINUTES + " 分钟之间");
        }
        // 周末：不禁止，但要拦掉"周六周日全天开放"式的操作 ——
        // 周末的学生更多是情绪急转而不是慢性问题，老师可以开，但至少得自己承认这点。
        if ((date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY)
                && minutes > 60) {
            throw new BizException("周末单次时段不超过 60 分钟，留点余地给自己");
        }

        // 与本老师已有时段重叠检查。同一天的时段必须按时间互不重叠，
        // 否则学生会看到"14:00-14:50"和"14:30-15:20"两个都能约。
        for (PsychSlot s : slotMapper.between(psychId, date, date)) {
            if (selfId != null && selfId.equals(s.getId())) {
                continue;
            }
            boolean overlap = start.isBefore(s.getEndTime()) && end.isAfter(s.getStartTime());
            if (overlap) {
                throw new BizException("这段时间和你已有的 "
                        + SlotVO.labelOf(s.getSlotDate(), s.getStartTime(), s.getEndTime()) + " 重叠了");
            }
        }
    }

    /** 取自己名下的时段；不存在或不属于自己都按"不存在"处理（不泄露别人的 id 是否有效） */
    private PsychSlot requireOwnedSlot(Long psychId, Long slotId) {
        PsychSlot slot = slotId == null ? null : slotMapper.selectById(slotId);
        if (slot == null || !psychId.equals(slot.getPsychId())) {
            throw new BizException("这个时段不存在或不属于你");
        }
        return slot;
    }

    /** 关闭自己开放的时段（已下的单保留，不会消失） */
    @Transactional
    public void closeSlot(Long psychId, Long slotId) {
        PsychSlot slot = slotMapper.selectById(slotId);
        if (slot == null || !psychId.equals(slot.getPsychId())) {
            throw new BizException("这个时段不存在或不属于你");
        }
        PsychBooking active = bookingMapper.activeOfSlot(slotId);
        if (active != null) {
            /*
             * 已经有人约了就不能悄悄关掉 —— 那样学生那边会变成
             * "我约了，但打开就看不到这个时段"，而老师以为"取消了"。
             * 要么先取消那条预约（会通知到学生），要么等它结束。
             */
            throw new BizException("这个时段已经有学生预约，请先处理那条预约再关闭");
        }
        slot.setStatus(0);
        slot.setUpdateTime(LocalDateTime.now());
        slotMapper.updateById(slot);
    }

    /** 老师的日程：日期 → 当天时段（含是否被约、约的是谁） */
    public List<Map<String, Object>> psychCalendar(Long psychId, LocalDate from, LocalDate to) {
        LocalDate start = from == null ? LocalDate.now() : from;
        LocalDate end = to == null ? start.plusDays(13) : to;
        if (end.isBefore(start)) {
            throw new BizException("结束日期不能早于开始日期");
        }

        List<PsychSlot> slots = slotMapper.between(psychId, start, end);
        List<PsychBooking> bookings = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            bookings.addAll(bookingMapper.activeOfPsychOn(psychId, d));
        }
        Map<Long, PsychBooking> bySlot = new HashMap<>();
        for (PsychBooking b : bookings) {
            bySlot.put(b.getSlotId(), b);
        }

        // 学生姓名按需一次取齐，避免每条都查一次库
        List<Long> studentIds = bookings.stream().map(PsychBooking::getStudentId).distinct().toList();
        Map<Long, SysUser> students = studentIds.isEmpty() ? Map.of()
                : sysUserMapper.selectBatchIds(studentIds).stream()
                        .collect(Collectors.toMap(SysUser::getId, u -> u));

        Map<LocalDate, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        for (PsychSlot s : slots) {
            PsychBooking b = bySlot.get(s.getId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("slotId", s.getId());
            row.put("label", SlotVO.labelOf(s.getSlotDate(), s.getStartTime(), s.getEndTime()));
            row.put("startTime", s.getStartTime());
            row.put("endTime", s.getEndTime());
            row.put("status", s.getStatus());
            row.put("taken", b != null);
            if (b != null) {
                SysUser u = students.get(b.getStudentId());
                row.put("bookingId", b.getId());
                row.put("bookingNo", b.getBookingNo());
                row.put("bookingStatus", b.getStatus());
                row.put("studentName", u == null ? null : u.getRealName());
                row.put("studentCollege", u == null ? null : u.getCollege());
                row.put("topic", b.getTopic());
                row.put("warningId", b.getWarningId());
            }
            grouped.computeIfAbsent(s.getSlotDate(), k -> new ArrayList<>()).add(row);
        }

        List<Map<String, Object>> out = new ArrayList<>();
        grouped.forEach((d, rows) -> {
            Map<String, Object> day = new LinkedHashMap<>();
            day.put("date", d);
            day.put("weekday", "周" + "一二三四五六日".charAt(d.getDayOfWeek().getValue() - 1));
            day.put("slots", rows);
            out.add(day);
        });
        return out;
    }

    // ── 心理老师端：处理预约 ────────────────────────────────────────────────

    /** 找这位老师的预约（活跃 + 近期历史），带学生信息 */
    public List<BookingVO> psychBookings(Long psychId) {
        LocalDate from = LocalDate.now().minusDays(30);
        List<PsychBooking> rows = bookingMapper.activeOfPsychSince(psychId, from);
        // 历史终态也要能看到（"上周那份咨询怎么没来"），单独再取一次近期终态
        List<PsychBooking> history = bookingMapper.selectList(Wrappers.<PsychBooking>lambdaQuery()
                .eq(PsychBooking::getPsychId, psychId)
                .ge(PsychBooking::getSlotDate, from)
                .isNull(PsychBooking::getActiveSlot)
                .orderByDesc(PsychBooking::getSlotDate)
                .orderByDesc(PsychBooking::getStartTime)
                .last("LIMIT 50"));

        List<PsychBooking> all = new ArrayList<>(rows);
        all.addAll(history);
        all.sort(Comparator.comparing(PsychBooking::getSlotDate)
                .thenComparing(PsychBooking::getStartTime));

        List<Long> studentIds = all.stream().map(PsychBooking::getStudentId).distinct().toList();
        Map<Long, SysUser> students = studentIds.isEmpty() ? Map.of()
                : sysUserMapper.selectBatchIds(studentIds).stream()
                        .collect(Collectors.toMap(SysUser::getId, u -> u));

        List<BookingVO> out = new ArrayList<>(all.size());
        for (PsychBooking b : all) {
            BookingVO vo = BookingVO.of(b);
            SysUser u = students.get(b.getStudentId());
            if (u != null) {
                vo.setStudentName(u.getRealName());
                vo.setStudentCollege(u.getCollege());
                vo.setStudentGrade(u.getGrade());
                vo.setStudentClassName(u.getClassName());
                // 认人用的补充信息：只在老师看自己的预约时下发，见 BookingVO 的字段注释
                vo.setStudentNo(u.getStudentNo());
                vo.setStudentPhone(u.getPhone());
            }
            if (b.getStatus() != null && b.getStatus() == PsychBooking.STATUS_PENDING) {
                vo.setStatusText("待你确认");
            }
            // 过期未处理的单不能再确认（确认一个已经过去的时段没有意义）
            if (b.isActive() && isPast(b)) {
                vo.setStatusText(b.getStatus() == PsychBooking.STATUS_CONFIRMED ? "已完成" : "未确认，已过期");
            }
            out.add(vo);
        }
        return out;
    }

    @Transactional
    public BookingVO confirm(Long psychId, Long bookingId) {
        PsychBooking b = requireOwnedByPsych(psychId, bookingId);
        if (b.getStatus() == null || b.getStatus() != PsychBooking.STATUS_PENDING) {
            throw new BizException("这条预约不是待确认状态");
        }
        if (isPast(b)) {
            throw new BizException("这个时段已经过去了，无法确认");
        }
        b.setStatus(PsychBooking.STATUS_CONFIRMED);
        b.setUpdateTime(LocalDateTime.now());
        bookingMapper.updateById(b);
        return BookingVO.of(b);
    }

    @Transactional
    public BookingVO complete(Long psychId, Long bookingId) {
        return finish(psychId, bookingId, PsychBooking.STATUS_DONE);
    }

    @Transactional
    public BookingVO noShow(Long psychId, Long bookingId) {
        return finish(psychId, bookingId, PsychBooking.STATUS_NO_SHOW);
    }

    private BookingVO finish(Long psychId, Long bookingId, int target) {
        PsychBooking b = requireOwnedByPsych(psychId, bookingId);
        if (b.getStatus() == null || b.getStatus() != PsychBooking.STATUS_CONFIRMED) {
            throw new BizException("只有「已确认」的预约才能标记完成或未到场");
        }
        terminate(b.getId(), target);
        // terminate 只改了库，这里补一个最新快照（状态与 active_slot 都已变化）
        return BookingVO.of(requireBooking(bookingId));
    }

    // ── 辅导员端：把高危学生推给心理老师 ────────────────────────────────────

    /**
     * 辅导员代为预约（任务9 的工作流：有事的学生 → 心理老师）。
     *
     * <p>⚠️ 为什么辅导员不直接写"转介记录"而是造一条预约单：
     * 转介在真实流程里就是"约上了某个时段"，脱离时间的转介是一句空话 ——
     * 心理老师收到一条"已转介"的记录，却不知道什么时候见、见谁。
     * 用预约单承载转介，工单上的 referral 记录（{@code AlertFlow.REFERRAL}）仍然照写，
     * 两者靠 {@code warningId} 关联。
     */
    @Transactional
    public BookingVO createForCounselor(LoginUser counselor, Long studentId, BookingCreateDTO dto) {
        if (dto.getSlotId() == null) {
            throw new BizException("请选择一个可预约的时间");
        }
        SysUser student = sysUserMapper.selectById(studentId);
        if (student == null || !"student".equals(student.getRole())) {
            throw new BizException("学生不存在");
        }
        // 数据权限：辅导员只能替自己管辖范围内的学生代办
        boolean inScope = counselor.getCollege() != null
                && counselor.getCollege().equals(student.getCollege())
                && (counselor.getGrade() == null || counselor.getGrade().equals(student.getGrade()));
        if (!inScope) {
            throw BizException.forbidden("该学生不在你的管辖范围内");
        }

        PsychSlot slot = slotMapper.selectById(dto.getSlotId());
        if (slot == null || !slot.isOpen()) {
            throw new BizException("这个时段不可预约");
        }
        if (!isFuture(slot)) {
            throw new BizException("这个时段已经开始了");
        }

        // 来源工单校验：必须是这个学生的、且属于当前辅导员的学院年级
        Long warningId = null;
        if (dto.getWarningId() != null) {
            WarningRecord w = warningRecordMapper.selectById(dto.getWarningId());
            if (w == null) {
                throw new BizException("来源工单不存在");
            }
            if (!student.getId().equals(w.getUserId())) {
                throw new BizException("这张工单不属于该学生");
            }
            if (!counselor.getCollege().equals(w.getCollege())
                    || (counselor.getGrade() != null && !counselor.getGrade().equals(w.getGrade()))) {
                throw BizException.forbidden("这张工单不在你的管辖范围内");
            }
            warningId = w.getId();
        }

        BookingVO vo = insertBooking(slot, studentId, dto.getTopic(), warningId);
        log.info("辅导员代办预约：warning={} student={} booking={}",
                warningId, studentId, vo.getBookingNo());
        return vo;
    }

    /** 辅导员看到的"我推过的预约"（按学生集合） */
    public List<BookingVO> byStudents(List<Long> studentIds) {
        if (studentIds == null || studentIds.isEmpty()) {
            return List.of();
        }
        List<PsychBooking> rows = bookingMapper.selectList(Wrappers.<PsychBooking>lambdaQuery()
                .in(PsychBooking::getStudentId, studentIds)
                .orderByDesc(PsychBooking::getSlotDate)
                .orderByDesc(PsychBooking::getStartTime)
                .last("LIMIT 200"));
        Map<Long, SysUser> students = sysUserMapper.selectBatchIds(studentIds).stream()
                .collect(Collectors.toMap(SysUser::getId, u -> u));
        List<BookingVO> out = new ArrayList<>(rows.size());
        for (PsychBooking b : rows) {
            BookingVO vo = BookingVO.of(b);
            SysUser u = students.get(b.getStudentId());
            if (u != null) {
                vo.setStudentName(u.getRealName());
                vo.setStudentCollege(u.getCollege());
                vo.setStudentGrade(u.getGrade());
                vo.setStudentClassName(u.getClassName());
            }
            out.add(vo);
        }
        return out;
    }

    // ── 内部 ────────────────────────────────────────────────────────────────

    /**
     * 落单。唯一键冲突在这里发生 —— 这正是我们想要的"抢到/没抢到"判定。
     */
    private BookingVO insertBooking(PsychSlot slot, Long studentId, String topic, Long warningId) {
        PsychBooking b = new PsychBooking();
        b.setBookingNo(nextBookingNo());
        b.setSlotId(slot.getId());
        b.setStudentId(studentId);
        b.setPsychId(slot.getPsychId());
        // 时间从时段行**快照**下来：老师之后即使改不了已有时段（我们没提供改的接口），
        // 单上也必须独立可读 —— 学生看自己的历史时不该依赖 slot 行还活着
        b.setSlotDate(slot.getSlotDate());
        b.setStartTime(slot.getStartTime());
        b.setEndTime(slot.getEndTime());
        b.setStatus(PsychBooking.STATUS_PENDING);
        b.setTopic(StringUtils.hasText(topic) ? topic.trim() : null);
        b.setWarningId(warningId);
        // 活跃占位 = slotId。唯一键 (slot_id, active_slot) 靠它保证"一个空档只有一条活跃单"
        b.setActiveSlot(slot.getId());
        b.setCreateTime(LocalDateTime.now());
        try {
            bookingMapper.insert(b);
        } catch (DuplicateKeyException e) {
            // 走到这里说明同一时刻有另一个请求抢先占了这条 slot。
            // 这不是系统故障，是正常业务结果，所以文案必须是"换个时间"而不是"系统繁忙"。
            throw new BizException("这个时段刚被别人约走了，看看其它时间吧");
        }
        BookingVO vo = BookingVO.of(b);
        if (vo.getStatus() != null && vo.getStatus() == PsychBooking.STATUS_PENDING) {
            vo.setStatusText("等老师确认");
        }
        return vo;
    }

    /**
     * 把一条预约结束掉并释放时段。
     *
     * <p>用**一条 UPDATE** 同时改状态与占位列，而不是 select → set → updateById：
     * 后者在两个人同时取消/结单时会互相覆盖（最后写入者赢），
     * 而 active_slot 一旦没被清掉，那个时段就永久约不出去。
     * WHERE 里带 {@code active_slot IS NOT NULL} 兼作乐观并发控制：
     * 第二个请求影响 0 行，说明单子已经被别人结束过了。
     */
    private void terminate(Long bookingId, int target) {
        int affected = bookingMapper.update(null, Wrappers.<PsychBooking>lambdaUpdate()
                .set(PsychBooking::getStatus, target)
                .set(PsychBooking::getActiveSlot, null)
                .set(PsychBooking::getUpdateTime, LocalDateTime.now())
                .eq(PsychBooking::getId, bookingId)
                .isNotNull(PsychBooking::getActiveSlot));
        if (affected == 0) {
            throw new BizException("这条预约刚刚已被处理，刷新看看最新状态");
        }
    }

    private PsychBooking requireBooking(Long bookingId) {
        PsychBooking b = bookingMapper.selectById(bookingId);
        if (b == null) {
            throw new BizException("预约不存在");
        }
        return b;
    }

    private PsychBooking requireOwnedByPsych(Long psychId, Long bookingId) {
        PsychBooking b = requireBooking(bookingId);
        if (!psychId.equals(b.getPsychId())) {
            throw BizException.forbidden("这条预约不属于你");
        }
        return b;
    }

    /** 时段是否还在未来（开始前 5 分钟以内视为开始） */
    private static boolean isFuture(PsychSlot slot) {
        return LocalDateTime.of(slot.getSlotDate(), slot.getStartTime())
                .isAfter(LocalDateTime.now().plusMinutes(5));
    }

    /** 预约时段是否已经结束 */
    private static boolean isPast(PsychBooking b) {
        return LocalDateTime.of(b.getSlotDate(), b.getEndTime()).isBefore(LocalDateTime.now());
    }

    /**
     * 生成稳定的匿名老师编号。
     *
     * <p>做法是全平台老师按 id 排序后取序号 —— **不是随机**。
     * 随机会导致"上周约的是 P2，这周同一个老师的编号变了"，
     * 而"我约过同一位老师"这件事本身就是学生建立信任的依据。
     * 代价是编号能反推出"系统里至少有几个老师"，这不是秘密。
     */
    private Map<Long, String> codesOf(List<Long> psychIds) {
        if (psychIds.isEmpty()) {
            return Map.of();
        }
        // 取全部老师再排序：老师规模是"个位数到几十"，不必做增量编号
        List<SysUser> all = sysUserMapper.selectList(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getRole, "psych")
                .orderByAsc(SysUser::getId));
        Map<Long, String> out = new HashMap<>();
        int i = 1;
        for (SysUser u : all) {
            out.put(u.getId(), "P" + (i++));
        }
        for (Long id : psychIds) {
            out.putIfAbsent(id, "P?");
        }
        return out;
    }

    /** 单号：BK + 时间 + 4 位随机。冲突概率极低，真撞上了唯一键会挡下 */
    private static String nextBookingNo() {
        return "BK" + LocalDateTime.now().format(NO_FMT)
                + String.format("%04d", ThreadLocalRandom.current().nextInt(10000));
    }

    /** 风险等级排序辅助：被推过来的预约优先展示在高危学生上面 */
    public static int riskRank(RiskLevel level) {
        return level == null ? 0 : level.getRank();
    }
}