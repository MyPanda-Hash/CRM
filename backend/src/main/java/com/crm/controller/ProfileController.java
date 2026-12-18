package com.crm.controller;

import com.crm.common.ApiResponse;
import com.crm.entity.SysUser;
import com.crm.service.ProfileService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/profile")
public class ProfileController {

    private final ProfileService service;

    public ProfileController(ProfileService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> me() {
        return ApiResponse.ok(toView(service.me()));
    }

    @PatchMapping("/display-name")
    public ApiResponse<Map<String, Object>> displayName(@RequestBody Map<String, String> body) {
        return ApiResponse.ok(toView(service.updateDisplayName(body.get("displayName"))));
    }

    @PostMapping("/avatar")
    public ApiResponse<Map<String, Object>> upload(@RequestParam("file") MultipartFile file) throws IOException {
        return ApiResponse.ok(toView(service.uploadAvatar(file)));
    }

    @DeleteMapping("/avatar")
    public ApiResponse<Map<String, Object>> remove() {
        return ApiResponse.ok(toView(service.removeAvatar()));
    }

    /** 头像图片本身：不需要鉴权头，靠文件名不可猜测；前端 <img src> 直接用。 */
    @GetMapping("/avatar/{filename}")
    public ResponseEntity<Resource> avatar(@PathVariable String filename) {
        Path p = service.resolveAvatar(filename);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic())
                .contentType(MediaType.IMAGE_JPEG)
                .body(new FileSystemResource(p));
    }

    private Map<String, Object> toView(SysUser u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.getId());
        m.put("username", u.getUsername());
        m.put("displayName", u.getDisplayName());
        m.put("role", u.getRole());
        m.put("avatarPath", u.getAvatarPath());
        return m;
    }
}
