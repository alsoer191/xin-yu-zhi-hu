package com.psy.xinyuzhihu.common;

/**
 * 业务异常。
 *
 * <p>对应 mock 里的 {@code MockBizError}：抛出后由 GlobalExceptionHandler 转成
 * {@code {code, msg, data:null}} 信封。**不需要**在业务代码里 try/catch 成 R.fail()，
 * 否则会出现"同一类错误两种写法"，而且 catch 住的堆栈丢了，排查时看不到出错位置。
 *
 * <p>默认码 400 而非 500，与 mock 一致：这类错误是"用户输入/业务规则不允许"，
 * 不是系统故障。前端两者表现相同（都 reject + 弹 msg），但日志里能区分开。
 */
public class BizException extends RuntimeException {

    private final Integer code;

    public BizException(String msg) {
        this(msg, ResultCode.BAD_REQUEST.getCode());
    }

    public BizException(String msg, Integer code) {
        super(msg);
        this.code = code;
    }

    public BizException(ResultCode rc) {
        this(rc.getMsg(), rc.getCode());
    }

    public BizException(ResultCode rc, String msg) {
        this(msg, rc.getCode());
    }

    public Integer getCode() {
        return code;
    }

    /**
     * 未登录/凭证失效。
     *
     * <p>刻意做成静态工厂：401 是唯一会改变前端行为的码（清 token 跳登录），
     * 用它时应该让调用点一眼看出来是"要踢人下线"，而不是随手写个数字。
     * 更常见的情况是根本没走到这里——Security 过滤器链会先拦下无 token 的请求
     * 交给 AuthEntryPoint。这个方法用于"token 有效但用户已被删除/停用"等场景。
     */
    public static BizException unauthorized(String msg) {
        return new BizException(msg, ResultCode.UNAUTHORIZED.getCode());
    }

    /**
     * 已登录但无权访问（403）。
     *
     * <p>⚠️ 别拿它替代 {@link #unauthorized(String)}：401 会把用户踢下线，403 不会。
     * "这条预约不是你的"要用 403 —— 用户是登录着的，只是不能动这条数据；
     * 用 401 会让学生填到一半被弹回登录页，还以为自己太久没操作。
     */
    public static BizException forbidden(String msg) {
        return new BizException(msg, ResultCode.FORBIDDEN.getCode());
    }
}
