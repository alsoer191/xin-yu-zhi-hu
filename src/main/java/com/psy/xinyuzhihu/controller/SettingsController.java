package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.ChangePasswordDTO;
import com.psy.xinyuzhihu.dto.UserSettingsDTO;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.service.AuthService;
import com.psy.xinyuzhihu.service.SettingsService;
import com.psy.xinyuzhihu.vo.UserSettingsVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 基础配置接口（任务12）。三个端（学生 / 辅导员 / 心理老师）共用。
 *
 * <p>⚠️ 路径不带 /api（vite proxy 已 rewrite 掉前缀）。
 *
 * <p>权限：{@code /settings/**} 走 {@code anyRequest().authenticated()}，
 * 任何已登录角色都能用 —— 配置是"我的偏好"，不该按角色区分。
 * 注意**只能改自己的**：userId 一律从 SecurityContext 取，不接收前端传的 userId。
 */
@RestController
@RequestMapping("/settings")
public class SettingsController {

    private final SettingsService settingsService;
    private final AuthService authService;

    public SettingsController(SettingsService settingsService, AuthService authService) {
        this.settingsService = settingsService;
        this.authService = authService;
    }

    /** 读自己的配置（前端登录后拉一次，存进 Pinia） */
    @GetMapping
    public R<UserSettingsVO> get() {
        return R.ok(settingsService.get(SecurityUtils.getUserId()));
    }

    /** 改配置：只提交要改的项，null 表示不改 */
    @PutMapping
    public R<UserSettingsVO> update(@Valid @RequestBody UserSettingsDTO dto) {
        return R.ok(settingsService.update(SecurityUtils.getUserId(), dto));
    }

    /**
     * 改密码（"密码重置"）。
     *
     * <p>放在 /settings 而不是 /auth 是因为它属于"基础配置"这个界面；
     * 但实现复用 AuthService（密码哈希只在那里），避免两套 BCrypt 逻辑。
     */
    @PostMapping("/password")
    public R<Void> changePassword(@Valid @RequestBody ChangePasswordDTO dto) {
        authService.changePassword(SecurityUtils.getUserId(), dto.getOldPassword(), dto.getNewPassword());
        return R.ok(null);
    }
}