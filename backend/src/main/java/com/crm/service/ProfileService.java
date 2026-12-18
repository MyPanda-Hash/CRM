package com.crm.service;

import com.crm.common.BizException;
import com.crm.entity.SysUser;
import com.crm.mapper.SysUserMapper;
import com.crm.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** 账号个性化：头像与显示名。只允许改自己的。 */
@Service
public class ProfileService {

    private static final Logger log = LoggerFactory.getLogger(ProfileService.class);

    private static final Set<String> ALLOWED = Set.of("png", "jpg", "jpeg", "webp", "gif");
    private static final long MAX_BYTES = 2L * 1024 * 1024;

    private final SysUserMapper userMapper;
    private final Path avatarRoot;

    public ProfileService(SysUserMapper userMapper,
                          @Value("${crm.storage.root:/opt/crm/storage}") String storageRoot) {
        this.userMapper = userMapper;
        this.avatarRoot = Paths.get(storageRoot).toAbsolutePath().normalize().resolve("avatars");
        try {
            Files.createDirectories(avatarRoot);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建头像目录 " + avatarRoot, e);
        }
    }

    public SysUser me() {
        SysUser u = userMapper.selectById(CurrentUser.get().id());
        if (u == null) throw new BizException(HttpStatus.NOT_FOUND, "用户不存在");
        return u;
    }

    public SysUser updateDisplayName(String displayName) {
        if (displayName == null || displayName.isBlank()) throw new BizException("显示名不能为空");
        if (displayName.length() > 64) throw new BizException("显示名不能超过 64 字");
        SysUser u = me();
        u.setDisplayName(displayName.trim());
        u.setUpdatedAt(OffsetDateTime.now());
        userMapper.updateById(u);
        return u;
    }

    public SysUser uploadAvatar(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) throw new BizException("请选择图片");
        if (file.getSize() > MAX_BYTES) throw new BizException("头像不能超过 2MB");
        String original = file.getOriginalFilename() == null ? "avatar" : file.getOriginalFilename();
        int dot = original.lastIndexOf('.');
        String ext = dot >= 0 ? original.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        if (!ALLOWED.contains(ext)) throw new BizException("只支持 png / jpg / webp / gif");

        SysUser u = me();
        String name = u.getId() + "-" + UUID.randomUUID().toString().substring(0, 8) + "." + ext;
        Path target = avatarRoot.resolve(name).normalize();
        if (!target.startsWith(avatarRoot)) throw new BizException(HttpStatus.FORBIDDEN, "非法路径");
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }

        if (u.getAvatarPath() != null) {
            try {
                Files.deleteIfExists(avatarRoot.resolve(u.getAvatarPath()));
            } catch (IOException e) {
                log.warn("删除旧头像失败: {}", u.getAvatarPath(), e);
            }
        }

        u.setAvatarPath(name);
        u.setAvatarMime(file.getContentType());
        u.setUpdatedAt(OffsetDateTime.now());
        userMapper.updateById(u);
        return u;
    }

    public Path resolveAvatar(String filename) {
        Path p = avatarRoot.resolve(filename).normalize();
        if (!p.startsWith(avatarRoot)) throw new BizException(HttpStatus.FORBIDDEN, "非法路径");
        if (!Files.exists(p)) throw new BizException(HttpStatus.NOT_FOUND, "头像不存在");
        return p;
    }

    public SysUser removeAvatar() {
        SysUser u = me();
        if (u.getAvatarPath() != null) {
            try {
                Files.deleteIfExists(avatarRoot.resolve(u.getAvatarPath()));
            } catch (IOException ignored) { }
        }
        u.setAvatarPath(null);
        u.setAvatarMime(null);
        userMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, u.getId())
                .set(SysUser::getAvatarPath, null)
                .set(SysUser::getAvatarMime, null)
                .set(SysUser::getUpdatedAt, OffsetDateTime.now()));
        return u;
    }
}
