package org.hvtra.notificationservice.controller;

import lombok.RequiredArgsConstructor;
import org.hvtra.commonservice.common_core.utils.SecurityUtils;
import org.hvtra.notificationservice.service.NotificationSseService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/notifications")
public class NotificationSseController {

    private final NotificationSseService notificationSseService;

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> stream() {
        String userId = SecurityUtils.currentUserId();
        if (userId == null || userId.isBlank()) {
            // Không biết gửi cho ai: trả 401 để client đăng nhập lại thay vì lỗi 500 khi đăng ký.
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(notificationSseService.connect(userId));
    }
}
