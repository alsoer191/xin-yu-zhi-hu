package com.psy.xinyuzhihu.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.psy.xinyuzhihu.scoring.RadarItem;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 提交作答的响应 —— **升级与收口共用同一个对象**（前端的 JSDoc 也是这么描述的）。
 *
 * <p>用 {@code @JsonInclude(NON_NULL)} 而不是拆成两个 VO：字段在为空时整个消失，
 * 与 mock 两个分支各自 return 不同键集合的效果一致。前端的分支只看三个**基本类型**
 * 字段（{@code finished} / {@code escalate} / {@code crisis}），基本类型不会被
 * NON_NULL 抹掉，所以判定永远不会因为字段缺失而失效 —— 这是选基本类型而非
 * Boolean 包装类的实际理由。
 *
 * <p>三个分支，靠三个基本类型布尔区分：
 * <br>升级：{@code {finished:false, escalate:true, invalid:false, nextLevel, nextPapers, interimScores}}
 * <br>收口：{@code {finished:true, escalate:false, invalid:false, recordId, mainTag, warningId, paperResults, radar}}
 * <br>无效：{@code {finished:false, escalate:false, invalid:true, validityCode, reason}} —— 见 {@link #invalid}
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AssessmentSubmitVO {

    private String sessionId;

    /** **本次提交的**级别，不是升级后的目标级别 */
    private Integer level;

    private boolean finished;

    private boolean escalate;

    /**
     * 本轮作答未通过效度闸 —— 请重测**本级**。
     *
     * <p>这是第三种结局，不能塞进 finished/escalate 任一个：
     * 说 finished 会把"没测出结论"和"测出正常"混为一谈（学生历史里会多一条空记录），
     * 说 escalate 会把一次废卷推进到下一级（70 道题的二级白做）。
     *
     * <p>措辞刻意不出现"作弊""无效"这类判断性字眼（见 AntiCheatEngine 的 baseMessage）：
     * 大多数命中是网络卡顿导致的时长异常或手滑连点，把它们当众指出来既冒犯人、也不准确。
     * 真正的判定依据留在服务端审计日志里。
     */
    private boolean invalid;

    /** 无效时的原因码（TOO_FAST / TOO_SLOW / COMMON_SENSE / CONSISTENCY / OPTION_BIAS） */
    private String validityCode;

    private Integer nextLevel;

    private boolean crisis;

    private String crisisReason;

    /** 一级阳性时为 null：一级只知道"要进一步查"，还定不了级 */
    private String riskLevel;

    /** 命中的规则名，答辩时用来解释"为什么升级" */
    private String matchRule;

    private String reason;

    /** 本级各量表的用于比较的得分，key 是 paperCode */
    private Map<String, Integer> interimScores;

    /** 升级分支才有 */
    private List<PaperVO> nextPapers;

    /** 收口分支才有：就是 sessionId。用字符串避开 Long→String 的精度问题 */
    private String recordId;

    private String mainTag;

    /** 收口分支才有：本次生成的预警工单 id；未达 MEDIUM 时为 null */
    private Long warningId;

    /** 收口分支才有：**本次会话全部量表**的结果，不只是最后一级 */
    private List<PaperResultVO> paperResults;

    private List<RadarItem> radar;
}
