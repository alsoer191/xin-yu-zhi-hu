package com.psy.xinyuzhihu.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.psy.xinyuzhihu.entity.AssessmentAnswer;
import org.apache.ibatis.annotations.Mapper;

/**
 * AssessmentAnswer 表的数据访问。
 *
 * <p>继承 BaseMapper 即可获得单表 CRUD 与条件构造器；需要复杂 SQL（大屏统计、
 * 下钻、高危置顶排序）时在对应方法上加 @Select 注解或写 XML。
 * 这里不预先堆一批用不到的方法 —— 空接口也是有意义的信号：
 * 说明当前所有查询都能用条件构造器表达。
 */
@Mapper
public interface AssessmentAnswerMapper extends BaseMapper<AssessmentAnswer> {
}
