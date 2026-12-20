package ak.dev.khi_backend.khi_app.service.publishment.writing;

import ak.dev.khi_backend.khi_app.dto.publishment.writing.WritingDtos.CreateRequest;
import ak.dev.khi_backend.khi_app.dto.publishment.writing.WritingDtos.LanguageContentDto;
import ak.dev.khi_backend.khi_app.exceptions.AppException;
import ak.dev.khi_backend.khi_app.repository.publishment.writing.WritingRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class WritingServiceCreateValidationTests {

    @Autowired private WritingService writingService;
    @Autowired private WritingRepository writingRepository;

    /** Regression — an empty `data={}` used to persist a nameless ghost record. */
    @Test
    void rejectsCreateWithoutAnyTitle() {
        assertThatThrownBy(() -> writingService.addWriting(
                new CreateRequest(), null, null, null, null, null, null, null))
                .isInstanceOf(AppException.class);
    }

    @Test
    void rejectsCreateWithBlankTitlesOnly() {
        CreateRequest request = new CreateRequest();
        LanguageContentDto blank = new LanguageContentDto();
        blank.setTitle("   ");
        request.setCkbContent(blank);

        assertThatThrownBy(() -> writingService.addWriting(
                request, null, null, null, null, null, null, null))
                .isInstanceOf(AppException.class);
    }

    @Test
    void acceptsCreateWithOneTitle() {
        CreateRequest request = new CreateRequest();
        LanguageContentDto content = new LanguageContentDto();
        content.setTitle("کتێبێکی تاقیکردنەوە");
        request.setCkbContent(content);

        writingService.addWriting(request, null, null, null, null, null, null, null);

        assertThat(writingRepository.findAll())
                .anyMatch(w -> "کتێبێکی تاقیکردنەوە".equals(
                        w.getCkbContent() != null ? w.getCkbContent().getTitle() : null));
    }
}
