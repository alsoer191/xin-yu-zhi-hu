package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 推送 / 更新推送单的请求体。
 *
 * <p>四个动作共用一个 DTO，因为它们在界面上都发生在同一张卡片里：
 * 推送时要写理由，跟进时要改进度，结案时要写结论，退回时要写原因。
 * 拆成四个类会让前端在同一个对话框里切四套字段名。
 */
@Data
public class ReferralDTO {

    /**
     * 推送理由（辅导员填）。
     * <p>刻意允许为空：辅导员的真实操作是"看到红了就推过去"，
     * 强制他写一段话会把推送变成一件麻烦事，而**推过去**本身比"写清楚"更紧急。
     */
    @Size(max = 500, message = "推送理由太长了（最多 500 字）")
    private String reason;

    /** 跟进进度备忘（心理老师填） */
    @Size(max = 500, message = "进度备忘太长了（最多 500 字）")
    private String progress;

    /** 结案 / 退回时写下的结论 */
    @Size(max = 500, message = "结论太长了（最多 500 字）")
    private String note;
}