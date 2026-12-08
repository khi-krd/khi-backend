package ak.dev.khi_backend.khi_app.service.about;

import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.AboutContentRequest;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.AboutRequest;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.RichDraftActionRequest;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.RichDraftResponse;
import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.RichDraftSaveRequest;
import ak.dev.khi_backend.khi_app.exceptions.AppException;
import ak.dev.khi_backend.khi_app.model.about.About;
import ak.dev.khi_backend.khi_app.model.about.AboutContent;
import ak.dev.khi_backend.khi_app.model.about.AboutPageVersion;
import ak.dev.khi_backend.khi_app.model.about.AboutPageVersion.Kind;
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
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/** Draft / publish / discard / restore: visitors only ever see what was published. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AboutServiceRichDraftTests {

    private static final String PUBLISHED_CKB = "<p>live ckb</p>";
    private static final String PUBLISHED_KMR = "<p>live kmr</p>";

    @Mock private AboutRepository aboutRepository;
    @Mock private AboutPageVersionRepository versionRepository;
    @Mock private TiptapHtmlProcessor tiptapHtmlProcessor;
    @Mock private S3Service s3Service;

    private AboutService service;
    private About stored;
    /** In-memory version table, oldest first. */
    private final List<AboutPageVersion> versions = new ArrayList<>();
    private String user = "admin-a";

    @BeforeEach
    void setUp() {
        service = new AboutService(aboutRepository, versionRepository, tiptapHtmlProcessor,
                new RichPageSanitizer(), s3Service, () -> Optional.of(user),
                new WebsiteRevalidator("", ""), new RichEditLocks());
        when(tiptapHtmlProcessor.process(any(), anyString())).thenAnswer(inv -> inv.getArgument(0));
        stored = About.builder()
                .id(5L)
                .slugCkb("derbare")
                .ckbContent(AboutContent.builder().title("t").body("<p>old ckb</p>").richBody(PUBLISHED_CKB).build())
                .kmrContent(AboutContent.builder().title("t").body("old kmr").richBody(PUBLISHED_KMR).build())
                .richPublished(true)
                .build();
        when(aboutRepository.findById(5L)).thenReturn(Optional.of(stored));
        when(aboutRepository.findByIdForUpdate(5L)).thenReturn(Optional.of(stored));
        when(aboutRepository.findBySlugCkb(anyString())).thenReturn(Optional.empty());
        when(aboutRepository.findBySlugKmr(anyString())).thenReturn(Optional.empty());
        when(aboutRepository.save(any(About.class))).thenAnswer(inv -> inv.getArgument(0));

        when(versionRepository.save(any(AboutPageVersion.class))).thenAnswer(inv -> {
            AboutPageVersion v = inv.getArgument(0);
            v.setId((long) versions.size() + 1);
            if (v.getCreatedAt() == null) v.setCreatedAt(LocalDateTime.now());
            versions.add(v);
            return v;
        });
        when(versionRepository.findFirstByAboutIdOrderByIdDesc(5L)).thenAnswer(inv ->
                versions.isEmpty() ? Optional.empty() : Optional.of(versions.get(versions.size() - 1)));
        when(versionRepository.findByIdAndAboutId(anyLong(), eq(5L))).thenAnswer(inv -> {
            Long id = inv.getArgument(0);
            return versions.stream().filter(v -> v.getId().equals(id)).findFirst();
        });
    }

    private RichDraftResponse autosave(String ckb, String kmr, long base) {
        return service.saveRichDraft(5L, RichDraftSaveRequest.builder()
                .richBodyCkb(ckb).richBodyKmr(kmr).baseRevision(base).build());
    }

    private RichDraftResponse saveDraft(String ckb, String kmr, long base) {
        return service.saveRichDraft(5L, RichDraftSaveRequest.builder()
                .richBodyCkb(ckb).richBodyKmr(kmr).baseRevision(base).checkpoint(true).build());
    }

    private static RichDraftActionRequest at(long revision) {
        return RichDraftActionRequest.builder().baseRevision(revision).build();
    }

    private void assertPublicPageUntouched() {
        assertThat(stored.getCkbContent().getRichBody()).isEqualTo(PUBLISHED_CKB);
        assertThat(stored.getKmrContent().getRichBody()).isEqualTo(PUBLISHED_KMR);
        assertThat(stored.isRichPublished()).isTrue();
    }

    @Test
    void beforeTheFirstWriteTheDraftIsThePublishedPage() {
        RichDraftResponse draft = service.getRichDraft(5L);

        assertThat(draft.getRichBodyCkb()).isEqualTo(PUBLISHED_CKB);
        assertThat(draft.getRichBodyKmr()).isEqualTo(PUBLISHED_KMR);
        assertThat(draft.getRevision()).isZero();
        assertThat(draft.isUnpublishedChanges()).isFalse();
    }

    @Test
    void autosaveChangesOnlyTheDraft() {
        RichDraftResponse draft = autosave("<p>draft ckb</p>", null, 0);

        assertThat(draft.getRichBodyCkb()).isEqualTo("<p>draft ckb</p>");
        assertThat(draft.getRichBodyKmr()).isEqualTo(PUBLISHED_KMR);
        assertThat(draft.getRevision()).isEqualTo(1);
        assertThat(draft.isUnpublishedChanges()).isTrue();
        assertThat(draft.getUpdatedBy()).isEqualTo("admin-a");
        assertPublicPageUntouched();
    }

    @Test
    void autosaveLeavesAVersionAtMostEveryTenMinutes() {
        assertThat(autosave("<p>a</p>", null, 0).getVersionId()).isNotNull();
        assertThat(autosave("<p>ab</p>", null, 1).getVersionId()).isNull();

        versions.get(0).setCreatedAt(LocalDateTime.now().minusMinutes(11));
        RichDraftResponse third = autosave("<p>abc</p>", null, 2);

        assertThat(third.getVersionId()).isNotNull();
        assertThat(versions).extracting(AboutPageVersion::getKind).containsExactly(Kind.AUTOSAVE, Kind.AUTOSAVE);
        assertThat(versions.get(1).getRichBodyCkb()).isEqualTo("<p>abc</p>");
    }

    @Test
    void anotherAdminsAutosaveStartsANewVersion() {
        autosave("<p>a</p>", null, 0);
        user = "admin-b";

        assertThat(autosave("<p>b</p>", null, 1).getVersionId()).isNotNull();
        assertThat(versions.get(1).getCreatedBy()).isEqualTo("admin-b");
    }

    @Test
    void saveDraftAlwaysKeepsAVersionButNeverADuplicate() {
        RichDraftResponse first = saveDraft("<p>x</p>", "<p>y</p>", 0);
        RichDraftResponse again = saveDraft("<p>x</p>", "<p>y</p>", first.getRevision());

        assertThat(first.getVersionId()).isNotNull();
        assertThat(again.getVersionId()).isNull();
        assertThat(again.getRevision()).isEqualTo(first.getRevision());
        assertThat(versions).extracting(AboutPageVersion::getKind).containsExactly(Kind.SAVE);
        assertThat(versions.get(0).getCreatedBy()).isEqualTo("admin-a");
        assertThat(versions.get(0).getCreatedAt()).isNotNull();
    }

    @Test
    void aStaleRevisionIsRefusedAndChangesNothing() {
        autosave("<p>mine</p>", null, 0);

        assertThatThrownBy(() -> autosave("<p>theirs</p>", null, 0))
                .isInstanceOfSatisfying(AppException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessageKey()).isEqualTo("about.draft.stale");
                    assertThat(e.getDetails()).containsEntry("updatedBy", "admin-a");
                });
        assertThat(service.getRichDraft(5L).getRichBodyCkb()).isEqualTo("<p>mine</p>");
    }

    @Test
    void keepingMineAfterAConflictKeepsTheNewerDraftAsAVersion() {
        autosave("<p>theirs</p>", null, 0);                   // AUTOSAVE (first version)
        autosave("<p>theirs, later</p>", null, 1);            // draft only
        user = "admin-b";

        RichDraftResponse mine = service.saveRichDraft(5L, RichDraftSaveRequest.builder()
                .richBodyCkb("<p>mine</p>").baseRevision(2L).checkpoint(true).overwrite(true).build());

        assertThat(mine.getRichBodyCkb()).isEqualTo("<p>mine</p>");
        assertThat(versions).extracting(AboutPageVersion::getKind)
                .containsExactly(Kind.AUTOSAVE, Kind.DISCARD, Kind.SAVE);
        assertThat(versions.get(1).getRichBodyCkb()).isEqualTo("<p>theirs, later</p>");
    }

    @Test
    void theDraftIsSanitized() {
        RichDraftResponse draft = autosave("<p onclick=\"x()\">Hi</p><script>alert(1)</script>", null, 0);

        assertThat(draft.getRichBodyCkb()).isEqualTo("<p>Hi</p>");
    }

    @Test
    void anEmptiedLanguageStaysEmptyInsteadOfFallingBackToThePublishedOne() {
        RichDraftResponse draft = autosave(null, "", 0);

        assertThat(draft.getRichBodyKmr()).isEmpty();
        assertThat(service.getRichDraft(5L).getRichBodyKmr()).isEmpty();
        assertPublicPageUntouched();
    }

    @Test
    void publishCopiesTheDraftAndKeepsAVersion() {
        RichDraftResponse draft = saveDraft("<p>new ckb</p>", null, 0);

        RichDraftResponse published = service.publishRichDraft(5L, at(draft.getRevision()));

        assertThat(stored.getCkbContent().getRichBody()).isEqualTo("<p>new ckb</p>");
        assertThat(stored.getKmrContent().getRichBody()).isEqualTo(PUBLISHED_KMR);
        assertThat(published.isRichPublished()).isTrue();
        assertThat(published.isUnpublishedChanges()).isFalse();
        assertThat(published.getPublishedBy()).isEqualTo("admin-a");
        AboutPageVersion v = versions.get(versions.size() - 1);
        assertThat(v.getKind()).isEqualTo(Kind.PUBLISH);
        assertThat(v.getRichBodyCkb()).isEqualTo("<p>new ckb</p>");
        assertThat(v.isRichPublished()).isTrue();
    }

    @Test
    void publishActsOnTheRevisionTheAdminSaw() {
        autosave("<p>new</p>", null, 0);

        assertThatThrownBy(() -> service.publishRichDraft(5L, at(0)))
                .isInstanceOfSatisfying(AppException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.CONFLICT));
        assertPublicPageUntouched();
    }

    @Test
    void anEmptyDraftCannotBePublished() {
        autosave("", "", 0);

        assertThatThrownBy(() -> service.publishRichDraft(5L, at(1)))
                .isInstanceOfSatisfying(AppException.class,
                        e -> assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertPublicPageUntouched();
    }

    @Test
    void discardResetsTheDraftButKeepsItAsAVersion() {
        autosave("<p>first</p>", null, 0);          // AUTOSAVE version
        autosave("<p>second</p>", null, 1);         // within 10 min: draft only

        RichDraftResponse reset = service.discardRichDraft(5L, at(2));

        assertThat(reset.getRichBodyCkb()).isEqualTo(PUBLISHED_CKB);
        assertThat(reset.isUnpublishedChanges()).isFalse();
        AboutPageVersion kept = versions.get(versions.size() - 1);
        assertThat(kept.getKind()).isEqualTo(Kind.DISCARD);
        assertThat(kept.getRichBodyCkb()).isEqualTo("<p>second</p>");
        assertPublicPageUntouched();
    }

    @Test
    void restoreGoesIntoTheDraftAndNeverDeletes() {
        saveDraft("<p>v1</p>", null, 0);                     // SAVE #1
        long v1 = versions.get(0).getId();
        autosave("<p>v2</p>", null, 1);                      // draft only (same admin, < 10 min)

        RichDraftResponse restored = service.restoreRichVersion(5L, v1);

        assertThat(restored.getRichBodyCkb()).isEqualTo("<p>v1</p>");
        assertThat(restored.getRevision()).isEqualTo(3);
        assertThat(versions).extracting(AboutPageVersion::getKind)
                .containsExactly(Kind.SAVE, Kind.DISCARD, Kind.RESTORE);
        assertThat(versions.get(1).getRichBodyCkb()).isEqualTo("<p>v2</p>");
        assertThat(restored.getVersionId()).isEqualTo(versions.get(2).getId());
        assertPublicPageUntouched();
    }

    @Test
    void restoredSnapshotsPassTodaysAllowList() {
        versions.add(AboutPageVersion.builder().id(1L).aboutId(5L).kind(Kind.SAVE)
                .richBodyCkb("<p>ok</p><script>x()</script>").createdAt(LocalDateTime.now()).build());

        assertThat(service.restoreRichVersion(5L, 1L).getRichBodyCkb()).isEqualTo("<p>ok</p>");
    }

    @Test
    void unpublishKeepsEverythingAndLeavesAVersion() {
        RichDraftResponse res = service.unpublishRich(5L);

        assertThat(res.isRichPublished()).isFalse();
        assertThat(stored.getCkbContent().getRichBody()).isEqualTo(PUBLISHED_CKB);
        assertThat(versions).extracting(AboutPageVersion::getKind).containsExactly(Kind.UNPUBLISH);
    }

    @Test
    void theDraftNeverReachesThePublicPayload() {
        autosave("<p>secret draft</p>", null, 0);

        var publicView = service.getByIdentifier("5");

        assertThat(publicView.getCkbContent().getRichBody()).isEqualTo(PUBLISHED_CKB);
        assertThat(publicView.toString()).doesNotContain("secret draft");
    }

    @Test
    void unpublishingThroughThePlainUpdateIsRecordedAsUnpublish() {
        AboutRequest req = AboutRequest.builder()
                .slugCkb("derbare")
                .ckbContent(AboutContentRequest.builder().title("t").body("<p>old ckb</p>").build())
                .kmrContent(AboutContentRequest.builder().title("t").body("old kmr").build())
                .richPublished(false)
                .build();

        service.update(5L, req);

        assertThat(versions).extracting(AboutPageVersion::getKind).containsExactly(Kind.UNPUBLISH);
    }

    // ── Text styles travel with the draft ───────────────────────────────────

    private static java.util.Map<String, Object> styles(String color) {
        return java.util.Map.of("v", 1, "styles", java.util.Map.of(
                "h2", java.util.Map.of("all", java.util.Map.of("color", color))));
    }

    @Test
    void textStylesAreSavedWithTheDraftOnlyAndPublishedTogether() {
        RichDraftResponse draft = service.saveRichDraft(5L, RichDraftSaveRequest.builder()
                .settings(styles("primary")).baseRevision(0L).checkpoint(true).build());

        assertThat(draft.getRevision()).isEqualTo(1);
        assertThat(draft.getSettings()).isEqualTo(java.util.Map.of("v", 1, "styles",
                java.util.Map.of("h2", java.util.Map.of("all", java.util.Map.of("color", "primary"))),
                "custom", java.util.List.of()));
        assertThat(stored.getRichSettings()).isNull();
        assertThat(service.getByIdentifier("5").getRichSettings()).isNull();
        assertThat(versions.get(0).getSettings()).contains("\"color\":\"primary\"");

        service.publishRichDraft(5L, at(1));

        assertThat(stored.getRichSettings()).isEqualTo(stored.getRichDraftSettings());
        assertThat(service.getByIdentifier("5").getRichSettings()).isNotNull();
        assertThat(versions.get(versions.size() - 1).getSettings()).contains("primary");
    }

    @Test
    void settingsLeftOutKeepTheStoredOnesAndInvalidOnesAreCleaned() {
        service.saveRichDraft(5L, RichDraftSaveRequest.builder().settings(styles("brand")).baseRevision(0L).build());
        RichDraftResponse kept = autosave("<p>text</p>", null, 1);
        assertThat(kept.getSettings().toString()).contains("brand");

        RichDraftResponse cleaned = service.saveRichDraft(5L, RichDraftSaveRequest.builder()
                .settings(styles("url(javascript:x)")).baseRevision(2L).build());
        assertThat(cleaned.getSettings()).isNull();
    }

    @Test
    void restoreAndDiscardBringBackTheTextStylesToo() {
        saveDraftWithStyles("primary", 0);                    // SAVE #1 with primary
        long withPrimary = versions.get(0).getId();
        saveDraftWithStyles("brand", 1);                      // SAVE #2 with brand

        RichDraftResponse restored = service.restoreRichVersion(5L, withPrimary);
        assertThat(restored.getSettings().toString()).contains("primary");
        assertThat(stored.getRichSettings()).isNull();       // visitors unaffected

        RichDraftResponse discarded = service.discardRichDraft(5L, at(restored.getRevision()));
        assertThat(discarded.getSettings()).isNull();          // back to the published page (no styles)
        // Nothing was lost: each replaced draft was already the newest version.
        assertThat(versions).extracting(AboutPageVersion::getKind)
                .containsExactly(Kind.SAVE, Kind.SAVE, Kind.RESTORE);
        assertThat(versions.get(2).getSettings()).contains("primary");
    }

    private void saveDraftWithStyles(String color, long base) {
        service.saveRichDraft(5L, RichDraftSaveRequest.builder()
                .settings(styles(color)).baseRevision(base).checkpoint(true).build());
    }
}
