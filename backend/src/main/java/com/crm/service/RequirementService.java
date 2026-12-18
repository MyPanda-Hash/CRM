package com.crm.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.entity.Requirement;
import com.crm.mapper.RequirementMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

@Service
public class RequirementService {

    private final RequirementMapper mapper;

    public RequirementService(RequirementMapper mapper) {
        this.mapper = mapper;
    }

    public List<Requirement> listByClient(Long clientId, String status, String keyword) {
        CurrentUser.assertCanRead(clientId);
        QueryWrapper<Requirement> qw = new QueryWrapper<Requirement>().eq("client_id", clientId);
        if (status != null && !status.isBlank()) {
            qw.eq("status", status);
        }
        if (keyword != null && !keyword.isBlank()) {
            qw.and(w -> w.like("title", keyword).or().like("detail", keyword));
        }
        return mapper.selectList(qw.orderByDesc("updated_at"));
    }

    public List<Requirement> listAll() {
        AuthUser user = CurrentUser.get();
        QueryWrapper<Requirement> qw = new QueryWrapper<>();
        Set<Long> scope = user.scopeFilter();
        if (scope != null) {
            if (scope.isEmpty()) return List.of();
            qw.in("client_id", scope);
        }
        return mapper.selectList(qw.orderByDesc("updated_at"));
    }

    public Requirement get(Long id) {
        Requirement r = mapper.selectById(id);
        if (r == null) throw new BizException(HttpStatus.NOT_FOUND, "需求不存在");
        CurrentUser.assertCanRead(r.getClientId());
        return r;
    }

    public Requirement create(Requirement req) {
        CurrentUser.assertCanRead(req.getClientId());
        AuthUser user = CurrentUser.get();
        req.setId(null);
        req.setCreatedBy(user.id());
        req.setUpdatedBy(user.id());
        req.setCreatedAt(OffsetDateTime.now());
        req.setUpdatedAt(OffsetDateTime.now());
        if (req.getStatus() == null) req.setStatus("PENDING");
        if (req.getPriority() == null) req.setPriority("MEDIUM");
        mapper.insert(req);
        return req;
    }

    public Requirement update(Long id, Requirement req) {
        Requirement cur = get(id);
        AuthUser user = CurrentUser.get();
        req.setId(id);
        req.setClientId(cur.getClientId());
        req.setCreatedBy(cur.getCreatedBy());
        req.setCreatedAt(cur.getCreatedAt());
        req.setUpdatedBy(user.id());
        req.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(req);
        return req;
    }

    public void delete(Long id) {
        Requirement r = get(id);
        CurrentUser.assertCanRead(r.getClientId());
        mapper.deleteById(id);
    }

    /** 看板用：按状态分组计数与工作量合计 */
    public List<java.util.Map<String, Object>> board(Long clientId) {
        CurrentUser.assertCanRead(clientId);
        return mapper.selectMaps(new QueryWrapper<Requirement>()
                .select("status", "count(*) as cnt", "coalesce(sum(work_days),0) as days")
                .eq("client_id", clientId)
                .groupBy("status"));
    }
}
