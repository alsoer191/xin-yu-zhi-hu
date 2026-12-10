package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 结案归档。
 *
 * <p>{@code summary} 可选：前端目前不发它（结案前端的是一句确认弹窗），
 * 缺省时服务端会写一句"情况稳定，予以结案归档"作为回访记录 ——
 * 结案**必然**留下一条 FOLLOWUP，否则时间轴上会出现"状态变成已结案，
 * 但没有任何一条记录解释是谁关的"，那正是闭环最该防的空洞。
 */
@Data
public class InterventionCloseDTO {

    @NotNull(message = "缺少工单编号")
    private Long warningId;

    @Size(max = 1000, message = "结案说明不超过 1000 字")
    private String summary;
}
