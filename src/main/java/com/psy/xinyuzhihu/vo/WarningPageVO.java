package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.util.List;

/**
 * 预警看板分页。
 *
 * <p>字段名与前端 {@code el-pagination} 的绑定逐字一致（{@code total} / {@code records}），
 * 理由见 {@link HistoryPageVO} 的注释：改成 rows/count 会让页码永远"共 0 条"而列表内容是对的。
 * {@code page}/{@code size} 前端不读，但 mock 会回，保持一致以免契约比对出现无意义的差异。
 */
@Data
public class WarningPageVO {

    private Long total;

    private List<WarningVO> records;

    private Integer page;

    private Integer size;

    public static WarningPageVO of(List<WarningVO> records, long total, int page, int size) {
        WarningPageVO vo = new WarningPageVO();
        vo.setRecords(records);
        vo.setTotal(total);
        vo.setPage(page);
        vo.setSize(size);
        return vo;
    }
}
