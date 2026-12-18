package com.crm.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.entity.Document;
import com.crm.mapper.DocumentMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);

    private final DocumentMapper mapper;
    private final Path root;

    public DocumentService(DocumentMapper mapper,
                           @Value("${crm.storage.root:/opt/crm/storage}") String storageRoot) {
        this.mapper = mapper;
        this.root = Paths.get(storageRoot).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.root);
        } catch (IOException e) {
            throw new IllegalStateException("无法创建存储目录 " + this.root, e);
        }
    }

    public List<Document> listByClient(Long clientId, String category) {
        CurrentUser.assertCanRead(clientId);
        QueryWrapper<Document> qw = new QueryWrapper<Document>().eq("client_id", clientId);
        if (category != null && !category.isBlank()) {
            qw.eq("category", category);
        }
        return mapper.selectList(qw.orderByDesc("created_at"));
    }

    /** 项目维度的资料清单 */
    public List<Document> listByProject(Long projectId) {
        List<Document> list = mapper.selectList(new QueryWrapper<Document>()
                .eq("project_id", projectId).orderByDesc("created_at"));
        if (!list.isEmpty()) {
            CurrentUser.assertCanRead(list.get(0).getClientId());
        }
        return list;
    }

    public Document get(Long id) {
        Document d = mapper.selectById(id);
        if (d == null) throw new BizException(HttpStatus.NOT_FOUND, "文档不存在");
        CurrentUser.assertCanRead(d.getClientId());
        return d;
    }

    /** 真实文件路径，且必须落在 root 内（防目录穿越） */
    public Path resolveFile(Document d) {
        Path p = root.resolve(d.getStoragePath()).normalize();
        if (!p.startsWith(root)) {
            throw new BizException(HttpStatus.FORBIDDEN, "非法路径");
        }
        return p;
    }

    public Document upload(Long clientId, Long projectId, String category, String title,
                           MultipartFile file) throws IOException {
        CurrentUser.assertCanRead(clientId);
        if (file == null || file.isEmpty()) {
            throw new BizException("文件为空");
        }

        AuthUser user = CurrentUser.get();
        String original = file.getOriginalFilename() == null ? "unnamed" : file.getOriginalFilename();
        String ext = "";
        int dot = original.lastIndexOf('.');
        if (dot >= 0) ext = original.substring(dot + 1).toLowerCase(Locale.ROOT);

        // 按 客户/年-月/uuid.ext 分目录，避免单目录文件过多
        String month = OffsetDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM"));
        String rel = clientId + "/" + month + "/" + UUID.randomUUID() + (ext.isEmpty() ? "" : "." + ext);
        Path target = root.resolve(rel).normalize();
        if (!target.startsWith(root)) {
            throw new BizException(HttpStatus.FORBIDDEN, "非法路径");
        }
        Files.createDirectories(target.getParent());
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, target);
        }

        Document d = new Document();
        d.setClientId(clientId);
        d.setProjectId(projectId);
        d.setCategory(category == null ? "OTHER" : category);
        d.setTitle(title == null || title.isBlank() ? original : title);
        d.setOriginalName(original);
        d.setStoragePath(rel);
        d.setSizeBytes(file.getSize());
        d.setMimeType(file.getContentType());
        d.setUploadedBy(user.id());
        d.setCreatedAt(OffsetDateTime.now());
        d.setUpdatedAt(OffsetDateTime.now());
        d.setContentText(extractText(target, ext));
        mapper.insert(d);
        return d;
    }

    /**
     * 正文提取：只处理纯文本类（txt/md/csv/json/log/xml）与有限度支持。
     * PDF/DOCX 需要额外依赖，当前阶段先留空，避免引入 30MB 依赖却调不准。
     */
    private String extractText(Path file, String ext) {
        Set<String> plain = Set.of("txt", "md", "csv", "json", "log", "xml", "yaml", "yml", "sql", "java", "js", "vue", "py");
        if (!plain.contains(ext)) {
            return null;
        }
        try {
            byte[] bytes = Files.readAllBytes(file);
            // 超过 2MB 的纯文本不全文入库，只留前 2MB
            int len = Math.min(bytes.length, 2 * 1024 * 1024);
            return new String(bytes, 0, len, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("正文提取失败 {}", file, e);
            return null;
        }
    }

    public void delete(Long id) {
        Document d = get(id);
        try {
            Files.deleteIfExists(resolveFile(d));
        } catch (IOException e) {
            log.warn("删除文件失败，仅删记录: {}", d.getStoragePath(), e);
        }
        mapper.deleteById(id);
    }

    public void updateSummary(Long id, String summary) {
        Document d = get(id);
        d.setSummary(summary);
        d.setUpdatedAt(OffsetDateTime.now());
        d.setUpdatedBy(CurrentUser.get().id());
        mapper.updateById(d);
    }
}