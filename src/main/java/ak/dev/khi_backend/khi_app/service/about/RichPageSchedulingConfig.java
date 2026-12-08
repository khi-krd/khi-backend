package ak.dev.khi_backend.khi_app.service.about;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on {@code @Scheduled} — only the About page's scheduled publishing uses it today. */
@Configuration
@EnableScheduling
class RichPageSchedulingConfig {}
