package com.psy.xinyuzhihu.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.common.ResultCode;
import com.psy.xinyuzhihu.security.AuthEntryPoint;
import com.psy.xinyuzhihu.security.JwtAuthenticationFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * 安全配置。
 *
 * <h3>这里是真正的安全边界</h3>
 * 前端 src/router/guard.js 的角色分流只是 **UX 层**（不让用户点到看不到的菜单），
 * 任何人打开 F12 改 localStorage 里的 role 就能绕过。数据隔离的实际执行点是这张表
 * 加 ScopeHelper 的 where 条件。答辩时应主动说明这个区分 ——
 * "我用前端做了权限"和"我把权限放在后端、前端只做体验"是两个分数段。
 *
 * <p>⚠️ 路径一律**不带 /api**：vite.config.js 的 proxy 已经把前缀 rewrite 掉了。
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final AuthEntryPoint authEntryPoint;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter,
                          AuthEntryPoint authEntryPoint) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.authEntryPoint = authEntryPoint;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        // BCrypt 自带盐，同一密码每次哈希都不同。因此**不能**用字符串相等判断密码，
        // 必须用 encoder.matches(raw, encoded)。
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, ObjectMapper objectMapper) throws Exception {
        http
                // 前后端分离 + 无状态 token，不需要 CSRF 保护。
                // （CSRF 针对的是"浏览器自动携带 Cookie"的场景，本项目凭证在 Authorization 头里，
                //   不会随跨站请求自动发送。）
                .csrf(AbstractHttpConfigurer::disable)
                // 关掉默认表单登录与 Basic：它们会注入自己的登录页和弹窗，
                // 把 API 的 401 变成 302 跳转，前端拿到的就是 HTML 而不是信封
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))

                .authorizeHttpRequests(auth -> auth
                        // 放开 CORS 预检：预检请求不带 Authorization 头，
                        // 若被要求认证，浏览器会看到预检失败并报"跨域错误"，
                        // 而真正的原因与跨域无关
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()

                        // 认证入口：登录/注册/激活必须匿名可访问
                        // /auth/classes 是注册页的三级联动选项，同样必须在未登录时可读
                        // （它只返回"有哪些班级"，不含人数与风险等级）
                        .requestMatchers("/auth/login", "/auth/register", "/auth/counselor/register",
                                "/auth/counselor/activate", "/auth/psych/register",
                                "/auth/classes").permitAll()
                        // AI 树洞：状态只读、不含模型调用，放行；对话每次调用都花模型额度，
                        // 必须是登录用户，避免匿名刷掉 DeepSeek 额度。
                        // 任务13 之后 /ai/history 与 /ai/session 也要登录 —— 它们按 userId
                        // 校验会话归属，匿名进来只能看到空列表，但没必要放行。
                        .requestMatchers("/ai/status").permitAll()
                        .requestMatchers("/ai/chat", "/ai/history", "/ai/session").authenticated()
                        // 干预方案封面图等静态资源
                        .requestMatchers("/img/**", "/static/**").permitAll()

                        // 辅导员专属：数据权限、预警、干预、学生名册
                        // （/stats/** 不在这里，见下面：它心理老师也要用，单列）
                        .requestMatchers("/alert/**", "/intervention/**", "/counselor/**")
                        .hasRole("COUNSELOR")

                        // 统计（数据大屏）。心理老师端有"全校大屏"（任务10），
                        // 与辅导员的学院大屏是同一批聚合接口，区别只在数据范围：
                        // 辅导员被 ScopeHelper 收窄到自己学院年级，心理老师是全库
                        // —— 这个分流在 StatsService.scopeOrNull 里做，
                        // 不能靠"给 psych 多开一条 /stats 权限"之外的任何捷径，
                        // 否则 psych 会带着空学院走进 fail-closed 拿到全 0。
                        .requestMatchers("/stats/**").hasAnyRole("COUNSELOR", "PSYCH")

                        /*
                         * 心理老师（psych）—— 任务10/11 的新角色。
                         *
                         * ⚠️ 它**不是**辅导员权限的超集，也不是子集，是另一套取数关系：
                         *   辅导员："我学院年级的所有学生"（地域范围，按 college/grade 过滤）；
                         *   心理老师："辅导员推送给我的学生"（指派关系，按推送记录过滤）。
                         * 所以两者各管各的路径前缀，互不放开 —— 让 psych 也能访问 /alert/**
                         * 会立刻打破"辅导员只管普通学生、高危推给心理老师"这条工作流。
                         *
                         * /booking/** 学生、心理老师、辅导员都要用（学生下单、老师接单），
                         * 因此按方法区分：学生只能建单与看自己的，老师的接口单独在 /psych/** 下。
                         */
                        .requestMatchers("/psych/**").hasRole("PSYCH")

                        // 学生专属：测评与个人看板
                        // /knowledge/** 也归学生：它按会话与评分推导科普内容，
                        // 内容本身不敏感，但推导过程要读本人的测评记录
                        .requestMatchers("/student/**", "/assessment/**", "/knowledge/**")
                        .hasRole("STUDENT")

                        /*
                         * 适配方案智能体（任务5）：只有学生用。
                         * 老师端要看"我推的干预方案"走 /intervention/** 与 /student/{id}/**，
                         * 那条路是另一个视角，不能在这里放开 —— 否则同一个 URL 对不同角色
                         * 返回不同数据，越权判断就散了。
                         */
                        .requestMatchers("/plan/**").hasRole("STUDENT")

                        // 量表元信息与学生、辅导员都可能读（辅导员预览题目）
                        .requestMatchers("/scale/**").hasAnyRole("STUDENT", "COUNSELOR")

                        /*
                         * 预约（任务9）：三种角色都要用 ——
                         *   学生：看可约时段、下单、取消自己的预约、写反馈；
                         *   心理老师：看自己的日程与待处理预约（主要在 /psych/** 下，这里兜底读）；
                         *   辅导员：需要看"我推的学生约上了没有"。
                         *
                         * 意图层面的区分写在服务层（谁的预约只能谁动），
                         * 不放在 URL 上：同一个 /booking/mine 对三种角色含义不同
                         * （学生=我的预约、老师=找我的预约），拆成三个路径只会让前端多写分支，
                         * 而越权风险并没有降低 —— 真正的判定必须在服务层按当前用户 id 收口。
                         */
                        .requestMatchers("/booking/**").hasAnyRole("STUDENT", "COUNSELOR", "PSYCH")

                        /*
                         * 高危推送（任务11）：辅导员推、心理老师接。
                         * 两者共用一组 URL，动作区分在 ReferralService 里按角色做 ——
                         * 所以这里只做"这两个角色可以进来"，
                         * 不能改成 hasRole("COUNSELOR") 或 hasRole("PSYCH") 中的任何一个。
                         */
                        .requestMatchers("/referral/**").hasAnyRole("COUNSELOR", "PSYCH")

                        /*
                         * AI 个案会诊（任务11「AI管理」/ 任务9 辅导员端 AI）。
                         *
                         * ⚠️ 必须写在上面那行 "/ai/chat", "/ai/history", "/ai/session" 的
                         * .authenticated() **之后**：Spring Security 按声明顺序匹配，先命中先返回，
                         * 放到前面会被 .authenticated() 吃掉（学生也能调 —— 这是真正的越权）。
                         * 反过来，写成 "/ai/**" 的 hasAnyRole 又会把学生树洞一起锁死。
                         * 所以只能单独点名这一条前缀。
                         */
                        .requestMatchers("/ai/counsel/**").hasAnyRole("COUNSELOR", "PSYCH")

                        /*
                         * AI 数据助手（优化7 后半：老师端可对话询问当前管理情况）。
                         *
                         * 同理必须写在 .authenticated() 之后。它与上面 /ai/counsel 是两件事：
                         * counsel 看单个学生、要老师自己挑人；staff 回答面上的统计问题，
                         * 因此它的返回值里有全校/全院人数 —— 学生拿到就等于越权。
                         */
                        .requestMatchers("/ai/staff/**").hasAnyRole("COUNSELOR", "PSYCH")

                        /*
                         * 总智能体助手：老师/辅导员共用同一个入口。
                         * 它内部转移给 /ai/staff 与个案会诊，两条路各自的数据范围校验
                         * 仍然生效（StaffHubService 只负责问路，不做数据裁剪）——
                         * 所以这里放开到同一组角色是安全的。
                         */
                        .requestMatchers("/ai/hub/**").hasAnyRole("COUNSELOR", "PSYCH")

                        /*
                         * 心理知识助手（用户 2026-11-19：辅导员安抚非高危学生时怎么说话）。
                         *
                         * 它一个学生记录都不查 —— 只把 knowledge_topic 里挑出来的条目
                         * 交给模型组织语言。放开到 COUNSELOR / PSYCH 是因为心理老师
                         * 同样在带不高危的学生；学生端不开放（学生自己读科普走
                         * /knowledge/**，不需要"教我怎么劝人"）。
                         */
                        .requestMatchers("/ai/knowledge/**").hasAnyRole("COUNSELOR", "PSYCH")

                        // 其余（含 /auth/me、/auth/logout）需要登录
                        .anyRequest().authenticated())

                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(authEntryPoint)
                        // 已登录但角色不符 → 同样输出 HTTP 200 + 信封 403。
                        // 理由与 AuthEntryPoint 完全相同（见该类的注释）：
                        // 默认的 403 会让前端落到 axios 的 rejected 分支，显示"网络异常"。
                        .accessDeniedHandler((req, res, e) -> writeEnvelope(res, objectMapper,
                                R.fail(ResultCode.FORBIDDEN))))

                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private static void writeEnvelope(HttpServletResponse response, ObjectMapper mapper, R<?> body)
            throws java.io.IOException {
        // 已在 AuthEntryPoint 里说明过：HTTP 状态必须是 200，业务码放信封
        if (response.isCommitted()) return;
        response.setStatus(HttpStatus.OK.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write(mapper.writeValueAsString(body));
    }
}
