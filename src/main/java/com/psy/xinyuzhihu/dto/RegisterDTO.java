package com.psy.xinyuzhihu.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 学生注册入参（对应 RegisterView 的学生表单）。
 *
 * <p>身份标识改为**手机号**：注册后 username = phone（见 AuthService.register），
 * 登录也用手机号。学号不再是必填 —— 自助注册的学生还没有学号，
 * 这也正是"归属校验"必须换成三元组的原因。
 *
 * <p>学院/年级/班级由前端传，但**必须能在学籍库里匹配到**（服务端校验，
 * 见 AuthService.register）。不能像以前那样"一律取自名单"：
 * 现在没有学号可以定位到名单里的某一行，只能反过来验证"这个班级存在"。
 * 归属直接决定辅导员的管辖范围与统计口径，所以这道校验不能省。
 *
 * <p>姓名是自由填写、不与学籍库比对：名单里的姓名与学生本人可能不一致
 * （改名、生僻字），拿它当准入门槛会把人挡在外面，而它并不承担安全职责 ——
 * 真正决定能看到什么数据的是归属，不是姓名。
 */
@Data
public class RegisterDTO {

    /**
     * 手机号正则。**唯一真源**：{@link CounselorRegisterDTO} 直接引用这个常量，
     * {@code AuthService} 也用它判断"输入是不是手机号"以决定错误文案。
     * 三处各写一份的话，改了一处就会开始漂移。
     */
    public static final String PHONE_REGEX = "^1[3-9]\\d{9}$";

    @NotBlank(message = "请输入手机号")
    @Pattern(regexp = PHONE_REGEX, message = "手机号格式不正确")
    private String phone;

    @NotBlank(message = "请输入姓名")
    @Size(max = 50, message = "姓名长度不合法")
    private String realName;

    @NotBlank(message = "请选择学院")
    @Size(max = 64, message = "学院名称过长")
    private String college;

    @NotBlank(message = "请选择年级")
    @Size(max = 16, message = "年级不合法")
    private String grade;

    @NotBlank(message = "请选择班级")
    @Size(max = 64, message = "班级名称过长")
    private String className;

    @NotBlank(message = "请输入密码")
    @Size(min = 6, max = 32, message = "密码长度需在 6~32 位之间")
    private String password;

    /**
     * 隐私政策与测评知情同意书。
     *
     * <p>用 @NotNull 而非 @AssertTrue：@AssertTrue 的默认消息是英文的
     * "must be true"，给用户看很突兀。用 @NotNull + 自定义消息，
     * 未勾选时得到的是中文提示。
     *
     * <p>这个字段不是走过场：心理健康测评涉及敏感个人信息，
     * 知情同意是伦理要求。前端用 canSubmit 拦了一道，后端这一道是真正的执行点。
     */
    @NotNull(message = "请先阅读并同意《隐私政策》与《测评知情同意书》")
    private Boolean agreePrivacy;
}
