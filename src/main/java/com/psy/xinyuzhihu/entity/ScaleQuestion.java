package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 题目（66 道）。
 *
 * <p>id = scaleId * 1000 + questionNo，由种子脚本显式指定，与前端 mock 的
 * questionVo.id 是同一约定。不靠自增，因为题目编号一旦错位，
 * assessment_answer.question_id 的追溯就全乱了。
 */
@Data
@TableName("scale_question")
public class ScaleQuestion {

    private Integer id;

    private Integer scaleId;

    /** 题干 */
    private String content;

    private String dimension;

    /**
     * 是否反向计分。
     *
     * <p>⚠️ @TableField 必须显式写：字段名以 `is` 开头时，Lombok 生成的 getter 是
     * getIsReverse()，而 MyBatis-Plus 从 getter 反推属性名时有可能得到 reverse，
     * 于是列名映射成 `reverse` —— 库里没这一列，查询报 Invalid column name。
     * 显式标注消除这个歧义。下面的 isCrisisItem 同理。
     */
    @TableField("is_reverse")
    private Boolean isReverse;

    /** 选项 JSON 数组，形如 [{"label":"完全不会","score":0}, ...] */
    private String optionsJson;

    private String paperCode;

    private Integer questionNo;

    /** 危机条目：得分 > crisisThreshold 即危机阳性 */
    @TableField("is_crisis_item")
    private Boolean isCrisisItem;

    /**
     * 危机阈值。
     *
     * <p>⚠️ 0 表示"得 1 分就触发"，这是**灵敏度优先**取向的落地，不要改成 1。
     * 漏报的代价（没有人去找这个学生）远高于误报（多一次人工访谈）。
     */
    private Integer crisisThreshold;

    /** 答题提示（可为空）。防伪题一律为空，否则前端会把提示印在题干下面 */
    private String hint;

    /**
     * 0 = 主卷（首次测评优先）、1 = 备用题池（再测优先）。
     *
     * <p>一张卷子仍然只出 60/70/80 题，备用题是**替换**主卷里的题，不是追加：
     * 追加会让题量随测评次数越来越多，学生每次都比上次多答几道，而且时长窗口是按
     * 60/70/80 题定的，多出来的题直接把人推过 14/16 分钟上限。
     */
    private Integer bankRound;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    @TableLogic
    private Boolean deleted;
}
