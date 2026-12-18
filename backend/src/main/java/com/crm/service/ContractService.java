package com.crm.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.entity.Contract;
import com.crm.mapper.ContractMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

@Service
public class ContractService {

    private final ContractMapper mapper;

    public ContractService(ContractMapper mapper) {
        this.mapper = mapper;
    }

    public List<Contract> listByClient(Long clientId) {
        CurrentUser.assertCanRead(clientId);
        return mapper.selectList(new QueryWrapper<Contract>()
                .eq("client_id", clientId).orderByDesc("signed_date"));
    }

    public List<Contract> listAll() {
        AuthUser user = CurrentUser.get();
        QueryWrapper<Contract> qw = new QueryWrapper<>();
        Set<Long> scope = user.scopeFilter();
        if (scope != null) {
            if (scope.isEmpty()) return List.of();
            qw.in("client_id", scope);
        }
        return mapper.selectList(qw.orderByDesc("signed_date"));
    }

    public Contract get(Long id) {
        Contract c = mapper.selectById(id);
        if (c == null) throw new BizException(HttpStatus.NOT_FOUND, "合同不存在");
        CurrentUser.assertCanRead(c.getClientId());
        return c;
    }

    public Contract create(Contract req) {
        CurrentUser.assertCanRead(req.getClientId());
        AuthUser user = CurrentUser.get();
        req.setId(null);
        req.setCreatedBy(user.id());
        req.setUpdatedBy(user.id());
        req.setCreatedAt(OffsetDateTime.now());
        req.setUpdatedAt(OffsetDateTime.now());
        if (req.getStatus() == null) req.setStatus("DRAFT");
        mapper.insert(req);
        return req;
    }

    public Contract update(Long id, Contract req) {
        Contract cur = get(id);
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
        get(id);
        mapper.deleteById(id);
    }
}
