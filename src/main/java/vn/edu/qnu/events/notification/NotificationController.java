package vn.edu.qnu.events.notification;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.edu.qnu.events.common.CurrentUserProvider;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/me/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public NotificationPageResponse listMyNotifications(
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        UUID userId = CurrentUserProvider.require().userId();
        return notificationService.listForUser(userId, unreadOnly, page, size);
    }

    @PatchMapping("/{id}/read")
    public NotificationResponse markAsRead(@PathVariable UUID id) {
        UUID userId = CurrentUserProvider.require().userId();
        return notificationService.markRead(userId, id);
    }

    @PatchMapping("/read-all")
    public ReadAllResponse markAllAsRead() {
        UUID userId = CurrentUserProvider.require().userId();
        return new ReadAllResponse(notificationService.markAllRead(userId));
    }

    public record ReadAllResponse(int updatedCount) {
    }
}
