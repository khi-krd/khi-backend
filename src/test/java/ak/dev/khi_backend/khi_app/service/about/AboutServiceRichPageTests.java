package ak.dev.khi_backend.khi_app.service.about;

import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.AboutContentRequest;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.AboutRequest;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.AboutResponse;
import ak.dev.khi_backend.khi_app.model.about.About;
import ak.dev.khi_backend.khi_app.model.about.AboutContent;
import ak.dev.khi_backend.khi_app.repository.about.AboutPageVersionRepository;
import ak.dev.khi_backend.khi_app.repository.about.AboutRepository;
import ak.dev.khi_backend.khi_app.service.S3Service;
import ak.dev.khi_backend.khi_app.service.media.TiptapHtmlProcessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AboutServiceRichPageTests {

    @Mock private AboutRepository aboutRepository;
    @Mock private AboutPageVersionRepository versionRepository;
    @Mock private TiptapHtmlProcessor tiptapHtmlProcessor;
    @Mock private S3Service s3Service;

    private AboutService service;
    private About stored;

    @BeforeEach
    void setUp() {
        service = new AboutService(aboutRepository, versionRepository, tiptapHtmlProcessor,
                new RichPageSanitizer(), s3Service, () -> Optional.of("tester"),
                new WebsiteRevalidator("", ""), new RichEditLocks());
        when(tiptapHtmlProcessor.process(any(), anyString())).thenAnswer(inv -> inv.getArgument(0));
        stored = About.builder()
                .id(5L)
                .slugCkb("derbare")
                .ckbContent(AboutContent.builder().title("t").body("<p>old ckb</p>").richBody("<p>rich ckb</p>").build())
                .kmrContent(AboutContent.builder().title("t").body("old kmr").richBody("<p>rich kmr</p>").build())
                .richPublished(true)
                .build();
        when(aboutRepository.findById(5L)).thenReturn(Optional.of(stored));
        when(aboutRepository.findBySlugCkb(anyString())).thenReturn(Optional.empty());
        when(aboutRepository.findBySlugKmr(anyString())).thenReturn(Optional.empty());
        when(aboutRepository.save(any(About.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private static AboutRequest legacyCardSave() {
        // What every pre-existing dashboard card sends: no rich fields at all.
        return AboutRequest.builder()
                .slugCkb("derbare")
                .ckbContent(AboutContentRequest.builder().title("t").body("<p>old ckb</p>").build())
                .kmrContent(AboutContentRequest.builder().title("t").body("old kmr").build())
                .build();
    }

    @Test
    void olderClientsCannotWipeOrUnpublishTheRichPage() {
        AboutResponse res = service.update(5L, legacyCardSave());

        assertThat(res.getCkbContent().getRichBody()).isEqualTo("<p>rich ckb</p>");
        assertThat(res.getKmrContent().getRichBody()).isEqualTo("<p>rich kmr</p>");
        assertThat(res.isRichPublished()).isTrue();
        // Old fields are saved exactly as sent.
        assertThat(res.getCkbContent().getBody()).isEqualTo("<p>old ckb</p>");
        assertThat(res.getKmrContent().getBody()).isEqualTo("old kmr");
    }

    @Test
    void richBodyIsSanitizedOnSave() {
        AboutRequest req = legacyCardSave();
        req.getCkbContent().setRichBody("<p onclick=\"x()\">Hi</p><script>alert(1)</script>");
        req.setRichPublished(false);

        AboutResponse res = service.update(5L, req);

        assertThat(res.getCkbContent().getRichBody()).isEqualTo("<p>Hi</p>");
        assertThat(res.getKmrContent().getRichBody()).isEqualTo("<p>rich kmr</p>");
        assertThat(res.isRichPublished()).isFalse();
    }

    @Test
    void blankRichBodyClearsIt() {
        AboutRequest req = legacyCardSave();
        req.getKmrContent().setRichBody("");

        AboutResponse res = service.update(5L, req);

        assertThat(res.getKmrContent().getRichBody()).isNull();
        assertThat(res.getCkbContent().getRichBody()).isEqualTo("<p>rich ckb</p>");
    }

    @Test
    void createDefaultsToUnpublished() {
        AboutRequest req = legacyCardSave();
        req.getCkbContent().setRichBody("<p>new</p>");

        AboutResponse res = service.create(req);

        assertThat(res.isRichPublished()).isFalse();
        assertThat(res.getCkbContent().getRichBody()).isEqualTo("<p>new</p>");
    }
}
