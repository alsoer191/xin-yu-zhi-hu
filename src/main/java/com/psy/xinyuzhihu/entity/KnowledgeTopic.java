package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 心理科普知识条目（题库化的话题库）。
 *
 * <p>这张表把两份人工整理的资料变成"可被评分和年级驱动的推荐内容"：
 * <ul>
 *   <li><b>知识库 1</b>（{@code source_kb = KB1}）—— 分年级的焦虑成因清单
 *       （大一 8 条、大二 8 条、大三 8 条、大四 8 条）+ 10 条跨年级的通用压力源。
 *       这些条目的匹配键是 {@code grade_level}（大一/大二/大三/大四/通用），
 *       所以"哪个年级会为哪些事焦虑"是可查的，而不是散落在文案里。</li>
 *   <li><b>知识库 2</b>（{@code source_kb = KB2}）—— 认知误区/思维陷阱清单（76 条）。
 *       这一份<strong>不按年级分</strong>，按 {@code dimension}（焦虑/抑郁/人际/学业/
 *       适应/就业）挂到"本次评分偏向哪个维度"上，所以它补的是
 *       "知识库 1 讲不完的那个方向"。原书的条目序号有跳号（1~85 之间缺 16、17、
 *       66、69、71、73），因此 {@code itemNo} 必须原样保留，不能按行号重排。</li>
 * </ul>
 *
 * <h3>为什么不做成 intervention_plan 的一部分</h3>
 * {@code intervention_plan} 的匹配键是单一标签（{@code target_problem}），
 * 一次只能命中一个维度，而且它是"要执行的干预方案"（有封面、读完就结束）。
 * 这里需要的是<strong>按年级筛 + 按多个评分维度排序</strong>的推荐：
 * "大二最容易焦虑的 8 件事"和"你的焦虑分比抑郁分更突出，所以再补两条焦虑向的内容"
 * 是两种不同的筛选，塞进一个标签列会立刻失真。
 *
 * <h3>匹配字段的口径</h3>
 * <ul>
 *   <li>{@code gradeLevel} —— 中文年级名，{@code 通用} 表示不限年级。</li>
 *   <li>{@code dimension} / {@code tag} —— 与 {@code ScoringEngine.deriveMainTag}
 *       推出的标签同一套词表（抑郁/焦虑/就业/适应/危机），另加 学业/人际/睡眠。
 *       {@code dimension} 管"评分驱动的匹配"，{@code tag} 管"年级成因清单的归类"，
 *       两者可以都填。</li>
 *   <li>{@code severityLevel} —— {@code ELEVATED}（该维度达到中风险）或
 *       {@code HIGH}（达到高风险）。为空表示"不依赖评分"，用于年级成因清单。</li>
 * </ul>
 */
@Data
@TableName("knowledge_topic")
public class KnowledgeTopic {

    private Integer id;

    /** 业务编码，形如 {@code KB1-G2025-03} / {@code KB2-FAL-12} */
    private String topicCode;

    /** 来源知识库：KB1（年级焦虑成因）/ KB2（认知误区） */
    private String sourceKb;

    /** 条目类型：GRADE_CAUSE / GENERAL / FALLACY */
    private String kind;

    /** 在原知识库里的原始序号，保留可回溯性 */
    private Integer itemNo;

    /** 中文年级名或"通用"；仅 KB1 的年级条目填写 */
    private String gradeLevel;

    /** 匹配维度：抑郁/焦虑/人际/学业/适应/就业/睡眠/危机 */
    private String dimension;

    /** 年级成因清单的归类标签，词表同 deriveMainTag */
    private String tag;

    /** 触发所需的严重度：ELEVATED / HIGH；为空表示不依赖评分 */
    private String severityLevel;

    private String title;

    private String summary;

    /** 详解：这条焦虑/这个思维陷阱到底是怎么回事 */
    private String detail;

    /** 解决方法，段内用换行分隔 */
    private String solutions;

    private Integer readMinutes;

    /** 越小越优先 */
    private Integer priority;

    private Integer status;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    @TableLogic
    private Boolean deleted;
}
