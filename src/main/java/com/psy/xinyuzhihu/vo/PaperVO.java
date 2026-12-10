package com.psy.xinyuzhihu.vo;

import com.psy.xinyuzhihu.entity.ScaleInfo;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.springframework.beans.BeanUtils;

import java.util.List;

/**
 * 量表 + 该量表全部题目（{@code /assessment/start} 下发的 papers 数组元素）。
 *
 * <p>形状是 mock 里的 {@code {...scaleVo(code), questions: [...]}} ——
 * 即量表元信息的字段**平铺**在对象上，再加一个 questions。所以这里用继承而不是
 * 嵌套一个 {@code paper} 字段，否则前端 {@code buildQueue} 读的 {@code paper.scaleCode}
 * 会变成 undefined。
 *
 * <p>用 {@code BeanUtils.copyProperties} 而不是逐个 setter：字段以后加到 ScaleVO 上时，
 * 这里不用跟着改，也就不会出现"ScaleVO 加了字段、PaperVO 忘了抄"的静默缺失。
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class PaperVO extends ScaleVO {

    private List<QuestionVO> questions;

    public static PaperVO of(ScaleInfo info, List<QuestionVO> questions) {
        PaperVO vo = new PaperVO();
        BeanUtils.copyProperties(ScaleVO.from(info), vo);
        vo.setQuestions(questions);
        return vo;
    }
}
