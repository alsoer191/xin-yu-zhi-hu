package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.dto.MoodCheckinDTO;
import com.psy.xinyuzhihu.entity.MoodCheckin;
import com.psy.xinyuzhihu.mapper.MoodCheckinMapper;
import com.psy.xinyuzhihu.vo.MoodOverviewVO;
import com.psy.xinyuzhihu.vo.MoodWeekVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.IsoFields;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 情绪打卡（任务8）。
 *
 * <h3>为什么需要它</h3>
 * 测评是每 4 个月一次的横断面：看得见趋势，看不见波动。学生"周一崩、周三好、周五又崩"
 * 在测评里只会被压成一个平均值 —— 而这个波动恰恰是辅导员最该知道的东西。
 * 打卡补的是这条日粒度曲线。
 *
 * <h3>三条刻意的设计约束</h3>
 * <ol>
 *   <li><b>一天一条</b>：唯一键 {@code (user_id, checkin_date)}，重复提交走更新。
 *       允许多条的话，状态好的日子人更容易多点几次，平均值会被系统性抬高。</li>
 *   <li><b>不进预警判定</b>：这是自我觉察工具，不是筛查工具。一旦"连打几天低落就建工单"，
 *       学生会立刻停止打卡 —— 数据全废，还不如没有。
 *       辅导员端看到的是趋势，要不要跟进由人判断。</li>
 *   <li><b>不逼每天打</b>：任何"必须打卡"的机制都会让人开始撒谎。
 *       这里只在学生自己打开页面时问一句"今天怎么样"，从不推送、不催。</li>
 * </ol>
 *
 * <h3>周报为什么不落表</h3>
 * 任务书要求"情绪单打包存记录可随时观看"。做成周报快照表的话，学生事后改了某天打卡，
 * 周报就会和明细对不上，而且"哪份是准的"没人说得清。这里每周按需从明细组装，
 * 天然一致；导出成图片/PDF 交给前端打印样式处理（后端只管数据）。
 */
@Service
public class MoodService {

    private static final Logger log = LoggerFactory.getLogger(MoodService.class);

    /** 允许补录的天数（往回数）。再远就没必要了：人的回忆在三天后就不可靠 */
    private static final int BACKFILL_DAYS = 7;

    /** 首页折线取多少天 */
    private static final int RECENT_DAYS = 14;

    /** 连续打卡最多数多久（一学期足够）。防止把几年前的记录也算进"连续" */
    private static final int STREAK_LOOKBACK = 400;

    private final MoodCheckinMapper moodMapper;

    public MoodService(MoodCheckinMapper moodMapper) {
        this.moodMapper = moodMapper;
    }

    // ── 写入 ────────────────────────────────────────────────────────────────

    /**
     * 提交一次打卡（同一天重复提交 = 修改）。
     *
     * <p>用"先查再插/更"而不是 {@code INSERT ... ON DUPLICATE KEY UPDATE}：
     * 后者在 MyBatis-Plus 里要写原生 SQL，而且拿不到"这次是新增还是修改"这个信息 ——
     * 而前端要靠它决定提示"打卡成功"还是"已更新今天的记录"。
     *
     * @return true = 新增；false = 覆盖了当天原有的记录
     */
    @Transactional
    public boolean checkin(Long userId, MoodCheckinDTO dto) {
        LocalDate date = dto.getDate() == null ? LocalDate.now() : dto.getDate();
        LocalDate today = LocalDate.now();

        if (date.isAfter(today)) {
            throw new BizException("不能给还没到的日子打卡");
        }
        if (date.isBefore(today.minusDays(BACKFILL_DAYS))) {
            throw new BizException("只能补录最近 " + BACKFILL_DAYS + " 天的心情，再早的记不清了");
        }

        Integer level = dto.getMoodLevel();
        if (level == null || level < MoodCheckin.MIN_LEVEL || level > MoodCheckin.MAX_LEVEL) {
            throw new BizException("情绪等级需在 1~5 之间");
        }

        String tags = normalizeTags(dto.getTags());
        String note = dto.getNote() == null ? null : dto.getNote().trim();

        MoodCheckin exist = moodMapper.selectOne(new LambdaQueryWrapper<MoodCheckin>()
                .eq(MoodCheckin::getUserId, userId)
                .eq(MoodCheckin::getCheckinDate, date)
                .last("LIMIT 1"));

        if (exist == null) {
            MoodCheckin row = new MoodCheckin();
            row.setUserId(userId);
            row.setCheckinDate(date);
            row.setMoodLevel(level);
            row.setMoodScore(level);
            row.setTags(tags);
            row.setNote(note);
            moodMapper.insert(row);
            log.info("用户 {} 打卡 {}：{}", userId, date, MoodCheckin.labelOf(level));
            return true;
        }

        exist.setMoodLevel(level);
        exist.setMoodScore(level);
        exist.setTags(tags);
        exist.setNote(note);
        moodMapper.updateById(exist);
        log.info("用户 {} 修改 {} 的打卡：{}", userId, date, MoodCheckin.labelOf(level));
        return false;
    }

    /**
     * 关键词归一：去空白、去空项、去重、保留顺序，逗号分隔。
     * 前端可能传 "学业,睡眠,,焦虑 " 这种半成品，落库前统一成 "学业,睡眠,焦虑"。
     */
    private static String normalizeTags(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (String part : raw.split("[,，;；\\s]+")) {
            String t = part.trim();
            if (!t.isEmpty()) {
                seen.putIfAbsent(t, Boolean.TRUE);
            }
        }
        if (seen.isEmpty()) {
            return null;
        }
        String joined = String.join(",", seen.keySet());
        // 列宽 255：这里截断而不是报错，避免一个超长标签把整次打卡拒掉
        return joined.length() > 200 ? joined.substring(0, 200) : joined;
    }

    /** 删除某天打卡（点错了/不想记了）。只删自己的 */
    @Transactional
    public void remove(Long userId, LocalDate date) {
        moodMapper.delete(new LambdaQueryWrapper<MoodCheckin>()
                .eq(MoodCheckin::getUserId, userId)
                .eq(MoodCheckin::getCheckinDate, date));
    }

    // ── 读取 ────────────────────────────────────────────────────────────────

    /** 打卡页首屏：今天/最近、连续天数、本周进度、14 天明细 */
    public MoodOverviewVO overview(Long userId) {
        LocalDate today = LocalDate.now();
        MoodOverviewVO vo = new MoodOverviewVO();

        List<MoodCheckin> recent = moodMapper.between(userId, today.minusDays(RECENT_DAYS - 1L), today);
        List<MoodOverviewVO.Day> days = new ArrayList<>();
        for (MoodCheckin m : recent) {
            days.add(toDay(m));
        }
        vo.setRecent(days);

        MoodCheckin todayRow = recent.stream()
                .filter(m -> today.equals(m.getCheckinDate()))
                .findFirst().orElse(null);
        vo.setToday(todayRow == null ? null : toDay(todayRow));

        // 本周（周一起算）：与"一周一循环"的要求一致，
        // 用周一起算而不是周日起算，是因为学生的课表与作业周期都按周一划分
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        int weekDays = 0;
        int sum = 0;
        for (MoodCheckin m : recent) {
            if (!m.getCheckinDate().isBefore(monday)) {
                weekDays++;
                sum += m.getMoodScore() == null ? m.getMoodLevel() : m.getMoodScore();
            }
        }
        vo.setWeekDays(weekDays);
        vo.setWeekTarget(today.getDayOfWeek().getValue());
        vo.setWeekAverage(weekDays == 0 ? null : round1((double) sum / weekDays));

        vo.setStreakDays(streak(userId, today));
        vo.setLevelLabels(Arrays.asList(MoodCheckin.LEVEL_LABELS));
        vo.setLevelColors(Arrays.asList(MoodCheckin.LEVEL_COLORS));
        return vo;
    }

    /**
     * 某一周的情绪单。
     *
     * @param anyDate 这一周里的任意一天；为空取本周
     */
    public MoodWeekVO week(Long userId, LocalDate anyDate) {
        LocalDate base = anyDate == null ? LocalDate.now() : anyDate;
        LocalDate monday = base.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate sunday = monday.plusDays(6);

        List<MoodCheckin> rows = moodMapper.between(userId, monday, sunday);
        Map<LocalDate, MoodCheckin> byDate = new LinkedHashMap<>();
        for (MoodCheckin m : rows) {
            byDate.put(m.getCheckinDate(), m);
        }

        MoodWeekVO vo = new MoodWeekVO();
        vo.setFrom(monday);
        vo.setTo(sunday);
        vo.setWeekLabel(monday.getYear() + "-W" + String.format("%02d",
                monday.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)));

        List<MoodOverviewVO.Day> days = new ArrayList<>(7);
        int sum = 0;
        int count = 0;
        Integer best = null;
        Integer worst = null;
        for (int i = 0; i < 7; i++) {
            LocalDate d = monday.plusDays(i);
            MoodCheckin m = byDate.get(d);
            if (m == null) {
                // 没打卡的那天也给一个占位，前端 7 个点画折线不用处理稀疏
                MoodOverviewVO.Day empty = new MoodOverviewVO.Day();
                empty.setDate(d);
                empty.setDayOfWeek(d.getDayOfWeek().getValue());
                empty.setLabel("");
                days.add(empty);
                continue;
            }
            MoodOverviewVO.Day day = toDay(m);
            days.add(day);
            int score = m.getMoodScore() == null ? m.getMoodLevel() : m.getMoodScore();
            sum += score;
            count++;
            best = best == null ? score : Math.min(best, score);
            worst = worst == null ? score : Math.max(worst, score);
        }
        vo.setDays(days);
        vo.setAverage(count == 0 ? null : round1((double) sum / count));
        vo.setBestLevel(best);
        vo.setWorstLevel(worst);
        vo.setTrendHint(trendOf(count, sum, best, worst));
        return vo;
    }

    /**
     * 一句人话的趋势说明。
     *
     * <p>刻意不写"你的抑郁风险上升"这类话：一是一个星期的五个点支撑不了任何结论，
     * 二是标签一旦贴上，学生下一周会照着标签打卡。这里只描述"记了什么"。
     */
    private static String trendOf(int count, int sum, Integer best, Integer worst) {
        if (count == 0) {
            return "这一周还没有记录。想记的时候再来，不用补。";
        }
        if (count == 1) {
            return "这周刚记下 1 天，先别急着下结论，多记几天才看得出起伏。";
        }
        int spread = (worst == null || best == null) ? 0 : worst - best;
        if (spread >= 3) {
            return "这一周起伏很大：有好到「" + MoodCheckin.labelOf(best) + "」的日子，"
                    + "也有差到「" + MoodCheckin.labelOf(worst) + "」的日子。"
                    + "起伏本身不说明问题，但值得留意是什么事把它们分开的。";
        }
        if (spread >= 2) {
            return "这一周有起有落，整体在「" + MoodCheckin.labelOf(Math.round((float) sum / count)) + "」附近。";
        }
        return "这一周的情绪比较稳定，基本在「" + MoodCheckin.labelOf(Math.round((float) sum / count)) + "」附近。";
    }

    /**
     * 连续打卡天数。
     *
     * <p>口径：今天打过就从今天往前数；今天还没打就从昨天往前数 ——
     * 否则每天一过零点，"连续 30 天"会先变成 0 再变回来，看着像丢了成就。
     */
    private int streak(Long userId, LocalDate today) {
        List<LocalDate> dates = moodMapper.recentDates(userId);
        if (dates == null || dates.isEmpty()) {
            return 0;
        }
        java.util.Set<LocalDate> set = new java.util.HashSet<>(dates);
        LocalDate cursor = set.contains(today) ? today : today.minusDays(1);
        int streak = 0;
        while (streak < STREAK_LOOKBACK && set.contains(cursor)) {
            streak++;
            cursor = cursor.minusDays(1);
        }
        return streak;
    }

    private static MoodOverviewVO.Day toDay(MoodCheckin m) {
        MoodOverviewVO.Day d = new MoodOverviewVO.Day();
        d.setDate(m.getCheckinDate());
        d.setMoodLevel(m.getMoodLevel());
        d.setMoodScore(m.getMoodScore() == null ? m.getMoodLevel() : m.getMoodScore());
        d.setLabel(MoodCheckin.labelOf(m.getMoodLevel()));
        d.setColor(MoodCheckin.colorOf(m.getMoodLevel()));
        d.setTags(m.getTags());
        d.setNote(m.getNote());
        d.setDayOfWeek(m.getCheckinDate().getDayOfWeek().getValue());
        return d;
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}