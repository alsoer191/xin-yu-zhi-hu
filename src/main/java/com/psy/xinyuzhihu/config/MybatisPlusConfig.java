package com.psy.xinyuzhihu.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * MyBatis-Plus 插件装配。
 *
 * <p>当前只装分页插件。
 *
 * <p>── 数据权限的"第二道防线"没有接入，这是有意的 ──
 * <p>真正生效的那道防线是 {@code com.psy.xinyuzhihu.datascope.ScopeHelper#applyScope}，
 * 由受管控的查询**显式调用**，与本类无关。这里不再挂
 * {@code DataPermissionInterceptor}：靠 SQL 解析去猜"这条语句该不该追加条件"，
 * 猜错的两种后果（静默越权、静默查不到）都比"逐个 review 有没有写 applyScope"更难发现。
 * 目前需要管控的查询只有 /counselor/** 下的三个，显式调用是可 review 的。
 *
 * <p>将来受管控查询多到无法逐个 review 时再换成拦截器，届时可以把 ScopeHelper
 * 当作拦截器的判据来源 —— 那时这个注释要一起改，别让它变成一句过期的承诺。
 */
@Configuration
public class MybatisPlusConfig {

    /**
     * 分页插件。
     *
     * <p>⚠️ 必须显式指定 {@link DbType#MYSQL}。不指定时 MyBatis-Plus 会按
     * 数据源自动探测，而探测依据是 JDBC URL —— 平时能猜对，但一旦
     * 连接池/多数据源/代理层介入就可能猜错，症状是**只有分页查询**报语法错误，
     * 列表页看着像"就是查不出数据"，排查方向很容易跑偏。所以写死。
     *
     * <p>── 这一行是换库时最容易漏的地方（实测漏过）──
     * 本项目原先写的是 {@code DbType.SQL_SERVER}，生成
     * {@code OFFSET n ROWS FETCH NEXT m ROWS ONLY}。
     * 换到 MySQL 后，**自己写的 SQL 都改了，但分页 SQL 是插件生成的** ——
     * 漏改这一行会让所有分页接口 500，报
     * {@code You have an error in your SQL syntax ... near 'OFFSET 0 ROWS FETCH NEXT 1 ROWS ONLY'}。
     * 这个错误只在走分页的接口上出现（首页的 dashboard、测评资格、名册分页…），
     * 不经过分页的接口（如 /scale/papers）全都正常 —— 所以很像是"某几个接口写错了"，
     * 而根因在配置类里。换库时**务必一起改这里**。
     *
     * <p>⚠️ MySQL 的 `LIMIT` 不需要 ORDER BY 也合法，但**仍然要求分页查询带 orderBy**：
     * 排序不确定时，排序值相同的行在翻页时会重复出现或被整页漏掉。
     * 这是数据正确性问题，与用哪个数据库无关。
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();

        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.MYSQL);
        // 超过最大页返回空集而不是回到第一页：
        // 回到第一页会让"翻到底"看起来像"数据循环了"，是更糟的误解
        pagination.setOverflow(false);
        pagination.setMaxLimit(500L);

        interceptor.addInnerInterceptor(pagination);
        return interceptor;
    }
}
