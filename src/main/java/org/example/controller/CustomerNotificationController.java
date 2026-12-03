package org.example.controller;

import lombok.RequiredArgsConstructor;
import org.example.common.CurrentUser;
import org.example.dto.CustomerNotificationDto;
import org.example.service.CustomerNotificationService;
import org.example.shared.api.AuthenticatedUser;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@ConditionalOnProperty(prefix = "byteme.notifications", name = "enabled", havingValue = "true", matchIfMissing = true)
@RequestMapping(path = "/api/notifications", produces = MediaType.APPLICATION_JSON_VALUE)
@RequiredArgsConstructor
public class CustomerNotificationController {

    private final CustomerNotificationService notifications;

    @GetMapping
    public ResponseEntity<List<CustomerNotificationDto>> list(@AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(notifications.list(CurrentUser.id(user), page, size));
    }

    @PutMapping("/{id}/read")
    public ResponseEntity<Void> markRead(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        notifications.markRead(CurrentUser.id(user), id);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
