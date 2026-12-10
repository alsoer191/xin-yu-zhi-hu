package com.psy.xinyuzhihu.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.psy.xinyuzhihu.entity.KnowledgeTopic;
import org.apache.ibatis.annotations.Mapper;

/**
 * 心理科普知识条目。
 *
 * <p>只用到 BaseMapper 的 selectList —— 匹配逻辑（年级筛选、维度排序、条数裁剪）
 * 全部在 {@code KnowledgeMatchService} 里用内存完成。理由与 PlanService 同源：
 * 候选集是**全表**且只有一百多条，为它写一条带 CASE WHEN 排序权重的 SQL
 * 会让"为什么推荐了这条"变得无法在代码里读出来，而推荐理由恰恰是要给学生解释的。
 */
@Mapper
public interface KnowledgeTopicMapper extends BaseMapper<KnowledgeTopic> {
}
