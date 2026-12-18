package com.crm.controller;

import com.crm.ai.ClientProfileService;
import com.crm.common.ApiResponse;
import com.crm.dto.ProfileSaveRequest;
import com.crm.entity.ClientProfile;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 客户画像：当前版本、历史版本、保存（每次保存 = 新版本）。 */
@RestController
@RequestMapping("/api/clients/{clientId}/profile")
public class ClientProfileController {

    private final ClientProfileService service;

    public ClientProfileController(ClientProfileService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<ClientProfile> current(@PathVariable Long clientId) {
        return ApiResponse.ok(service.current(clientId));
    }

    @GetMapping("/versions")
    public ApiResponse<List<ClientProfile>> versions(@PathVariable Long clientId) {
        return ApiResponse.ok(service.versions(clientId));
    }

    @PutMapping
    public ApiResponse<ClientProfile> save(@PathVariable Long clientId,
                                           @RequestBody ProfileSaveRequest req) {
        return ApiResponse.ok(service.save(clientId, req));
    }
}
