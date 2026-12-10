package com.psy.xinyuzhihu.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.psy.xinyuzhihu.entity.AiChatMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * AI 树洞对话历史（任务13 上下文记忆）。
 *
 * <p>两条查询：
 * <ul>
 *   <li>{@link #latestInSession} —— 取本会话最近 N 条，按 id 倒序 LIMIT 后由服务层反转。
 *       为什么要"先倒序再反转"：正序 LIMIT 会取到**最早**的 N 条，
 *       而上下文要的是**最近**的；MySQL 不支持 ORDER BY ... LIMIT 之后再 ORDER BY，
 *       所以倒着取、Java 里翻过来。</li>
 *   <li>{@link #lastSessionOf} —— 长期记忆"续上次的会话"用：
 *       找这个人最后一个有消息的会话号。</li>
 * </ul>
 *
 * <p>会话归属校验不写在 SQL 里，而是每条查询都带 {@code userId} —— 
 * 拿别人的会话号直接查出来就是空，不需要额外的"先查归属再拒绝"那一跳。
 */
@Mapper
public interface AiChatMessageMapper extends BaseMapper<AiChatMessage> {

    /**
     * 本会话、本用户最近 {@code limit} 条消息（倒序返回，调用方负责反转）。
     *
     * <p>带 {@code userId} 是刻意的：会话号由前端持有，如果不校验归属，
     * 改一个字符串就能读到别人的对话。
     */
    @Select("SELECT * FROM ai_chat_message "
            + "WHERE session_id = #{sessionId} AND user_id = #{userId} "
            + "ORDER BY id DESC LIMIT #{limit}")
    List<AiChatMessage> latestInSession(@Param("sessionId") String sessionId,
                                        @Param("userId") Long userId,
                                        @Param("limit") int limit);

    /** 这个用户最后一个有消息的会话号；没有则返回 null */
    @Select("SELECT session_id FROM ai_chat_message "
            + "WHERE user_id = #{userId} ORDER BY id DESC LIMIT 1")
    String lastSessionOf(@Param("userId") Long userId);

    /** 本会话消息条数（前端显示"已记住 N 轮"） */
    @Select("SELECT COUNT(*) FROM ai_chat_message "
            + "WHERE session_id = #{sessionId} AND user_id = #{userId}")
    int countInSession(@Param("sessionId") String sessionId, @Param("userId") Long userId);
}