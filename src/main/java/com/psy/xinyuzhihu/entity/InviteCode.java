package com.psy.xinyuzhihu.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 辅导员邀请码。
 *
 * <p>用于解决"预置账号不想写默认弱密码"的问题：sys_user 里预置的辅导员账号
 * password 为 null、status = 0（停用），必须凭邀请码激活并自设密码才能登录。
 * 这样 SQL 脚本里不出现任何明文密码，也不存在"所有辅导员初始密码都是 123456"
 * 这种演示时说不出口的设定。
 *
 * <p>与 2.3 的说明一致：预置账号 password 留空 + status=0，凭码激活。
 */
@Data
@TableName("invite_code")
public class InviteCode {

    private Integer id;

    private String code;

    /** 该码激活的账号归属学院 */
    private String college;

    private String grade;

    private Integer maxUse;

    private Integer usedCount;

    private LocalDateTime expireTime;

    /** 1 启用 / 0 停用 */
    private Integer status;

    private String remark;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;

    @TableLogic
    private Boolean deleted;
}
