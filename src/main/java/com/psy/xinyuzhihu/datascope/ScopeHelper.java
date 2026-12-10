package com.psy.xinyuzhihu.datascope;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.psy.xinyuzhihu.entity.AssessmentRecord;
import com.psy.xinyuzhihu.entity.SysStudentInfo;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.entity.WarningRecord;
import org.springframework.util.StringUtils;

/**
 * 数据权限的**收口点**：辅导员能看哪些行，只在这里决定。
 *
 * <p>── 为什么是静态工具 + 显式调用，而不是 MyBatis 拦截器 ──
 * <p>{@code DataPermissionInterceptor} 那种"自动给每条 SQL 追加 where"的做法看起来很省事，
 * 但它有两个代价：一是靠 SQL 解析去猜"这条语句该不该加条件"，猜错的后果是**静默越权或静默查不到**；
 * 二是它对本项目这种"只有几个辅导员查询需要管控"的规模来说是净负担。
 * 所以这里选显式调用：每个需要管控的查询都要**主动**写一行 applyToXxx，
 * 漏写会在 code review 里一眼看出来（受管控的是 /counselor/**、/alert/**、/stats/** 三组）。
 *
 * <p>⚠️ 注意"漏写 applyScope"的失败形态是**看得见的数据越权**，不是静默降级 ——
 * 这一点是选它的前提。若将来受管控的查询多到无法逐个 review，
 * 就该换成拦截器，届时本类可以作为拦截器的判据来源保留。
 */
public final class ScopeHelper {

    private ScopeHelper() {
    }

    // ── 实体版本：有编译期列名校验，优先用这三个 ─────────────────────────────

    /*
     * ⚠️ 这三个方法**必须叫三个不同的名字**，不能写成 applyScope 的三个重载。
     * LambdaQueryWrapper<T> 的泛型参数在擦除后会消失，三个重载的签名都是
     * (LambdaQueryWrapper, Scope)，javac 直接报"名称冲突：具有相同的擦除"。
     * 更要命的是这个错误会中断 Lombok 的注解处理轮次，于是连带报出上百条
     * "找不到 getXxx()"——看起来像实体类全坏了，实际只有这一处。
     * 所以别为了"好看"把它们合并回同名重载。
     */

    public static void applyToUser(LambdaQueryWrapper<SysUser> wrapper, Scope scope) {
        apply(wrapper, scope, SysUser::getCollege, SysUser::getGrade);
    }

    public static void applyToRecord(LambdaQueryWrapper<AssessmentRecord> wrapper, Scope scope) {
        apply(wrapper, scope, AssessmentRecord::getCollege, AssessmentRecord::getGrade);
    }

    public static void applyToStudentInfo(LambdaQueryWrapper<SysStudentInfo> wrapper, Scope scope) {
        apply(wrapper, scope, SysStudentInfo::getCollege, SysStudentInfo::getGrade);
    }

    /**
     * 预警工单版本。
     *
     * <p>⚠️ 它过滤的是工单上的**归属快照**（college/grade 在生成工单时从学生当时的学籍冗余下来），
     * 与 {@code CounselorService.alertCountsOf} 刻意"不按快照过滤工单、只按 user_id 统计"的做法
     * **方向相反，且两者都对**：
     * <ul>
     *   <li>这里回答"我该处理哪些工单" —— 工单归谁处理，在生成那一刻就定下了
     *       （学生转专业后，旧工单仍然属于原学院的值班辅导员，由他去收尾）。</li>
     *   <li>那里回答"这个学生有几个待处理" —— 按快照过滤会让转过班的学生的旧工单
     *       从他现在的名单上消失，而那恰恰是更需要被看到的一条。</li>
     * </ul>
     * 同一条数据、两个问题，口径不同不是不一致。
     */
    public static void applyToWarning(LambdaQueryWrapper<WarningRecord> wrapper, Scope scope) {
        apply(wrapper, scope, WarningRecord::getCollege, WarningRecord::getGrade);
    }

    /**
     * 字符串列版本，给 selectMaps 的分组聚合用 —— 那种查询本来就用字符串列
     * （见 AssessmentService.history 的写法），没有实体列函数可用。
     *
     * <p>字符串列没有编译期校验，写错列名要到运行时才炸，
     * 因此能用上面三个实体版本就不要用这个。
     */
    public static void applyToColumns(QueryWrapper<?> wrapper, Scope scope) {
        applyToColumns(wrapper, scope, null);
    }

    /**
     * 带表别名的字符串列版本。
     *
     * <p>⚠️ 什么时候必须用这个：当查询 **JOIN 了两张都有 {@code college}/{@code grade}
     * 的表**时（例如 problemTagRanking 的 {@code assessment_record r JOIN sys_user u}），
     * 不加限定会直接抛
     * {@code Column 'college' in where clause is ambiguous}。
     *
     * <p>本项目里 {@code assessment_record} 与 {@code sys_user} **都存了学院与年级**
     * （记录上那份是"做测评当时那个人的学院"，账号上那份是"这个人现在的学院"），
     * 这是刻意的冗余 —— 代价就是统计查询里必须指明用哪一份。
     *
     * @param alias 表别名（如 {@code "u"}）；传 {@code null} 表示不加限定
     */
    public static void applyToColumns(QueryWrapper<?> wrapper, Scope scope, String alias) {
        if (isBlank(scope.college())) {
            wrapper.apply("1 = 0");
            return;
        }
        String prefix = (alias == null || alias.isBlank()) ? "" : alias + ".";
        wrapper.eq(prefix + "college", scope.college());
        if (scope.grade() != null) {
            wrapper.eq(prefix + "grade", scope.grade());
        }
    }

    /**
     * 请求参数里的年级，只在范围**没有**锁定年级时才采纳；锁定了就返回 null，
     * 调用方据此不追加这个条件。
     *
     * <p>范围锁死了年级时传一个别的年级，正确反应是**忽略**，而不是报错或越权：
     * 报错会把范围策略泄露给调用方（"你这个接口对年级敏感"），越权则是事故。
     * 忽略之后结果仍在范围内，至多是一个不生效的筛选器 ——
     * 这与前端 {@code v-if="!isCounselorWithGrade"} 的既有处理一致。
     *
     * <p>⚠️ <b>空串必须归一化成 null，否则会静默查不到任何数据。</b>
     * 这个方法的返回值被调用方当作"要不要追加 grade 条件"的开关
     * （即 {@code wrapper.eq(narrowGrade != null, "grade", narrowGrade)}）。
     * 而前端的筛选器在"未选择"时是把参数以**空串**发出来的
     * （{@code ?grade=&className=&status=}），HTTP 里 {@code grade=} 解出来是
     * {@code ""} 而不是 {@code null}。若原样返回，就会生成
     * {@code WHERE grade = ''} —— 一个有值但匹配不到任何行的条件，
     * 表现是"预警看板永远是空的"，而接口返回 200、日志无异常，
     * 极难排查（实测：去掉 grade 参数返回 20 行，带上空 grade 返回 0 行）。
     *
     * @param paramGrade 请求参数里的年级，可能是 null、空串或纯空白
     * @return 可用的年级筛选值；没有可用的就返回 null，调用方据此跳过该条件
     */
    public static String narrowingGrade(Scope scope, String paramGrade) {
        // 范围锁死了年级，请求参数一律不采纳
        if (scope.grade() != null) {
            return null;
        }
        // 空串 / 纯空白视为"没有传"，归一化成 null
        return StringUtils.hasText(paramGrade) ? paramGrade : null;
    }

    /**
     * 范围是否可用。false 表示凭证里没有学院 —— 调用方应当直接返回空集。
     *
     * <p>给**不能走 {@code applyToXxx}** 的查询用：手写 SQL（@Select 的 join 统计）
     * 没法享受那个 fail-closed，得自己判一次。判断依据刻意只有一条，
     * 与 apply 里那条保持同源，避免两处对"什么算无效范围"有不同理解。
     */
    public static boolean isResolvable(Scope scope) {
        return scope != null && !isBlank(scope.college());
    }

    // ── 内部 ────────────────────────────────────────────────────────────────

    /**
     * 条件本身只有两行，但要紧的是**学院为空时怎么办**。
     *
     * <p>fail-closed：范围算不出来就返回空集（{@code AND 1 = 0}），
     * **绝不**退化成"没有条件"。"查不到"是一个可以排查的现象；
     * "查到了全部"是事故，而且看起来一切正常。
     */
    private static <T> void apply(LambdaQueryWrapper<T> wrapper, Scope scope,
                                 SFunction<T, ?> college, SFunction<T, ?> grade) {
        if (isBlank(scope.college())) {
            wrapper.apply("1 = 0");
            return;
        }
        wrapper.eq(college, scope.college());
        if (scope.grade() != null) {
            wrapper.eq(grade, scope.grade());
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
