package com.psy.xinyuzhihu.dto;

import lombok.Data;

/**
 * 开始测评（或进入下一级）的请求体。
 *
 * <p>前端 store 的 {@code start(targetLevel)} 只发 {@code {level}}，**不带 sessionId** ——
 * 所以二级/三级的"续接同一会话"必须由服务端自己认领（见 AssessmentService.start）。
 * 这不是可以随手改的前端疏忽：它已经过 P3 验收，改前端要重新验收一遍。
 */
@Data
public class AssessmentStartDTO {

    /** 1 一级普筛 / 2 二级重点筛查 / 3 三级危机评估；缺省按 1 处理 */
    private Integer level;

    public int resolvedLevel() {
        return level == null ? 1 : level;
    }
}
