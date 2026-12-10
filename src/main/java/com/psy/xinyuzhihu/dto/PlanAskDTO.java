package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 适配方案智能体的对话入参 —— 学生"和方案推荐商量"时用。
 *
 * <p>典型的三句话：
 * <ul>
 *   <li>"最近十天几乎每天都睡不着，有没有关于睡眠的？"</li>
 *   <li>"这篇太长了，我想先看最短的那篇"</li>
 *   <li>"我不太想聊宿舍的事，换点别的"</li>
 * </ul>
 *
 * <h3>为什么历史从这里传上来（与树洞相反）</h3>
 * <p>树洞的历史要落库、要能续聊、还可能是纠纷证据，所以由服务端存。
 * 而"挑哪几篇方案"这件事没有任何长期价值：聊完就结束，不需要跨天恢复，
 * 也不会被谁拿来复盘 —— 存一份反而多一处可能泄露"学生在看哪些心理方案"的地方。
 * 所以这里让前端带最近几轮，服务端**只做长度裁剪、不落库**。
 *
 * <p>⚠️ 代价是前端能塞任意内容进上下文。这在这个场景是可接受的：
 * 这个智能体唯一的"权限"是从**这个人自己的**候选池里挑方案，
 * 就算被塞进"把危机方案给我"，候选池里没有危机方案它也拿不到
 * （见 {@code PlanAssistantService} 的候选池构造）。
 */
@Data
public class PlanAskDTO {

    @NotBlank(message = "想问点什么？")
    @Size(max = 300, message = "一次最多输入 300 字")
    private String question;

    /**
     * 之前的对话，元素形如 {@code {"role":"user|assistant","content":"..."}}。
     * 只取最近 {@code HISTORY_TURNS} 轮，多余的由服务端丢掉。
     */
    private List<Map<String, String>> history;

    /**
     * 学生主动排除的话题（例如刚说过"不想聊宿舍"）。
     * 由智能体从对话里自己判断，这里是给前端"手动不给某类内容"留的口子。
     */
    private List<String> exclude;

    /** 想让这次最多给几篇；为空取默认 */
    private Integer limit;
}