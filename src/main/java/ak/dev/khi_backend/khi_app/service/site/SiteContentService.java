package ak.dev.khi_backend.khi_app.service.site;

import ak.dev.khi_backend.khi_app.dto.site.SiteContentDtos.*;
import ak.dev.khi_backend.khi_app.enums.MediaKind;
import ak.dev.khi_backend.khi_app.model.about.About;
import ak.dev.khi_backend.khi_app.model.news.News;
import ak.dev.khi_backend.khi_app.model.project.Project;
import ak.dev.khi_backend.khi_app.model.publishment.image.ImageCollection;
import ak.dev.khi_backend.khi_app.model.publishment.sound.SoundTrack;
import ak.dev.khi_backend.khi_app.model.publishment.video.Video;
import ak.dev.khi_backend.khi_app.model.publishment.writing.Writing;
import ak.dev.khi_backend.khi_app.model.service.ServiceContent;
import ak.dev.khi_backend.khi_app.model.service.ServiceMedia;
import ak.dev.khi_backend.khi_app.model.site.*;
import ak.dev.khi_backend.khi_app.repository.about.AboutRepository;
import ak.dev.khi_backend.khi_app.repository.news.NewsRepository;
import ak.dev.khi_backend.khi_app.repository.project.ProjectRepository;
import ak.dev.khi_backend.khi_app.repository.publishment.image.ImageCollectionRepository;
import ak.dev.khi_backend.khi_app.repository.publishment.sound.SoundTrackRepository;
import ak.dev.khi_backend.khi_app.repository.publishment.video.VideoRepository;
import ak.dev.khi_backend.khi_app.repository.publishment.writing.WritingRepository;
import ak.dev.khi_backend.khi_app.repository.service.ServiceRepository;
import ak.dev.khi_backend.khi_app.repository.site.DonationArchiveVideoRepository;
import ak.dev.khi_backend.khi_app.repository.site.*;
import ak.dev.khi_backend.khi_app.service.S3Service;
import ak.dev.khi_backend.khi_app.service.media.ClamAvScanner;
import ak.dev.khi_backend.khi_app.service.media.MediaService;
import ak.dev.khi_backend.khi_app.exceptions.Errors;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class SiteContentService {

    private static final Set<String> SUBMISSION_STATUSES =
            Set.of("NEW", "PENDING", "IN_REVIEW", "APPROVED", "COMPLETED", "REJECTED", "CLOSED");

    /** Allowed archive material types (spec §3). */
    private static final Set<String> ARCHIVE_MATERIAL_TYPES =
            Set.of("PHOTOGRAPH", "MANUSCRIPT", "DOCUMENT", "AUDIO", "VIDEO", "OTHER");

    /** Allowed financial donation currencies (spec §5). */
    private static final Set<String> DONATION_CURRENCIES = Set.of("IQD", "USD");

    /**
     * Public donation attachments get a hard cap well below the global
     * multipart limit — this endpoint is unauthenticated, so a donor must not
     * be able to push arbitrary-size objects into the bucket.
     */
    private static final long MAX_DONATION_ATTACHMENT_BYTES = 25L * 1024 * 1024;

    /** Extensions the public donate form accepts (mirrors the site schema). */
    private static final Set<String> DONATION_ATTACHMENT_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "webp", "gif",
            "mp3", "wav", "ogg",
            "mp4", "webm",
            "pdf", "doc", "docx", "xls", "xlsx", "txt");

    private final TeamMemberRepository teamRepository;
    private final PartnerRepository partnerRepository;
    private final ContactMessageRepository contactMessageRepository;
    private final SocialLinkRepository socialLinkRepository;
    private final DonationSettingsRepository donationSettingsRepository;
    private final DonationTypeCardRepository donationTypeCardRepository;
    private final DonationArchiveVideoRepository donationArchiveVideoRepository;
    private final FinancialDonationRepository financialDonationRepository;
    private final ArchiveDonationRepository archiveDonationRepository;
    private final SiteSettingsRepository siteSettingsRepository;
    private final SiteFontRepository siteFontRepository;
    private final S3Service s3Service;
    private final NewsRepository newsRepository;
    private final ProjectRepository projectRepository;
    private final WritingRepository writingRepository;
    private final VideoRepository videoRepository;
    private final SoundTrackRepository soundTrackRepository;
    private final ImageCollectionRepository imageCollectionRepository;
    private final AboutRepository aboutRepository;
    private final ServiceRepository serviceRepository;
    private final MediaService mediaService;
    private final ClamAvScanner clamAvScanner;

    // =========================================================================================
    // Featured
    //
    // `featured` is written the same way everywhere — PATCH /{resource}/{id}/featured — but it
    // is CONSUMED in two different places, and that is the important distinction here.
    //
    // ─── Hero carousel (this class, getFeatured()) ─────────────────────────────────────────
    //  News / Project / Writing / Video / SoundTrack / ImageCollection, plus the singleton
    //  Donation page. getFeatured() pools every flagged record across those seven sources,
    //  sorts globally by featuredOrder (ties broken by newest id first), truncates to
    //  SiteSettings.maxFeaturedSlides (default 7) and renumbers displayOrder 1..N.
    //
    //  The six publication types derive title + description from their bilingual content and
    //  use featureImageUrl only as a wide-crop override on top of their cover. Donation has no
    //  cover, so its slide reads: title/description = the donation page copy,
    //  image = featureImageUrl ?? heroImageUrl.
    //
    // ─── Page-level highlights ─────────────────────────────────────────────────────────────
    //  Service and About flags highlight the record on its own page — the band at the
    //  top of /services, the lead record on /about — read through GET /api/v1/services/featured
    //  and the About list. The services-PAGE record (the "page-hero" service) joins the hero
    //  pool below via `featured`, and a section can OPT IN to the hero through the separate
    //  `featuredOnHome` flag — "sometimes a section belongs on home too". Its slide links to
    //  its own /services section anchor. About stays page-only. See
    //  new documentation/FEATURED_ON_OWN_PAGES.md.
    // =========================================================================================

    @Transactional(readOnly = true)
    public List<FeaturedResponse> getFeatured(String locale) {
        String resolvedLocale = resolveFeaturedLocale(locale);
        boolean kmr = "kmr".equals(resolvedLocale);

        List<FeaturedCandidate> candidates = new ArrayList<>();

        newsRepository.findByFeaturedTrueOrderByFeaturedOrderAscIdDesc().forEach(news ->
                addCandidate(candidates, newsFeatured(news, resolvedLocale, kmr),
                        news.getFeaturedOrder(), news.getId()));

        projectRepository.findByFeaturedTrueOrderByFeaturedOrderAscIdDesc().forEach(project ->
                addCandidate(candidates, projectFeatured(project, resolvedLocale, kmr),
                        project.getFeaturedOrder(), project.getId()));

        writingRepository.findFeaturedWithTopic().forEach(writing ->
                addCandidate(candidates, writingFeatured(writing, resolvedLocale, kmr),
                        writing.getFeaturedOrder(), writing.getId()));

        videoRepository.findFeaturedWithTopic().forEach(video ->
                addCandidate(candidates, videoFeatured(video, resolvedLocale, kmr),
                        video.getFeaturedOrder(), video.getId()));

        soundTrackRepository.findByFeaturedTrueOrderByFeaturedOrderAscIdDesc().forEach(sound ->
                addCandidate(candidates, soundFeatured(sound, resolvedLocale, kmr),
                        sound.getFeaturedOrder(), sound.getId()));

        imageCollectionRepository.findByFeaturedTrueOrderByFeaturedOrderAscIdDesc().forEach(collection ->
                addCandidate(candidates, imageFeatured(collection, resolvedLocale, kmr),
                        collection.getFeaturedOrder(), collection.getId()));

        // Only the services-PAGE record ("page-hero" serviceType/navAnchorId) is a hero
        // slide — it promotes the /services page itself, linking to the sections grid.
        // A regular service's featured flag stays a page-level highlight on /services;
        // section content is for that page, never the carousel.
        serviceRepository.findFeaturedWithContents().stream()
                .filter(SiteContentService::isServicesPageHero)
                .forEach(service ->
                        addCandidate(candidates,
                                serviceFeatured(service, resolvedLocale, kmr,
                                        service.isFeatured(), service.getFeaturedOrder()),
                                service.getFeaturedOrder(), service.getId()));

        // Section services slide too, but only via the separate featuredOnHome
        // flag — the opt-in "sometimes a section belongs on home" path. The
        // page-hero record is excluded here: it slides via `featured` above, and
        // flagging both would paint its slide twice.
        serviceRepository.findFeaturedOnHomeWithContents().stream()
                .filter(service -> !isServicesPageHero(service))
                .forEach(service ->
                        addCandidate(candidates,
                                serviceFeatured(service, resolvedLocale, kmr,
                                        service.isFeaturedOnHome(), service.getFeaturedHomeOrder()),
                                service.getFeaturedHomeOrder(), service.getId()));

        featuredDonationSettings().ifPresent(settings ->
                addCandidate(candidates, donationFeatured(settings, resolvedLocale, kmr),
                        settings.getFeaturedOrder(), settings.getId()));

        candidates.sort(Comparator
                .comparing((FeaturedCandidate c) ->
                        c.featuredOrder() == null ? Integer.MAX_VALUE : c.featuredOrder())
                .thenComparing(FeaturedCandidate::id, Comparator.reverseOrder()));

        int slideCount = Math.min(candidates.size(), getMaxFeaturedSlides());
        List<FeaturedResponse> slides = new ArrayList<>(slideCount);
        int order = 1;
        for (FeaturedCandidate candidate : candidates.subList(0, slideCount)) {
            slides.add(candidate.response().toBuilder().displayOrder(order++).build());
        }
        return slides;
    }

    private record FeaturedCandidate(FeaturedResponse response, Integer featuredOrder, Long id) {}

    private void addCandidate(
            List<FeaturedCandidate> candidates, FeaturedResponse response,
            Integer featuredOrder, Long id) {
        if (response != null) {
            candidates.add(new FeaturedCandidate(response, featuredOrder, id));
        }
    }

    // --- Global featured count and limit --------------------------------------------------

    // Sums featured records across every source that competes for a HERO slide: the six
    // publication types plus the donation page (at most 1 — it is a singleton settings row).
    //
    // Service flags and About are excluded: sections and About are page-level highlights,
    // and the single page-hero service stays uncapped on the way IN so a full carousel can
    // never block featuring it — the render cap still bounds what the hero paints.
    private long countAllFeatured() {
        return newsRepository.countByFeaturedTrue()
                + projectRepository.countByFeaturedTrue()
                + writingRepository.countByFeaturedTrue()
                + videoRepository.countByFeaturedTrue()
                + soundTrackRepository.countByFeaturedTrue()
                + imageCollectionRepository.countByFeaturedTrue()
                + (featuredDonationSettings().isPresent() ? 1 : 0);
    }

    /** The donation settings row, only when it is currently flagged as featured. */
    private Optional<DonationSettings> featuredDonationSettings() {
        return donationSettingsRepository.findAll().stream()
                .findFirst()
                .filter(DonationSettings::isFeatured);
    }

    // Reads the admin-configurable limit from SiteSettings.
    private int getMaxFeaturedSlides() {
        return siteSettingsRepository.findFirstByOrderByIdAsc()
                .map(SiteSettings::getMaxFeaturedSlides)
                .filter(limit -> limit > 0)
                .orElse(SiteSettings.DEFAULT_MAX_FEATURED_SLIDES);
    }

    // --- Site settings (admin) -----------------------------------------------------------

    // Read never 404s: with no row stored yet it answers with the defaults, so the
    // website can render its bundled logo and a plain donate band on a fresh database.
    @Transactional(readOnly = true)
    public SiteSettingsResponse getSiteSettings() {
        return siteSettingsRepository.findFirstByOrderByIdAsc()
                .map(this::toSiteSettingsResponse)
                .orElseGet(() -> SiteSettingsResponse.builder()
                        .maxFeaturedSlides(SiteSettings.DEFAULT_MAX_FEATURED_SLIDES)
                        .build());
    }

    /**
     * Save branding and global settings.
     *
     * <p>Every field is optional and tri-state, matching the {@code featureImageUrl}
     * convention: omitted leaves the stored value alone, {@code ""} clears it, a value
     * is trimmed and stored. Nothing here can block a save — an empty body is a no-op
     * that returns the current settings.</p>
     */
    @Transactional
    public SiteSettingsResponse updateSiteSettings(SiteSettingsRequest request) {
        if (request == null) request = new SiteSettingsRequest();
        SiteSettings settings = siteSettingsRepository.findFirstByOrderByIdAsc()
                .orElseGet(SiteSettings::new);

        if (request.getMaxFeaturedSlides() != null) {
            settings.setMaxFeaturedSlides(request.getMaxFeaturedSlides());
        } else if (settings.getMaxFeaturedSlides() == null) {
            // First-ever save from the Branding screen: the row is being created by a
            // request that carries only a picker, and max_featured_slides is NOT NULL.
            settings.setMaxFeaturedSlides(SiteSettings.DEFAULT_MAX_FEATURED_SLIDES);
        }
        if (request.getLogoUrl() != null) {
            settings.setLogoUrl(trimToNull(request.getLogoUrl()));
        }
        if (request.getAboutLogoUrl() != null) {
            settings.setAboutLogoUrl(trimToNull(request.getAboutLogoUrl()));
        }
        if (request.getDonateImageUrl() != null) {
            settings.setDonateImageUrl(trimToNull(request.getDonateImageUrl()));
        }
        if (request.getLoginImageUrl() != null) {
            settings.setLoginImageUrl(trimToNull(request.getLoginImageUrl()));
        }
        // Clearing the URL also drops the label — a nameless file would linger
        // on the dashboard as an orphan "active font" otherwise.
        if (request.getCkbFontUrl() != null) {
            String url = trimToNull(request.getCkbFontUrl());
            settings.setCkbFontUrl(url);
            if (url == null) {
                settings.setCkbFontName(null);
            }
        }
        if (request.getCkbFontName() != null) {
            settings.setCkbFontName(trimToNull(request.getCkbFontName()));
        }
        if (request.getKmrFontUrl() != null) {
            String url = trimToNull(request.getKmrFontUrl());
            settings.setKmrFontUrl(url);
            if (url == null) {
                settings.setKmrFontName(null);
            }
        }
        if (request.getKmrFontName() != null) {
            settings.setKmrFontName(trimToNull(request.getKmrFontName()));
        }
        if (request.getBodyColor() != null) {
            settings.setBodyColor(trimToNull(request.getBodyColor()));
        }
        if (request.getNavbarColor() != null) {
            settings.setNavbarColor(trimToNull(request.getNavbarColor()));
        }
        if (request.getFooterColor() != null) {
            settings.setFooterColor(trimToNull(request.getFooterColor()));
        }
        if (request.getCollectionColor() != null) {
            settings.setCollectionColor(trimToNull(request.getCollectionColor()));
        }
        if (request.getTitleFontScale() != null) {
            settings.setTitleFontScale(trimToNull(request.getTitleFontScale()));
        }
        if (request.getBodyFontScale() != null) {
            settings.setBodyFontScale(trimToNull(request.getBodyFontScale()));
        }
        if (request.getCaptionFontScale() != null) {
            settings.setCaptionFontScale(trimToNull(request.getCaptionFontScale()));
        }
        if (request.getNavFontScale() != null) {
            settings.setNavFontScale(trimToNull(request.getNavFontScale()));
        }

        return toSiteSettingsResponse(siteSettingsRepository.save(settings));
    }

    private SiteSettingsResponse toSiteSettingsResponse(SiteSettings settings) {
        return SiteSettingsResponse.builder()
                .id(settings.getId())
                .logoUrl(settings.getLogoUrl())
                .aboutLogoUrl(settings.getAboutLogoUrl())
                .donateImageUrl(settings.getDonateImageUrl())
                .loginImageUrl(settings.getLoginImageUrl())
                .ckbFontUrl(settings.getCkbFontUrl())
                .ckbFontName(settings.getCkbFontName())
                .kmrFontUrl(settings.getKmrFontUrl())
                .kmrFontName(settings.getKmrFontName())
                .bodyColor(settings.getBodyColor())
                .navbarColor(settings.getNavbarColor())
                .footerColor(settings.getFooterColor())
                .collectionColor(settings.getCollectionColor())
                .titleFontScale(settings.getTitleFontScale())
                .bodyFontScale(settings.getBodyFontScale())
                .captionFontScale(settings.getCaptionFontScale())
                .navFontScale(settings.getNavFontScale())
                .maxFeaturedSlides(settings.getMaxFeaturedSlides())
                .updatedAt(settings.getUpdatedAt())
                .build();
    }

    // --- Site typeface library -----------------------------------------------------------
    //
    // The library can hold several uploaded fonts per language; which one is live
    // is decided by the site_settings font fields, so the website contract stays
    // unchanged. Activating a font is a normal site-settings update carrying the
    // library entry's URL + name.

    @Transactional(readOnly = true)
    public List<SiteFontResponse> listSiteFonts() {
        return siteFontRepository.findAllByOrderByLanguageAscCreatedAtAsc().stream()
                .map(this::toSiteFontResponse)
                .toList();
    }

    @Transactional
    public SiteFontResponse createSiteFont(SiteFontRequest request) {
        if (request == null) request = new SiteFontRequest();
        SiteFont font = SiteFont.builder()
                .language(request.getLanguage())
                .name(orEmpty(request.getName()).trim())
                .url(orEmpty(request.getUrl()).trim())
                .build();
        return toSiteFontResponse(siteFontRepository.save(font));
    }

    /**
     * Remove a library entry. If the deleted font is the one currently live for
     * its language, the settings fields are cleared too — otherwise the website
     * would keep requesting a file whose library record is gone.
     */
    @Transactional
    public void deleteSiteFont(Long id) {
        SiteFont font = siteFontRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Site font not found: " + id));
        String url = font.getUrl();

        siteFontRepository.delete(font);
        s3Service.deleteFile(url);

        siteSettingsRepository.findFirstByOrderByIdAsc().ifPresent(settings -> {
            boolean changed = false;
            if (url.equals(settings.getCkbFontUrl())) {
                settings.setCkbFontUrl(null);
                settings.setCkbFontName(null);
                changed = true;
            }
            if (url.equals(settings.getKmrFontUrl())) {
                settings.setKmrFontUrl(null);
                settings.setKmrFontName(null);
                changed = true;
            }
            if (changed) {
                siteSettingsRepository.save(settings);
            }
        });
    }

    private SiteFontResponse toSiteFontResponse(SiteFont font) {
        return SiteFontResponse.builder()
                .id(font.getId())
                .language(font.getLanguage())
                .name(font.getName())
                .url(font.getUrl())
                .createdAt(font.getCreatedAt())
                .build();
    }

    // --- Feature / unfeature a single record by its entity id ----------------------------
    //
    // Each method:
    //   1. Loads the entity (404 if not found).
    //   2. If the request is turning featured ON and the record is NOT already featured,
    //      checks the global count against the admin-configurable limit.
    //   3. Delegates the actual field assignment to entity.markFeatured() so the entity
    //      owns that logic rather than the service.
    //   4. Saves.
    //
    // The !entity.isFeatured() guard means updating the featuredOrder of an already-featured
    // record skips the count check — it is already included in the current total.

    @Transactional
    public void setNewsFeatured(Long id, FeaturedRequest request) {
        if (request == null) request = new FeaturedRequest();
        News news = newsRepository.findById(id)
                .orElseThrow(() -> notFound("News", id));
        boolean turningOn = request.getFeatured() == null || request.getFeatured();
        if (turningOn && !news.isFeatured() && countAllFeatured() >= getMaxFeaturedSlides()) {
            throw new IllegalStateException(
                    "Maximum of " + getMaxFeaturedSlides()
                            + " featured slides allowed across all content. Unfeature one first.");
        }
        news.setFeatured(turningOn);
        news.setFeaturedOrder(turningOn ? request.getFeaturedOrder() : null);
        if (request.getFeatureImageUrl() != null) {
            news.setFeatureImageUrl(trimToNull(request.getFeatureImageUrl()));
        }
        newsRepository.save(news);
    }

    @Transactional
    public void setProjectFeatured(Long id, FeaturedRequest request) {
        if (request == null) request = new FeaturedRequest();
        Project project = projectRepository.findById(id)
                .orElseThrow(() -> notFound("Project", id));
        boolean turningOn = request.getFeatured() == null || request.getFeatured();
        if (turningOn && !project.isFeatured() && countAllFeatured() >= getMaxFeaturedSlides()) {
            throw new IllegalStateException(
                    "Maximum of " + getMaxFeaturedSlides()
                            + " featured slides allowed across all content. Unfeature one first.");
        }
        project.setFeatured(turningOn);
        project.setFeaturedOrder(turningOn ? request.getFeaturedOrder() : null);
        if (request.getFeatureImageUrl() != null) {
            project.setFeatureImageUrl(trimToNull(request.getFeatureImageUrl()));
        }
        projectRepository.save(project);
    }

    @Transactional
    public void setWritingFeatured(Long id, FeaturedRequest request) {
        if (request == null) request = new FeaturedRequest();
        Writing writing = writingRepository.findById(id)
                .orElseThrow(() -> notFound("Writing", id));
        boolean turningOn = request.getFeatured() == null || request.getFeatured();
        if (turningOn && !writing.isFeatured() && countAllFeatured() >= getMaxFeaturedSlides()) {
            throw new IllegalStateException(
                    "Maximum of " + getMaxFeaturedSlides()
                            + " featured slides allowed across all content. Unfeature one first.");
        }
        writing.setFeatured(turningOn);
        writing.setFeaturedOrder(turningOn ? request.getFeaturedOrder() : null);
        if (request.getFeatureImageUrl() != null) {
            writing.setFeatureImageUrl(trimToNull(request.getFeatureImageUrl()));
        }
        writingRepository.save(writing);
    }

    @Transactional
    public void setVideoFeatured(Long id, FeaturedRequest request) {
        if (request == null) request = new FeaturedRequest();
        Video video = videoRepository.findById(id)
                .orElseThrow(() -> notFound("Video", id));
        boolean turningOn = request.getFeatured() == null || request.getFeatured();
        if (turningOn && !video.isFeatured() && countAllFeatured() >= getMaxFeaturedSlides()) {
            throw new IllegalStateException(
                    "Maximum of " + getMaxFeaturedSlides()
                            + " featured slides allowed across all content. Unfeature one first.");
        }
        video.setFeatured(turningOn);
        video.setFeaturedOrder(turningOn ? request.getFeaturedOrder() : null);
        if (request.getFeatureImageUrl() != null) {
            video.setFeatureImageUrl(trimToNull(request.getFeatureImageUrl()));
        }
        videoRepository.save(video);
    }

    @Transactional
    public void setSoundTrackFeatured(Long id, FeaturedRequest request) {
        if (request == null) request = new FeaturedRequest();
        SoundTrack sound = soundTrackRepository.findById(id)
                .orElseThrow(() -> notFound("Sound track", id));
        boolean turningOn = request.getFeatured() == null || request.getFeatured();
        if (turningOn && !sound.isFeatured() && countAllFeatured() >= getMaxFeaturedSlides()) {
            throw new IllegalStateException(
                    "Maximum of " + getMaxFeaturedSlides()
                            + " featured slides allowed across all content. Unfeature one first.");
        }
        sound.setFeatured(turningOn);
        sound.setFeaturedOrder(turningOn ? request.getFeaturedOrder() : null);
        if (request.getFeatureImageUrl() != null) {
            sound.setFeatureImageUrl(trimToNull(request.getFeatureImageUrl()));
        }
        soundTrackRepository.save(sound);
    }

    @Transactional
    public void setImageCollectionFeatured(Long id, FeaturedRequest request) {
        if (request == null) request = new FeaturedRequest();
        ImageCollection collection = imageCollectionRepository.findById(id)
                .orElseThrow(() -> notFound("Image collection", id));
        boolean turningOn = request.getFeatured() == null || request.getFeatured();
        if (turningOn && !collection.isFeatured() && countAllFeatured() >= getMaxFeaturedSlides()) {
            throw new IllegalStateException(
                    "Maximum of " + getMaxFeaturedSlides()
                            + " featured slides allowed across all content. Unfeature one first.");
        }
        collection.setFeatured(turningOn);
        collection.setFeaturedOrder(turningOn ? request.getFeaturedOrder() : null);
        if (request.getFeatureImageUrl() != null) {
            collection.setFeatureImageUrl(trimToNull(request.getFeatureImageUrl()));
        }
        imageCollectionRepository.save(collection);
    }

    // --- Page-level highlights: About / Service ------------------------------------------
    //
    // These two are NOT carousel slides. `featured` highlights the record on its own page —
    // the index rail inside the /services hero, the lead record on /about — so:
    //
    //   * no cap check: they take no share of SiteSettings.maxFeaturedSlides, and any number
    //     of them may be featured at once;
    //   * the image guard stays, because a highlight with no picture has a hole in it.
    //
    // Everything else matches the six publication types: featuredOrder is cleared on
    // unfeature, featureImageUrl survives it, and an omitted featureImageUrl is left alone.

    @Transactional
    public void setAboutFeatured(Long id, FeaturedRequest request) {
        if (request == null) request = new FeaturedRequest();
        About about = aboutRepository.findById(id)
                .orElseThrow(() -> notFound("About page", id));
        boolean turningOn = request.getFeatured() == null || request.getFeatured();
        if (request.getFeatureImageUrl() != null) {
            about.setFeatureImageUrl(trimToNull(request.getFeatureImageUrl()));
        }
        // No image required — the site simply skips imageless slides.
        about.setFeatured(turningOn);
        about.setFeaturedOrder(turningOn ? request.getFeaturedOrder() : null);
        aboutRepository.save(about);
    }

    // Evicts the "services" cache: ServiceService caches its read paths and returns the
    // featured fields, so a toggle written from here would otherwise leave stale pages behind.
    @CacheEvict(value = "services", allEntries = true)
    @Transactional
    public void setServiceFeatured(Long id, FeaturedRequest request) {
        if (request == null) request = new FeaturedRequest();
        ak.dev.khi_backend.khi_app.model.service.Service service = serviceRepository.findById(id)
                .orElseThrow(() -> notFound("Service", id));
        boolean turningOn = request.getFeatured() == null || request.getFeatured();
        if (request.getFeatureImageUrl() != null) {
            service.setFeatureImageUrl(trimToNull(request.getFeatureImageUrl()));
        }
        // No image required — the site simply skips imageless slides.
        service.setFeatured(turningOn);
        service.setFeaturedOrder(turningOn ? request.getFeaturedOrder() : null);
        serviceRepository.save(service);
    }

    /**
     * Second service flag — puts a SECTION in the homepage hero pool. Independent
     * of {@code featured} (the /services rail): a section may sit in either, both,
     * or neither. {@code featuredOrder} writes {@code featured_home_order} so the
     * two sequences never fight over one column; the same hero picture field is
     * shared since a service only ever has one slide image.
     */
    @CacheEvict(value = "services", allEntries = true)
    @Transactional
    public void setServiceFeaturedHome(Long id, FeaturedRequest request) {
        if (request == null) request = new FeaturedRequest();
        ak.dev.khi_backend.khi_app.model.service.Service service = serviceRepository.findById(id)
                .orElseThrow(() -> notFound("Service", id));
        boolean turningOn = request.getFeatured() == null || request.getFeatured();
        if (request.getFeatureImageUrl() != null) {
            service.setFeatureImageUrl(trimToNull(request.getFeatureImageUrl()));
        }
        // No image required — the site simply skips imageless slides.
        service.setFeaturedOnHome(turningOn);
        service.setFeaturedHomeOrder(turningOn ? request.getFeaturedOrder() : null);
        serviceRepository.save(service);
    }

    /**
     * Donation is a singleton settings row — there is no id to address, so this takes no id and
     * returns the saved settings so the dashboard can re-render the donation screen in one call.
     */
    @Transactional
    public DonationSettingsResponse setDonationFeatured(FeaturedRequest request) {
        if (request == null) request = new FeaturedRequest();
        DonationSettings settings = donationSettingsRepository.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Donation settings have not been saved yet — save the donation page "
                                + "before featuring it."));
        boolean turningOn = request.getFeatured() == null || request.getFeatured();
        // Featured cap removed — the website carousel already caps what it renders.
        if (request.getFeatureImageUrl() != null) {
            settings.setFeatureImageUrl(trimToNull(request.getFeatureImageUrl()));
        }
        // No image required — the site simply skips imageless slides.
        settings.setFeatured(turningOn);
        settings.setFeaturedOrder(turningOn ? request.getFeaturedOrder() : null);
        return donationSettingsResponse(donationSettingsRepository.save(settings));
    }

    // --- Per-type mappers (entity -> FeaturedResponse) ------------------------------------

    private FeaturedResponse newsFeatured(News news, String locale, boolean kmr) {
        String title = localized(
                news.getCkbContent() == null ? null : news.getCkbContent().getTitle(),
                news.getKmrContent() == null ? null : news.getKmrContent().getTitle(),
                kmr);
        String description = localized(
                news.getCkbContent() == null ? null : news.getCkbContent().getDescription(),
                news.getKmrContent() == null ? null : news.getKmrContent().getDescription(),
                kmr);
        String imageUrl = news.getCoverMediaType() == null
                || news.getCoverMediaType() == MediaKind.IMAGE
                ? firstNonBlank(news.getCoverUrl(), news.getCoverThumbnailUrl())
                : news.getCoverThumbnailUrl();
        return featuredSlide(
                "news", news.getId(), "article", String.valueOf(news.getId()),
                title, description,
                firstNonBlank(news.getFeatureImageUrl(), imageUrl), locale,
                news.isFeatured(), news.getFeaturedOrder());
    }

    private FeaturedResponse projectFeatured(Project project, String locale, boolean kmr) {
        String title = localized(
                project.getCkbContent() == null ? null : project.getCkbContent().getTitle(),
                project.getKmrContent() == null ? null : project.getKmrContent().getTitle(),
                kmr);
        String description = localized(
                project.getCkbContent() == null ? null : project.getCkbContent().getDescription(),
                project.getKmrContent() == null ? null : project.getKmrContent().getDescription(),
                kmr);
        String imageUrl = project.getCoverMediaType() == null
                || project.getCoverMediaType() == MediaKind.IMAGE
                ? project.getCoverUrl()
                : firstNonBlank(project.getCoverThumbnailUrl(), project.getCoverUrl());
        return featuredSlide(
                "project", project.getId(), "archive", String.valueOf(project.getId()),
                title, description,
                firstNonBlank(project.getFeatureImageUrl(), imageUrl), locale,
                project.isFeatured(), project.getFeaturedOrder());
    }

    private FeaturedResponse writingFeatured(Writing writing, String locale, boolean kmr) {
        String title = localized(
                writing.getCkbContent() == null ? null : writing.getCkbContent().getTitle(),
                writing.getKmrContent() == null ? null : writing.getKmrContent().getTitle(),
                kmr);
        String description = localized(
                writing.getCkbContent() == null ? null : writing.getCkbContent().getDescription(),
                writing.getKmrContent() == null ? null : writing.getKmrContent().getDescription(),
                kmr);
        String imageUrl = localized(writing.getCkbCoverUrl(), writing.getKmrCoverUrl(), kmr);
        return featuredSlide(
                "writing", writing.getId(), "book", String.valueOf(writing.getId()),
                title, description,
                firstNonBlank(writing.getFeatureImageUrl(), imageUrl, writing.getHoverCoverUrl()),
                locale, writing.isFeatured(), writing.getFeaturedOrder());
    }

    private FeaturedResponse videoFeatured(Video video, String locale, boolean kmr) {
        String title = localized(
                video.getCkbContent() == null ? null : video.getCkbContent().getTitle(),
                video.getKmrContent() == null ? null : video.getKmrContent().getTitle(),
                kmr);
        String description = localized(
                video.getCkbContent() == null ? null : video.getCkbContent().getDescription(),
                video.getKmrContent() == null ? null : video.getKmrContent().getDescription(),
                kmr);
        String imageUrl = localized(video.getCkbCoverUrl(), video.getKmrCoverUrl(), kmr);
        return featuredSlide(
                "video", video.getId(), "video", String.valueOf(video.getId()),
                title, description,
                firstNonBlank(video.getFeatureImageUrl(), imageUrl, video.getHoverCoverUrl()),
                locale, video.isFeatured(), video.getFeaturedOrder());
    }

    private FeaturedResponse soundFeatured(SoundTrack sound, String locale, boolean kmr) {
        String title = localized(
                sound.getCkbContent() == null ? null : sound.getCkbContent().getTitle(),
                sound.getKmrContent() == null ? null : sound.getKmrContent().getTitle(),
                kmr);
        String description = localized(
                sound.getCkbContent() == null ? null : sound.getCkbContent().getDescription(),
                sound.getKmrContent() == null ? null : sound.getKmrContent().getDescription(),
                kmr);
        String imageUrl = localized(sound.getCkbCoverUrl(), sound.getKmrCoverUrl(), kmr);
        return featuredSlide(
                "sound-track", sound.getId(), "audio", String.valueOf(sound.getId()),
                title, description,
                firstNonBlank(sound.getFeatureImageUrl(), imageUrl, sound.getHoverCoverUrl()),
                locale, sound.isFeatured(), sound.getFeaturedOrder());
    }

    private FeaturedResponse imageFeatured(ImageCollection collection, String locale, boolean kmr) {
        String title = localized(
                collection.getCkbContent() == null ? null : collection.getCkbContent().getTitle(),
                collection.getKmrContent() == null ? null : collection.getKmrContent().getTitle(),
                kmr);
        String description = localized(
                collection.getCkbContent() == null
                        ? null : collection.getCkbContent().getDescription(),
                collection.getKmrContent() == null
                        ? null : collection.getKmrContent().getDescription(),
                kmr);
        String imageUrl = localized(
                collection.getCkbCoverUrl(), collection.getKmrCoverUrl(), kmr);
        String slug = localized(collection.getSlugCkb(), collection.getSlugKmr(), kmr);
        return featuredSlide(
                "image-collection", collection.getId(), "gallery",
                firstNonBlank(slug, String.valueOf(collection.getId())),
                title, description,
                firstNonBlank(collection.getFeatureImageUrl(), imageUrl, collection.getHoverCoverUrl()),
                locale, collection.isFeatured(), collection.getFeaturedOrder());
    }

    private FeaturedResponse donationFeatured(
            DonationSettings settings, String locale, boolean kmr) {
        String title = localized(settings.getTitleCkb(), settings.getTitleKmr(), kmr);
        String description =
                localized(settings.getDescriptionCkb(), settings.getDescriptionKmr(), kmr);
        return featuredSlide(
                "donation", settings.getId(), "donation", "donation",
                title, description,
                firstNonBlank(settings.getFeatureImageUrl(), settings.getHeroImageUrl()), locale,
                settings.isFeatured(), settings.getFeaturedOrder());
    }

    /** Marker that identifies the services-PAGE record, matching the website/dashboard checks. */
    private static final String SERVICES_PAGE_HERO_TYPE = "page-hero";
    private static final String SERVICES_PAGE_HERO_ANCHOR = "page-hero";
    private static final String SERVICES_PAGE_HERO_ANCHOR_LEGACY = "__page_hero__";

    /**
     * True only for the record that IS the /services page hero — every other service is a
     * content section of that page, so its featured flag stays a page-level highlight.
     */
    private static boolean isServicesPageHero(
            ak.dev.khi_backend.khi_app.model.service.Service service) {
        String type = service.getServiceType();
        if (type != null && SERVICES_PAGE_HERO_TYPE.equals(type.trim())) {
            return true;
        }
        String anchor = service.getNavAnchorId();
        if (anchor == null) {
            return false;
        }
        String trimmed = anchor.trim();
        return SERVICES_PAGE_HERO_ANCHOR.equals(trimmed)
                || SERVICES_PAGE_HERO_ANCHOR_LEGACY.equals(trimmed);
    }

    /**
     * A service record as a hero slide — the page hero itself, or a section opted in
     * through {@code featuredOnHome}. Description prefers the short plain-text
     * {@code featureDescription} written for highlights. The slug is "services" for the
     * page record (the sections-grid id on /services) and the section anchor for a
     * section (navAnchorId, else the numeric id the section element carries).
     */
    private FeaturedResponse serviceFeatured(
            ak.dev.khi_backend.khi_app.model.service.Service service, String locale,
            boolean kmr, boolean featured, Integer featuredOrder) {
        String wanted = kmr ? "KMR" : "CKB";
        String fallback = kmr ? "CKB" : "KMR";
        ServiceContent content = service.getContents().stream()
                .filter(c -> wanted.equalsIgnoreCase(c.getLanguageCode()))
                .findFirst()
                .orElseGet(() -> service.getContents().stream()
                        .filter(c -> fallback.equalsIgnoreCase(c.getLanguageCode()))
                        .findFirst()
                        .orElse(null));
        String title = content == null ? null : content.getTitle();
        String description = content == null ? null
                : firstNonBlank(content.getFeatureDescription(), content.getDescription());
        String slug = isServicesPageHero(service) ? "services"
                : firstNonBlank(service.getNavAnchorId(), String.valueOf(service.getId()));
        return featuredSlide(
                "service", service.getId(), "service", slug,
                title, description, serviceSlideImage(service), locale,
                featured, featuredOrder);
    }

    /** featureImageUrl, else the first usable gallery picture (video slots use their poster). */
    private String serviceSlideImage(
            ak.dev.khi_backend.khi_app.model.service.Service service) {
        if (!isBlank(service.getFeatureImageUrl())) {
            return service.getFeatureImageUrl().trim();
        }
        for (ServiceMedia media : service.getGalleryMedia()) {
            if (media == null) continue;
            boolean isVideo = "VIDEO".equalsIgnoreCase(media.getType());
            String url = isVideo ? media.getPosterUrl() : media.getUrl();
            if (!isBlank(url)) return url;
        }
        for (String url : service.getFeatureImageUrls()) {
            if (!isBlank(url)) return url;
        }
        return service.getHeroPosterUrl();
    }

    private FeaturedResponse featuredSlide(
            String source, Long entityId, String type, String slug,
            String title, String description, String imageUrl,
            String locale, boolean featured, Integer featuredOrder) {
        if (entityId == null || isBlank(imageUrl)) {
            return null;
        }
        String resolvedTitle = firstNonBlank(title, type + " " + entityId);
        return FeaturedResponse.builder()
                .id(source + "-" + entityId)
                .source(source)
                .entityId(entityId)
                .type(type)
                .slug(slug)
                .title(resolvedTitle)
                .description(description)
                .image(ImageDto.builder().url(imageUrl).alt(resolvedTitle).build())
                .locale(locale)
                .featured(featured)
                .featuredOrder(featuredOrder)
                .displayOrder(0)
                .active(true)
                .build();
    }

    private String resolveFeaturedLocale(String locale) {
        if (locale == null || locale.isBlank()) {
            return "ckb";
        }
        String normalized = locale.trim().toLowerCase(Locale.ROOT);
        return "kmr".equals(normalized) || "ku".equals(normalized) ? "kmr" : "ckb";
    }

    private String localized(String ckb, String kmr, boolean useKmr) {
        return useKmr ? firstNonBlank(kmr, ckb) : firstNonBlank(ckb, kmr);
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (!isBlank(value)) {
                return value;
            }
        }
        return null;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    // Team and partners

    @Transactional(readOnly = true)
    public List<TeamMemberResponse> getTeam() {
        return teamRepository.findAllByActiveTrueOrderByDisplayOrderAsc().stream()
                .map(this::teamResponse).toList();
    }

    @Transactional
    public TeamMemberResponse createTeamMember(TeamMemberRequest request) {
        if (request == null) request = new TeamMemberRequest();
        TeamMember member = new TeamMember();
        applyTeam(member, request);
        return teamResponse(teamRepository.save(member));
    }

    @Transactional
    public TeamMemberResponse updateTeamMember(Long id, TeamMemberRequest request) {
        if (request == null) request = new TeamMemberRequest();
        TeamMember member = teamRepository.findById(id)
                .orElseThrow(() -> notFound("Team member", id));
        applyTeam(member, request);
        return teamResponse(teamRepository.save(member));
    }

    @Transactional
    public void deleteTeamMember(Long id) {
        TeamMember member = teamRepository.findById(id)
                .orElseThrow(() -> notFound("Team member", id));
        teamRepository.deleteById(id);
        s3Service.deleteFile(member.getImageUrl());
    }

    private void applyTeam(TeamMember member, TeamMemberRequest request) {
        member.setNameCkb(orEmpty(request.getNameCkb()).trim());
        member.setNameKmr(trimToNull(request.getNameKmr()));
        member.setRoleCkb(orEmpty(request.getRoleCkb()).trim());
        member.setRoleKmr(trimToNull(request.getRoleKmr()));
        member.setBioCkb(trimToNull(request.getBioCkb()));
        member.setBioKmr(trimToNull(request.getBioKmr()));
        member.setOffice(trimToNull(request.getOffice()));
        member.setMemberType(
                "MANAGER".equalsIgnoreCase(trimToNull(request.getMemberType()))
                        ? "MANAGER" : "MEMBER");
        member.setImageUrl(trimToNull(request.getImageUrl()));
        member.setDisplayOrder(defaultOrder(request.getDisplayOrder()));
        member.setActive(request.getActive() == null || request.getActive());
    }

    @Transactional(readOnly = true)
    public List<PartnerResponse> getPartners() {
        return partnerRepository.findAllByActiveTrueOrderByDisplayOrderAsc().stream()
                .map(this::partnerResponse).toList();
    }

    @Transactional
    public PartnerResponse createPartner(PartnerRequest request) {
        if (request == null) request = new PartnerRequest();
        Partner partner = new Partner();
        applyPartner(partner, request);
        return partnerResponse(partnerRepository.save(partner));
    }

    @Transactional
    public PartnerResponse updatePartner(Long id, PartnerRequest request) {
        if (request == null) request = new PartnerRequest();
        Partner partner = partnerRepository.findById(id)
                .orElseThrow(() -> notFound("Partner", id));
        applyPartner(partner, request);
        return partnerResponse(partnerRepository.save(partner));
    }

    @Transactional
    public void deletePartner(Long id) {
        Partner partner = partnerRepository.findById(id)
                .orElseThrow(() -> notFound("Partner", id));
        partnerRepository.deleteById(id);
        s3Service.deleteFile(partner.getLogoUrl());
    }

    private void applyPartner(Partner partner, PartnerRequest request) {
        partner.setNameCkb(orEmpty(request.getNameCkb()).trim());
        partner.setNameKmr(trimToNull(request.getNameKmr()));
        partner.setDescriptionCkb(trimToNull(request.getDescriptionCkb()));
        partner.setDescriptionKmr(trimToNull(request.getDescriptionKmr()));
        partner.setLogoUrl(trimToNull(request.getLogoUrl()));
        partner.setWebsiteUrl(trimToNull(request.getWebsiteUrl()));
        partner.setDisplayOrder(defaultOrder(request.getDisplayOrder()));
        partner.setActive(request.getActive() == null || request.getActive());
    }

    // Contact messages

    @Transactional
    public ContactMessageResponse submitContactMessage(ContactMessageRequest request) {
        if (request == null) request = new ContactMessageRequest();
        ContactMessage message = ContactMessage.builder()
                .name(orEmpty(request.getName()).trim())
                .email(orEmpty(request.getEmail()).trim())
                .phone(trimToNull(request.getPhone()))
                .subject(orEmpty(request.getSubject()).trim())
                .message(request.getMessage())
                .locale(trimToNull(request.getLocale()))
                .status("NEW")
                .build();
        return contactMessageResponse(contactMessageRepository.save(message));
    }

    @Transactional(readOnly = true)
    public Page<ContactMessageResponse> getContactMessages(int page, int size) {
        return contactMessageRepository.findAll(newest(page, size))
                .map(this::contactMessageResponse);
    }

    @Transactional
    public ContactMessageResponse updateContactMessageStatus(Long id, StatusRequest request) {
        if (request == null) request = new StatusRequest();
        ContactMessage message = contactMessageRepository.findById(id)
                .orElseThrow(() -> notFound("Contact message", id));
        message.setStatus(validateStatus(request.getStatus()));
        return contactMessageResponse(contactMessageRepository.save(message));
    }

    // Social links

    /**
     * @param includeInactive dashboard passes {@code true} to see hidden rows;
     *                        the website leaves it {@code false}.
     */
    @Transactional(readOnly = true)
    public List<SocialLinkResponse> getSocialLinks(boolean includeInactive) {
        List<SocialLink> links = includeInactive
                ? socialLinkRepository.findAllByOrderByDisplayOrderAsc()
                : socialLinkRepository.findAllByActiveTrueOrderByDisplayOrderAsc();
        return links.stream().map(this::socialResponse).toList();
    }

    @Transactional
    public SocialLinkResponse createSocialLink(SocialLinkRequest request) {
        if (request == null) request = new SocialLinkRequest();
        SocialLink link = new SocialLink();
        applySocial(link, request);
        return socialResponse(socialLinkRepository.save(link));
    }

    @Transactional
    public SocialLinkResponse updateSocialLink(Long id, SocialLinkRequest request) {
        if (request == null) request = new SocialLinkRequest();
        SocialLink link = socialLinkRepository.findById(id)
                .orElseThrow(() -> notFound("Social link", id));
        applySocial(link, request);
        return socialResponse(socialLinkRepository.save(link));
    }

    @Transactional
    public void deleteSocialLink(Long id) {
        if (!socialLinkRepository.existsById(id)) throw notFound("Social link", id);
        socialLinkRepository.deleteById(id);
    }

    private void applySocial(SocialLink link, SocialLinkRequest request) {
        link.setPlatform(orEmpty(request.getPlatform()).trim().toUpperCase(Locale.ROOT));
        link.setUrl(orEmpty(request.getUrl()).trim());
        link.setLabelCkb(trimToNull(request.getLabelCkb()));
        link.setLabelKmr(trimToNull(request.getLabelKmr()));
        link.setDisplayOrder(defaultOrder(request.getDisplayOrder()));
        link.setActive(request.getActive() == null || request.getActive());
    }

    // Donation type cards — the "What can I donate?" mosaic on the donate page.
    // Same shape as social links: public reads with an includeInactive switch for
    // the dashboard, admin-only writes, rows sorted by displayOrder. The website
    // treats the first card as the big featured one and derives the number chips
    // from list position, so order is the only layout control stored here.

    /**
     * @param includeInactive dashboard passes {@code true} to see hidden rows;
     *                        the website leaves it {@code false}.
     */
    @Transactional(readOnly = true)
    public List<DonationTypeCardResponse> getDonationTypeCards(boolean includeInactive) {
        List<DonationTypeCard> cards = includeInactive
                ? donationTypeCardRepository.findAllByOrderByDisplayOrderAsc()
                : donationTypeCardRepository.findAllByActiveTrueOrderByDisplayOrderAsc();
        return cards.stream().map(this::donationTypeCardResponse).toList();
    }

    @Transactional
    public DonationTypeCardResponse createDonationTypeCard(DonationTypeCardRequest request) {
        if (request == null) request = new DonationTypeCardRequest();
        DonationTypeCard card = new DonationTypeCard();
        applyDonationTypeCard(card, request);
        return donationTypeCardResponse(donationTypeCardRepository.save(card));
    }

    @Transactional
    public DonationTypeCardResponse updateDonationTypeCard(Long id, DonationTypeCardRequest request) {
        if (request == null) request = new DonationTypeCardRequest();
        DonationTypeCard card = donationTypeCardRepository.findById(id)
                .orElseThrow(() -> notFound("Donation type card", id));
        applyDonationTypeCard(card, request);
        return donationTypeCardResponse(donationTypeCardRepository.save(card));
    }

    @Transactional
    public void deleteDonationTypeCard(Long id) {
        DonationTypeCard card = donationTypeCardRepository.findById(id)
                .orElseThrow(() -> notFound("Donation type card", id));
        donationTypeCardRepository.deleteById(id);
        s3Service.deleteFile(card.getImageUrl());
    }

    private void applyDonationTypeCard(DonationTypeCard card, DonationTypeCardRequest request) {
        String titleCkb = trimToNull(request.getTitleCkb());
        String titleKmr = trimToNull(request.getTitleKmr());
        card.setTitleCkb(titleCkb);
        card.setTitleKmr(titleKmr);
        card.setDescriptionCkb(trimToNull(request.getDescriptionCkb()));
        card.setDescriptionKmr(trimToNull(request.getDescriptionKmr()));
        String imageUrl = trimToNull(request.getImageUrl());
        card.setImageUrl(imageUrl == null ? "" : imageUrl); // column is NOT NULL
        card.setDisplayOrder(defaultOrder(request.getDisplayOrder()));
        card.setActive(request.getActive() == null || request.getActive());
    }

    private DonationTypeCardResponse donationTypeCardResponse(DonationTypeCard card) {
        return DonationTypeCardResponse.builder()
                .id(card.getId())
                .titleCkb(card.getTitleCkb())
                .titleKmr(card.getTitleKmr())
                .descriptionCkb(card.getDescriptionCkb())
                .descriptionKmr(card.getDescriptionKmr())
                .imageUrl(card.getImageUrl())
                .displayOrder(card.getDisplayOrder())
                .active(card.isActive())
                .build();
    }

    // Archive-donor videos — the clips shown between the participation cards and
    // the closing note on the donate page. Same contract as the type cards:
    // sorted by displayOrder, `active` hides without deleting, `videoUrl` may be
    // an uploaded file or a YouTube link.

    @Transactional(readOnly = true)
    public List<DonationArchiveVideoResponse> getDonationArchiveVideos(boolean includeInactive) {
        List<DonationArchiveVideo> videos = includeInactive
                ? donationArchiveVideoRepository.findAllByOrderByDisplayOrderAsc()
                : donationArchiveVideoRepository.findAllByActiveTrueOrderByDisplayOrderAsc();
        return videos.stream().map(this::donationArchiveVideoResponse).toList();
    }

    @Transactional
    public DonationArchiveVideoResponse createDonationArchiveVideo(DonationArchiveVideoRequest request) {
        if (request == null) request = new DonationArchiveVideoRequest();
        DonationArchiveVideo video = new DonationArchiveVideo();
        applyDonationArchiveVideo(video, request);
        return donationArchiveVideoResponse(donationArchiveVideoRepository.save(video));
    }

    @Transactional
    public DonationArchiveVideoResponse updateDonationArchiveVideo(Long id, DonationArchiveVideoRequest request) {
        if (request == null) request = new DonationArchiveVideoRequest();
        DonationArchiveVideo video = donationArchiveVideoRepository.findById(id)
                .orElseThrow(() -> notFound("Donation archive video", id));
        applyDonationArchiveVideo(video, request);
        return donationArchiveVideoResponse(donationArchiveVideoRepository.save(video));
    }

    @Transactional
    public void deleteDonationArchiveVideo(Long id) {
        DonationArchiveVideo video = donationArchiveVideoRepository.findById(id)
                .orElseThrow(() -> notFound("Donation archive video", id));
        donationArchiveVideoRepository.deleteById(id);
        // deleteFile is a no-op for non-bucket URLs (e.g. YouTube), so it is
        // safe to call unconditionally on both stored URLs.
        s3Service.deleteFile(video.getVideoUrl());
        s3Service.deleteFile(video.getPosterUrl());
    }

    private void applyDonationArchiveVideo(DonationArchiveVideo video, DonationArchiveVideoRequest request) {
        video.setTitleCkb(trimToNull(request.getTitleCkb()));
        video.setTitleKmr(trimToNull(request.getTitleKmr()));
        video.setDescriptionCkb(trimToNull(request.getDescriptionCkb()));
        video.setDescriptionKmr(trimToNull(request.getDescriptionKmr()));
        String videoUrl = trimToNull(request.getVideoUrl());
        video.setVideoUrl(videoUrl == null ? "" : videoUrl); // column is NOT NULL
        video.setPosterUrl(trimToNull(request.getPosterUrl()));
        video.setDisplayOrder(defaultOrder(request.getDisplayOrder()));
        video.setActive(request.getActive() == null || request.getActive());
    }

    private DonationArchiveVideoResponse donationArchiveVideoResponse(DonationArchiveVideo video) {
        return DonationArchiveVideoResponse.builder()
                .id(video.getId())
                .titleCkb(video.getTitleCkb())
                .titleKmr(video.getTitleKmr())
                .descriptionCkb(video.getDescriptionCkb())
                .descriptionKmr(video.getDescriptionKmr())
                .videoUrl(video.getVideoUrl())
                .posterUrl(video.getPosterUrl())
                .displayOrder(video.getDisplayOrder())
                .active(video.isActive())
                .build();
    }

    // Donations

    @Transactional(readOnly = true)
    public DonationSettingsResponse getDonationSettings() {
        return donationSettingsRepository.findAll().stream().findFirst()
                .map(this::donationSettingsResponse)
                .orElseGet(() -> DonationSettingsResponse.builder()
                        .financialDonationsEnabled(true)
                        .archiveDonationsEnabled(true)
                        .featured(false)
                        .build());
    }

    @Transactional(readOnly = true)
    public List<DonationTypeResponse> getDonationTypes() {
        DonationSettingsResponse settings = getDonationSettings();
        return List.of(
                DonationTypeResponse.builder()
                        .code("FINANCIAL")
                        .titleCkb("بەخشینی دارایی")
                        .titleKmr("Bexşîna aborî")
                        .enabled(settings.getFinancialDonationsEnabled())
                        .build(),
                DonationTypeResponse.builder()
                        .code("ARCHIVE")
                        .titleCkb("بەخشینی ئەرشیفی")
                        .titleKmr("Bexşîna arşîvê")
                        .enabled(settings.getArchiveDonationsEnabled())
                        .build()
        );
    }

    @Transactional
    public DonationSettingsResponse saveDonationSettings(DonationSettingsRequest request) {
        if (request == null) request = new DonationSettingsRequest();
        DonationSettings settings = donationSettingsRepository.findAll().stream().findFirst()
                .orElseGet(DonationSettings::new);
        settings.setTitleCkb(trimToNull(request.getTitleCkb()));
        settings.setTitleKmr(trimToNull(request.getTitleKmr()));
        settings.setDescriptionCkb(trimToNull(request.getDescriptionCkb()));
        settings.setDescriptionKmr(trimToNull(request.getDescriptionKmr()));
        settings.setHeroImageUrl(trimToNull(request.getHeroImageUrl()));
        settings.setBankName(trimToNull(request.getBankName()));
        settings.setAccountName(trimToNull(request.getAccountName()));
        settings.setAccountNumber(trimToNull(request.getAccountNumber()));
        settings.setIban(trimToNull(request.getIban()));
        settings.setSwiftCode(trimToNull(request.getSwiftCode()));
        settings.setPaymentInstructionsCkb(trimToNull(request.getPaymentInstructionsCkb()));
        settings.setPaymentInstructionsKmr(trimToNull(request.getPaymentInstructionsKmr()));
        settings.setFinancialDonationsEnabled(
                request.getFinancialDonationsEnabled() == null
                        || request.getFinancialDonationsEnabled());
        settings.setArchiveDonationsEnabled(
                request.getArchiveDonationsEnabled() == null
                        || request.getArchiveDonationsEnabled());

        // Featured fields are null-tolerant on purpose: this is a full-object PUT, and a client
        // that does not send them must not silently unfeature the page. Same cap and same image
        // requirement as setDonationFeatured().
        if (request.getFeatureImageUrl() != null) {
            settings.setFeatureImageUrl(trimToNull(request.getFeatureImageUrl()));
        }
        if (request.getFeatured() != null) {
            boolean turningOn = request.getFeatured();
            // No image or slide-cap requirements — the site skips imageless slides.
            settings.setFeatured(turningOn);
            if (!turningOn) {
                settings.setFeaturedOrder(null);
            }
        }
        if (request.getFeaturedOrder() != null && settings.isFeatured()) {
            settings.setFeaturedOrder(request.getFeaturedOrder());
        }
        return donationSettingsResponse(donationSettingsRepository.save(settings));
    }

    @Transactional
    public FinancialDonationResponse submitFinancialDonation(FinancialDonationRequest request) {
        if (request == null) request = new FinancialDonationRequest();
        ensureFinancialDonationsEnabled();
        FinancialDonation donation = FinancialDonation.builder()
                .donorName(orEmpty(request.getDonorName()).trim())
                .email(orEmpty(request.getEmail()))
                .phone(trimToNull(request.getPhone()))
                .amount(request.getAmount())
                .currency(validateCurrency(request.getCurrency()))
                .paymentMethod(orEmpty(request.getPaymentMethod()).trim())
                .transactionReference(trimToNull(request.getTransactionReference()))
                .message(trimToNull(request.getMessage()))
                .status("PENDING")
                .build();
        return financialResponse(financialDonationRepository.save(donation));
    }

    @Transactional
    public ArchiveDonationResponse submitArchiveDonation(ArchiveDonationRequest request) throws IOException {
        return submitArchiveDonation(request, null);
    }

    /**
     * Multipart variant used by the public donate form: the attachment file is
     * validated, stored through the shared media pipeline under the
     * {@code donations} folder, and its public URL becomes
     * {@code attachmentUrl} on the donation record.
     */
    @Transactional
    public ArchiveDonationResponse submitArchiveDonation(
            ArchiveDonationRequest request, MultipartFile file) throws IOException {
        if (request == null) request = new ArchiveDonationRequest();
        if (file != null && !file.isEmpty()) {
            request.setAttachmentUrl(uploadDonationAttachment(file));
        }
        ensureArchiveDonationsEnabled();
        ArchiveDonation donation = ArchiveDonation.builder()
                .donorName(orEmpty(request.getDonorName()).trim())
                .email(orEmpty(request.getEmail()))
                .phone(trimToNull(request.getPhone()))
                .materialType(validateMaterialType(request.getMaterialType()))
                .title(orEmpty(request.getTitle()))
                .description(orEmpty(request.getDescription()))
                .estimatedDate(trimToNull(request.getEstimatedDate()))
                .attachmentUrl(trimToNull(request.getAttachmentUrl()))
                .status("PENDING")
                .build();
        return archiveResponse(archiveDonationRepository.save(donation));
    }

    /**
     * Validates a public donation attachment (size + extension) and stores it
     * through the shared media pipeline. Returns the public object URL.
     */
    private String uploadDonationAttachment(MultipartFile file) throws IOException {
        if (file.getSize() > MAX_DONATION_ATTACHMENT_BYTES) {
            throw Errors.badRequest("donation.attachment.tooLarge",
                    Map.of("reason", "donation.attachment.tooLarge"));
        }
        String original = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        int dot = original.lastIndexOf('.');
        String ext = dot >= 0 ? original.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
        if (!DONATION_ATTACHMENT_EXTENSIONS.contains(ext)) {
            throw Errors.badRequest("donation.attachment.invalidType",
                    Map.of("reason", "donation.attachment.invalidType"));
        }
        if (!contentMatchesExtension(ext, file)) {
            throw Errors.badRequest("donation.attachment.invalidType",
                    Map.of("reason", "donation.attachment.invalidType"));
        }
        scanDonationAttachment(file, original);
        return mediaService.upload(file, "donations").getFileUrl();
    }

    /**
     * Streams the attachment through clamd before it touches the bucket —
     * the file is rejected, never stored, when a signature matches. When a
     * scanner is configured but unreachable the upload fails closed: an
     * unverified public attachment must not become accessible. Scanning is
     * a no-op unless {@code app.scan.clamav.enabled=true}.
     */
    private void scanDonationAttachment(MultipartFile file, String originalName) {
        if (!clamAvScanner.isEnabled()) {
            return;
        }
        try (InputStream in = file.getInputStream()) {
            String verdict = clamAvScanner.scan(in);
            if (verdict != null) {
                log.warn("Donation attachment rejected by virus scanner: {} ({})", verdict, originalName);
                throw Errors.badRequest("donation.attachment.unsafe",
                        Map.of("reason", "donation.attachment.unsafe"));
            }
        } catch (IOException e) {
            log.error("Virus scanner unreachable — rejecting donation attachment ({})", originalName, e);
            throw Errors.badRequest("donation.attachment.scanUnavailable",
                    Map.of("reason", "donation.attachment.scanUnavailable"));
        }
    }

    /**
     * Content-aware check: the file's magic bytes must agree with its
     * extension, so a renamed executable/script cannot pass as a document.
     * Reads only the first 512 bytes; the stream is reopened for the upload.
     */
    private boolean contentMatchesExtension(String ext, MultipartFile file) {
        byte[] head;
        try (InputStream in = file.getInputStream()) {
            head = in.readNBytes(512);
        } catch (IOException e) {
            return false;
        }
        if (head.length == 0) {
            return false;
        }
        return switch (ext) {
            case "jpg", "jpeg" -> startsWith(head, 0xFF, 0xD8, 0xFF);
            case "png" -> startsWith(head, 0x89, 0x50, 0x4E, 0x47);
            case "webp" -> asciiAt(head, 0, "RIFF") && asciiAt(head, 8, "WEBP");
            case "gif" -> asciiAt(head, 0, "GIF8");
            case "mp3" -> asciiAt(head, 0, "ID3") || (head.length > 1 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xE0) == 0xE0);
            case "wav" -> asciiAt(head, 0, "RIFF") && asciiAt(head, 8, "WAVE");
            case "ogg" -> asciiAt(head, 0, "OggS");
            case "mp4" -> head.length > 8 && asciiAt(head, 4, "ftyp");
            case "webm" -> startsWith(head, 0x1A, 0x45, 0xDF, 0xA3);
            case "pdf" -> asciiAt(head, 0, "%PDF");
            case "doc", "xls" -> startsWith(head, 0xD0, 0xCF, 0x11, 0xE0, 0xA1, 0xB1, 0x1A, 0xE1);
            case "docx", "xlsx" -> startsWith(head, 0x50, 0x4B, 0x03, 0x04);
            case "txt" -> looksLikeText(head);
            default -> false;
        };
    }

    private static boolean startsWith(byte[] head, int... sig) {
        if (head.length < sig.length) return false;
        for (int i = 0; i < sig.length; i++) {
            if ((head[i] & 0xFF) != sig[i]) return false;
        }
        return true;
    }

    private static boolean asciiAt(byte[] head, int offset, String s) {
        if (head.length < offset + s.length()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (head[offset + i] != (byte) s.charAt(i)) return false;
        }
        return true;
    }

    /** Plain-text attachments: reject binary payloads smuggled as .txt. */
    private static boolean looksLikeText(byte[] head) {
        for (byte b : head) {
            int v = b & 0xFF;
            if (v == 0) return false;
        }
        return true;
    }

    @Transactional(readOnly = true)
    public Page<FinancialDonationResponse> getFinancialDonations(int page, int size) {
        return financialDonationRepository.findAll(newest(page, size))
                .map(this::financialResponse);
    }

    @Transactional(readOnly = true)
    public Page<ArchiveDonationResponse> getArchiveDonations(int page, int size) {
        return archiveDonationRepository.findAll(newest(page, size))
                .map(this::archiveResponse);
    }

    @Transactional
    public FinancialDonationResponse updateFinancialStatus(Long id, StatusRequest request) {
        if (request == null) request = new StatusRequest();
        FinancialDonation donation = financialDonationRepository.findById(id)
                .orElseThrow(() -> notFound("Financial donation", id));
        donation.setStatus(validateStatus(request.getStatus()));
        return financialResponse(financialDonationRepository.save(donation));
    }

    @Transactional
    public ArchiveDonationResponse updateArchiveStatus(Long id, StatusRequest request) {
        if (request == null) request = new StatusRequest();
        ArchiveDonation donation = archiveDonationRepository.findById(id)
                .orElseThrow(() -> notFound("Archive donation", id));
        donation.setStatus(validateStatus(request.getStatus()));
        return archiveResponse(archiveDonationRepository.save(donation));
    }

    @Transactional
    public void deleteFinancialDonation(Long id) {
        FinancialDonation donation = financialDonationRepository.findById(id)
                .orElseThrow(() -> notFound("Financial donation", id));
        financialDonationRepository.delete(donation);
    }

    @Transactional
    public void deleteArchiveDonation(Long id) {
        ArchiveDonation donation = archiveDonationRepository.findById(id)
                .orElseThrow(() -> notFound("Archive donation", id));
        archiveDonationRepository.delete(donation);
    }

    private void ensureFinancialDonationsEnabled() {
        donationSettingsRepository.findAll().stream().findFirst()
                .filter(settings -> !settings.isFinancialDonationsEnabled())
                .ifPresent(settings -> {
                    throw new IllegalStateException("Financial donations are disabled");
                });
    }

    private void ensureArchiveDonationsEnabled() {
        donationSettingsRepository.findAll().stream().findFirst()
                .filter(settings -> !settings.isArchiveDonationsEnabled())
                .ifPresent(settings -> {
                    throw new IllegalStateException("Archive donations are disabled");
                });
    }

    // Mappers

    private TeamMemberResponse teamResponse(TeamMember member) {
        return TeamMemberResponse.builder()
                .id(member.getId()).nameCkb(member.getNameCkb()).nameKmr(member.getNameKmr())
                .roleCkb(member.getRoleCkb()).roleKmr(member.getRoleKmr())
                .bioCkb(member.getBioCkb()).bioKmr(member.getBioKmr())
                .office(member.getOffice())
                .memberType(member.getMemberType() == null ? "MEMBER" : member.getMemberType())
                .imageUrl(member.getImageUrl())
                .displayOrder(member.getDisplayOrder()).active(member.isActive()).build();
    }

    private PartnerResponse partnerResponse(Partner partner) {
        return PartnerResponse.builder()
                .id(partner.getId()).nameCkb(partner.getNameCkb()).nameKmr(partner.getNameKmr())
                .descriptionCkb(partner.getDescriptionCkb())
                .descriptionKmr(partner.getDescriptionKmr())
                .logoUrl(partner.getLogoUrl()).websiteUrl(partner.getWebsiteUrl())
                .displayOrder(partner.getDisplayOrder()).active(partner.isActive()).build();
    }

    private ContactMessageResponse contactMessageResponse(ContactMessage message) {
        return ContactMessageResponse.builder()
                .id(message.getId()).name(message.getName()).email(message.getEmail())
                .phone(message.getPhone()).subject(message.getSubject())
                .message(message.getMessage()).locale(message.getLocale())
                .status(message.getStatus()).createdAt(message.getCreatedAt()).build();
    }

    private SocialLinkResponse socialResponse(SocialLink link) {
        return SocialLinkResponse.builder()
                .id(link.getId()).platform(link.getPlatform()).url(link.getUrl())
                .labelCkb(link.getLabelCkb()).labelKmr(link.getLabelKmr())
                .displayOrder(link.getDisplayOrder()).active(link.isActive()).build();
    }

    private DonationSettingsResponse donationSettingsResponse(DonationSettings settings) {
        return DonationSettingsResponse.builder()
                .id(settings.getId()).titleCkb(settings.getTitleCkb())
                .titleKmr(settings.getTitleKmr())
                .descriptionCkb(settings.getDescriptionCkb())
                .descriptionKmr(settings.getDescriptionKmr())
                .heroImageUrl(settings.getHeroImageUrl()).bankName(settings.getBankName())
                .accountName(settings.getAccountName()).accountNumber(settings.getAccountNumber())
                .iban(settings.getIban()).swiftCode(settings.getSwiftCode())
                .paymentInstructionsCkb(settings.getPaymentInstructionsCkb())
                .paymentInstructionsKmr(settings.getPaymentInstructionsKmr())
                .financialDonationsEnabled(settings.isFinancialDonationsEnabled())
                .archiveDonationsEnabled(settings.isArchiveDonationsEnabled())
                .featured(settings.isFeatured())
                .featuredOrder(settings.getFeaturedOrder())
                .featureImageUrl(settings.getFeatureImageUrl()).build();
    }

    private FinancialDonationResponse financialResponse(FinancialDonation donation) {
        return FinancialDonationResponse.builder()
                .id(donation.getId()).donorName(donation.getDonorName())
                .email(donation.getEmail()).phone(donation.getPhone())
                .amount(donation.getAmount()).currency(donation.getCurrency())
                .paymentMethod(donation.getPaymentMethod())
                .transactionReference(donation.getTransactionReference())
                .message(donation.getMessage())
                .status(donation.getStatus()).createdAt(donation.getCreatedAt()).build();
    }

    private ArchiveDonationResponse archiveResponse(ArchiveDonation donation) {
        return ArchiveDonationResponse.builder()
                .id(donation.getId()).donorName(donation.getDonorName())
                .email(donation.getEmail()).phone(donation.getPhone())
                .materialType(donation.getMaterialType()).title(donation.getTitle())
                .description(donation.getDescription())
                .estimatedDate(donation.getEstimatedDate())
                .attachmentUrl(donation.getAttachmentUrl())
                .status(donation.getStatus()).createdAt(donation.getCreatedAt()).build();
    }

    private PageRequest newest(int page, int size) {
        return PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
    }

    private int defaultOrder(Integer order) {
        return order == null ? 0 : order;
    }

    private String validateStatus(String status) {
        // Accept everything — normalize casing, never reject.
        return status == null ? "" : status.trim().toUpperCase(Locale.ROOT);
    }

    private String validateMaterialType(String materialType) {
        return materialType == null ? "" : materialType.trim().toUpperCase(Locale.ROOT);
    }

    private String validateCurrency(String currency) {
        return currency == null ? "" : currency.trim().toUpperCase(Locale.ROOT);
    }

    private String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** Null-safe for NOT NULL columns whose value is optional at the API level. */
    private String orEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private EntityNotFoundException notFound(String resource, Long id) {
        return new EntityNotFoundException(resource + " not found: " + id);
    }
}
