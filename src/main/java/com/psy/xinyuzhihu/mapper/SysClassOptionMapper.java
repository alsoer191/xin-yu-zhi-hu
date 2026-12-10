package com.psy.xinyuzhihu.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.psy.xinyuzhihu.entity.SysClassOption;
import org.apache.ibatis.annotations.Mapper;

/**
 * sys_class_option 表的数据访问。
 *
 * <p>只有两个用途：给注册页吐出三级联动的扁平选项、给注册时校验班级归属。
 * 两者都能用条件构造器表达，所以这里和 {@link SysStudentInfoMapper} 一样
 * 保持空接口 —— 空接口是有意义的信号：说明还不需要手写 SQL。
 */
@Mapper
public interface SysClassOptionMapper extends BaseMapper<SysClassOption> {
}
