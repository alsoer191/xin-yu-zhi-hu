package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.MoodCheckinDTO;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.service.MoodService;
import com.psy.xinyuzhihu.vo.MoodOverviewVO;
import com.psy.xinyuzhihu.vo.MoodWeekVO;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * 情绪打卡（任务8）。
 *
 * <p>⚠️ 路径不带 /api（反向代理已剥掉前缀，见 AuthController 的同一说明）。
 *
 * <p>userId 一律从 {@link SecurityUtils#getUserId()} 取 —— 打卡内容是私密数据，
 * 接受前端传 userId 等于把"看别人的情绪曲线"做成了一个参数。
 *
 * <p>权限：登录即可（学生、辅导员、心理老师都能打卡）。这不是管理数据，
 * 是每个人自己的东西；辅导员要看的班级趋势走另一套只读接口（另行提供）。
 */
@RestController
@RequestMapping("/mood")
public class MoodController {

    private final MoodService moodService;

    public MoodController(MoodService moodService) {
        this.moodService = moodService;
    }

    /** 打卡页首屏：今天、连续天数、本周进度、最近 14 天 */
    @GetMapping("/overview")
    public R<MoodOverviewVO> overview() {
        return R.ok(moodService.overview(SecurityUtils.getUserId()));
    }

    /**
     * 提交打卡（同一天重复提交 = 修改）。
     *
     * <p>返回 {@code true} 表示新建、{@code false} 表示覆盖了当天记录 ——
     * 前端据此提示"打卡成功"还是"已更新今天的记录"，避免学生以为一次点出了两条。
     */
    @PostMapping("/checkin")
    public R<Boolean> checkin(@Valid @RequestBody MoodCheckinDTO dto) {
        return R.ok(moodService.checkin(SecurityUtils.getUserId(), dto));
    }

    /**
     * 某一周的情绪单（"情绪单打包存记录可随时观看"）。
     *
     * @param date 这一周里的任意一天，为空取本周
     */
    @GetMapping("/week")
    public R<MoodWeekVO> week(
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return R.ok(moodService.week(SecurityUtils.getUserId(), date));
    }

    /** 删掉某天的打卡（点错了/不想记了） */
    @DeleteMapping("/checkin")
    public R<Void> remove(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        moodService.remove(SecurityUtils.getUserId(), date);
        return R.ok(null);
    }
}