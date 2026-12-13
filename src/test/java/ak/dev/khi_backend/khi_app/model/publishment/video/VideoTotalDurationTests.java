package ak.dev.khi_backend.khi_app.model.publishment.video;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** A video's «ماوە» is the total of everything the record holds, not just its main part. */
class VideoTotalDurationTests {

    private static VideoSourceFile source(Integer seconds, boolean main) {
        VideoSourceFile s = new VideoSourceFile();
        s.setDurationSeconds(seconds);
        s.setMain(main);
        return s;
    }

    private static VideoClipItem clip(Integer seconds) {
        VideoClipItem c = new VideoClipItem();
        c.setDurationSeconds(seconds);
        return c;
    }

    @Test
    void aFilmWithSeveralPartsCountsAllOfThem() {
        Video film = new Video();
        film.setDurationSeconds(3350); // the main part only (55:50) — what was shown before
        film.setVideoSources(List.of(source(120, false), source(3350, true), source(3964, false), source(null, false)));
        assertThat(film.totalDurationSeconds()).isEqualTo(120 + 3350 + 3964);
    }

    @Test
    void aSeriesCountsEveryClip() {
        Video series = new Video();
        series.setVideoClipItems(List.of(clip(72), clip(77), clip(61), clip(81)));
        assertThat(series.totalDurationSeconds()).isEqualTo(291); // 4:51
    }

    @Test
    void aSinglePartFilmKeepsItsOwnDuration() {
        Video film = new Video();
        film.setDurationSeconds(1789);
        film.setVideoSources(List.of(source(1789, true)));
        assertThat(film.totalDurationSeconds()).isEqualTo(1789); // 29:49
    }

    @Test
    void partsWithoutADurationFallBackToTheStoredValue() {
        Video film = new Video();
        film.setDurationSeconds(2100);
        film.setVideoSources(List.of(source(null, true), source(0, false)));
        assertThat(film.totalDurationSeconds()).isEqualTo(2100);

        Video empty = new Video();
        assertThat(empty.totalDurationSeconds()).isNull();
    }
}
