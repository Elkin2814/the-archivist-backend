package com.thearchivist.api.account.infrastructure;

import com.thearchivist.api.account.domain.ports.out.SessionRepositoryPort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.temporal.ChronoUnit;

/** Una vez al día borra sesiones y enlaces vencidos o revocados hace más de una semana. */
@Component
public class AccountCleanupJob {

    private final SessionRepositoryPort sessions;
    private final Clock clock;

    public AccountCleanupJob(SessionRepositoryPort sessions, Clock clock) {
        this.sessions = sessions;
        this.clock = clock;
    }

    @Scheduled(initialDelay = 600_000, fixedDelay = 86_400_000)
    public void purge() {
        sessions.purgeExpired(clock.instant().minus(7, ChronoUnit.DAYS));
    }
}
