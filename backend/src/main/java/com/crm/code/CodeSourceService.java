package com.crm.code;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.entity.CodeSource;
import com.crm.mapper.CodeSourceMapper;
import com.crm.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** 代码来源的查询与删除，所有入口都过客户隔离。 */
@Service
public class CodeSourceService {

    private static final Logger log = LoggerFactory.getLogger(CodeSourceService.class);

    private final CodeSourceMapper mapper;
    private final CodeStorage storage;

    public CodeSourceService(CodeSourceMapper mapper, CodeStorage storage) {
        this.mapper = mapper;
        this.storage = storage;
    }

    public List<CodeSource> listByClient(Long clientId, String kind) {
        CurrentUser.assertCanRead(clientId);
        QueryWrapper<CodeSource> qw = new QueryWrapper<CodeSource>().eq("client_id", clientId);
        if (kind != null && !kind.isBlank()) {
            qw.eq("kind", kind.toUpperCase());
        }
        return mapper.selectList(qw.orderByDesc("created_at"));
    }

    public CodeSource get(Long id) {
        CodeSource s = mapper.selectById(id);
        if (s == null) throw new BizException(HttpStatus.NOT_FOUND, "代码来源不存在");
        CurrentUser.assertCanRead(s.getClientId());
        return s;
    }

    public void delete(Long id) {
        CodeSource s = get(id);
        if (CodeSource.KIND_PULLED.equals(s.getKind())) {
            throw new BizException("仓库镜像由拉取任务管理，不能单独删除；如需清理请删除仓库");
        }
        try {
            Path dir = storage.resolveByStoragePath(s.getStoragePath());
            CodeUploadService.deleteRecursively(dir);
        } catch (IOException e) {
            log.warn("删除代码目录失败，仅删记录: {}", s.getStoragePath(), e);
        }
        mapper.deleteById(id);
    }

    /** 仓库被删除时清理其镜像与登记。 */
    public void deleteByRepo(Long repoId) {
        List<CodeSource> list = mapper.selectList(new QueryWrapper<CodeSource>().eq("repo_id", repoId));
        for (CodeSource s : list) {
            try {
                if (s.getStoragePath() != null) {
                    CodeUploadService.deleteRecursively(storage.resolveByStoragePath(s.getStoragePath()));
                }
            } catch (Exception e) {
                log.warn("清理仓库镜像失败 repo={}", repoId, e);
            }
            mapper.deleteById(s.getId());
        }
    }
}
