package com.eveningoutpost.dexdrip.cgm.carelinkfollow;

import com.eveningoutpost.dexdrip.cgm.carelinkfollow.message.RecentData;

/**
 * Последний успешно обработанный ответ CareLink — для локального API без повторных запросов к CareLink.
 */
public final class CareLinkFollowRecentStore {

    private static volatile RecentData last;
    private static volatile long storedAt;

    private CareLinkFollowRecentStore() {
    }

    public static void update(RecentData recentData) {
        last = recentData;
        storedAt = System.currentTimeMillis();
    }

    public static RecentData get() {
        return last;
    }

    /** Возраст снимка в мс или {@code -1}, если ещё не было данных. */
    public static long getAgeMs() {
        if (storedAt <= 0) {
            return -1;
        }
        return System.currentTimeMillis() - storedAt;
    }
}
