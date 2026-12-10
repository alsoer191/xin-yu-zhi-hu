package com.psy.xinyuzhihu.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.psy.xinyuzhihu.entity.PsychBooking;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface PsychBookingMapper extends BaseMapper<PsychBooking> {

    /** 某个时段上**活跃**的预约（0 待确认 / 1 已确认）。为 null 说明这个空档还空着 */
    @Select("SELECT * FROM psych_booking "
            + "WHERE slot_id = #{slotId} AND active_slot IS NOT NULL "
            + "ORDER BY id DESC LIMIT 1")
    PsychBooking activeOfSlot(@Param("slotId") Long slotId);

    /**
     * 批量取一批时段上的活跃预约。
     *
     * <p>学生端一次看一周的时段，逐个查会变成 N+1（一周 30 个空档 = 30 次往返）。
     * 用 IN 一次取回再在内存里按 slotId 分组 —— 这是唯一一处为了列表页做的批量查询。
     *
     * <p>⚠️ 调用方要保证 ids 非空：{@code IN ()} 是语法错误，MySQL 会直接报错。
     */
    @Select("<script>SELECT * FROM psych_booking "
            + "WHERE active_slot IS NOT NULL AND slot_id IN "
            + "<foreach collection='ids' item='i' open='(' separator=',' close=')'>#{i}</foreach>"
            + "</script>")
    List<PsychBooking> activeOfSlots(@Param("ids") List<Long> ids);

    /** 某学生最近的全部预约（含终态：学生自己也该能回看"我约过、后来取消了"） */
    @Select("SELECT * FROM psych_booking WHERE student_id = #{studentId} "
            + "ORDER BY slot_date DESC, start_time DESC LIMIT #{limit}")
    List<PsychBooking> recentOfStudent(@Param("studentId") Long studentId,
                                       @Param("limit") int limit);

    /** 某老师未来日程里活跃的预约 */
    @Select("SELECT * FROM psych_booking "
            + "WHERE psych_id = #{psychId} AND active_slot IS NOT NULL AND slot_date >= #{from} "
            + "ORDER BY slot_date, start_time")
    List<PsychBooking> activeOfPsychSince(@Param("psychId") Long psychId,
                                          @Param("from") LocalDate from);

    /** 某老师某天的活跃预约（日程页按天读） */
    @Select("SELECT * FROM psych_booking "
            + "WHERE psych_id = #{psychId} AND active_slot IS NOT NULL AND slot_date = #{date} "
            + "ORDER BY start_time")
    List<PsychBooking> activeOfPsychOn(@Param("psychId") Long psychId,
                                       @Param("date") LocalDate date);
}