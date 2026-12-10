package com.psy.xinyuzhihu.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.psy.xinyuzhihu.entity.AssessmentRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * AssessmentRecord 表的数据访问。
 *
 * <p>继承 BaseMapper 即可获得单表 CRUD 与条件构造器；需要复杂 SQL（大屏统计、
 * 下钻、高危置顶排序）时在对应方法上加 @Select 注解或写 XML。
 */
@Mapper
public interface AssessmentRecordMapper extends BaseMapper<AssessmentRecord> {

    /**
     * 按班级统计"已测评人数"，口径是学生**当前的**班级归属。
     *
     * <p>为什么不直接对 assessment_record 上的归属快照做 group by：那统计的是
     * "在本班期间产生的测评"。一个转过班的学生会同时计入两个班，于是班级卡片上
     * 可能出现「已注册 3 人 · 已测评 4 人」这种自相矛盾的数 ——
     * 而卡片上另外两个数（学籍人数、已注册人数）都按**当前**归属算，三者必须同源。
     *
     * <p>用 join 而不是"先查出学生 id 再 IN (...)"：那会撞上 SQL Server
     * 单条语句最多 2100 个参数的上限，一个学院几千人时直接抛异常。
     *
     * <p>⚠️ 手写 SQL 就得自己写 {@code deleted = 0}（逻辑删除是 MyBatis-Plus 在
     * 条件构造器上追加的，注解 SQL 享受不到），也享受不到 ScopeHelper 的 fail-closed ——
     * 调用方必须先用 {@code ScopeHelper.isResolvable} 判一次。
     */
    @Select("""
            <script>
            SELECT u.college AS college,
                   u.grade AS grade,
                   u.class_name AS className,
                   COUNT(DISTINCT r.user_id) AS cnt
            FROM sys_user u
            JOIN assessment_record r ON r.user_id = u.id AND r.deleted = 0
            WHERE u.deleted = 0
              AND u.role = 'student'
              AND u.college = #{college}
            <if test="grade != null"> AND u.grade = #{grade} </if>
            GROUP BY u.college, u.grade, u.class_name
            </script>
            """)
    List<Map<String, Object>> countAssessedByClass(@Param("college") String college,
                                                   @Param("grade") String grade);

    /**
     * 问题标签排行：**每个学生只归入他「最新一次测评」的标签**，按标签统计学生数。
     *
     * <h3>为什么必须手写 SQL，用不了条件构造器</h3>
     * "每人取最新一条"需要**表别名**（自连接，或子查询里引用外层表的列）。
     * 而 MyBatis-Plus 的 {@code QueryWrapper} 生成的 FROM 子句**不带别名**
     * （只有 {@code apply()} 里的字符串才原样输出），所以：
     * <pre>
     *   .select("r.main_tag AS name")   → Unknown column 'r.main_tag'
     *   .apply("r1.create_time >= r2.create_time") → Unknown column 'r1.create_time'
     * </pre>
     * 两条路都试过，都在运行时炸。手写 @Select 可以自由起别名，
     * 用窗口函数一行解决。
     *
     * <h3>口径（这个数字被改过两轮，都是"各标签之和 &gt; 管辖学生数"）</h3>
     * <ol>
     *   <li>按**记录数**统计 —— main_tag 是会话级标签，一次会话 6~7 条记录都带同一个，
     *       于是某标签 20 人而该辅导员只管 9 个学生。</li>
     *   <li>改 {@code COUNT(DISTINCT user_id)} —— 学生的标签会随时间变化
     *       （先"抑郁"、后"危机"），去重人数会把同一个人算进两个标签，
     *       3 个学生算出 4 人。</li>
     *   <li>现在：取每人**最新一条**记录的标签再计数，各柱之和 ≤ 学生数。</li>
     * </ol>
     *
     * <p>⚠️ 手写 SQL 要自己写 {@code deleted = 0}（逻辑删除是条件构造器专属），
     * 也享受不到 ScopeHelper 的 fail-closed —— 调用方必须先用
     * {@code ScopeHelper.isResolvable} 判一次，否则范围为空时会返回**全库**数据。
     *
     * <p>⚠️ 用 ROW_NUMBER() 而不是 {@code MAX(create_time)}：同一次会话的多张量表
     * 时间戳相同，MAX 取到哪条不确定、标签会摇摆。按 (create_time, id) 排序是确定性的。
     *
     * @param college 已由服务端收窄的学院；为 null 表示不限制（仅当范围确实未锁定时）
     * @param grade   已由服务端收窄的年级；为 null 表示不限年级
     */
    @Select("""
            <script>
            SELECT t.tag AS name, COUNT(*) AS value
            FROM (
                SELECT r.user_id,
                       r.main_tag AS tag,
                       ROW_NUMBER() OVER (
                           PARTITION BY r.user_id
                           ORDER BY r.create_time DESC, r.id DESC
                       ) AS rn
                FROM assessment_record r
                WHERE r.deleted = 0
                  AND r.main_tag IS NOT NULL
                  <if test="college != null"> AND r.college = #{college} </if>
                  <if test="grade != null"> AND r.grade = #{grade} </if>
            ) t
            WHERE t.rn = 1
            GROUP BY t.tag
            ORDER BY COUNT(*) DESC
            </script>
            """)
    List<Map<String, Object>> rankProblemTags(@Param("college") String college,
                                              @Param("grade") String grade);

    /**
     * 13 维度排行：在每个人的**最近一次测评**里，统计各维度偏高的人数。
     *
     * <h3>不能按"每人一行"取</h3>
     * 一次测评会落成**多条** record（一级 6 行、二级 7 行、三级 8 行），
     * 每个题包一条，各带自己那几个维度的分数：
     * <pre>
     *   {"抑郁":33,"情绪稳定性":33}
     *   {"焦虑":23}
     *   {"孤独感":27,"自卑":33}
     *   {"乐观性":7,"自我效能感":7}
     *   {"情绪稳定性":47,"正念/觉察":7}
     *   {"适应":5,"危机评定":0}
     * </pre>
     * 按 "ROW_NUMBER() PARTITION BY user_id" 只留一行的话，13 个维度里会丢掉 11 个
     * （实测柱子只剩「适应」「危机评定」两根）。所以必须按
     * <b>(user_id, session_no, level)</b> 认出"这一次测评"，取其中**最新完成的那一批**，
     * 再把这一批里所有行的所有维度拆出来 —— 同一维度出现多次时，DB 侧无法取 max，
     * 但同一维度跨题包重复出现只在"情绪稳定性"上发生（L1-A 与 L1-E），
     * 这里用 {@code COUNT(DISTINCT user_id)} 计数，重复不会把人数算多。
     *
     * <h3>为什么用逗号连接 + JSON_KEYS</h3>
     * {@code dimension_scores} 是长文本 JSON，拆成行只能靠 {@code JSON_TABLE}，
     * 而它必须引用外层行，所以只能写成
     * {@code FROM assessment_record r, JSON_TABLE(...) jt}（MySQL 里逗号连接即横向连接）。
     * <ul>
     *   <li>⚠️ <b>{@code '$.*'} 拿到的是值不是键</b>：实测
     *       {@code JSON_TABLE(dim, '$.*' COLUMNS(k VARCHAR(64) PATH '$'))} 返回
     *       76、44、83 这些分数 —— 白名单过滤后是空表，接口看起来正常但永远是空的。
     *       必须写成 {@code JSON_TABLE(JSON_KEYS(dim), '$[*]' ...)} 才是键。</li>
     *   <li>⚠️ {@code JOIN LATERAL JSON_TABLE(...)} 在本机 MySQL 上直接语法错误
     *       （near 'JSON_TABLE('），逗号连接的等价写法可用。</li>
     * </ul>
     *
     * <p>⚠️ 手写 SQL 要自己写 {@code deleted = 0}，也需要调用方先做
     * {@code ScopeHelper.isResolvable} 的 fail-closed 判定。
     */
    @Select("""
            <script>
            SELECT r.dim_key AS name, COUNT(DISTINCT r.user_id) AS value
            FROM (
                SELECT a.user_id,
                       a.session_no,
                       a.level,
                       jt.k AS dim_key
                FROM assessment_record a,
                     JSON_TABLE(
                         JSON_KEYS(a.dimension_scores), '$[*]' COLUMNS (k VARCHAR(64) PATH '$')
                     ) jt
                WHERE a.deleted = 0
                  AND a.dimension_scores IS NOT NULL
                  AND a.dimension_scores &lt;&gt; ''
                  <if test="college != null"> AND a.college = #{college} </if>
                  <if test="grade != null"> AND a.grade = #{grade} </if>
                  AND (a.session_no, a.level) IN (
                      SELECT t.session_no, t.lvl
                      FROM (
                          SELECT r2.user_id,
                                 r2.session_no,
                                 r2.level AS lvl,
                                 ROW_NUMBER() OVER (
                                     PARTITION BY r2.user_id
                                     ORDER BY r2.create_time DESC, r2.id DESC
                                 ) AS rn
                          FROM assessment_record r2
                          WHERE r2.deleted = 0
                            AND r2.session_no IS NOT NULL
                            AND r2.level IS NOT NULL
                            <if test="college != null"> AND r2.college = #{college} </if>
                            <if test="grade != null"> AND r2.grade = #{grade} </if>
                      ) t
                      WHERE t.rn = 1
                  )
                  AND REPLACE(REPLACE(jt.k, '・', ''), '/', '') IN ('抑郁','焦虑','压力','自卑','情绪稳定性','自我效能感','孤独感','正念觉察','乐观性','冲动性','危机评定','适应','就业')
            ) r
            GROUP BY r.dim_key
            ORDER BY value DESC
            </script>
            """)
    List<Map<String, Object>> rankDimensions(@Param("college") String college,
                                             @Param("grade") String grade);
}