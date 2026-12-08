package ak.dev.khi_backend.khi_app.service.about;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled publishing of the About page (spec §16.8): every half minute the
 * pages whose time has come go live, each in its own transaction (the call
 * goes through the {@link AboutService} proxy).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RichPageScheduler {

    private final AboutService aboutService;

    @Scheduled(initialDelay = 20_000, fixedDelay = 30_000)
    public void publishDue() {
        for (Long id : aboutService.dueScheduleIds()) {
            try {
                if (aboutService.publishScheduled(id)) log.info("Scheduled About publish done for {}", id);
            } catch (RuntimeException e) {
                log.warn("Scheduled About publish failed for {}", id, e);
            }
        }
    }
}
