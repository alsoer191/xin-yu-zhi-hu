package com.psy.xinyuzhihu.vo;

import lombok.Data;

import java.util.List;

/**
 * 学生名单分页。
 *
 * <p>字段名（{@code total / records / page / size}）与前端 el-pagination 的
 * {@code :total} 绑定逐字段一致，理由见 {@link HistoryPageVO} 的注释 ——
 * 改成 rows/count 会让页码永远显示"共 0 条"，而列表内容却是对的。
 */
@Data
public class CounselorStudentPageVO {

    private Long total;

    private List<CounselorStudentVO> records;

    private Integer page;

    private Integer size;

    public static CounselorStudentPageVO of(List<CounselorStudentVO> records,
                                            long total, int page, int size) {
        CounselorStudentPageVO vo = new CounselorStudentPageVO();
        vo.setRecords(records);
        vo.setTotal(total);
        vo.setPage(page);
        vo.setSize(size);
        return vo;
    }
}
