package com.psy.xinyuzhihu.scoring;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 雷达图的一个轴。
 *
 * <p>新体系下 13 个维度各占一轴，值统一归一化到 0~100 便于同图比较。
 *
 * <p>两个百分数字段口径一致：都是<strong>困扰度</strong> 0~100（越高越需要关注）。
 * 正向维度（自我效能感/正念/乐观/适应）的题在题库里是 is_reverse=1，
 * 答得好 finalScore 就低，百分比天然落在"低困扰"一侧，不再需要前端二次翻转。
 *
 * @param dimension 维度中文名（如 "抑郁"）
 * @param code      维度枚举名（如 "DEPRESSION"），前端取值靠它，比中文名稳定
 * @param raw       粗分（该维度所有题的实际得分之和）
 * @param fullMark  满分（该维度题数 × 3）
 * @param score     困扰度 0~100（越高越需要关注）
 * @param percent   同 score（保留给老前端字段）
 * @param level     该维度档位
 * @param state     状态词（"状态良好"/"轻度困扰"…）
 * @param negative  是否负向维度（越高越差）
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record RadarItem(
        String dimension,
        String code,
        int raw,
        int fullMark,
        int score,
        int percent,
        RiskLevel level,
        String state,
        boolean negative) {

    /** 兼容老构造签名（5 轴时代前端只认 dimension/raw/score/fullMark） */
    public RadarItem(String dimension, int raw, int score, int fullMark) {
        this(dimension, null, raw, fullMark, score, score, RiskLevel.NONE, "", true);
    }

    /** 从维度得分构造 */
    public static RadarItem of(DimensionScore s) {
        // percent 已经是困扰度（正向维度由题库 is_reverse 反转过），13 个轴同方向
        return new RadarItem(s.dimension().label(), s.dimension().name(), s.raw(), s.fullMark(),
                s.percent(), s.percent(), s.level(), s.state(), s.dimension().negative());
    }
}