package ak.dev.khi_backend.khi_app.service.about;

import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.AboutResponse;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.RichDraftActionRequest;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.RichDraftResponse;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.RichDraftSaveRequest;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.RichPreviewCreated;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.RichPreviewPayload;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.RichPreviewRequest;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.RichScheduleRequest;
import ak.dev.khi_backend.khi_app.exceptions.AppException;
import ak.dev.khi_backend.khi_app.model.about.About;
import ak.dev.khi_backend.khi_app.model.about.AboutContent;
import ak.dev.khi_backend.khi_app.model.about.AboutPageVersion;
import ak.dev.khi_backend.khi_app.model.about.AboutPageVersion.Kind;
import ak.dev.khi_backend.khi_app.repository.about.AboutPageVersionRepository;
import ak.dev.khi_backend.khi_app.repository.about.AboutRepository;
import ak.dev.khi_backend.khi_app.service.S3Service;
import ak.dev.khi_backend.khi_app.service.media.TiptapHtmlProcessor;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Scheduled publishing, secret preview links, editing lock and private notes
 * (spec §16.8): the public page only changes when a schedule fires or an admin
 * publishes, and nothing private ever reaches a visitor.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AboutServicePublishingTests {

    private static final String LIVE = "<p>live</p>";

    @Mock private AboutRepository aboutRepository;
    @Mock private AboutPageVersionRepository versionRepository;
    @Mock private TiptapHtmlProcessor tiptapHtmlProcessor;
    @Mock private S3Service s3Service;

    private AboutService service;
    private RichEditLocks locks;
    private About stored;
    private final List<AboutPageVersion> versions = new ArrayList<>();
    private String user = "ana";

    @BeforeEach
    void setUp() {
        locks = new RichEditLocks();
        service = new AboutService(aboutRepository, versionRepository, tiptapHtmlProcessor,
                new RichPageSanitizer(), s3Service, () -> Optional.of(user),
                new WebsiteRevalidator("", ""), locks);
        when(tiptapHtmlProcessor.process(any(), anyString())).thenAnswer(inv -> inv.getArgument(0));
        stored = About.builder()
                .id(5L)
                .slugCkb("derbare")
                .ckbContent(AboutContent.builder().title("t").body("old").richBody(LIVE).build())
                .kmrContent(AboutContent.builder().title("t").body("old").richBody(LIVE).build())
                .richPublished(true)
                .build();
        when(aboutRepository.existsById(5L)).thenReturn(true);
        when(aboutRepository.findById(5L)).thenReturn(Optional.of(stored));
        when(aboutRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(stored));
        when(aboutRepository.findBySlugCkb(anyString())).thenReturn(Optional.empty());
        when(aboutRepository.findBySlugKmr(anyString())).thenReturn(Optional.empty());
        when(aboutRepository.save(any(About.class))).thenAnswer(inv -> inv.getArgument(0));
        when(aboutRepository.findByRichPreviewHash(anyString())).thenAnswer(inv ->
                inv.getArgument(0).equals(stored.getRichPreviewHash()) ? Optional.of(stored) : Optional.empty());
        when(versionRepository.save(any(AboutPageVersion.class))).thenAnswer(inv -> {
            AboutPageVersion v = inv.getArgument(0);
            v.setId((long) versions.size() + 1);
            if (v.getCreatedAt() == null) v.setCreatedAt(LocalDateTime.now());
            versions.add(v);
            return v;
        });
        when(versionRepository.findFirstByAboutIdOrderByIdDesc(5L)).thenAnswer(inv ->
                versions.isEmpty() ? Optional.empty() : Optional.of(versions.get(versions.size() - 1)));
    }

    private RichDraftResponse save(String ckb, long base) {
        return service.saveRichDraft(5L, RichDraftSaveRequest.builder()
                .richBodyCkb(ckb).richBodyKmr(null).baseRevision(base).build());
    }

    private static String in(long minutes) {
        return Instant.now().plus(minutes, ChronoUnit.MINUTES).toString();
    }

    private static void assertBadRequest(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    // ── scheduled publishing ────────────────────────────────────────────────

    @Test
    void schedulingStoresTheMomentInUtcAndTouchesNothingPublic() {
        save("<p>new</p>", 0);
        String at = in(120);

        RichDraftResponse r = service.scheduleRichPublish(5L, RichScheduleRequest.builder().at(at).build());

        assertThat(r.getScheduledAt()).isEqualTo(Instant.parse(at).truncatedTo(ChronoUnit.NANOS).toString());
        assertThat(r.getScheduledBy()).isEqualTo("ana");
        assertThat(stored.getRichScheduledAt()).isEqualTo(LocalDateTime.ofInstant(Instant.parse(at), ZoneOffset.UTC));
        assertThat(stored.getCkbContent().getRichBody()).isEqualTo(LIVE);
    }

    @Test
    void aScheduleMustBeInTheFutureWithinAYearAndHaveSomethingToPublish() {
        save("<p>new</p>", 0);
        assertBadRequest(() -> service.scheduleRichPublish(5L, RichScheduleRequest.builder().at(in(-10)).build()));
        assertBadRequest(() -> service.scheduleRichPublish(5L, RichScheduleRequest.builder().at("not a date").build()));
        assertBadRequest(() -> service.scheduleRichPublish(5L,
                RichScheduleRequest.builder().at(Instant.now().plus(400, ChronoUnit.DAYS).toString()).build()));
        assertThat(stored.getRichScheduledAt()).isNull();

        // An emptied draft has nothing to schedule.
        service.saveRichDraft(5L, RichDraftSaveRequest.builder().richBodyCkb("").richBodyKmr("").baseRevision(1L).build());
        assertBadRequest(() -> service.scheduleRichPublish(5L, RichScheduleRequest.builder().at(in(60)).build()));
    }

    @Test
    void anEmptyTimeCancelsTheSchedule() {
        save("<p>new</p>", 0);
        service.scheduleRichPublish(5L, RichScheduleRequest.builder().at(in(60)).build());
        RichDraftResponse r = service.scheduleRichPublish(5L, RichScheduleRequest.builder().at(null).build());
        assertThat(r.getScheduledAt()).isNull();
        assertThat(stored.getRichScheduledAt()).isNull();
    }

    @Test
    void aScheduleThatIsNotDueYetPublishesNothing() {
        save("<p>new</p>", 0);
        service.scheduleRichPublish(5L, RichScheduleRequest.builder().at(in(60)).build());

        assertThat(service.publishScheduled(5L)).isFalse();
        assertThat(stored.getCkbContent().getRichBody()).isEqualTo(LIVE);
        assertThat(stored.getRichScheduledAt()).isNotNull();
    }

    @Test
    void whenTheTimeComesTheDraftAsItIsThenGoesLiveAndTheScheduleIsDone() {
        save("<p>first</p>", 0);
        service.scheduleRichPublish(5L, RichScheduleRequest.builder().at(in(60)).build());
        // Edited after scheduling: what is stored at that moment is what goes live.
        save("<p>edited later</p>", 1);
        stored.setRichScheduledAt(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1));

        assertThat(service.dueScheduleIds()).isEmpty(); // repository is a mock; the scheduler asks it
        assertThat(service.publishScheduled(5L)).isTrue();

        assertThat(stored.getCkbContent().getRichBody()).isEqualTo("<p>edited later</p>");
        assertThat(stored.isRichPublished()).isTrue();
        assertThat(stored.getRichScheduledAt()).isNull();
        assertThat(stored.getRichPublishedBy()).isEqualTo("ana (scheduled)");
        AboutPageVersion newest = versions.get(versions.size() - 1);
        assertThat(newest.getKind()).isEqualTo(Kind.PUBLISH);
        assertThat(newest.getCreatedBy()).isEqualTo("ana (scheduled)");
        assertThat(service.publishScheduled(5L)).isFalse(); // runs once
    }

    @Test
    void publishingByHandUsesUpTheSchedule() {
        save("<p>new</p>", 0);
        service.scheduleRichPublish(5L, RichScheduleRequest.builder().at(in(60)).build());

        service.publishRichDraft(5L, RichDraftActionRequest.builder().baseRevision(1L).build());

        assertThat(stored.getRichScheduledAt()).isNull();
        assertThat(stored.getCkbContent().getRichBody()).isEqualTo("<p>new</p>");
    }

    // ── secret preview link ─────────────────────────────────────────────────

    @Test
    void thePreviewTokenIsShownOnceAndOnlyItsHashIsStored() {
        save("<p>draft</p>", 0);
        RichPreviewCreated c = service.createRichPreview(5L, RichPreviewRequest.builder().hours(6).build());

        assertThat(c.getToken()).hasSizeGreaterThanOrEqualTo(40);
        assertThat(stored.getRichPreviewHash()).hasSize(64).isNotEqualTo(c.getToken());
        assertThat(stored.getRichPreviewHash()).doesNotContain(c.getToken());
        assertThat(Instant.parse(c.getExpiresAt())).isAfter(Instant.now().plus(5, ChronoUnit.HOURS));

        RichPreviewPayload p = service.getRichPreview(c.getToken());
        assertThat(p.getRichBodyCkb()).isEqualTo("<p>draft</p>");
        // The public page is unchanged by creating a link.
        assertThat(stored.getCkbContent().getRichBody()).isEqualTo(LIVE);
    }

    @Test
    void anUnknownOrExpiredOrCancelledTokenShowsNothing() {
        save("<p>draft</p>", 0);
        RichPreviewCreated c = service.createRichPreview(5L, RichPreviewRequest.builder().hours(1).build());

        assertThatThrownBy(() -> service.getRichPreview("x".repeat(43))).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> service.getRichPreview("short")).isInstanceOf(EntityNotFoundException.class);

        stored.setRichPreviewExpiresAt(LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1));
        assertThatThrownBy(() -> service.getRichPreview(c.getToken())).isInstanceOf(EntityNotFoundException.class);

        RichPreviewCreated fresh = service.createRichPreview(5L, RichPreviewRequest.builder().hours(1).build());
        assertThat(service.getRichPreview(fresh.getToken())).isNotNull();
        RichDraftResponse after = service.cancelRichPreview(5L);
        assertThat(after.isPreviewActive()).isFalse();
        assertThatThrownBy(() -> service.getRichPreview(fresh.getToken())).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void aNewLinkReplacesTheOldOneAndTheLifetimeIsRangeChecked() {
        save("<p>draft</p>", 0);
        RichPreviewCreated a = service.createRichPreview(5L, RichPreviewRequest.builder().hours(2).build());
        RichPreviewCreated b = service.createRichPreview(5L, RichPreviewRequest.builder().hours(2).build());
        assertThat(b.getToken()).isNotEqualTo(a.getToken());
        assertThatThrownBy(() -> service.getRichPreview(a.getToken())).isInstanceOf(EntityNotFoundException.class);
        assertBadRequest(() -> service.createRichPreview(5L, RichPreviewRequest.builder().hours(0).build()));
        assertBadRequest(() -> service.createRichPreview(5L, RichPreviewRequest.builder().hours(169).build()));
    }

    @Test
    void theDraftResponseTellsTheDesignerAboutTheLinkAndTheSchedule() {
        save("<p>draft</p>", 0);
        service.createRichPreview(5L, RichPreviewRequest.builder().hours(3).build());
        RichDraftResponse r = service.getRichDraft(5L);
        assertThat(r.isPreviewActive()).isTrue();
        assertThat(r.getPreviewBy()).isEqualTo("ana");
        assertThat(r.getPreviewExpiresAt()).isNotNull();
    }

    // ── editing lock ────────────────────────────────────────────────────────

    @Test
    void anotherWindowsSaveIsRefusedWhileSomeoneElseHoldsTheLock() {
        locks.acquire(5L, "win-a", "ana", false);

        assertThatThrownBy(() -> service.saveRichDraft(5L, RichDraftSaveRequest.builder()
                .richBodyCkb("<p>x</p>").baseRevision(0L).lockSession("win-b").build()))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(stored.getRichDraftRevision()).isZero();

        service.saveRichDraft(5L, RichDraftSaveRequest.builder()
                .richBodyCkb("<p>mine</p>").baseRevision(0L).lockSession("win-a").build());
        assertThat(stored.getRichDraftCkb()).isEqualTo("<p>mine</p>");
    }

    @Test
    void publishAndDiscardAreAlsoGuardedByTheLock() {
        save("<p>draft</p>", 0);
        locks.acquire(5L, "win-a", "ana", false);
        RichDraftActionRequest other = RichDraftActionRequest.builder().baseRevision(1L).lockSession("win-b").build();

        assertThatThrownBy(() -> service.publishRichDraft(5L, other)).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> service.discardRichDraft(5L, other)).isInstanceOf(AppException.class);
        assertThat(stored.getCkbContent().getRichBody()).isEqualTo(LIVE);
    }

    @Test
    void aWindowThatNeverAskedForTheLockStillWorksLikeBefore() {
        locks.acquire(5L, "win-a", "ana", false);
        RichDraftResponse r = save("<p>legacy client</p>", 0);
        assertThat(r.getRichBodyCkb()).isEqualTo("<p>legacy client</p>");
    }

    @Test
    void takingOverMovesTheLockAndBlocksTheOldWindow() {
        locks.acquire(5L, "win-a", "ana", false);
        user = "bo";
        var taken = service.acquireRichLock(5L,
                ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.RichLockRequest.builder().session("win-b").takeover(true).build());
        assertThat(taken.isMine()).isTrue();
        assertThat(taken.getHolder()).isEqualTo("bo");

        assertThatThrownBy(() -> service.saveRichDraft(5L, RichDraftSaveRequest.builder()
                .richBodyCkb("<p>late</p>").baseRevision(0L).lockSession("win-a").build()))
                .isInstanceOf(AppException.class);
    }

    // ── private notes ───────────────────────────────────────────────────────

    @Test
    void aNoteSurvivesInTheDraftAndPublishedCopyButNeverReachesVisitors() {
        String withNote = "<section class=\"rc-sec\" data-kind=\"text\" data-width=\"reading\" data-pad-top=\"m\""
                + " data-pad-bot=\"m\" data-bg=\"none\" data-note=\"Ask Ana before changing\""
                + " style=\"--pt: 3rem; --pb: 3rem;\"><div class=\"rc-sec-body\">"
                + "<p data-note=\"check the date\">Hello</p></div></section>";
        RichDraftResponse draft = save(withNote, 0);
        assertThat(draft.getRichBodyCkb()).contains("data-note=\"Ask Ana before changing\"")
                .contains("<p data-note=\"check the date\">Hello</p>");

        service.publishRichDraft(5L, RichDraftActionRequest.builder().baseRevision(1L).build());
        // Stored (so discard / restore keep it) …
        assertThat(stored.getCkbContent().getRichBody()).contains("data-note=");
        // … but the public payload and a preview link never carry it.
        AboutResponse pub = service.getByIdentifier("5");
        assertThat(pub.getCkbContent().getRichBody()).doesNotContain("data-note").contains("Hello");
        RichPreviewCreated c = service.createRichPreview(5L, RichPreviewRequest.builder().hours(1).build());
        assertThat(service.getRichPreview(c.getToken()).getRichBodyCkb()).doesNotContain("data-note").contains("Hello");
    }

    @Test
    void notesAreCleanedAndCappedAndOnlyKeptOnBlocks() {
        String long600 = "x".repeat(600);
        String out = new RichPageSanitizer().sanitize(
                "<p data-note=\"  two   lines\nhere \u0007 \">a</p>"
                        + "<p data-note=\"" + long600 + "\">b</p>"
                        + "<strong data-note=\"inline\">c</strong>");
        assertThat(out).contains("<p data-note=\"two lines here\">a</p>")
                .contains("data-note=\"" + "x".repeat(500) + "\"")
                .doesNotContain("x".repeat(501))
                .contains("<strong>c</strong>");
        assertThat(new RichPageSanitizer().sanitize(out)).isEqualTo(out);
    }
}
