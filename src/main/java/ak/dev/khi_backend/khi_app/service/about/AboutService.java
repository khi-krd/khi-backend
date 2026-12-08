package ak.dev.khi_backend.khi_app.service.about;

import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.*;
import ak.dev.khi_backend.khi_app.model.about.About;
import ak.dev.khi_backend.khi_app.model.about.AboutContent;
import ak.dev.khi_backend.khi_app.model.about.AboutPageVersion;
import ak.dev.khi_backend.khi_app.model.about.StatItem;
import ak.dev.khi_backend.khi_app.repository.about.AboutPageVersionRepository;
import ak.dev.khi_backend.khi_app.repository.about.AboutRepository;
import ak.dev.khi_backend.khi_app.exceptions.Errors;
import ak.dev.khi_backend.khi_app.service.S3Service;
import ak.dev.khi_backend.khi_app.service.media.TiptapHtmlProcessor;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.AuditorAware;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.HexFormat;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class AboutService {

    private final AboutRepository aboutRepository;
    private final AboutPageVersionRepository versionRepository;
    private final TiptapHtmlProcessor tiptapHtmlProcessor;
    private final RichPageSanitizer richPageSanitizer;
    private final S3Service s3Service;
    private final AuditorAware<String> auditorAware;
    private final WebsiteRevalidator websiteRevalidator;
    private final RichEditLocks editLocks;

    private static final DateTimeFormatter FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    // ============================================================
    // READ
    // ============================================================

    @Transactional(readOnly = true)
    public Page<AboutResponse> getAllActive(int page, int size) {
        return aboutRepository
                .findAllByActiveTrueOrderByDisplayOrderAsc(PageRequest.of(page, size))
                .map(this::toResponse);
    }

    @Transactional(readOnly = true)
    public AboutResponse getBySlug(String slug) {
        About about = aboutRepository.findBySlugCkbOrSlugKmr(slug, slug)
                .orElseThrow(() ->
                        new EntityNotFoundException("About page not found: " + slug));
        return toResponse(about);
    }

    @Transactional(readOnly = true)
    public AboutResponse getByIdentifier(String identifier) {
        try {
            return toResponse(aboutRepository.findById(Long.valueOf(identifier))
                    .orElseThrow(() -> new EntityNotFoundException(
                            "About page not found: " + identifier)));
        } catch (NumberFormatException ignored) {
            return getBySlug(identifier);
        }
    }

    // ============================================================
    // CREATE
    // ============================================================

    @Transactional
    public AboutResponse create(AboutRequest request) {
        if (request == null) request = new AboutRequest();

        About about = new About();
        about.setSlugCkb(resolveCkbSlug(request.getSlugCkb(), null, null));
        about.setSlugKmr(resolveKmrSlug(request.getSlugKmr(), about.getSlugCkb(), null, null));

        about.setCkbContent(buildAboutContent(request.getCkbContent(), null));
        about.setKmrContent(buildAboutContent(request.getKmrContent(), null));
        about.setStats(buildStats(request.getStats()));
        applyInstitutionalMedia(about, request);
        about.setRichPublished(Boolean.TRUE.equals(request.getRichPublished()));
        about.setActive(request.getActive() == null || request.getActive());
        about.setDisplayOrder(request.getDisplayOrder() == null ? 0 : request.getDisplayOrder());

        About saved = aboutRepository.save(about);
        if (hasRichBody(saved)) {
            recordVersion(saved, saved.isRichPublished()
                    ? AboutPageVersion.Kind.PUBLISH
                    : AboutPageVersion.Kind.SAVE);
        }
        websiteRevalidator.aboutChanged();
        return toResponse(saved);
    }

    // ============================================================
    // UPDATE
    // ============================================================

    @Transactional
    public AboutResponse update(Long id, AboutRequest request) {
        if (request == null) request = new AboutRequest();

        About about = aboutRepository.findById(id)
                .orElseThrow(() ->
                        new EntityNotFoundException("About not found: " + id));

        String oldCkb = richBodyOf(about.getCkbContent());
        String oldKmr = richBodyOf(about.getKmrContent());
        boolean oldPublished = about.isRichPublished();

        about.setSlugCkb(resolveCkbSlug(request.getSlugCkb(), about.getSlugCkb(), id));
        about.setSlugKmr(resolveKmrSlug(request.getSlugKmr(), about.getSlugCkb(), about.getSlugKmr(), id));
        about.setCkbContent(buildAboutContent(request.getCkbContent(), about.getCkbContent()));
        about.setKmrContent(buildAboutContent(request.getKmrContent(), about.getKmrContent()));
        about.setStats(buildStats(request.getStats()));
        applyInstitutionalMedia(about, request);
        if (request.getRichPublished() != null) about.setRichPublished(request.getRichPublished());
        if (request.getActive() != null) about.setActive(request.getActive());
        if (request.getDisplayOrder() != null) about.setDisplayOrder(request.getDisplayOrder());

        boolean bodyChanged = !Objects.equals(oldCkb, richBodyOf(about.getCkbContent()))
                || !Objects.equals(oldKmr, richBodyOf(about.getKmrContent()));
        boolean publishChanged = oldPublished != about.isRichPublished();
        if (publishChanged && about.isRichPublished()) {
            about.setRichPublishedAt(LocalDateTime.now());
            about.setRichPublishedBy(currentUser());
        }
        if (bodyChanged || publishChanged) {
            recordVersion(about, versionKind(about, publishChanged));
        }

        AboutResponse response = toResponse(aboutRepository.save(about));
        websiteRevalidator.aboutChanged();
        return response;
    }

    // ============================================================
    // DELETE
    // ============================================================

    @Transactional
    public void delete(Long id) {
        About about = aboutRepository.findById(id)
                .orElseThrow(() ->
                        new EntityNotFoundException("About not found: " + id));

        aboutRepository.delete(about);
        websiteRevalidator.aboutChanged();
        s3Service.deleteFiles(
                about.getFounderImageUrl(),
                about.getHeroVideoUrl(),
                about.getHeroPosterUrl(),
                about.getFeatureImageUrl());
        log.info("Deleted about page id={}", id);
    }

    // ============================================================
    // PRIVATE HELPERS
    // ============================================================

    /**
     * All fields optional. A missing/duplicate slug falls back to a generated
     * unique one; on update a blank slug keeps the existing value. Only an
     * explicitly colliding slug gets nudged unique with a suffix.
     */
    private String resolveCkbSlug(String requested, String existing, Long selfId) {
        String slug = (requested == null || requested.isBlank())
                ? existing
                : requested.trim();
        if (slug == null || slug.isBlank()) {
            slug = "page";
        }
        return uniqueSlug(slug, selfId, true);
    }

    private String resolveKmrSlug(String requested, String ckbSlug, String existing, Long selfId) {
        String slug = (requested == null || requested.isBlank())
                ? existing
                : requested.trim();
        if (slug == null || slug.isBlank()) {
            return null;
        }
        if (slug.equals(ckbSlug)) {
            slug = slug + "-kmr";
        }
        return uniqueSlug(slug, selfId, false);
    }

    private String uniqueSlug(String slug, Long selfId, boolean ckb) {
        String candidate = slug;
        int n = 2;
        while (slugTaken(candidate, selfId, ckb)) {
            candidate = slug + "-" + n++;
        }
        return candidate;
    }

    private boolean slugTaken(String slug, Long selfId, boolean ckb) {
        var found = ckb
                ? aboutRepository.findBySlugCkb(slug)
                : aboutRepository.findBySlugKmr(slug);
        return found.isPresent()
                && (selfId == null || !found.get().getId().equals(selfId));
    }

    /**
     * @param existing the stored content on update ({@code null} on create).
     *                 Only its {@code richBody} is consulted: every client that
     *                 predates the rich page omits that field, and a missing
     *                 value must keep the document rather than wipe it.
     */
    private AboutContent buildAboutContent(AboutContentRequest req, AboutContent existing) {
        String storedRich = existing == null ? null : existing.getRichBody();
        if (req == null) return AboutContent.builder().richBody(storedRich).build();
        return AboutContent.builder()
                .title(req.getTitle())
                .subtitle(req.getSubtitle())
                .metaDescription(req.getMetaDescription())
                .body(tiptapHtmlProcessor.process(req.getBody(), "about"))
                .richBody(buildRichBody(req.getRichBody(), storedRich))
                .build();
    }

    /** null → keep stored; blank → clear; otherwise hoist inline media, then allow-list. */
    private String buildRichBody(String requested, String stored) {
        if (requested == null) return stored;
        if (requested.isBlank()) return null;
        String sanitized = richPageSanitizer.sanitize(tiptapHtmlProcessor.process(requested, "about"));
        return sanitized == null || sanitized.isBlank() ? null : sanitized;
    }

    private List<StatItem> buildStats(List<StatItemDto> stats) {
        if (stats == null || stats.isEmpty()) return new ArrayList<>();
        return stats.stream()
                .filter(s -> s != null
                        && (notBlank(s.getValue()) || notBlank(s.getLabelCkb()) || notBlank(s.getLabelKmr())))
                .map(s -> StatItem.builder()
                        .labelCkb(s.getLabelCkb())
                        .labelKmr(s.getLabelKmr())
                        .value(s.getValue())
                        .build())
                .collect(Collectors.toCollection(ArrayList::new));
    }

    // ============================================================
    // RICH PAGE VERSIONS — append-only history
    // ============================================================

    @Transactional(readOnly = true)
    public List<RichVersionSummary> listRichVersions(Long aboutId) {
        if (!aboutRepository.existsById(aboutId)) {
            throw new EntityNotFoundException("About not found: " + aboutId);
        }
        return versionRepository.findTop100ByAboutIdOrderByIdDesc(aboutId).stream()
                .map(this::toVersionSummary)
                .toList();
    }

    @Transactional(readOnly = true)
    public RichVersionDetail getRichVersion(Long aboutId, Long versionId) {
        return toVersionDetail(findVersion(aboutId, versionId));
    }

    /**
     * Restoring copies the snapshot (documents + text styles) into the DRAFT
     * and records a new RESTORE row — nothing is ever deleted, and visitors
     * keep seeing the published page until the admin publishes. The draft
     * being replaced is kept as a DISCARD row first unless the newest version
     * already holds it.
     */
    @Transactional
    public RichDraftResponse restoreRichVersion(Long aboutId, Long versionId) {
        AboutPageVersion version = findVersion(aboutId, versionId);
        About about = findAboutForUpdate(aboutId);

        keepDraftBeforeReplacing(about);
        Draft restored = new Draft(
                resanitize(version.getRichBodyCkb()),
                resanitize(version.getRichBodyKmr()),
                RichPageSettings.normalize(version.getSettings(), richPageSanitizer::sanitize));
        setDraft(about, restored);

        About saved = aboutRepository.save(about);
        return toDraftResponse(saved, idOf(recordVersion(saved, AboutPageVersion.Kind.RESTORE, restored)));
    }

    // ============================================================
    // RICH PAGE DRAFT — the designer writes here; visitors only see
    // what was published
    // ============================================================

    /** An autosave writes a version only when the newest one is at least this old. */
    static final Duration AUTOSAVE_CHECKPOINT = Duration.ofMinutes(10);

    /** The two documents and the text styles (JSON or null) — what a version holds. */
    record Draft(String ckb, String kmr, String settings) {
        boolean sameAs(Draft o) {
            return ckb.equals(o.ckb) && kmr.equals(o.kmr) && Objects.equals(settings, o.settings);
        }
    }

    @Transactional(readOnly = true)
    public RichDraftResponse getRichDraft(Long aboutId) {
        return toDraftResponse(aboutRepository.findById(aboutId)
                .orElseThrow(() -> new EntityNotFoundException("About not found: " + aboutId)), null);
    }

    /**
     * Autosave or "Save draft". Only the draft columns change — the published
     * documents and the publish switch are never touched here. "Save draft"
     * always leaves a version (unless the newest one is identical); an
     * autosave leaves one at most every {@link #AUTOSAVE_CHECKPOINT}.
     */
    @Transactional
    public RichDraftResponse saveRichDraft(Long aboutId, RichDraftSaveRequest request) {
        if (request == null) request = new RichDraftSaveRequest();
        About about = findAboutForUpdate(aboutId);
        requireLock(aboutId, request.getLockSession());
        requireRevision(about, request.getBaseRevision());

        Draft stored = draftOf(about);
        Draft next = new Draft(
                buildDraftBody(request.getRichBodyCkb(), stored.ckb()),
                buildDraftBody(request.getRichBodyKmr(), stored.kmr()),
                request.getSettings() == null
                        ? stored.settings()
                        : RichPageSettings.normalize(request.getSettings(), richPageSanitizer::sanitize));
        boolean changed = !next.sameAs(stored);
        if (changed) {
            if (Boolean.TRUE.equals(request.getOverwrite())) keepDraftBeforeReplacing(about);
            setDraft(about, next);
        }
        About saved = changed ? aboutRepository.save(about) : about;

        boolean checkpoint = Boolean.TRUE.equals(request.getCheckpoint());
        AboutPageVersion version = null;
        if (checkpoint ? !sameAsNewestVersion(saved, next) : changed && autosaveCheckpointDue(saved, next)) {
            version = recordVersion(saved,
                    checkpoint ? AboutPageVersion.Kind.SAVE : AboutPageVersion.Kind.AUTOSAVE, next);
        }
        return toDraftResponse(saved, idOf(version));
    }

    /** Copies the stored draft (documents + text styles) to the public page and turns it on. */
    @Transactional
    public RichDraftResponse publishRichDraft(Long aboutId, RichDraftActionRequest request) {
        About about = findAboutForUpdate(aboutId);
        requireLock(aboutId, request == null ? null : request.getLockSession());
        requireRevision(about, request == null ? null : request.getBaseRevision());
        Draft draft = draftOf(about);
        if (draft.ckb().isBlank() && draft.kmr().isBlank()) throw Errors.badRequest("about.draft.empty", Map.of());
        return publishDraft(about, draft, currentUser());
    }

    /** One publish path for the button and the scheduler. A pending schedule is done with. */
    private RichDraftResponse publishDraft(About about, Draft draft, String publisher) {
        ensureContent(about);
        about.getCkbContent().setRichBody(blankToNull(draft.ckb()));
        about.getKmrContent().setRichBody(blankToNull(draft.kmr()));
        about.setRichSettings(draft.settings());
        about.setRichPublished(true);
        about.setRichPublishedRevision(about.getRichDraftRevision());
        about.setRichPublishedAt(LocalDateTime.now());
        about.setRichPublishedBy(publisher);
        about.setRichScheduledAt(null);
        about.setRichScheduledBy(null);

        About saved = aboutRepository.save(about);
        RichDraftResponse response = toDraftResponse(saved, idOf(recordVersion(saved, AboutPageVersion.Kind.PUBLISH, publishedOf(saved), publisher)));
        websiteRevalidator.aboutChanged();
        return response;
    }

    /** Website shows the old sections again; documents and draft are kept. */
    @Transactional
    public RichDraftResponse unpublishRich(Long aboutId) {
        About about = findAboutForUpdate(aboutId);
        if (!about.isRichPublished()) return toDraftResponse(about, null);
        about.setRichPublished(false);
        About saved = aboutRepository.save(about);
        RichDraftResponse response = toDraftResponse(saved, idOf(recordVersion(saved, AboutPageVersion.Kind.UNPUBLISH)));
        websiteRevalidator.aboutChanged();
        return response;
    }

    /**
     * Resets the draft to the published documents and text styles. The
     * discarded draft is kept as a DISCARD version, so this never loses work.
     */
    @Transactional
    public RichDraftResponse discardRichDraft(Long aboutId, RichDraftActionRequest request) {
        About about = findAboutForUpdate(aboutId);
        requireLock(aboutId, request == null ? null : request.getLockSession());
        requireRevision(about, request == null ? null : request.getBaseRevision());
        Draft published = publishedOf(about);
        if (draftOf(about).sameAs(published)) return toDraftResponse(about, null);

        AboutPageVersion kept = keepDraftBeforeReplacing(about);
        setDraft(about, published);
        about.setRichPublishedRevision(about.getRichDraftRevision());
        return toDraftResponse(aboutRepository.save(about), idOf(kept));
    }

    private About findAboutForUpdate(Long aboutId) {
        return aboutRepository.findByIdForUpdate(aboutId)
                .orElseThrow(() -> new EntityNotFoundException("About not found: " + aboutId));
    }

    private void requireRevision(About about, Long baseRevision) {
        if (baseRevision != null && baseRevision != about.getRichDraftRevision()) {
            throw Errors.conflict("about.draft.stale", Map.of(
                    "revision", about.getRichDraftRevision(),
                    "updatedBy", Objects.toString(about.getRichDraftUpdatedBy(), ""),
                    "updatedAt", Objects.toString(format(about.getRichDraftUpdatedAt()), "")));
        }
    }

    /** What visitors see (or saw last, when unpublished). */
    private Draft publishedOf(About about) {
        return new Draft(
                nullToEmpty(richBodyOf(about.getCkbContent())),
                nullToEmpty(richBodyOf(about.getKmrContent())),
                about.getRichSettings());
    }

    /** The draft, or — before it was first written — the published page. */
    private Draft draftOf(About about) {
        if (about.getRichDraftRevision() == 0) return publishedOf(about);
        return new Draft(
                nullToEmpty(about.getRichDraftCkb()),
                nullToEmpty(about.getRichDraftKmr()),
                about.getRichDraftSettings());
    }

    private void setDraft(About about, Draft draft) {
        about.setRichDraftCkb(draft.ckb());
        about.setRichDraftKmr(draft.kmr());
        about.setRichDraftSettings(draft.settings());
        about.setRichDraftRevision(about.getRichDraftRevision() + 1);
        about.setRichDraftUpdatedAt(LocalDateTime.now());
        about.setRichDraftUpdatedBy(currentUser());
    }

    /** Same rules as the published body, but empty stays "" (an emptied draft). */
    private String buildDraftBody(String requested, String stored) {
        if (requested == null) return stored;
        return nullToEmpty(buildRichBody(requested, stored));
    }

    /** Old snapshots go through today's allow-list before they become the draft. */
    private String resanitize(String html) {
        if (html == null || html.isBlank()) return "";
        return nullToEmpty(richPageSanitizer.sanitize(html));
    }

    private AboutPageVersion keepDraftBeforeReplacing(About about) {
        Draft draft = draftOf(about);
        if (sameAsNewestVersion(about, draft)) return null;
        return recordVersion(about, AboutPageVersion.Kind.DISCARD, draft);
    }

    private boolean sameAsNewestVersion(About about, Draft draft) {
        return versionRepository.findFirstByAboutIdOrderByIdDesc(about.getId())
                .map(v -> versionDraft(v).sameAs(draft))
                .orElse(false);
    }

    private boolean autosaveCheckpointDue(About about, Draft draft) {
        var newest = versionRepository.findFirstByAboutIdOrderByIdDesc(about.getId());
        if (newest.isEmpty()) return true;
        AboutPageVersion v = newest.get();
        if (versionDraft(v).sameAs(draft)) return false;
        if (!Objects.equals(v.getCreatedBy(), currentUser())) return true;
        return v.getCreatedAt() == null
                || v.getCreatedAt().isBefore(LocalDateTime.now().minus(AUTOSAVE_CHECKPOINT));
    }

    private static Draft versionDraft(AboutPageVersion v) {
        return new Draft(nullToEmpty(v.getRichBodyCkb()), nullToEmpty(v.getRichBodyKmr()), v.getSettings());
    }

    private RichDraftResponse toDraftResponse(About about, Long versionId) {
        Draft draft = draftOf(about);
        return RichDraftResponse.builder()
                .richBodyCkb(draft.ckb())
                .richBodyKmr(draft.kmr())
                .settings(RichPageSettings.parse(draft.settings()))
                .revision(about.getRichDraftRevision())
                .updatedAt(format(about.getRichDraftUpdatedAt()))
                .updatedBy(about.getRichDraftUpdatedBy())
                .richPublished(about.isRichPublished())
                .publishedAt(format(about.getRichPublishedAt()))
                .publishedBy(about.getRichPublishedBy())
                .unpublishedChanges(about.getRichDraftRevision() != about.getRichPublishedRevision())
                .versionId(versionId)
                .scheduledAt(instant(about.getRichScheduledAt()))
                .scheduledBy(about.getRichScheduledBy())
                .previewActive(previewActive(about))
                .previewExpiresAt(previewActive(about) ? instant(about.getRichPreviewExpiresAt()) : null)
                .previewBy(previewActive(about) ? about.getRichPreviewBy() : null)
                .build();
    }

    // ============================================================
    // EDITING LOCK, SCHEDULED PUBLISHING, SECRET PREVIEW (spec §16.8)
    // ============================================================

    /** Latest a schedule may be set, and the preview link lifetime range. */
    static final Duration SCHEDULE_MAX = Duration.ofDays(366);
    static final Duration SCHEDULE_MIN_LEAD = Duration.ofSeconds(30);
    static final int PREVIEW_MIN_HOURS = 1;
    static final int PREVIEW_MAX_HOURS = 168;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Writes from a window that does not hold the lock are refused while someone else does. */
    private void requireLock(Long aboutId, String session) {
        if (session == null || session.isBlank()) return;
        editLocks.blockedBy(aboutId, session).ifPresent(holder -> {
            throw Errors.conflict("about.draft.locked", Map.of("holder", holder));
        });
    }

    @Transactional(readOnly = true)
    public RichLockResponse getRichLock(Long aboutId, String session) {
        requireAbout(aboutId);
        return toLockResponse(editLocks.status(aboutId, session));
    }

    /** Ask for the lock when the designer opens (or take it over on purpose). */
    @Transactional(readOnly = true)
    public RichLockResponse acquireRichLock(Long aboutId, RichLockRequest request) {
        requireAbout(aboutId);
        String session = request == null ? null : request.getSession();
        if (session == null || session.isBlank() || session.length() > 80) {
            throw Errors.badRequest("about.lock.session", Map.of());
        }
        boolean takeover = request.getTakeover() != null && request.getTakeover();
        return toLockResponse(editLocks.acquire(aboutId, session, currentUser(), takeover));
    }

    /** Renews while the designer is open; {@code mine = false} tells it to go read-only. */
    @Transactional(readOnly = true)
    public RichLockResponse heartbeatRichLock(Long aboutId, RichLockRequest request) {
        requireAbout(aboutId);
        String session = request == null ? null : request.getSession();
        if (session != null && editLocks.heartbeat(aboutId, session)) {
            return toLockResponse(editLocks.status(aboutId, session));
        }
        return toLockResponse(editLocks.status(aboutId, session == null ? "" : session));
    }

    @Transactional(readOnly = true)
    public void releaseRichLock(Long aboutId, RichLockRequest request) {
        if (request != null && request.getSession() != null) editLocks.release(aboutId, request.getSession());
    }

    private RichLockResponse toLockResponse(RichEditLocks.Status st) {
        return RichLockResponse.builder()
                .held(st.held())
                .mine(st.mine())
                .holder(st.holder())
                .since(st.since() == null ? null : st.since().toString())
                .build();
    }

    /** Schedules the stored draft to go live at {@code request.at}; {@code null} cancels. */
    @Transactional
    public RichDraftResponse scheduleRichPublish(Long aboutId, RichScheduleRequest request) {
        About about = findAboutForUpdate(aboutId);
        String at = request == null ? null : request.getAt();
        if (at == null || at.isBlank()) {
            about.setRichScheduledAt(null);
            about.setRichScheduledBy(null);
            return toDraftResponse(aboutRepository.save(about), null);
        }
        Instant when;
        try {
            when = Instant.parse(at.trim());
        } catch (DateTimeParseException e) {
            throw Errors.badRequest("about.schedule.past", Map.of());
        }
        Instant now = Instant.now();
        if (when.isBefore(now.plus(SCHEDULE_MIN_LEAD))) throw Errors.badRequest("about.schedule.past", Map.of());
        if (when.isAfter(now.plus(SCHEDULE_MAX))) throw Errors.badRequest("about.schedule.far", Map.of());
        Draft draft = draftOf(about);
        if (draft.ckb().isBlank() && draft.kmr().isBlank()) throw Errors.badRequest("about.draft.empty", Map.of());

        about.setRichScheduledAt(LocalDateTime.ofInstant(when, ZoneOffset.UTC));
        about.setRichScheduledBy(currentUser());
        return toDraftResponse(aboutRepository.save(about), null);
    }

    /** Ids of the pages whose scheduled time has come (the scheduler publishes each in its own transaction). */
    @Transactional(readOnly = true)
    public List<Long> dueScheduleIds() {
        return aboutRepository.findByRichScheduledAtLessThanEqual(LocalDateTime.now(ZoneOffset.UTC)).stream()
                .map(About::getId).toList();
    }

    /**
     * Publishes the draft that is stored AT THIS MOMENT (the designer says so)
     * when the page's scheduled time has come. Returns whether it published.
     */
    @Transactional
    public boolean publishScheduled(Long aboutId) {
        About about = findAboutForUpdate(aboutId);
        if (about.getRichScheduledAt() == null) return false;
        if (about.getRichScheduledAt().isAfter(LocalDateTime.now(ZoneOffset.UTC))) return false;
        Draft draft = draftOf(about);
        String by = nullToEmpty(about.getRichScheduledBy()).isBlank()
                ? "SCHEDULED" : about.getRichScheduledBy() + " (scheduled)";
        if (draft.ckb().isBlank() && draft.kmr().isBlank()) {
            about.setRichScheduledAt(null);
            about.setRichScheduledBy(null);
            aboutRepository.save(about);
            return false;
        }
        publishDraft(about, draft, by);
        return true;
    }

    /** New secret link for the draft; any earlier one stops working. The token is returned once. */
    @Transactional
    public RichPreviewCreated createRichPreview(Long aboutId, RichPreviewRequest request) {
        About about = findAboutForUpdate(aboutId);
        int hours = request == null || request.getHours() == null ? 24 : request.getHours();
        if (hours < PREVIEW_MIN_HOURS || hours > PREVIEW_MAX_HOURS) {
            throw Errors.badRequest("about.preview.hours", Map.of());
        }
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        LocalDateTime expires = LocalDateTime.now(ZoneOffset.UTC).plusHours(hours);
        about.setRichPreviewHash(sha256(token));
        about.setRichPreviewExpiresAt(expires);
        about.setRichPreviewBy(currentUser());
        aboutRepository.save(about);
        return RichPreviewCreated.builder()
                .token(token)
                .expiresAt(instant(expires))
                .createdBy(about.getRichPreviewBy())
                .build();
    }

    @Transactional
    public RichDraftResponse cancelRichPreview(Long aboutId) {
        About about = findAboutForUpdate(aboutId);
        about.setRichPreviewHash(null);
        about.setRichPreviewExpiresAt(null);
        about.setRichPreviewBy(null);
        return toDraftResponse(aboutRepository.save(about), null);
    }

    /** Public: the draft behind a valid, unexpired link — notes and admin-only settings removed. */
    @Transactional(readOnly = true)
    public RichPreviewPayload getRichPreview(String token) {
        if (token == null || token.length() < 20 || token.length() > 100) {
            throw new EntityNotFoundException("preview");
        }
        About about = aboutRepository.findByRichPreviewHash(sha256(token))
                .filter(this::previewActive)
                .orElseThrow(() -> new EntityNotFoundException("preview"));
        Draft draft = draftOf(about);
        return RichPreviewPayload.builder()
                .richBodyCkb(RichPageNotes.strip(draft.ckb()))
                .richBodyKmr(RichPageNotes.strip(draft.kmr()))
                .settings(RichPageSettings.parsePublic(draft.settings()))
                .expiresAt(instant(about.getRichPreviewExpiresAt()))
                .build();
    }

    private boolean previewActive(About about) {
        return about.getRichPreviewHash() != null
                && about.getRichPreviewExpiresAt() != null
                && about.getRichPreviewExpiresAt().isAfter(LocalDateTime.now(ZoneOffset.UTC));
    }

    private void requireAbout(Long aboutId) {
        if (!aboutRepository.existsById(aboutId)) throw new EntityNotFoundException("About not found: " + aboutId);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Stored UTC wall-clock → ISO-8601 instant for the browser. */
    private static String instant(LocalDateTime utc) {
        return utc == null ? null : utc.toInstant(ZoneOffset.UTC).toString();
    }

    // ─── Version helpers ─────────────────────────────────────────────────────

    private AboutPageVersion findVersion(Long aboutId, Long versionId) {
        return versionRepository.findByIdAndAboutId(versionId, aboutId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "About version not found: " + versionId));
    }

    /** Snapshot of the published page. */
    private AboutPageVersion recordVersion(About about, AboutPageVersion.Kind kind) {
        return recordVersion(about, kind, publishedOf(about));
    }

    private AboutPageVersion recordVersion(About about, AboutPageVersion.Kind kind, Draft snapshot) {
        return recordVersion(about, kind, snapshot, currentUser());
    }

    private AboutPageVersion recordVersion(About about, AboutPageVersion.Kind kind, Draft snapshot, String by) {
        return versionRepository.save(AboutPageVersion.builder()
                .aboutId(about.getId())
                .kind(kind)
                .richBodyCkb(blankToNull(snapshot.ckb()))
                .richBodyKmr(blankToNull(snapshot.kmr()))
                .settings(snapshot.settings())
                .richPublished(about.isRichPublished())
                .createdBy(by)
                .build());
    }

    private AboutPageVersion.Kind versionKind(About about, boolean publishChanged) {
        if (!publishChanged) return AboutPageVersion.Kind.SAVE;
        return about.isRichPublished()
                ? AboutPageVersion.Kind.PUBLISH
                : AboutPageVersion.Kind.UNPUBLISH;
    }

    private String currentUser() {
        return auditorAware.getCurrentAuditor().orElse("SYSTEM");
    }

    private static Long idOf(AboutPageVersion version) {
        return version == null ? null : version.getId();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String format(LocalDateTime time) {
        return time == null ? null : time.format(FORMATTER);
    }

    private void ensureContent(About about) {
        if (about.getCkbContent() == null) about.setCkbContent(new AboutContent());
        if (about.getKmrContent() == null) about.setKmrContent(new AboutContent());
    }

    private boolean hasRichBody(About about) {
        return richBodyOf(about.getCkbContent()) != null
                || richBodyOf(about.getKmrContent()) != null;
    }

    private String richBodyOf(AboutContent content) {
        return content == null ? null : content.getRichBody();
    }

    private RichVersionSummary toVersionSummary(AboutPageVersion v) {
        return RichVersionSummary.builder()
                .id(v.getId())
                .kind(v.getKind().name())
                .richPublished(v.isRichPublished())
                .createdBy(v.getCreatedBy())
                .createdAt(v.getCreatedAt() != null
                        ? v.getCreatedAt().format(FORMATTER) : null)
                .build();
    }

    private RichVersionDetail toVersionDetail(AboutPageVersion v) {
        return RichVersionDetail.builder()
                .id(v.getId())
                .kind(v.getKind().name())
                .richPublished(v.isRichPublished())
                .createdBy(v.getCreatedBy())
                .createdAt(v.getCreatedAt() != null
                        ? v.getCreatedAt().format(FORMATTER) : null)
                .richBodyCkb(v.getRichBodyCkb())
                .richBodyKmr(v.getRichBodyKmr())
                .settings(RichPageSettings.parse(v.getSettings()))
                .build();
    }

    // ─── Response Mappers ─────────────────────────────────────────────────────

    private AboutResponse toResponse(About about) {
        return AboutResponse.builder()
                .id(about.getId())
                .slugCkb(about.getSlugCkb())
                .slugKmr(about.getSlugKmr())
                .ckbContent(toContentResponse(about.getCkbContent()))
                .kmrContent(toContentResponse(about.getKmrContent()))
                .active(about.isActive())
                .stats(toStatsResponse(about.getStats()))
                .founderNameCkb(about.getFounderNameCkb())
                .founderNameKmr(about.getFounderNameKmr())
                .founderBioCkb(about.getFounderBioCkb())
                .founderBioKmr(about.getFounderBioKmr())
                .founderImageUrl(about.getFounderImageUrl())
                .heroVideoUrl(about.getHeroVideoUrl())
                .heroPosterUrl(about.getHeroPosterUrl())
                .displayOrder(about.getDisplayOrder())
                .richPublished(about.isRichPublished())
                .richSettings(RichPageSettings.parsePublic(about.getRichSettings()))
                .featured(about.isFeatured())
                .featuredOrder(about.getFeaturedOrder())
                .featureImageUrl(about.getFeatureImageUrl())
                .createdAt(about.getCreatedAt() != null
                        ? about.getCreatedAt().format(FORMATTER) : null)
                .updatedAt(about.getUpdatedAt() != null
                        ? about.getUpdatedAt().format(FORMATTER) : null)
                .build();
    }

    private void applyInstitutionalMedia(About about, AboutRequest request) {
        about.setFounderNameCkb(blankToNull(request.getFounderNameCkb()));
        about.setFounderNameKmr(blankToNull(request.getFounderNameKmr()));
        about.setFounderBioCkb(blankToNull(request.getFounderBioCkb()));
        about.setFounderBioKmr(blankToNull(request.getFounderBioKmr()));
        about.setFounderImageUrl(blankToNull(request.getFounderImageUrl()));
        about.setHeroVideoUrl(blankToNull(request.getHeroVideoUrl()));
        about.setHeroPosterUrl(blankToNull(request.getHeroPosterUrl()));
    }

    private AboutContentResponse toContentResponse(AboutContent content) {
        if (content == null) return null;
        return AboutContentResponse.builder()
                .title(content.getTitle())
                .subtitle(content.getSubtitle())
                .metaDescription(content.getMetaDescription())
                .body(content.getBody())
                .richBody(RichPageNotes.strip(content.getRichBody()))
                .build();
    }

    private List<StatItemDto> toStatsResponse(List<StatItem> stats) {
        if (stats == null || stats.isEmpty()) return List.of();
        return stats.stream()
                .filter(java.util.Objects::nonNull)
                .map(s -> StatItemDto.builder()
                        .labelCkb(s.getLabelCkb())
                        .labelKmr(s.getLabelKmr())
                        .value(s.getValue())
                        .build())
                .collect(Collectors.toList());
    }

    private String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
