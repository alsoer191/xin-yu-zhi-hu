package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 老师端 AI 助手的一轮提问（优化7 后半）。
 *
 * <p>{@code history} 由前端带上来而不是后端存：助手是"随手问一句"的工具，
 * 结果不值得进数据库 —— 一旦落库就要处理"这段对话谁能看、保存多久、
 * 能不能被审计"这些标注数据的问题，而这些回答本质上只是把聚合数字
 * 换了个说法，没有留存价值。
 */
@Data
public class StaffAskDTO {

    @NotBlank(message = "想说的话不能为空")
    @Size(max = 500, message = "一次最多问 500 个字")
    private String question;

    /** 之前的对话（role: user/assistant, content），最多保留最近若干轮 */
    private List<Map<String, String>> history;
}