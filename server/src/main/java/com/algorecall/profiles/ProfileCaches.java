package com.algorecall.profiles;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory, per-user caches of remote profile data (10 minutes); dropped when the links change. */
@Component
@RequiredArgsConstructor
public class ProfileCaches {

    public static final Duration TTL = Duration.ofMinutes(10);

    private final Clock clock;

    private record Entry(Instant storedAt, Object value) {
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    public ProfileDtos.StatsResponse getStats(Long userId) {
        return (ProfileDtos.StatsResponse) get("stats:" + userId);
    }

    public void putStats(Long userId, ProfileDtos.StatsResponse stats) {
        entries.put("stats:" + userId, new Entry(clock.instant(), stats));
    }

    public SolvedHistoryService.History getHistory(Long userId, String platform) {
        return (SolvedHistoryService.History) get("history:" + userId + ":" + platform);
    }

    public void putHistory(Long userId, String platform, SolvedHistoryService.History history) {
        entries.put("history:" + userId + ":" + platform, new Entry(clock.instant(), history));
    }

    /** Forgets everything cached for the user. */
    public void invalidate(Long userId) {
        entries.keySet().removeIf(k -> k.equals("stats:" + userId) || k.startsWith("history:" + userId + ":"));
    }

    private Object get(String key) {
        Entry e = entries.get(key);
        if (e == null) return null;
        if (Duration.between(e.storedAt(), clock.instant()).compareTo(TTL) >= 0) {
            entries.remove(key, e);
            return null;
        }
        return e.value();
    }
}
