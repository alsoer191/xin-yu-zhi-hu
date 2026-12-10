package com.psy.xinyuzhihu.vo;

/**
 * 总智能体助手的回答。
 *
 * <p>与数据助手只返回一个字符串不同，这里必须带上 <b>由谁回答的</b>：
 * 老师看到"这是数据助手说的"和"这是对这个学生做的会诊"时，
 * 对同一句话的可信度判断是不同的 —— 前者是全校统计，后者只关于一个人。
 * 把来源放在数据里而不是靠前端猜，界面上那句话才不会写错。
 */
public class StaffHubReplyVO {

    /** stats = 数据助手（聚合数字）；counsel = 个案会诊；smalltalk = 闲聊/说明 */
    private String source;

    /** 供界面显示的一行说明，如"数据助手 · 全校统计" */
    private String sourceLabel;

    /** 纯文本回答（counsel 时为空，材料在 counsel 里） */
    private String answer;

    /** 个案会诊的结果，只有 source=counsel 时有值 */
    private AiCounselVO counsel;

    public static StaffHubReplyVO stats(String answer) {
        StaffHubReplyVO vo = new StaffHubReplyVO();
        vo.source = "stats";
        vo.sourceLabel = "数据助手 · 聚合数字";
        vo.answer = answer;
        return vo;
    }

    public static StaffHubReplyVO counsel(AiCounselVO counsel) {
        StaffHubReplyVO vo = new StaffHubReplyVO();
        vo.source = "counsel";
        vo.sourceLabel = counsel.getStudentName() == null
                ? "个案会诊" : "个案会诊 · " + counsel.getStudentName();
        vo.counsel = counsel;
        return vo;
    }

    public static StaffHubReplyVO smalltalk(String answer) {
        StaffHubReplyVO vo = new StaffHubReplyVO();
        vo.source = "smalltalk";
        vo.sourceLabel = "总助手";
        vo.answer = answer;
        return vo;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getSourceLabel() {
        return sourceLabel;
    }

    public void setSourceLabel(String sourceLabel) {
        this.sourceLabel = sourceLabel;
    }

    public String getAnswer() {
        return answer;
    }

    public void setAnswer(String answer) {
        this.answer = answer;
    }

    public AiCounselVO getCounsel() {
        return counsel;
    }

    public void setCounsel(AiCounselVO counsel) {
        this.counsel = counsel;
    }
}