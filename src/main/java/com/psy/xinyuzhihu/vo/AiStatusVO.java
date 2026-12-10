package com.psy.xinyuzhihu.vo;

import lombok.Data;

/**
 * AI 模块状态。
 *
 * <p>对应前端 AiPlaceholder.vue 的 getAiStatus()。占位期恒返回
 * {@code enabled:false}；接入 DeepSeek 后为 {@code enabled:true} 并带出 provider 与 model。
 * 前端据此决定是渲染"开发中"还是"在线"，而不是写死在页面里 ——
 * 这样换模型 / 下线时只改这一处配置，前端零改动。
 */
@Data
public class AiStatusVO {

    /** 是否已接入可用模型 */
    private boolean enabled;

    /** 模型提供方，如 DeepSeek */
    private String provider;

    /** 模型名，如 deepseek-chat */
    private String model;

    /** 给人看的一句话状态 */
    private String msg;
}
