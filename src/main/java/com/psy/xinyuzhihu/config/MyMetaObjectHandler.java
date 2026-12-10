package com.psy.xinyuzhihu.config;

import com.baomidou.mybatisplus.core.handlers.MetaObjectHandler;
import org.apache.ibatis.reflection.MetaObject;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 自动填充 createTime / updateTime。
 *
 * <p>⚠️ **这个填充器只在实体字段带了 {@code @TableField(fill = ...)} 时才生效。**
 * strictInsertFill 的第一步就是判断目标属性有没有该注解，没有就直接 return ——
 * 一个字段都没标的实体走这里等于空转。所以新增可写实体时，必须同时：
 * <pre>
 *   @TableField(fill = FieldFill.INSERT)         private LocalDateTime createTime;
 *   @TableField(fill = FieldFill.INSERT_UPDATE)  private LocalDateTime updateTime;
 * </pre>
 * 否则不会报错，只是时间列变成 null 或走库默认值。
 *
 * <p>当前已标注的实体：{@code AssessmentRecord}、{@code AssessmentAnswer}、{@code WarningRecord}。
 * 其余实体（sys_user / scale_* 等）目前只读或由 SQL 种子脚本写入，暂不需要。
 *
 * <p>为什么必须靠填充器而不是库默认值：
 * <ul>
 *   <li>{@code create_time} 在库里确实有 {@code DEFAULT (getdate())}，靠默认值也能落上时间；</li>
 *   <li>但 {@code assessment_record.update_time} 与 {@code intervention_plan.update_time}
 *       是 <b>NOT NULL 且没有默认值</b> —— 不显式给值，insert 直接报
 *       "Cannot insert the value NULL into column 'update_time'"。</li>
 * </ul>
 *
 * <p>用 strictInsertFill / strictUpdateFill：只在该字段**当前为 null** 时才填充。
 * 造数脚本需要指定历史时间点（跨 12 个月的记录），此时会先 set 好值，
 * 严格模式不会把它覆盖成 now()。若用非严格版本，所有造出来的历史记录时间都会变成"刚刚"，
 * 趋势折线图会退化成一个点。
 */
@Component
public class MyMetaObjectHandler implements MetaObjectHandler {

    @Override
    public void insertFill(MetaObject metaObject) {
        LocalDateTime now = LocalDateTime.now();
        strictInsertFill(metaObject, "createTime", LocalDateTime.class, now);
        strictInsertFill(metaObject, "updateTime", LocalDateTime.class, now);
    }

    @Override
    public void updateFill(MetaObject metaObject) {
        strictUpdateFill(metaObject, "updateTime", LocalDateTime.class, LocalDateTime.now());
    }
}
