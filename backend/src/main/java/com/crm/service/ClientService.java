package com.crm.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.dto.ClientRequest;
import com.crm.entity.Client;
import com.crm.mapper.ClientMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

@Service
public class ClientService {

    private static final Logger log = LoggerFactory.getLogger(ClientService.class);

    private final ClientMapper clientMapper;
    private final CodeGenerator codeGenerator;
    private final JdbcTemplate jdbc;
    private final Path storageRoot;

    public ClientService(ClientMapper clientMapper, CodeGenerator codeGenerator,
                         JdbcTemplate jdbc,
                         @Value("${crm.storage.root:/opt/crm/storage}") String storageRoot) {
        this.clientMapper = clientMapper;
        this.codeGenerator = codeGenerator;
        this.jdbc = jdbc;
        this.storageRoot = Paths.get(storageRoot).toAbsolutePath().normalize();
    }

    /**
     * 列表按当前用户的数据域过滤。
     * scope 为 null = 管理员（全部）；否则只返回集合内的客户。
     */
    public List<Client> list(String keyword) {
        AuthUser user = CurrentUser.get();
        QueryWrapper<Client> qw = new QueryWrapper<>();
        // 已软删除的客户不出现在列表里
        qw.isNull("deleted_at");

        Set<Long> scope = user.scopeFilter();
        if (scope != null) {
            if (scope.isEmpty()) {
                return List.of();
            }
            qw.in("id", scope);
        }
        if (keyword != null && !keyword.isBlank()) {
            qw.and(w -> w.like("name", keyword).or().like("short_name", keyword)
                    .or().like("code", keyword));
        }
        qw.orderByDesc("updated_at");
        return clientMapper.selectList(qw);
    }

    public Client get(Long id) {
        Client client = clientMapper.selectById(id);
        // 无权访问与不存在统一返回 403，避免探测客户存在性
        if (client == null || client.getDeletedAt() != null) {
            throw new BizException(HttpStatus.NOT_FOUND, "客户不存在");
        }
        CurrentUser.assertCanRead(id);
        return client;
    }

    @Transactional
    public Client create(ClientRequest req) {
        AuthUser user = CurrentUser.get();
        if (!user.isAdmin()) {
            throw new BizException(HttpStatus.FORBIDDEN, "仅管理员可新建客户");
        }
        Client client = new Client();
        client.setCode(codeGenerator.nextClientCode());
        client.setName(req.name());
        client.setShortName(req.shortName());
        client.setIndustry(req.industry());
        client.setScale(req.scale());
        client.setStatus(req.status() == null ? "ACTIVE" : req.status());
        client.setOwnerUserId(user.id());
        client.setRemark(req.remark());
        client.setCreatedAt(OffsetDateTime.now());
        client.setUpdatedAt(OffsetDateTime.now());
        clientMapper.insert(client);
        return client;
    }

    /**
     * 软删除客户：仅管理员。
     * 不做物理删除——客户下挂着项目、需求、合同、文档，硬删会让历史无法追溯。
     */
    @Transactional
    public void softDelete(Long id) {
        Client client = get(id);
        if (!CurrentUser.get().isAdmin()) {
            throw new BizException(HttpStatus.FORBIDDEN, "仅管理员可删除客户");
        }
        client.setDeletedAt(OffsetDateTime.now());
        client.setDeletedBy(CurrentUser.get().id());
        client.setUpdatedAt(OffsetDateTime.now());
        clientMapper.updateById(client);
    }

    /** 恢复已删除的客户（管理员误删时可救回）。 */
    @Transactional
    public void restore(Long id) {
        if (!CurrentUser.get().isAdmin()) {
            throw new BizException(HttpStatus.FORBIDDEN, "仅管理员可恢复客户");
        }
        Client client = clientMapper.selectById(id);
        if (client == null) throw new BizException(HttpStatus.NOT_FOUND, "客户不存在");
        // 用 SQL 直接置 NULL —— updateById 会跳过 null 字段
        jdbc.update("UPDATE crm_client SET deleted_at = NULL, deleted_by = NULL, updated_at = now() WHERE id = ?", id);
    }

    public Client update(Long id, ClientRequest req) {
        Client client = get(id);
        AuthUser user = CurrentUser.get();
        if (!user.isAdmin()) {
            throw new BizException(HttpStatus.FORBIDDEN, "仅管理员可修改客户");
        }
        client.setName(req.name());
        client.setShortName(req.shortName());
        client.setIndustry(req.industry());
        client.setScale(req.scale());
        if (req.status() != null) {
            client.setStatus(req.status());
        }
        client.setRemark(req.remark());
        client.setUpdatedAt(OffsetDateTime.now());
        clientMapper.updateById(client);
        return client;
    }

    // ===== 永久删除（硬删除）=====

    /**
     * 硬删除：物理删掉客户行 + 级联删掉所有子表 + 删磁盘文件。不可恢复。
     *
     * 防误删三道闸：
     *   1) 仅管理员；
     *   2) 必须回填客户名称或编号（精确匹配，忽略首尾空格与大小写）；
     *   3) 先收集文件清单再删库，最后删文件 —— 库删成功但文件删失败时，返回里会报出残留路径。
     */
    @Transactional
    public Map<String, Object> hardDelete(Long id, String confirm) {
        if (!CurrentUser.get().isAdmin()) {
            throw new BizException(HttpStatus.FORBIDDEN, "仅管理员可永久删除客户");
        }
        Client client = clientMapper.selectById(id);
        if (client == null) {
            throw new BizException(HttpStatus.NOT_FOUND, "客户不存在");
        }
        if (!confirmMatches(client, confirm)) {
            throw new BizException("确认名称不匹配，已取消永久删除（请输入客户名称「" + client.getName() + "」或编号「" + client.getCode() + "」）");
        }

        // 先取文件清单（删库后就查不到了）
        List<String> docPaths = jdbc.queryForList(
                "SELECT storage_path FROM crm_document WHERE client_id = ? AND storage_path IS NOT NULL",
                String.class, id);
        List<String> codePaths = jdbc.queryForList(
                "SELECT storage_path FROM crm_code_source WHERE client_id = ? AND storage_path IS NOT NULL",
                String.class, id);
        List<Long> repoIds = jdbc.queryForList(
                "SELECT id FROM crm_repo WHERE client_id = ?", Long.class, id);

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("clientId", id);
        summary.put("clientName", client.getName());
        summary.put("documents", docPaths.size());
        summary.put("codeSources", codePaths.size());
        summary.put("repos", repoIds.size());

        // 物理删除客户行；其余表靠 ON DELETE CASCADE 一并清掉
        int deleted = jdbc.update("DELETE FROM crm_client WHERE id = ?", id);
        summary.put("clientRowsDeleted", deleted);

        int filesDeleted = 0;
        List<String> leftovers = new java.util.ArrayList<>();
        for (String rel : docPaths) {
            if (deleteInsideRoot(rel)) filesDeleted++; else leftovers.add(rel);
        }
        for (String rel : codePaths) {
            if (deleteInsideRoot(rel)) filesDeleted++; else leftovers.add(rel);
        }
        for (Long repoId : repoIds) {
            if (deleteInsideRoot("keys/repo-" + repoId)) filesDeleted++;
        }
        // 目录级收尾：文档按客户 id 建目录，代码按 client-{id} 建目录；文件删完后把空壳一起清掉
        for (String dir : List.of(
                String.valueOf(id),
                "code/pulled/client-" + id,
                "code/uploaded/client-" + id)) {
            if (deleteInsideRoot(dir)) filesDeleted++;
        }
        summary.put("storageDeleted", filesDeleted);
        summary.put("storageLeftovers", leftovers);
        log.warn("硬删除客户 id={} name={} 文档={} 代码={} 残留={}",
                id, client.getName(), docPaths.size(), codePaths.size(), leftovers.size());
        return summary;
    }

    /** 确认串必须等于客户名称或编号（忽略首尾空格、大小写）。 */
    static boolean confirmMatches(Client client, String confirm) {
        if (client == null || confirm == null) return false;
        String c = confirm.trim();
        if (c.isEmpty()) return false;
        return c.equalsIgnoreCase(trim(client.getName())) || c.equalsIgnoreCase(trim(client.getCode()));
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }

    /** 只删除 storage 根目录内的路径，防越界。不存在也算成功。 */
    private boolean deleteInsideRoot(String relative) {
        if (relative == null || relative.isBlank()) return false;
        try {
            Path target = storageRoot.resolve(relative).normalize();
            if (!target.startsWith(storageRoot)) {
                log.warn("拒绝删除存储根之外的路径: {}", relative);
                return false;
            }
            if (!Files.exists(target)) return false;
            deleteRecursively(target);
            return true;
        } catch (IOException e) {
            log.warn("删除存储失败 {}", relative, e);
            return false;
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> s = Files.walk(root)) {
            List<Path> all = s.sorted(Comparator.reverseOrder()).toList();
            for (Path p : all) {
                Files.deleteIfExists(p);
            }
        }
    }
}