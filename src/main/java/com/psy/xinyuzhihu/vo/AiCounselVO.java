package com.psy.xinyuzhihu.vo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 老师端「AI 个案会诊」的结果。
 *
 * <p>刻意把**材料**和**建议**分成两个字段：材料是系统算出来的事实
 * （分数、打卡、工单），AI 挂了也照样有；建议是模型生成的，可以没有。
 * 前端据此决定能不能把建议区整块隐藏 —— 而不是显示一句"加载失败"。
 */
public class AiCounselVO {

    private Long studentId;
    private String studentName;
    private String college;
    private String grade;
    private String className;
    /** 当前风险等级（取自最新工单；没有工单时为 null） */
    private String riskLevel;
    /** 带进会诊的测评次数 */
    private int recordCount;
    /** 结构化材料：[{label, value, dims?}] */
    private List<Map<String, Object>> materials = new ArrayList<>();
    /** AI 建议，按三节切好；AI 不可用时为空 */
    private List<Section> sections = new ArrayList<>();
    /** 给老师的说明：只有 AI 不可用时才填 */
    private String note;
    /** 模型耗时（毫秒），用于让老师对"为什么这么久"有感知 */
    private long elapsedMs;

    /**
     * 一节建议。
     *
     * <p>用 title/content 而不是一段大文本：前端可以给每节单独的图标和留白，
     * 老师扫读时不必从头读到尾。
     */
    public static class Section {
        private String title;
        private String content;

        public Section() {
        }

        public Section(String title, String content) {
            this.title = title;
            this.content = content;
        }

        public String getTitle() {
            return title;
        }

        public void setTitle(String title) {
            this.title = title;
        }

        public String getContent() {
            return content;
        }

        public void setContent(String content) {
            this.content = content;
        }
    }

    public Long getStudentId() {
        return studentId;
    }

    public void setStudentId(Long studentId) {
        this.studentId = studentId;
    }

    public String getStudentName() {
        return studentName;
    }

    public void setStudentName(String studentName) {
        this.studentName = studentName;
    }

    public String getCollege() {
        return college;
    }

    public void setCollege(String college) {
        this.college = college;
    }

    public String getGrade() {
        return grade;
    }

    public void setGrade(String grade) {
        this.grade = grade;
    }

    public String getClassName() {
        return className;
    }

    public void setClassName(String className) {
        this.className = className;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public void setRiskLevel(String riskLevel) {
        this.riskLevel = riskLevel;
    }

    public int getRecordCount() {
        return recordCount;
    }

    public void setRecordCount(int recordCount) {
        this.recordCount = recordCount;
    }

    public List<Map<String, Object>> getMaterials() {
        return materials;
    }

    public void setMaterials(List<Map<String, Object>> materials) {
        this.materials = materials;
    }

    public List<Section> getSections() {
        return sections;
    }

    public void setSections(List<Section> sections) {
        this.sections = sections;
    }

    public String getNote() {
        return note;
    }

    public void setNote(String note) {
        this.note = note;
    }

    public long getElapsedMs() {
        return elapsedMs;
    }

    public void setElapsedMs(long elapsedMs) {
        this.elapsedMs = elapsedMs;
    }
}