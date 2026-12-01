package ak.dev.khi_backend.khi_app.repository.about;

import ak.dev.khi_backend.khi_app.model.about.AboutPageVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AboutPageVersionRepository extends JpaRepository<AboutPageVersion, Long> {

    List<AboutPageVersion> findTop100ByAboutIdOrderByIdDesc(Long aboutId);

    Optional<AboutPageVersion> findByIdAndAboutId(Long id, Long aboutId);

    Optional<AboutPageVersion> findFirstByAboutIdOrderByIdDesc(Long aboutId);
}
