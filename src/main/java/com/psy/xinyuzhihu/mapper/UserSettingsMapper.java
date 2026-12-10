package com.psy.xinyuzhihu.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.psy.xinyuzhihu.entity.UserSettings;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户基础配置（任务12）。
 *
 * <p>只用到 BaseMapper：读一行、写一行、按 user_id 查。没有复杂查询，
 * 所以不加自定义 SQL —— 筛选条件只有 userId，MyBatis-Plus 的 LambdaQuery 足够。
 */
@Mapper
public interface UserSettingsMapper extends BaseMapper<UserSettings> {
}