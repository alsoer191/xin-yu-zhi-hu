package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.dto.CounselorActivateDTO;
import com.psy.xinyuzhihu.dto.CounselorRegisterDTO;
import com.psy.xinyuzhihu.dto.LoginDTO;
import com.psy.xinyuzhihu.dto.PsychRegisterDTO;
import com.psy.xinyuzhihu.dto.RegisterDTO;
import com.psy.xinyuzhihu.entity.InviteCode;
import com.psy.xinyuzhihu.entity.SysClassOption;
import com.psy.xinyuzhihu.entity.SysStudentInfo;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.mapper.InviteCodeMapper;
import com.psy.xinyuzhihu.mapper.SysClassOptionMapper;
import com.psy.xinyuzhihu.mapper.SysStudentInfoMapper;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import com.psy.xinyuzhihu.security.JwtUtil;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.vo.ClassOptionVO;
import com.psy.xinyuzhihu.vo.LoginVO;
import com.psy.xinyuzhihu.vo.UserInfoVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 认证：登录、注册、辅导员激活。
 *
 * <p>没有用 AuthenticationManager + DaoAuthenticationProvider 那套：
 * 本项目需要按 role 给出不同文案（"该学号尚未注册" / "辅导员账号不存在或未激活"），
 * 而 Provider 抛出的 BadCredentialsException 会把"账号不存在"和"密码错误"
 * 统一成一句"用户名或密码错误"。那种统一是**有意的安全设计**（避免账号枚举），
 * 但本项目的学号是公开名单，枚举风险不成立，而演示时的可读性更重要。
 * 这个取舍是主动的，不是不知道那套机制。
 *
 * <h3>身份模型：username 仍是唯一的凭证列</h3>
 * <p>注册时写 {@code username = phone}，登录时先按 username 查、
 * 查不到再按 phone 回退。这样两件事同时成立：
 * <ul>
 *   <li>新账号完全用手机号，不需要学号；</li>
 *   <li>存量账号（username 还是学号、phone 是 60_phone_identity.sql 回填的）
 *       用学号或手机号都能登进来，**一次性的 username 迁移脚本都不需要** ——
 *       那会让历史测评记录里的归属快照与登录名对不上。</li>
 * </ul>
 * 之所以不改 username 的语义：它上面有 {@code UQ_sys_user_login} 唯一约束，
 * 而且是 JWT 的 subject（{@code JwtAuthenticationFilter} 拿它调 loadUserByUsername），
 * 换语义要连着改鉴权链路，而"加一条回退查询"改一个方法就够了。
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    /** 手机号形态。与 {@link RegisterDTO#PHONE_REGEX} 同源，这里只用于文案分支，不参与校验 */
    private static final Pattern PHONE = Pattern.compile(RegisterDTO.PHONE_REGEX);

    /**
     * 新密码允许的字符集与长度。
     *
     * <p>刻意<b>不</b>强制"必须含字母+数字"：预置账号的初始密码就是 {@code 123456}，
     * 学生把它改回去、或管理员给某人重设成纯数字，都应被允许；真正危险的是
     * "改密码不要旧密码"（已拦）和"密码短到一秒爆破"（这里拦 6 位下限）。
     * 想收紧强度时改这一个正则即可，别在 DTO 上再加 {@code @Pattern}。
     */
    private static final Pattern PASSWORD_PATTERN = Pattern.compile("^[\\x20-\\x7E]{6,64}$");

    private final SysUserMapper sysUserMapper;
    private final SysStudentInfoMapper sysStudentInfoMapper;
    /**
     * 班级选项的数据源（注册页三级联动 + 注册时的班级归属校验）。
     *
     * <p>用 {@code sys_class_option} 而不是 {@code sys_student_info}：后者是名册，
     * 只包含**已经有学生**的班级。如果选项从名册派生，
     * 一个刚开设、还没人注册的专业就永远注册不进来 —— 死锁。
     */
    private final SysClassOptionMapper sysClassOptionMapper;
    private final InviteCodeMapper inviteCodeMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtUtil jwtUtil;

    /**
     * 辅导员自助注册必填的邀请码（{@code app.counselor.register.invite-code}）。
     *
     * <p>全平台统一的**固定口令**，与 {@code invite_code} 表无关 —— 那张表服务的是
     * 另一条路径（预置账号激活，见 {@link #activate}）。
     *
     * <p>它不构成准入控制（值在配置文件里，前端注册页也直接显示），
     * 挡的是随手填表的人。没有默认值：漏配就让应用起不来，而不是悄悄退化成"谁都能注册"。
     */
    private final String inviteCode;

    /**
     * 心理老师注册必填的邀请码（{@code app.psych.register.invite-code}，任务书要求固定 ADMIN）。
     *
     * <p>与辅导员那条**分开配置**而不是共用一个值：两条路的准入分量不同 ——
     * 心理老师能看到全校高危学生（含危机工单与干预记录），辅导员只看自己学院年级。
     * 共用一个值意味着"想收紧其中一边就得两边一起改"，也意味着任何知道辅导员码的人
     * 顺手就能注册一个全校权限的账号。两个 key 各配一个值，代价只是一行 yml。
     */
    private final String psychInviteCode;

    public AuthService(SysUserMapper sysUserMapper,
                       SysStudentInfoMapper sysStudentInfoMapper,
                       SysClassOptionMapper sysClassOptionMapper,
                       InviteCodeMapper inviteCodeMapper,
                       PasswordEncoder passwordEncoder,
                       JwtUtil jwtUtil,
                       @Value("${app.counselor.register.invite-code}") String inviteCode,
                       @Value("${app.psych.register.invite-code:ADMIN}") String psychInviteCode) {        this.sysUserMapper = sysUserMapper;
        this.sysStudentInfoMapper = sysStudentInfoMapper;
        this.sysClassOptionMapper = sysClassOptionMapper;
        this.inviteCodeMapper = inviteCodeMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtUtil = jwtUtil;
        this.inviteCode = inviteCode;
        this.psychInviteCode = psychInviteCode;
    }

    // ── 登录 ────────────────────────────────────────────────────────────────

    public LoginVO login(LoginDTO dto) {
        /*
         * 角色白名单：只认 student / counselor / psych 三个值。
         *
         * 不能写成 `boolean asCounselor = ...; String role = asCounselor ? "counselor" : "student";`
         * 那样加第三类角色时，前端传 "psych" 会静默落成 student，
         * 症状是"心理老师用对密码却提示尚未注册"—— 排查方向完全跑偏。
         *
         * 未知值一律按 student 处理（保持既有 e2e 契约：不传 role 等同学生）。
         */
        String role = normalizeRole(dto.getRole());
        boolean staff = !"student".equals(role);
        String account = dto.getUsername();

        SysUser user = findByUsername(account, role);
        if (user == null) {
            /*
             * 手机号回退。新账号的 username 就是手机号，上面那次查询已经命中；
             * 走到这里的是**存量账号**（username 仍为学号，phone 由迁移脚本回填）。
             * 这条分支让老账号两种方式都能登录，因而无需迁移 username。
             */
            user = findByPhone(account, role);
        }

        if (user == null) {
            if ("counselor".equals(role)) {
                throw new BizException("辅导员账号不存在或未激活");
            }
            if ("psych".equals(role)) {
                throw new BizException("心理老师账号不存在，请先用邀请码注册");
            }
            /*
             * 学号在名单里但还没注册 → 给出可操作的提示，而不是笼统的"账号不存在"。
             * 只对**形如学号的输入**去查学籍库：手机号不可能出现在 student_no 列里，
             * 拿它去查是白查一次，还会把"没注册过的新同学"错报成"不在本校学籍库中"。
             *
             * ⚠️ 这里与 mock 有一处**有意的行为差异**：mock 允许名单里的任意学生
             *    用统一演示密码直接登录（它把学籍库当成了账号源）。
             *    真实后端的账号源是 sys_user，必须先注册。两个演示账号已预置账号，
             *    所以演示剧本不受影响。
             */
            boolean inRoster = !PHONE.matcher(account).matches()
                    && sysStudentInfoMapper.exists(Wrappers.<SysStudentInfo>lambdaQuery()
                            .eq(SysStudentInfo::getStudentNo, account));
            throw new BizException(inRoster
                    ? "该学号尚未注册，请先注册后再登录"
                    : "该账号尚未注册，请先注册后再登录");
        }

        // BCrypt 必须用 matches：哈希自带随机盐，同一密码每次结果都不同，
        // 用 equals 比较永远为 false
        if (user.getPassword() == null || !passwordEncoder.matches(dto.getPassword(), user.getPassword())) {
            // 辅导员与心理老师的预置账号 password 为 null，会走到这里。
            // 给一句能指引下一步的话，否则用户会以为是密码记错了。
            if (staff && user.getPassword() == null) {
                throw new BizException("该账号尚未激活，请使用邀请码完成激活");
            }
            throw new BizException("密码错误");
        }

        if (user.getStatus() != null && user.getStatus() != 1) {
            // 走到这里的只剩下"被停用"：自助注册的辅导员一律 status=1，
            // 预置账号的 status=0 在上一段就以"尚未激活"报掉了。
            // （原先这里还写着"或待审核"——那个状态随 approve-without-invite 开关一起删了。）
            throw new BizException("账号已停用，请联系管理员");
        }

        LoginUser loginUser = toLoginUser(user);
        log.info("登录成功：{}（{}）", user.getUsername(), user.getRole());
        return LoginVO.of(jwtUtil.generate(user.getId(), user.getUsername(), user.getRole()),
                UserInfoVO.from(loginUser));
    }

    // ── 学生注册 ────────────────────────────────────────────────────────────

    @Transactional
    public LoginVO register(RegisterDTO dto) {
        // @NotNull 已保证非 null，但显式再判一次：这个字段是伦理要求，
        // 万一将来有人把注解改成 @Valid 的其它分组，这里也不会漏
        if (!Boolean.TRUE.equals(dto.getAgreePrivacy())) {
            throw new BizException("请先阅读并同意《隐私政策》与《测评知情同意书》");
        }

        assertPhoneAvailable(dto.getPhone());
        requireClassExists(dto.getCollege(), dto.getGrade(), dto.getClassName());

        SysUser user = new SysUser();
        // 手机号同时占住两列：username 才是凭证列（唯一约束 + JWT subject），
        // phone 供"存量账号按手机号登录"的回退分支使用，也是辅导员名单里的联系方式
        user.setUsername(dto.getPhone());
        user.setPhone(dto.getPhone());
        // 自助注册没有学号，留空。学号列保留给既有账号，不伪造一个。
        user.setStudentNo(null);
        user.setRealName(dto.getRealName());
        user.setRole("student");
        user.setCollege(dto.getCollege());
        user.setGrade(dto.getGrade());
        user.setClassName(dto.getClassName());
        user.setMajor(findMajor(dto.getCollege(), dto.getGrade(), dto.getClassName()));
        user.setPassword(passwordEncoder.encode(dto.getPassword()));
        user.setStatus(1);
        user.setCreateTime(LocalDateTime.now());

        insertUser(user);

        log.info("学生注册成功：{} {}", user.getUsername(), user.getRealName());
        return LoginVO.of(jwtUtil.generate(user.getId(), user.getUsername(), user.getRole()),
                UserInfoVO.from(toLoginUser(user)));
    }

    // ── 辅导员注册（必填固定邀请码）───────────────────────────────────────────

    /**
     * 辅导员自助注册。**必须提交邀请码**，比对的是配置里的固定口令
     * （{@code app.counselor.register.invite-code}，全平台统一），
     * 不是数据库里的 {@code invite_code} 行。
     *
     * <p>为什么从"选填"改成"必填"：选填时它只是一枚**范围锚**（填了就得与学院/年级一致），
     * 于是"填了码"和"没填码"两条路走出来的账号完全一样，码本身不拦任何人。
     * 现在它是准入口令 —— 但仍然要知道：这是个**演示用的固定值**（前端注册页直接显示），
     * 挡的是随手填表的人，不是攻击者。真正的访问控制边界仍然是
     * "填对学院 + 年级就能看到该院该年级全部学生的心理风险数据（含高危工单）"，
     * 这个代价没有因为加了必填码而消失，留档见 docs/决策变更说明.md。
     *
     * <p>因此**不做范围锚定**了：学院/年级就是提交的值，只校验它在学籍库里真实存在。
     * 数据库里的邀请码（带 college/grade 的那种）只服务预置账号激活，见 {@link #activate}。
     *
     * <p>⚠️ 与 {@link #activate} 的区别：activate 服务的是"SQL 预置、password 为 null、
     * status=0"的账号（如 counselor02），要凭邀请码激活并自设密码，**不新建行**；
     * registerCounselor 一律新建一行（username = 手机号），且直接 status=1 可用。
     * 两条路径并存，不要试图合并 —— 它们的输入与前置条件完全不同。
     */
    @Transactional
    public LoginVO registerCounselor(CounselorRegisterDTO dto) {
        assertPhoneAvailable(dto.getPhone());

        // 忽略大小写与首尾空格：这是一个公开的演示口令，卡大小写没有安全收益，
        // 只会在演示现场白拦一次。大小写敏感留给真正的凭证（密码）。
        // null 也归进这一条（@NotBlank 已经拦过，但服务层不该因为少填一个字段就 NPE 成 500）
        String submitted = dto.getInviteCode();
        if (submitted == null || !inviteCode.equalsIgnoreCase(submitted.trim())) {
            throw new BizException("邀请码错误");
        }

        // 学院 + 年级必须真实存在：否则会造出"不存在的学院"这种脏范围，
        // 后果是这个人登录后一个班级都看不到，却不知道哪里错了。
        // 用班级数据反推而不是另建一张学院表 —— 学籍库是学院范围的唯一真源。
        boolean scopeExists = sysStudentInfoMapper.exists(Wrappers.<SysStudentInfo>lambdaQuery()
                .eq(SysStudentInfo::getCollege, dto.getCollege())
                .eq(SysStudentInfo::getGrade, dto.getGrade()));
        if (!scopeExists) {
            throw new BizException("所选学院/年级在学籍库中不存在，请核对后重试");
        }

        /*
         * ⚠️ 光"学籍库里存在"不够，还要确认这个范围里**有学生账号**。
         *
         * ── 为什么需要这一道 ──
         * 辅导员的全部可见数据都靠 (college, grade) 这个范围过滤
         * （见 ScopeHelper）。范围里没有学生账号时：
         *   · 数据大屏：学生总数 0、学院分布空、风险分布空、趋势空
         *   · 工作台 / 学生档案 / 班级总览：全是空列表
         * 而注册**会成功**，于是他登录后看到一个全空的系统，
         * 既不知道是自己选错了范围、也不知道该找谁 —— 只会来问"是不是坏了"。
         *
         * ── 为什么会存在"有学籍、没账号"的范围 ──
         * sys_student_info（学籍库）与 sys_user（账号）是两件事：
         * 学籍库是**学校开设的班级名册**，账号是**实际注册使用的人**。
         * 名册里的班级远多于注册人数，所以必然存在这种范围 ——
         * 这不是脏数据，是这两张表本来的分工。
         *
         * ── 为什么用"报错"而不是"允许但提示" ──
         * 前端 RegisterView 只展示后端返回的 msg，没有承载"警告但可继续"的
         * 交互；要支持那种形态得改前端与接口契约。而对这个场景来说，
         * 直接要求换一个范围是更简单、也更不容易误解的处理：
         * 一个管辖不到任何学生的辅导员账号，建出来本来就没有用。
         * 若将来确实需要"先建号、之后再补学生"，再改成返回可忽略的提示码。
         */
        Long scopeStudents = sysUserMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getRole, "student")
                .eq(SysUser::getCollege, dto.getCollege())
                .eq(SysUser::getGrade, dto.getGrade()));
        if (scopeStudents == null || scopeStudents == 0) {
            throw new BizException("所选学院/年级下暂无学生，登录后看不到任何数据。"
                    + "请改选有学生的范围，或先让学生完成注册。");
        }

        SysUser user = new SysUser();
        user.setUsername(dto.getPhone());
        user.setPhone(dto.getPhone());
        user.setStudentNo(null);
        user.setRealName(dto.getRealName());
        user.setRole("counselor");
        user.setCollege(dto.getCollege());
        user.setGrade(dto.getGrade());
        user.setPassword(passwordEncoder.encode(dto.getPassword()));
        // 直接可用。原先还有个"待审核（status=0）"的分支，随 approve-without-invite
        // 一起删掉了 —— 本平台没有管理员审批入口，落 status=0 的账号是登录不进、
        // 也无人能救的死账号。
        user.setStatus(1);
        user.setCreateTime(LocalDateTime.now());

        insertUser(user);

        log.info("辅导员注册成功：{} {} {}/{}", user.getUsername(), user.getRealName(),
                dto.getCollege(), dto.getGrade());
        return LoginVO.of(jwtUtil.generate(user.getId(), user.getUsername(), user.getRole()),
                UserInfoVO.from(toLoginUser(user)));
    }

    // ── 心理老师注册（任务10：手机号 + 邀请码 ADMIN）──────────────────────────

    /**
     * 心理老师自助注册。
     *
     * <p>与 {@link #registerCounselor} 的关键差异 —— **不写范围**：
     * 这条路上 college / grade 一律为 NULL，表示"全校"。
     * 任务书的工作流是"学生测评 → 辅导员把高危学生推给心理老师 → 心理老师疏导"，
     * 被推过来的学生来自任何学院，心理老师的数据可见性本来就是全校的。
     *
     * <p>⚠️ 落后的 NULL 不只是"没填"：{@code Scope} 把 college=null 解释成
     * **凭据有问题 → 返回空集（fail-closed）**，而心理老师端根本不走 ScopeHelper，
     * 它按"被推送给我的学生"这个关系取数（次生关系，不是地域范围）。
     * 两个体系不要混用：给心理老师套 Scope 会让他看不到外院推来的学生。
     *
     * <p>与预置账号激活（{@link #activate}）无关：这里一律新建一行，直接可用。
     */
    @Transactional
    public LoginVO registerPsych(PsychRegisterDTO dto) {
        assertPhoneAvailable(dto.getPhone());

        // 与辅导员那边同一套写法：忽略大小写与首尾空格。
        // 任务书把这个码固定为 ADMIN，大小写敏感性只会让演示现场白拦一次。
        String submitted = dto.getInviteCode();
        if (submitted == null || !psychInviteCode.equalsIgnoreCase(submitted.trim())) {
            throw new BizException("邀请码错误");
        }

        SysUser user = new SysUser();
        user.setUsername(dto.getPhone());
        user.setPhone(dto.getPhone());
        user.setStudentNo(null);
        user.setRealName(dto.getRealName());
        user.setRole("psych");
        // 全校范围 = 不填。绝不放行任何来自请求的 college/grade ——
        // 一旦有人把 request 里的学院写进这一列，这个账号就会被误当成"只管某院"。
        user.setCollege(null);
        user.setGrade(null);
        user.setClassName(null);
        // 科室存 major 列：它是个自由文本展示字段，与学生的"专业"同位。
        // 不为它加一列的理由与 UserInfoVO.title 相同 —— 纯展示，不参与判定。
        user.setMajor(dto.getDepartment());
        user.setPassword(passwordEncoder.encode(dto.getPassword()));
        user.setStatus(1);
        user.setCreateTime(LocalDateTime.now());

        insertUser(user);

        log.info("心理老师注册成功：{} {}", user.getUsername(), user.getRealName());
        return LoginVO.of(jwtUtil.generate(user.getId(), user.getUsername(), user.getRole()),
                UserInfoVO.from(toLoginUser(user)));
    }

    // ── 辅导员激活（预置账号路径）────────────────────────────────────────────

    @Transactional
    public LoginVO activate(CounselorActivateDTO dto) {
        InviteCode invite = requireUsableInvite(dto.getCode());

        SysUser user = sysUserMapper.selectOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, dto.getUsername())
                .eq(SysUser::getRole, "counselor"));

        if (user == null) {
            throw new BizException("预置辅导员账号不存在");
        }
        if (user.getPassword() != null) {
            throw new BizException("该账号已激活，请直接登录");
        }

        user.setPassword(passwordEncoder.encode(dto.getPassword()));
        user.setStatus(1);
        user.setUpdateTime(LocalDateTime.now());
        sysUserMapper.updateById(user);

        consumeInvite(invite.getId());

        log.info("辅导员激活成功：{}", user.getUsername());
        return LoginVO.of(jwtUtil.generate(user.getId(), user.getUsername(), user.getRole()),
                UserInfoVO.from(toLoginUser(user)));
    }

    // ── 注册页选项 ──────────────────────────────────────────────────────────

    /**
     * 三级联动选项：学籍库里真实存在的 (学院, 年级, 班级, 专业) 组合。
     *
     * <p>这样**前端下拉里的班级与后端注册校验的班级是同一份数据**，
     * 不会出现"下拉里选得到、提交却说不在学籍库"的矛盾。
     *
     * <p>用 selectMaps + 字符串别名，与既有 history() 的写法一致。
     * groupBy 而不是 distinct：顺手用 MIN(major) 把专业带出来
     * （同班所有行的专业相同，MIN 只为让结果稳定可复现）。
     */
    public List<ClassOptionVO> classOptions() {
        List<Map<String, Object>> rows = sysClassOptionMapper.selectMaps(new QueryWrapper<SysClassOption>()
                .select("college", "grade", "class_name AS className", "MIN(major) AS major")
                .groupBy("college", "grade", "class_name")
                .orderByAsc("college", "grade", "class_name")
                // 分页护栏：当前数据量是 800 行（23 学院 × 4 年级 × 每届 200 班），
                // 离这个上限还有距离；但院系结构以后会扩张，异常时也不该一次吐全表
                //
                // ⚠️ LIMIT 是 MySQL 写法。原先是 SQL Server 的
                //    "OFFSET 0 ROWS FETCH NEXT 2000 ROWS ONLY" ——
                //    在 MySQL 上会直接语法错误（MySQL 不支持 FETCH NEXT）。
                .last("LIMIT 2000"));

        List<ClassOptionVO> options = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            options.add(ClassOptionVO.of(str(row.get("college")), str(row.get("grade")),
                    str(row.get("className")), str(row.get("major"))));
        }
        return options;
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    /**
     * 修改自己的密码（任务12 基础配置里的"密码重置"）。
     *
     * <p>⚠️ 必须先验旧密码。理由见 {@link ChangePasswordDTO}：
     * 不要旧密码的话，拿到一次会话（借出的电脑、网吧没退登录）就等于永久接管账号。
     *
     * <p>为什么另起一个方法而不是复用 {@link #activate}：activate 走的是
     * "预置账号首次设密码"（password 为 null），没有旧密码可比；而这里是
     * "已有密码的人换密码"，前置条件完全相反。合成一个方法会让两边都得写
     * "有没有密码"的分支，反而更容易出漏洞。
     *
     * <p>改完密码**不踢掉当前会话**：用户是在自己已登录的页面里改的密码，
     * 立刻失效会把人当场登出，体验很糟；而 JWT 是无状态的，签出去就收不回。
     * 若要支持"改密码后其它设备下线"，需要引入 token 版本号（另开一版再说）。
     *
     * @return 受影响行数（1=成功）
     */
    @Transactional
    public int changePassword(Long userId, String oldPassword, String newPassword) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || user.getDeleted() != null && user.getDeleted()) {
            throw new BizException("账号不存在");
        }
        if (user.getPassword() == null) {
            // 预置未激活账号：没有旧密码可言，只能走激活流程
            throw new BizException("该账号尚未设置密码，请使用激活流程设置");
        }
        if (!passwordEncoder.matches(oldPassword, user.getPassword())) {
            throw new BizException("原密码不正确");
        }
        if (oldPassword.equals(newPassword)) {
            throw new BizException("新密码不能与原密码相同");
        }
        // 长度与字符集的唯一校验点（DTO 上只剩 @NotBlank，原因见 ChangePasswordDTO 的类注释）
        if (!PASSWORD_PATTERN.matcher(newPassword).matches()) {
            throw new BizException("新密码只能使用 6~64 位英文字母、数字或英文符号");
        }

        SysUser patch = new SysUser();
        patch.setId(user.getId());
        patch.setPassword(passwordEncoder.encode(newPassword));
        patch.setUpdateTime(LocalDateTime.now());
        int rows = sysUserMapper.updateById(patch);

        log.info("用户 {}（{}）修改了密码", user.getUsername(), user.getId());
        return rows;
    }

    // ── 工具 ────────────────────────────────────────────────────────────────

    private SysUser findByUsername(String username, String role) {
        return sysUserMapper.selectOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, username)
                .eq(SysUser::getRole, role));
    }

    private SysUser findByPhone(String phone, String role) {
        return sysUserMapper.selectOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getPhone, phone)
                .eq(SysUser::getRole, role));
    }

    /**
     * 手机号查重。
     *
     * <p>两道中的第一道，只为"尽快给出一句可读提示"。
     * **裁决者是数据库**：exists + insert 是 check-then-act，同时提交的两个请求
     * 会双双通过这一行，真正兜住的是 sys_user 上的 uk_user_phone 唯一索引
     * （见 sql/60_phone_identity.sql）与 {@link #insertUser} 对异常的翻译。
     * 不能把这里当成保证。
     *
     * <p>两列都要查：新账号 username 与 phone 相同，但**存量账号**的 username 是学号、
     * phone 是回填的 —— 只查 username 会漏掉"手机号已被某个老账号占用"。
     *
     * <p>用 and(...) 把两个条件括起来：MyBatis-Plus 的逻辑删除是直接追加
     * {@code AND deleted=0}，而 AND 的优先级高于 OR，不括起来会变成
     * {@code username=? OR (phone=? AND deleted=0)} —— 语义悄悄变形。
     */
    private void assertPhoneAvailable(String phone) {
        boolean taken = sysUserMapper.exists(Wrappers.<SysUser>lambdaQuery()
                .and(w -> w.eq(SysUser::getUsername, phone).or().eq(SysUser::getPhone, phone)));
        if (taken) {
            throw new BizException("该手机号已注册，请直接登录");
        }
    }

    /**
     * 班级归属校验：三元组必须能在学籍库里找到。
     *
     * <p>刻意**不带 status 条件**。roster.status 是**学生个体**的状态（在读/停学），
     * 而这里要确认的是"这个班级存在" —— 一个班里有停学的学生，
     * 不该让全班同学都注册不了。原来的实现按学号定位到具体一行，
     * 那时查 status 是合理的；换成三元组之后它就不再是同一件事了。
     */
    private void requireClassExists(String college, String grade, String className) {
        boolean exists = sysClassOptionMapper.exists(Wrappers.<SysClassOption>lambdaQuery()
                .eq(SysClassOption::getCollege, college)
                .eq(SysClassOption::getGrade, grade)
                .eq(SysClassOption::getClassName, className));
        if (!exists) {
            throw new BizException("所选学院/年级/班级不在学籍库中，请核对后重试");
        }
    }

    /**
     * 落库，并把并发的唯一键冲突翻成人话。
     *
     * <p>不加这一层的话，两个同时提交的注册请求里必有一个撞上 uk_user_phone，
     * 抛出 DataIntegrityViolationException，被 GlobalExceptionHandler 兜成
     * code 500「系统繁忙」—— 用户以为服务挂了，真实原因只是"手机号已被占用"。
     */
    private void insertUser(SysUser user) {
        try {
            sysUserMapper.insert(user);
        } catch (DuplicateKeyException e) {
            throw new BizException("该手机号已注册，请直接登录");
        }
    }

    /**
     * 取该班级对应的专业；取不到返回 null。
     *
     * <p>改成读 {@code sys_class_option} 之后，这里可以直接 {@code selectOne}：
     * 那张表上 (college, grade, class_name) 是**唯一键**，
     * 一个班只有一行，不存在 TooManyResultsException 的风险。
     *
     * <p>（在原实现里这一步必须用 {@code Page(1,1)} 兜着，因为名册里一个班有几十行，
     * {@code selectOne} 撞到多行会直接抛异常。换数据源顺带消掉了那个坑。）
     *
     * <p>专业只是个展示字段（辅导员名单的一列），不值得为它拒绝一次注册，
     * 所以取不到就留空而不是报错。
     */
    private String findMajor(String college, String grade, String className) {
        SysClassOption row = sysClassOptionMapper.selectOne(Wrappers.<SysClassOption>lambdaQuery()
                .eq(SysClassOption::getCollege, college)
                .eq(SysClassOption::getGrade, grade)
                .eq(SysClassOption::getClassName, className));
        return row == null ? null : row.getMajor();
    }

    /**
     * 取出一个可用的邀请码，不可用则抛错。
     *
     * <p>一个条件一个提示太啰嗦，统一成 mock 的那句。但**只是文案统一**，
     * 各条判定仍然是分开执行的 —— 把"过期"也报成"无效"是可以接受的，
     * 因为对用户来说下一步动作完全相同（找管理员要新码）。
     */
    private InviteCode requireUsableInvite(String code) {
        InviteCode invite = inviteCodeMapper.selectOne(Wrappers.<InviteCode>lambdaQuery()
                .eq(InviteCode::getCode, code));
        if (invite == null
                || invite.getStatus() == null || invite.getStatus() != 1
                || (invite.getExpireTime() != null && invite.getExpireTime().isBefore(LocalDateTime.now()))
                || (invite.getUsedCount() != null && invite.getMaxUse() != null
                    && invite.getUsedCount() >= invite.getMaxUse())) {
            throw new BizException("激活码无效或已使用");
        }
        return invite;
    }

    /**
     * 原子占用一次邀请码。
     *
     * <p>用一条 {@code UPDATE ... WHERE used_count < max_use} 而不是
     * "读出来 +1 再写回"：后者在并发下会漏计 —— 两个请求读到同一个 used_count，
     * 各自 +1 写回，于是一个 max_use=1 的码发出去了两个账号。
     * 把条件写进 WHERE，判断与自增就是同一个原子动作；影响行数为 0
     * 即表示"这一瞬间被别的请求抢掉了"。
     *
     * <p>IFNULL 包裹：used_count/max_use 在库里可空，而 SQL 里
     * {@code NULL < 1} 的结果是 NULL（不是 true），会让一个从未用过的码永远用不了。
     *
     * <p>⚠️ MySQL 用 IFNULL 而不是 SQL Server 的 ISNULL。
     *    两者功能相同但**函数名不同**，写成 ISNULL 在 MySQL 上会报
     *    "FUNCTION db_xinyu_zhi_hu.ISNULL does not exist" —— 注意它在
     *    SQL Server 里是内置函数、在 MySQL 里不是，所以不会被当成列名蒙混过去。
     */
    private void consumeInvite(Integer id) {
        int affected = inviteCodeMapper.update(null, Wrappers.<InviteCode>lambdaUpdate()
                .setSql("used_count = IFNULL(used_count, 0) + 1")
                .set(InviteCode::getUpdateTime, LocalDateTime.now())
                .eq(InviteCode::getId, id)
                .apply("IFNULL(used_count, 0) < IFNULL(max_use, 1)"));
        if (affected == 0) {
            throw new BizException("激活码无效或已使用");
        }
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    /**
     * 把请求里的 role 收敛成三个合法值。
     *
     * <p>未知/空值一律当 student —— 这是既有契约（不传 role 等同学生登录），
     * e2e 与 mock 都依赖它，改成报错会打断所有老脚本。
     */
    private static String normalizeRole(String raw) {
        if (raw == null) {
            return "student";
        }
        String role = raw.trim().toLowerCase();
        return switch (role) {
            case "counselor", "psych" -> role;
            default -> "student";
        };
    }

    private LoginUser toLoginUser(SysUser user) {
        return new LoginUser(user.getId(), user.getUsername(), user.getPassword(),
                user.getRealName(), user.getRole(), user.getCollege(), user.getGrade(),
                user.getClassName(), user.getMajor(), user.getPhone(), user.getStatus());
    }
}
