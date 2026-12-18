package com.crm.controller;

import com.crm.common.ApiResponse;
import com.crm.dto.ClientRequest;
import com.crm.entity.Client;
import com.crm.service.ClientService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/clients")
public class ClientController {

    private final ClientService clientService;

    public ClientController(ClientService clientService) {
        this.clientService = clientService;
    }

    @GetMapping
    public ApiResponse<List<Client>> list(@RequestParam(required = false) String keyword) {
        return ApiResponse.ok(clientService.list(keyword));
    }

    @GetMapping("/{id}")
    public ApiResponse<Client> get(@PathVariable Long id) {
        return ApiResponse.ok(clientService.get(id));
    }

    @PostMapping
    public ApiResponse<Client> create(@Valid @RequestBody ClientRequest req) {
        return ApiResponse.ok(clientService.create(req));
    }

    /** 删除客户（软删除，仅管理员） */
    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        clientService.softDelete(id);
        return ApiResponse.okEmpty();
    }

    /** 恢复已删除的客户（仅管理员） */
    @PostMapping("/{id}/restore")
    public ApiResponse<Void> restore(@PathVariable Long id) {
        clientService.restore(id);
        return ApiResponse.okEmpty();
    }

    /**
     * 永久删除客户（硬删除，仅管理员，不可恢复）。
     * confirm 必须是客户名称或编号，用于防误删。
     */
    @DeleteMapping("/{id}/hard")
    public ApiResponse<java.util.Map<String, Object>> hardDelete(@PathVariable Long id,
                                                                @RequestParam String confirm) {
        return ApiResponse.ok(clientService.hardDelete(id, confirm));
    }

    @PutMapping("/{id}")
    public ApiResponse<Client> update(@PathVariable Long id, @Valid @RequestBody ClientRequest req) {
        return ApiResponse.ok(clientService.update(id, req));
    }
}