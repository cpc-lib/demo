package com.millionlike.controller;

import com.millionlike.service.SessionRevocationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * 管理员接口：后端可控踢人。
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

    private final SessionRevocationService revocationService;

    public AdminController(SessionRevocationService revocationService) {
        this.revocationService = revocationService;
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/users/{userId}/revoke")
    public ResponseEntity<Void> revoke(@PathVariable String userId) {
        revocationService.revokeAllBefore(userId, Instant.now());
        return ResponseEntity.noContent().build();
    }
}
