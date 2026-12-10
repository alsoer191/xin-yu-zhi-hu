package com.psy.xinyuzhihu.common;

/**
 * 业务响应码。
 *
 * <p>刻意很小：前端只对 <b>200</b>（成功）和 <b>401</b>（未登录）有特殊分支，
 * 其余一切 code 的行为完全相同——reject + 弹 msg。所以不必造一张几十个码的表，
 * 多出来的码只是给后端自己看的分类标签，对前端是噪声。
 *
 * <p>⚠️ 401 是**唯一**有语义的失败码，不要用它表达"参数错误"之类的事情：
 * 前端收到 401 会立刻清 token 并跳转登录页，用户在填表途中被踢出去。
 */
public enum ResultCode {

    SUCCESS(200, "ok"),

    /** 参数校验失败 / 业务规则拒绝（mock 的 MockBizError 默认码也是 400） */
    BAD_REQUEST(400, "请求参数有误"),

    /** 未登录或 token 失效 —— 前端据此跳登录页 */
    UNAUTHORIZED(401, "登录状态已失效，请重新登录"),

    /** 已登录但无权访问该资源（如学生访问辅导员接口） */
    FORBIDDEN(403, "无权访问该资源"),

    NOT_FOUND(404, "请求的资源不存在"),

    ERROR(500, "系统繁忙，请稍后重试");

    private final Integer code;
    private final String msg;

    ResultCode(Integer code, String msg) {
        this.code = code;
        this.msg = msg;
    }

    public Integer getCode() {
        return code;
    }

    public String getMsg() {
        return msg;
    }
}
