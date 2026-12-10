package com.psy.xinyuzhihu.common;

/**
 * 统一响应信封。
 *
 * <p>契约（全前端只有一处解包：src/utils/request.js 的响应拦截器）：
 * <pre>
 *   { "code": 200, "msg": "ok", "data": ... }
 * </pre>
 * 前端行为逐条对应：
 * <ul>
 *   <li>{@code code === 200} → 拦截器直接返回 {@code body.data}，业务层拿不到信封</li>
 *   <li>{@code code === 401} → 走 handleUnauthorized（清 token 并跳登录）</li>
 *   <li>其它 code → Promise.reject，并弹 ElMessage（除非请求标了 silent）</li>
 *   <li>响应体里**没有** {@code code} 键 → 原样透传，不解包</li>
 * </ul>
 *
 * <p>⚠️ 因此三个字段的名字一个都不能改：改 {@code data} 为 {@code result}、
 * 或把成功码从 200 改成 0，前端不会报错，只会「所有页面数据都是 undefined」。
 * 这与 mock 的 <code>ok()</code>/<code>fail()</code> 是同一份契约，两侧必须逐字段一致。
 *
 * <p>另外：{@code data} 为 null 时**要**序列化出 {@code "data": null}，不能省略——
 * 前端用 {@code 'code' in body} 判断是不是信封，字段缺失会让它按裸响应处理。
 * 所以这里不要加 @JsonInclude(NON_NULL)。（分级披露要求"某字段整个不存在"的
 * 场景在 VO 层用 @JsonInclude 单独处理，与信封无关。）
 */
public class R<T> {

    private Integer code;
    private String msg;
    private T data;

    public R() {
    }

    public R(Integer code, String msg, T data) {
        this.code = code;
        this.msg = msg;
        this.data = data;
    }

    /** 成功，无数据 */
    public static <T> R<T> ok() {
        return new R<>(ResultCode.SUCCESS.getCode(), "ok", null);
    }

    /** 成功，带数据 */
    public static <T> R<T> ok(T data) {
        return new R<>(ResultCode.SUCCESS.getCode(), "ok", data);
    }

    /** 成功，带数据与自定义提示（mock 的 ok(data, msg) 同签名） */
    public static <T> R<T> ok(T data, String msg) {
        return new R<>(ResultCode.SUCCESS.getCode(), msg, data);
    }

    /** 失败，默认 500（mock 的 {@code fail(msg)} 默认码也是 500，保持一致） */
    public static <T> R<T> fail(String msg) {
        return new R<>(ResultCode.ERROR.getCode(), msg, null);
    }

    public static <T> R<T> fail(String msg, Integer code) {
        return new R<>(code, msg, null);
    }

    public static <T> R<T> fail(ResultCode rc) {
        return new R<>(rc.getCode(), rc.getMsg(), null);
    }

    public static <T> R<T> fail(ResultCode rc, String msg) {
        return new R<>(rc.getCode(), msg, null);
    }

    public Integer getCode() {
        return code;
    }

    public void setCode(Integer code) {
        this.code = code;
    }

    public String getMsg() {
        return msg;
    }

    public void setMsg(String msg) {
        this.msg = msg;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }
}
