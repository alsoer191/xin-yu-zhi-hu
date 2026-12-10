package com.psy.xinyuzhihu.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.psy.xinyuzhihu.entity.MoodCheckin;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

/**
 * 情绪打卡 Mapper。
 *
 * <p>区间查询直接写在注解里，不用 QueryWrapper 拼条件：
 * 只有四个方法、条件都是"某人某段日期"，写成 SQL 反而一眼看得清、也便于加索引提示。
 * 复杂统计（周报聚合、辅导员端的班级趋势）另开 Service 层算，不在这里堆 SQL。
 */
@Mapper
public interface MoodCheckinMapper extends BaseMapper<MoodCheckin> {

    /** 某人某段日期的打卡，按日期正序（画折线要正序） */
    @Select("SELECT * FROM mood_checkin WHERE user_id = #{userId} "
            + "AND checkin_date BETWEEN #{from} AND #{to} ORDER BY checkin_date")
    List<MoodCheckin> between(@Param("userId") Long userId,
                              @Param("from") LocalDate from,
                              @Param("to") LocalDate to);

    /** 某人最近一次打卡（首页"今天打过了吗"用） */
    @Select("SELECT * FROM mood_checkin WHERE user_id = #{userId} "
            + "ORDER BY checkin_date DESC LIMIT 1")
    MoodCheckin latestOf(@Param("userId") Long userId);

    /** 某天是否打过卡 */
    @Select("SELECT COUNT(*) FROM mood_checkin WHERE user_id = #{userId} AND checkin_date = #{date}")
    int countOn(@Param("userId") Long userId, @Param("date") LocalDate date);

    /**
     * 连续打卡天数（从今天或昨天往前数）。
     *
     * <p>为什么不在这里算：MySQL 5.7 没有窗口函数，8.0 有但写出来也不直观。
     * 一学期最多一百多条记录，Service 里内存遍历反而更清楚，
     * 而且"今天还没打但昨天打了算不算断"这种口径要能一眼看懂并方便改。
     */
    @Select("SELECT checkin_date FROM mood_checkin WHERE user_id = #{userId} "
            + "ORDER BY checkin_date DESC LIMIT 400")
    List<LocalDate> recentDates(@Param("userId") Long userId);
}