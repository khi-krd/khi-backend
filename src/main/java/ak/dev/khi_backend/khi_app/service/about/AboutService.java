package ak.dev.khi_backend.khi_app.service.about;

import ak.dev.khi_backend.khi_app.dto.about.AboutDTOs.*;
import ak.dev.khi_backend.khi_app.model.about.About;
import ak.dev.khi_backend.khi_app.model.about.AboutContent;
import ak.dev.khi_backend.khi_app.model.about.AboutPageVersion;
import ak.dev.khi_backend.khi_app.model.about.StatItem;
import ak.dev.khi_backend.khi_app.repository.about.AboutPageVersionRepository;
import ak.dev.khi_backend.khi_app.repository.about.AboutRepository;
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

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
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
        if (bodyChanged || publishChanged) {
            recordVersion(about, versionKind(about, publishChanged));
        }

        return toResponse(aboutRepository.save(about));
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
     * Restoring copies the snapshot's bodies into the page and records a new
     * RESTORE row — nothing is ever deleted. The publish flag is left alone:
     * restoring content must not silently publish or unpublish the page.
     */
    @Transactional
    public AboutResponse restoreRichVersion(Long aboutId, Long versionId) {
        AboutPageVersion version = findVersion(aboutId, versionId);
        About about = aboutRepository.findById(aboutId)
                .orElseThrow(() ->
                        new EntityNotFoundException("About not found: " + aboutId));

        if (about.getCkbContent() == null) about.setCkbContent(new AboutContent());
        if (about.getKmrContent() == null) about.setKmrContent(new AboutContent());
        about.getCkbContent().setRichBody(version.getRichBodyCkb());
        about.getKmrContent().setRichBody(version.getRichBodyKmr());

        About saved = aboutRepository.save(about);
        if (hasRichBody(saved)) recordVersion(saved, AboutPageVersion.Kind.RESTORE);
        return toResponse(saved);
    }

    private AboutPageVersion findVersion(Long aboutId, Long versionId) {
        return versionRepository.findByIdAndAboutId(versionId, aboutId)
                .orElseThrow(() -> new EntityNotFoundException(
                        "About version not found: " + versionId));
    }

    private void recordVersion(About about, AboutPageVersion.Kind kind) {
        versionRepository.save(AboutPageVersion.builder()
                .aboutId(about.getId())
                .kind(kind)
                .richBodyCkb(richBodyOf(about.getCkbContent()))
                .richBodyKmr(richBodyOf(about.getKmrContent()))
                .richPublished(about.isRichPublished())
                .createdBy(auditorAware.getCurrentAuditor().orElse("SYSTEM"))
                .build());
    }

    private AboutPageVersion.Kind versionKind(About about, boolean publishChanged) {
        if (!publishChanged) return AboutPageVersion.Kind.SAVE;
        return about.isRichPublished()
                ? AboutPageVersion.Kind.PUBLISH
                : AboutPageVersion.Kind.SAVE;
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
                .richBody(content.getRichBody())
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
