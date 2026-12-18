package com.crm.security;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.entity.SysUser;
import com.crm.mapper.ClientGrantMapper;
import com.crm.mapper.SysUserMapper;
import org.springframework.stereotype.Service;

import java.util.Set;

@Service
public class AuthUserService {

    private final SysUserMapper userMapper;
    private final ClientGrantMapper grantMapper;

    public AuthUserService(SysUserMapper userMapper, ClientGrantMapper grantMapper) {
        this.userMapper = userMapper;
        this.grantMapper = grantMapper;
    }

    public AuthUser loadByUsername(String username) {
        SysUser user = userMapper.selectOne(new QueryWrapper<SysUser>().eq("username", username));
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) {
            return null;
        }
        Set<Long> clientIds = "ADMIN".equals(user.getRole())
                ? null
                : Set.copyOf(grantMapper.findClientIdsByUser(user.getId()));
        return new AuthUser(user.getId(), user.getUsername(), user.getDisplayName(),
                user.getRole(), clientIds);
    }
}
