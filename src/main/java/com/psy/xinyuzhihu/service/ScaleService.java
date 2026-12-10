package com.psy.xinyuzhihu.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.psy.xinyuzhihu.common.BizException;
import com.psy.xinyuzhihu.common.ResultCode;
import com.psy.xinyuzhihu.entity.ScaleInfo;
import com.psy.xinyuzhihu.entity.ScaleQuestion;
import com.psy.xinyuzhihu.mapper.ScaleInfoMapper;
import com.psy.xinyuzhihu.mapper.ScaleQuestionMapper;
import com.psy.xinyuzhihu.vo.QuestionVO;
import com.psy.xinyuzhihu.vo.ScaleVO;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 量表与题库的读取。
 *
 * <p>题目一律由服务端下发、前端不本地查表：这样题序、选项、反向与危机标记
 * 都在服务端可控，量表升级或修正题目不需要前端发版。
 */
@Service
public class ScaleService {

    private final ScaleInfoMapper scaleInfoMapper;
    private final ScaleQuestionMapper scaleQuestionMapper;
    private final ObjectMapper objectMapper;

    public ScaleService(ScaleInfoMapper scaleInfoMapper,
                        ScaleQuestionMapper scaleQuestionMapper,
                        ObjectMapper objectMapper) {
        this.scaleInfoMapper = scaleInfoMapper;
        this.scaleQuestionMapper = scaleQuestionMapper;
        this.objectMapper = objectMapper;
    }

    /** 全部启用中的量表 */
    public List<ScaleVO> listPapers() {
        List<ScaleInfo> list = scaleInfoMapper.selectList(Wrappers.<ScaleInfo>lambdaQuery()
                .eq(ScaleInfo::getStatus, 1)
                // 按 id 排：id 就是筛查级别与作答顺序的契约（1=PHQ2 … 7=CSSRS），
                // 用 create_time 排序会在同秒插入时产生不确定顺序
                .orderByAsc(ScaleInfo::getId));
        return list.stream().map(ScaleVO::from).toList();
    }

    /**
     * 按量表编码取题目（仅预览用，不落作答记录）。
     *
     * <p>⚠️ 未知编码返回 404 而不是空列表：前端 AssessmentCenter 的预览页
     * 拿到空数组会渲染成"该量表暂无题目"，让人以为题库没导入；
     * 404 明确指向"编码写错了"。
     */
    public Map<String, Object> questionsOf(String paperCode) {
        ScaleInfo info = scaleInfoMapper.selectOne(Wrappers.<ScaleInfo>lambdaQuery()
                .eq(ScaleInfo::getPaperCode, paperCode));
        if (info == null) {
            throw new BizException("未知量表：" + paperCode, ResultCode.NOT_FOUND.getCode());
        }

        List<ScaleQuestion> questions = scaleQuestionMapper.selectList(
                Wrappers.<ScaleQuestion>lambdaQuery()
                        .eq(ScaleQuestion::getScaleId, info.getId())
                        .orderByAsc(ScaleQuestion::getQuestionNo));

        // LinkedHashMap 保证响应里 paper 在 questions 前面。JSON 对象本身无序，
        // 但调试时对着响应看，稳定顺序省事。
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("paper", ScaleVO.from(info));
        result.put("questions", questions.stream().map(this::toVo).toList());
        return result;
    }

    /** 单题实体 → VO。测评流程也要用，故设为 public */
    public QuestionVO toVo(ScaleQuestion q) {
        QuestionVO vo = new QuestionVO();
        // id 直接用库里的值（种子已按 scaleId*1000+questionNo 写死），
        // 不再现算 —— 两处各算一次，改了一处就会错位
        vo.setId(q.getId());
        vo.setScaleId(q.getScaleId());
        vo.setScaleCode(q.getPaperCode());
        vo.setQuestionNo(q.getQuestionNo());
        vo.setContent(q.getContent());
        vo.setDimension(q.getDimension());
        // 库列是 bit、可空；Boolean 直接透传。null 会被前端当作 falsy，
        // 但这里补成 false 更明确：一道题"是不是反向题"不该是未知状态
        vo.setIsReverse(Boolean.TRUE.equals(q.getIsReverse()));
        vo.setIsCrisisItem(Boolean.TRUE.equals(q.getIsCrisisItem()));
        vo.setCrisisThreshold(q.getCrisisThreshold() == null ? 0 : q.getCrisisThreshold());
        vo.setOptionsJson(q.getOptionsJson());
        vo.setOptions(QuestionVO.parseOptions(q.getOptionsJson(), objectMapper));
        return vo;
    }
}
