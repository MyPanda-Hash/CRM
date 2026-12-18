package com.crm.bootstrap;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.entity.SysUser;
import com.crm.mapper.SysUserMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ApplicationArguments;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;

/**
 * 首次启动创建管理员。密码必须由环境变量提供，不写死默认值。
 * 已存在管理员时不做任何事，避免重启覆盖密码。
 */
@Component
public class AdminInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminInitializer.class);

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final String adminUsername;
    private final String adminPassword;
    private final String adminDisplayName;

    public AdminInitializer(SysUserMapper userMapper,
                            PasswordEncoder passwordEncoder,
                            @Value("${crm.bootstrap.admin-username:admin}") String adminUsername,
                            @Value("${crm.bootstrap.admin-password:}") String adminPassword,
                            @Value("${crm.bootstrap.admin-display-name:管理员}") String adminDisplayName) {
        this.userMapper = userMapper;
        this.passwordEncoder = passwordEncoder;
        this.adminUsername = adminUsername;
        this.adminPassword = adminPassword;
        this.adminDisplayName = adminDisplayName;
    }

    @Override
    public void run(ApplicationArguments args) {
        Long count = userMapper.selectCount(new QueryWrapper<SysUser>().eq("role", "ADMIN"));
        if (count != null && count > 0) {
            log.info("管理员已存在，跳过初始化");
            return;
        }
        if (adminPassword == null || adminPassword.isBlank()) {
            log.warn("未提供 CRM_ADMIN_PASSWORD，跳过管理员初始化（无法登录）");
            return;
        }
        SysUser admin = new SysUser();
        admin.setUsername(adminUsername);
        admin.setPasswordHash(passwordEncoder.encode(adminPassword));
        admin.setDisplayName(adminDisplayName);
        admin.setRole("ADMIN");
        admin.setEnabled(true);
        admin.setCreatedAt(OffsetDateTime.now());
        admin.setUpdatedAt(OffsetDateTime.now());
        userMapper.insert(admin);
        log.info("管理员 {} 初始化完成", adminUsername);
    }
}
