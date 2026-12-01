package ru.vzljot.platform.reporting;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.vzljot.platform.reporting.VerificationCommands.Outcome;

@Component
class VerificationCommandWorker {
    private static final Logger log = LoggerFactory.getLogger(VerificationCommandWorker.class);
    private final VerificationCommands commands;
    private final ObjectProvider<VerificationWriteGateway> gateways;
    private final boolean enabled;
    private final Clock clock;

    VerificationCommandWorker(VerificationCommands commands, ObjectProvider<VerificationWriteGateway> gateways,
            @Value("${app.verification.confirmation-enabled:false}") boolean enabled, Clock clock) {
        this.commands = commands;
        this.gateways = gateways;
        this.enabled = enabled;
        this.clock = clock;
    }

    @Scheduled(scheduler = "verificationCommandScheduler", fixedDelayString = "${app.verification.command-poll-delay-ms:3000}",
        initialDelayString = "${app.verification.command-poll-delay-ms:3000}")
    void runOnce() {
        commands.recoverExpired();
        var gateway = enabled ? gateways.getIfUnique() : null;
        if (gateway != null) commands.claim().ifPresent(claim -> execute(claim, gateway));
    }

    private void execute(VerificationCommands.Claim claim, VerificationWriteGateway gateway) {
        if (!commands.requesterCanExecute(claim.owner())) {
            commands.finish(claim, Outcome.AUTHORIZATION_REVOKED, null);
            return;
        }
        var installations = commands.installations(claim.confirmation());
        boolean contractMatches;
        try {
            contractMatches = gateway.approvedContract(installations).filter(claim.contractSha256()::equals).isPresent();
        } catch (RuntimeException unavailable) {
            log.warn("Cannot verify bulk verification write contract for command {}", claim.id());
            contractMatches = false;
        }
        if (!contractMatches) {
            commands.finish(claim, Outcome.WRITE_CONTRACT_CHANGED, null);
            return;
        }
        if (!clock.instant().isBefore(claim.deadline())) {
            commands.finish(claim, Outcome.LEASE_EXPIRED, null);
            return;
        }

        VerificationWriteGateway.Result result = null;
        try {
            result = gateway.applyAndVerify(new VerificationWriteGateway.Attempt(claim.id(), claim.attempt(),
                claim.contractSha256(), claim.deadline(), claim.step()));
        } catch (RuntimeException uncertain) {
            log.warn("Uncertain Vzljot verification outcome for command {}", claim.id());
        }
        if (result != null && result.outcome() == VerificationWriteGateway.Outcome.APPLIED
                && result.evidenceSha256() != null && result.evidenceSha256().matches("[0-9a-f]{64}")) {
            commands.finish(claim, Outcome.APPLIED, result.evidenceSha256());
        } else if (result != null && result.outcome() == VerificationWriteGateway.Outcome.STALE) {
            commands.finish(claim, Outcome.SOURCE_STALE, null);
        } else {
            commands.finish(claim, Outcome.SOURCE_UNCERTAIN, null);
        }
    }
}
