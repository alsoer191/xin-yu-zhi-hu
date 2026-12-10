package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 心理老师的可约时段（任务9）。
 *
 * <p>一条记录 = "某天某段时间可以聊"。学生看到的是一个**空档**，
 * 不是老师（老师名单对学生的意义有限，而且自己挑老师会让"被熟悉的老师看到"
 * 变成一个压力源）。所以学生端只显示"谁有空 / 还剩几个空档"，
 * 下单时才绑定到具体老师。
 */
@Data
@TableName("psych_slot")
public class PsychSlot {

    private Long id;

    private Long psychId;

    private LocalDate slotDate;

    private LocalTime startTime;

    private LocalTime endTime;

    /** 1 开放 / 0 老师关闭（关闭保留下单历史，不删行） */
    private Integer status;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    @TableLogic
    private Boolean deleted;

    public boolean isOpen() {
        return status != null && status == 1;
    }
}