package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.SlotCreateDTO;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.service.BookingService;
import com.psy.xinyuzhihu.vo.BookingVO;
import com.psy.xinyuzhihu.vo.SlotVO;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 心理老师端：自己的时段与预约（任务10 的预约管理部分）。
 *
 * <p>权限：整组 {@code /psych/**} 在 SecurityConfig 里限定 {@code hasRole("PSYCH")}。
 *
 * <p>⚠️ 这里**没有**"查所有老师的预约"的方法，也刻意不加。
 * 心理老师之间互相可见的是"哪位老师接了多少学生"这种统计（大屏用），
 * 不是"张三在跟谁聊什么"——后者是另一个人的咨询记录，跨老师可见会让
 * 学生换成"不敢约"。
 */
@RestController
@RequestMapping("/psych")
public class PsychController {

    private final BookingService bookingService;

    public PsychController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    /** 我的日程（默认今天起 14 天） */
    @GetMapping("/calendar")
    public R<List<Map<String, Object>>> calendar(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return R.ok(bookingService.psychCalendar(SecurityUtils.getUserId(), from, to));
    }

    /** 开放一个可约时段 */
    @PostMapping("/slot")
    public R<SlotVO> openSlot(@Valid @RequestBody SlotCreateDTO dto) {
        return R.ok(bookingService.openSlot(SecurityUtils.getUserId(), dto));
    }

    /**
     * 修改自己已开放的时段（时间、日期都能改）。
     *
     * <p>用 POST 而不是 PUT：前端 axios 的 PUT 走同一套请求体解析，
     * 但项目里其它写接口清一色 POST，混用会让"这个接口有没有过网关"变成一个要靠记忆回答的问题。
     */
    @PostMapping("/slot/{id}")
    public R<SlotVO> updateSlot(@PathVariable Long id, @Valid @RequestBody SlotCreateDTO dto) {
        return R.ok(bookingService.updateSlot(SecurityUtils.getUserId(), id, dto));
    }

    /** 关闭一个时段（没有活跃预约时才能关） */
    @PostMapping("/slot/{id}/close")
    public R<Void> closeSlot(@PathVariable Long id) {
        bookingService.closeSlot(SecurityUtils.getUserId(), id);
        return R.ok();
    }

    /** 我的预约单（活跃 + 近 30 天历史） */
    @GetMapping("/bookings")
    public R<List<BookingVO>> bookings() {
        return R.ok(bookingService.psychBookings(SecurityUtils.getUserId()));
    }

    @PostMapping("/bookings/{id}/confirm")
    public R<BookingVO> confirm(@PathVariable Long id) {
        return R.ok(bookingService.confirm(SecurityUtils.getUserId(), id));
    }

    @PostMapping("/bookings/{id}/complete")
    public R<BookingVO> complete(@PathVariable Long id) {
        return R.ok(bookingService.complete(SecurityUtils.getUserId(), id));
    }

    @PostMapping("/bookings/{id}/no-show")
    public R<BookingVO> noShow(@PathVariable Long id) {
        return R.ok(bookingService.noShow(SecurityUtils.getUserId(), id));
    }
}