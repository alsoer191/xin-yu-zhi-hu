package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.StaffAskDTO;
import com.psy.xinyuzhihu.service.StaffAssistantService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 老师端可对话 AI 助手（优化7 后半）。
 *
 * <p>⚠️ 与 {@code /ai/counsel}（定向会诊，看单个学生）刻意分开：
 * 会诊是"谈话前先心里有数"，本接口是"我这届有几个高危""哪个维度最集中"。
 * 两者的提示词、数据来源、输出形状都不同，合在一个接口里必然要靠参数分叉。
 *
 * <p>权限：{@code /ai/staff/**} 只给 COUNSELOR / PSYCH（见 SecurityConfig）。
 * 学生访问会 403 —— 这个助手会返回全校统计，不能让学生看到。
 */
@RestController
@RequestMapping("/ai/staff")
public class StaffAssistantController {

    private final StaffAssistantService assistantService;

    public StaffAssistantController(StaffAssistantService assistantService) {
        this.assistantService = assistantService;
    }

    /**
     * 提问。
     *
     * <p>返回值用 {@code {answer}} 而不是裸字符串：前端以后要加"这轮用了哪些数据"
     * 之类的字段时，裸字符串会让接口变成不兼容变更。
     */
    @PostMapping("/ask")
    public R<Map<String, String>> ask(@Valid @RequestBody StaffAskDTO dto) {
        String answer = assistantService.ask(dto.getQuestion(), dto.getHistory());
        return R.ok(Map.of("answer", answer));
    }
}