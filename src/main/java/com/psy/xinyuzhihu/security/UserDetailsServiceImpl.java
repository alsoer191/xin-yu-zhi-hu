package com.psy.xinyuzhihu.security;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.psy.xinyuzhihu.entity.SysUser;
import com.psy.xinyuzhihu.mapper.SysUserMapper;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/**
 * 按用户名加载账号。
 *
 * <p>登录（DaoAuthenticationProvider 调用）与每次请求的 token 校验（JwtAuthenticationFilter 调用）
 * 共用这一个方法 —— 两条路径的账号判定必须完全一致，否则会出现
 * "能登录但每个请求都 401"或反过来的诡异状态。
 */
@Service
public class UserDetailsServiceImpl implements UserDetailsService {

    private final SysUserMapper sysUserMapper;

    public UserDetailsServiceImpl(SysUserMapper sysUserMapper) {
        this.sysUserMapper = sysUserMapper;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        // 逻辑删除由 @TableLogic 自动追加 deleted = 0，这里不用手写
        SysUser user = sysUserMapper.selectOne(
                Wrappers.<SysUser>lambdaQuery().eq(SysUser::getUsername, username));

        if (user == null) {
            throw new UsernameNotFoundException("账号不存在");
        }

        return new LoginUser(
                user.getId(),
                user.getUsername(),
                user.getPassword(),
                user.getRealName(),
                user.getRole(),
                user.getCollege(),
                user.getGrade(),
                user.getClassName(),
                user.getMajor(),
                user.getPhone(),
                user.getStatus());
    }
}
