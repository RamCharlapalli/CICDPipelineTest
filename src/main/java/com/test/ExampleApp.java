package com.test;

public class ExampleApp {
	public static void main(String[] args) {
		System.out.println("----------------------------------");
		System.out.println("Welcome to CICD pipeline with Jenkins!!");
		System.out.println("-------------------------");
	}

}

package com.spdr.backend.status;

import java.time.Instant;
import jakarta.persistence.*;

@Entity
@Table(
    name = "SPDR_UPDATE_STATUS",
    indexes = {
        @Index(name = "IDX_SPDR_STATUS_MACHINE",
               columnList = "machine_id"),
        @Index(name = "IDX_SPDR_STATUS_RELEASE",
               columnList = "release_id"),
        @Index(name = "IDX_SPDR_STATUS_TIME",
               columnList = "received_at")
    }
)
public class UpdateStatus {

    @Id
    @Column(name = "event_id", length = 36)
    private String eventId;

    @Column(name = "machine_id", nullable = false, length = 64)
    private String machineId;

    @Column(name = "service_type", nullable = false, length = 20)
    private String serviceType;

    @Column(name = "update_type", nullable = false, length = 20)
    private String updateType;

    @Column(name = "release_id", nullable = false, length = 150)
    private String releaseId;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "message", length = 2000)
    private String message;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    protected UpdateStatus() {}

    public UpdateStatus(
            String eventId,
            String machineId,
            String serviceType,
            String updateType,
            String releaseId,
            String status,
            String message,
            Instant occurredAt) {

        this.eventId = eventId;
        this.machineId = machineId;
        this.serviceType = serviceType;
        this.updateType = updateType;
        this.releaseId = releaseId;
        this.status = status;
        this.message = message;
        this.occurredAt = occurredAt;
        this.receivedAt = Instant.now();
    }

    public String getEventId() { return eventId; }
    public String getMachineId() { return machineId; }
    public String getServiceType() { return serviceType; }
    public String getUpdateType() { return updateType; }
    public String getReleaseId() { return releaseId; }
    public String getStatus() { return status; }
    public String getMessage() { return message; }
    public Instant getOccurredAt() { return occurredAt; }
    public Instant getReceivedAt() { return receivedAt; }
}


package com.spdr.backend.status;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UpdateStatusRepository
        extends JpaRepository<UpdateStatus, String> {

    List<UpdateStatus>
        findTop50ByMachineIdOrderByReceivedAtDesc(String machineId);
}


package com.spdr.backend.status;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UpdateStatusService {

    private static final Set<String> SERVICES =
            Set.of("CLIENT", "UPDATER");

    private static final Set<String> TYPES =
            Set.of("CERTIFICATE", "SOFTWARE");

    private static final Set<String> STATUSES =
            Set.of("SUCCESS", "FAILED", "UP_TO_DATE", "DRY_RUN");

    private final UpdateStatusRepository repository;

    public UpdateStatusService(UpdateStatusRepository repository) {
        this.repository = repository;
    }

    public record Request(
            String eventId,
            String machineId,
            String serviceType,
            String updateType,
            String releaseId,
            String status,
            String message,
            Instant occurredAt
    ) {}

    @Transactional
    public UpdateStatus save(Request request) {

        if (request == null) {
            throw new IllegalArgumentException("Request is required");
        }

        String eventId = required(request.eventId(), "eventId", 36);
        String machineId = required(request.machineId(), "machineId", 64);
        String service = required(request.serviceType(), "serviceType", 20);
        String type = required(request.updateType(), "updateType", 20);
        String status = required(request.status(), "status", 20);
        String releaseId = required(request.releaseId(), "releaseId", 150);

        try {
            UUID.fromString(eventId);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid eventId");
        }

        if (!SERVICES.contains(service)
                || !TYPES.contains(type)
                || !STATUSES.contains(status)) {
            throw new IllegalArgumentException("Invalid update status fields");
        }

        if (service.equals("CLIENT") && !type.equals("CERTIFICATE")
                || service.equals("UPDATER") && !type.equals("SOFTWARE")) {
            throw new IllegalArgumentException(
                    "Unsupported serviceType/updateType combination");
        }

        String message = request.message();
        if (message != null && message.length() > 2000) {
            message = message.substring(0, 2000);
        }

        if (request.occurredAt() == null) {
            throw new IllegalArgumentException("occurredAt is required");
        }

        String finalMessage = message;

        return repository.findById(eventId)
                .map(existing -> {
                    // Same event ID is idempotent only for the same event.
                    if (!existing.getMachineId().equals(machineId)
                            || !existing.getServiceType().equals(service)
                            || !existing.getUpdateType().equals(type)
                            || !existing.getReleaseId().equals(releaseId)
                            || !existing.getStatus().equals(status)
                            || !existing.getOccurredAt().equals(request.occurredAt())
                            || !java.util.Objects.equals(
                                    existing.getMessage(), finalMessage)) {
                        throw new IllegalArgumentException(
                                "eventId already belongs to a different event");
                    }
                    return existing;
                })
                .orElseGet(() -> repository.saveAndFlush(
                        new UpdateStatus(
                                eventId,
                                machineId,
                                service,
                                type,
                                releaseId,
                                status,
                                finalMessage,
                                request.occurredAt()
                        )));
    }

    private String required(String value, String field, int maxLength) {
        if (value == null || value.isBlank()
                || value.length() > maxLength) {
            throw new IllegalArgumentException("Invalid " + field);
        }
        return value;
    }
}


package com.spdr.backend.status;

import java.time.Instant;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/update-status")
public class UpdateStatusController {

    private final UpdateStatusService service;
    private final UpdateStatusRepository repository;

    public UpdateStatusController(
            UpdateStatusService service,
            UpdateStatusRepository repository) {
        this.service = service;
        this.repository = repository;
    }

    public record Response(
            String eventId,
            String status,
            Instant receivedAt
    ) {}

    @PostMapping
    public ResponseEntity<Response> report(
            @RequestBody UpdateStatusService.Request request) {

        UpdateStatus saved = service.save(request);

        return ResponseEntity.ok(new Response(
                saved.getEventId(),
                saved.getStatus(),
                saved.getReceivedAt()
        ));
    }

    @GetMapping("/machine/{machineId}")
    public List<UpdateStatus> machineHistory(
            @PathVariable String machineId) {

        return repository
                .findTop50ByMachineIdOrderByReceivedAtDesc(machineId);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> badRequest(
            IllegalArgumentException ex) {

        return ResponseEntity
                .status(HttpStatus.BAD_REQUEST)
                .body(ex.getMessage());
    }
}

-- cli
	package com.spdr.client.status;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class UpdateStatusPublisher {

    private static final Logger log =
            LoggerFactory.getLogger(UpdateStatusPublisher.class);

    private final RestClient restClient;

    public UpdateStatusPublisher(
            @Value("${sds.server.base-url}") String serverUrl) {

        var httpClient = java.net.http.HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        var requestFactory =
                new JdkClientHttpRequestFactory(httpClient);

        requestFactory.setReadTimeout(Duration.ofSeconds(5));

        this.restClient = RestClient.builder()
                .baseUrl(serverUrl)
                .requestFactory(requestFactory)
                .build();
    }

    public record StatusRequest(
            String eventId,
            String machineId,
            String serviceType,
            String updateType,
            String releaseId,
            String status,
            String message,
            Instant occurredAt
    ) {}

    public boolean report(
            String machineId,
            String serviceType,
            String updateType,
            String releaseId,
            String status,
            String message) {

        return send(new StatusRequest(
                UUID.randomUUID().toString(),
                machineId,
                serviceType,
                updateType,
                releaseId,
                status,
                message,
                Instant.now()
        ));
    }

    public boolean send(StatusRequest request) {
        try {
            restClient.post()
                    .uri("/api/v1/update-status")
                    .body(request)
                    .retrieve()
                    .toBodilessEntity();

            log.info(
                "SPDR UPDATE STATUS ACK | Event={} | Service={} | Type={} | Release={} | Status={}",
                request.eventId(),
                request.serviceType(),
                request.updateType(),
                request.releaseId(),
                request.status()
            );

            return true;

        } catch (Exception ex) {

            log.warn(
                "SPDR UPDATE STATUS DELIVERY FAILED | Event={} | Service={} | Release={} | Reason={}",
                request.eventId(),
                request.serviceType(),
                request.releaseId(),
                ex.getMessage()
            );

            return false;
        }
    }
}

Report immediately after TrustStoreUpdater.update()
After the update returns, add:

String status;

if (!applyEnabled) {
    status = "DRY_RUN";
} else {
    status = switch (outcome.status()) {
        case UPDATED -> "SUCCESS";
        case UP_TO_DATE -> "UP_TO_DATE";
        default -> "FAILED";
    };
}

statusPublisher.report(
        identityService.getIdentity().machineId(),
        "CLIENT",
        "CERTIFICATE",
        metadata.version(),
        status,
        outcome.message()
);
