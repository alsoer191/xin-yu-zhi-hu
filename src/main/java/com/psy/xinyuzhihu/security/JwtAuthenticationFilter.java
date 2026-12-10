package com.psy.xinyuzhihu.security;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 从 Authorization: Bearer 头还原登录态。
 *
 * <p>只做"设置认证信息"这一件事，**不做拒绝**：token 无效就什么都不设，
 * 让后面的授权规则自然拒绝并交给 AuthEntryPoint 输出统一信封。
 * 在这里直接写 401 响应会导致两处输出格式不一致（一处信封、一处可能是别的东西），
 * 而且放行/拦截的判断散落在过滤器里，很难看出哪些路径是真正受保护的。
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    private final JwtUtil jwtUtil;
    private final UserDetailsServiceImpl userDetailsService;

    public JwtAuthenticationFilter(JwtUtil jwtUtil, UserDetailsServiceImpl userDetailsService) {
        this.jwtUtil = jwtUtil;
        this.userDetailsService = userDetailsService;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {

        String token = jwtUtil.resolve(request.getHeader("Authorization"));

        // 已有认证信息就不覆盖：避免在同一个请求里重复查库
        if (token != null && SecurityContextHolder.getContext().getAuthentication() == null) {
            Claims claims = jwtUtil.parse(token);

            if (claims != null) {
                try {
                    // 关键：按 username **回库加载**，而不是信任 token 里的 claim。
                    // 数据权限范围（college/grade）与账号启用状态都必须以数据库为准，
                    // 否则调岗/停用要等到 token 过期才生效（默认 12 小时）。
                    UserDetails user = userDetailsService.loadUserByUsername(claims.getSubject());

                    if (user.isEnabled()) {
                        UsernamePasswordAuthenticationToken authentication =
                                new UsernamePasswordAuthenticationToken(
                                        user, null, user.getAuthorities());
                        authentication.setDetails(
                                new WebAuthenticationDetailsSource().buildDetails(request));
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                    } else {
                        log.debug("账号已停用，忽略 token：{}", claims.getSubject());
                    }
                } catch (UsernameNotFoundException e) {
                    // token 合法但账号已被删除：同样只是"不设置认证"，不抛给用户看
                    log.debug("token 指向的账号不存在：{}", claims.getSubject());
                }
            }
        }

        filterChain.doFilter(request, response);
    }
}
