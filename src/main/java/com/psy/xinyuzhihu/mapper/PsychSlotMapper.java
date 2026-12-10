package com.psy.xinyuzhihu.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.psy.xinyuzhihu.entity.PsychSlot;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface PsychSlotMapper extends BaseMapper<PsychSlot> {

    /**
     * 某位老师在 [from, to] 区间内开放的时段。
     *
     * <p>逻辑删除由 @TableLogic 自动追加 deleted=0，这里不用手写。
     * 排序按日期 + 开始时间：老师的日程页就是按时间轴读的，
     * 让数据库排好过前端再排一遍（前端排的话，翻页与统计会各排一次）。
     */
    @Select("SELECT * FROM psych_slot "
            + "WHERE psych_id = #{psychId} AND slot_date BETWEEN #{from} AND #{to} "
            + "ORDER BY slot_date, start_time")
    List<PsychSlot> between(@Param("psychId") Long psychId,
                            @Param("from") LocalDate from,
                            @Param("to") LocalDate to);

    /**
     * 全平台在未来 [from, to] 区间内开放的时段，按老师分组用。
     *
     * <p>学生端看"这周谁能约"，因此不限定老师。只取 status=1：
     * 关闭的时段对陌生人没有任何展示价值，取出来只会被前端过滤掉。
     */
    @Select("SELECT * FROM psych_slot "
            + "WHERE slot_date BETWEEN #{from} AND #{to} AND status = 1 "
            + "ORDER BY slot_date, start_time, psych_id")
    List<PsychSlot> openBetween(@Param("from") LocalDate from,
                                @Param("to") LocalDate to);
}