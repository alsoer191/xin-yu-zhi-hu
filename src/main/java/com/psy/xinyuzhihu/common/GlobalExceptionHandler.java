package com.psy.xinyuzhihu.common;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
// * 全局异常 → 统一信封。
// *
 * <p>与 mock 的 index.js 分发逻辑一一对应：MockBizError → fail 信封，
 * 其余异常 → 500 信封。「本地跑通、接后端必炸」最常见的原因就是这里漏了一类异常，
 * 默认被 Spring 转成 HTML 错误页或 HTTP 500 空体，前端两个分支都接不住。
 *
 * <h3>⚠️ 最重要的一条：所有响应都是 HTTP 200</h3>
 * 这些方法都返回 R（POJO），没有 @ResponseStatus，因此 HTTP 状态码恒为 200，
 * 业务码只在信封里。**这是刻意的，不能改成 @ResponseStatus(BAD_REQUEST)。**
 *
 * <p>原因在前端 utils/request.js：axios 的响应拦截器是两段式——
 * <pre>
 *   service.interceptors.response.use(onFulfilled, onRejected)
 * </pre>
 * 只有 HTTP 2xx 才走 onFulfilled，而解包信封、读 body.msg、认 401 的代码**全在
 * onFulfilled 里**。一旦后端用 HTTP 4xx/5xx 返回，axios 直接判为 rejected，落到
 * onRejected，用户看到的是「网络异常，请确认后端服务已启动」——
 * 而服务明明是好的，真正的错误信息「该学号已注册」被丢掉了。
 * 更糟的是 401 也会走这条路，于是"未登录"永远触发不了跳登录页的分支。
 *
 * <p>mock 之所以没暴露这个问题，是因为它是 axios adapter 层的假响应，
 * HTTP 状态天然恒为 200。切到真实后端后这是第一个会踩的坑。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** 业务异常：消息直接给用户看，是预期内的错误，不打堆栈 */
    @ExceptionHandler(BizException.class)
    public R<Void> handleBiz(BizException e, HttpServletRequest req) {
        log.warn("业务异常 {} {} → code={} msg={}", req.getMethod(), req.getRequestURI(), e.getCode(), e.getMessage());
        return R.fail(e.getMessage(), e.getCode());
    }

    /**
     * @Valid 校验失败（@RequestBody）。
     * 只取第一条字段错误：前端是单行 ElMessage 展示，拼一串会很吵。
     */
    @ExceptionHandler({MethodArgumentNotValidException.class, BindException.class})
    public R<Void> handleValidation(BindException e, HttpServletRequest req) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(FieldError::getDefaultMessage)
                .orElse(ResultCode.BAD_REQUEST.getMsg());
        log.warn("参数校验失败 {} {} → {}", req.getMethod(), req.getRequestURI(), msg);
        return R.fail(msg, ResultCode.BAD_REQUEST.getCode());
    }

    /**
     * 请求体不是合法 JSON / 类型不匹配（例如把 "abc" 传给 Long 字段）。
     *
     * <p>对**时间字段**单独说人话。这条路径的原始日志长这样：
     * <pre>
     *   JSON parse error: Java 8 date/time type `java.time.LocalTime` not supported
     *       by default: add Module "com.fasterxml.jackson.datatype:jackson-datatype-jsr310"
     *   或 Cannot deserialize value of type `java.time.LocalTime` from String "14:00:00.000"
     * </pre>
     * 学生/老师看到的却是「请求数据格式有误」，等于什么都没说 ——
     * 排班页的"自定义时段"曾经连弹三遍这句，而真正的原因只是某个时间没选全。
     * 日期时间类字段的解析失败几乎总是"页面没填全"，所以单独给一句能照做的提示。
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public R<Void> handleUnreadable(HttpMessageNotReadableException e, HttpServletRequest req) {
        log.warn("请求体解析失败 {} {}：{}", req.getMethod(), req.getRequestURI(), e.getMessage());
        String raw = String.valueOf(e.getMessage());
        if (raw.contains("java.time") || raw.contains("LocalTime") || raw.contains("LocalDate")) {
            return R.fail("时间没选全或格式不对：请重新选择日期与开始/结束时间（如 2026-11-12、14:00）",
                    ResultCode.BAD_REQUEST.getCode());
        }
        return R.fail("请求数据格式有误", ResultCode.BAD_REQUEST.getCode());
    }

    /**
     * 路径不存在。
     *
     * <p>Spring 6.1 起，静态资源兜底会抛 NoResourceFoundException。
     * 不接这个异常的话，前端访问一个拼错的接口会拿到 404 HTML，
     * 拦截器读不到 code 就把整个 HTML 当 data 返回，页面报"数据不存在"之类的二次错误，
     * 掩盖了真正的 404。接住它，前端至少能看到「Mock 未实现/接口不存在」这类明确信号。
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public R<Void> handleNotFound(NoResourceFoundException e, HttpServletRequest req) {
        log.warn("路径不存在 {} {}", req.getMethod(), req.getRequestURI());
        return R.fail("接口不存在：" + req.getRequestURI(), ResultCode.NOT_FOUND.getCode());
    }

    /**
     * 已登录但无权限。
     *
     * <p>注意：URL 级的规则（SecurityConfig 里 requestMatchers(...).hasRole(...)）
     * 由 ExceptionTranslationFilter 在进入 MVC 之前处理，走 AuthEntryPoint/AccessDeniedHandler，
     * **不会**到这里。这里接的是 @PreAuthorize 或业务代码里主动抛的情况。
     */
    @ExceptionHandler(AccessDeniedException.class)
    public R<Void> handleAccessDenied(AccessDeniedException e, HttpServletRequest req) {
        log.warn("越权访问 {} {}", req.getMethod(), req.getRequestURI());
        return R.fail(ResultCode.FORBIDDEN);
    }

    /**
     * 数据完整性冲突（唯一键、外键、非空约束）。
     *
     * <p>不接这一类的话会掉进下面的兜底，给用户一句「系统繁忙」—— 而真实原因
     * 往往是「这个手机号已经被注册了」。并发注册时**数据库才是最终裁决者**
     * （AuthService 里 exists + insert 是 check-then-act，挡不住同时提交的两个请求；
     * 真正兜住的是 sys_user 上的 uk_user_phone 唯一索引），
     * 所以这条路径必须能说人话。
     *
     * <p>⚠️ 同样**不回显 e.getMessage()**：SQL Server 的原文形如
     * "Violation of UNIQUE KEY constraint 'uk_user_phone'..."，含索引名与表名，
     * 等于把库结构透给用户。原文打进日志即可。
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public R<Void> handleDataIntegrity(DataIntegrityViolationException e, HttpServletRequest req) {
        log.warn("数据完整性冲突 {} {}：{}", req.getMethod(), req.getRequestURI(), e.getMessage());
        return R.fail("该信息已被占用，请核对后重试", ResultCode.BAD_REQUEST.getCode());
    }

    /**
     * 兜底。
     *
     * <p>⚠️ 返回给前端的 msg 是固定文案，**不回显 e.getMessage()**：
     * 里面常含表名、列名、SQL 片段甚至连接串，等于把库结构透给用户。
     * 真实原因完整打进日志（含堆栈），排查时看日志即可。
     */
    @ExceptionHandler(Exception.class)
    public R<Void> handleOther(Exception e, HttpServletRequest req) {
        log.error("未预期异常 {} {}", req.getMethod(), req.getRequestURI(), e);
        return R.fail(ResultCode.ERROR);
    }
}
