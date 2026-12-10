package com.psy.xinyuzhihu.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.common.ResultCode;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * 未认证请求的响应体。
 *
 * <h3>⚠️ 这里刻意返回 HTTP 200，而不是 HTTP 401</h3>
 *
 * <p>看起来违反常理，但它是本项目前端契约的硬性要求。前端 utils/request.js 是：
 * <pre>
 *   service.interceptors.response.use(onFulfilled, onRejected)
 * </pre>
 * axios 只在 HTTP 2xx 时走 onFulfilled，而**解包信封、识别 401、跳登录页的代码
 * 全在 onFulfilled 里**（`if (body.code === 401) handleUnauthorized(...)`）。
 *
 * <p>若这里返回 HTTP 401，axios 直接判为 rejected，落到 onRejected 分支，
 * 用户看到的是「网络异常，请确认后端服务已启动」—— 一个把"登录过期"
 * 误导成"后端没开"的错误提示，而且**永远跳不回登录页**，页面卡在空白或报错态。
 *
 * <p>所以：HTTP 状态码保持 200，把 401 放进信封的 code 字段。
 * 业务语义（未登录）一点没丢，前端也能走到正确的分支。
 * 这与 mock 的行为也一致 —— mock 是 axios adapter 层的假响应，HTTP 状态天然是 200。
 */
@Component
public class AuthEntryPoint implements AuthenticationEntryPoint {

    private static final Logger log = LoggerFactory.getLogger(AuthEntryPoint.class);

    private final ObjectMapper objectMapper;

    public AuthEntryPoint(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        log.debug("未认证访问 {} {}：{}", request.getMethod(), request.getRequestURI(),
                authException.getMessage());

        // 若响应已提交（极少见），再写会抛 IllegalStateException，先让出去
        if (response.isCommitted()) {
            return;
        }

        response.setStatus(HttpStatus.OK.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        // 禁用缓存，避免中间层把某个用户的 401 复用给另一个用户
        response.setHeader("Cache-Control", "no-store");

        R<Void> body = R.fail(ResultCode.UNAUTHORIZED);
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
