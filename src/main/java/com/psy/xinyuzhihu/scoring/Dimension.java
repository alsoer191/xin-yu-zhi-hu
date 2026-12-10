package com.psy.xinyuzhihu.scoring;

/**
 * 13 个心理维度 —— 新计分体系的**判定主体**。
 *
 * <p>枚举名是稳定编码（落 dimension_scores 的 key、进 AI 提示词、前端雷达图取值都靠它），
 * 中文名是展示名。改中文名要同步前端 {@code utils/constants.js} 的 {@code DIMENSION_TEXT}，
 * 改枚举名要同步前端 {@code DIMENSION} 与数据库里已有的 dimension_scores JSON。
 *
 * <p>排列顺序就是任务书里的顺序，也是前端雷达图的轴序 —— 不要为了"按分数排序"而改，
 * 轴序每次刷新都变会让两次测评的雷达图无法对比。
 */
public enum Dimension {

    DEPRESSION("抑郁"),
    ANXIETY("焦虑"),
    STRESS("压力"),
    INFERIORITY("自卑"),
    EMOTION_STABILITY("情绪稳定性"),
    SELF_EFFICACY("自我效能感"),
    LONELINESS("孤独感"),
    MINDFULNESS("正念/觉察"),
    OPTIMISM("乐观性"),
    IMPULSIVITY("冲动性"),
    CRISIS("危机评定"),
    ADAPTATION("适应"),
    EMPLOYMENT("就业");

    private final String label;

    Dimension(String label) {
        this.label = label;
    }

    /** 中文名（落库、进提示词、前端展示） */
    public String label() {
        return label;
    }

    /**
     * 是否"负向维度"：得分越高代表状态越差。
     *
     * <p>13 个维度里只有 4 个是正向的（自我效能感、正念/觉察、乐观性、适应），
     * 其余都是"越高越需要关注"。雷达图与 AI 报告都必须区分这两类，
     * 否则会出现"你的自我效能感很高（红色预警）"这种自相矛盾的表达。
     */
    public boolean negative() {
        return switch (this) {
            case SELF_EFFICACY, MINDFULNESS, OPTIMISM, ADAPTATION -> false;
            default -> true;
        };
    }

    /** 按中文名反查；未知返回 null（库里的历史 key 可能不是标准中文名） */
    public static Dimension ofLabel(String label) {
        if (label == null) {
            return null;
        }
        for (Dimension d : values()) {
            if (d.label.equals(label)) {
                return d;
            }
        }
        return null;
    }
}