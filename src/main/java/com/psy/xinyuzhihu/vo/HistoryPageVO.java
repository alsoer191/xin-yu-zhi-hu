package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.util.List;

/**
 * 历史测评分页。
 *
 * <p>分页字段名（{@code total / records / page / size}）与前端 el-pagination 的
 * {@code :total} 绑定逐字段一致；改成 {@code rows} 或 {@code count} 会让页码永远显示
 * "共 0 条"，而列表内容却是对的 —— 一个很容易被忽略的错位。
 */
@Data
public class HistoryPageVO {

    private Long total;

    private List<HistoryItemVO> records;

    private Integer page;

    private Integer size;

    public static HistoryPageVO of(List<HistoryItemVO> records, long total, int page, int size) {
        HistoryPageVO vo = new HistoryPageVO();
        vo.setRecords(records);
        vo.setTotal(total);
        vo.setPage(page);
        vo.setSize(size);
        return vo;
    }
}
