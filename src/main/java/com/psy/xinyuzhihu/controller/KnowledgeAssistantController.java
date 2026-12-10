package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.StaffAskDTO;
import com.psy.xinyuzhihu.service.KnowledgeAssistantService;
import com.psy.xinyuzhihu.vo.KnowledgeAnswerVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 辅导员「心理知识」助手（用户 2026-11-19 第 2 条）。
 *
 * <p>与 {@code /ai/staff/ask}（查数字）、{@code /ai/counsel}（看个案）刻意分开：
 * 本接口<b>不查任何学生数据</b>，只回答"这种情绪该怎么接、话怎么说"。
 * 合进总助手会让一次调用同时具备"读全校统计"和"讲心理知识"两种能力，
 * 而这两件事的失败方式完全不同（前者怕越权，后者怕编造）。
 *
 * <p>权限：{@code /ai/knowledge/**} 给 COUNSELOR 与 PSYCH（见 SecurityConfig）——
 * 心理老师同样在带不高危的学生，这个功能对他一样有用。
 */
@RestController
@RequestMapping("/ai/knowledge")
public class KnowledgeAssistantController {

    private final KnowledgeAssistantService assistantService;

    public KnowledgeAssistantController(KnowledgeAssistantService assistantService) {
        this.assistantService = assistantService;
    }

    @PostMapping("/ask")
    public R<KnowledgeAnswerVO> ask(@Valid @RequestBody StaffAskDTO dto) {
        return R.ok(assistantService.ask(dto.getQuestion(), dto.getHistory()));
    }
}
