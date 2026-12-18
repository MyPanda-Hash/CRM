package com.crm.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.dto.ProjectRequest;
import com.crm.entity.Project;
import com.crm.mapper.ProjectMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ProjectService {

    private final ProjectMapper projectMapper;
    private final JdbcTemplate jdbc;

    public ProjectService(ProjectMapper projectMapper, JdbcTemplate jdbc) {
        this.projectMapper = projectMapper;
        this.jdbc = jdbc;
    }

    /** 全局项目框架：不属于任何客户，所有登录用户可见。 */
    public List<Project> listGlobal() {
        return projectMapper.selectList(new QueryWrapper<Project>()
                .eq("scope", "GLOBAL")
                .orderByDesc("updated_at"));
    }

    /** 某客户的项目：按数据域过滤。 */
    public List<Project> listByClient(Long clientId) {
        CurrentUser.assertCanRead(clientId);
        return projectMapper.selectList(new QueryWrapper<Project>()
                .eq("client_id", clientId)
                .ne("scope", "GLOBAL")
                .orderByDesc("updated_at"));
    }

    /** 当前用户可见的全部项目（管理员全量，成员按授权客户）。 */
    public List<Project> listAll() {
        AuthUser user = CurrentUser.get();
        QueryWrapper<Project> qw = new QueryWrapper<>();
        Set<Long> scope = user.scopeFilter();
        if (scope != null) {
            if (scope.isEmpty()) {
                // 只给全局框架，客户项目一个都看不到
                return projectMapper.selectList(new QueryWrapper<Project>()
                        .eq("scope", "GLOBAL").orderByDesc("updated_at"));
            }
            // 全局框架 + 授权客户的客户项目
            qw.and(w -> w.eq("scope", "GLOBAL").or().in("client_id", scope));
        }
        return projectMapper.selectList(qw.orderByDesc("updated_at"));
    }

    public Project get(Long id) {
        Project p = projectMapper.selectById(id);
        if (p == null) throw new BizException(HttpStatus.NOT_FOUND, "项目不存在");
        // 全局框架不做客户域校验
        if (!"GLOBAL".equals(p.getScope()) && p.getClientId() != null) {
            CurrentUser.assertCanRead(p.getClientId());
        }
        return p;
    }

    public Map<String, Object> stats(Long projectId) {
        Project p = get(projectId);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT requirement_count, requirement_done, document_count, repo_count, storage_bytes "
                        + "FROM v_project_stats WHERE project_id = ?", projectId);
        if (rows.isEmpty()) {
            return Map.of("projectId", projectId);
        }
        Map<String, Object> out = new java.util.LinkedHashMap<>(rows.get(0));
        out.put("projectId", projectId);
        if (p.getClientId() != null) out.put("clientId", p.getClientId());
        out.put("scope", p.getScope());
        return out;
    }

    public List<Map<String, Object>> statsByClient(Long clientId) {
        CurrentUser.assertCanRead(clientId);
        return jdbc.queryForList(
                "SELECT project_id, name, status, progress, requirement_count, requirement_done, "
                        + "document_count, repo_count, storage_bytes "
                        + "FROM v_project_stats WHERE client_id = ? ORDER BY project_id", clientId);
    }

    @Transactional
    public Project create(ProjectRequest req) {
        boolean global = "GLOBAL".equalsIgnoreCase(req.scope());
        if (global) {
            // 只有管理员能建全局框架
            if (!CurrentUser.get().isAdmin()) {
                throw new BizException(HttpStatus.FORBIDDEN, "仅管理员可创建全局项目框架");
            }
        } else {
            if (req.clientId() == null) {
                throw new BizException("客户项目必须指定客户");
            }
            CurrentUser.assertCanRead(req.clientId());
        }

        Project p = new Project();
        p.setScope(global ? "GLOBAL" : "CLIENT");
        p.setClientId(global ? null : req.clientId());
        apply(p, req);
        p.setCreatedAt(OffsetDateTime.now());
        p.setUpdatedAt(OffsetDateTime.now());
        p.setCreatedBy(CurrentUser.get().id());
        p.setUpdatedBy(CurrentUser.get().id());
        projectMapper.insert(p);
        return p;
    }

    @Transactional
    public Project update(Long id, ProjectRequest req) {
        Project p = get(id);
        apply(p, req);
        p.setUpdatedAt(OffsetDateTime.now());
        p.setUpdatedBy(CurrentUser.get().id());
        projectMapper.updateById(p);
        return p;
    }

    @Transactional
    public Project updateProgress(Long id, Integer progress) {
        Project p = get(id);
        if (progress == null || progress < 0 || progress > 100) {
            throw new BizException("进度必须在 0-100 之间");
        }
        p.setProgress(progress);
        p.setUpdatedAt(OffsetDateTime.now());
        p.setUpdatedBy(CurrentUser.get().id());
        if (progress == 100 && p.getActualEndDate() == null) {
            p.setActualEndDate(LocalDate.now());
        }
        projectMapper.updateById(p);
        return p;
    }

    @Transactional
    public void delete(Long id) {
        get(id);
        if (!CurrentUser.get().isAdmin()) {
            throw new BizException(HttpStatus.FORBIDDEN, "仅管理员可删除项目");
        }
        // 子项目先解绑，避免外键阻塞
        jdbc.update("UPDATE crm_project SET parent_project_id = NULL WHERE parent_project_id = ?", id);
        projectMapper.deleteById(id);
    }

    private void apply(Project p, ProjectRequest req) {
        p.setName(req.name());
        p.setPhase(req.phase());
        p.setStatus(req.status() == null ? "ACTIVE" : req.status());
        p.setManagerUserId(req.managerUserId());
        p.setBudget(req.budget());
        p.setProgress(req.progress() == null ? (p.getProgress() == null ? 0 : p.getProgress()) : req.progress());
        p.setStartDate(req.startDate());
        p.setGoLiveDate(req.goLiveDate());
        p.setActualEndDate(req.actualEndDate());
        p.setParentProjectId(req.parentProjectId());
        p.setRemark(req.remark());
    }
}
