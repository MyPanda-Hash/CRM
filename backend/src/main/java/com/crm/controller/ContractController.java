package com.crm.controller;

import com.crm.common.ApiResponse;
import com.crm.entity.Contract;
import com.crm.service.ContractService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/contracts")
public class ContractController {

    private final ContractService service;

    public ContractController(ContractService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<Contract>> list(@RequestParam(required = false) Long clientId) {
        return ApiResponse.ok(clientId == null ? service.listAll() : service.listByClient(clientId));
    }

    @GetMapping("/{id}")
    public ApiResponse<Contract> get(@PathVariable Long id) {
        return ApiResponse.ok(service.get(id));
    }

    @PostMapping
    public ApiResponse<Contract> create(@RequestBody Contract req) {
        return ApiResponse.ok(service.create(req));
    }

    @PutMapping("/{id}")
    public ApiResponse<Contract> update(@PathVariable Long id, @RequestBody Contract req) {
        return ApiResponse.ok(service.update(id, req));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ApiResponse.okEmpty();
    }
}
