package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.AiChatDTO;
import com.psy.xinyuzhihu.entity.AiChatMessage;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.service.AiService;
import com.psy.xinyuzhihu.service.SettingsService;
import com.psy.xinyuzhihu.vo.AiChatVO;
import com.psy.xinyuzhihu.vo.AiStatusVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 树洞接口。
 *
 * <p>⚠️ 路径不带 /api（vite proxy 已 rewrite 掉前缀，见 AuthController 的同一说明）。
 *
 * <p>权限在 SecurityConfig：{@code /ai/status} permitAll（只读状态、不含模型调用），
 * {@code /ai/chat} 及历史接口需要登录 —— 树洞是陪伴功能，且每调一次模型都花额度，
 * 不能开给匿名；历史更要带身份（userId 来自 SecurityContext，不从请求体取）。
 */
@RestController
@RequestMapping("/ai")
public class AiController {

    private final AiService aiService;
    private final SettingsService settingsService;

    public AiController(AiService aiService, SettingsService settingsService) {
        this.aiService = aiService;
        this.settingsService = settingsService;
    }

    @GetMapping("/status")
    public R<AiStatusVO> status() {
        return R.ok(aiService.status());
    }

    /**
     * 聊天（任务13：带上下文记忆）。
     *
     * <p>userId 一律从 {@link SecurityUtils#getUserId()} 取，**不接受前端传**：
     * 会话号的归属校验全靠它，一旦可伪造就等于把别人的对话读出来。
     *
     * @param longTerm 是否长期记忆。**不传就从【基础配置】里读** ——
     *                 前端不必每次都带上，也不会出现"页面读到的配置和实际生效的不一样"
     */
    @PostMapping("/chat")
    public R<AiChatVO> chat(@Valid @RequestBody AiChatDTO dto,
                            @RequestParam(required = false) Boolean longTerm) {
        Long userId = SecurityUtils.getUserId();
        Boolean effective = longTerm != null ? longTerm : settingsService.isLongTermMemory(userId);
        return R.ok(aiService.chat(userId, dto.getMessage(), dto.getSessionId(), effective));
    }

    /**
     * 读最近一段会话的历史（刷新页面 / 从别的页面切回来时恢复聊天记录）。
     *
     * <p>{@code sessionId} 可省略：省略时返回"这个用户最近一段会话"。
     * 之所以需要这个形态，是因为前端不该把会话号存进 localStorage ——
     * 那既会把会话号暴露在浏览器存储里，换设备又接不上。
     * 长期记忆关掉了就返回空：短期记忆的语义是"每次打开都是新的一段"。
     */
    @GetMapping("/history")
    public R<List<AiChatMessage>> history(@RequestParam(required = false) String sessionId) {
        Long userId = SecurityUtils.getUserId();
        if (sessionId == null || sessionId.isBlank()) {
            return R.ok(aiService.history(userId, null,
                    settingsService.isLongTermMemory(userId)));
        }
        return R.ok(aiService.history(userId, sessionId, true));
    }

    /** 清空某个会话（"重新开始"——长期记忆下也需要一个把旧账清掉的口子） */
    @DeleteMapping("/session")
    public R<Void> clear(@RequestParam String sessionId) {
        aiService.clearSession(SecurityUtils.getUserId(), sessionId);
        return R.ok(null);
    }
}