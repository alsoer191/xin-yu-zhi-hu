package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.Size;

/**
 * AI 个案会诊的入参。
 *
 * <p>只有 {@code focus} 一个字段：老师最关心的问题（可空）。
 * 学生 id 走查询参数而不是 body —— 它是**资源标识**而不是请求内容，
 * 放在 URL 上更符合 REST 习惯，也方便前端把"看某某学生会诊"做成可分享的链接。
 */
public class AiCounselDTO {

    /**
     * 老师特别想了解的点。
     *
     * <p>可空，不强制：好好想想"我想知道什么"本身就要花不少时间，
     * 逼老师填会让人干脆不打开这个功能。填了反而更准。
     */
    @Size(max = 300, message = "想了解的内容不要超过 300 字")
    private String focus;

    public String getFocus() {
        return focus;
    }

    public void setFocus(String focus) {
        this.focus = focus;
    }
}