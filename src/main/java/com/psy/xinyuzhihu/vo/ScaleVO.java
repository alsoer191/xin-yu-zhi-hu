package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.entity.ScaleInfo;
import lombok.Data;

/**
 * 量表元信息（对应前端 mock 的 scaleVo）。
 *
 * <p>⚠️ 字段集合刻意与 mock **完全一致**，不多不少。
 * 库里的 score_min / positive_cutoff / threshold_json / status 都不下发：
 * <ul>
 *   <li>score_min 前端从自己的 SCALE_DEFS 取（它需要 scoreMin + scoreBase 两个端点
 *       才能算反向计分，见 scoring.js 的 applyReverse）；</li>
 *   <li>threshold_json 属于服务端判定依据，下发等于把判定逻辑交给客户端解释。</li>
 * </ul>
 * 多下发的字段不会让前端报错，但会让"逐页比对 mock 与真实响应"这一步充满
 * 无意义的差异，掩盖真正的契约漂移。要加字段时先问：前端真的会读它吗。
 */
@Data
public class ScaleVO {

    private Integer id;

    /** 对应 scale_info.paper_code */
    private String scaleCode;

    private String scaleName;

    private String shortName;

    /** description 与 intro 同值入库，这里取 intro（接口字段名） */
    private String description;

    private Integer totalQuestions;

    private Integer level;

    private Integer scoreBase;

    private String scoringRule;

    private Integer estimatedMinutes;

    public static ScaleVO from(ScaleInfo info) {
        ScaleVO vo = new ScaleVO();
        vo.setId(info.getId());
        vo.setScaleCode(info.getPaperCode());
        vo.setScaleName(info.getScaleName());
        vo.setShortName(info.getShortName());
        // intro 与 description 在种子里是同值写入的。取 intro 是因为它是接口字段名；
        // 若某天两者不一致，intro 才是"给受测者看的导语"，description 是内部说明。
        vo.setDescription(info.getIntro() != null ? info.getIntro() : info.getDescription());
        vo.setTotalQuestions(info.getTotalQuestions());
        vo.setLevel(info.getLevel());
        vo.setScoreBase(info.getScoreBase());
        vo.setScoringRule(info.getScoringRule());
        vo.setEstimatedMinutes(info.getEstimatedMinutes());
        return vo;
    }
}
