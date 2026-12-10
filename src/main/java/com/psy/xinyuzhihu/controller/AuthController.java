package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.CounselorActivateDTO;
import com.psy.xinyuzhihu.dto.CounselorRegisterDTO;
import com.psy.xinyuzhihu.dto.LoginDTO;
import com.psy.xinyuzhihu.dto.PsychRegisterDTO;
import com.psy.xinyuzhihu.dto.RegisterDTO;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.service.AuthService;
import com.psy.xinyuzhihu.vo.ClassOptionVO;
import com.psy.xinyuzhihu.vo.LoginVO;
import com.psy.xinyuzhihu.vo.UserInfoVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 认证接口。
 *
 * <p>⚠️ 路径**不带 /api**。vite.config.js 的 proxy 已经把 `/api` 前缀 rewrite 掉了：
 * 前端发 `/api/auth/login`，后端收到的是 `/auth/login`。
 * 这里若写 `@RequestMapping("/api/auth")` 会稳定 404，而 F12 里看到的请求路径
 * 完全正常 —— 是这个项目最高频的排查陷阱，已在 vite.config.js、application.yml
 * 与 SecurityConfig 三处做了交叉说明。
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public R<LoginVO> login(@Valid @RequestBody LoginDTO dto) {
        return R.ok(authService.login(dto));
    }

    @PostMapping("/register")
    public R<LoginVO> register(@Valid @RequestBody RegisterDTO dto) {
        return R.ok(authService.register(dto));
    }

    /**
     * 辅导员自助注册。
     *
     * <p>注册成功即返回 token（与 {@link #register} 同构），前端拿到就能直接进去。
     * 邀请码**必填**，比对配置里的固定口令；不符时返回业务错误"邀请码错误"
     * （HTTP 仍是 200 —— 全案的信封约定）。理由与代价写在 AuthService.registerCounselor 上。
     *
     * <p>与 {@code /counselor/activate} 是**两条不同的路**：activate 给的是
     * SQL 预置、还没有密码的账号；这个接口一律新建账号（username = 手机号）。
     */
    @PostMapping("/counselor/register")
    public R<LoginVO> registerCounselor(@Valid @RequestBody CounselorRegisterDTO dto) {
        return R.ok(authService.registerCounselor(dto));
    }

    @PostMapping("/counselor/activate")
    public R<LoginVO> activate(@Valid @RequestBody CounselorActivateDTO dto) {
        return R.ok(authService.activate(dto));
    }

    /**
     * 心理老师自助注册（任务10：手机号 + 邀请码 ADMIN）。
     *
     * <p>为什么不复用 {@code /counselor/register} 加一个 role 参数：
     * 两者**必填字段不同** —— 心理老师没有学院/年级（他面对全校）。
     * 合成一个接口后校验注解就没法再表达"这两个字段对辅导员必填、对心理老师必须为空"，
     * 只能退化成服务层手写 if。两个接口各自一个 DTO，边界写在类型上。
     */
    @PostMapping("/psych/register")
    public R<LoginVO> registerPsych(@Valid @RequestBody PsychRegisterDTO dto) {
        return R.ok(authService.registerPsych(dto));
    }

    /**
     * 注册页的三级联动选项（学院 → 年级 → 班级）。
     *
     * <p>匿名可读（SecurityConfig 里 permitAll）：注册页此时还没有 token。
     * 返回的是学籍库里真实存在的班级组合，不含任何人数或风险信息 ——
     * 因此"放开读取"暴露的只是"这所学校有哪些班"这一层。
     *
     * <p>返回**扁平列表**而不是嵌套的树，由前端级联过滤：同一批字段在
     * /counselor/classes 里还要按班各占一行，扁平结构两边共用同一套字段名。
     */
    @GetMapping("/classes")
    public R<List<ClassOptionVO>> classes() {
        return R.ok(authService.classOptions());
    }

    /**
     * 当前登录用户。
     *
     * <p>返回体就是 userInfo 对象**本身**，不是 {@code {token, role, userInfo}}。
     * 依据是 stores/user.js 的 fetchMe：
     * <pre>
     *   const info = await authApi.getMe()
     *   userInfo.value = info          // 直接当 userInfo 用，没有再取一层 .userInfo
     * </pre>
     * 这里若也套一层，刷新页面后 userInfo 会变成 {token, role, userInfo}，
     * role 取值变成 undefined，守卫立刻把人踢回登录页 —— 表现为"一刷新就掉登录态"。
     */
    @GetMapping("/me")
    public R<UserInfoVO> me() {
        return R.ok(UserInfoVO.from(SecurityUtils.getLoginUser()));
    }

    /**
     * 退出登录。
     *
     * <p>无状态 JWT 没有服务端会话可清，真正的清理在前端（清 localStorage 里的
     * token 与 userInfo）。这个接口返回成功即可，存在的意义是给前端一个
     * "发得出去、失败也能兜住"的调用点（userStore.logout 里 try/catch 了它）。
     *
     * <p>刻意不做 token 黑名单：那需要 Redis 或一张表，而本项目的 token 有效期
     * 只有 12 小时，为一个演示系统引入吊销列表的复杂度换不来实际收益。
     */
    @PostMapping("/logout")
    public R<Void> logout() {
        return R.ok(null, "已退出登录");
    }
}
