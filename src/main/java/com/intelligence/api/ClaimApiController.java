package com.intelligence.api;

import com.intelligence.api.ApiDtos.PageResponse;
import com.intelligence.api.ClaimApiService.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/claims")
public class ClaimApiController {
    private final ClaimApiService service;

    public ClaimApiController(ClaimApiService service) {
        this.service = service;
    }

    @GetMapping
    public PageResponse<ClaimSummary> listClaims(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String credibilityGrade,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Integer offset
    ) {
        return service.listClaims(status, credibilityGrade, q, limit, offset);
    }

    @GetMapping("/{id}")
    public ClaimDetail getClaim(@PathVariable Long id) {
        return service.getClaimDetail(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Claim not found: " + id));
    }

    @PatchMapping("/{id}")
    public ClaimDetail updateClaim(@PathVariable Long id, @RequestBody UpdateClaimRequest request) {
        return service.updateClaim(id, request);
    }
}
