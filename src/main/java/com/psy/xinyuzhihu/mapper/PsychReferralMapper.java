package com.psy.xinyuzhihu.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.psy.xinyuzhihu.entity.PsychReferral;
import org.apache.ibatis.annotations.Mapper;

/**
 * 推送单的数据访问。全部查询都能用条件构造器表达，所以继承 BaseMapper 即可。
 */
@Mapper
public interface PsychReferralMapper extends BaseMapper<PsychReferral> {
}