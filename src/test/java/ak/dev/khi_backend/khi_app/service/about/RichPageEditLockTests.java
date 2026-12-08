package ak.dev.khi_backend.khi_app.service.about;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** One admin edits at a time; a stale lock frees itself; takeover is deliberate. */
class RichPageEditLockTests {

    /** A clock the test moves by hand. */
    static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-12-02T08:00:00Z");

        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
        void advance(Duration d) { now = now.plus(d); }
    }

    private final TestClock clock = new TestClock();
    private final RichEditLocks locks = new RichEditLocks(clock);

    @Test
    void firstWindowGetsTheLockAndSecondOneIsTurnedAway() {
        assertThat(locks.acquire(5, "win-a", "ana", false).mine()).isTrue();

        RichEditLocks.Status b = locks.acquire(5, "win-b", "bo", false);
        assertThat(b.held()).isTrue();
        assertThat(b.mine()).isFalse();
        assertThat(b.holder()).isEqualTo("ana");
        assertThat(locks.blockedBy(5, "win-b")).contains("ana");
        assertThat(locks.blockedBy(5, "win-a")).isEmpty();
    }

    @Test
    void sameWindowRenewsAndKeepsItsOriginalStartTime() {
        Instant first = locks.acquire(5, "win-a", "ana", false).since();
        clock.advance(Duration.ofSeconds(60));
        assertThat(locks.heartbeat(5, "win-a")).isTrue();
        clock.advance(Duration.ofSeconds(60));
        assertThat(locks.acquire(5, "win-a", "ana", false).since()).isEqualTo(first);
        assertThat(locks.status(5, "win-b").mine()).isFalse();
    }

    @Test
    void aLockNobodyRenewedExpiresAndCanBeTaken() {
        locks.acquire(5, "win-a", "ana", false);
        clock.advance(RichEditLocks.TTL.plusSeconds(1));

        assertThat(locks.status(5, "win-b").held()).isFalse();
        assertThat(locks.blockedBy(5, "win-b")).isEmpty();
        assertThat(locks.acquire(5, "win-b", "bo", false).mine()).isTrue();
        // The old window finds out on its next beat.
        assertThat(locks.heartbeat(5, "win-a")).isFalse();
    }

    @Test
    void takeoverReplacesTheHolderAndTheirNextWriteIsBlocked() {
        locks.acquire(5, "win-a", "ana", false);
        RichEditLocks.Status taken = locks.acquire(5, "win-b", "bo", true);

        assertThat(taken.mine()).isTrue();
        assertThat(taken.holder()).isEqualTo("bo");
        assertThat(locks.heartbeat(5, "win-a")).isFalse();
        assertThat(locks.blockedBy(5, "win-a")).contains("bo");
    }

    @Test
    void releaseFreesTheLockOnlyForItsOwner() {
        locks.acquire(5, "win-a", "ana", false);
        locks.release(5, "win-b");
        assertThat(locks.status(5, "win-a").held()).isTrue();
        locks.release(5, "win-a");
        assertThat(locks.status(5, "win-a").held()).isFalse();
    }

    @Test
    void lockOfOnePageNeverAffectsAnother() {
        locks.acquire(5, "win-a", "ana", false);
        assertThat(locks.acquire(6, "win-b", "bo", false).mine()).isTrue();
        assertThat(locks.blockedBy(6, "win-a")).contains("bo");
    }
}
