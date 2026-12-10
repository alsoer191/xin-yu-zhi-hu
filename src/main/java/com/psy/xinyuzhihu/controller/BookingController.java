package com.psy.xinyuzhihu.controller;

import com.psy.xinyuzhihu.common.R;
import com.psy.xinyuzhihu.dto.BookingCreateDTO;
import com.psy.xinyuzhihu.security.LoginUser;
import com.psy.xinyuzhihu.security.SecurityUtils;
import com.psy.xinyuzhihu.service.BookingService;
import com.psy.xinyuzhihu.vo.BookingVO;
import com.psy.xinyuzhihu.vo.SlotVO;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 预约心理老师（学生端 / 辅导员代办）。
 *
 * <p>三类人共用 {@code /booking}：
 * <ul>
 *   <li>学生：看空档、下单、看自己的单、取消自己的单 —— 只能动自己的。</li>
 *   <li>辅导员：替范围内的学生代办（把高危学生推给心理老师），
 *       ⚠️ 不能取消学生的单 —— 那是学生的决定，辅导员要撤销应该直接找老师。</li>
 *   <li>心理老师：**不从这里操作**，他们在 {@code /psych/**} 下管自己的时段和单。</li>
 * </ul>
 *
 * <p>学生端不返回老师姓名，只给匿名编号（理由见 {@code BookingService#codesOf}）。
 */
@RestController
@RequestMapping("/booking")
public class BookingController {

    private final BookingService bookingService;

    public BookingController(BookingService bookingService) {
        this.bookingService = bookingService;
    }

    /** 未来 28 天内所有开放空档（学生看） */
    @GetMapping("/slots")
    public R<List<SlotVO>> slots() {
        return R.ok(bookingService.openSlots());
    }

    /** 学生下单 */
    @PostMapping
    public R<BookingVO> create(@Valid @RequestBody BookingCreateDTO dto) {
        return R.ok(bookingService.createForStudent(SecurityUtils.getUserId(), dto));
    }

    /** 我的预约 */
    @GetMapping("/mine")
    public R<List<BookingVO>> mine() {
        return R.ok(bookingService.mineOfStudent(SecurityUtils.getUserId()));
    }

    /** 取消我的预约 */
    @DeleteMapping("/{id}")
    public R<Void> cancel(@PathVariable Long id) {
        bookingService.cancelByStudent(SecurityUtils.getUserId(), id);
        return R.ok();
    }

    /**
     * 辅导员替学生代办。
     *
     * <p>{@code warningId} 可选：从预警工作台点进来时带上，
     * 这样心理老师那边能直接知道"这个学生是被谁、因为什么推过来的"。
     */
    @PostMapping("/for-student")
    public R<BookingVO> createForStudent(@RequestParam Long studentId,
                                         @Valid @RequestBody BookingCreateDTO dto) {
        LoginUser counselor = SecurityUtils.getLoginUser();
        return R.ok(bookingService.createForCounselor(counselor, studentId, dto));
    }
}