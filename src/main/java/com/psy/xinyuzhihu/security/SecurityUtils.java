package com.psy.xinyuzhihu.security;

import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.common.ResultCode;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 当前登录用户的静态取用口。
 *
 * <p>做成静态方法而不是每个 Controller 注入一个 Bean，是为了让"取当前用户"这件事
 * 足够便宜，从而没有理由去用请求参数代替它。
 *
 * <p>⚠️ 这是整个数据权限体系的**唯一取值口**。任何地方要拿当前用户的 college/grade，
 * 都必须走这里（最终落在 ScopeHelper 上），**绝不能**从 @RequestParam / @RequestBody 取。
 * 答辩演示脚本正是基于这一点：辅导员登录后把 URL 里的 college 改成别的学院，
 * 结果不变 —— 因为后端根本不读那个参数。
 */
public final class SecurityUtils {

    private SecurityUtils() {
    }

    /**
     * 取当前登录用户。
     *
     * @throws BizException 未登录时抛 401。会有这个分支的原因是：
     *                      Security 过滤器链只保证"受保护路径必须带有效 token"，
     *                      而 @Async、定时任务、事件监听这些脱离请求线程的调用点
     *                      拿到的 SecurityContext 是空的。
     */
    public static LoginUser getLoginUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof LoginUser loginUser)) {
            throw BizException.unauthorized(ResultCode.UNAUTHORIZED.getMsg());
        }
        return loginUser;
    }

    /** 未登录时返回 null（用于"可选登录"的场景，如公开量表预览） */
    public static LoginUser getLoginUserOrNull() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof LoginUser loginUser)) {
            return null;
        }
        return loginUser;
    }

    public static Long getUserId() {
        return getLoginUser().getId();
    }

    public static boolean isCounselor() {
        LoginUser user = getLoginUserOrNull();
        return user != null && user.isCounselor();
    }
}
