package com.crm.controller;

import com.crm.common.ApiResponse;
import com.crm.dto.ClientNoteRequest;
import com.crm.entity.ClientNote;
import com.crm.service.ClientNoteService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/clients/{clientId}/notes")
public class ClientNoteController {

    private final ClientNoteService service;

    public ClientNoteController(ClientNoteService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<ClientNote>> list(@PathVariable Long clientId) {
        return ApiResponse.ok(service.list(clientId));
    }

    @PostMapping
    public ApiResponse<ClientNote> create(@PathVariable Long clientId,
                                          @RequestBody ClientNoteRequest req) {
        return ApiResponse.ok(service.create(clientId, req));
    }

    @PutMapping("/{noteId}")
    public ApiResponse<ClientNote> update(@PathVariable Long clientId,
                                          @PathVariable Long noteId,
                                          @RequestBody ClientNoteRequest req) {
        return ApiResponse.ok(service.update(clientId, noteId, req));
    }

    @DeleteMapping("/{noteId}")
    public ApiResponse<Void> delete(@PathVariable Long clientId,
                                    @PathVariable Long noteId) {
        service.delete(clientId, noteId);
        return ApiResponse.okEmpty();
    }
}
