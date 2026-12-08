package ak.dev.khi_backend.khi_app.service.about;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Editing lock of the About designer (spec §16.8): one admin edits at a time.
 * A designer window asks for the lock when it opens, renews it while it is
 * open and frees it when it closes. A lock nobody renewed for {@link #TTL}
 * is stale and can be taken. Another admin may also take over on purpose; the
 * previous holder's next save is refused so nobody overwrites anybody.
 *
 * <p>In memory on purpose: one backend instance, and a restart only means the
 * open designers ask again on their next heartbeat.</p>
 */
@Component
public class RichEditLocks {

    /** A designer renews every 20s; three missed beats free the lock. */
    static final Duration TTL = Duration.ofSeconds(75);

    public record Lock(String session, String holder, Instant since, Instant beat) {}

    public record Status(boolean held, boolean mine, String holder, Instant since) {}

    private final Map<Long, Lock> locks = new ConcurrentHashMap<>();
    private final Clock clock;

    @Autowired
    public RichEditLocks() {
        this(Clock.systemUTC());
    }

    RichEditLocks(Clock clock) {
        this.clock = clock;
    }

    private boolean fresh(Lock l) {
        return l != null && l.beat().plus(TTL).isAfter(clock.instant());
    }

    /**
     * Takes (or renews) the lock for {@code session}. Another admin's fresh
     * lock is only replaced when {@code takeover} is set.
     */
    public synchronized Status acquire(long aboutId, String session, String holder, boolean takeover) {
        Instant now = clock.instant();
        Lock cur = locks.get(aboutId);
        if (fresh(cur) && !cur.session().equals(session) && !takeover) {
            return new Status(true, false, cur.holder(), cur.since());
        }
        Instant since = fresh(cur) && cur.session().equals(session) ? cur.since() : now;
        Lock next = new Lock(session, holder, since, now);
        locks.put(aboutId, next);
        return new Status(true, true, holder, since);
    }

    /** Renews; false when the lock was taken over or expired (the designer must go read-only). */
    public synchronized boolean heartbeat(long aboutId, String session) {
        Lock cur = locks.get(aboutId);
        if (cur == null || !cur.session().equals(session)) return false;
        locks.put(aboutId, new Lock(cur.session(), cur.holder(), cur.since(), clock.instant()));
        return true;
    }

    public synchronized void release(long aboutId, String session) {
        Lock cur = locks.get(aboutId);
        if (cur != null && cur.session().equals(session)) locks.remove(aboutId);
    }

    public Status status(long aboutId, String session) {
        Lock cur = locks.get(aboutId);
        if (!fresh(cur)) return new Status(false, false, null, null);
        return new Status(true, cur.session().equals(session), cur.holder(), cur.since());
    }

    /** The holder of a fresh lock that is not {@code session}, if any — writes from others are refused. */
    public Optional<String> blockedBy(long aboutId, String session) {
        Lock cur = locks.get(aboutId);
        if (!fresh(cur) || cur.session().equals(session)) return Optional.empty();
        return Optional.of(cur.holder());
    }
}
