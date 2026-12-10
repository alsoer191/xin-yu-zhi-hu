package com.psy.xinyuzhihu.scoring;

import java.util.List;

/**
 * 一个心理维度的完整定义 —— 新体系的判定主体。
 *
 * <p>每个维度都知道自己"在每一级由哪些题包构成"以及"每一级的分档阈值"。
 * 之所以把三级题包都挂在同一个维度上，是为了让
 * {@link ScoringEngine#evaluateDimensions} 能对一次会话里跨级的作答
 * （一级的 L1 题 + 二级的 L2 题）按"最后一次出现的级别"选取定义，
 * 而不是在级别切换时换一套阈值。
 *
 * <h3>分档口径</h3>
 * <ul>
 *   <li>每题 0~3 分，n 题满分为 {@code 3n}；</li>
 *   <li>用<strong>均分百分比</strong> {@code pct = round(得分 / 满分 × 100)} 定档，
 *       这样 5 题维度和 10 题维度的阈值可以共用一套口径；</li>
 *   <li>负向维度：pct 越高越差；正向维度（自我效能感/正念/乐观/适应）：
 *       题库里正向题已经 {@code is_reverse=1}，pct 也已经是"困扰度"，
 *       所以 {@link #levelOf(int)} 对两类维度一视同仁，<strong>不再翻转</strong>
 *       —— 翻第二次会把"答得最好"判成 HIGH（线上事故：一级升级后进不了二级）。</li>
 * </ul>
 *
 * @param dimension  维度
 * @param bands      分档阈值（按 pct 升序，最后一档 max=100）
 * @param questBanks 各级题包编码，下标 0/1/2 对应级别 1/2/3；某级无该维度时为 null
 */
public record DimensionDef(Dimension dimension, List<DimensionBand> bands, List<List<String>> questBanks) {

    /**
     * 取某一级的题包列表。
     *
     * @param level 1~3
     * @return 该级题包编码；该级不测这个维度时返回空列表（不是 null）
     */
    public List<String> papersOfLevel(int level) {
        int idx = level - 1;
        if (questBanks == null || idx < 0 || idx >= questBanks.size()) {
            return List.of();
        }
        List<String> codes = questBanks.get(idx);
        return codes == null ? List.of() : codes;
    }

    /**
     * 把"原始得分率"折算成判定用的困扰度。
     *
     * <p>负向维度：得分越高越是困扰，原样返回；
     * 正向维度（自我效能感/正念/乐观性/适应）：得分越高说明状态越好，
     * 换算成 {@code 100 - percent} 才和负向维度同向。
     *
     * <p>⚠️ <strong>新体系里这个方法只用于"外部传入的原始得分率"</strong>
     * （例如题库改版前的历史数据、或外部报表）。题库内部正向题已经是
     * {@code is_reverse=1}，算出来的百分比本身就是困扰度，
     * {@link DimensionScore#of} 与 {@link DimensionScore#fromPercent} 都不再调用它 ——
     * 再翻一次就会把"答得好"判成"需要关注"。
     *
     * @param percent 0~100 的原始得分率
     * @return 0~100 的困扰度
     */
    public int troubleOf(int percent) {
        return dimension.negative() ? percent : 100 - percent;
    }

    /**
     * 判定维度状态。
     *
     * @param percent <strong>困扰度</strong> 0~100（越高越需要关注）。
     *                正向维度的题在题库里已是反向计分，得分率本身就是困扰度，
     *                调用方不需要（也不应该）再经 {@link #troubleOf(int)} 转换。
     */
    public RiskLevel levelOf(int percent) {
        for (DimensionBand band : bands) {
            if (percent <= band.max()) {
                return band.level();
            }
        }
        return RiskLevel.HIGH;
    }
}