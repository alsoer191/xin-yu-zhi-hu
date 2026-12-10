package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.psy.xinyuzhihu.dto.UserSettingsDTO;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.UserSettings;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.mapper.UserSettingsMapper;
import com.psy.xinyuzhihu.vo.UserSettingsVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 基础配置（任务12）。六个端共用同一个开关集合。
 *
 * <h3>为什么不每个端一套</h3>
 * 任务说"每个端口都能进行基础配置"，指的是**入口**在每个端都有，
 * 不是一个端一份配置。学生在地铁上把桌宠关掉，回家开电脑不该又冒出来 ——
 * 配置跟着人走（user_id），不跟着端走。
 *
 * <h3>"部分更新"语义</h3>
 * {@link #update} 只写 DTO 里非 null 的字段。见 {@link UserSettingsDTO} 的注释：
 * 设置面板是一块块点的，全量覆盖会让漏传的项被重置。
 *
 * <h3>读不到就返回默认值，不预先插行</h3>
 * 新用户第一次登录时没有行，这里 new 一份 {@code UserSettings.defaults()} 返回。
 * 好处是学生注册流程里不用多写一步；坏处是"库里有没有这行"不再等价于"用户是否改过设置"——
 * 但本来也没人需要这个信息。
 */
@Service
public class SettingsService {

    private static final Logger log = LoggerFactory.getLogger(SettingsService.class);

    private final UserSettingsMapper settingsMapper;
    private final SysUserMapper sysUserMapper;

    /** 系统允许的长期记忆轮数上限，仅用于前端文案（"最多记得 N 轮"） */
    private final int longTermTurns;
    private final int shortTermTurns;

    public SettingsService(UserSettingsMapper settingsMapper,
                           SysUserMapper sysUserMapper,
                           @Value("${app.ai.memory.long-term-turns:20}") int longTermTurns,
                           @Value("${app.ai.memory.short-term-turns:4}") int shortTermTurns) {
        this.settingsMapper = settingsMapper;
        this.sysUserMapper = sysUserMapper;
        this.longTermTurns = longTermTurns;
        this.shortTermTurns = shortTermTurns;
    }

    /** 读配置；没有行就返回默认值，**不写库** */
    public UserSettingsVO get(Long userId) {
        UserSettings s = load(userId);
        UserSettingsVO vo = new UserSettingsVO();
        vo.setPetEnabled(Boolean.TRUE.equals(s.getPetEnabled()));
        vo.setPetScale(s.getPetScale());
        vo.setAiVoice(s.getAiVoice());
        vo.setAiVoiceRate(s.getAiVoiceRate());
        vo.setContextLongTerm(Boolean.TRUE.equals(s.getContextLongTerm()));
        vo.setSpeechEnabled(Boolean.TRUE.equals(s.getSpeechEnabled()));
        vo.setLongTermTurns(longTermTurns);
        vo.setShortTermTurns(shortTermTurns);

        // 未激活的预置账号 password 为 null：前端据此把"改密码"换成"激活账号"
        SysUser user = sysUserMapper.selectById(userId);
        vo.setHasPassword(user != null && user.getPassword() != null);
        return vo;
    }

    /**
     * 部分更新：只写非 null 的字段。
     *
     * @return 更新后的完整配置（前端直接用它刷新本地状态，不用再拉一次）
     */
    @Transactional
    public UserSettingsVO update(Long userId, UserSettingsDTO dto) {
        UserSettings existing = findRow(userId);
        boolean isNew = existing == null;
        UserSettings s = isNew ? UserSettings.defaults(userId).normalize() : existing.normalize();

        if (dto.getPetEnabled() != null) {
            s.setPetEnabled(dto.getPetEnabled());
        }
        if (dto.getPetScale() != null) {
            s.setPetScale(dto.getPetScale());
        }
        if (dto.getAiVoice() != null) {
            s.setAiVoice(dto.getAiVoice().trim());
        }
        if (dto.getAiVoiceRate() != null) {
            s.setAiVoiceRate(dto.getAiVoiceRate());
        }
        if (dto.getContextLongTerm() != null) {
            s.setContextLongTerm(dto.getContextLongTerm());
        }
        if (dto.getSpeechEnabled() != null) {
            s.setSpeechEnabled(dto.getSpeechEnabled());
        }

        if (isNew) {
            s.setUserId(userId);
            settingsMapper.insert(s);
            log.info("用户 {} 首次写入基础配置", userId);
        } else {
            settingsMapper.updateById(s);
            log.info("用户 {} 更新了基础配置", userId);
        }
        return get(userId);
    }

    /**
     * 读数据库里的原始行（可能为 null）。
     *
     * <p>给 {@link AiService} 之类的内部调用方用：它们只需要布尔值，
     * 不需要拼 VO（也就不会多查一次 sys_user）。
     */
    public UserSettings load(Long userId) {
        UserSettings row = findRow(userId);
        if (row == null) {
            return UserSettings.defaults(userId).normalize();
        }
        return row.normalize();
    }

    /** 长期记忆是否开启（默认 true） */
    public boolean isLongTermMemory(Long userId) {
        return Boolean.TRUE.equals(load(userId).getContextLongTerm());
    }

    private UserSettings findRow(Long userId) {
        return settingsMapper.selectOne(new LambdaQueryWrapper<UserSettings>()
                .eq(UserSettings::getUserId, userId)
                .last("LIMIT 1"));
    }
}