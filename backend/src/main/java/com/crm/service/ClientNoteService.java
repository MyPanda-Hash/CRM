package com.crm.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.crm.common.BizException;
import com.crm.dto.ClientNoteRequest;
import com.crm.entity.ClientNote;
import com.crm.mapper.ClientNoteMapper;
import com.crm.security.AuthUser;
import com.crm.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;

@Service
public class ClientNoteService {

    private static final int MAX_TITLE = 200;
    private static final int MAX_CONTENT = 100000;

    private final ClientNoteMapper mapper;

    public ClientNoteService(ClientNoteMapper mapper) {
        this.mapper = mapper;
    }

    public List<ClientNote> list(Long clientId) {
        CurrentUser.assertCanRead(clientId);
        return mapper.selectList(new QueryWrapper<ClientNote>()
                .eq("client_id", clientId)
                .orderByDesc("pinned")
                .orderByDesc("updated_at")
                .orderByDesc("id"));
    }

    public ClientNote create(Long clientId, ClientNoteRequest req) {
        CurrentUser.assertCanRead(clientId);
        if (req == null) throw new BizException("请求体为空");
        AuthUser user = CurrentUser.get();
        OffsetDateTime now = OffsetDateTime.now();

        ClientNote n = new ClientNote();
        n.setClientId(clientId);
        n.setTitle(title(req.title()));
        n.setContent(content(req.content()));
        n.setPinned(Boolean.TRUE.equals(req.pinned()));
        n.setCreatedBy(user.id());
        n.setUpdatedBy(user.id());
        n.setCreatedAt(now);
        n.setUpdatedAt(now);
        mapper.insert(n);
        return n;
    }

    public ClientNote update(Long clientId, Long noteId, ClientNoteRequest req) {
        CurrentUser.assertCanRead(clientId);
        ClientNote n = requireNote(clientId, noteId);
        if (req == null) throw new BizException("请求体为空");

        n.setTitle(title(req.title()));
        n.setContent(content(req.content()));
        n.setPinned(Boolean.TRUE.equals(req.pinned()));
        n.setUpdatedBy(CurrentUser.get().id());
        n.setUpdatedAt(OffsetDateTime.now());
        mapper.updateById(n);
        return n;
    }

    public void delete(Long clientId, Long noteId) {
        CurrentUser.assertCanRead(clientId);
        requireNote(clientId, noteId);
        mapper.deleteById(noteId);
    }

    private ClientNote requireNote(Long clientId, Long noteId) {
        ClientNote n = mapper.selectById(noteId);
        if (n == null || !clientId.equals(n.getClientId())) {
            throw new BizException(HttpStatus.NOT_FOUND, "备忘录不存在");
        }
        return n;
    }

    private static String title(String raw) {
        String t = raw == null ? "" : raw.strip();
        if (t.length() > MAX_TITLE) {
            throw new BizException(HttpStatus.BAD_REQUEST, "备忘录标题不能超过 " + MAX_TITLE + " 字");
        }
        return t;
    }

    private static String content(String raw) {
        String t = raw == null ? "" : raw;
        if (t.length() > MAX_CONTENT) {
            throw new BizException(HttpStatus.BAD_REQUEST, "备忘录正文不能超过 " + MAX_CONTENT + " 字");
        }
        return t;
    }
}
