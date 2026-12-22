package pl.example.cvchecker.storage.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import pl.example.cvchecker.sse.model.CvUpdatedEvent;
import pl.example.cvchecker.storage.model.CvContext;

/**
 * The active workspace CV per user (docs/API.md §2): stored once and reused by every analysis of that
 * user. Uploading a new CV replaces the user's current one; each analysis snapshots the text at
 * creation, so a replacement never affects an existing analysis. Every successful placement
 * broadcasts {@code cv.updated} to that user's tabs only.
 */
@Component
public class CvContextStore {

    private final TempFileStorage storage;
    private final ApplicationEventPublisher events;
    private final Map<String, CvContext> currentByUser = new ConcurrentHashMap<>();

    public CvContextStore(TempFileStorage storage, ApplicationEventPublisher events) {
        this.storage = storage;
        this.events = events;
    }

    /** Stores the uploaded PDF as the user's current CV and removes their previously stored one. */
    public CvContext place(String userId, String fileName, byte[] data, String extractedText) throws IOException {
        String id = UUID.randomUUID().toString();
        Path path = storage.storeCv(id, data);
        CvContext previous = currentByUser.put(userId,
                new CvContext(id, fileName, extractedText, data.length, Instant.now(), path));
        deleteQuietly(previous);
        events.publishEvent(new CvUpdatedEvent(userId, id));
        return currentByUser.get(userId);
    }

    /** The user's current CV, if any. */
    public Optional<CvContext> current(String userId) {
        return Optional.ofNullable(currentByUser.get(userId));
    }

    /** Best-effort deletion: the temp dir is wiped with the process anyway. */
    private static void deleteQuietly(CvContext file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file.path());
        } catch (Exception e) {
            // ignore — nothing to recover here
        }
    }
}
